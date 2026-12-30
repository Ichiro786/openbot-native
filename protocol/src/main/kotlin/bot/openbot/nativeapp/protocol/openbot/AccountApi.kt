package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI

// packages/contracts/src/invite-links.ts
class InviteLink private constructor(val api: String, val server: String, val fingerprint: String, val token: String) {
    override fun toString() = "InviteLink([redacted])"

    /** A company's own service has no public join page, so its links open the app. */
    fun web(): String = if (api == EmailAuth.API) page() else page().replace("https://openbot.run/join", "openbot://join")
    private fun page(): String = "https://openbot.run/join".toHttpUrl().newBuilder().addQueryParameter("api", "$api/").addQueryParameter("server", server)
        .addQueryParameter("fingerprint", fingerprint).addQueryParameter("invite", token).build().toString()

    companion object {
        private val secret = Regex("[A-Za-z0-9_-]{32,64}")
        private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}")

        /** [own] is the service that made the link here. A link from elsewhere may only name the service that this app signs in to. */
        fun of(api: String, server: String, fingerprint: String, token: String, own: String = EmailAuth.API): InviteLink? =
            if (api.trimEnd('/') == own && uuid.matches(server) && secret.matches(fingerprint) && secret.matches(token)) InviteLink(own, server, fingerprint, token) else null

        fun parse(text: String): InviteLink? {
            val value = text.trim()
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            val web = uri.scheme == "https" && uri.host == "openbot.run" && uri.path == "/join"
            val app = uri.scheme == "openbot" && uri.host == "join" && uri.path.orEmpty() in setOf("", "/")
            if (!web && !app || uri.userInfo != null || uri.port != -1 || uri.fragment != null) return null
            val url = runCatching { "https://openbot.run/join?${uri.rawQuery.orEmpty()}".toHttpUrl() }.getOrNull() ?: return null
            if (url.queryParameterNames != setOf("api", "fingerprint", "invite", "server") || url.querySize != 4) return null
            fun part(name: String) = url.queryParameter(name).orEmpty()
            return of(part("api"), part("server"), part("fingerprint"), part("invite"))
        }
    }
}

class InvitePreview(val server: String, val role: String, val expires: Long, val permanent: Boolean, val emailBound: Boolean)
class Member(val id: String, val email: String, val name: String?, val role: String, val active: Boolean, val joined: Long?)
class TeamInvite(val id: String, val email: String?, val role: String, val expires: Long, val permanent: Boolean, val uses: Long) {
    override fun toString() = "TeamInvite"
}
class OwnerTransfer(val id: String, val hostId: String, val host: String, val from: String, val to: String, val expires: Long)
class CreditWallet(val server: String, val name: String, val role: String, val balance: Double)
class Credits(val available: Boolean, val balance: Double, val servers: List<CreditWallet>, val expiring: Pair<Double, Long>?)
class CreditEntry(val kind: String, val at: Long, val amount: Double, val who: String?, val model: String?, val server: String?, val status: String?)
class Plan(val id: String, val name: String, val interval: String, val amount: String, val status: String, val until: Long?, val cancels: Boolean)
class HostedServer(val id: String, val name: String, val plan: String, val state: String, val problem: String?)
class HostedPlan(val id: String, val diskGb: Long, val members: Long, val month: Long, val year: Long, val soldOut: Boolean)
class Referrals(val available: Boolean, val link: String, val earned: String, val pending: String, val friends: List<Triple<String, String, Long>>)

private val dead = Long.MAX_VALUE / 2
private fun JsonObject.long(key: String): Long? = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
private fun JsonObject.amount(key: String): Double = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: invalid()
private fun JsonObject.list(key: String): List<JsonObject> = (get(key) as? JsonArray ?: invalid()).map { it as? JsonObject ?: invalid() }
private fun role(value: String) = value.takeIf { it in setOf("owner", "admin", "member") } ?: invalid()
fun money(minor: Long, currency: String): String = runCatching {
    java.text.NumberFormat.getCurrencyInstance().apply { this.currency = java.util.Currency.getInstance(currency.uppercase()) }.format(minor / 100.0)
}.getOrElse { "${minor / 100.0} ${currency.uppercase()}" }

/** The account service: who belongs to a server, invitations, ownership, credits and hosted servers. Blocking, so call it off the main thread. */
class AccountApi(private val session: MobileCredential, client: OkHttpClient = OkHttpClient(), timeoutMillis: Long = 30_000) {
    private val http = client.forTransport(timeoutMillis)

    private fun send(method: String, body: JsonObject?, expect: Boolean, vararg path: String): JsonObject {
        val url = session.api.toHttpUrl().newBuilder().apply {
            for (part in path) if (part == "/") addPathSegment("") else if ('/' in part) addPathSegments(part) else { if (part.isBlank() || part == "." || part == "..") invalid(); addPathSegment(part) }
        }.build()
        val request = Request.Builder().url(url).apply {
            header("Authorization", "Bearer ${session.sessionToken}")
            method(method, body?.toString()?.toRequestBody("application/json".toMediaType()) ?: if (method == "POST" || method == "PUT" || method == "PATCH") ByteArray(0).toRequestBody() else null)
        }.build()
        return http.send(request, session.sessionToken, expect)
    }

    fun members(host: String): List<Member> = send("GET", null, true, "v2/remote/hosts", host, "members", "/").list("members").map { row ->
        Member(row.required("membershipId"), row.required("email"), row.nullable("name"), role(row.required("role")), row.required("status") == "active", row.long("createdAt"))
    }

    fun setRole(host: String, member: String, role: String, back: Boolean = false) {
        require(role == "admin" || role == "member")
        send("PATCH", buildJsonObject { put("role", role); if (back) put("reactivate", true) }, false, "v2/remote/hosts", host, "members", member)
    }

    fun remove(host: String, member: String) { send("DELETE", null, false, "v2/remote/hosts", host, "members", member) }

    /** Invitations that still work. */
    fun invites(host: String, now: Long = System.currentTimeMillis()): List<TeamInvite> = send("GET", null, true, "v2/remote/hosts", host, "invites").list("invites").mapNotNull { row ->
        val permanent = row["permanent"] == JsonPrimitive(true)
        val expires = row.long("expiresAt") ?: invalid()
        if (row.long("revokedAt") != null || !permanent && row.long("usedAt") != null || expires <= now) null
        else TeamInvite(row.required("inviteId"), row.nullable("email"), role(row.required("role")), expires.coerceAtMost(dead), permanent, row.long("useCount") ?: 0)
    }

    /** Makes a link to share, or, with [email], also has the service send it. */
    fun invite(host: RemoteHost, role: String, email: String?, permanent: Boolean): InviteLink {
        require(role == "admin" || role == "member")
        require(email == null || !permanent)
        val made = send("POST", buildJsonObject {
            put("role", role)
            email?.let { put("email", it) }
            if (permanent) put("permanent", true)
        }, true, "v2/remote/hosts", host.hostId, "invites")
        val link = InviteLink.of(session.api, host.hostId, remoteHostFingerprint(host.devicePublicKey), made.required("token"), session.api) ?: invalid()
        if (email != null) try {
            send("POST", buildJsonObject { put("role", role); put("email", email); put("serverName", host.name); put("inviteUrl", link.web()) }, false, "v1/team-invitations/email")
        } catch (e: TransportError) {
            runCatching { revoke(made.required("inviteId")) }
            throw e
        }
        return link
    }

    fun revoke(invite: String) { send("DELETE", null, false, "v2/remote/invites", invite) }

    fun preview(link: InviteLink): InvitePreview = http.preview(session.api, link)

    fun accept(link: InviteLink) {
        preview(link)
        if (send("POST", buildJsonObject { put("token", link.token) }, true, "v2/remote/invites/accept").required("hostId") != link.server) invalid()
    }

    private fun JsonObject.transfer() = OwnerTransfer(required("transferId"), required("hostId"), required("hostName"), nullable("fromName") ?: required("fromEmail"), required("toEmail"), long("expiresAt") ?: invalid())
    fun transfer(host: String): OwnerTransfer? = (send("GET", null, true, "v2/remote/hosts", host, "owner-transfer")["transfer"] as? JsonObject)?.transfer()
    fun startTransfer(host: String, email: String): OwnerTransfer = send("POST", buildJsonObject { put("email", email) }, true, "v2/remote/hosts", host, "owner-transfer").transfer()
    fun cancelTransfer(host: String) { send("DELETE", null, false, "v2/remote/hosts", host, "owner-transfer") }
    fun incomingTransfers(): List<OwnerTransfer> = send("GET", null, true, "v2/remote/owner-transfers", "/").list("transfers").map { it.transfer() }
    fun answerTransfer(id: String, accept: Boolean) { send("POST", null, false, "v2/remote/owner-transfers", id, if (accept) "accept" else "decline") }

    private fun JsonObject.credits(): Credits {
        val on = boolean("available")
        return Credits(on, if (on) amount("balance") else 0.0, (this["servers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { row ->
            CreditWallet(row.required("serverId"), row.required("name"), row.required("role"), row.amount("balance"))
        }, (this["expiring"] as? JsonObject)?.let { it.amount("credits") to (it.long("expiresAt") ?: invalid()) })
    }
    fun credits(): Credits = send("GET", null, true, "v1/me/credits", "/").credits()
    fun moveCredits(server: String, toServer: Boolean, amount: Double): Credits {
        require(amount > 0 && amount.isFinite())
        return send("POST", buildJsonObject {
            put("serverId", server); put("direction", if (toServer) "to_server" else "to_personal"); put("credits", amount)
        }, true, "v1/me/credits/transfer").credits()
    }
    fun creditActivity(): List<CreditEntry> = send("GET", null, true, "v1/me/credits/activity").list("entries").map { row ->
        CreditEntry(row.required("kind"), row.long("at") ?: invalid(), row.amount("credits"), row["actorName"].string() ?: if (row["actor"].string() == "you") "You" else null,
            row["modelName"].string(), row["serverId"].string(), row["status"].string())
    }

    fun plans(): List<Plan> = send("GET", null, true, "v1/me/billing", "/").let { body ->
        (body["servers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { row ->
            Plan(row.required("subscriptionId"), row["serverName"].string() ?: "Server", row["interval"].string().orEmpty(),
                row.long("amount")?.let { money(it, row["currency"].string() ?: "usd") }.orEmpty(), row.required("status"), row.long("currentPeriodEnd"), row["cancelAtPeriodEnd"] == JsonPrimitive(true))
        }
    }

    private fun JsonObject.hosted() = HostedServer(required("serverId"), required("name"), required("plan"), required("state"), (this["error"] as? JsonObject)?.get("message").string() ?: this["error"].string())
    fun hosted(): List<HostedServer> = send("GET", null, true, "v2/hosting/servers", "/").list("servers").map { it.hosted() }
    fun hostedAction(server: String, action: String): HostedServer {
        require(action == "wake" || action == "restart")
        return send("POST", null, true, "v2/hosting/servers", server, action).hosted()
    }
    fun hostedPlans(currency: String): Pair<String, List<HostedPlan>> {
        val rows = send("GET", null, true, "v2/hosting/plans").list("plans")
        val used = currency.lowercase().takeIf { name -> rows.all { (it["prices"] as? JsonObject)?.get(name) is JsonObject } } ?: "usd"
        return used to rows.map { row ->
            val price = (row["prices"] as? JsonObject)?.get(used) as? JsonObject ?: invalid()
            HostedPlan(row.required("id"), row.long("diskGb") ?: invalid(), row.long("memberLimit") ?: invalid(), price.long("month") ?: invalid(), price.long("year") ?: invalid(), row["soldOut"] == JsonPrimitive(true))
        }
    }

    fun referrals(): Referrals = send("GET", null, true, "v1/me/referrals").let { body ->
        fun sum(key: String) = (body[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { (it.long("amountMinor") ?: 0) > 0 }
            .joinToString(" + ") { money(it.long("amountMinor") ?: 0, it["currency"].string() ?: "usd") }.ifEmpty { "0" }
        Referrals(body.boolean("available"), body["link"].string().orEmpty(), sum("earned"), sum("pending"),
            (body["friends"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { Triple(it.required("name"), it.required("status"), it.long("joinedAt") ?: 0) })
    }

    /** Replaces the picture on the account. Null removes it. */
    fun avatar(jpeg: ByteArray?) {
        require(jpeg == null || jpeg.size in 1..512 * 1024)
        val request = Request.Builder().url("${session.api}/v1/me/avatar").header("Authorization", "Bearer ${session.sessionToken}")
            .run { if (jpeg == null) delete() else put(jpeg.toRequestBody("image/jpeg".toMediaType())) }.build()
        http.send(request, session.sessionToken, expectBody = false)
    }
}

/** Reads what an invitation is for. It needs no account. */
class InviteReader(client: OkHttpClient = OkHttpClient(), private val api: String = EmailAuth.API) {
    private val http = client.forTransport(30_000)
    fun preview(link: InviteLink): InvitePreview = http.preview(api, link)
}

private fun OkHttpClient.preview(api: String, link: InviteLink): InvitePreview {
    val row = send(Request.Builder().url("$api/v2/remote/invites/preview").postJson(buildJsonObject { put("token", link.token) }).build(), link.token)
    val key = row.nullable("devicePublicKey") ?: invalid()
    // The link says which key the server has. A different key means a different server.
    if (row.required("hostId") != link.server || remoteHostFingerprint(key) != link.fingerprint &&
        !HostKeyHandover.follow(link.server, link.fingerprint, key, HostKeyHandover.list(row["keyHandovers"]))) throw TransportError.IdentityMismatch()
    val expires = row.long("expiresAt") ?: invalid()
    return InvitePreview(row.required("hostName"), role(row.required("role")), expires.coerceAtMost(dead), row["permanent"] == JsonPrimitive(true), row["emailBound"] == JsonPrimitive(true))
}
