package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Test
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase3ParityTest {
    @Test fun desktopJoinsAndCapturesTheSelectedBotScreen() = withServer { server, client ->
        server.enqueue(MockResponse().setBody("""{"computers":[
            {"id":"b","kind":"bot","botIds":["b"]},
            {"id":"computer_t","kind":"team","botIds":["a","c"]}
        ]}"""))
        val computers = client.computerFrames().computers
        server.takeRequest()
        assertEquals(listOf("bot", "team"), computers.map { it.kind })
        assertEquals(listOf("a", "c"), computers.last().botIds)
        assertEquals(computers.last(), computers.forBot("c"))
        assertEquals(computers.first(), computers.forBot("b"))
        server.enqueue(MockResponse().setBody("{}"))
        assertEquals("vps/b", client.joinDesktop(computers.first().desktopBotId("b")!!))
        assertEquals("POST /api/bots/b/computer/join?viewer=proxy HTTP/1.1", server.takeRequest().requestLine)
        server.enqueue(MockResponse().setBody("{}"))
        val member = computers.last().desktopBotId("c")!!
        assertNull(computers.last().desktopBotId("unknown"))
        assertNull(computers.last().desktopBotId(null))
        assertEquals("vps/c", client.joinDesktop(member))
        assertEquals("POST /api/bots/c/computer/join?viewer=proxy HTTP/1.1", server.takeRequest().requestLine)
        server.enqueue(MockResponse().setBody("""{"png":"AAAA"}"""))
        assertEquals("AAAA", client.desktopScreenshot(member))
        assertEquals("POST /api/bots/c/computer/screenshot HTTP/1.1", server.takeRequest().requestLine)
    }

    @Test fun serverHandshakeReadsBigEndianServerInitAfterSecurityResult() {
        val opening = byteArrayOf(1, 1, 0, 0, 0, 0, 7, -128, 4, 56) + ByteArray(20)
        assertEquals(RfbStatus.Ready(1920, 1080), RfbProtocol.serverInit(opening))
        assertNull(RfbProtocol.serverInit(opening.copyOf(9)))
        assertNull(RfbProtocol.serverInit(opening.apply { this[5] = 1 }))
    }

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
    fun voiceTtsSttCleanAndLiveCallEndpoints() = withServer { server, client ->
        server.enqueue(MockResponse().setBody("""{"voices":[{"id":"v1","name":"Aria","provider":"elevenlabs"}]}"""))
        val voices = client.ttsVoices(query = "aria", current = "v1")
        assertEquals(1, voices.size)
        assertEquals("Aria", voices[0].name)
        assertEquals("/api/tts/voices?q=aria&current=v1", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"ready":true,"utterances":["Hello there."]}"""))
        val prep = client.ttsPrepare("Hello there.", "v1")
        assertTrue(prep.ready)
        assertEquals(listOf("Hello there."), prep.utterances)
        assertEquals("/api/tts/prepare", server.takeRequest().path)

        val mp3Bytes = byteArrayOf(0x49, 0x44, 0x33, 0x03)
        server.enqueue(MockResponse().setHeader("Content-Type", "audio/mpeg").setBody(Buffer().write(mp3Bytes)))
        val spoken = client.ttsSpeak("Hello", "v1")
        assertEquals("audio/mpeg", spoken.mime)
        assertEquals(4, spoken.bytes.size)
        assertEquals("/api/tts/speak", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"text":"hello world"}"""))
        val transcript = client.ttsTranscribe(byteArrayOf(1, 2, 3), language = "en-US")
        assertEquals("hello world", transcript)
        val sttReq = server.takeRequest()
        assertEquals("/api/tts/transcribe?language=en-US", sttReq.path)
        assertEquals("audio/wav", sttReq.getHeader("Content-Type"))

        server.enqueue(MockResponse().setBody("""{"text":"Hello, world."}"""))
        assertEquals("Hello, world.", client.voiceClean("um hello world"))
        assertEquals("/api/voice/clean", server.takeRequest().path)

        // Live call session, current, settings, end
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"call":{"callId":"c-1","botId":"b1","botName":"Nova","threadId":"t1"},"transport":{"type":"webrtc","sdp":"v=0-answer"}}"""))
        val session = client.startLiveSession("b1", "t1", "v=0-offer")
        assertEquals("c-1", session.call?.callId)
        assertEquals("v=0-answer", session.answerSdp)
        val liveReq = server.takeRequest()
        assertEquals("/api/live/session", liveReq.path)
        assertEquals("android", WireJson.parseToJsonElement(liveReq.body.readUtf8()).jsonObject.str("client"))

        server.enqueue(MockResponse().setBody("""{"call":{"callId":"c-1","botId":"b1","botName":"Nova","threadId":"t1"}}"""))
        assertEquals("c-1", client.currentLiveCall()?.callId)
        assertEquals("/api/live/call", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"live":{"provider":"openai","voice":"verse","readTypedReplies":true,"idleMinutes":10}}"""))
        val settings = client.patchLiveSettings(readTypedReplies = true, idleMinutes = 10)
        assertTrue(settings.readTypedReplies)
        assertEquals(10, settings.idleMinutes)
        assertEquals("/api/live/settings", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"call":{"callId":"c-1","botId":"b1","botName":"Nova","threadId":"t1"}}"""))
        assertNotNull(client.endLiveCall("c-1"))
        assertEquals("/api/live/call/end", server.takeRequest().path)
    }

    @Test
    fun roomsSectionsInboxRoutinesVaultFeedbackUpdatesAndDesktopFrames() = withServer { server, client ->
        // Room patch & delete
        server.enqueue(MockResponse().setBody("""{"group":{"id":"g1","name":"Core","description":"Eng","bulletin":"Ship","memberIds":["b1","b2"],"threadId":"tg1"}}"""))
        val room = client.patchRoomFull("g1", name = "Core", description = "Eng", bulletin = "Ship", memberIds = listOf("b1", "b2"), unread = false)
        assertEquals("Core", room?.name)
        assertEquals("Ship", room?.bulletin)
        assertEquals("/api/groups/g1", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        client.deleteRoom("g1")
        assertEquals("DELETE", server.takeRequest().method)

        // Sidebar sections
        server.enqueue(MockResponse().setBody("""{"sections":["Work","Personal"]}"""))
        assertEquals(listOf("Work", "Personal"), client.moveBotsToSection("Work", listOf("b1")))
        assertEquals("/api/sidebar-sections", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"sections":["Team","Personal"]}"""))
        assertEquals(listOf("Team", "Personal"), client.renameSection("Work", "Team"))
        assertEquals("PATCH", server.takeRequest().method)

        server.enqueue(MockResponse().setBody("""{"sections":["Personal"]}"""))
        assertEquals(listOf("Personal"), client.deleteSection("Team"))
        assertEquals("DELETE", server.takeRequest().method)

        // Notifications inbox
        server.enqueue(MockResponse().setBody("""{"notifications":[{"id":"n1","title":"Done","body":"Finished task","botId":"b1","threadId":"t1","read":false,"createdAt":1700000000000}]}"""))
        val notes = client.notifications()
        assertEquals(1, notes.size)
        assertFalse(notes[0].read)
        assertEquals("/api/notifications", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        client.markNotificationRead("n1")
        assertEquals("/api/notifications/n1/read", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        client.markAllNotificationsRead()
        assertEquals("/api/notifications/read-all", server.takeRequest().path)

        // Routines with runs & delete
        server.enqueue(MockResponse().setBody("""{"routines":[{"id":"r1","botId":"b1","name":"Morning brief","prompt":"Summarize","enabled":true}],"runs":[{"id":"run1","routineId":"r1","status":"completed","startedAt":1700000000000,"summary":"All green"}]}"""))
        val rSnap = client.routinesWithRuns(sinceMs = 1699000000000L)
        assertEquals(1, rSnap.routines.size)
        assertEquals(1, rSnap.runs.size)
        assertEquals("/api/routines?since=1699000000000", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        client.deleteRoutine("r1")
        assertEquals("DELETE", server.takeRequest().method)

        // Vault logins & secrets
        server.enqueue(MockResponse().setBody("""{"logins":[{"id":"l1","site":"github.com","username":"dev","source":"settings","hasTotp":true},{"id":"1password:x","site":"aws.com","username":"ops","source":"1password"}]}"""))
        val logins = client.savedLogins()
        assertEquals(2, logins.size)
        assertFalse(logins[0].readOnly)
        assertTrue(logins[1].readOnly)
        assertEquals("/api/logins", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        client.deleteSavedLogin("l1")
        assertEquals("/api/logins/l1", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"secrets":[{"id":"s1","label":"OPENAI_KEY","site":"openai.com","bots":["b1"]}]}"""))
        val secrets = client.savedSecrets()
        assertEquals("OPENAI_KEY", secrets.single().label)
        assertEquals("/api/saved-secrets", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        client.deleteSavedSecret("s1")
        assertEquals("/api/saved-secrets/s1", server.takeRequest().path)

        // Feedback & updates
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"fb-42"}"""))
        assertEquals("fb-42", client.sendFeedback("Great app!", "me@example.com"))
        assertEquals("/api/feedback", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"current":"0.2.44","latest":"0.2.45","available":true}"""))
        val upd = client.updateCheck()
        assertTrue(upd.available)
        assertEquals("0.2.45", upd.latest)
        assertEquals("/api/updates/check", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"releases":[{"version":"0.2.44","date":"2026-12-01","notes":["Voice improvements"]}]}"""))
        assertEquals(1, client.updateChangelog().size)
        assertEquals("/api/updates/changelog", server.takeRequest().path)

        // Desktop/VM frames
        server.enqueue(MockResponse().setBody("""{"configured":true,"available":true,"computers":[{"id":"vm1","label":"Cloud VM","kind":"vm","status":"ready","frame":{"width":1280,"height":720,"version":"v2","data":"AAAA"}}]}"""))
        val frames = client.computerFrames(mapOf("vm1" to "v1"))
        assertTrue(frames.configured)
        assertEquals("v2", frames.computers.single().version)
        assertTrue(server.takeRequest().path!!.startsWith("/api/computers/frames?have="))
    }

    @Test
    fun notificationDayGroupingDeepLinksAndSlashCommands() {
        val now = 1700050000000L
        val yesterday = now - 24L * 60 * 60 * 1000
        val groups = NotificationInbox.groupByDay(
            listOf(
                NotificationLogItem("1", "A", "", createdAt = now),
                NotificationLogItem("2", "B", "", createdAt = yesterday),
            ),
            nowMs = now,
            zone = ZoneOffset.UTC,
        )
        assertEquals(listOf("Today", "Yesterday"), groups.map { it.first })

        val botLink = DeepLinks.parse("openbot-native://bot/bot-1?thread=t-9")
        assertIs<DeepLinkTarget.OpenBot>(botLink)
        assertEquals("bot-1", botLink.botId)
        assertEquals("t-9", botLink.threadId)

        val threadLink = DeepLinks.parse("openbot-native://thread/t-55?bot=b2")
        assertIs<DeepLinkTarget.OpenThread>(threadLink)
        assertEquals("t-55", threadLink.threadId)

        val appLink = DeepLinks.parse("https://github.com/Ichiro786/openbot-native")
        assertIs<DeepLinkTarget.OpenPlugin>(appLink)
        assertEquals("linear", appLink.appId)

        val link = "openbot-native://slack/oauth?code=${java.util.UUID.randomUUID()}&state=${"a".repeat(64)}"
        assertTrue(DeepLinks.parse(link) is DeepLinkTarget.SlackOAuth)
        assertNull(DeepLinks.parse(link + "&state=other"))
        assertNull(DeepLinks.parse(link + "#fragment"))
        assertNull(DeepLinks.parse(link.substringBefore("&")))
        assertNull(DeepLinks.parse(link.replace("/oauth", "/wrong")))

        assertNull(DeepLinks.parse("https://example.com/nope"))

        assertEquals(listOf("/find"), SlashCommands.match("/fi").map { it.name })
        assertTrue(SlashCommands.match("hello").isEmpty())
    }
}
