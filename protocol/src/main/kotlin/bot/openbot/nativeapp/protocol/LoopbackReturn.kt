package bot.openbot.nativeapp.protocol

import java.net.URI
import java.net.URLDecoder

const val MAX_RETURN_LENGTH = 16_384

internal fun URI.uniqueQuery(): Map<String, String> = buildMap {
    fun decode(value: String) = URLDecoder.decode(value, "UTF-8").also { require(it.none(Char::isISOControl)) }
    rawQuery.orEmpty().split('&').forEach {
        val key = decode(it.substringBefore('='))
        require(key.isNotBlank() && put(key, decode(it.substringAfter('=', ""))) == null)
    }
}

fun safeAuthorizationUrl(url: String?): Boolean = runCatching {
    val uri = URI(url ?: return false)
    uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null
}.getOrDefault(false)

private fun URI.loopback() = scheme == "http" && port in 1024..65535 &&
    host in setOf("localhost", "127.0.0.1", "[::1]")

internal fun hasLoopback(url: String?): Boolean = runCatching {
    safeAuthorizationUrl(url) && URI(URI(url).uniqueQuery().getValue("redirect_uri")).loopback()
}.getOrDefault(false)

// Never propagate URI parser exceptions: they contain the input.
fun validCallback(authorizationUrl: String?, value: String, requireState: Boolean = false): Boolean = runCatching {
    if (value.length > MAX_RETURN_LENGTH || !safeAuthorizationUrl(authorizationUrl)) return false
    val start = URI(authorizationUrl).uniqueQuery()
    val expected = URI(start.getValue("redirect_uri"))
    val actual = URI(value)
    require(actual.rawUserInfo == null && actual.rawFragment == null && expected.rawFragment == null)
    require(actual.scheme == expected.scheme && actual.rawAuthority == expected.rawAuthority &&
        actual.rawPath.ifEmpty { "/" } == expected.rawPath.ifEmpty { "/" })
    require(actual.loopback() || (actual.scheme == "https" && actual.host != null) ||
        (actual.scheme.matches(Regex("[a-z][a-z0-9+.\\-]*")) &&
            actual.scheme !in setOf("http", "https", "file", "content", "javascript", "intent", "data") &&
            !actual.isOpaque && actual.rawPath.startsWith("/")))
    val params = actual.uniqueQuery()
    require((params["code"]?.length ?: 0) <= 4096)
    if (expected.rawQuery != null) require(params.entries.containsAll(expected.uniqueQuery().entries))
    if (requireState || "state" in start) require(!start["state"].isNullOrBlank() && params["state"] == start["state"])
    require("state" !in params || !params["state"].isNullOrBlank())
    (("code" in params) xor ("error" in params)) && !(params["code"] ?: params["error"]).isNullOrBlank()
}.getOrDefault(false)
