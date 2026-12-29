package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class EmailChallenge internal constructor(internal val id: String, val email: String, val resendAt: Long)

class EmailSession internal constructor(api: String, token: String, user: AccountUser) :
    MobileCredential(api, token, user) {
    fun bind(host: RemoteHost): AccountSession {
        val binding = HostBinding(host.hostId, remoteHostFingerprint(host.devicePublicKey))
        if (!binding.valid()) invalid()
        return AccountSession(api, sessionToken, user, binding)
    }
}

// apps/mobile/src/features/auth/api/mobile-auth.ts and packages/contracts/src/validation.ts
class EmailAuth(client: OkHttpClient = OkHttpClient()) {
    companion object { const val API = "https://api.openbot.run" }

    private val api = API

    private val http = client.forTransport(10_000)
    private val sender = http.newBuilder().callTimeout(35, TimeUnit.SECONDS).readTimeout(35, TimeUnit.SECONDS).build()

    fun start(email: String, requestId: String): EmailChallenge {
        val address = email.trim().lowercase()
        val local = address.substringBefore('@')
        val domain = address.substringAfter('@', "")
        require(address.length <= 254 && local.matches(Regex("[a-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}")) &&
            '.' in domain && domain.split('.').all { it.length <= 63 && it.matches(Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?")) })
        val request = Request.Builder().url("$api/v1/auth/email/start")
            .header("Idempotency-Key", requestId).postJson(buildJsonObject { put("email", address) }).build()
        val body = sender.send(request, address)
        val resend = (body["resendAt"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: invalid()
        return EmailChallenge(body.required("challengeId").takeIf { it.isNotBlank() } ?: invalid(), address, resend)
    }

    fun verify(challenge: EmailChallenge, code: String, deviceId: String, deviceName: String): EmailSession {
        val normalized = code.uppercase().filterNot { it.isWhitespace() || it == '-' }
        require(normalized.matches(Regex("[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}")))
        val request = Request.Builder().url("$api/v1/mobile-auth/email/verify").postJson(buildJsonObject {
            put("challengeId", challenge.id)
            put("code", normalized)
            put("deviceId", deviceId)
            put("deviceName", mobileDeviceName(deviceName))
            put("platform", "android")
        }).build()
        val body = http.send(request, normalized)
        if ("host" in body) invalid()
        val user = (body["user"] as? JsonObject ?: invalid()).accountUser()
        if (user.id.isBlank()) invalid()
        return EmailSession(api, body.token(), user)
    }

    fun hosts(session: EmailSession): List<RemoteHost> = http.listHosts(session)
}
