package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationRulesTest {
    // Shaped by packages/contracts/src/team-protocol/notification-rules-v1.ts at v0.97.0.
    private val wire = Json.parseToJsonElement("""{"saved":true,
        "defaults":{"kinds":["input","approval","reply","channel","later-kind"],"phoneOnlyWhenAway":true,"awayAfterSeconds":30,"updatedAt":7,"onlyMyAgents":true},
        "exceptions":[
          {"scope":"agent","id":"quiet","level":"default","kinds":[],"devices":{"computer":true,"phone":true},"mute":{"until":2000}},
          {"scope":"agent","id":"needs","level":"needs-me","kinds":[],"devices":{"computer":true,"phone":true},"mute":null},
          {"scope":"channel","id":"ops","level":"nothing","kinds":[],"devices":{"computer":true,"phone":true},"mute":null},
          {"scope":"agent","id":"desk","level":"all","kinds":[],"devices":{"computer":true,"phone":false},"mute":null},
          {"scope":"agent","id":"picked","level":"custom","kinds":["failed"],"devices":{"computer":true,"phone":true},"mute":null}],
        "otherMembersAgentIds":["theirs"]}""").jsonObject
    private val rules = NoticeRulesSnapshot.from(wire)

    @Test fun followsTheHostsOwnRules() {
        assertTrue(rules.allows("reply", "any", null, 1000))
        assertFalse(rules.allows("failed", "any", null, 1000))
        assertFalse(rules.allows("reply", "theirs", null, 1000))
        // A mute ends by itself, and never holds back a question.
        assertFalse(rules.allows("reply", "quiet", null, 1000))
        assertTrue(rules.allows("input", "quiet", null, 1000))
        assertTrue(rules.allows("reply", "quiet", null, 2001))
        assertFalse(rules.allows("reply", "needs", null, 1000))
        assertTrue(rules.allows("sign-in", "needs", null, 1000))
        assertFalse(rules.allows("channel", "any", "ops", 1000))
        assertFalse(rules.allows("input", "desk", null, 1000))
        assertTrue(rules.allows("failed", "picked", null, 1000))
        assertFalse(rules.allows("reply", "picked", null, 1000))
    }

    @Test fun writesWhatTheHostAccepts() {
        assertEquals(Json.parseToJsonElement("""{"scope":"agent","id":"a","level":"nothing","kinds":[],
            "devices":{"computer":true,"phone":true},"mute":{"until":null}}"""),
            NoticeException("agent", "a", NoticeLevel.NOTHING, muted = true).json())
        val defaults = rules.defaults(listOf("input"), onlyWhenAway = false)
        assertEquals(setOf("kinds", "phoneOnlyWhenAway", "awayAfterSeconds", "updatedAt", "onlyMyAgents"), defaults.keys)
        assertEquals(JsonArray(listOf(JsonPrimitive("input"))), defaults["kinds"])
    }

    @Test fun removesAnEmptyException() = kotlinx.coroutines.test.runTest {
        val sent = mutableListOf<JsonObject>()
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            sent += payload.jsonObject
            buildJsonObject { put("status", 200); put("body", wire) }
        }, offered = setOf(NOTIFICATION_RULES))
        peer.setNoticeException(NoticeException("agent", "a", NoticeLevel.ALL))
        peer.setNoticeException(NoticeException("agent", "a", NoticeLevel.DEFAULT))
        assertEquals(listOf("/v1/notification-rules/exception", "/v1/notification-rules/exception/remove"), sent.map { it.text("path") })
        assertEquals(Json.parseToJsonElement("""{"scope":"agent","id":"a"}"""), sent[1]["body"])
    }

    @Test fun showsEachAnswerOnce() {
        val alerts = UnreadAlerts(0)
        fun row(id: String, time: Long) = UnreadRow("AGENT:$id", id, time, "Done")
        // What was unread before the first look is old news.
        assertEquals(emptyList(), alerts.next(listOf(row("a", 10)), emptySet(), away = true))
        assertEquals(listOf("b"), alerts.next(listOf(row("a", 10), row("b", 20)), emptySet(), away = true).map { it.name })
        assertEquals(emptyList(), alerts.next(listOf(row("a", 10), row("b", 20)), emptySet(), away = true))
        // One still being written is not lost behind a newer one.
        assertEquals(emptyList(), alerts.next(listOf(row("c", 30), row("d", 40)), setOf("AGENT:c"), away = true))
        assertEquals(listOf("c", "d"), alerts.next(listOf(row("c", 31), row("d", 40)), emptySet(), away = true).map { it.name })
        // On screen the person sees it, so it is never announced later.
        assertEquals(emptyList(), alerts.next(listOf(row("e", 50)), emptySet(), away = false))
        assertEquals(emptyList(), alerts.next(listOf(row("e", 50)), emptySet(), away = true))
    }

    @Test fun registersAgainWhenAChoiceChanges() {
        val state = Registration().apply { prepare(true) }
        val token = "t".repeat(40)
        assertTrue(state.start(token, away = true, preview = false, rules = Triple("all", true, null)))
        state.complete(true)
        assertFalse(state.start(token, away = true, preview = false, rules = Triple("all", true, null)))
        assertTrue(state.start(token, away = true, preview = false, rules = Triple("needs-me", true, null)))
    }

    @Test fun keepsTheThreadAnAlertNames() {
        val rows = UnreadRow("AGENT:a", "a", 1, null)
        assertNull(rows.text)
        assertEquals("reply", OpenNotice("AGENT:a", "A", "body", null).kind)
    }
}
