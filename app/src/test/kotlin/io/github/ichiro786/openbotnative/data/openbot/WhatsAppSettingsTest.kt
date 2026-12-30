package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

// whatsapp-unlink-v1.ts and whatsapp-failure-notices-v1.ts of host v0.97.0.
class WhatsAppSettingsTest {
    private val calls = mutableListOf<JsonObject>()
    private fun session(offered: Set<String>, vararg results: String): IntegrationSession {
        val bodies = results.iterator()
        return IntegrationSession(OpenBotRpc { _, payload, _ ->
            calls += payload.jsonObject
            Json.parseToJsonElement("""{"status":200,"body":${bodies.next()}}""")
        }, offered)
    }

    @Test fun unlinkNamesOneNumberAndNeedsTheHost() = runTest {
        val peer = session(setOf("whatsapp-unlink-v1"), "{}")
        peer.unlinkWhatsApp("w1")
        assertEquals("/v1/admin/connectors/whatsapp/unlink", calls.last().text("path"))
        assertEquals("""{"workspaceId":"w1"}""", calls.last()["body"].toString())
        assertThrows(RpcFailure.Unsupported::class.java) { kotlinx.coroutines.runBlocking { session(emptySet()).unlinkWhatsApp("w1") } }
    }

    @Test fun noticesChangeOnlyWhatIsSent() = runTest {
        val peer = session(setOf("whatsapp-failure-notices-v1", "whatsapp-notice-language-v1"),
            """{"numbers":[{"workspaceId":"w1","failureNotices":{"privateGroups":false,"language":"zh-Hant"}}]}""", "{}", "{}")
        assertEquals(listOf(FailureNotices("w1", false, "zh-Hant")), peer.failureNotices())
        peer.setFailureNotices("w1", privateGroups = true)
        assertEquals("""{"workspaceId":"w1","failureNotices":{"privateGroups":true}}""", calls.last()["body"].toString())
        peer.setFailureNotices("w1", language = "de")
        assertEquals("""{"workspaceId":"w1","failureNotices":{"language":"de"}}""", calls.last()["body"].toString())
        assertThrows(IllegalArgumentException::class.java) { kotlinx.coroutines.runBlocking { peer.setFailureNotices("w1", language = "xx") } }
        // A host without the language part never gets one.
        val older = session(setOf("whatsapp-failure-notices-v1"))
        assertThrows(IllegalArgumentException::class.java) { kotlinx.coroutines.runBlocking { older.setFailureNotices("w1", language = "de") } }
    }
}
