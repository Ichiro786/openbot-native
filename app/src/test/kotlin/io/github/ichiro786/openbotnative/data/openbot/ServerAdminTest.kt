package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ServerAdminTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private val calls = mutableListOf<JsonObject>()

    private suspend fun editors(role: String = "owner", offered: Set<String> = emptySet(), absent: Set<String> = emptySet(), answers: Map<String, String>) =
        Editors.open(OpenBotRpc { _, payload, _ ->
            val path = payload.jsonObject.text("path").orEmpty()
            if (path != "/v1/me") calls += payload.jsonObject
            buildJsonObject {
                put("status", 200)
                put("body", Json.parseToJsonElement(if (path == "/v1/me") """{"role":"$role","disabled":false}""" else answers.getValue(path)))
            }
        }, offered, absent)

    @Test fun rolesKeepEverythingThatWasNotChanged() = runTest {
        val before = """{"revision":4,"mine":{},"everyone":{"a":"chat"},"roles":[{"id":"r1","name":"Support","agents":{"a":"manage"},"memberIds":["m1"]},{"id":"r2","name":"Sales","agents":{},"memberIds":[]}]}"""
        val api = editors(answers = mapOf("/v1/agent-access" to before, "/v1/agent-access/set" to before))
        val access = api.access()
        assertEquals("manage", access.roles.first().agents["a"])
        api.saveAccess(access.withRole(access.roles[1].copy(members = listOf("m2", "m2"))))
        val sent = calls.last().record("body")
        assertEquals(4L, sent.count("revision"))
        assertEquals(json(before)["everyone"], sent["everyone"])
        assertEquals(json(before).rows("roles")[0], sent.rows("roles")[0])
        assertEquals("""["m2"]""", sent.rows("roles")[1]["memberIds"].toString())
    }

    @Test fun aMemberCanNotReadRoles() = runTest {
        assertThrows(RpcFailure.Http::class.java) { json("""{"revision":4,"mine":{"a":"chat"}}""").teamAccess() }
        assertEquals(RpcFailure.Unsupported::class.java, runCatching { editors("member", answers = emptyMap()) }.exceptionOrNull()?.javaClass)
    }

    @Test fun auditReadsAsSentences() {
        fun text(change: String) = json("""{"id":"1","at":"2026-12-01T10:00:00.000Z","actor":{"id":"m","name":"Ada"},"change":$change}""").auditEntry().text
        assertEquals("Ada changed Bo from member to admin", text("""{"kind":"member-role","member":{"id":"b","name":"Bo"},"from":"member","to":"admin"}"""))
        assertEquals("Ada took the role Sales from Bo", text("""{"kind":"role-member","role":{"id":"r","name":"Sales"},"member":{"id":"b","name":"Bo"},"added":false}"""))
        assertEquals("Ada changed Sales from can read to can manage on Max", text("""{"kind":"agent-level","role":{"id":"r","name":"Sales"},"agent":{"id":"a","name":"Max"},"from":"view","to":"manage"}"""))
        assertEquals("Ada changed a setting", text("""{"kind":"something-new"}"""))
    }

    @Test fun updatesOnlyStartWhereTheHostAllowsIt() {
        fun status(remote: String, phase: String, restart: String = "null") = json("""{"phase":"$phase","currentVersion":"0.95.0","availableVersion":"0.97.0","progress":null,"errorCode":null,"remoteUpdates":"$remote","autoDownload":true,"autoInstall":false,"restart":$restart}""").hostUpdate()
        assertTrue(status("allowed", "ready").canStart)
        assertFalse(status("disabled", "ready").canStart)
        assertFalse(status("managed", "available").canStart)
        val waiting = status("allowed", "ready", """{"requestedBy":null,"mode":"when-idle","waitingFor":["agent-turn","something-new"]}""")
        assertTrue(waiting.busy && !waiting.canStart)
        assertEquals(listOf("an agent at work"), waiting.waiting)
    }

    @Test fun aCopyIsReadBackInOrderAndRefusedWhenDamaged() = runTest {
        val api = editors(answers = mapOf("/v1/instance-transfer/apply" to "{}", "/v1/instance-transfer-full-copy/apply" to
            """{"agents":[{"agentId":"n","name":"Max"}],"skipped":[{"key":"k2","name":"Lea","reason":"Too large"}],"signIn":["codex"],"warnings":[]}"""))
        val preview = json("""{"token":"t","appVersion":"0.97.0","exportedAt":null,"agents":[{"key":"k1","name":"Max","title":"Helper","description":"","skillCount":2,"routineCount":0,"memoryCount":1,"fileCount":0,"fileBytes":0,"nameExists":true}],"hasSettings":true,"warnings":["One"]}""").copyPreview(CopyKind.Server)
        assertEquals("2 skills, 1 memories", preview.agents.single().detail)
        assertTrue(preview.agents.single().exists && preview.settings)
        val result = api.addCopy(preview, listOf("k1"), emptyList(), settings = true, preferences = false, zone = "UTC")
        assertEquals("""{"token":"t","keys":["k1"],"includeSettings":true,"includeServerPreferences":false,"timezone":"UTC"}""", calls.last()["body"].toString())
        assertEquals(listOf("Lea" to "Too large"), result.skipped)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc".toByteArray()))
    }

    @Test fun variablesNeverSendAHiddenValueBack() = runTest {
        val answer = """{"provider":"claude","variables":[{"name":"PROXY","value":"http://x","sensitive":false,"stored":true},{"name":"KEY","value":"","sensitive":true,"stored":true}]}"""
        val api = editors(answers = mapOf("/v1/admin/host/provider-environment" to answer, "/v1/admin/host/provider-environment/update" to answer))
        val rows = api.variables("claude")
        assertNull(rows[1].value)
        api.saveVariables("claude", rows)
        assertEquals("""[{"name":"PROXY","value":"http://x","sensitive":false},{"name":"KEY","value":null,"sensitive":true}]""", calls.last().record("body")["variables"].toString())
        assertTrue(runCatching { api.saveVariables("claude", listOf(Variable("1BAD", "x", false, false))) }.isFailure)
    }

    @Test fun argumentsKeepTheirQuotes() {
        val args = listOf("--name", "two words", "", "-v")
        assertEquals(args, splitArgs(joinArgs(args)))
        assertEquals(listOf("a b", "c"), splitArgs("'a b'  c"))
    }

    private val totals = """"uncachedInput":1,"cachedInput":400,"cacheCreation":0,"output":1,"estimatedCostUsd":1.5,"sessions":2,"userMessages":3,"assistantMessages":4,"turns":5,"missingUsageTurns":0,"unpricedRecords":0,"incompleteRecords":0"""

    @Test fun usageLeavesOutWhatCameFromTheCache() {
        val report = json("""{"totals":{"processedTokens":1000,$totals},"daily":[{"date":"2026-12-02","processedTokens":600,$totals},{"date":"2026-12-01","processedTokens":400,$totals}],
            "models":[{"provider":"codex","model":"gpt-5","share":0.75,"processedTokens":700,$totals}],"agents":[],"providerDaily":[]}""").usageReport()
        assertEquals(600L, report.fresh)
        assertEquals(listOf(0L, 200L), report.days.map { it.tokens })
        assertEquals(300L, report.models.single().second.tokens)
    }

    @Test fun theYearCountsStreaksAndSteps() {
        val last = LocalDate.of(2026, 12, 29)
        fun day(back: Long, tokens: Long, messages: Long = 1) = UsageDay(last.minusDays(back), tokens, messages, null)
        val year = ActivityYear(listOf(day(1, 100), day(2, 50), day(3, 10), day(10, 0), day(11, 30), day(12, 30), day(13, 30), day(14, 30)), last)
        assertEquals(3, year.current)
        assertEquals(5, year.longest)
        assertEquals(listOf(0, 4, 3, 1), (0L..3L).map { year.level(last.minusDays(it)) })
        assertEquals(1, year.level(last.minusDays(10)))
        assertEquals(0, ActivityYear(listOf(day(2, 5)), last).current)
    }
}

class AgentExtrasTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun aSpreadsheetNeverRunsACell() {
        assertEquals("a,\"b,\"\"c\"\"\"\r\n'=SUM(A1),-5", csv(listOf(listOf("a", "b,\"c\""), listOf("=SUM(A1)", "-5"))))
        assertEquals("'-1+cmd", csv(listOf(listOf("-1+cmd"))))
    }

    @Test fun tableCellsBecomeText() {
        val page = json("""{"columns":["n","t","b"],"rows":[[1.5,null,{"bytes":12}]],"total":1,"next":null}""").tablePage()
        assertEquals(listOf("1.5", "", "12 bytes"), page.rows.single())
        assertNull(page.next)
    }

    @Test fun aFolderChangeSaysWhatStoodInTheWay() {
        assertNull(json("""{"outcome":"added","path":"/a","replaced":[]}""").folderOutcome())
        assertEquals("The server protects this folder.", json("""{"outcome":"refused","path":"/a","refusal":"protected"}""").folderOutcome())
        assertTrue(json("""{"outcome":"covered","path":"/a","coverage":{"reason":"in-workspace","folder":"/w"}}""").folderOutcome()!!.contains("workspace"))
        assertNotNull(json("""{"outcome":"covered","path":"/a","folder":"/w"}""").folderOutcome())
    }
}
