package io.github.ichiro786.openbotnative

import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ChatEventsTest {
    private fun row(item: String, text: String, more: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("id", "m"); put("author", "system"); put("source", "system"); put("status", "completed"); put("itemType", item); put("text", text); more()
    }
    private fun JsonObject?.words() = this?.text("text")

    @Test fun `a dashboard page and a skill offer become cards`() {
        val page = row("dashboard-page:created:page_1", "Sales").eventCard()!!
        assertEquals(listOf("dashboard-page", "created", "page_1", "Sales"), listOf("kind", "action", "pageId", "title").map { page.text(it) })
        val skill = row("skill-suggestion:create", "Save this as a skill?") { putJsonObject("skillSuggestion") { put("name", "Weekly report") } }.eventCard()!!
        assertEquals("Weekly report", skill.text("name"))
        assertNull(row("skill-suggestion:create", "Save this?").eventCard())
        assertNull(row("skill-suggestion:update", "Update?") { putJsonObject("skillSuggestion") { put("name", "X") } }.eventCard())
    }

    @Test fun `notices say what happened and which ones need someone`() {
        assertEquals("Made the skill “Taxes”", row("skill-event:created:s1:1", "Taxes").eventCard().words())
        val failed = row("routine-run-event:failed:r:run1", "Morning brief").eventCard()!!
        assertEquals("This routine failed: “Morning brief”", failed.words())
        assertEquals(JsonPrimitive(true), failed["problem"])
        assertEquals("notes.example.app is online", row("hosted-site-event:publish:succeeded:op", """{"siteId":"s","title":"Notes","hostname":"notes.example.app","url":"https://notes.example.app"}""").eventCard().words())
        assertNull(row("model-switch:usage-limit-ended", "Back on the usual model").eventCard()!!["problem"])
        assertNotNull(row("model-switch:usage-limit", "Switched").eventCard()!!["problem"])
        assertNull(row("plan-continuation", "Next step").eventCard())
        assertNull(row("something-new:1", "What is this").eventCard())
        assertNull(JsonObject(row("no-answer-notice", "x") + ("author" to JsonPrimitive("assistant"))).eventCard())
    }

    @Test fun `only the newest word on a run is kept`() {
        assertEquals("run:run1", eventKey(row("routine-run-event:running:r:run1", "A")))
        assertEquals("run:run1", eventKey(row("routine-run-event:succeeded:r:run1", "A")))
        assertNull(eventKey(row("context-reset", "")))
    }

    @Test fun `plan limits are read from the host's own text`() {
        val card = row("usage-reading", """{"limits":[{"id":"codex","primary":{"usedPercent":41.5,"windowDurationMins":300,"resetsAt":1767100000},"secondary":{"usedPercent":120,"windowDurationMins":10080,"resetsAt":null}}]}""").eventCard()!!
        val rows = card["rows"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Codex · 5 hours", "Codex · week"), rows.map { it.text("label") })
        assertEquals(100.0, rows[1]["used"]!!.jsonPrimitive.double, 0.0)
        assertNull(row("usage-reading", "nonsense").eventCard())
    }

    @Test fun `tags read as words and survive odd names`() {
        assertEquals("Ask @Ada to use @Taxes in My tab", readTags("Ask @[Ada](agent:a1) to use @[Taxes](skill:s) in @[My tab](tab:7)"))
        assertEquals("Look:\n\n> one\n> two\n\nok", readTags("Look: @[one%0Atwo](quote+uri:m1) ok".replace(": @", ":@").replace(") ok", ")ok")))
        val odd = ChatTag("thread", "Fix [a] `b` & 100% — ü", "t)1")
        val wire = writeTag(odd)
        assertTrue(wire.startsWith("@[Fix%20%5Ba%5D%20%60b%60%20%26%20100%25%20%E2%80%94%20%C3%BC](thread+uri:t%291"))
        assertEquals(odd.name, readTags(wire))
        assertEquals("@[Ada](agent:a1)", writeTag(ChatTag("agent", "Ada", "a1")))
        assertEquals("mail me@[home]", readTags("mail me@[home]"))
    }
}
