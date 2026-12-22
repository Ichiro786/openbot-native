package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ProviderAdminTest {
    private var reply = "{}"
    private var role = "admin"
    private val calls = mutableListOf<JsonObject>()
    private val rpc = OpenBotRpc { operation, payload, _ ->
        assertEquals("http.request", operation)
        val call = payload.jsonObject
        val me = call.text("path") == "/v1/me"
        if (!me) calls += call
        buildJsonObject {
            put("status", 200)
            put("body", Json.parseToJsonElement(if (me) """{"role":"$role","disabled":false}""" else reply))
        }
    }
    private fun admin(vararg absent: String) = ProviderAdmin(IntegrationSession(rpc, absent = absent.toSet()))
    private fun expect(path: String, body: String = "{}", method: String = "POST") {
        assertEquals(method, calls.last().text("method"))
        assertEquals(path, calls.last().text("path"))
        assertEquals(Json.parseToJsonElement(body), calls.last()["body"])
    }

    @Test fun openRouterKeepsTheKeyCapableProviderAndUnrelatedProviders() = runBlocking {
        reply = """{"providers":[
            {"id":"open-router","displayName":"OpenRouter","state":"not-installed"},
            {"id":"openrouter","displayName":"OpenRouter","state":"available"},
            {"id":"claude","displayName":"Claude","state":"checking"}]}"""
        assertEquals(listOf("openrouter", "claude"), admin().status().map { it.id })
    }

    @Test fun providerStatusUsesAgentsAndKeepsAccountState() = runBlocking {
        reply = """{"providers":[{"id":"claude","displayName":"Claude","state":"available",
            "lastError":"private"}]}"""
        val provider = admin().status().single()
        expect("/v1/agents/status", "null", "GET")
        assertEquals("Claude", provider.name)
        assertFalse(provider.toString().contains("private"))
        reply = """{"providers":[{"provider":"claude","accounts":[{"id":"default","label":"Work","state":"connected"}]}]}"""
        assertEquals(ProviderAccount("default","Work","connected"), admin().accounts("claude").single())
        expect("/v1/admin/providers/accounts/list")
        reply = """{"off":["claude"]}"""
        assertTrue("claude" in admin().disabled())
        expect("/v1/admin/provider-use/list")
        reply = """{"providers":[{"id":"../","state":"available"}]}"""
        assertTrue(runCatching { admin().status() }.isFailure)
    }

    @Test fun keyStateSetAndClearUseNegotiatedRoutes() = runBlocking {
        reply = """{"status":"saved"}"""
        assertEquals("saved", admin().keyState("codex"))
        expect("/v1/admin/providers/v8/api-key/state", """{"provider":"codex"}""")
        reply = "{}"
        admin().setKey("claude", " sample ")
        expect("/v1/admin/providers/v8/api-key/set", """{"provider":"claude","key":"sample"}""")
        admin("providers-v8").setKey("muse", null)
        expect("/v1/admin/providers/v5/api-key/clear", """{"provider":"muse"}""")
        admin("providers-v8","providers-v5").setKey("opencode", null)
        expect("/v1/admin/providers/api-key/clear", """{"provider":"opencode"}""")
    }

    @Test fun unsupportedAndInvalidKeysNeverReachHost() = runBlocking {
        assertTrue(runCatching { admin("providers-v1").status() }.isFailure)
        assertTrue(runCatching { admin("codex-api-key-v1").setKey("codex", "sample") }.isFailure)
        assertTrue(runCatching { admin("providers-v8").setKey("openrouter", "sample") }.isFailure)
        assertTrue(runCatching { admin().setKey("codex", null) }.isFailure)
        for (key in listOf(" ", "x".repeat(513))) assertTrue(runCatching { admin().setKey("opencode", key) }.isFailure)
        role = "member"
        assertTrue(runCatching { admin().setKey("opencode", "sample") }.isFailure)
        assertTrue(calls.isEmpty())
    }

    @Test fun defaultAndVisibilityConfirmReturnedProvider() = runBlocking {
        reply = """{"provider":"codex","model":"gpt"}"""
        assertEquals("gpt", admin().defaultProvider().model)
        expect("/v1/admin/host/default-provider")
        admin().setDefault("codex", "gpt")
        expect("/v1/admin/host/default-provider/update", reply)
        assertTrue(runCatching { admin().setDefault("claude", null) }.isFailure)
        reply = """{"provider":"codex","models":[{"id":"gpt","name":"GPT"}],"shown":["gpt"],"changed":false}"""
        assertEquals(listOf("gpt"), admin().visibility("codex").shown)
        expect("/v1/admin/host/model-visibility", """{"provider":"codex"}""")
        admin().setVisibility("codex", null)
        expect("/v1/admin/host/model-visibility/update", """{"provider":"codex","shown":null}""")
        reply = """{"off":["codex"]}"""
        admin().setEnabled("codex", false)
        expect("/v1/admin/provider-use/set", """{"provider":"codex","on":false}""")
    }

    private val endpoint = """{"id":"mine","name":"Mine","baseUrl":"https://example.org/v1",
        "models":[{"id":"a","name":"Model A"}],"hasApiKey":true,"headerNames":["X-One"],"harness":"pi"}"""

    @Test fun endpointUpdatesPreserveSavedSecretsAndModelLabels() = runBlocking {
        reply = "[$endpoint]"
        val saved = admin().endpoints().single()
        expect("/v1/admin/providers/custom-edit/list")
        reply = """{"providers":[$endpoint],"restart":"skipped-busy"}"""
        assertEquals("skipped-busy", admin().saveEndpoint("mine","Mine",saved.baseUrl,"",listOf("a"),saved))
        expect("/v1/admin/providers/custom-edit/update", """{"id":"mine","name":"Mine","baseUrl":"https://example.org/v1",
            "models":[{"id":"a","name":"Model A"}]}""")
        admin().saveEndpoint("mine","Mine",saved.baseUrl,"sample",listOf("a"))
        expect("/v1/admin/providers/custom-edit/save", """{"id":"mine","name":"Mine","baseUrl":"https://example.org/v1",
            "apiKey":"sample","headers":[],"models":[{"id":"a","name":"a"}]}""")
        reply = """{"providers":[],"restart":"not-running"}"""
        admin().deleteEndpoint("mine")
        expect("/v1/admin/providers/custom-edit/delete", """{"id":"mine"}""")
    }

    @Test fun malformedEndpointsAreRejectedBeforeSendingCredentials() = runBlocking {
        for (url in listOf("file:///here", "https://user@host", "https://host/?token=q", "https://host/#foo", "https://")) {
            assertTrue(runCatching { admin().saveEndpoint("mine","Mine",url,"sample",listOf("a")) }.isFailure)
        }
        assertTrue(runCatching { admin().saveEndpoint("mine","Mine","https://example.org","",listOf("a","a")) }.isFailure)
        assertTrue(calls.isEmpty())
        reply = """[{"apiKey":"sample",${endpoint.drop(1)}]"""
        assertTrue(runCatching { admin().endpoints() }.exceptionOrNull() is RpcFailure.Malformed)
    }

    @Test fun accountMutationsGuardPrimaryAndReservedAccounts() = runBlocking {
        val api = admin()
        val id = "a0000000000000002"
        api.renameAccount("claude", id, " New ")
        expect("/v1/admin/providers/accounts/rename", """{"provider":"claude","accountId":"$id","label":"New"}""")
        api.removeAccount("claude", id)
        expect("/v1/admin/providers/accounts/remove", """{"provider":"claude","accountId":"$id"}""")
        for (reserved in listOf("default","a0000000000000001","invalid"))
            assertTrue(runCatching { api.removeAccount("claude", reserved) }.isFailure)
        assertTrue(runCatching { api.connectKey("claude", "example") }.isFailure)
        assertEquals(2, calls.size)
        val keyAdmin = ProviderAdmin(IntegrationSession(rpc, offered = setOf("provider-account-api-keys-v1")))
        keyAdmin.connectKey("claude", " example ")
        expect("/v1/admin/providers/accounts/key/connect", """{"provider":"claude","accountId":null,"key":"example"}""")
        api.connectKey("cursor", "example")
        expect("/v1/admin/providers/accounts/key/connect", """{"provider":"cursor","accountId":null,"key":"example"}""")
    }

    @Test fun runtimeSnapshotAndMutationsStayOnVersionedRoutes() = runBlocking {
        reply = """{"revision":1,"providers":[{"id":"codex","phase":"downloading","progress":12,"version":null}],"toolRuntimes":[]}"""
        val api = admin()
        assertEquals("downloading", api.runtimes().getValue("codex").phase)
        expect("/v1/admin/providers/v8/runtimes/status")
        api.downloadRuntime("codex", cancel = true)
        expect("/v1/admin/providers/v8/runtimes/cancel", """{"provider":"codex"}""")
        api.downloadRuntime("codex", cancel = false)
        expect("/v1/admin/providers/v8/runtimes/download", """{"provider":"codex"}""")
        api.checkUpdates()
        expect("/v1/admin/providers/v8/runtimes/check-updates")
        assertTrue(runCatching { admin("providers-v8").downloadRuntime("codex", false) }.isFailure)
        assertTrue(runCatching { api.downloadRuntime("custom", false) }.isFailure)
        assertEquals(4, calls.size)
    }

    @Test fun neverRedirectExistingSecretsToADifferentCustomHost() = runBlocking {
        reply = "[$endpoint]"
        val saved = admin().endpoints().single()
        assertTrue(runCatching {
            admin().saveEndpoint("mine","Mine","https://other.org/v1","",listOf("a"),saved)
        }.isFailure)
        assertEquals(1, calls.size)
    }

    @Test fun relayAndAccountCapabilitiesAreScoped() = runBlocking {
        val api = admin()
        assertFalse(api.canAddAccount("antigravity"))
        assertNull(api.relayPath("devin"))
        assertNull(admin("sign-in-relay-v1").relayPath("muse"))
        reply = """{"flowId":"flow","expiresAt":100}"""
        assertEquals("flow", api.startRelay("muse"))
        expect("/v1/admin/sign-in-relay/provider/start", """{"provider":"muse"}""")
    }

    @Test fun assignmentsUseTheAccountsRouteEvenWhenAgentsOmitThem() = runBlocking {
        reply = """{"providers":[{"provider":"claude","accounts":[{"id":"default","state":"connected"}]}],
            "agents":[{"agentId":"a","accountId":"default"}]}"""
        assertEquals(setOf("a"), admin().accounts("claude").single().assigned)
    }

    @Test fun accountCodeBindsToReturnedId() = runBlocking {
        val api = admin()
        reply = """{"accountId":"a1234567890abcdef","start":{"kind":"paste","verificationUrl":"https://example.org/auth","expiresAt":123}}"""
        val auth = api.startAccount("claude")!!
        assertTrue(auth.paste)
        expect("/v1/admin/providers/accounts/code/start", """{"provider":"claude","accountId":null}""")
        reply = "{}"
        api.finishLogin("claude", "test", auth.account)
        expect("/v1/admin/providers/accounts/code/submit", """{"provider":"claude","accountId":"a1234567890abcdef","code":"test"}""")
        assertTrue(runCatching { api.finishLogin("claude", "test", "unknown") }.isFailure)
        assertEquals(2, calls.size)
    }

    @Test fun signInRejectsUntrustedSchemesAndUsesNegotiatedCodeRoutes() = runBlocking {
        val api = admin()
        reply = """{"kind":"code","userCode":"sample","verificationUrl":"https://example.org/login","expiresAt":123}"""
        assertEquals("sample", api.startLogin("codex")!!.code)
        expect("/v1/admin/providers/v8/code-login/start", """{"provider":"codex"}""")
        reply = reply.replace("https://", "file://")
        assertTrue(runCatching { api.startLogin("codex") }.isFailure)
        reply = "{}"
        api.finishLogin("claude", "sample")
        expect("/v1/admin/providers/v8/code-login/submit", """{"provider":"claude","code":"sample"}""")
        admin("providers-v8").finishLogin("codex", null)
        expect("/v1/admin/providers/v4/code-login/cancel", """{"provider":"codex"}""")
        assertFalse(admin("providers-v3").canLogin("claude"))
        assertFalse(api.canLogin("acp"))
        assertTrue(runCatching { api.startLogin("unknown") }.isFailure)
        assertEquals(4, calls.size)
    }

    @Test fun accountAssignmentAndLimitsAreScopedToTheProvider() = runBlocking {
        reply = """{"limits":[{"id":"codex","accountId":"default","primary":{"usedPercent":12.5},"secondary":null},
            {"id":"claude","accountId":"default","primary":{"usedPercent":98},"secondary":null}]}"""
        assertEquals("12.5%", admin().usageByAccount("codex")["default"])
        expect("/v1/admin/providers/accounts/usage")
        reply = "{}"
        admin().assign("a", "default")
        expect("/v1/admin/providers/accounts/agent", """{"agentId":"a","accountId":"default"}""")
        assertTrue(runCatching { admin().assign("../a", "default") }.isFailure)
        assertTrue(runCatching { admin("provider-accounts-v1").assign("a", null) }.isFailure)
        assertEquals(2, calls.size)
    }
}
