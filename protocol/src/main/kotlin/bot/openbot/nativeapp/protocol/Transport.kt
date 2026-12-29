package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resumeWithException

class Reply(val status: Int, headers: Map<String, String>, val body: InputStream, private val onAbort: (() -> Unit)? = null) : Closeable {
    val headers: Map<String, String> = headers.mapKeys { it.key.lowercase() }
    val ok get() = status in 200..299
    fun text(): String = body.use { String(it.readBytes()) }
    fun json(): JsonElement? = runCatching { WireJson.parseToJsonElement(text()) }.getOrNull()
    override fun close() = runCatching { body.close() }.let { }

    /**
     * Ends a reply the caller leaves before its end, so the workspace sees it go: closing the body alone doesn't. OkHttp
     * keeps the socket of a chunked stream it couldn't drain open, and the relay never told its agent, so a live view the
     * phone left stayed registered until a third was refused "Too many browser views are open" (InteropTest).
     */
    fun abort() {
        runCatching { onAbort?.invoke() }
        close()
    }
}

/**
 * Reads a streamed reply in [block], and closes it the moment the caller cancels. A blocking read of a silent stream
 * doesn't see a cancellation: without this the connection stays open on the workspace until the next byte or the read
 * timeout, a minute later (StreamCancelTest). Always closes the reply when [block] ends.
 */
suspend fun <T> Reply.closingOnCancel(block: suspend () -> T): T = kotlinx.coroutines.coroutineScope {
    var ended = false
    val closer = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        try { kotlinx.coroutines.awaitCancellation() } finally { if (ended) close() else abort() }
    }
    try {
        block().also { ended = true }
    } catch (e: IOException) {
        // the read failed because the caller left and the reply was closed under it: that is the cancellation, not an error
        currentCoroutineContext().ensureActive()
        ended = true
        throw e
    } finally {
        closer.cancel()
        if (ended) close() else abort()
    }
}

/** A refusal, with the Cloud edge's [Power] word when the edge answered in the home's place. */
class HttpError(val status: Int, val answer: JsonElement?, val power: Power? = null) : IOException("http $status")

/** The refusal a non-2xx [Reply] stands for; reads its body. */
fun Reply.refusal(): HttpError {
    val text = runCatching { text() }.getOrDefault("")
    val answer = runCatching { WireJson.parseToJsonElement(text) }.getOrNull()
    return HttpError(status, answer, Power.of(status, headers, text))
}

interface Transport : Closeable {
    val kind: String
    val label: String
    suspend fun call(method: String, path: String, headers: Map<String, String> = emptyMap(), body: ByteArray? = null, stream: Boolean = false, timeoutMs: Long = 15_000): Reply
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, _, _ -> response.close() }
    })
}

/**
 * Plain http only reaches this phone's own network. Android's own rule can't tell a local address from a public one, so
 * the app checks it for every request it makes.
 */
object LocalCleartext : okhttp3.Interceptor {
    override fun intercept(chain: okhttp3.Interceptor.Chain): okhttp3.Response {
        val url = chain.request().url
        if (!url.isHttps && !isLocal(url.host)) throw java.io.IOException("Unencrypted connections are only allowed on your own network")
        return chain.proceed(chain.request())
    }

    /** Loopback, private and link-local ranges, a tailnet, and names that only resolve locally. A public name is never looked up here. */
    fun isLocal(host: String): Boolean {
        val name = host.trim('[', ']').trimEnd('.').lowercase()
        if (name == "localhost" || name.endsWith(".localhost") || name.endsWith(".local") || name.endsWith(".lan") ||
            name.endsWith(".home.arpa") || name.endsWith(".internal") || name.endsWith(".ts.net") || '.' !in name && ':' !in name) return true
        if (':' in name) {
            val first = name.substringBefore(':').ifEmpty { "0" }.toIntOrNull(16) ?: return false
            return name == "::1" || first and 0xfe00 == 0xfc00 || first and 0xffc0 == 0xfe80
        }
        val parts = name.split('.').map { it.toIntOrNull()?.takeIf { part -> part in 0..255 } ?: return false }
        if (parts.size != 4) return false
        val (a, b) = parts
        return a == 10 || a == 127 || a == 192 && b == 168 || a == 172 && b in 16..31 || a == 169 && b == 254 || a == 100 && b in 64..127
    }
}

object Http {
    val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(true)
            .addInterceptor(LocalCleartext)
            .build()
    }

    /** A workspace whose certificate it made itself is trusted by the SPKI the QR pinned, for that origin's client only;
     * every other certificate still has to pass the platform's own trust. */
    fun pinned(spki: String): OkHttpClient {
        val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = system.checkClientTrusted(chain, authType)
            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                val leaf = chain.firstOrNull() ?: throw java.security.cert.CertificateException("no certificate")
                val pin = java.util.Base64.getEncoder().encodeToString(Codec.sha256(leaf.publicKey.encoded))
                if (pin == spki) return
                system.checkServerTrusted(chain, authType)
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
        }
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return base.newBuilder().sslSocketFactory(context.socketFactory, trust).build()
    }
}

/** The workspace's own https origin or the Mac's companion sidecar: plain requests with the session bearer. */
class DirectTransport(
    private val origin: String,
    private val token: String?,
    override val kind: String,
    private val client: OkHttpClient = Http.base,
) : Transport {
    override val label get() = origin

    fun desktopSession(target: String, botId: String, lease: String, onStatus: (RfbStatus) -> Unit) =
        RfbSession(desktopUrl(RfbProtocol.websockifyUrl(origin, target, serverHandshake = true), botId, lease), token, onStatus, client)

    override suspend fun call(method: String, path: String, headers: Map<String, String>, body: ByteArray?, stream: Boolean, timeoutMs: Long): Reply {
        require(path.startsWith("/") && !path.startsWith("//"))
        val builder = Request.Builder().url(origin + path)
        val all = Headers.Builder()
        headers.forEach { (k, v) -> all.add(k, v) }
        if (token != null) all.set("Authorization", "Bearer $token")
        builder.headers(all.build())
        val type = headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value?.toMediaTypeOrNull()
        builder.method(method, body?.toRequestBody(type) ?: if (method in setOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody(type) else null)
        // a stream may be silent for a while: the events stream between heartbeats, a live view while its browser starts
        val readMs = if (stream) maxOf(70_000L, timeoutMs) else timeoutMs
        val client = if (stream || readMs > client.readTimeoutMillis) {
            client.newBuilder().readTimeout(readMs, TimeUnit.MILLISECONDS).build()
        } else client
        val call = client.newCall(builder.build())
        if (!stream) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        val response = call.await()
        val names = response.headers.names().associateWith { response.headers[it].orEmpty() }
        return Reply(response.code, names, response.body.byteStream(), onAbort = { call.cancel() })
    }

    override fun close() {}
}

internal fun desktopUrl(base: String, botId: String, lease: String): String {
    fun encode(value: String) = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    val separator = if ('?' in base) '&' else '?'
    return "$base${separator}botId=${encode(botId)}&controlLeaseId=${encode(lease)}"
}
