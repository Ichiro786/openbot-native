package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AdministrationTest {
    @Test fun readsOnlyAllowedFields() = runBlocking {
        suspend fun read(page: AdminPage, path: String, body: String): List<Summary> {
            val rpc = OpenBotRpc { op, payload, _ ->
                assertEquals("http.request",op)
                assertEquals("POST",payload.jsonObject.text("method"))
                assertEquals(path,payload.jsonObject.text("path"))
                assertEquals(JsonObject(emptyMap()),payload.jsonObject["body"])
                assertTrue(JsonPrimitive(page.capability) in payload.jsonObject.getValue("capabilities").jsonArray)
                Json.parseToJsonElement("""{"status":200,"body":$body}""")
            }
            return rpc.summary(page,"owner", emptySet())
        }
        assertEquals("Staff",read(AdminPage.Roles,"/v1/agent-access",
            """{"revision":1,"mine":{},"roles":[{"name":"Staff","memberIds":[]}]}""").single().title)
        assertEquals("connected",read(AdminPage.Connectors,"/v1/admin/connectors/github/status",
            """{"available":true,"state":"connected","userCode":"hidden"}""").single().detail)
        assertEquals("login",read(AdminPage.Vault,"/v1/admin/vault/list",
            """{"status":"ready","items":[{"kind":"login","notes":"hidden","password":"hidden"}]}""").single().title)
        assertEquals(listOf("connected"), read(AdminPage.Providers,"/v1/admin/providers/accounts/list",
            """{"providers":[{"provider":"alpha","accounts":[{"state":"connected","message":"hidden"}]}]}""").single().states)
    }

    @Test fun deniesBeforeSending() = runBlocking {
        val rpc = OpenBotRpc { _,_,_ -> error("unexpected request") }
        for (role in listOf("member","read-only","", "admin","owner")) {
            val absent = if (role in listOf("owner","admin")) setOf("vault-v1") else emptySet()
            try { rpc.summary(AdminPage.Vault, role, absent); fail() } catch (_: RpcFailure.Unsupported) {}
        }
    }
}
