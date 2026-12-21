package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.data.openbot.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class OpenBotRpcTest {
    @Test fun realPeerErrorFramesKeepHttpStatusAndCapabilityRefusalsTakePriority() = runBlocking {
        for (status in listOf(403,409,429,503)) {
            val rpc = OpenBotRpc { _,_,_ -> throw ConnectionFailure(ConnectionError.RPC, status = status.toLong()) }
            val failure = runCatching { rpc.http(Routes.AGENTS, JsonNull, emptySet()) }.exceptionOrNull()
            assertEquals(status, (failure as? RpcFailure.Http)?.status)
        }
        val old = OpenBotRpc { _,_,_ -> throw ConnectionFailure(ConnectionError.RPC, "client_update_required", status = 426) }
        assertTrue(runCatching { old.http(Routes.AGENTS, JsonNull, emptySet()) }.exceptionOrNull() is RpcFailure.Unsupported)
    }

    @Test fun httpAndErrors() = runBlocking {
        val rpc = OpenBotRpc { op, payload, timeout ->
            assertEquals("http.request",op)
            assertEquals(JsonPrimitive("/v1/agents/a/messages"),payload.jsonObject["path"])
            assertEquals(71L,timeout)
            Json.parseToJsonElement("""{"status":200,"body":true}""")
        }
        assertEquals(JsonPrimitive(true),rpc.http(Routes.send("a"),JsonNull,emptySet(),71))
        val denied = OpenBotRpc { _,_,_ -> throw ConnectionFailure(ConnectionError.RPC,"unsupported_operation") }
        assertTrue(runCatching { denied.call("op",JsonNull) }.exceptionOrNull() is RpcFailure.Unsupported)
        val bad = OpenBotRpc { _,_,_ -> JsonNull }
        assertTrue(runCatching { bad.http(Routes.AGENTS,JsonNull,emptySet()) }.exceptionOrNull() is RpcFailure.Malformed)
        val rejected = OpenBotRpc { _,_,_ -> Json.parseToJsonElement("""{"status":403,"body":"private"}""") }
        val error = runCatching { rejected.http(Routes.AGENTS,JsonNull,emptySet()) }.exceptionOrNull()
        assertEquals(403,(error as RpcFailure.Http).status)
        assertFalse(error.toString().contains("private"))
    }
}
