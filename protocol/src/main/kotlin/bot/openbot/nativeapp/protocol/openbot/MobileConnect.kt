package bot.openbot.nativeapp.protocol.openbot

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder

private val ticketPattern = Regex("[A-Za-z0-9_-]{32,128}")
private val hostPattern = Regex("[A-Za-z0-9-]{1,128}")
private val fingerprintPattern = Regex("[A-Za-z0-9_-]{43}")
private val keys = setOf("api", "ticket", "host", "fingerprint")

internal fun HostBinding.valid() = hostPattern.matches(hostId) && fingerprintPattern.matches(fingerprint)

private fun uri(value: String) = try {
    URI(value)
} catch (_: URISyntaxException) {
    null
}

private fun developmentHost(host: String): Boolean {
    if (host == "localhost" || host == "127.0.0.1") return true
    val parts = host.split('.')
    if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 || it.startsWith('0') && it.length > 1 }) return false
    return parts[0] == "10" || parts[0] == "172" && parts[1].toInt() in 16..31 ||
        parts[0] == "192" && parts[1] == "168"
}

private fun URI.allowed(secure: String, local: String): Boolean {
    val hostname = host?.lowercase() ?: return false
    return rawUserInfo == null && rawFragment == null && (port == -1 || port in 1..65535) &&
        (secure.equals(scheme, true) || local.equals(scheme, true) && developmentHost(hostname))
}

internal fun validSignalUrl(value: String) = uri(value)?.allowed("wss", "ws") == true

internal fun apiOrigin(value: String): String? {
    val url = uri(value) ?: return null
    if (!url.allowed("https", "http") || url.rawQuery != null || url.rawPath !in listOf("", "/")) return null
    return value.toHttpUrlOrNull()?.toString()?.removeSuffix("/")
}

internal fun Pairing.validated(): Pairing? {
    val origin = apiOrigin(api) ?: return null
    val trimmed = ticket.trim()
    if (!ticketPattern.matches(trimmed) || binding?.valid() == false) return null
    return Pairing(origin, trimmed, binding)
}

fun parseMobileConnect(value: String): Pairing? {
    val url = uri(value) ?: return null
    if (!"openbot".equals(url.scheme, true) || url.rawAuthority != "mobile-connect" ||
        url.rawPath !in listOf("", "/") || url.rawFragment != null) return null
    val params = mutableMapOf<String, String>()
    for (part in url.rawQuery?.split('&') ?: return null) {
        val key = URLDecoder.decode(part.substringBefore('='), "UTF-8")
        if (key !in keys || key in params) return null
        params[key] = URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
    }
    val binding = if ("host" in params || "fingerprint" in params) {
        HostBinding(params["host"] ?: return null, params["fingerprint"] ?: return null)
    } else null
    return Pairing(params["api"] ?: return null, params["ticket"] ?: return null, binding).validated()
}
