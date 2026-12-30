package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

// Bodies follow the admin-wire codecs of host v0.97.0 (packages/contracts/src/team-protocol).
class HostSettingsTest {
    private val calls = mutableListOf<JsonObject>()
    private val offered = setOf("agent-skill-limit-v1", "new-agent-skills-v1", "host-remote-control-policy-v1", "provider-download-v1",
        "custom-provider-unreadable-v1", "member-account-usage-v1", "usage-refresh-v1", "provider-account-speeds-v1", "agent-model-fixed-effort-v1", "workspace-path-find-v1", "chat-history-v1", "agent-delete-provider-history-v1")

    private suspend fun editors(offer: Set<String> = offered, answers: Map<String, String>) = Editors.open(OpenBotRpc { _, payload, _ ->
        val path = payload.jsonObject.text("path").orEmpty()
        if (path != "/v1/me") calls += payload.jsonObject
        buildJsonObject {
            put("status", 200)
            put("body", Json.parseToJsonElement(if (path == "/v1/me") """{"role":"owner","disabled":false}""" else answers.getValue(path)))
        }
    }, offer, emptySet())
    private fun sent() = calls.last().record("body")

    @Test fun skillLimitOnlyTakesTheHostsChoices() = runTest {
        val snapshot = """{"limit":40,"choices":[20,40,80]}"""
        val api = editors(answers = mapOf("/v1/admin/host/agent-skill-limit" to snapshot, "/v1/admin/host/agent-skill-limit/update" to """{"limit":80,"choices":[20,40,80]}"""))
        val limit = api.skillLimit()
        assertEquals(SkillLimit(40, listOf(20, 40, 80)), limit)
        assertEquals(80L, api.setSkillLimit(80, limit.choices).limit)
        assertEquals("""{"limit":80}""", sent().toString())
        assertThrows(IllegalArgumentException::class.java) { kotlinx.coroutines.runBlocking { api.setSkillLimit(50, limit.choices) } }
    }

    @Test fun newAgentSkillsChangeOneAtATime() = runTest {
        val api = editors(answers = mapOf("/v1/admin/host/new-agent-skills" to """{"skillIds":["a"]}""", "/v1/admin/host/new-agent-skills/update" to """{"skillIds":["a","github:o/r/s"]}"""))
        assertEquals(listOf("a"), api.newAgentSkills())
        assertEquals(listOf("a", "github:o/r/s"), api.setNewAgentSkill("github:o/r/s", true))
        assertEquals("""{"skillId":"github:o/r/s","enabled":true}""", sent().toString())
    }

    @Test fun screenPolicyRefusesAnUnknownAudience() = runTest {
        val api = editors(answers = mapOf("/v1/admin/host/remote-control-policy" to """{"access":"admins","askOnHost":true,"askAvailable":false}""",
            "/v1/admin/host/remote-control-policy/update" to """{"access":"owner","askOnHost":false,"askAvailable":true}"""))
        assertEquals(ScreenPolicy("admins", true, false), api.screenPolicy())
        assertEquals("owner", api.setScreenPolicy("owner", false).access)
        assertEquals("""{"access":"owner","askOnHost":false}""", sent().toString())
        val odd = editors(answers = mapOf("/v1/admin/host/remote-control-policy" to """{"access":"guests","askOnHost":true,"askAvailable":true}"""))
        assertThrows(RpcFailure.Malformed::class.java) { kotlinx.coroutines.runBlocking { odd.screenPolicy() } }
    }

    @Test fun accountUsageReadsSecondsAndLeavesOutEmptyWindows() {
        val rows = Json.parseToJsonElement("""{"limits":[
            {"id":"codex","accountId":"default","primary":{"usedPercent":25.5,"windowDurationMins":300,"resetsAt":1767100000},"secondary":null,"creditsAvailable":true},
            {"id":"claude","accountId":"a0123456789abcdef","primary":null,"secondary":{"usedPercent":90,"windowDurationMins":null,"resetsAt":null}}]}""").jsonObject.accountUsage()
        assertEquals(1_767_100_000_000L, rows[0].primary?.resets)
        assertTrue(rows[0].credits)
        assertNull(rows[1].primary)
        assertEquals(90.0, rows[1].secondary!!.percent, 0.0)
        assertFalse(rows[1].credits)
    }

    @Test fun usageRefreshSaysWhetherTheProviderAnswered() = runTest {
        val api = editors(answers = mapOf("/v1/usage/refresh" to """{"failed":true}"""))
        assertFalse(api.refreshUsage("codex"))
        assertEquals("""{"provider":"codex"}""", sent().toString())
    }

    @Test fun speedsKeepOnlyAccountsWithAFasterTier() {
        val speeds = Json.parseToJsonElement("""{"providers":[{"provider":"codex","accounts":[{"accountId":"default","models":[{"id":"gpt-5.3","fastServiceTier":"priority"},{"id":"gpt-5.1"}]}]}]}""").jsonObject.accountSpeeds()
        assertEquals(listOf(AccountSpeed("codex", "default", "gpt-5.3", "priority", null)), speeds)
    }

    @Test fun downloadsAndUnreadableProvidersCallTheirRoutes() = runTest {
        val api = editors(answers = mapOf("/v1/admin/provider-downloads/measure" to """{"bytes":1048576,"versions":2}""", "/v1/admin/provider-downloads/remove" to "{}",
            "/v1/admin/providers/custom-unreadable/list" to """[{"key":"local-ai","name":"Local AI","wholeList":true},{"key":"other","name":null}]""",
            "/v1/admin/providers/custom-unreadable/remove" to """[{"key":"other","name":null}]"""))
        assertEquals(ProviderDownload(1_048_576, 2), api.providerDownload("codex"))
        api.removeProviderDownload("codex")
        assertEquals("/v1/admin/provider-downloads/remove", calls.last().text("path"))
        assertThrows(IllegalArgumentException::class.java) { kotlinx.coroutines.runBlocking { api.providerDownload("../codex") } }
        val listed = api.unreadableProviders()
        assertEquals(listOf(true, false), listed.map { it.wholeList })
        assertEquals(listOf("other"), api.removeUnreadable("local-ai").map { it.key })
    }

    @Test fun aFixedEffortModelLosesItsEffortChoice() = runTest {
        val api = editors(answers = mapOf("/v1/agent-model-fixed-effort/list" to """{"models":[{"provider":"claude","id":"haiku"}]}"""))
        val fixed = api.fixedEffort()
        assertEquals(setOf("claude" to "haiku"), fixed)
        val choice = ModelChoice("claude", "haiku", effort = "high", levels = listOf("low", "high"))
        assertEquals(emptyList<String>(), choice.withoutEffortIn(fixed).levels)
        assertNull(choice.withoutEffortIn(fixed).effort)
        assertEquals(choice, ModelChoice("claude", "haiku", effort = "high", levels = listOf("low", "high")).withoutEffortIn(emptySet()))
        // An older host is never asked.
        calls.clear()
        assertEquals(emptySet<Pair<String, String>>(), editors(emptySet(), emptyMap()).fixedEffort())
        assertTrue(calls.isEmpty())
    }

    @Test fun aPathIsFoundOrNot() = runTest {
        val api = editors(answers = mapOf("/v1/workspace-path/find" to """{"path":null}"""))
        assertNull(api.findWorkspacePath("agent-1", "notes/plan.md"))
        assertEquals("""{"agentId":"agent-1","path":"notes/plan.md"}""", sent().toString())
    }

    @Test fun historyIsDeletedForOneChatOnly() = runTest {
        val api = editors(answers = mapOf("/v1/agent-history/delete" to "{}", "/v1/channels/history/delete" to "{}"))
        api.deleteHistory(agent = "agent-1", provider = true)
        assertEquals("/v1/agent-history/delete", calls.last().text("path"))
        assertEquals("""{"agentId":"agent-1","deleteProviderHistory":true}""", sent().toString())
        api.deleteHistory(channel = "room-1")
        assertEquals("""{"channelId":"room-1"}""", sent().toString())
        assertThrows(IllegalArgumentException::class.java) { kotlinx.coroutines.runBlocking { api.deleteHistory("a", "b") } }
        // A host without the provider part never gets the field.
        val older = editors(offered - "agent-delete-provider-history-v1", mapOf("/v1/agent-history/delete" to "{}"))
        older.deleteHistory(agent = "agent-1", provider = true)
        assertEquals("""{"agentId":"agent-1"}""", sent().toString())
    }

    @Test fun backupsKeepTheirSwitchPercent() = runTest {
        val saved = """{"backupModels":{"automatic":true,"order":[{"provider":"claude","model":"sonnet"}],"switchAtPercentLeft":10},"usageLimitReturn":null}"""
        val api = editors(offered + SWITCH_PERCENT, mapOf("/v1/admin/agents/backup-models" to saved, "/v1/admin/agents/backup-models/update" to saved))
        val backups = api.backups("agent-1")!!
        assertEquals(10L, backups.switchAt)
        api.backups("agent-1", backups.copy(switchAt = 20))
        assertEquals(20L, sent().record("backupModels").count("switchAtPercentLeft"))
        // An older host neither reads nor gets the percent, and keeps its own.
        val older = editors(offered, mapOf("/v1/admin/agents/backup-models/update" to saved))
        older.backups("agent-1", backups.copy(switchAt = 20))
        assertNull(sent().record("backupModels")["switchAtPercentLeft"])
    }
}
