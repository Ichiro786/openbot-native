package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A bot's own chat-app accounts (`/api/bots/:id/messengers`): a Telegram bot, a Discord bot, an SMS number (Twilio) or a
 * chat email address. People message the bot there and it answers as itself; only people let in (the owner who paired,
 * plus [allowed]) reach it. Tokens go up once and never come back.
 */
object Messengers {
    val PLATFORMS = listOf("telegram", "discord", "sms", "email")
    fun label(platform: String) = when (platform) { "telegram" -> "Telegram"; "discord" -> "Discord"; "sms" -> "SMS"; "email" -> "Email"; else -> platform }
}

data class MessengerPerson(val id: String, val kind: String, val name: String?) {
    val shown get() = name?.takeIf { it.isNotBlank() } ?: id
    companion object {
        fun from(o: JsonObject?) = o?.str("id")?.let { MessengerPerson(it, o.str("kind") ?: "person", o.str("name")) }
    }
}

data class MessengerStatus(
    val platform: String,
    val state: String,
    val handle: String?,
    val openUrl: String?,
    val mailbox: String?,
    val pairUrl: String?,
    val pairCode: String?,
    val owner: MessengerPerson?,
    val allowed: List<MessengerPerson>,
    val knocked: List<MessengerPerson>,
    val delivery: String?,
    val error: String?,
) {
    val connected get() = state != "not_connected"
    val label get() = Messengers.label(platform)

    companion object {
        fun from(o: JsonObject?): MessengerStatus? {
            o ?: return null
            return MessengerStatus(
                platform = o.str("platform") ?: return null,
                state = o.str("state") ?: "not_connected",
                handle = o.str("handle"), openUrl = o.str("openUrl"), mailbox = o.str("mailbox"),
                pairUrl = o.str("pairUrl"), pairCode = o.str("pairCode"),
                owner = MessengerPerson.from(o.obj("owner")),
                allowed = o.arr("allowed")?.mapNotNull { MessengerPerson.from(it as? JsonObject) }.orEmpty(),
                knocked = o.arr("knocked")?.mapNotNull { MessengerPerson.from(it as? JsonObject) }.orEmpty(),
                delivery = o.str("delivery"), error = o.str("error"),
            )
        }

        /** Every platform in a fixed order, a missing one shown as not connected. */
        fun list(o: JsonObject?): List<MessengerStatus> {
            val got = o?.arr("platforms")?.mapNotNull { from(it as? JsonObject) }.orEmpty().associateBy { it.platform }
            return Messengers.PLATFORMS.map { got[it] ?: MessengerStatus(it, "not_connected", null, null, null, null, null, null, emptyList(), emptyList(), null, null) }
        }
    }
}

suspend fun WorkspaceClient.messengers(botId: String): List<MessengerStatus> =
    MessengerStatus.list(request("GET", "/api/bots/${botId.pathPart()}/messengers") as? JsonObject)

/** Telegram and Discord: the bot token. SMS: Twilio account SID, auth token and optionally which number. Email: optionally which mailbox. */
suspend fun WorkspaceClient.connectMessenger(botId: String, platform: String, fields: Map<String, String>): MessengerStatus? {
    val body = buildJsonObject { fields.filterValues { it.isNotBlank() }.forEach { (k, v) -> put(k, v.trim()) } }
    val answer = request("PUT", "/api/bots/${botId.pathPart()}/messengers/$platform", body, timeoutMs = 45_000) as? JsonObject
    return MessengerStatus.from(answer) ?: MessengerStatus.from(answer?.obj("status"))
}

suspend fun WorkspaceClient.disconnectMessenger(botId: String, platform: String) {
    request("DELETE", "/api/bots/${botId.pathPart()}/messengers/$platform")
}

suspend fun WorkspaceClient.allowMessenger(botId: String, platform: String, person: MessengerPerson) {
    request("POST", "/api/bots/${botId.pathPart()}/messengers/$platform/allowed", buildJsonObject { put("id", person.id); put("kind", person.kind) })
}

suspend fun WorkspaceClient.disallowMessenger(botId: String, platform: String, id: String) {
    request("DELETE", "/api/bots/${botId.pathPart()}/messengers/$platform/allowed/${java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")}")
}

private fun String.pathPart() = java.net.URLEncoder.encode(this, "UTF-8").replace("+", "%20")
