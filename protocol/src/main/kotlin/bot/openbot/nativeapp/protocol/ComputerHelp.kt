package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where a bot asked the person for help on its computer (shared/wire.ts ComputerHelpRef). */
data class ComputerHelp(
    val botId: String,
    val threadId: String,
    val messageId: String,
    val site: String,
    /** cloud, vm, local or browser: which screen the person takes. */
    val place: String,
    /** A human check (captcha, 2FA prompt) rather than a sign-in. */
    val check: Boolean,
) {
    val inBrowser get() = place == "browser"

    companion object {
        fun from(o: JsonObject?): ComputerHelp? {
            o ?: return null
            return ComputerHelp(
                o.str("botId") ?: return null, o.str("threadId") ?: return null, o.str("messageId") ?: return null,
                o.str("site").orEmpty(), o.str("place") ?: "browser", o.bool("check") == true,
            )
        }
    }
}

/** A bot computer's control: whether a person holds it, and the bot's plea for help when it asked for one. */
data class ComputerControlState(val held: Boolean, val helpReason: String?, val help: ComputerHelp?) {
    /** The bot is waiting on the person and nobody has taken over yet. */
    val needsYou get() = !held && (help != null || !helpReason.isNullOrBlank())

    companion object {
        fun from(o: JsonObject): ComputerControlState =
            ComputerControlState(o.bool("held") == true, o.str("helpReason")?.takeIf { it.isNotBlank() }, ComputerHelp.from(o.obj("help")))

        /** The snapshot's `computerControl`: bot id → its state. */
        fun parseAll(o: JsonObject?): Map<String, ComputerControlState> =
            o?.entries?.mapNotNull { (id, v) -> (v as? JsonObject)?.let { id to from(it) } }?.toMap().orEmpty()
    }
}

/** The person hands a bot's computer back (POST /api/bots/:id/computer/control {action:"release"}). */
suspend fun WorkspaceClient.handBackComputer(botId: String) {
    request("POST", "/api/bots/$botId/computer/control", buildJsonObject { put("action", "release") })
}

/** What the pill under the bot's ask says. */
fun helpLine(botName: String, help: ComputerHelp?, reason: String?): String = when {
    help?.check == true -> "$botName needs you to pass a check${help.site.takeIf { it.isNotBlank() }?.let { " on $it" }.orEmpty()}"
    help != null && help.site.isNotBlank() -> "$botName needs you to sign in to ${help.site}"
    !reason.isNullOrBlank() -> reason
    else -> "$botName needs your help on its computer"
}

suspend fun WorkspaceClient.desktopLease(botId: String, lease: String, action: String): Boolean {
    require(botId.matches(Regex("[A-Za-z0-9_-]+")) && action in setOf("take", "check", "release"))
    val answer = request("POST", "/api/bots/$botId/computer/control", buildJsonObject {
        put("action", action)
        put("controlLeaseId", lease)
    }, timeoutMs = if (action == "check") 8_000L else 20_000L) as? JsonObject
    return answer?.bool(if (action == "release") "released" else "owned") == true
}
