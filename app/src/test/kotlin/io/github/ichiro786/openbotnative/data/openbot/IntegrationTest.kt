package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class IntegrationTest {
    private val route = Route("POST", "/v1/admin/providers/accounts/list")
    private fun response(body: String) = Json.parseToJsonElement("""{"status":200,"body":$body}""")

    @Test fun onePeerPerWorkspaceInvalidatesOldCallsAndRefreshesOnWrites() = runTest {
        val hub = IntegrationHub()
        val calls = mutableListOf<String>()
        val peer = OpenBotRpc { op, payload, _ ->
            assertEquals("http.request", op)
            val path = payload.jsonObject.string("path")
            calls += path
            if (path == "/v1/me") response("""{"role":"admin","disabled":false}""") else response("[]")
        }
        assertNull(hub.session.value)
        hub.attach(peer, "https://example.org", emptySet(), setOf("vault-v1"))
        val first = checkNotNull(hub.session.value)
        first.call(route, emptyBody, write = true, admin = true)
        assertEquals(listOf("/v1/me", route.path), calls)
        assertEquals(1L, hub.revision.value)
        hub.detach()
        assertNull(hub.session.value)
        hub.attach(peer, "https://other.example.org", emptySet(), emptySet())
        assertNotSame(first, hub.session.value)
        assertTrue(runCatching { first.call(route) }.isFailure)
        assertEquals(2, calls.size)
    }

    @Test fun editorWritesInvalidateTheSharedPeerAndRetiredEditorsCannotWrite() = runTest {
        val hub = IntegrationHub()
        hub.attach(OpenBotRpc { _, _, _ -> response("""{"role":"admin","disabled":false}""") },
            "https://example.org", emptySet(), emptySet())
        val editor = checkNotNull(hub.session.value).editors()
        editor.deleteAgent("a")
        assertEquals(1L, hub.revision.value)
        hub.detach()
        assertTrue(runCatching { editor.deleteAgent("a") }.isFailure)
        assertEquals(1L, hub.revision.value)
    }

    @Test fun taskEventsOnlyRefreshTasksAndRetiredPeersStopReceivingThem() {
        val hub = IntegrationHub()
        val peer = OpenBotRpc { _, _, _ -> error("No calls expected") }
        hub.attach(peer, "https://example.org", emptySet(), emptySet())
        val original = checkNotNull(hub.session.value)
        hub.event("agent-tasks-changed")
        assertEquals(1L, original.taskRevision.value)
        assertEquals(0L, hub.revision.value)
        hub.detach()
        hub.event("agent-task-conversation")
        assertEquals(1L, original.taskRevision.value)
        hub.attach(peer, "https://other.example.org", emptySet(), emptySet())
        hub.event("message-pins-changed")
        assertEquals(1L, hub.revision.value)
        assertEquals(0L, hub.session.value!!.taskRevision.value)
    }

    @Test fun refreshesBoundReadersOnHostEventsWithoutReloadingAllPagesForCreditsOrFolders() {
        val hub = IntegrationHub()
        hub.attach(OpenBotRpc { _, _, _ -> error("No calls expected") }, "https://example.org", emptySet(), emptySet())
        val session = checkNotNull(hub.session.value)
        hub.event("openbot-credits-changed")
        hub.event("sidebar-folders-changed")
        assertEquals(1L, session.creditRevision.value)
        assertEquals(1L, session.sidebarRevision.value)
        assertEquals(0L, hub.revision.value)
        listOf("vault-changed", "bots-changed", "usage-limit-reached", "provider-accounts-changed", "skills-changed",
            "library-folders-changed").forEachIndexed { index, event ->
            hub.event(event)
            assertEquals(index.toLong() + 1, hub.revision.value)
        }
    }

    @Test fun vaultSummaryValidatesPermissionsAndDoesNotRetainSecrets() = runTest {
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            when (payload.jsonObject.string("path")) {
                "/v1/me" -> response("""{"role":"owner","disabled":false}""")
                "/v1/admin/vault/list" -> response("""{"status":"ready","items":[{"kind":"login","notes":"private"}]}""")
                else -> error("Unexpected request")
            }
        })
        val row = peer.summary(AdminPage.Vault).single()
        assertEquals("login", row.title)
        assertEquals("1 saved", row.detail)
        assertTrue(row.states.isEmpty())
    }

    @Test fun concurrentAdminReadsSharePreflightButWritesAlwaysRecheck() = runTest {
        var checks = 0
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            if (payload.jsonObject.string("path") == "/v1/me") {
                checks++
                kotlinx.coroutines.delay(10)
                response("""{"role":"owner","disabled":false}""")
            } else response("{}")
        })
        kotlinx.coroutines.coroutineScope {
            repeat(5) { launch { peer.call(route, emptyBody, admin = true) } }
        }
        assertEquals(1, checks)
        peer.call(route, emptyBody, write = true, admin = true)
        assertEquals(2, checks)
    }

    @Test fun memberCannotMutateAndLateResponseCannotRefreshNewSession() = runTest {
        val hub = IntegrationHub()
        val member = OpenBotRpc { _, payload, _ ->
            assertEquals("/v1/me", payload.jsonObject.string("path"))
            response("""{"role":"member","disabled":false}""")
        }
        assertTrue(runCatching { IntegrationSession(member).call(route, admin = true) }.isFailure)
        val slow = OpenBotRpc { _, _, _ -> hub.detach(); response("[]") }
        hub.attach(slow, "https://example.org", emptySet(), emptySet())
        val old = checkNotNull(hub.session.value)
        assertTrue(runCatching { old.call(route, write = true) }.isFailure)
        assertEquals(0L, hub.revision.value)
    }
}
