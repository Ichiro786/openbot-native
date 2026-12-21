package bot.openbot.nativeapp.protocol.openbot

import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class EmailAuthTest {
    private val api = "https://api.openbot.run"
    private val calls = mutableListOf<Request>()
    private val replies = ArrayDeque<Pair<Int, String>>()
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        assertEquals(api, request.url.toString().removeSuffix(request.url.encodedPath))
        calls += request
        val (status, body) = replies.removeFirst()
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
            .message("fixture").body(body.toResponseBody()).build()
    }.build()

    private fun reply(body: String, status: Int = 200) { replies.add(status to body) }
    private fun Request.json() = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @Test fun deviceNameIsBoundedAndSanitized() {
        assertEquals("My Phone", mobileDeviceName("  My  Phone\u0000  "))
        assertEquals("Mobile device", mobileDeviceName("\u200b"))
        assertEquals(80, mobileDeviceName("A".repeat(90)).length)
    }

    @Test fun expiredMobileTicketIsActionable() {
        reply("""{"error":{"code":"invalid_mobile_ticket"}}""", 401)
        val pairing = Pairing(api, "a".repeat(32), HostBinding("h", "b".repeat(43)))
        assertThrows(TransportError.ExpiredTicket::class.java) {
            AccountClient(client).redeem(pairing, "device", "Phone")
        }
    }

    @Test fun emailSignInListsAndBindsDirectoryHostWithoutRedeem() {
        val login = EmailAuth(client)
        reply("""{"challengeId":"challenge","resendAt":123}""")
        val challenge = login.start(" User@EXAMPLE.org ", "request")
        val start = calls.single()
        assertEquals("POST", start.method)
        assertEquals("/v1/auth/email/start", start.url.encodedPath)
        assertEquals("request", start.headers["Idempotency-Key"])
        assertEquals("""{"email":"user@example.org"}""", start.json())
        assertEquals(123L, challenge.resendAt)
        reply("""{"sessionToken":"fake-token","user":{"id":"u","email":"user@example.org","name":null,"avatarUrl":null,"chatColor":null}}""")
        val session = login.verify(challenge, " abcd-2345 ", "device", "  Phone  ")
        val verify = calls.last()
        assertEquals("/v1/mobile-auth/email/verify", verify.url.encodedPath)
        assertEquals("POST", verify.method)
        assertEquals(
            """{"challengeId":"challenge","code":"ABCD2345","deviceId":"device","deviceName":"Phone","platform":"android"}""", verify.json())
        assertFalse(session.toString().contains("fake-token"))
        reply("""{"hosts":[{},{"hostId":"gcp","name":"openbot-server","logoKey":null,"devicePublicKey":"key","membershipId":"m","role":"owner","hosted":true}]}""")
        val hosts = login.hosts(session)
        assertEquals("/v2/remote/hosts/", calls.last().url.encodedPath)
        assertEquals("GET", calls.last().method)
        assertEquals("Bearer fake-token", calls.last().header("Authorization"))
        val selected = hosts.single()
        assertEquals("openbot-server", selected.name)
        assertTrue(selected.hosted)
        val bound = session.bind(selected)
        assertEquals(HostBinding("gcp", remoteHostFingerprint("key")), bound.binding)
        assertEquals("u", bound.user.id)
        assertEquals(3, calls.size)

        reply("""{"sessionId":"s","hostId":"gcp","expiresAt":456,
            "sessionTicket":{"ticket":"fixture","expiresAt":123,"signalUrl":"wss://example.org/signal"}}""")
        val bootstrap = RemoteDirectory(bound, client).createBootstrap(bound.binding.hostId, "public")
        assertEquals("s", bootstrap.sessionId)
        assertEquals("/v2/remote/sessions/", calls.last().url.encodedPath)
        assertEquals("""{"hostId":"gcp","clientPublicKey":"public"}""", calls.last().json())
        assertEquals("Bearer fake-token", calls.last().header("Authorization"))
        assertEquals(4, calls.size)

        reply("", 204)
        AccountClient(client).revoke(session)
        assertEquals("DELETE", calls.last().method)
        assertEquals("/v1/mobile-auth/session", calls.last().url.encodedPath)
        assertEquals("Bearer fake-token", calls.last().header("Authorization"))
    }

    @Test fun emailRejectsBadInputAndHostBoundResponse() {
        val login = EmailAuth(client)
        assertThrows(IllegalArgumentException::class.java) { login.start("bad@", "request") }
        reply("""{"challengeId":"challenge","resendAt":123}""")
        val challenge = login.start("u@example.org", "request")
        assertThrows(IllegalArgumentException::class.java) { login.verify(challenge, "01234567", "device", "Phone") }
        reply("""{"host":null,"user":{"id":"u","email":"e","name":null,"avatarUrl":null},"sessionToken":"fake-token"}""")
        assertThrows(TransportError.InvalidResponse::class.java) { login.verify(challenge, "ABCDEFGH", "device", "Phone") }
        reply("""{"error":{"code":"sign_in_code_expired","message":"ABCDEFGH"}}""", 401)
        val error = assertThrows(TransportError.Http::class.java) { login.verify(challenge, "ABCDEFGH", "device", "Phone") }
        assertEquals("sign_in_code_expired", error.code)
        assertFalse(error.toString().contains("ABCDEFGH"))
        assertEquals(3, calls.size)
    }
}
