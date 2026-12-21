package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class Rc5ProjectionTest {
    private fun message(fields: String) = Json.parseToJsonElement("{$fields}").jsonObject

    @Test fun progressItemsNeverBecomeReplies() {
        assertFalse(message(""""author":"assistant","itemType":"commentary"""").visibleChatMessage())
        assertFalse(message(""""author":"assistant","itemType":"reasoning"""").visibleChatMessage())
        assertFalse(message(""""author":"assistant","id":"turn:narration:1"""").visibleChatMessage())
        assertFalse(message(""""author":"system","itemType":"command_execution"""").visibleChatMessage())
        assertTrue(message(""""author":"assistant","id":"turn:assistant","itemType":"message"""").visibleChatMessage())
        assertTrue(message(""""author":"user","itemType":"reasoning"""").visibleChatMessage())
        assertTrue(message(""""author":"assistant","id":"turn:text:8","itemType":"final_answer"""").visibleChatMessage())
        assertTrue(message(""""author":"assistant","id":"turn:assistant:3","itemType":"final_answer"""").visibleChatMessage())
    }

    @Test fun connectorCatalogCoversEachOpenBotConnector() {
        assertEquals(connectorLabels.keys, connectorBrands.keys)
        assertEquals("whatsapp", connectorBrands.getValue("whatsapp-agent").logo)
        assertEquals("Password managers", connectorBrands.getValue("bitwarden").category)
    }
}

class Rc5AttachmentTest {
    @Test fun multipartBatchesStayWithinTheHostAcknowledgementWindow() {
        val size = 2_200_000
        assertEquals(listOf(1_075_200, 2_150_400, size),
            bot.openbot.nativeapp.data.openbot.uploadBoundaries(size).toList())
    }
}

class Rc5CacheTest {
    @Test fun readCacheExcludesOAuthAndRemovesMcpCredentials() {
        assertNull(Route("POST", "/v1/admin/connectors/github/connect").screenRead(emptyBody))
        assertEquals("/v1/mcp-servers", Route("GET", "/v1/mcp-servers").screenRead(emptyBody))
        val raw = Json.parseToJsonElement("""[{"id":"x","name":"Docs","transport":"http","enabled":true,"url":"https://example.org/?secret=value","headers":[{"key":"Authorization","value":"fixture"}]}]""")
        val cached = screenProjection("/v1/mcp-servers", raw).rows().single()
        assertEquals("Docs", cached.text("name"))
        assertEquals("", cached.text("url"))
        assertFalse("headers" in cached)
    }
}

class Rc5ArchiveTest {
    @Test fun opposingSwipeWaitsForTheOrderedHostState() {
        assertEquals(bot.openbot.nativeapp.data.ArchiveStep.Send,
            bot.openbot.nativeapp.data.archiveStep(live = false, desired = false, acknowledged = true))
        assertEquals(bot.openbot.nativeapp.data.ArchiveStep.Wait,
            bot.openbot.nativeapp.data.archiveStep(live = false, desired = true, acknowledged = true))
        assertEquals(bot.openbot.nativeapp.data.ArchiveStep.Settled,
            bot.openbot.nativeapp.data.archiveStep(live = true, desired = true, acknowledged = true))
    }
}
