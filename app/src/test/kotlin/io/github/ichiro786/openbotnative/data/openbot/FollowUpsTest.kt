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
        }, setOf(FOLLOW_UPS, ASSISTANCE))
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
}
