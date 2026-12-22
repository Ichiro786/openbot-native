package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.protocol.openbot.TeamAuth
import kotlinx.serialization.json.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal const val ANDROID_PUSH = "push-notifications-android-v1"
private const val REGISTER = "/v1/push-notifications/android-registration"
internal enum class Phase { UNCONFIGURED, AWAITING_FIREBASE, REGISTERING, REGISTERED, ROTATING, FAILED_RETRY }

internal class Registration {
    var phase = Phase.UNCONFIGURED
        private set
    private var registered: Triple<String, Boolean, Boolean>? = null
    private var pending: Triple<String, Boolean, Boolean>? = null

    fun prepare(enabled: Boolean) {
        registered = null
        pending = null
        phase = if (enabled) Phase.AWAITING_FIREBASE else Phase.UNCONFIGURED
    }

    fun start(token: String, away: Boolean, preview: Boolean = false): Boolean {
        if (phase == Phase.UNCONFIGURED || registered == Triple(token, away, preview)) return false
        require(token.matches(Regex("[A-Za-z0-9_:-]{32,4096}")))
        pending = Triple(token, away, preview)
        phase = if (registered != null && registered?.first != token) Phase.ROTATING else Phase.REGISTERING
        return true
    }

    fun complete(success: Boolean) {
        if (phase == Phase.UNCONFIGURED) return
        if (success) registered = checkNotNull(pending)
        pending = null
        phase = if (success) Phase.REGISTERED else Phase.FAILED_RETRY
    }
}

internal suspend fun OpenBotRpc.push(session: StoredSession, token: String?, away: Boolean, locale: String, preview: Boolean = false) {
    val body = buildJsonObject {
        if (token != null) {
            put("serverId", session.host.id)
            put("token", token)
            put("secret", TeamAuth.base64Url(session.pushKey()))
            put("locale", locale.take(35))
            put("away", away)
            put("level", "all")
            put("mutedUntil", JsonNull)
            put("preview", preview)
            put("sound", "default")
        }
    }
    http(Route("POST", if (token == null) "$REGISTER/remove" else REGISTER), body, capabilities, 8000)
}

private fun mac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

internal fun hostSecret(phone: ByteArray, server: String) =
    mac(phone, "openbot live activity host $server".toByteArray())

internal class OpenNotice(val thread: String, val title: String, private val body: String, val messageId: String?) {
    fun preview(locked: Boolean) = body.takeUnless { locked }
}

// team-client/live-activity-seal.ts + push-notification-seal.ts. Authenticate before decoding any content.
internal fun openNotice(wire: String, key: ByteArray, server: String): OpenNotice? {
    if (wire.length !in 44..3600 || key.size != 32) return null
    val bytes = runCatching { TeamAuth.decodeBase64Url(wire) }.getOrNull() ?: return null
    val end = bytes.size - 16
    fun derive(label: String) = mac(key, "openbot push notification $label".toByteArray())
    val tag = mac(derive("tag"), bytes.copyOf(end)).copyOf(16)
    if (!MessageDigest.isEqual(tag, bytes.copyOfRange(end, bytes.size))) return null
    val seal = derive("seal")
    val counter = ByteBuffer.allocate(20).put(bytes, 0, 16)
    val plain = bytes.copyOfRange(16, end)
    for (offset in plain.indices step 32) {
        val block = mac(seal, counter.putInt(16, offset / 32).array())
        for (i in 0 until minOf(32, plain.size - offset))
            plain[offset+i] = (plain[offset+i].toInt() xor block[i].toInt()).toByte()
    }
    val data = runCatching { Json.parseToJsonElement(plain.decodeToString(throwOnInvalidSequence = true)).jsonObject }
        .getOrNull() ?: return null
    if (data.text("serverId") != server || data.text("kind") !in
        setOf("reply", "failed", "input", "approval", "browser", "sign-in", "workflow", "follow-up")) return null
    if ("threadId" in data && data["threadId"] != JsonNull && data.text("threadId") == null) return null
    val agent = data.text("agentId")?.takeIf(identifier::matches) ?: return null
    return OpenNotice("AGENT:$agent", data.text("title") ?: return null, data.text("body") ?: return null,
        data.text("messageId")?.ifBlank { null })
}
