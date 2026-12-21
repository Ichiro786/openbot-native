package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request

class AccountUser internal constructor(
    val id: String,
    val email: String,
    val name: String?,
    val avatarUrl: String?,
    val analyticsEnabled: Boolean?,
    val chatColor: String?,
    val followUpPreferences: JsonElement?,
)

class AccountSession internal constructor(
    val api: String,
    val sessionToken: String,
    val user: AccountUser,
    val binding: HostBinding,
) {
    override fun toString() = "AccountSession([redacted])"
}

private fun JsonObject.session(api: String, expected: HostBinding? = null): AccountSession {
    val host = get("host") as? JsonObject
    val binding = HostBinding(host?.get("hostId").string().orEmpty(), host?.get("fingerprint").string().orEmpty())
    if (expected != null && expected != binding) throw TransportError.IdentityMismatch()
    if (!binding.valid()) invalid()
    val token = required("sessionToken")
    if (token.length !in 1..512 || token.any { it !in '!'..'~' }) invalid()
    val user = get("user") as? JsonObject ?: invalid()
    val account = AccountUser(
        user.required("id"), user.required("email"), user.nullable("name"), user.nullable("avatarUrl"),
        when (user["analyticsEnabled"]) {
            null, JsonNull -> null
            else -> user.boolean("analyticsEnabled")
        },
        if ("chatColor" in user) user.required("chatColor") else null,
        user["followUpPreferences"],
    )
    return AccountSession(api, token, account, binding)
}

fun decodeStoredSession(json: String): AccountSession {
    val stored = parseObject(json) ?: invalid()
    return stored.session(apiOrigin(stored.required("apiUrl")) ?: invalid())
}

/** Blocking account calls. Invoke off the UI thread. */
class AccountClient(client: OkHttpClient = OkHttpClient(), timeoutMillis: Long = 30_000) {
    private val http = client.forTransport(timeoutMillis)

    fun revoke(session: AccountSession) {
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
            put("deviceName", deviceName)
            put("platform", platform)
        }).build()
        return http.send(request, code.ticket).session(code.api, binding)
    }
}
