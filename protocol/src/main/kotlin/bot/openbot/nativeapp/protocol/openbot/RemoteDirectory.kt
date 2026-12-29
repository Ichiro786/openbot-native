package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.util.Base64

class Invitation(val role: String, val expires: Long, val used: Boolean, val revoked: Boolean, val permanent: Boolean)

class RemoteHost internal constructor(
    val hostId: String,
    val name: String,
    val logoKey: String?,
    val devicePublicKey: String,
    val membershipId: String,
    val role: String,
    val memberLimit: Long?,
    val hosted: Boolean,
    val hidden: Boolean,
    val restartAvailable: Boolean,
    val storageGb: Long?,
)

/** Official remoteHostFingerprint: base64url-no-pad SHA-256 of the UTF-8 public-key string. */
fun remoteHostFingerprint(publicKey: String): String =
    Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(publicKey.toByteArray(Charsets.UTF_8)))

class Bootstrap internal constructor(
    val sessionId: String,
    val ticket: String,
    val expiresAt: Long,
    val signalUrl: String,
) {
    override fun toString() = "Bootstrap([redacted])"
}

private const val MAX_SAFE = 9_007_199_254_740_991L

private fun JsonObject.integer(key: String, minimum: Long = -MAX_SAFE): Long =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        ?.takeIf { it in minimum..MAX_SAFE } ?: invalid()

private fun JsonObject.bootstrap(sessionId: String) = Bootstrap(
    sessionId,
    required("ticket").takeIf { it.isNotEmpty() } ?: invalid(),
    integer("expiresAt"),
    required("signalUrl").takeIf(::validSignalUrl) ?: invalid(),
)

/** Blocking directory calls. The paired host key is checked against the pairing fingerprint, or a signed chain that starts there. */
class RemoteDirectory(
    private val session: AccountSession,
    client: OkHttpClient = OkHttpClient(),
    timeoutMillis: Long = 30_000,
) {
    private val http = client.forTransport(timeoutMillis)
    private val root = "${session.api}/v2/remote"

    private fun request() = Request.Builder()
        .header("Authorization", "Bearer ${session.sessionToken}")

    private fun sessionRequest(id: String, action: String): Request.Builder {
        if (id.isBlank() || id == "." || id == "..") invalid()
        val url = "$root/sessions/".toHttpUrl().newBuilder().addPathSegment(id).addPathSegment(action).build()
        return request().url(url)
    }

    fun listHosts(): List<RemoteHost> = http.listHosts(session)

    private fun hostRead(action: String): JsonObject {
        val id = session.binding.hostId
        if (id == "." || id == ".." || id.isBlank()) invalid()
        val url = "$root/hosts/".toHttpUrl().newBuilder().addPathSegment(id).addPathSegment(action).build()
        return http.send(request().url(url).build(),session.sessionToken)
    }

    fun invitations(): List<Invitation> {
        val rows = hostRead("invites")["invites"] as? JsonArray ?: invalid()
        return rows.map {
            val row = it as? JsonObject ?: invalid()
            Invitation(row.required("role").takeIf { role -> role in setOf("member","admin") } ?: invalid(),
                row.integer("expiresAt"), row["usedAt"] != JsonNull, row["revokedAt"] != JsonNull,
                row["permanent"] == JsonPrimitive(true))
        }
    }

    fun transferExpiry(): Long? {
        val transfer = hostRead("owner-transfer")["transfer"]
        if (transfer == JsonNull) return null
        val row = transfer as? JsonObject ?: invalid()
        if (row.required("hostId") != session.binding.hostId) throw TransportError.IdentityMismatch()
        return row.integer("expiresAt")
    }

    fun createBootstrap(hostId: String, clientPublicKey: String, existingSessionId: String? = null): Bootstrap {
        fun fetch(id: String): Bootstrap {
            val request = sessionRequest(id, "ticket").postJson(buildJsonObject {
                put("clientPublicKey", clientPublicKey)
            }).build()
            return http.send(request, session.sessionToken).bootstrap(id)
        }

        if (existingSessionId != null) {
            try {
                return fetch(existingSessionId)
            } catch (e: TransportError.Http) {
                if (e.status != 403 && e.status != 404) throw e
            }
        }
        val create = request().url("$root/sessions/").postJson(buildJsonObject {
            put("hostId", hostId)
            put("clientPublicKey", clientPublicKey)
        }).build()
        val created = http.send(create, session.sessionToken)
        val id = created.required("sessionId")
        if (id.isBlank() || created.required("hostId") != hostId) invalid()
        created.integer("expiresAt")
        val inline = created["sessionTicket"] as? JsonObject
        if (inline != null) {
            try {
                return inline.bootstrap(id)
            } catch (_: TransportError.InvalidResponse) {
                // Older hosts may return an unusable inline ticket.
            }
        }
        try {
            return fetch(id)
        } catch (e: TransportError.Http) {
            if (e.status == 403 || e.status == 404) {
                try {
                    endSession(id)
                } catch (_: TransportError) {
                    // Cleanup must preserve the ticket failure.
                }
            }
            throw e
        }
    }

    fun endSession(sessionId: String) {
        val request = sessionRequest(sessionId, "end").post(ByteArray(0).toRequestBody()).build()
        http.send(request, session.sessionToken, expectBody = false)
    }
}

internal fun OkHttpClient.listHosts(session: MobileCredential): List<RemoteHost> {
    val request = Request.Builder().url("${session.api}/v2/remote/hosts/")
        .header("Authorization", "Bearer ${session.sessionToken}").build()
    val response = send(request, session.sessionToken)
    val hosts = response["hosts"] as? JsonArray ?: invalid()
    return hosts.mapNotNull { item ->
        val host = item as? JsonObject ?: invalid()
        if ("devicePublicKey" !in host) return@mapNotNull null
        val key = host.nullable("devicePublicKey")
        if (key.isNullOrEmpty()) return@mapNotNull null
        val hostId = host.required("hostId")
        if (session is AccountSession && hostId == session.binding.hostId && remoteHostFingerprint(key) != session.binding.fingerprint &&
            // A server may change its key. The old key has to have signed for the new one.
            !HostKeyHandover.follow(hostId, session.binding.fingerprint, key, HostKeyHandover.list(host["keyHandovers"]))) {
            throw TransportError.IdentityMismatch()
        }
        RemoteHost(
            hostId, host.required("name"), host.nullable("logoKey"), key,
            host.required("membershipId"),
            host.required("role").takeIf { it in listOf("owner", "admin", "member") } ?: invalid(),
            if ("memberLimit" in host) host.integer("memberLimit", 1) else null,
            if ("hosted" in host) host.boolean("hosted") else false,
            if ("hidden" in host) host.boolean("hidden") else false,
            if ("restartAvailable" in host) host.boolean("restartAvailable") else false,
            if ("storageGb" in host) host.integer("storageGb", 1) else null,
        )
    }
}
