package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request

private val deviceId = Regex("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}")
data class MobileDevice(val id: String, val name: String, val kind: String, val current: Boolean) {
    val revocable get() = kind == "mobile" && !current
    override fun toString() = "MobileDevice"
}
class BillingSummary(val available: Boolean, val customer: Boolean, val servers: Int)

class AccountUser internal constructor(
    val id: String,
    val email: String,
    val name: String?,
    val avatarUrl: String?,
    val analyticsEnabled: Boolean?,
    val chatColor: String?,
    val followUpPreferences: JsonElement?,
)

sealed class MobileCredential(
    val api: String,
    val sessionToken: String,
    val user: AccountUser,
) {
    override fun toString() = "MobileCredential([redacted])"
}

class AccountSession internal constructor(
    api: String, sessionToken: String, user: AccountUser, val binding: HostBinding,
) : MobileCredential(api, sessionToken, user) {
    override fun toString() = "AccountSession([redacted])"
}

private fun JsonObject.session(api: String, expected: HostBinding? = null): AccountSession {
    val host = get("host") as? JsonObject
    val binding = HostBinding(host?.get("hostId").string().orEmpty(), host?.get("fingerprint").string().orEmpty())
    if (expected != null && expected != binding) throw TransportError.IdentityMismatch()
    if (!binding.valid()) invalid()
    return AccountSession(api, token(), (get("user") as? JsonObject ?: invalid()).accountUser(), binding)
}

internal fun JsonObject.token(): String {
    val token = required("sessionToken")
    if (token.length !in 1..512 || token.any { it !in '!'..'~' }) invalid()
    return token
}

internal fun JsonObject.accountUser(): AccountUser {
    val user = this
    return AccountUser(
        user.required("id"), user.required("email"), user.nullable("name"), user.nullable("avatarUrl"),
        when (user["analyticsEnabled"]) {
            null, JsonNull -> null
            else -> user.boolean("analyticsEnabled")
        },
        if ("chatColor" in user) user.nullable("chatColor") else null,
        user["followUpPreferences"],
    )
}

fun decodeStoredSession(json: String): AccountSession {
    val stored = parseObject(json) ?: invalid()
    return stored.session(apiOrigin(stored.required("apiUrl")) ?: invalid())
}

/** Blocking account calls. Invoke off the UI thread. */
class AccountClient(client: OkHttpClient = OkHttpClient(), timeoutMillis: Long = 30_000) {
    private val http = client.forTransport(timeoutMillis)

    private fun authorized(session: AccountSession, path: String) = Request.Builder()
        .url(session.api + path).header("Authorization", "Bearer ${session.sessionToken}")

    private fun get(session: AccountSession, path: String) =
        http.send(authorized(session,path).build(),session.sessionToken)

    // apps/mobile/src/features/auth/api/mobile-auth.ts
    fun devices(session: AccountSession): List<MobileDevice> {
        val rows = get(session,"/v1/mobile-auth/devices?includeDesktop=true")["sessions"] as? JsonArray ?: invalid()
        return rows.map {
            val row = it as? JsonObject ?: invalid()
            MobileDevice(row.required("sessionId").takeIf(deviceId::matches) ?: invalid(), row.required("name"),
                row.required("kind").takeIf { kind -> kind == "desktop" || kind == "mobile" } ?: invalid(),
                row.boolean("current"))
        }
    }

    fun disconnect(session: AccountSession, device: MobileDevice) {
        require(device.revocable && deviceId.matches(device.id))
        val request = authorized(session,"/v1/mobile-auth/devices/${device.id}?includeDesktop=true").delete().build()
        http.send(request, session.sessionToken, expectBody = false)
    }

    fun profile(session: AccountSession, name: String? = null): AccountSession {
        val user = if (name == null) get(session,"/v1/mobile-auth/session") else {
            val clean = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFC)
                .replace(Regex("\\p{Zs}+")," ").trim()
            require(clean.length <= 120 && clean.codePointCount(0,clean.length) in 3..20 &&
                !Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]").containsMatchIn(name))
            val body = buildJsonObject { put("name",clean) }.toString().toRequestBody("application/json".toMediaType())
            http.send(authorized(session,"/v1/me/profile").patch(body).build(), session.sessionToken)
        }
        if (user.required("id") != session.user.id) throw TransportError.IdentityMismatch()
        return AccountSession(session.api, session.sessionToken, user.accountUser(), session.binding)
    }

    // settings/api/{billing,credits}.ts. Account session bearer fallback is supported by account-access-token.ts.
    fun billing(session: AccountSession): BillingSummary {
        val body = get(session,"/v1/me/billing/")
        return BillingSummary(body.boolean("available"),body.boolean("hasCustomer"),
            (body["servers"] as? JsonArray)?.size ?: invalid())
    }

    fun credits(session: AccountSession): Long? {
        val body = get(session,"/v1/me/credits/")
        if (!body.boolean("available")) return null
        return (body["balance"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            ?.takeIf { it in 0..9_007_199_254_740_991L } ?: invalid()
    }

    fun revoke(session: MobileCredential) {
        val request = Request.Builder().url("${session.api}/v1/mobile-auth/session")
            .header("Authorization", "Bearer ${session.sessionToken}").delete().build()
        http.send(request, session.sessionToken, expectBody = false)
    }

    fun redeem(pairing: Pairing, deviceId: String, deviceName: String, platform: String = "android"): AccountSession {
        val code = pairing.validated() ?: throw TransportError.InvalidPairing()
        val binding = code.binding ?: throw TransportError.OutdatedCode()
        val request = Request.Builder().url("${code.api}/v1/mobile-auth/redeem").postJson(buildJsonObject {
            put("ticket", code.ticket)
            put("deviceId", deviceId)
            put("deviceName", mobileDeviceName(deviceName))
            put("platform", platform)
        }).build()
        return try {
            http.send(request, code.ticket).session(code.api, binding)
        } catch (e: TransportError.Http) {
            if (e.status == 401 && e.code == "invalid_mobile_ticket") throw TransportError.ExpiredTicket()
            throw e
        }
    }
}

internal fun mobileDeviceName(raw: String): String =
    java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFC)
        .replace(Regex("\\p{C}"), "").replace(Regex("[\\s\\p{Z}]+"), " ")
        .take(80).trim().ifEmpty { "Mobile device" }
