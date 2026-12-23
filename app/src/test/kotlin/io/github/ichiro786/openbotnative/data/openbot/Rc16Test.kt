package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.protocol.CallbackValidation
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.tally
import bot.openbot.nativeapp.ui.chat.Markdown
import bot.openbot.nativeapp.ui.chat.StreamReveal
import io.github.ichiro786.openbotnative.protocol.openbot.LogRow
import io.github.ichiro786.openbotnative.protocol.openbot.SyncNames
import io.github.ichiro786.openbotnative.protocol.openbot.Upsert
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class Rc16Test {
    @Test fun testMcpClassifiesFailureWithoutLeakingRawErrorText() = runTest {
        val cfg = mcpConfig("linear", true, "https://mcp.linear.app/mcp", "", emptyList(), emptyMap())
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val path = payload.jsonObject.string("path")
            val body = if (path == "/v1/mcp-servers/test") {
                """{"toolCount":0,"error":"401 Unauthorized calling https://mcp.linear.app/mcp?token=secret123\nPlease sign in"}"""
            } else {
                error("unexpected path $path")
            }
            Json.parseToJsonElement("""{"status":200,"body":$body}""")
        })
        val failure = runCatching { peer.testMcp(cfg) }.exceptionOrNull() as? McpTestFailure
        assertNotNull(failure)
        assertFalse("secret123" in failure.toString())
        assertFalse("secret123" in failure!!.safeReason)
        assertEquals(McpFailureKind.NeedsSignIn, failure.kind)
        assertTrue(failure.health is McpServerHealth.NeedsSignIn)
    }

    @Test fun classifyMcpTestFailureDistinguishesAuthFromTransportErrors() {
        assertEquals(McpFailureKind.NeedsSignIn, classifyMcpFailureKind("401 Unauthorized"))
        assertEquals(McpFailureKind.NeedsSignIn, classifyMcpFailureKind("OAuth token expired (invalid_grant)"))
        assertEquals(McpFailureKind.Forbidden, classifyMcpFailureKind("403 Forbidden: access denied"))
        assertTrue(classifyMcpTestFailure("403 Forbidden: access denied") is McpServerHealth.NeedsSignIn)
        assertEquals(McpFailureKind.Unreachable, classifyMcpFailureKind("ETIMEDOUT connecting to host"))
        assertTrue(classifyMcpTestFailure("ETIMEDOUT connecting to host") is McpServerHealth.Error)
        assertEquals(McpFailureKind.Connection, classifyMcpFailureKind("   "))
        assertTrue(classifyMcpTestFailure("   ") is McpServerHealth.Error)
    }

    @Test fun linearHostedReturnAcceptsIssParamTrailingSlashAndMixedCaseScheme() {
        val authorize = "https://mcp.linear.app/authorize?redirect_uri=https%3A%2F%2Fopenbot.run%2Fmcp-sign-in%2Fapp&state=s_linear"
        val callbackWithIss = "openbot://mcp-sign-in?code=abc123&state=s_linear&iss=https%3A%2F%2Fmcp.linear.app"
        assertTrue(validateRelayResponse(authorize, callbackWithIss, "s_linear") is CallbackValidation.Valid)

        val callbackSlash = "OPENBOT://mcp-sign-in/?code=abc123&state=s_linear&iss=https%3A%2F%2Fmcp.linear.app"
        assertTrue(validateRelayResponse(authorize, callbackSlash, "s_linear") is CallbackValidation.Valid)

        val wrongState = "openbot://mcp-sign-in?code=abc123&state=wrong&iss=https%3A%2F%2Fmcp.linear.app"
        assertTrue(validateRelayResponse(authorize, wrongState, "s_linear") is CallbackValidation.Invalid)

        val missingCode = "openbot://mcp-sign-in?state=s_linear&iss=https%3A%2F%2Fmcp.linear.app"
        assertTrue(validateRelayResponse(authorize, missingCode, "s_linear") is CallbackValidation.Invalid)
    }

    @Test fun reactionsPreserveUniqueActorsDeduplicateAndNeverProjectAsMessages() {
        val agent = Upsert("a", "1", Json.parseToJsonElement("""{"id":"a","name":"Dusky"}"""))
        val row = LogRow(
            "m1",
            "1",
            Json.parseToJsonElement(
                """
                {
                  "id":"m1",
                  "author":"assistant",
                  "itemType":"final_answer",
                  "text":"Hello!",
                  "createdAt":"2026-12-23T06:00:00Z",
                  "reactions":[
                    {"emoji":"😭","actor":{"kind":"user"},"updatedAt":"2026-12-23T06:01:00Z"},
                    {"emoji":"😭","actor":{"kind":"user"},"updatedAt":"2026-12-23T06:01:00Z"},
                    {"emoji":"😭","actor":{"kind":"agent","agentId":"bot2","name":"Cluck"}},
                    {"emoji":"👍","actor":{"kind":"agent","agentId":"bot3","name":"Vance"}}
                  ],
                  "reaction":"😭"
                }
                """.trimIndent(),
            ),
        )
        val chat = ChatKey(TargetKind.AGENT, "a")
        val state = ServerState(
            collections = mapOf(SyncNames.AGENTS to mapOf("a" to agent)),
            chats = mapOf(chat to LogState(mapOf("m1" to row))),
        )
        val projected = state.home().bots.single().rows("messages")
        assertEquals(1, projected.size)
        val message = Message.from(projected.single())!!
        assertEquals(3, message.reactions.size)
        assertEquals(setOf("😭"), message.mine)
        assertEquals(listOf("user", "bot:bot2", "bot:bot3"), message.reactions.map { it.by })
        assertEquals("Cluck", message.reactions[1].name)

        val tally = message.reactions.tally().associateBy { it.first }
        assertEquals(Triple("😭", 2, true), tally["😭"])
        assertEquals(Triple("👍", 1, false), tally["👍"])
    }

    @Test fun reactRouteTargetsReactionsEndpointAndAcceptsEmptyBody() = runTest {
        val paths = mutableListOf<String>()
        val bodies = mutableListOf<JsonObject>()
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            paths += payload.jsonObject.string("path")
            bodies += payload.jsonObject.record("body")
            Json.parseToJsonElement("""{"status":204,"body":{}}""")
        })
        peer.react("dusky", "m1", "😭")
        peer.react("dusky", "m1", null)
        assertEquals(listOf("/v1/agents/dusky/reactions", "/v1/agents/dusky/reactions"), paths)
        assertEquals(JsonPrimitive("😭"), bodies[0]["emoji"])
        assertEquals(JsonNull, bodies[1]["emoji"])
    }

    @Test fun parseConversationDeltaAcceptsFinalAndFiltersInternalItems() {
        val valid = parseConversationDelta(
            Json.parseToJsonElement(
                """{"type":"conversation-delta","botId":"dusky","turnId":"t1","messageId":"m1","delta":"Hi "}""",
            ).jsonObject,
        )
        assertNotNull(valid)
        assertEquals("AGENT:dusky", valid!!.threadId)
        assertEquals("Hi ", valid.delta)

        val hidden = listOf("reasoning", "reasoning_text", "commentary", "tool", "tool_call", "plan")
        for (itemType in hidden) {
            assertNull(
                parseConversationDelta(
                    Json.parseToJsonElement(
                        """{"type":"conversation-delta","botId":"dusky","itemType":"$itemType","delta":"secret"}""",
                    ).jsonObject,
                ),
            )
        }
        assertNull(parseConversationDelta(Json.parseToJsonElement("""{"type":"other","botId":"dusky","delta":"x"}""").jsonObject))
        assertNull(parseConversationDelta(Json.parseToJsonElement("""{"type":"conversation-delta","botId":"dusky","delta":""}""").jsonObject))
    }

    @Test fun streamRevealCoalescesHighRefreshFramesAndAlwaysEmitsOnCompletion() {
        val step8ms = 8_333_333L // 120Hz frame interval
        var lastEmit = 0L
        var emits = 0
        for (frame in 1..12) {
            val now = frame * step8ms
            val reached = frame == 12
            if (StreamReveal.shouldEmit(lastEmit, now, reached)) {
                lastEmit = now
                emits++
            }
        }
        // 12 frames at 120Hz (~100ms) should coalesce to <= 5 emissions instead of 12.
        assertTrue("expected <= 5 emits at 120Hz, got $emits", emits <= 5)
        assertTrue(StreamReveal.shouldEmit(lastEmit, lastEmit + 1_000L, reachedTarget = true))
    }

    @Test fun markdownStreamReusesUnchangedTailAndKeepsSettledBlocksStable() {
        val stream = Markdown.Stream()
        val first = stream.render("Intro paragraph.\n\nStreaming start")
        val same = stream.render("Intro paragraph.\n\nStreaming start")
        assertSame(first, same)

        val grown = stream.render("Intro paragraph.\n\nStreaming start more words")
        assertEquals(first.size, grown.size)
        assertSame(first.first(), grown.first())
    }
}
