package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// team-api-routes.ts remoteScreen and remote-desktop-setup-v1.ts: the screen of the computer that runs the server.
internal const val REMOTE_SCREEN = "/v1/remote-screen"
internal class ScreenDisplay(val id: String, val label: String, val width: Int, val height: Int)
internal class ScreenSession(val id: String, val grant: String, val platform: String, val displays: List<ScreenDisplay>, val display: String?)

private fun JsonObject.displays() = rows("displays").map { ScreenDisplay(it.string("id"), it.string("label"), it.count("width").toInt(), it.count("height").toInt()) }

internal suspend fun IntegrationSession.openScreen(): ScreenSession {
    if (!can("remote-desktop")) throw RpcFailure.Unsupported()
    val host = call(Route("GET", "$REMOTE_SCREEN/capabilities")).obj()
    if (host["ready"] != JsonPrimitive(true)) throw BrowserFailure("This server isn’t set up to share its screen. " + screenSetup().orEmpty())
    val session = call(Route("POST", "$REMOTE_SCREEN/sessions"), emptyBody, write = true).obj()
    val id = segment(session.string("id"))
    return ScreenSession(id, session.string("viewerGrant"), host.string("platform"), session.displays(), session.text("selectedDisplayId"))
}
internal suspend fun IntegrationSession.closeScreen(id: String) = done { call(Route("DELETE", "$REMOTE_SCREEN/sessions/${segment(id)}"), write = true) }
internal suspend fun IntegrationSession.showDisplay(id: String) = done { call(Route("PUT", "$REMOTE_SCREEN/display"), buildJsonObject { put("displayId", id) }, write = true) }
/** The host answers these with nothing at all. */
private suspend fun done(run: suspend () -> Unit) { try { run() } catch (_: RpcFailure.Malformed) { /* An empty answer. */ } }

/** What stands in the way on the server's computer, in words, or null when it doesn't say. */
internal suspend fun IntegrationSession.screenSetup(): String? = runCatching {
    if (!can("remote-desktop-setup")) return null
    val setup = call(Route("POST", "$REMOTE_SCREEN/setup"), emptyBody).obj()
    setup.text("message")?.hostText() ?: when {
        setup.text("screenRecording") == "blocked" -> "Allow screen recording for OpenBot in the computer’s privacy settings."
        setup.text("accessibility") == "blocked" -> "Allow OpenBot to control the computer in its accessibility settings."
        setup.text("displays") == "unavailable" -> "The computer has no screen turned on."
        setup.text("guiSession") == "blocked" || setup.text("guiSession") == "unavailable" -> "Nobody is signed in at the computer."
        setup["restartRequired"] == JsonPrimitive(true) -> "Restart OpenBot on the computer to finish the setup."
        else -> null
    }
}.getOrNull()

/** Only what the viewer of this one session loads. Everything else on the server stays out of the page's reach. */
internal fun screenPath(session: String, path: String): String? {
    val base = "$REMOTE_SCREEN/sessions/$session"
    val plain = path.substringBefore('?')
    if (".." in plain || !plain.startsWith("$base/")) return null
    return path.takeIf { Regex("viewer|authorize|viewer-state|moonlight(/[A-Za-z0-9_./-]*)?").matches(plain.removePrefix("$base/")) }
}

/** Points the viewer's own addresses at this phone's proxy, in plain text and in scripts. */
internal fun throughProxy(text: String, prefix: String): String {
    val escaped = REMOTE_SCREEN.replace("/", "\\/")
    return text.replace(escaped, prefix.replace("/", "\\/") + escaped).replace(REMOTE_SCREEN, prefix + REMOTE_SCREEN)
}

internal class ScreenState(val state: String, val direct: Boolean?, val message: String?)
internal fun screenState(body: JsonElement): ScreenState? = (body as? JsonObject)?.takeIf { it.text("source") == "openbot-moonlight" && it.text("type") == "viewer-state" }?.let {
    ScreenState(it.text("state")?.takeIf { state -> state in setOf("connecting", "connected", "error") } ?: return null, when (it.text("transport")) { "p2p" -> true; "relay" -> false; else -> null }, it.text("message")?.hostText())
}

/** Which key of a US keyboard writes [character], and whether Shift is held for it. Null when none does. */
internal fun screenKey(character: Char): Pair<String, Boolean>? = when (character) {
    ' ' -> "Space" to false; '\n' -> "Enter" to false; '\t' -> "Tab" to false
    in 'a'..'z' -> "Key${character.uppercase()}" to false
    in 'A'..'Z' -> "Key$character" to true
    in '0'..'9' -> "Digit$character" to false
    else -> ")!@#$%^&*(".indexOf(character).takeIf { it >= 0 }?.let { "Digit$it" to true }
        ?: listOf("-_Minus", "=+Equal", "[{BracketLeft", "]}BracketRight", "\\|Backslash", ";:Semicolon", "'\"Quote", ",<Comma", ".>Period", "/?Slash", "`~Backquote")
            .firstOrNull { it.indexOf(character) in 0..1 }?.let { it.drop(2) to (it[1] == character) }
}
