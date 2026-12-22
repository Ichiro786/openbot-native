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
    @Test fun fastModeWritesOnlyToAgentAndChecksAcknowledgement() = runBlocking {
        val editor = open()
        reply = """{"fastMode":true}"""
        editor.setFastMode("a", true)
        checkCall("/v1/agent-fast-mode/update", body = """{"agentId":"a","fastMode":true}""")
        assertTrue(runCatching { editor.setFastMode("a", false) }.isFailure)
        assertNull(open("agent-fast-mode-v1").fastMode("a", ModelChoice("codex", "m")))
        assertEquals(2, calls.size)
    }

    @Test fun perAgentUpdatesKeepOtherGrantsAndRevisions() = runBlocking {
        val editor = open()
        reply = """{"agentId":"a","id":"m","text":"new"}"""
        editor.editMemory("a","m","new")
        checkCall("/v1/agents/a/memories/m", "PATCH", """{"text":"new"}""")
        reply = "{}"
        editor.clearContext("a")
        checkCall("/v1/agent-context/clear", body = """{"agentId":"a"}""")
        val api = open()
        reply = """{"access":"full","autoApprove":false,"autoApproveLocked":false}"""
        api.agentSetting("a", "access", JsonPrimitive("full"))
        checkCall("/v1/admin/agents/settings/update", body = """{"agentId":"a","access":"full"}""")
        reply = "{}"
        api.inclusion("a", "m", 9, "essential")
        checkCall("/v1/agent-memories/inclusion", body = """{"agentId":"a","changes":[{"memoryId":"m","inclusion":"essential","expectedRevision":9}]}""")
        val acl = json("""{"agents":["b"],"everyone":"none","roles":{"r":"use"}}""").jsonObject
        reply = """{"revision":3}"""
        api.grant("srv", 2, acl, "a", true)
        checkCall("/v1/mcp-access/set", body = """{"revision":2,"mcpServerId":"srv","access":{"agents":["b","a"],"everyone":"none","roles":{"r":"use"}}}""")
    }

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

    @Test fun createUsesFirstAvailableModelWithEffortOrOmitsAllForHostDefault() = runBlocking {
        val api = open()
        reply = """[{"provider":"codex","id":"retired","listing":"kept"},
            {"provider":"codex","id":"current","defaultReasoningEffort":"high"},
            {"provider":"codex","id":"second","defaultReasoningEffort":"low"}]"""
        val draft = Identity("Ada", "", "")
        val choice = api.models().first()
        reply = """{"id":"a"}"""
        api.create(draft, choice, "mobile:abc", null, operationId())
        assertEquals("current", body.text("model"))
        assertEquals("high", body.text("reasoningEffort"))
        api.create(draft, null, "mobile:abc", null, operationId())
        assertTrue(body.keys.none { it in setOf("provider","model","reasoningEffort","providerAccountId") })
    }

    @Test fun exactColourUsesSeparateRouteAndEditPreservesUnchangedFields() = runBlocking {
        val api = open()
        val avatar = bot.openbot.nativeapp.data.AgentAvatar("mobile:abc").custom("#123456")
        reply = """{"id":"a","agents":[{"agentId":"a","color":"#123456"}]}"""
        val draft = Identity("Ada", "", "")
        api.create(draft, null, avatar.seed, avatar.hue, operationId(), avatar.color)
        val created = calls.first().record("body")
        assertEquals(avatar.seed, created.text("avatarSeed"))
        assertFalse("avatarColor" in created)
        checkCall("/v1/agent-colors/set",body="""{"agentId":"a","color":"#123456"}""")
        val changed = avatar.withFace("poulpe","timide")
        api.edit("a", draft, changed, avatar)
        checkCall("/v1/agents/a","PATCH")
        assertEquals(changed.seed, body.text("avatarSeed"))
        assertFalse("avatarHue" in body)
        reply = """{"id":"a","agents":[]}"""
        api.edit("a", draft, changed.copy(color=null, hue=100), changed)
        checkCall("/v1/agent-colors/set",body="""{"agentId":"a","color":null}""")
    }

    @Test fun providerGroupsRespectKeptModelsAndCustomHarness() = runBlocking {
        val rpc = OpenBotRpc { _, payload, _ ->
            val response = when (payload.jsonObject.text("path")) {
                "/v1/me" -> member
                "/v1/agents/models" -> """[{"provider":"pi","id":"local/a"},{"provider":"pi","id":"b"},{"provider":"codex","id":"old"}]"""
                "/v1/model-visibility/kept" -> """{"models":[{"provider":"codex","id":"old"}]}"""
                "/v1/admin/providers/custom-model-settings/list" -> """[{"id":"local","harness":"pi"}]"""
                else -> error("Unexpected request")
            }
            buildJsonObject { put("status", 200); put("body", json(response)) }
        }
        val api = Editors.open(rpc, setOf("model-visibility-kept-v1", "custom-provider-model-settings-v1"), emptySet())
        val groups = api.providerChoices()
        assertEquals(setOf("custom-endpoint", "pi"), groups.keys)
        assertEquals(ModelChoice("pi", "local/a"), groups.getValue("custom-endpoint").single())
        assertEquals(ModelChoice("pi", "b"), groups.getValue("pi").single())
    }

    @Test fun libraryMutationsUseFolderSnapshotsAndScopeFileDeletion() = runBlocking {
        val api = open()
        reply = """{"revision":1,"folders":[],"placement":{}}"""
        api.createLibraryFolder("a","Reports",null)
        assertEquals("create", body.string("type"))
        assertEquals("a", body.string("agentId"))
        api.moveLibraryFolder("f",null)
        checkCall("/v1/library-folders/actions", body = """{"type":"move","folderId":"f","parentId":null,"beforeFolderId":null}""")
        api.placeLibraryFile("file:1","f")
        checkCall("/v1/library-folders/actions", body = """{"type":"place","fileIds":["file:1"],"folderId":"f"}""")
        api.deleteLibraryFolder("f")
        checkCall("/v1/library-folders/actions", body = """{"type":"delete","folderId":"f"}""")
        reply = "{}"
        api.deleteLibraryFile("file:1")
        checkCall("/v1/storage/delete-file", body = """{"fileId":"file:1"}""")
        assertTrue(runCatching { open("storage-v1").deleteLibraryFile("f") }.isFailure)
        assertEquals(5, calls.size)
    }
}
