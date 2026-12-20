package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * What an options card asks for, read from the request it carries (shared/wire.ts OptionCardData). Every kind is
 * answered on the one card route; the kind only changes how the card reads.
 */
enum class CardKind(val label: String) {
    Question("Question"),
    Permission("Permission"),
    Routine("Routine"),
    Webhook("Webhook"),
    Automation("Automation"),
    Model("Model change"),
    Skill("Skill"),
    Mcp("MCP server"),
    Profile("Profile change"),
    Purchase("Purchase"),
    Send("Sends outside"),
    AppAction("App action"),
    Computer("Your computer"),
    Quota("Usage limit"),
    Setup("Team setup"),
    ;

    companion object {
        fun of(card: JsonObject): CardKind = when {
            card.obj("routineRequest") != null -> Routine
            card.obj("webhookRequest") != null -> Webhook
            card.obj("appTriggerRequest") != null -> Automation
            card.obj("modelRequest") != null -> Model
            card.obj("skillRequest") != null -> Skill
            card.obj("mcpRequest") != null -> Mcp
            card.obj("profileRequest") != null -> Profile
            card.obj("teamSetupRequest") != null -> Setup
            card.obj("quotaSwitch") != null -> Quota
            card.obj("outboundRequest")?.bool("purchase") == true -> Purchase
            card.obj("outboundRequest") != null || card.obj("send") != null -> Send
            card.obj("appAction") != null -> AppAction
            card.obj("yourComputer") != null -> Computer
            card.str("tool") != null || card.str("requestType") == "permission" -> Permission
            else -> Question
        }
    }
}

/** The plain facts a card shows under its title, from the request it carries; never the raw input. */
data class CardFacts(
    val kind: CardKind,
    val lines: List<String>,
    val warnings: List<String>,
    /** Exact text the person approves (a skill's SKILL.md), shown on request. */
    val preview: String?,
    /** A change that applied without a person: shown as a receipt, not a question. */
    val autoApplied: Boolean,
    val undone: Boolean,
    /** Undo is offered where the server keeps what it replaced (shared ApprovalCard `undoable`). */
    val undoable: Boolean,
    /** A settled MCP change's own result line. */
    val result: String?,
) {
    companion object {
        private fun JsonObject.strings(key: String) = arr(key)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

        private fun verb(action: String?) = when (action) {
            "create" -> "Create"
            "update" -> "Change"
            "pause" -> "Pause"
            "resume" -> "Resume"
            "run_now" -> "Run now"
            "delete" -> "Delete"
            "enable" -> "Add"
            "remove" -> "Remove"
            else -> action?.replaceFirstChar { it.uppercase() }
        }

        fun of(card: JsonObject): CardFacts {
            val kind = CardKind.of(card)
            val lines = ArrayList<String>()
            val warnings = ArrayList<String>()
            var preview: String? = null
            var result: String? = null
            when (kind) {
                CardKind.Routine -> card.obj("routineRequest")?.obj("operation")?.let { op ->
                    val name = op.obj("routine")?.str("name") ?: op.obj("routine")?.str("title") ?: op.obj("changes")?.str("name")
                    lines += listOfNotNull(verb(op.str("action")), name).joinToString(" · ")
                    op.obj("forBot")?.str("name")?.let { lines += "For $it" }
                }
                CardKind.Webhook -> card.obj("webhookRequest")?.obj("operation")?.let { op ->
                    val name = op.obj("webhook")?.str("name") ?: op.obj("changes")?.str("name")
                    lines += listOfNotNull(verb(op.str("action")), name).joinToString(" · ")
                    op.obj("forBot")?.str("name")?.let { lines += "For $it" }
                }
                CardKind.Model -> card.obj("modelRequest")?.let { m ->
                    val to = m.obj("selection")
                    val from = m.obj("before")
                    val target = m.str("targetName")
                    if (to != null) lines += listOfNotNull(target, "${from?.str("model") ?: "current"} → ${to.str("model")}${to.str("effort")?.let { " ($it)" }.orEmpty()}").joinToString(": ")
                    m.str("reason")?.takeIf { it.isNotBlank() }?.let { lines += it }
                }
                CardKind.Skill -> card.obj("skillRequest")?.let { s ->
                    lines += listOfNotNull(verb(s.str("action")) ?: "Learn", s.str("name")).joinToString(" · ")
                    s.str("gist")?.takeIf { it.isNotBlank() }?.let { lines += it }
                    s.str("source")?.takeIf { it.isNotBlank() }?.let { lines += "From $it" }
                    warnings += s.strings("warnings")
                    preview = s.str("preview")
                }
                CardKind.Mcp -> card.obj("mcpRequest")?.let { m ->
                    lines += listOfNotNull(verb(m.str("action")), m.str("name")).joinToString(" · ")
                    result = m.obj("result")?.str("text")
                }
                CardKind.Purchase, CardKind.Send -> card.obj("outboundRequest")?.let { o ->
                    val calls = o.arr("calls")?.mapNotNull { (it as? JsonObject)?.str("label") }.orEmpty()
                    lines += calls.ifEmpty { listOfNotNull(o.str("app")?.let { "Through $it" }) }
                    if (kind == CardKind.Purchase) warnings += "This buys, books, subscribes or moves money."
                }
                CardKind.AppAction -> card.obj("appAction")?.let { a ->
                    lines += listOfNotNull("${a.str("action")} in ${a.str("app")}", a.str("target")).joinToString(": ")
                }
                CardKind.Computer -> card.obj("yourComputer")?.let { c ->
                    (c.str("app") ?: c.str("site"))?.let { lines += "Starts with $it" }
                }
                else -> Unit
            }
            card.str("held")?.takeIf { it.isNotBlank() }?.let { warnings += it }
            val skill = card.obj("skillRequest")
            val undoable = skill?.str("learnedBy") == "review" || card.obj("routineRequest")?.obj("operation")?.str("action") == "delete"
            return CardFacts(
                kind = kind,
                lines = lines.filter { it.isNotBlank() },
                warnings = warnings,
                preview = preview,
                autoApplied = card.bool("autoApplied") == true && card.str("answered") == "allow" && card.str("held") == null,
                undone = card.bool("undone") == true,
                undoable = undoable && card.str("requestId") != null,
                result = result,
            )
        }
    }
}

/** POST /api/threads/:id/undo {requestId}: undoes a change that applied without a person. */
suspend fun WorkspaceClient.undoCard(threadId: String, requestId: String) {
    request("POST", "/api/threads/${java.net.URLEncoder.encode(threadId, "UTF-8")}/undo", buildJsonObject { put("requestId", requestId) })
}
