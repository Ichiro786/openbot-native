package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.async
import kotlinx.serialization.json.*

// What the host writes into a chat about itself: a system row whose item type says what happened.

private val pageEvent = Regex("dashboard-page:(created|updated|shown):([A-Za-z0-9_-]{1,128})")
private val skillAsk = Regex("skill-suggestion:(create|update):?(local-skill-[0-9a-f-]{36})?")
private val skillDone = Regex("skill-event:(created|revised|installed):([^:]{1,128}):[0-9]{1,9}")
private val routineDone = Regex("routine-event:(created|updated|deleted):.{1,128}")
private val routineRun = Regex("routine-run-event:(running|needs-attention|succeeded|failed|interrupted|cancelled):([^:]{1,128}):([^:]{1,128})")
private val widgetDone = Regex("custom-widget:(created|updated):.{1,128}")
private val siteDone = Regex("hosted-site-event:([a-z-]{1,40}):([a-z-]{1,40}):([^:]{1,128})")
/** Item types whose text already says what happened. True marks the ones that need someone's attention. */
private val spoken = listOf("no-answer-notice" to true, "turn-failure-notice" to true, "sign-in-failure:" to true, "routine-paused:" to true, "google-apps-stop:" to true,
    "model-switch:" to false, "channel-change" to false, "vault-change" to false, "plan-continuation" to false, "instructions-change" to false)

private fun JsonObject.system() = text("author") == "system" && text("source") == "system" && text("status") == "completed"

/** Rows that a later one replaces: only the newest word on a routine's run or a site's publishing is shown. */
internal fun eventKey(row: JsonObject): String? = if (!row.system()) null else row.text("itemType")?.let { item ->
    routineRun.matchEntire(item)?.let { "run:${it.groupValues[3]}" } ?: siteDone.matchEntire(item)?.let { "site:${it.groupValues[3]}" }
}

internal fun JsonObject.eventCard(): JsonObject? {
    if (!system()) return null
    val item = text("itemType") ?: return null
    val said = text("text")?.trim().orEmpty()
    fun notice(icon: String, words: String, problem: Boolean = false) = if (words.isBlank()) null else buildJsonObject { put("kind", "notice"); put("icon", icon); put("text", words.take(600)); if (problem) put("problem", true) }
    fun named(words: String) = said.takeIf(String::isNotEmpty)?.let { "$words “${it.take(200)}”" }.orEmpty()
    pageEvent.matchEntire(item)?.let { match ->
        return buildJsonObject { put("kind", "dashboard-page"); put("action", match.groupValues[1]); put("pageId", match.groupValues[2]); put("title", said.ifEmpty { "Dashboard page" }.take(200)) }
    }
    skillAsk.matchEntire(item)?.let { match ->
        val name = (this["skillSuggestion"] as? JsonObject)?.text("name")?.trim()?.take(200)
        if (name.isNullOrEmpty() || said.isEmpty() || (match.groupValues[1] == "update") != match.groupValues[2].isNotEmpty()) return null
        return buildJsonObject { put("kind", "skill-suggestion"); put("action", match.groupValues[1]); put("name", name); put("question", said.take(2_000)) }
    }
    skillDone.matchEntire(item)?.let { return notice("skill", named(when (it.groupValues[1]) { "created" -> "Made the skill"; "revised" -> "Improved the skill"; else -> "Installed the skill" })) }
    routineDone.matchEntire(item)?.let { return notice("routine", named(when (it.groupValues[1]) { "created" -> "Made the routine"; "updated" -> "Changed the routine"; else -> "Deleted the routine" })) }
    widgetDone.matchEntire(item)?.let { return notice("widget", named(if (it.groupValues[1] == "created") "Made the widget" else "Changed the widget")) }
    routineRun.matchEntire(item)?.let { match ->
        val state = match.groupValues[1]
        return notice("routine", named(when (state) { "running" -> "Running the routine"; "needs-attention" -> "This routine needs you:"; "succeeded" -> "Ran the routine"; "failed" -> "This routine failed:"; "interrupted" -> "This routine was interrupted:"; else -> "Cancelled the routine" }), state in setOf("failed", "needs-attention"))
    }
    siteDone.matchEntire(item)?.let { match ->
        val site = runCatching { Json.parseToJsonElement(said).obj() }.getOrNull() ?: return null
        val name = site.text("hostname") ?: site.text("title") ?: return null
        val state = match.groupValues[2]
        return notice("site", when { state == "failed" -> "Couldn't ${match.groupValues[1].replace('-', ' ')} $name"; state == "running" -> "Working on $name"; state != "succeeded" -> "Stopped working on $name"; match.groupValues[1] == "delete" -> "Took $name offline"; else -> "$name is online" }, state == "failed")
    }
    if (item == "context-reset") return notice("reset", "Cleared the context. The agent no longer sees what is above this line")
    if (item == "usage-reading") return usageCard(said)
    val (_, problem) = spoken.firstOrNull { (name, _) -> item == name || name.endsWith(':') && item.startsWith(name) } ?: return null
    // The host moves a plan along by itself; only the word that it stopped is for the person.
    if (item == "plan-continuation" && text("id")?.endsWith(":plan-stopped") != true) return null
    return notice("info", said, problem || item.startsWith("model-switch:") && !item.endsWith("-ended"))
}

/** How much of each plan's limits is used, as read when the agent was asked. */
private fun usageCard(text: String): JsonObject? {
    val limits = runCatching { Json.parseToJsonElement(text).obj().rows("limits") }.getOrNull() ?: return null
    val rows = limits.take(12).flatMap { limit ->
        listOf("primary", "secondary", "tertiary").mapNotNull { slot ->
            val window = limit[slot] as? JsonObject ?: return@mapNotNull null
            val used = (window["usedPercent"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val minutes = (window["windowDurationMins"] as? JsonPrimitive)?.longOrNull
            val span = when { minutes == null -> null; minutes % 10_080 == 0L -> if (minutes == 10_080L) "week" else "${minutes / 10_080} weeks"; minutes % 1_440 == 0L -> "${minutes / 1_440} days"; minutes % 60 == 0L -> "${minutes / 60} hours"; else -> "$minutes minutes" }
            buildJsonObject {
                put("label", listOfNotNull(limit.string("id").replaceFirstChar(Char::uppercase), span).joinToString(" · ").take(80)); put("used", used.coerceIn(0.0, 100.0))
                (window["resetsAt"] as? JsonPrimitive)?.longOrNull?.let { put("resets", it) }
            }
        }
    }
    return if (rows.isEmpty()) null else buildJsonObject { put("kind", "usage"); put("rows", JsonArray(rows)) }
}

/** Keeps a workflow that the agent offered to learn. False when it has to be asked in the chat instead. */
internal suspend fun IntegrationSession.keepSkill(agent: String, message: String): Boolean =
    ask("skill-learning-v1", "skill-suggestions/save", buildJsonObject { put("agentId", segment(agent)); put("messageId", message) }, true, 60_000).obj().flag("saved")

// ---- Tags. `@[Name](kind:id)` names an agent, a skill, an app, a browser tab, a thread or a quote.

internal class ChatTag(val kind: String, val name: String, val id: String)
private val tagPattern = Regex("""@\[([^]\r\n]+)]\((agent|skill|mcp|quote|tab|thread)(\+uri)?:([^)\r\n]+)\)""")
private fun decoded(text: String) = runCatching { java.net.URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)
private fun encoded(text: String) = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")

/** The words of a message with its tags as a person reads them. */
internal fun readTags(text: String): String = if ("@[" !in text) text else tagPattern.replace(text) { match ->
    val coded = match.groupValues[3].isNotEmpty()
    val name = if (coded) decoded(match.groupValues[1]) else match.groupValues[1]
    when (match.groupValues[2]) {
        "quote" -> {
            val start = match.range.first; val end = match.range.last + 1
            val before = if (start == 0 || text.startsWith("\n\n", start - 2)) "" else if (text[start - 1] == '\n') "\n" else "\n\n"
            val after = if (end >= text.length || text.startsWith("\n\n", end)) "" else if (text[end] == '\n') "\n" else "\n\n"
            before + name.lines().joinToString("\n") { "> $it" } + after
        }
        "tab", "thread" -> name
        else -> "@$name"
    }
}

internal fun writeTag(tag: ChatTag): String {
    val unsafe = if (tag.kind in setOf("agent", "skill", "mcp")) "]\r\n" else "[]\\`<\r\n"
    val plain = tag.name.none { it in unsafe } && tag.id.none { it in ")\r\n" }
    return if (plain) "@[${tag.name}](${tag.kind}:${tag.id})" else "@[${encoded(tag.name)}](${tag.kind}+uri:${encoded(tag.id)})"
}

/** A name short enough for a tag, on one line. */
internal fun tagName(name: String): String = name.replace(Regex("\\s+"), " ").trim().let { if (it.length > 80) it.take(79).trimEnd() + "…" else it }

internal class TagChoice(val tag: ChatTag, val detail: String)

/** What an @ can name in an agent's chat besides agents: its open tabs, other threads, skills and the server's apps. */
internal suspend fun IntegrationSession.tagChoices(agent: String, thread: String?): List<TagChoice> = kotlinx.coroutines.coroutineScope {
    suspend fun <T> tried(run: suspend () -> List<T>): List<T> = try { run() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
    val tabs = async { tried { browserTabs(agent, null) }.map { TagChoice(ChatTag("tab", tagName(it.label), it.id), it.host.orEmpty()) } }
    val threads = async { tried { tasks(agent) }.filter { it.id != thread && it.title.isNotBlank() }.sortedByDescending { it.updated }.map { TagChoice(ChatTag("thread", tagName(it.title), it.id), "Thread") } }
    val skills = async { tried { agentSkills(agent).installed }.filter { it["enabled"] != JsonPrimitive(false) && it.text("state") != "needs-repair" && it.text("problem") == null }.map { TagChoice(ChatTag("skill", it.string("name"), it.string("skillId")), it.text("description").orEmpty()) } }
    val apps = async { tried { mcpServers() }.filter { it.enabled }.map { TagChoice(ChatTag("mcp", it.name, it.id), "App") } }
    tabs.await().asReversed() + threads.await() + skills.await() + apps.await()
}
