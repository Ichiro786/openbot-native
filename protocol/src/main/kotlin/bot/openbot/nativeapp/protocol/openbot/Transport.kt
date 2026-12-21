package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

sealed class TransportError(message: String) : IOException(message) {
    class ExpiredTicket : TransportError("Invalid or expired pairing link")
    class InvalidPairing : TransportError("Invalid pairing")
    class OutdatedCode : TransportError("Pairing code lacks host identity")
    class IdentityMismatch : TransportError("Host identity mismatch")
    class InvalidResponse : TransportError("Invalid response")
    class Network(val timeout: Boolean) : TransportError(if (timeout) "Request timed out" else "Network failure")
    class Http internal constructor(val status: Int, val code: String?, val serverMessage: String?) :
        TransportError("HTTP $status")
}

internal fun invalid(): Nothing = throw TransportError.InvalidResponse()

internal fun parseObject(text: String): JsonObject? = try {
    Json.parseToJsonElement(text) as? JsonObject
} catch (_: IllegalArgumentException) {
    null
}

internal fun JsonElement?.string() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.required(key: String) = get(key).string() ?: invalid()
internal fun JsonObject.nullable(key: String) = if (get(key) == JsonNull) null else required(key)
internal fun JsonObject.boolean(key: String) =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: invalid()

internal fun Request.Builder.postJson(body: JsonObject) =
    post(body.toString().toRequestBody("application/json".toMediaType()))

internal fun OkHttpClient.forTransport(timeoutMillis: Long) = newBuilder()
    .followRedirects(false)
    .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
    .build()

internal fun OkHttpClient.send(request: Request, secret: String, expectBody: Boolean = true): JsonObject {
    try {
        newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val error = parseObject(response.body.string())?.get("error") as? JsonObject
                fun detail(key: String) = error?.get(key).string()?.replace(secret, "[redacted]")?.take(240)
                throw TransportError.Http(response.code, detail("code"), detail("message"))
            }
            if (!expectBody) return JsonObject(emptyMap())
            return parseObject(response.body.string()) ?: invalid()
        }
    } catch (e: TransportError) {
        throw e
    } catch (e: IOException) {
        throw TransportError.Network(e is InterruptedIOException)
    }
}
