package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class TurnNoticesTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private val notices = TurnNotices()

    @Test fun aFailedTurnCanRunAgainUntilTheNextTurnStarts() {
        notices.event(json("""{"type":"error","botId":"a","code":"x","message":"The model stopped","link":"javascript:alert(1)",
            "retry":{"turnId":"turn","attempts":2,"models":[{"provider":"codex","model":"gpt-5"},{"provider":"NOT VALID","model":"x"}]}}"""))
        val failure = checkNotNull(notices.agents.value["a"]?.failure)
        assertEquals("turn", failure.turn)
        assertEquals(listOf("gpt-5"), failure.models.map { it.model })
        assertNull(failure.link)
        notices.event(json("""{"type":"turn-started","agentId":"a","threadId":"t","turnId":"next"}"""))
        assertTrue(notices.agents.value.isEmpty())
    }

    @Test fun limitsAndSuggestionsStayApart() {
        notices.event(json("""{"type":"usage-limit-reached","agentId":"a","provider":"codex","resetsAt":1766300000000,"agentCount":3}"""))
        notices.event(json("""{"type":"prompt-suggestion","agentId":"a","threadId":"t","turnId":"u","text":" Run the tests "}"""))
        assertEquals("Run the tests", notices.agents.value["a"]?.suggestion)
        notices.usedSuggestion("a")
        assertEquals(3, notices.agents.value["a"]?.limit?.agents)
    }

    @Test fun contextComesFromTheRuntimeSnapshot() {
        notices.runtime(json("""{"contextStates":[{"botId":"a","threadId":"t","usage":{"usedTokens":50,"windowTokens":200,"autoCompactAt":0.8,"nativeManaged":false,
            "categories":[{"category":"tools","tokens":20}]},"compaction":{"id":"c","startedAt":1,"status":"running"}}],
            "threadContextStates":[{"botId":"a","threadId":"x","usage":null,"compaction":null}]}"""))
        val state = checkNotNull(notices.context.value["a"])
        assertEquals(0.25, state.use!!.share, 0.001)
        assertEquals(listOf("tools" to 20L), state.use!!.parts)
        assertTrue(state.compacting)
        assertNull(notices.threadContext.value["x"]?.use)
        notices.runtime(json("{}"))
        assertEquals(1, notices.context.value.size)
    }

    @Test fun plansAndSubagentsBecomeCards() {
        val plan = checkNotNull(json("""{"author":"assistant","itemType":"plan","plan":{"explanation":"Why","steps":[
            {"id":"1","text":"Read","status":"completed"},{"id":"2","text":"Write","activeText":"Writing","status":"inProgress"}]}}""").workCard())
        assertEquals("Plan · 1 of 2", plan.text("title"))
        assertEquals(listOf("Read", "Writing"), plan.rows("steps").map { it.text("text") })
        val helpers = checkNotNull(json("""{"author":"assistant","itemType":"subagents","subagents":[{"id":"s","title":"Search","agentType":null,"prompt":"Find","status":"running",
            "startedAt":"","endedAt":null,"steps":[{"id":"x","kind":"tool","text":"Opened a page"}],"error":null}]}""").workCard())
        assertEquals("1 subagent · 1 working", helpers.text("title"))
        assertNull(json("""{"author":"user","itemType":"plan","plan":{"steps":[]}}""").workCard())
    }

    // agent-background-work-v1.ts v1Entries: botId, taskId and since in milliseconds.
    @Test fun backgroundWorkKeepsTheOldestEntryOfEachAgent() {
        val snapshot = Json.parseToJsonElement("""{"backgroundWork":[{"botId":"a","taskId":null,"since":1767000000000},{"botId":"a","taskId":"t","since":1766000000000},
            {"botId":"b","taskId":null,"since":"soon"},{"botId":"../x","taskId":null,"since":1}]}""").jsonObject
        val work = snapshot.backgroundWork()
        assertEquals(setOf("a"), work.keys)
        assertEquals(BackgroundWork("a", "t", 1_766_000_000_000), work["a"])
        val fresh = TurnNotices()
        fresh.runtime(snapshot)
        assertEquals(work, fresh.background.value)
        fresh.runtime(Json.parseToJsonElement("""{"backgroundWork":[]}""").jsonObject)
        assertTrue(fresh.background.value.isEmpty())
    }
}
