package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

/** A turn that ended in an error, with the host's offer to run it again. */
internal data class TurnFailure(val message: String, val link: String?, val turn: String?, val attempts: Int,
    val models: List<ModelChoice>, val signIn: Boolean)

/** The account behind an agent has used up its plan until [resetsAt], when the host knows it. */
internal data class PlanLimit(val provider: String, val resetsAt: Long?, val agents: Int)

internal data class ContextUse(val used: Long, val window: Long, val compactAt: Double?, val estimated: Boolean,
    val parts: List<Pair<String, Long>>) {
    val share get() = (used.toDouble() / window).coerceIn(0.0, 1.0)
}

internal data class ContextState(val use: ContextUse?, val compacting: Boolean, val failed: Boolean, val before: Long?, val after: Long?)

internal data class AgentNotice(val failure: TurnFailure? = null, val limit: PlanLimit? = null, val suggestion: String? = null,
    val switchProblem: String? = null)

/**
 * What the host tells about an agent's current turn and does not keep in the chat. It lives as long as the connection:
 * the host repeats what still matters after a reconnect.
 */
internal class TurnNotices {
    val agents = MutableStateFlow<Map<String, AgentNotice>>(emptyMap())
    /** By agent, for its main chat. */
    val context = MutableStateFlow<Map<String, ContextState>>(emptyMap())
    /** By host thread, for an agent's other threads. */
    val threadContext = MutableStateFlow<Map<String, ContextState>>(emptyMap())

    /** The answer being written in a thread, by thread. The next read of the thread takes over from it. */
    val threadText = MutableStateFlow<Map<String, Pair<String, String>>>(emptyMap())
    /** agent-background-work-v1: since when each agent works on after its answer, by agent. */
    val background = MutableStateFlow<Map<String, BackgroundWork>>(emptyMap())

    private fun change(agent: String, edit: AgentNotice.() -> AgentNotice) = agents.update { all ->
        val next = (all[agent] ?: AgentNotice()).edit()
        if (next == AgentNotice()) all - agent else all + (agent to next)
    }

    fun dismiss(agent: String) = agents.update { it - agent }
    fun usedSuggestion(agent: String) = change(agent) { copy(suggestion = null) }

    private fun threadDelta(event: JsonObject) {
        if (event.text("itemType") !in setOf(null, "final_answer")) return
        val task = event.text("taskId") ?: return
        val message = event.text("messageId") ?: return
        val delta = event.text("delta") ?: return
        threadText.update { all ->
            val before = all[task]?.takeIf { it.first == message }?.second.orEmpty()
            all + (task to (message to (before + delta).takeLast(200_000)))
        }
    }

    fun event(event: JsonObject) {
        when (event.text("type")) {
            "agent-task-conversation-delta" -> return threadDelta(event)
            "agent-task-conversation" -> event.text("taskId")?.let { task -> threadText.update { it - task } }
        }
        val agent = (event.text("agentId") ?: event.text("botId"))?.takeIf(identifier::matches) ?: return
        when (event.text("type")) {
            "turn-started" -> dismiss(agent)
            "turn-completed" -> if (event.text("status") == "completed") change(agent) { copy(failure = null, limit = null, switchProblem = null) }
            "error" -> {
                val message = event.text("message")?.hostText() ?: return
                change(agent) { copy(failure = event.failure(message)) }
            }
            "usage-limit-reached" -> change(agent) {
                copy(limit = PlanLimit(event.text("provider").orEmpty(), (event["resetsAt"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 },
                    (event["agentCount"] as? JsonPrimitive)?.intOrNull ?: 1))
            }
            "prompt-suggestion" -> event.text("text")?.trim()?.takeIf { it.length in 1..2_000 }?.let { text -> change(agent) { copy(suggestion = text) } }
            "model-switch-error" -> {
                val model = event.text("model")?.hostText() ?: return
                change(agent) { copy(switchProblem = "Could not switch to $model. ${event.text("reason")?.hostText().orEmpty()}".trim()) }
            }
        }
    }

    private fun JsonObject.failure(message: String): TurnFailure {
        val retry = get("retry") as? JsonObject
        val models = retry.objects("models").take(4).mapNotNull { row ->
            runCatching { ModelChoice(row.string("provider"), row.string("model"), row.text("providerAccountId")).apply { validate() } }.getOrNull()
        }
        return TurnFailure(message, text("link")?.takeIf { it.startsWith("https://") && it.length <= 2_048 }, retry?.text("turnId")?.takeIf(identifier::matches),
            (retry?.get("attempts") as? JsonPrimitive)?.intOrNull ?: 0, models, retry?.text("cause") == "sign-in")
    }

    fun runtime(snapshot: JsonObject) {
        if ("backgroundWork" in snapshot) background.value = snapshot.backgroundWork()
        if ("contextStates" in snapshot) context.value = snapshot.objects("contextStates").mapNotNull { row ->
            (row.text("agentId") ?: row.text("botId"))?.let { it to row.contextState() }
        }.toMap()
        if ("threadContextStates" in snapshot) threadContext.value = snapshot.objects("threadContextStates").mapNotNull { row ->
            row.text("threadId")?.let { it to row.contextState() }
        }.toMap()
    }

    private fun JsonObject.contextState(): ContextState {
        val usage = get("usage") as? JsonObject
        val compaction = get("compaction") as? JsonObject
        fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it >= 0 }
        val window = usage?.number("windowTokens")?.toLong() ?: 0
        val used = usage?.number("usedTokens")?.toLong()
        return ContextState(
            if (usage == null || used == null || window <= 0) null
            else ContextUse(used, window, usage.number("autoCompactAt")?.takeIf { it <= 1 }, usage["estimated"] == JsonPrimitive(true),
                usage.objects("categories").mapNotNull { row -> row.text("category")?.let { name -> row.number("tokens")?.let { name to it.toLong() } } }),
            compaction?.text("status") == "running", compaction?.text("status") == "failed",
            compaction?.number("beforeTokens")?.toLong(), compaction?.number("afterTokens")?.toLong())
    }
}

internal val contextParts = mapOf("systemPrompt" to "Instructions", "memoryFiles" to "Memory", "tools" to "Tools", "skills" to "Skills",
    "toolResults" to "Tool results", "messages" to "Messages", "other" to "Other")

/** Work that an agent left running after its answer, such as a command in the background. */
internal data class BackgroundWork(val agent: String, val task: String?, val since: Long)
internal fun JsonObject.backgroundWork(): Map<String, BackgroundWork> = objects("backgroundWork").mapNotNull { row ->
    val agent = row.text("botId")?.takeIf(identifier::matches) ?: return@mapNotNull null
    val since = (row["since"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it > 0 } ?: return@mapNotNull null
    BackgroundWork(agent, row.text("taskId")?.takeIf(identifier::matches), since.toLong())
}.groupBy { it.agent }.mapValues { (_, rows) -> rows.minBy { it.since } }
