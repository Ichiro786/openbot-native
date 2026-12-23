package bot.openbot.nativeapp.protocol

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountTest {
    private val token = "omc_" + "a".repeat(43)

    /** The account service's app routes, as apps/dashboard/server answers them. */
    private class FakeService(private val token: String) : AutoCloseable {
        val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val bodies: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
        var challenge: String? = null
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url get() = "http://127.0.0.1:${server.address.port}"
        private val grant get() = """{"cloudContractVersion":1,"accessToken":"$token","expiresAt":${System.currentTimeMillis() + 86_400_000},"device":{"id":"dev_1"},
            "account":{"id":"acc_1","email":"ada@example.com","name":"Ada","avatarUrl":"https://lh3.example/photo.png"}}"""

        init {
            server.createContext("/") { exchange ->
                val path = exchange.requestURI.path
                val body = exchange.requestBody.readBytes().decodeToString()
                seen += "${exchange.requestMethod} $path auth=${exchange.requestHeaders.getFirst("Authorization") != null}"
                if (body.isNotEmpty()) bodies += WireJson.parseToJsonElement(body).jsonObject
                val signedIn = exchange.requestHeaders.getFirst("Authorization") == "Bearer $token"
                val json = exchange.requestHeaders.getFirst("Content-Type").orEmpty().startsWith("application/json")
                fun answer(status: Int, text: String) {
                    val bytes = text.toByteArray()
                    exchange.responseHeaders.add("content-type", "application/json")
                    exchange.sendResponseHeaders(status, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                when {
                    exchange.requestMethod != "GET" && !json -> answer(403, """{"error":"forbidden"}""")
                    path == "/v1/auth/providers" -> answer(200, """{"v":1,"providers":[{"id":"google","enabled":true},{"id":"apple","enabled":false}],"signupOpen":true}""")
                    path == "/api/cloud/app/sign-in/start" -> answer(200, """{"cloudContractVersion":1,"attempt":"att_1","expiresIn":600,"resendAfter":30,"signupOpen":true}""")
                    path == "/api/cloud/app/sign-in/verify" -> if (bodies.last().str("code") == "12345678") answer(200, grant) else answer(400, """{"error":"invalid_code"}""")
                    path == "/v1/auth/app/token" -> {
                        val verifier = bodies.last().str("codeVerifier").orEmpty()
                        val hashed = Codec.base64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
                        if (bodies.last().str("code") == "one-time" && hashed == challenge) answer(200, grant) else answer(400, """{"error":"invalid_grant"}""")
                    }
                    !signedIn -> answer(401, """{"error":"invalid_token"}""")
                    path == "/api/cloud/desktop/session" && exchange.requestMethod == "GET" -> answer(200, """{"expiresAt":${System.currentTimeMillis() + 172_800_000},
                        "account":{"id":"acc_1","email":"ada@example.com","name":"Ada L"},
                        "clouds":[{"id":"c1","name":"instabox","status":"ready","origin":"https://d0.example","role":"owner","teamId":null,"power":{"state":"asleep"}},
                                  {"id":"c2","name":"team","status":"ready","origin":"https://d1.example","role":"member","teamId":"t1"}]}""")
                    path == "/api/cloud/desktop/session" -> answer(200, """{"ok":true}""")
                    path == "/api/cloud/desktop/wake" -> answer(200, """{"state":"waking"}""")
                    else -> answer(404, """{"error":"not_found"}""")
                }
            }
            server.start()
        }

        override fun close() = server.stop(0)
    }

    private fun client(service: FakeService) = AccountClient(service.url, AccountDevice("Pixel 9", "0.4.0"))

    @Test fun signsInWithAnEmailCode() = runBlocking<Unit> {
        FakeService(token).use { service ->
            val account = client(service)
            val attempt = account.emailStart(" Ada@Example.com ")
            assertEquals("ada@example.com", attempt.email)
            assertEquals("android", service.bodies.last().str("platform"))
            assertEquals("invalid_code", assertFailsWith<AccountError> { account.emailVerify(attempt, "1111 1111") }.code)
            val grant = account.emailVerify(attempt, "1234 5678")
            assertEquals("Ada", grant.account.name)
            assertEquals("https://lh3.example/photo.png", grant.account.avatarUrl)
            assertEquals(token, grant.token)
        }
    }

    @Test fun aProviderSignInIsTakenOnlyForTheOneThisPhoneStarted() = runBlocking<Unit> {
        FakeService(token).use { service ->
            val account = client(service)
            assertEquals(listOf("google"), account.providers())
            val (url, pending) = account.providerStart("google")
            val query = url.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            assertEquals("S256", query["code_challenge_method"])
            assertEquals("openbot-native://auth", query["redirect_uri"])
            assertEquals(pending.state, query["state"])
            assertTrue(pending.verifier !in url, "the verifier never leaves the phone")
            service.challenge = query["code_challenge"]
            assertEquals("invalid_state", assertFailsWith<AccountError> { account.providerFinish("openbot-native://auth?code=one-time&state=forged", pending) }.code)
            assertEquals("invalid_state", assertFailsWith<AccountError> { account.providerFinish("openbot-native://auth?code=one-time&state=${pending.state}", null) }.code)
            assertEquals("oauth_denied", assertFailsWith<AccountError> { account.providerFinish("openbot-native://auth?error=oauth_denied&state=${pending.state}", pending) }.code)
            val grant = account.providerFinish("openbot-native://auth?code=one-time&state=${pending.state}", pending)
            assertEquals("acc_1", grant.account.id)
        }
    }

    @Test fun anOldBrowserSignInIsNotTaken() = runBlocking<Unit> {
        FakeService(token).use { service ->
            var clock = 1_000_000L
            val account = AccountClient(service.url, AccountDevice("Pixel", "0.4.0"), now = { clock })
            val (_, pending) = account.providerStart("google")
            clock += AccountClient.PENDING_MS
            assertEquals("invalid_state", assertFailsWith<AccountError> { account.providerFinish("openbot-native://auth?code=one-time&state=${pending.state}", pending) }.code)
        }
    }

    @Test fun theSessionListsOnlyTheAccountsOwnCloudsAndWakesThem() = runBlocking<Unit> {
        FakeService(token).use { service ->
            val account = client(service)
            val grant = AccountGrant(service.url, token, System.currentTimeMillis() + 1_000, AccountProfile("acc_1", "ada@example.com"), "dev_1")
            val session = account.session(grant)
            assertEquals("Ada L", session.account.name)
            assertNull(session.account.avatarUrl)
            assertEquals(listOf("c1"), session.clouds.map { it.id })
            assertTrue(session.clouds.single().asleep)
            assertEquals("waking", account.wake(grant, paused = true))
            assertEquals(true, service.bodies.last().bool("paused"))
            assertTrue("POST /api/cloud/desktop/wake auth=true" in service.seen)
            assertEquals(401, assertFailsWith<AccountError> { account.session(grant.copy(token = "omc_" + "b".repeat(43))) }.status)
        }
    }

    @Test fun onlyHttpsPhotosAreFetched() {
        assertEquals("https://lh3.example/p.png", AccountClient.photo("https://lh3.example/p.png"))
        assertNull(AccountClient.photo("http://lh3.example/p.png"))
        assertNull(AccountClient.photo("https://user:pw@lh3.example/p.png"))
        assertNull(AccountClient.photo("javascript:alert(1)"))
    }
}
