package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BrowserTest {
    @Test fun addressDistinguishesSearchDomainsAndUnsafeUrls() {
        assertEquals("https://example.org:8080/a", browserUrl(" example.org:8080/a "))
        assertEquals("http://example.org/", browserUrl("http://example.org"))
        assertEquals("https://duckduckgo.com/?q=a+%26+b", browserUrl("a & b"))
        for (bad in listOf("", "file:///etc", "javascript:alert(1)", "https://a:b@example.org", "a@example.org"))
            assertNull(browserUrl(bad))
    }

    @Test fun editingTheInlineBufferOnlyReplacesTheChangedSuffix() {
        val deleted = browserEdit("hello", "hell")
        assertEquals(listOf("down", "up"), deleted.map { it.text("action") })
        assertTrue(deleted.all { it.text("key") == "Backspace" })
        val replaced = browserEdit("A😄", "A😆")
        assertEquals(listOf("Backspace", "Backspace", "😆", "😆", "😆"), replaced.map { it.text("key") })
        assertEquals(listOf("😆"), replaced.filter { it.text("action") == "char" }.map { it.text("text") })
        assertTrue(browserEdit("abc", "abc").isEmpty())
    }

    @Test fun partialAttentionDoesNotDropRequestsAndRevokedHoldsAreNotReleasedAgain() = runBlocking {
        val session = IntegrationSession(OpenBotRpc { _, _, _ -> error("Unexpected call after revocation") })
        fun event(data: String) = session.browserEvent(Json.parseToJsonElement(data).jsonObject)
        event("""{"type":"browser-takeover-requested","request":{"botId":"b","tabId":"t","requestId":"r"}}""")
        session.browserSnapshot(Json.parseToJsonElement("""{"attentionComplete":false,"pendingBrowserTakeovers":[]}""").jsonObject)
        assertEquals("b", session.browserRequests.value.single().browserOwner())
        event("""{"type":"browser-takeover-resolved","requestId":"r"}""")
        assertTrue(session.browserRequests.value.isEmpty())
        event("""{"type":"browser-user-control-changed","tabIds":["t"]}""")
        assertTrue("t" in session.browserHolds.value)
        event("""{"type":"browser-user-control-changed","tabIds":[]}""")
        session.browserControl("t", false)
    }

    @Test fun refusesToClaimAnExistingHold() = runBlocking {
        val calls = mutableListOf<String>()
        val session = IntegrationSession(OpenBotRpc { _, body, _ ->
            calls += body.jsonObject.getValue("path").jsonPrimitive.content
            Json.parseToJsonElement("""{"status":200,"body":{"tabIds":["other"]}}""")
        })
        assertTrue(runCatching { session.browserControl("other", true) }.isFailure)
        assertEquals(listOf("/v1/browser/user-control"), calls)
    }

    @Test fun controlRequiresAnAcknowledgedTabAndCompletesOnlyItsPendingRequest() = runBlocking {
        val calls = mutableListOf<JsonObject>()
        var response = """{"tabIds":["t"]}"""
        val rpc = OpenBotRpc { _, body, _ ->
            val request = body.jsonObject
            calls += request
            val data = if (request.text("path") == "/v1/browser/user-control") """{"tabIds":[]}""" else response
            buildJsonObject { put("status", 200); put("body", Json.parseToJsonElement(data)) }
        }
        val session = IntegrationSession(rpc)
        assertTrue("browser-user-control" in capabilities)
        session.browserControl("t", true)
        assertEquals("/v1/browser/user-control", calls.first().text("path"))
        assertEquals("/v1/browser/user-control/take", calls.last().text("path"))
        assertEquals(Json.parseToJsonElement("""{"tabId":"t"}"""), calls.last()["body"])
        assertTrue(runCatching { session.browserControl("t", false) }.isFailure)
        response = """{"tabIds":[]}"""
        session.browserControl("t", false)
        assertEquals("/v1/browser/user-control/release", calls.last().text("path"))
        assertTrue(runCatching { session.browserControl("t", true) }.isFailure)
        val request = Json.parseToJsonElement("""{"agentId":"a","tabId":"t","requestId":17}""").jsonObject
        session.browserRequests.value = listOf(request)
        session.completeBrowserRequest("a", "other", JsonPrimitive(17))
        session.completeBrowserRequest("a", "t", JsonPrimitive(18))
        assertEquals(6, calls.size)
        session.completeBrowserRequest("a", "t", JsonPrimitive(17))
        assertEquals("/v1/browser-takeovers/respond", calls.last().text("path"))
        assertEquals(Json.parseToJsonElement("""{"requestId":17,"decision":"complete"}"""), calls.last()["body"])
        assertTrue(session.browserRequests.value.isEmpty())
        val blocked = IntegrationSession(rpc, absent = setOf("browser-user-control"))
        assertTrue(runCatching { blocked.browserControl("t", true) }.isFailure)
        assertEquals(7, calls.size)
    }
}
