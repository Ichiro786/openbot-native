package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Updates0246Test {

    private fun withServer(block: suspend (MockWebServer, WorkspaceClient) -> Unit) = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("").toString().removeSuffix("/")
            val client = WorkspaceClient(DirectTransport(base, "test-token", "test"))
            block(server, client)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun artifactCardAndDraftParseAndValidateUrls() {
        val msg = Message.from(buildJsonObject {
            put("id", "m-art")
            put("role", "bot")
            put("kind", "text")
            put("at", 1_000L)
            put("text", "Made the document \"Launch Plan\": https://artifacts.openbot.run/a123")
            put("artifact", buildJsonObject {
                put("id", "a0123456789abcdefghijk")
                put("title", "Launch Plan")
                put("kind", "doc")
                put("format", "pm")
                put("version", 3)
                put("url", "https://artifacts.openbot.run/a0123456789abcdefghijk")
                put("change", "updated")
                put("note", "Added rollout checklist")
                put("lines", buildJsonArray {
                    add(JsonPrimitive("Launch Plan"))
                    add(JsonPrimitive("Goals"))
                    add(JsonPrimitive("""Ship \[Android\] 1.1.0 by Friday."""))
                })
                put("share", "link")
                put("updatedAt", 2_000L)
            })
        })!!
        val card = msg.artifact
        assertNotNull(card)
        assertTrue(msg.isRichCard)
        assertEquals("Launch Plan", card.title)
        assertEquals(3, card.version)
        assertEquals("updated", card.change)
        assertEquals("Added rollout checklist", card.note)
        assertEquals("link", card.share)
        val peek = card.peekLines()
        assertEquals(2, peek.size)
        assertEquals(ArtifactPeekLine("Goals", heading = true), peek[0])
        assertEquals(ArtifactPeekLine("Ship [Android] 1.1.0 by Friday.", heading = false), peek[1])

        assertEquals("https://artifacts.openbot.run/x", safeArtifactUrl("https://artifacts.openbot.run/x"))
        assertEquals("http://localhost:3000/a", safeArtifactUrl("http://localhost:3000/a"))
        assertEquals("http://127.0.0.1:4173/a", safeArtifactUrl("http://127.0.0.1:4173/a"))
        assertNull(safeArtifactUrl("http://example.com/a"))
        assertNull(safeArtifactUrl("javascript:alert(1)"))

        val frame = Frame.parse(buildJsonObject {
            put("kind", "runtime")
            put("event", buildJsonObject {
                put("threadId", "t-1")
                put("type", "turn.progress")
                put("activity", "tool")
                put("tool", "mcp__agents__create_artifact")
                put("itemId", "toolu_1")
                put("artifact", buildJsonObject {
                    put("action", "create")
                    put("title", "Tip calculator")
                    put("kind", "app")
                    put("lines", 142)
                    put("section", "Layout")
                })
            })
        }) as Frame.Runtime
        assertEquals("Tip calculator", frame.artifactDraft?.title)
        assertEquals("app", frame.artifactDraft?.kind)
        assertEquals(142, frame.artifactDraft?.lines)
        assertEquals("Layout", frame.artifactDraft?.section)
        assertEquals("create", ArtifactDraft.writeAction("mcp__agents__create_artifact"))
        assertEquals("update", ArtifactDraft.writeAction("update_artifact"))
        assertNull(ArtifactDraft.writeAction("read_file"))
    }

    @Test
    fun documentCardAndExportHandleCsvFormulasSafely() {
        val msg = Message.from(buildJsonObject {
            put("id", "m-doc")
            put("role", "bot")
            put("kind", "text")
            put("at", 1_000L)
            put("text", "Made the sheet \"Budget\".")
            put("document", buildJsonObject {
                put("botId", "bot-1")
                put("id", "d_0123456789ab")
                put("title", "Q1/Budget: 2026?")
                put("kind", "sheet")
                put("bytes", 2048)
                put("rows", 12)
                put("columns", 3)
                put("grid", buildJsonArray {
                    add(buildJsonArray { add(JsonPrimitive("Item")); add(JsonPrimitive("Cost")) })
                    add(buildJsonArray { add(JsonPrimitive("Cloud")); add(JsonPrimitive("40")) })
                })
                put("updatedAt", 3_000L)
                put("version", 2)
                put("change", "updated")
            })
        })!!
        val doc = msg.document
        assertNotNull(doc)
        assertTrue(msg.isRichCard)
        assertEquals("Sheet · 12 rows · 3 columns", doc.shapeLine())
        assertEquals("Q1_Budget_ 2026_.csv", documentFileName(doc.title, doc.kind))
        assertEquals("text/csv", documentMime(doc.kind))

        val exported = String(documentExportBytes("sheet", "Name,Formula,Num\nAlice,=SUM(A1:A2),-12.50\n"), Charsets.UTF_8)
        assertTrue(exported.startsWith("\uFEFF"))
        assertTrue("'=SUM(A1:A2)" in exported)
        assertTrue(",-12.50" in exported, "negative plain number must not be escaped as formula")
    }

    @Test
    fun referencesParseSendOutboxAndFetchEndpoints() = withServer { server, client ->
        val msg = Message.from(buildJsonObject {
            put("id", "m-ref")
            put("role", "user")
            put("kind", "text")
            put("at", 1_000L)
            put("text", "Check @Launch Plan and @notes.md")
            put("refs", buildJsonArray {
                add(buildJsonObject { put("kind", "artifact"); put("id", "a0123456789abcdefghijk"); put("label", "Launch Plan") })
                add(buildJsonObject { put("kind", "file"); put("path", "/tmp/notes.md"); put("label", "notes.md") })
            })
        })!!
        assertEquals(2, msg.refs.size)
        assertEquals("artifact", msg.refs[0].kind)
        assertEquals("Launch Plan", msg.refs[0].label)

        // Outbox backward-compatible decode + refs roundtrip
        val legacyJson = """[{"botId":"b1","roomId":null,"threadId":"t1","text":"hi","replyToId":null,"sendId":"s1","at":10}]"""
        val legacyOutbox = Outbox.decode(legacyJson)
        assertEquals(1, legacyOutbox.items.size)
        assertTrue(legacyOutbox.items[0].refs.isEmpty())

        val outbox = Outbox(listOf(Outgoing("b1", null, "t1", "hi @Launch Plan", null, "s2", 20, refs = msg.refs)))
        val decoded = Outbox.decode(outbox.encode())
        assertEquals(msg.refs, decoded.items[0].refs)

        // Send includes refs without label
        server.enqueue(MockResponse().setResponseCode(202).setBody("""{"ok":true}"""))
        client.send("b1", null, "t1", "hi @Launch Plan", refs = msg.refs, sendId = "s2")
        val sendReq = server.takeRequest()
        val body = WireJson.parseToJsonElement(sendReq.body.readUtf8()).jsonObject
        val sentRefs = body.arr("refs")!!
        assertEquals(2, sentRefs.size)
        assertNull((sentRefs[0] as kotlinx.serialization.json.JsonObject)["label"])
        assertEquals("a0123456789abcdefghijk", (sentRefs[0] as kotlinx.serialization.json.JsonObject).str("id"))

        // Config + reference-files + document + artifacts
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"cloudHome":true,"references":{"files":true}}"""))
        val cfg = client.config()
        assertEquals("/api/config", server.takeRequest().path)
        assertTrue(cfg.cloudHome)
        assertTrue(cfg.referencesOffered)
        assertTrue(cfg.referencesFiles)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"files":[{"path":"/w/quote.txt","name":"quote.txt","folder":"w"}]}"""))
        val files = client.referenceFiles("t1", "quote")
        assertEquals("/api/threads/t1/reference-files?q=quote", server.takeRequest().path)
        assertEquals(listOf(ReferenceFile("/w/quote.txt", "quote.txt", "w")), files)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"d_1234567890ab","botId":"b1","title":"Notes","kind":"markdown","bytes":10,"createdAt":1,"updatedAt":2,"version":1,"by":"bot","content":"# Hi"}"""))
        val fullDoc = client.document("b1", "d_1234567890ab")
        assertEquals("# Hi", fullDoc?.content)
        assertEquals("/api/bots/b1/documents/d_1234567890ab", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"artifacts":[{"id":"a0123456789abcdefghijk","title":"Tracker","kind":"app","format":"html","state":"active","head":2,"share":{"level":"private","linkRole":"view","pinnedVersion":null},"role":"owner","owner":{"name":"Arshaan"},"createdBy":{"kind":"bot","botName":"Dom"},"createdAt":1,"updatedAt":2,"viewCount":3,"url":"https://artifacts.openbot.run/a0123456789abcdefghijk"}]}"""))
        val list = client.artifacts(fresh = true)
        assertEquals("/api/artifacts?fresh=1", server.takeRequest().path)
        assertTrue(list.ok)
        assertEquals(1, list.artifacts.size)
        assertEquals("Dom", list.artifacts[0].createdByBotName)
    }

    @Test
    fun accountCheckAndNotificationsReadParseProperly() {
        val errMsg = Message.from(buildJsonObject {
            put("id", "m-check")
            put("role", "bot")
            put("kind", "activity")
            put("at", 5_000L)
            put("text", "Google needs you to verify this account before Antigravity can answer.")
            put("tool", buildJsonObject {
                put("name", "error: Google verification")
                put("ok", false)
                put("terminal", true)
                put("reason", "account_check")
                put("errorRef", "D-7F3K")
                put("verifyUrl", "https://accounts.google.com/signin/continue")
            })
        })!!
        val info = errMsg.failedReply
        assertNotNull(info)
        assertEquals("Account verification needed", info.title)
        assertEquals("account_check", info.reason)
        assertEquals("https://accounts.google.com/signin/continue", safeVerifyUrl(info.verifyUrl))
        assertEquals("https://antigravity.google", safeVerifyUrl("https://evil.test/accounts.google.com"))
        assertEquals("https://antigravity.google", safeVerifyUrl(null))

        val readFrame = Frame.parse(buildJsonObject {
            put("kind", "notifications.read")
            put("threadId", "t-42")
            put("ids", buildJsonArray { add(JsonPrimitive("n1")); add(JsonPrimitive("n2")) })
        }) as Frame.NotificationsRead
        assertEquals("t-42", readFrame.threadId)
        assertEquals(listOf("n1", "n2"), readFrame.ids)
    }

    @Test
    fun messageRefsMatcherPickerAndSpanSplitterWorkEndToEnd() {
        val artRef = MessageRef(kind = "artifact", id = "a1", label = "Launch Plan")
        val docRef = MessageRef(kind = "document", id = "d1", botId = "b1", label = "Budget")
        val fileRef = MessageRef(kind = "file", path = "/w/notes.md", label = "notes.md")

        assertTrue(MessageRefs.containsTag("Check @Launch Plan today", "Launch Plan"))
        assertTrue(MessageRefs.containsTag("(@Budget) looks good", "Budget"))
        assertFalse(MessageRefs.containsTag("email@Launch Plan", "Launch Plan"))
        assertFalse(MessageRefs.containsTag("Check @Budgeting", "Budget"))

        val active = MessageRefs.activeInText(listOf(artRef, docRef, fileRef), "See @Launch Plan and @notes.md")
        assertEquals(listOf(artRef, fileRef), active)

        assertTrue(MessageRefs.queryAfterTag("Launch Plan please review", listOf("Launch Plan")))
        assertFalse(MessageRefs.queryAfterTag("Launch", listOf("Launch Plan")))

        val artMsg = Message.from(buildJsonObject {
            put("id", "m1"); put("role", "bot"); put("kind", "text"); put("at", 100L); put("text", "")
            put("artifact", buildJsonObject {
                put("id", "a1"); put("title", "Launch Plan"); put("kind", "doc"); put("url", "https://artifacts.openbot.run/a1")
            })
        })!!
        val docMsg = Message.from(buildJsonObject {
            put("id", "m2"); put("role", "bot"); put("kind", "text"); put("at", 200L); put("text", "")
            put("document", buildJsonObject {
                put("botId", "b1"); put("id", "d1"); put("title", "Budget"); put("kind", "sheet"); put("bytes", 128)
            })
        })!!
        val made = MessageRefs.madeInChat(listOf(artMsg, docMsg))
        assertEquals(2, made.size)
        assertEquals("Budget", made[0].value.label)
        assertEquals("Launch Plan", made[1].value.label)

        val hiddenBot = Bot.from(buildJsonObject {
            put("id", "b-hidden"); put("name", "Ghost"); put("hidden", true); put("threadId", "t-ghost")
            put("tasks", buildJsonArray {
                add(buildJsonObject { put("threadId", "t-ghost-task"); put("title", "Secret Thread"); put("updatedAt", 999L) })
            })
        })!!
        val botWithFilteredTasks = Bot.from(buildJsonObject {
            put("id", "b1"); put("name", "Dom"); put("threadId", "t-cur")
            put("tasks", buildJsonArray {
                add(buildJsonObject { put("threadId", "t-cur"); put("title", "Current") })
                add(buildJsonObject { put("threadId", "t-other"); put("title", "API Migration"); put("updatedAt", 900L) })
                add(buildJsonObject { put("threadId", "t-new"); put("title", "New thread"); put("updatedAt", 1000L) })
                add(buildJsonObject { put("threadId", "t-arch"); put("title", "Archived Work"); put("archivedAt", 500L); put("updatedAt", 1100L) })
                add(buildJsonObject { put("threadId", "t-bg"); put("title", "Bg Job"); put("background", true); put("updatedAt", 1200L) })
            })
        })!!
        val choices = MessageRefs.choices(
            query = "",
            made = made,
            bots = listOf(botWithFilteredTasks, hiddenBot),
            rooms = emptyList(),
            currentThreadId = "t-cur",
            files = listOf(ReferenceFile("/w/notes.md", "notes.md", "w")),
        )
        assertEquals(4, choices.size)
        assertEquals(listOf(RefSection.MADE, RefSection.MADE, RefSection.CHATS, RefSection.FILES), choices.map { it.section })
        assertEquals("API Migration", choices[2].value.label)

        assertNull(safeArtifactUrl("https://evil@artifacts.openbot.run/a1"))
        assertEquals("https://artifacts.openbot.run/a1", safeArtifactUrl("https://artifacts.openbot.run/a1"))
        assertEquals("Check @Launch Planning and today" to 27, MessageRefs.removeTag("Check @Launch Planning and @Launch Plan today", "Launch Plan"))
        assertNull(MessageRefs.removeTag("Check @Launch Planning", "Launch Plan"))

        val spans = MessageRefs.splitSpans("Review @Launch Plan and @notes.md now", listOf(artRef, fileRef))
        assertEquals(5, spans.size)
        assertEquals(RefTextSpan.Text("Review "), spans[0])
        assertEquals(RefTextSpan.Ref("@Launch Plan", artRef), spans[1])
        assertEquals(RefTextSpan.Text(" and "), spans[2])
        assertEquals(RefTextSpan.Ref("@notes.md", fileRef), spans[3])
        assertEquals(RefTextSpan.Text(" now"), spans[4])
    }
}
