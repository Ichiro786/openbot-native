package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class EditorsTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw)
    private var reply = "{}"
    private var status = 200
    private var member = """{"role":"owner","disabled":false}"""
    private val calls = mutableListOf<JsonObject>()
    private val rpc = OpenBotRpc { op, payload, _ ->
        assertEquals("http.request", op)
        val call = payload.jsonObject
        val me = call.text("path") == "/v1/me"
        if (!me) calls.add(call)
        buildJsonObject {
            put("status", if (me) 200 else status)
            put("body", json(if (me) member else reply))
        }
    }
    private suspend fun open(vararg absent: String) = Editors.open(rpc, setOf("dashboard-v1", "workflows-pause-v1"), absent.toSet())
    private fun checkCall(path: String, method: String = "POST", body: String? = null) {
        val last = calls.last()
        assertEquals(path, last.text("path"))
        assertEquals(method, last.text("method"))
        if (body != null) assertEquals(json(body), last["body"])
    }
    private val body get() = calls.last().getValue("body").jsonObject

    @Test fun rolesCapabilitiesAndRedaction() = runBlocking {
        for (value in listOf("""{"role":"member","disabled":false}""", """{"role":"owner","disabled":true}""", "{}")) {
            member = value
            assertTrue(runCatching { open() }.exceptionOrNull() is RpcFailure.Unsupported)
        }
        member = """{"role":"admin","disabled":false}"""
        val api = open("agent-backup-models-v1")
        assertTrue(runCatching { api.backups("a") }.exceptionOrNull() is RpcFailure.Unsupported)
        assertTrue(calls.isEmpty())
        status = 403
        reply = """{"error":"private webhook secret"}"""
        val failure = runCatching { api.agents() }.exceptionOrNull()
        assertEquals("HTTP 403", failure?.message)
    }

    @Test fun agentIdentityAndModel() = runBlocking {
        val api = open()
        val draft = Identity(" Ada ", "", "Research")
        reply = """[{"provider":"openai","id":"gpt-5","name":"GPT"}]"""
        val model = api.models().single()
        checkCall("/v1/agents/models", "GET", "null")
        assertTrue(runCatching { draft.copy(name=" ").validate() }.isFailure)
        assertTrue(runCatching { model.copy(model="").validate() }.isFailure)
        reply = """{"id":"a","name":"Ada"}"""
        api.create(draft, model, "seed", 150, "12345678-1234-4321-8321-123456789abc")
        checkCall("/v1/agents")
        assertEquals("Ada", body.text("name"))
        assertEquals("gpt-5", body.text("model"))
        assertEquals("openai", body.text("provider"))
        assertEquals(JsonPrimitive(150), body["avatarHue"])
        api.edit("a", draft)
        checkCall("/v1/agents/a","PATCH","""{"agentId":"a","name":"Ada","title":"","description":"Research"}""")
        assertTrue(runCatching { api.edit("../a", draft) }.isFailure)
        reply = "{}"
        api.setModel("a", model)
        checkCall("/v1/agent-pending-runtime/update", body="""{"agentId":"a","provider":"openai","model":"gpt-5"}""")
    }

    @Test fun fileConflictAndBackups() = runBlocking {
        val api = open()
        reply = """{"fileName":"AGENTS.md","text":"new","exists":true}"""
        assertEquals("new",api.instructions("a","new","old").text("text"))
        checkCall("/v1/admin/agents/instructions/save",body="""{"agentId":"a","text":"new","expected":"old"}""")
        val order = listOf(ModelChoice("openai","two"), ModelChoice("openai","one","default"))
        reply = """{"backupModels":{"automatic":false,"order":[{"provider":"openai","model":"two"},{"provider":"openai","model":"one","providerAccountId":"default"}]},"usageLimitReturn":null}"""
        assertEquals(order,api.backups("a", Backups(false,order))?.order)
        checkCall("/v1/admin/agents/backup-models/update")
        assertEquals(json(reply).jsonObject["backupModels"],body["backupModels"])
        assertTrue(runCatching { api.backups("a", Backups(false,order+order)) }.isFailure)
    }

    @Test fun channels() = runBlocking {
        val api = open()
        reply = """{"id":"c","name":"Team"}"""
        val draft = Identity("Team","Ops","Share updates")
        api.saveChannel("c",draft,listOf("a","b"),"b",true,"op")
        checkCall("/v1/channels/commands",body="""{"type":"save","operationId":"op","channelId":"c","update":true,
            "draft":{"name":"Team","title":"Ops","instructions":"Share updates","members":[{"agentId":"a"},{"agentId":"b"}],"leadAgentId":"b"}}""")
        assertTrue(runCatching { api.saveChannel("c",draft,listOf("a"),"b",false,"op") }.isFailure)
        api.saveChannel("c",draft,listOf("a"),null,false,"op")
        assertFalse("update" in body)
        reply = """{"id":"m","channelId":"c","text":"remember"}"""
        api.memory("c","m","remember")
        checkCall("/v1/channels/memories/update",body="""{"channelId":"c","memoryId":"m","text":"remember"}""")
    }

    @Test fun templateTablesDashboardAndLibrary() = runBlocking {
        val api = open()
        reply = """{"agentId":"a","name":"Ada","skills":[],"routines":[],"publication":null,"skillsError":null}"""
        api.preview("a")
        checkCall("/v1/admin/agents/template-preview",body="""{"agentId":"a"}""")
        reply = """{"templateId":"t","shareUrl":"https://example.org/t","publishedAt":"now"}"""
        api.publish("a",true)
        checkCall("/v1/admin/agents/template-publish",body="""{"agentId":"a","card":null}""")
        reply = """[{"name":"Sales","rowCount":3,"ownerAgentId":null}]"""
        assertEquals("Sales",api.tables().single().text("name"))
        reply = """{"revision":1,"folders":[],"placement":{}}"""
        api.renameFolder("f","Work")
        checkCall("/v1/library-folders/actions",body="""{"type":"rename","folderId":"f","name":"Work"}""")
        reply = """{"cards":[]}"""
        assertTrue(api.dashboard().isEmpty())
        checkCall("/v1/dashboard",body="{}")
        assertTrue(runCatching { Editors.open(rpc,emptySet(),emptySet()).dashboard() }.exceptionOrNull() is RpcFailure.Unsupported)
    }

    @Test fun usageScope() = runBlocking {
        reply = """{"agentId":"a","startDate":"2026-01-01","endDate":"2026-01-07","timeZone":"Europe/Paris","totals":{"processedTokens":10,"sessions":1,"turns":2}}"""
        val api = open()
        assertEquals(10L,api.usage("a","2026-01-01","2026-01-07","Europe/Paris").tokens)
        checkCall("/v1/agents/a/analytics?startDate=2026-01-01&endDate=2026-01-07&timeZone=Europe%2FParis","GET","null")
        assertTrue(runCatching { api.usage(null,"2026-01-01","2026-01-07","Europe/Paris") }.isFailure)
    }

    @Test fun schedules() = runBlocking {
        val api = open()
        assertTrue(runCatching { schedule("24:00") }.isFailure)
        assertTrue(runCatching { schedule("08:00","2026-02-29") }.isFailure)
        val owner = RoutineOwner("channel","c")
        reply = """{"routine":{"id":"r","name":"Check"}}"""
        api.saveRoutine(owner,null,"Check","Review",true,"UTC",schedule("08:05","2027-01-01"))
        checkCall("/v1/routines-once/create",body="""{"owner":{"kind":"channel","id":"c"},"name":"Check","instruction":"Review","active":true,"timezone":"UTC","schedule":{"kind":"once","date":"2027-01-01","time":"08:05"}}""")
        reply = """{"id":"r","name":"Check","agentId":"a"}"""
        api.saveRoutine(RoutineOwner("agent","a"),null,"Check","Review",true,"UTC",schedule("08:05"))
        checkCall("/v1/agents/a/routines")
        assertEquals("daily",body.getValue("schedule").jsonObject.text("kind"))
    }

    @Test fun graphSaveConflictAndRestore() = runBlocking {
        val api = open()
        val graph = newGraph()
        reply = """{"ok":false,"conflict":{}}"""
        assertTrue(runCatching { api.saveGraph("w",2,graph) }.isFailure)
        reply = """{"ok":true,"revision":3}"""
        api.saveGraph("w",2,graph)
        checkCall("/v1/workflows/save-graph",body="""{"workflowId":"w","baseRevision":2,"graph":$graph}""")
        assertTrue(runCatching { api.saveGraph("w",2,json("{}").jsonObject) }.isFailure)
        reply = """{"summary":{"id":"w","title":"Flow"},"revision":4,"graph":$graph,"triggers":[]}"""
        assertEquals(graph,api.restore("w","v")["graph"])
        checkCall("/v1/workflows/restore-version",body="""{"workflowId":"w","versionId":"v"}""")
    }
    @Test fun localOwnerAndSession() = runBlocking {
        var current = true
        val api = Editors.open(rpc, emptySet(),emptySet()) { current }
        reply = """{"serverId":"new","name":"Studio","published":false}"""
        assertFalse(api.createLocal("Studio").flag("published"))
        checkCall("/v1/admin/host/local-servers/create",body="""{"name":"Studio"}""")
        member = """{"role":"admin","disabled":false}"""
        assertTrue(runCatching { api.createLocal("Studio") }.exceptionOrNull() is RpcFailure.Unsupported)
        current = false
        assertTrue(runCatching { api.agents() }.exceptionOrNull() is RpcFailure.Unsupported)
        assertEquals(1,calls.size)
    }

    @Test fun actions() = runBlocking {
        val api = open()
        reply = """{"bot":{"id":"b"},"layout":{}}"""
        api.duplicate("a","12345678-1234-4321-8321-123456789abc")
        checkCall("/v1/agents/a/duplicate")
        reply = "null"
        api.deleteAgent("a")
        checkCall("/v1/agents/a","DELETE","null")
        api.deleteChannel("c")
        checkCall("/v1/channels/delete",body="""{"channelId":"c"}""")
        reply = "{}"
        api.deleteTable("Sales")
        checkCall("/v1/admin/shared-tables/delete",body="""{"name":"Sales"}""")
        api.publish("a",false)
        checkCall("/v1/admin/agents/template-unpublish",body="""{"agentId":"a"}""")
        api.decide("s",false)
        checkCall("/v1/workflows/decide",body="""{"stepId":"s","approved":false}""")
        api.stopRun("run")
        checkCall("/v1/workflows/stop-run",body="""{"runId":"run"}""")
        reply = """{"runs":[],"soloSteps":[],"nextBefore":null}"""
        api.runs("w")
        checkCall("/v1/workflows/runs",body="""{"workflowId":"w","limit":50}""")
        reply = """{"deliveries":[],"runs":[]}"""
        api.github("w")
        checkCall("/v1/workflows/github/history",body="""{"workflowId":"w"}""")
    }
}
