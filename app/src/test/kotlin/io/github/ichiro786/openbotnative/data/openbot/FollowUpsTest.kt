package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class FollowUpsTest {
    private val calls = mutableListOf<JsonObject>()
    private fun session(vararg results: String): IntegrationSession {
        val bodies = results.iterator()
        return IntegrationSession(OpenBotRpc { _, payload, _ ->
            calls += payload.jsonObject
            Json.parseToJsonElement("""{"status":200,"body":${bodies.next()}}""")
        }, setOf(FOLLOW_UPS, ASSISTANCE, FOLLOW_CONTROLS))
    }

    private val follow = """{"preferences":null,"included":true,"agents":[{"id":"a","name":"Ada"}],"settings":{"enabled":true,"topics":["goal"],"timezone":"UTC","startHour":9,"endHour":19,"alerts":true,"agentIds":null,"focus":"","mailboxId":null,"mailAgentId":null,"github":false},
        "revision":4,"items":[{"id":"i","agentId":"a","topic":"commitment","source":"chat","messageId":"m","title":"Send the plan","reason":"You said today","evidence":"I'll send it today","draft":null,"dueAt":"2026-12-30","snoozedUntil":null,"state":"open","pinned":false,"updatedAt":"2026-12-29T10:00:00.000Z","sourceAt":"2026-12-29T09:00:00.000Z"}],
        "today":["i"],"reviewing":false,"pending":0,"watches":[],"unwatched":[],"lastCheckedAt":null,"nextCheckAt":null,"reviewsToday":0,"issue":null,"mailboxes":[],"githubAvailable":false}"""

    @Test fun followUpsAreReadAndChanged() = runTest {
        val peer = session(follow, follow)
        val all = peer.followUps()
        assertEquals("Send the plan", all.items.single().title)
        assertEquals(listOf("i"), all.today)
        assertNull(all.checked)
        peer.changeFollowUp("item") { put("id", "i"); put("action", "done") }
        assertEquals("/v1/follow-ups/change", calls.last().text("path"))
        assertEquals(Json.parseToJsonElement("""{"kind":"item","id":"i","action":"done"}"""), calls.last()["body"])
        // The host refuses any other form of a time.
        assertEquals("1970-01-02T00:00:00.000Z", wireTime(86_400_000))
    }

    @Test fun offersKeepTheirVersionSoAnOldOneIsNotAccepted() = runTest {
        val body = """{"revision":2,"settings":{"agentId":"a","selection":"s","frequency":"normal","contact":false,"allowUnpriced":false,"dailyLimitCents":null,"reservePercent":0},"choices":[],"routines":[],
            "offers":[{"id":"o","kind":"nextStep","version":7,"message":"Shall I?","draft":"Please do","expiresAt":"2026-12-31T00:00:00.000Z","laterUntil":null,"sources":[{"messageId":"m","evidence":"later","at":"2026-12-29T00:00:00.000Z"}]}],
            "stopped":[],"ratings":[],"quiet":[],"lastCheckedAt":null,"nextCheckAt":null,"pending":0,"issue":null,"usage":{"reviews":0,"investigations":0,"tokens":0,"unknown":0,"costMicros":0,"reservedMicros":0,"resetAt":"2026-12-31T00:00:00.000Z"},"account":null}"""
        val peer = session(body, body)
        val offer = peer.assistance().offers.single()
        peer.changeAssistance(2, "offer") { put("id", offer.id); put("version", offer.version); put("action", "accept") }
        assertEquals(Json.parseToJsonElement("""{"kind":"offer","revision":2,"id":"o","version":7,"action":"accept"}"""), calls.last()["body"])
    }

    private val controls = """{"revision":3,"attention":"normal","mailboxes":[{"mailboxId":"mb","agentId":"a"}],"calendars":[],
        "calendarAccounts":[{"id":"cal","name":"Work","agentIds":null}],"calendarIssue":null,
        "events":[{"id":"e1","agentId":"a","title":"Dentist","reason":"Leave by 9","startAt":"2026-12-31T09:30:00.000Z","state":"open","snoozedUntil":null}],
        "cleared":{"count":2,"at":"2026-12-30T08:00:00.000Z"}}"""

    @Test fun followControlsSendTheShapesTheHostChecks() = runTest {
        val peer = session(controls, controls, controls, controls, controls)
        val read = peer.followControls()
        assertEquals("normal", read.attention)
        assertEquals(listOf(FollowSource("mb", "a")), read.mailboxes)
        assertNull(read.accounts.single().agents)
        assertEquals(java.time.Instant.parse("2026-12-31T09:30:00Z").toEpochMilli(), read.events.single().start)
        assertEquals(2L to "2026-12-30T08:00:00.000Z", read.cleared)
        peer.setAttention(read.revision, "low")
        assertEquals(Json.parseToJsonElement("""{"kind":"attention","revision":3,"attention":"low"}"""), calls.last()["body"])
        peer.setFollowSources(read.revision, read.mailboxes, listOf(FollowSource("cal", "a")))
        assertEquals(Json.parseToJsonElement("""{"kind":"sources","revision":3,"mailboxes":[{"mailboxId":"mb","agentId":"a"}],"calendars":[{"calendarId":"cal","agentId":"a"}]}"""), calls.last()["body"])
        peer.clearFollowEvents(listOf("e1"), false)
        assertEquals(Json.parseToJsonElement("""{"kind":"clear","ids":["e1"],"action":"dismiss"}"""), calls.last()["body"])
        // Undo sends the host's own time back unchanged.
        peer.restoreFollowEvents("2026-12-30T08:00:00.000Z")
        assertEquals(Json.parseToJsonElement("""{"kind":"restore","at":"2026-12-30T08:00:00.000Z"}"""), calls.last()["body"])
        assertThrows(IllegalArgumentException::class.java) { kotlinx.coroutines.runBlocking { peer.setAttention(3, "loud") } }
    }
}
