package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** The OpenBot account a phone is signed in to (shared/account-api.ts AppGrant.account). */
@Serializable
data class AccountProfile(val id: String, val email: String, val name: String? = null, val avatarUrl: String? = null)

/** An app session on the account service. Security: [token] is a bearer credential; it lives only in the sealed vault. */
@Serializable
data class AccountGrant(val origin: String, val token: String, val expiresAt: Long, val account: AccountProfile, val deviceId: String)

/** A provider sign-in that went to the browser and has not come back yet. Security: [verifier] is the PKCE secret. */
@Serializable
data class PendingSignIn(val origin: String, val provider: String, val state: String, val verifier: String, val at: Long)

/** One of the account's own OpenBot clouds, as the session lists it. */
data class AccountCloud(val id: String, val name: String, val status: String, val origin: String?, val asleep: Boolean)

data class AccountSession(val expiresAt: Long, val account: AccountProfile, val clouds: List<AccountCloud>)

data class EmailAttempt(val attempt: String, val email: String, val expiresAt: Long, val resendAt: Long)

/** `code` is the service's error word (`wrong_code`, `expired`, `invalid_token`, `rate_limited`...), when it sent one. */
class AccountError(val status: Int, val code: String?) : IOException("account $status ${code.orEmpty()}")

/** What the service learns about this phone when it signs in. */
data class AccountDevice(val name: String, val appVersion: String) {
    fun into(body: kotlinx.serialization.json.JsonObjectBuilder) {
        body.put("deviceName", name.trim().take(100).ifEmpty { "Android" })
        body.put("platform", "android")
        body.put("appVersion", appVersion.takeIf { VERSION.matches(it) } ?: "0.0.0")
    }

    private companion object { val VERSION = Regex("^[0-9A-Za-z][0-9A-Za-z.+-]{0,39}$") }
}

/**
 * The OpenBot account service's app routes (shared/account-api.ts ACCOUNT_ROUTES): email codes, a desktop's phone sign-in
 * code, provider sign-in with PKCE through the browser, the session, and waking the account's cloud.
 */
class AccountClient(
    val origin: String = PRODUCTION,
    private val device: AccountDevice,
    private val http: OkHttpClient = Http.base,
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val PRODUCTION = "https://openbot.run"
        /** The deep link the service returns a provider sign-in to (APP_AUTH_REDIRECT). */
        const val REDIRECT = "openbot-native://auth"
        val PROVIDERS = listOf("google", "apple")
        private const val MAX_ANSWER = 65_536
        /** A browser sign-in that has not come back in this long is not taken. */
        const val PENDING_MS = 15 * 60_000L
        private val TOKEN = Regex("^omc_[A-Za-z0-9_-]{43}$")
        private val CLOUD_ID = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")
        private val PHONE_CODE = Regex("[^A-Za-z]")
        private val random = SecureRandom()

        fun opaque(bytes: Int = 32): String = ByteArray(bytes).also(random::nextBytes).let(Codec::base64url)

        fun challenge(verifier: String): String = Codec.base64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

        /** An https photo address, or null: anything else is never fetched. */
        fun photo(value: String?): String? = value?.takeIf {
            runCatching { val url = it.toHttpUrl(); url.isHttps && url.username.isEmpty() && url.password.isEmpty() }.getOrDefault(false)
        }

        fun profile(o: JsonObject?, keep: AccountProfile? = null): AccountProfile? {
            val id = o?.str("id")?.takeIf { it.isNotBlank() } ?: return keep
            val email = o.str("email")?.takeIf { '@' in it } ?: return keep
            return AccountProfile(id, email, o.str("name")?.trim()?.take(120)?.ifBlank { null }, photo(o.str("avatarUrl")))
        }

        fun clouds(value: JsonElement?): List<AccountCloud> = (value as? kotlinx.serialization.json.JsonArray).orEmpty().asSequence()
            .mapNotNull { it as? JsonObject }
            .filter { it.str("role") == "owner" && it.str("teamId") == null && it.bool("managed") != false }
            .mapNotNull { o ->
                val id = o.str("id")?.takeIf(CLOUD_ID::matches) ?: return@mapNotNull null
                val status = o.str("status") ?: return@mapNotNull null
                val power = o.obj("power")?.str("state")
                AccountCloud(id, o.str("name")?.trim()?.take(40)?.ifBlank { null } ?: "my cloud", status,
                    o.str("origin")?.takeIf { it.startsWith("https://") }, status == "ready" && (power == "asleep" || power == "waking"))
            }
            .distinctBy { it.id }.take(20).toList()
    }

    private suspend fun request(path: String, method: String = "GET", body: JsonObject? = null, token: String? = null): JsonObject = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url("$origin$path").header("accept", "application/json")
        if (token != null) builder.header("Authorization", "Bearer $token")
        val payload = body?.toString()?.toRequestBody("application/json".toMediaType())
        builder.method(method, payload ?: if (method == "GET") null else "{}".toRequestBody("application/json".toMediaType()))
        val client = http.newBuilder().followRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()
        client.newCall(builder.build()).execute().use { response ->
            val bytes = response.body?.byteStream()?.use { it.readNBytes(MAX_ANSWER + 1) } ?: ByteArray(0)
            if (bytes.size > MAX_ANSWER) throw AccountError(response.code, null)
            val json = runCatching { WireJson.parseToJsonElement(String(bytes)) as? JsonObject }.getOrNull()
            if (!response.isSuccessful) throw AccountError(response.code, json?.str("code") ?: json?.str("error"))
            json ?: throw AccountError(response.code, null)
        }
    }

    private fun grant(o: JsonObject): AccountGrant {
        val token = o.str("accessToken")?.takeIf(TOKEN::matches) ?: throw AccountError(200, "invalid_grant")
        val expiresAt = o.long("expiresAt")?.takeIf { it > now() } ?: throw AccountError(200, "invalid_grant")
        val account = profile(o.obj("account")) ?: throw AccountError(200, "invalid_grant")
        val deviceId = o.obj("device")?.str("id")?.takeIf { it.isNotBlank() } ?: throw AccountError(200, "invalid_grant")
        return AccountGrant(origin, token, expiresAt, account, deviceId)
    }

    /** The provider sign-ins the service has switched on; none when it cannot be asked, so no button leads nowhere. */
    suspend fun providers(): List<String> = runCatching {
        val on = request("/v1/auth/providers").arr("providers").orEmpty().mapNotNull { (it as? JsonObject)?.takeIf { p -> p.bool("enabled") == true }?.str("id") }.toSet()
        PROVIDERS.filter { it in on }
    }.getOrDefault(emptyList())

    /** A new provider sign-in: open [url] in the browser and keep [pending] sealed until the deep link comes back. */
    fun providerStart(provider: String): Pair<String, PendingSignIn> {
        require(provider in PROVIDERS)
        val verifier = opaque(32)
        val state = opaque(24)
        val url = "$origin/v1/auth/app/start".toHttpUrl().newBuilder()
            .addQueryParameter("provider", provider)
            .addQueryParameter("code_challenge", challenge(verifier))
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .addQueryParameter("redirect_uri", REDIRECT)
            .addQueryParameter("landing", "page")
            .build().toString()
        return url to PendingSignIn(origin, provider, state, verifier, now())
    }

    /**
     * The deep link a provider sign-in came back on. Security: taken only for the sign-in this phone started (same state,
     * same service, under 15 minutes old); the code is worth nothing without the verifier only this phone holds.
     */
    suspend fun providerFinish(link: String, pending: PendingSignIn?): AccountGrant {
        val url = runCatching { java.net.URI(link) }.getOrNull()
        if (url == null || url.scheme != "openbot-native" || url.host != "auth") throw AccountError(0, "invalid_request")
        val query = (url.rawQuery ?: url.rawFragment).orEmpty().split('&').mapNotNull {
            val i = it.indexOf('='); if (i <= 0) null else it.substring(0, i) to java.net.URLDecoder.decode(it.substring(i + 1), "UTF-8")
        }.toMap()
        if (pending == null || pending.origin != origin || query["state"] != pending.state || pending.at > now() || now() - pending.at >= PENDING_MS) {
            throw AccountError(0, "invalid_state")
        }
        query["error"]?.let { throw AccountError(0, it) }
        val code = query["code"] ?: throw AccountError(0, "failed")
        return grant(request("/v1/auth/app/token", "POST", buildJsonObject {
            put("code", code); put("codeVerifier", pending.verifier); device.into(this)
        }))
    }

    suspend fun emailStart(email: String): EmailAttempt {
        val address = email.trim().lowercase()
        if (!Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(address) || address.length > 254) throw AccountError(0, "invalid_email")
        val o = request("/api/cloud/app/sign-in/start", "POST", buildJsonObject { put("email", address); device.into(this) })
        val attempt = o.str("attempt") ?: throw AccountError(200, "failed")
        return EmailAttempt(attempt, address, now() + (o.long("expiresIn") ?: 600) * 1000, now() + (o.long("resendAfter") ?: 30) * 1000)
    }

    suspend fun emailVerify(attempt: EmailAttempt, code: String): AccountGrant {
        val digits = code.filter(Char::isDigit)
        if (digits.length != 8) throw AccountError(0, "wrong_code")
        if (now() >= attempt.expiresAt) throw AccountError(0, "expired")
        return grant(request("/api/cloud/app/sign-in/verify", "POST", buildJsonObject { put("attempt", attempt.attempt); put("code", digits) }))
    }

    /** A code a signed-in desktop shows (Settings, sign in a phone) logs this phone in to that account. */
    suspend fun phoneCode(code: String): AccountGrant {
        val typed = code.replace(PHONE_CODE, "").uppercase()
        if (typed.length != 8) throw AccountError(0, "invalid_code")
        return grant(request("/api/cloud/app/sign-in/phone", "POST", buildJsonObject { put("code", typed); device.into(this) }))
    }

    /** Checks the session, which also slides its end on the service; 401 `invalid_token` means it is gone. */
    suspend fun session(grant: AccountGrant): AccountSession {
        val o = request("/api/cloud/desktop/session", token = grant.token)
        val expiresAt = o.long("expiresAt")?.takeIf { it > grant.expiresAt } ?: grant.expiresAt
        val account = profile(o.obj("account"))?.copy(id = grant.account.id, email = grant.account.email) ?: grant.account
        return AccountSession(expiresAt, account, clouds(o["clouds"]))
    }

    suspend fun signOut(grant: AccountGrant) {
        runCatching { request("/api/cloud/desktop/session", "DELETE", JsonObject(emptyMap()), grant.token) }
    }

    /**
     * Wakes the account's OpenBot cloud from its control plane, whatever route the phone can reach it by. `paused`: the phone
     * met the provider's own pause page, so the service resumes a machine it still reads as running. Answers the
     * service's word: awake, waking or asleep.
     */
    suspend fun wake(grant: AccountGrant, paused: Boolean = false, intent: String = "click"): String =
        request("/api/cloud/desktop/wake", "POST", buildJsonObject { put("intent", intent); if (paused) put("paused", true) }, grant.token).str("state") ?: "waking"

    /** The account's photo, at most 2 MB, or null. */
    suspend fun photoBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        val address = Companion.photo(url) ?: return@withContext null
        runCatching {
            http.newCall(Request.Builder().url(address).build()).execute().use { r ->
                if (!r.isSuccessful) null else r.body?.byteStream()?.use { it.readNBytes(2_000_001) }?.takeIf { it.size <= 2_000_000 }
            }
        }.getOrNull()
    }
}
