package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// ipc-dashboard.ts and ipc-dashboard-pages.ts: what agents put on the server's dashboard. Agents write it; people arrange it.
internal const val DASHBOARD = "dashboard-v1"
internal const val DASHBOARD_PAGES = "dashboard-pages-v1"
/** The parts of a card that the host leaves out for a client that doesn't name them. */
internal val dashboardExtras = setOf(DASHBOARD, DASHBOARD_PAGES, "dashboard-number-forms-v1", "dashboard-sparkline-v1", "dashboard-refresh-v1", "dashboard-buttons-v1", "dashboard-card-tabs-v1")

internal sealed interface CardBody {
    class Chart(val source: String) : CardBody { val spec by lazy { parseChart(source) } }
    class Stat(val value: String, val caption: String?, val change: String?, val direction: String, val good: Boolean?, val trend: List<Double>, val spark: String?, val labels: List<String>,
        val progress: Double?, val most: Double, val ring: Boolean) : CardBody
    class Numbers(val items: List<Pair<String, String>>) : CardBody
    class Text(val text: String) : CardBody
}
internal class CardButton(val label: String, val message: String, val primary: Boolean)
internal class DashCard(val id: String, val agent: String, val title: String, val body: CardBody, val cols: Int, val rows: Int, val request: String?, val buttons: List<CardButton>, val every: Long?, val failure: String?, val tab: String?, val updated: Long?)
internal class Dashboard(val revision: Long, val cards: List<DashCard>, val tabs: List<Pair<String, String>>)

internal fun JsonObject.dashCard(): DashCard {
    val body = record("body")
    fun numbers(value: JsonElement?) = (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }
    return DashCard(string("id"), string("agentId"), string("title"), when (body.string("kind")) {
        "chart" -> CardBody.Chart(body.string("source"))
        "stat" -> {
            val change = body["change"] as? JsonObject; val spark = body["sparkline"] as? JsonObject; val progress = body["progress"] as? JsonObject
            CardBody.Stat(body.string("value"), body.text("caption"), change?.string("text"), change?.text("direction") ?: "flat", when (change?.text("tone")) { "good" -> true; "bad" -> false; else -> null },
                numbers(body["trend"]), spark?.let { it.text("variant") ?: "area" }, (spark?.get("labels") as? JsonArray).orEmpty().map { it.jsonPrimitive.content },
                numbers(JsonArray(listOfNotNull(progress?.get("value")))).firstOrNull(), numbers(JsonArray(listOfNotNull(progress?.get("max")))).firstOrNull() ?: 100.0, progress?.text("shape") == "ring")
        }
        "numbers" -> CardBody.Numbers(body.rows("items").map { it.string("value") to it.string("label") })
        // A kind from a later host still shows what words it has.
        else -> CardBody.Text(body.text("text").orEmpty())
    }, count("cols").toInt(), count("rows").toInt(), text("request"), if (get("buttons") == null) emptyList() else rows("buttons").map { CardButton(it.string("label"), it.string("message"), it["primary"] == JsonPrimitive(true)) },
        (get("refresh") as? JsonObject)?.count("everySeconds"), (get("refresh") as? JsonObject)?.text("failure"), text("tabId"), text("updatedAt")?.millis())
}
internal fun JsonObject.dashboard() = Dashboard(count("revision"), rows("cards").map { it.dashCard() }, if (get("tabs") == null) emptyList() else rows("tabs").map { it.string("id") to it.string("name") })
internal suspend fun IntegrationSession.dashboard() = ask(DASHBOARD, "dashboard").obj().dashboard()
internal suspend fun IntegrationSession.changeDashboard(type: String, body: JsonObjectBuilder.() -> Unit) =
    ask(DASHBOARD, "dashboard/actions", buildJsonObject { put("type", type); body() }, true).obj().dashboard()
/** False when the card's own program failed: the card then keeps its old numbers and says why. */
internal suspend fun IntegrationSession.refreshCard(id: String) = ask("dashboard-refresh-v1", "dashboard/refresh", buildJsonObject { put("cardId", id) }, true, 120_000).obj().flag("ok")
internal val refreshFailures = mapOf("exit" to "Its program stopped with an error.", "timeout" to "Its program took too long.", "output" to "Its program’s answer couldn’t be read.", "start" to "Its program couldn’t start.")

internal class DashPage(val id: String, val agent: String, val title: String, val icon: String?, val isHtml: Boolean, val sources: List<String>, val next: Long?, val link: String?, val published: String?, val locked: Boolean, val outdated: Boolean, val updated: String,
    val html: String?, val markdown: String?)
internal class DashPages(val pages: List<DashPage>, val main: String?, val canPublish: Boolean)
private fun JsonObject.dashPage() = DashPage(string("id"), string("agentId"), string("title"), text("icon"), get("html").let { it == JsonPrimitive(true) || it is JsonPrimitive && it.isString }, (get("sources") as? JsonArray).orEmpty().map { it.jsonPrimitive.content }, text("nextRefreshAt")?.millis(),
    text("publicUrl")?.takeIf { it.startsWith("https://") }, text("publishedAt"), get("protected") == JsonPrimitive(true), get("publicOutdated") == JsonPrimitive(true), string("updatedAt"), (get("html") as? JsonPrimitive)?.takeIf { it.isString }?.content, text("markdown"))
internal fun JsonObject.dashPages() = DashPages(rows("pages").map { it.dashPage() }, text("mainPageId"), get("canPublish") == JsonPrimitive(true))
internal suspend fun IntegrationSession.dashPages() = ask(DASHBOARD_PAGES, "dashboard/pages").obj().dashPages()
/** Null when the page is gone. */
internal suspend fun IntegrationSession.dashPage(id: String) = (ask(DASHBOARD_PAGES, "dashboard/pages/read", buildJsonObject { put("pageId", id) }).obj()["page"] as? JsonObject)?.dashPage()
internal suspend fun IntegrationSession.changePage(type: String, id: String, wait: Long = 30_000, body: JsonObjectBuilder.() -> Unit = {}) =
    ask(DASHBOARD_PAGES, "dashboard/pages/actions", buildJsonObject { put("type", type); put("pageId", id); body() }, true, wait).obj().dashPages()

/** One answer a page offers: a link to `action:…`. */
internal class PageChoice(val action: String, val label: String, val subject: String)
private val ACTION = Regex("\\[([^\\]\\n]+)]\\(\\s*<?action:([^)\\s>]+)>?\\s*\\)")
internal fun pageAction(url: String): String? = url.takeIf { it.startsWith("action:") }?.drop(7)?.let { runCatching { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) }?.trim()?.takeIf { it.length in 1..120 }
/** What an answer is about: the words on its line, or nothing when two lines offer the same answer. */
internal fun pageChoice(markdown: String, action: String): PageChoice {
    val lines = markdown.lines().filter { line -> ACTION.findAll(line).any { pageAction("action:" + it.groupValues[2]) == action } }.distinct()
    val label = lines.firstOrNull()?.let { line -> ACTION.findAll(line).first { pageAction("action:" + it.groupValues[2]) == action }.groupValues[1] } ?: action
    val cells = lines.singleOrNull()?.replace(ACTION, "")?.split("|")?.map { it.trim().replace(Regex("^([-*+]|\\d+[.)])\\s+"), "").replace(Regex("[*_`]"), "").trim() }?.filter(String::isNotEmpty).orEmpty()
    return PageChoice(action, label, (cells.firstOrNull { cell -> cell.any(Char::isLetter) } ?: cells.firstOrNull()).orEmpty().take(200))
}
/** The words sent to the page's agent. It gets the page's id, so that it changes this page and no other. */
internal fun pageRequest(page: DashPage, choices: List<PageChoice>, request: String) = buildString {
    append("About the dashboard page “").append(page.title).append("” (page ID: ").append(page.id).append(")")
    for (choice in choices) {
        append("\n\n")
        if (choice.subject.isNotEmpty()) append("> ").append(choice.subject).append("\n")
        append("My answer: ").append(choice.label).append(" (action: ").append(choice.action).append(")")
    }
    if (request.isNotBlank()) append("\n\n").append(request.trim())
}
