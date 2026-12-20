package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class UploadAndModelCatalogTest {
    @Test fun desktopQueryHandlesBothHandshakeModes() {
        assertEquals("ws://host/websockify?botId=a%2Bb&controlLeaseId=x%20y",
            desktopUrl("ws://host/websockify", "a+b", "x y"))
        assertEquals("ws://host/websockify?rfb=server&botId=a&controlLeaseId=b%26c",
            desktopUrl("ws://host/websockify?rfb=server", "a", "b&c"))
    }

    @Test fun fastModeUsesEngineDefault() {
        val models = listOf("other", "normal", "mini").map { ModelOption(it, it) }
        val engine = Instance("test", "Test", "test", true, null, "normal", models, emptyList())
        val fast = requireNotNull(ModelCatalog.toggleFast(engine, ModelSelection("test", null)))
        assertEquals("mini", fast.model)
        assertEquals("normal", ModelCatalog.toggleFast(engine, fast)?.model)
    }

    @Test fun fastModeRespectsProviderAndAvailability() {
        val models = listOf(ModelOption("full", "Full", "p"), ModelOption("flash", "Flash", "other"),
            ModelOption("fast", "Fast", "p", custom = true), ModelOption("lite", "Lite", "p", orgBlocked = true),
            ModelOption("gpt-mini2", "Mini", "p"))
        val instance = Instance("test", "Test", "test", true, null, null, models, emptyList())
        val current = ModelSelection("test", "full")
        val fast = requireNotNull(ModelCatalog.toggleFast(instance, current))
        assertEquals("gpt-mini2", fast.model)
        assertEquals(current, ModelCatalog.toggleFast(instance, fast))
        assertNull(ModelCatalog.toggleFast(instance.copy(models = models.dropLast(1)), current))
        assertEquals("fast", ModelCatalog.toggleFast(instance, current, listOf(ModelVariant("fast", "Fast")))?.variant)
    }


    private fun pngBytes(): ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D,
    )

    private fun jpegBytes(size: Int = 16): ByteArray = ByteArray(size).apply {
        this[0] = 0xFF.toByte()
        this[1] = 0xD8.toByte()
        this[2] = 0xFF.toByte()
        this[3] = 0xE0.toByte()
    }

    private fun heicBytes(): ByteArray = byteArrayOf(
        0x00, 0x00, 0x00, 0x18,
        'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
        'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte(),
    )

    @Test
    fun sniffsPngAndJpegWhenDeclaredMimeIsMissingOrWildcard() {
        val pngPlan = UploadMedia.plan("photo", null, pngBytes(), "u1")
        assertEquals("image/png", pngPlan.mime)
        assertTrue(pngPlan.isImageAttachment)
        assertTrue(pngPlan.endpoint.startsWith("/api/attachments?uploadId=u1"))

        val jpgPlan = UploadMedia.plan("IMG_001.jpg", "image/*", jpegBytes(), "u2")
        assertEquals("image/jpeg", jpgPlan.mime)
        assertTrue(jpgPlan.isImageAttachment)
        assertTrue(jpgPlan.endpoint.startsWith("/api/attachments?uploadId=u2"))

        val octetJpg = UploadMedia.plan("IMG_002", "application/octet-stream", jpegBytes(), "u3")
        assertEquals("image/jpeg", octetJpg.mime)
        assertTrue(octetJpg.isImageAttachment)
    }

    @Test
    fun routesHeicAndOversizedImagesToFilesEndpoint() {
        val heicPlan = UploadMedia.plan("IMG_HEIC.heic", "image/heic", heicBytes(), "u4")
        assertEquals("image/heic", heicPlan.mime)
        assertFalse(heicPlan.isImageAttachment)
        assertTrue(heicPlan.endpoint.startsWith("/api/files?name=IMG_HEIC.heic&uploadId=u4"))

        val hugeJpeg = jpegBytes((UploadMedia.IMAGE_ATTACHMENT_MAX_BYTES + 1024).toInt())
        val hugePlan = UploadMedia.plan("huge.jpg", "image/jpeg", hugeJpeg, "u5")
        assertEquals("image/jpeg", hugePlan.mime)
        assertFalse(hugePlan.isImageAttachment)
        assertTrue(hugePlan.endpoint.startsWith("/api/files?name=huge.jpg&uploadId=u5"))
    }

    @Test
    fun workspaceClientUploadSendsSniffedMimeAndParsesResponse() = runBlocking {
        var capturedPath = ""
        var capturedContentType = ""
        val transport = object : Transport {
            override val kind = "test"
            override val label = "test"
            override suspend fun call(method: String, path: String, headers: Map<String, String>, body: ByteArray?, stream: Boolean, timeoutMs: Long): Reply {
                capturedPath = path
                capturedContentType = headers["Content-Type"].orEmpty()
                val json = """{"path":"/tmp/abc.png","name":"pic.png","bytes":12,"mime":"image/png"}"""
                return Reply(200, emptyMap(), ByteArrayInputStream(json.toByteArray()))
            }
            override fun close() {}
        }
        val uploaded = WorkspaceClient(transport).upload("pic", "application/octet-stream", pngBytes())
        assertTrue(capturedPath.startsWith("/api/attachments?uploadId="))
        assertEquals("image/png", capturedContentType)
        assertEquals("/tmp/abc.png", uploaded.path)
        assertTrue(uploaded.image)
    }

    @Test
    fun filtersOutUninstalledUnauthenticatedAndFoundCatalogProviders() {
        val rawJson = WireJson.parseToJsonElement(
            """
            {
              "instances": [
                {
                  "instanceId": "antigravity",
                  "displayName": "Antigravity",
                  "driverKind": "antigravityAgent",
                  "snapshot": { "state": "available", "authenticated": true, "account": { "email": "dev@example.com", "method": "login" } },
                  "capabilities": { "modelVariants": true },
                  "models": {
                    "default": "gemini-3-pro",
                    "options": [
                      {
                        "id": "gemini-3-pro",
                        "label": "Gemini 3 Pro",
                        "variants": [
                          { "id": "low", "label": "Low" },
                          { "id": "high", "label": "High" }
                        ]
                      },
                      { "id": "blocked-model", "label": "Blocked", "orgBlocked": true }
                    ]
                  }
                },
                {
                  "instanceId": "codex-uninstalled",
                  "displayName": "Codex",
                  "driverKind": "codex",
                  "snapshot": { "state": "unavailable", "reason": "CLI not installed" },
                  "models": { "default": "gpt-5", "options": [{ "id": "gpt-5", "label": "GPT-5" }] }
                },
                {
                  "instanceId": "claude-logged-out",
                  "displayName": "Claude Code",
                  "driverKind": "claudeAgent",
                  "snapshot": { "state": "available", "authenticated": false, "reason": "Sign in required" },
                  "models": { "default": "claude-sonnet", "options": [{ "id": "claude-sonnet", "label": "Claude Sonnet" }] }
                },
                {
                  "instanceId": "gemini-found-only",
                  "displayName": "Gemini CLI",
                  "driverKind": "geminiAgent",
                  "found": true,
                  "snapshot": { "state": "available", "authenticated": true },
                  "models": { "default": "gemini-2.5-pro", "options": [{ "id": "gemini-2.5-pro", "label": "Gemini 2.5 Pro" }] }
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val all = rawJson.arr("instances")!!.mapNotNull { (it as? JsonObject)?.let(Instance::from) }
        val filtered = ModelCatalog.filter(all, selectedInstanceId = "claude-logged-out")

        assertEquals(listOf("antigravity"), filtered.ready.map { it.id })
        assertEquals(listOf("gemini-3-pro"), filtered.ready.single().models.map { it.id })
        assertEquals("dev@example.com", filtered.ready.single().accountSubtitle)
        assertNotNull(filtered.selectedIssue)
        assertEquals("claude-logged-out", filtered.selectedIssue!!.id)
    }

    @Test
    fun mapsAntigravityVariantsAndEffortByModelCorrectly() {
        val antigravity = Instance(
            id = "ag",
            name = "Antigravity",
            kind = "antigravityAgent",
            available = true,
            reason = null,
            defaultModel = "gemini-3-pro",
            models = listOf(
                ModelOption(
                    id = "gemini-3-pro",
                    label = "Gemini 3 Pro",
                    variants = listOf(ModelVariant("low", "Low"), ModelVariant("medium", "Medium"), ModelVariant("high", "High")),
                ),
            ),
            efforts = emptyList(),
            authenticated = true,
            modelVariants = true,
        )

        val sel = ModelSelection(instanceId = "ag", model = "gemini-3-pro", variant = "high")
        val control = ModelCatalog.reasoningFor(antigravity, "gemini-3-pro", sel)
        assertTrue(control is ReasoningControl.Variant)
        val variantControl = control as ReasoningControl.Variant
        assertEquals(listOf("low", "medium", "high"), variantControl.variants.map { it.id })
        assertEquals("high", variantControl.current)

        // Switching from effort-based selection to Antigravity clears effort and preserves nothing incompatible
        val switched = ModelCatalog.selectModel(
            current = ModelSelection(instanceId = "codex", model = "gpt-5", effort = "xhigh"),
            instance = antigravity,
            option = antigravity.models.first(),
        )
        assertEquals("ag", switched.instanceId)
        assertEquals("gemini-3-pro", switched.model)
        assertNull(switched.effort)
        assertNull(switched.variant)

        // Effort-by-model engine only shows reasoning for models declaring effortLevels
        val effortByModelEngine = Instance(
            id = "openrouter",
            name = "OpenRouter",
            kind = "openaiCompat",
            available = true,
            reason = null,
            defaultModel = "m-plain",
            models = listOf(
                ModelOption(id = "m-plain", label = "Plain"),
                ModelOption(id = "m-think", label = "Thinker", efforts = listOf("low", "medium", "high", "xhigh")),
            ),
            efforts = listOf("low", "high"),
            effortByModel = true,
        )
        assertNull(ModelCatalog.reasoningFor(effortByModelEngine, "m-plain", ModelSelection("openrouter", "m-plain")))
        val thinkControl = ModelCatalog.reasoningFor(effortByModelEngine, "m-think", ModelSelection("openrouter", "m-think", effort = "xhigh"))
        assertTrue(thinkControl is ReasoningControl.Effort)
        assertEquals(listOf("low", "medium", "high", "xhigh"), (thinkControl as ReasoningControl.Effort).levels)
    }

    @Test
    fun setModelSerializesVariantAndUpdateBotDefault() = runBlocking {
        var sentBody = ""
        val transport = object : Transport {
            override val kind = "test"
            override val label = "test"
            override suspend fun call(method: String, path: String, headers: Map<String, String>, body: ByteArray?, stream: Boolean, timeoutMs: Long): Reply {
                sentBody = body?.decodeToString().orEmpty()
                return Reply(200, emptyMap(), ByteArrayInputStream("{}".toByteArray()))
            }
            override fun close() {}
        }
        WorkspaceClient(transport).setModel(
            botId = "b1",
            threadId = "t1",
            selection = ModelSelection(instanceId = "ag", model = "gemini-3-pro", variant = "high"),
            updateBotDefault = false,
        )
        val parsed = WireJson.parseToJsonElement(sentBody).jsonObject
        val ms = parsed.obj("modelSelection")!!
        assertEquals("ag", ms.str("instanceId"))
        assertEquals("gemini-3-pro", ms.str("model"))
        assertEquals("high", ms.str("variant"))
        assertEquals(false, parsed.bool("updateBotDefault"))
    }
}
