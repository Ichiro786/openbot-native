package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

class TransportTest {
    @Test fun settingsUseBoundBearer() {
        val session = decodeStoredSession(stored)
        fun checkCall(path: String, method: String = "GET", body: String = "") {
            val req = server.takeRequest(2,TimeUnit.SECONDS)!!
            assertEquals(path,req.path)
            assertEquals(method,req.method)
            assertEquals("Bearer fake-token", req.headers["Authorization"])
            assertEquals(body,req.body.readUtf8())
        }
        val id = "20dea808-8cf4-42fe-9de5-9bb0db964cd0"
        reply("""{"sessions":[{"sessionId":"$id","name":"Phone","kind":"mobile","current":false,"connectedAt":1,"lastActiveAt":2}]}""")
        val device = account.devices(session).single()
        checkCall("/v1/mobile-auth/devices?includeDesktop=true")
        reply(status=204)
        account.disconnect(session,device)
        checkCall("/v1/mobile-auth/devices/$id?includeDesktop=true","DELETE")
        assertThrows(IllegalArgumentException::class.java) { account.disconnect(session,device.copy(current=true)) }
        assertThrows(IllegalArgumentException::class.java) { account.disconnect(session,device.copy(kind="desktop")) }
        reply("""{"available":true,"hasCustomer":true,"servers":[]}""")
        assertTrue(account.billing(session).customer)
        checkCall("/v1/me/billing/")
        reply("""{"available":true,"balance":42}""")
        assertEquals(42L,account.credits(session))
        checkCall("/v1/me/credits/")
        val user = """{"id":"u","email":"e","name":"Mint","avatarUrl":null}"""
        reply(user)
        assertEquals("Mint",account.profile(session).user.name)
        checkCall("/v1/mobile-auth/session")
        reply(user)
        assertEquals("Mint",account.profile(session," Mint ").user.name)
        checkCall("/v1/me/profile","PATCH","""{"name":"Mint"}""")
        reply(user.replace("\"u\"","\"wrong\""))
        assertThrows(TransportError.IdentityMismatch::class.java) { account.profile(session) }
        checkCall("/v1/mobile-auth/session")
        reply("""{"invites":[{"role":"member","expiresAt":42,"revokedAt":null,"usedAt":null}]}""")
        assertEquals("member",directory.invitations().single().role)
        checkCall("/v2/remote/hosts/h/invites")
        reply("""{"transfer":null}""")
        assertNull(directory.transferExpiry())
        checkCall("/v2/remote/hosts/h/owner-transfer")
    }

    private val server = MockWebServer().apply { start() }
    private val api = server.url("/").toString().removeSuffix("/")
    private val binding = HostBinding("h", "LHDhK3oGRvkiefQnx7OOczTY5Tic_xZ6HcMOc_gmtoM")
    private val pairing = Pairing(api, "T".repeat(32), binding)
    private val client = OkHttpClient.Builder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()
    private val account = AccountClient(client)
    private val auth = """{"sessionToken":"fake-token","user":{"id":"u","email":"e","name":null,"avatarUrl":null,
        "analyticsEnabled":false,"chatColor":"blue","followUpPreferences":[1]},
        "host":{"hostId":"h","fingerprint":"${binding.fingerprint}"}}"""
    private val stored = """{"apiUrl":"$api",${auth.drop(1)}"""
    private val directory by lazy { RemoteDirectory(decodeStoredSession(stored), client) }
    private val ticket = """{"ticket":"secret","expiresAt":123,"signalUrl":"wss://example.org/signal"}"""
    private fun created(inline: String = "null") =
        """{"sessionId":"a/b","hostId":"h","expiresAt":456,"sessionTicket":$inline}"""

    @After fun close() = server.shutdown()

    private fun reply(body: String = "", status: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(status).setBody(body))
    }

    private fun request(path: String, body: String? = null, method: String = "POST") {
        val req = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals(method, req.method)
        assertEquals(path, req.path)
        assertEquals(if (path.startsWith("/v2")) "Bearer fake-token" else null, req.headers["Authorization"])
        if (body != null) assertEquals(Json.parseToJsonElement(body), Json.parseToJsonElement(req.body.readUtf8()))
    }

    private fun redeem() = account.redeem(pairing, "device", "Phone")

    @Test fun revocationUsesOnlyBoundOriginAndBearer() {
        reply(status = 204)
        account.revoke(decodeStoredSession(stored))
        val req = server.takeRequest(2,TimeUnit.SECONDS)!!
        assertEquals("DELETE", req.method)
        assertEquals("/v1/mobile-auth/session",req.path)
        assertEquals("Bearer fake-token", req.headers["Authorization"])
    }

    @Test fun redeemsAndValidatesStoredSession() {
        reply(auth)
        val session = redeem()
        assertEquals(api, session.api)
        assertEquals(binding, session.binding)
        assertEquals("fake-token", session.sessionToken)
        assertEquals(false, session.user.analyticsEnabled)
        assertEquals("[1]", session.user.followUpPreferences.toString())
        assertFalse(session.toString().contains(session.sessionToken))
        request("/v1/mobile-auth/redeem",
            """{"ticket":"${pairing.ticket}","deviceId":"device","deviceName":"Phone","platform":"android"}""")
        assertEquals(api, decodeStoredSession(stored.replace(api, "$api/")).api)
        for (bad in listOf(stored.replace(api, "http://public.test"), stored.replace("fake-token", ""),
            stored.replace("fake-token", "x".repeat(513)), stored.replace(binding.fingerprint, "bad"),
            stored.replace("false", "\"false\""), stored.replace("\"blue\"", "42"), "[]")) {
            assertThrows(TransportError.InvalidResponse::class.java) { decodeStoredSession(bad) }
        }
    }

    @Test fun rejectsInvalidOrOutdatedBeforeSendingAndChecksIdentity() {
        assertThrows(TransportError.OutdatedCode::class.java) {
            account.redeem(Pairing(api, pairing.ticket), "d", "n")
        }
        assertThrows(TransportError.InvalidPairing::class.java) {
            account.redeem(Pairing(api, "bad", binding), "d", "n")
        }
        assertEquals(0, server.requestCount)
        for (bad in listOf(auth.replace("\"h\"", "\"other\""), auth.replace(binding.fingerprint, "bad"),
            auth.replace("host", "missing"))) {
            reply(bad)
            assertThrows(TransportError.IdentityMismatch::class.java) { redeem() }
        }
        reply(auth.replace("fake-token", ""))
        assertThrows(TransportError.InvalidResponse::class.java) { redeem() }
    }

    @Test fun errorsAreBoundedAndRedacted() {
        reply("""{"error":{"message":"expired ${pairing.ticket} ${"x".repeat(300)}"}}""", 400)
        val error = assertThrows(TransportError.Http::class.java) { redeem() }
        assertEquals(400, error.status)
        assertTrue(error.serverMessage!!.startsWith("expired"))
        assertTrue(error.serverMessage.length <= 240)
        assertFalse(error.toString().contains(pairing.ticket))
        reply("""{"error":{"code":"denied","message":"Bearer fake-token"}}""", 401)
        val denied = assertThrows(TransportError.Http::class.java) { directory.listHosts() }
        assertEquals("denied", denied.code)
        assertFalse(denied.toString().contains("fake-token"))
        assertFalse(denied.serverMessage.orEmpty().contains("fake-token"))
        for (failure in listOf(IOException("fake-token"), SocketTimeoutException("fake-token"))) {
            val client = OkHttpClient.Builder().addInterceptor { throw failure }.build()
            val network = assertThrows(TransportError.Network::class.java) {
                AccountClient(client).redeem(pairing, "d", "n")
            }
            assertEquals(failure is SocketTimeoutException, network.timeout)
            assertFalse(network.toString().contains("fake-token"))
        }
    }

    @Test fun listsKeyedHostsAndRejectsMalformedFields() {
        val host = """{"hostId":"h","name":"Desk","logoKey":null,"devicePublicKey":"key","membershipId":"m",
            "role":"admin","memberLimit":2,"hosted":true,"hidden":false,"restartAvailable":false,"storageGb":1}"""
        reply("""{"hosts":[{},{"devicePublicKey":""},$host]}""")
        val entry = directory.listHosts().single()
        assertEquals("key", entry.devicePublicKey)
        assertEquals(2L, entry.memberLimit)
        request("/v2/remote/hosts/", method = "GET")
        for (bad in listOf(host.replace("admin", "guest"), host.replace(":2", ":0"),
            host.replace(":1", ":9007199254740992"), host.replace("true", "\"true\""),
            host.replace("\"key\"", "1"), host.replace("logoKey", "missing"))) {
            reply("""{"hosts":[$bad]}""")
            assertThrows(TransportError.InvalidResponse::class.java) { directory.listHosts() }
        }
        reply("""{"hosts":[{"hostId":"h","name":"Desk","logoKey":null,"devicePublicKey":"key","membershipId":"m","role":"owner"}]}""")
        val minimal = directory.listHosts().single()
        assertEquals(false, minimal.hosted)
        assertEquals(null, minimal.storageGb)
        reply("""{"hosts":[${host.replace("\"key\"", "\"other\"")}]}""")
        assertThrows(TransportError.IdentityMismatch::class.java) { directory.listHosts() }
    }

    private val sessions = "/v2/remote/sessions/"
    private val key = """{"clientPublicKey":"pk"}"""
    private fun bootstrap(existing: String? = null) = directory.createBootstrap("h", "pk", existing)

    @Test fun inlineTicketAndEnd() {
        reply(created(ticket))
        val result = bootstrap()
        assertEquals("a/b", result.sessionId)
        assertEquals(123L, result.expiresAt)
        assertEquals("secret", result.ticket)
        assertFalse(result.toString().contains(result.ticket))
        request(sessions, """{"hostId":"h","clientPublicKey":"pk"}""")
        reply(status = 204)
        directory.endSession(result.sessionId)
        request("${sessions}a%2Fb/end")
    }

    @Test fun reuseOrRecreateOnlyWhenGone() {
        reply(ticket)
        assertEquals("old", bootstrap("old").sessionId)
        request("${sessions}old/ticket", key)
        for (status in listOf(403, 404)) {
            reply(status = status)
            reply(created(ticket))
            assertEquals("a/b", bootstrap("old").sessionId)
            request("${sessions}old/ticket", key)
            request(sessions)
        }
        reply(status = 500)
        assertThrows(TransportError.Http::class.java) { bootstrap("old") }
        request("${sessions}old/ticket")
        assertEquals(6, server.requestCount)
    }

    @Test fun malformedInlineFallsBackAndSignalSchemeIsChecked() {
        reply(created(ticket.replace("wss:", "ws:")))
        reply(ticket.replace("wss://example.org", "ws://192.168.0.1"))
        assertEquals("ws://192.168.0.1/signal", bootstrap().signalUrl)
        request(sessions)
        request("${sessions}a%2Fb/ticket", key)
        for (bad in listOf("ws://example.org", "https://example.org", "wss://")) {
            reply(ticket.replace("wss://example.org/signal", bad))
            assertThrows(TransportError.InvalidResponse::class.java) { bootstrap("old") }
        }
    }

    @Test fun cleanupPreservesTicketFailure() {
        for (status in listOf(403, 404)) {
            reply(created())
            reply(status = status)
            reply(status = 500)
            assertEquals(status, assertThrows(TransportError.Http::class.java) { bootstrap() }.status)
            request(sessions)
            request("${sessions}a%2Fb/ticket", key)
            request("${sessions}a%2Fb/end")
        }
    }
}
