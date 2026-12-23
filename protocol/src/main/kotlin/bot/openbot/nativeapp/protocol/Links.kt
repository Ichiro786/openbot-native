package bot.openbot.nativeapp.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.util.Locale
import java.net.URI
import java.net.URLDecoder

const val MOBILE_LINK_VERSION = 2
const val MOBILE_LOOKUP_SALT = "omb-mobile-v1"
const val DEFAULT_MOBILE_RELAY = "https://link.dusk.bot"

val WireJson = Json { classDiscriminator = "kind"; ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false; isLenient = true }

/** One way to reach a workspace (shared/mobile-link.ts MobileTransport). */
@Serializable
sealed interface Route {
    @Serializable @SerialName("https")
    data class Https(val url: String, val spki: String? = null) : Route

    @Serializable @SerialName("relay")
    data class Relay(val base: String, val channel: String, val token: String, val key: String) : Route {
        override fun toString() = "Relay(redacted)"
    }

    @Serializable @SerialName("companion")
    data class Local(val url: String, val net: String, val priority: Int) : Route
}

@Serializable
data class Workspace(val name: String, val environmentId: String? = null, val kind: String)

@Serializable
data class Grant(val id: String, val secret: String, val expiresAt: Long, val issuedAt: Long? = null) {
    override fun toString() = "Grant(redacted)"
}

@Serializable
data class LinkPayload(val v: Int, val workspace: Workspace, val grant: Grant, val via: List<Route>) {
    override fun toString() = "LinkPayload(redacted)"
}

sealed interface Scanned {
    class OpenBot(val pairing: bot.openbot.nativeapp.protocol.openbot.Pairing) : Scanned
    data class Pair(val payload: LinkPayload) : Scanned {
        override fun toString() = "Pair(redacted)"
    }
    data class Code(val code: String, val origin: String? = null) : Scanned {
        override fun toString() = "Code(redacted)"
    }
    data object Store : Scanned
    data object NewerApp : Scanned
    /** A desktop's "sign in a phone" link: the account's email and, when it carries one, the one-time phone code. */
    data class SignIn(val email: String, val code: String?, val preview: Boolean) : Scanned {
        override fun toString() = "SignIn(redacted)"
    }
}

internal val linkId = Regex("^[A-Za-z0-9_.:-]{1,200}$")

object Links {
    private val HOST_CODE = Regex("""[A-Za-z0-9]{4}([-–\s]?[A-Za-z0-9]{4}){2}""")
    private val B64URL = Regex("^[A-Za-z0-9_-]+$")
    private val RELAY_ID = Regex("^[a-z2-7]{10}$")
    private val COMPANION_KINDS = setOf("hosted", "tailnet", "lan", "bonjour")

    fun isStoreLink(input: String): Boolean {
        val value = input.trim()
        return Regex("^https://(apps\\.apple\\.com|play\\.google\\.com)/", RegexOption.IGNORE_CASE).containsMatchIn(value) ||
            Regex("^https://OpenBot\\.bot/download/?$", RegexOption.IGNORE_CASE).matches(value)
    }

    /** `https://openbot.run/m/...` as the `openbot-native://` link it stands for. */
    fun appLinkFromUniversal(link: String): String? {
        val url = runCatching { URI(link.trim()) }.getOrNull() ?: return null
        if (url.scheme != "https" || url.host != "openbot.run" || url.port != -1 || url.userInfo != null) return null
        val fragment = url.rawFragment.orEmpty()
        return when {
            url.path == "/m/open" -> "openbot-native://open" + (url.rawQuery ?: fragment).let { if (it.isEmpty()) "" else "?$it" }
            url.path == "/m/pair" && fragment.isNotEmpty() && url.rawQuery == null -> "openbot-native://pair?$fragment"
            url.path == "/m/signin" && url.rawQuery == null -> "openbot-native://signin" + if (fragment.isEmpty()) "" else "?$fragment"
            else -> null
        }
    }

    private fun query(raw: String?): Map<String, String> = raw.orEmpty().split('&').filter { it.isNotEmpty() }.associate {
        val at = it.indexOf('=')
        val key = if (at < 0) it else it.substring(0, at)
        val value = if (at < 0) "" else it.substring(at + 1)
        URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8")
    }

    fun parseMobileLink(link: String): LinkPayload? {
        val url = runCatching { URI(link.trim()) }.getOrNull() ?: return null
        if (url.scheme != "openbot-native") return null
        val target = url.host ?: url.schemeSpecificPart.substringBefore('?').trimStart('/')
        if (target != "pair") return null
        val encoded = query(url.rawQuery ?: url.rawSchemeSpecificPart.substringAfter('?', ""))["m"] ?: return null
        if (encoded.length > 8192 || !B64URL.matches(encoded)) return null
        return runCatching { parsePayload(WireJson.parseToJsonElement(String(Codec.unbase64(encoded)))) }.getOrNull()
    }

    fun mobileLinkVersionOf(link: String): Int? {
        val url = runCatching { URI(link.trim()) }.getOrNull() ?: return null
        if (url.scheme != "openbot-native") return null
        val target = url.host ?: url.schemeSpecificPart.substringBefore('?').trimStart('/')
        if (target != "pair") return null
        val encoded = query(url.rawQuery ?: url.rawSchemeSpecificPart.substringAfter('?', ""))["m"] ?: return null
        if (encoded.length > 8192 || !B64URL.matches(encoded)) return null
        val parsed = runCatching { WireJson.parseToJsonElement(String(Codec.unbase64(encoded))) as? JsonObject }.getOrNull()
        return (parsed?.get("v") as? JsonPrimitive)?.intOrNull
    }

    fun serverOrigin(input: String): String? {
        if (input.length > MAX_RETURN_LENGTH) return null
        val value = input.trim().removeSuffix("/").removeSuffix("/pair")
        if (value.endsWith('/')) return null
        return origin(if ("://" in value) value else "https://$value", setOf("https"))
    }

    private fun origin(value: String?, schemes: Set<String>): String? {
        val url = runCatching { URI(value ?: return null) }.getOrNull() ?: return null
        if (url.rawAuthority?.endsWith(":") == true || url.port != -1 && url.port !in 1..65535) return null
        if (url.scheme !in schemes || url.host.isNullOrEmpty() || url.userInfo != null) return null
        if (!(url.rawPath.isNullOrEmpty() || url.rawPath == "/") || url.rawQuery != null || url.rawFragment != null) return null
        val default = if (url.scheme == "https") 443 else 80
        return "${url.scheme}://${url.host.lowercase()}${if (url.port == -1 || url.port == default) "" else ":${url.port}"}"
    }

    fun routes(list: JsonArray): List<Route> {
        val out = mutableListOf<Route>()
        val seen = mutableSetOf<String>()
        val companions = mutableListOf<Route.Local>()
        for (item in list) {
            val one = item as? JsonObject ?: continue
            fun str(key: String) = (one[key] as? JsonPrimitive)?.contentOrNull
            when (str("kind")) {
                "https" -> {
                    val url = origin(str("url"), setOf("https")) ?: continue
                    if (!seen.add(url)) continue
                    out += Route.Https(url, str("spki")?.takeIf { Regex("^[A-Za-z0-9+/]{43}=$").matches(it) })
                }
                "relay" -> {
                    val base = origin(str("base"), setOf("https", "http")) ?: continue
                    val channel = str("channel") ?: continue
                    val token = str("token") ?: continue
                    val key = str("key") ?: continue
                    if (!RELAY_ID.matches(channel) || !B64URL.matches(token) || token.length > 200 || !B64URL.matches(key) || key.length != 43) continue
                    out += Route.Relay(base, channel, token, key)
                }
                "companion" -> {
                    val net = str("net") ?: continue
                    val priority = (one["priority"] as? JsonPrimitive)?.intOrNull ?: continue
                    if (net !in COMPANION_KINDS || priority !in 0..1_000_000) continue
                    val url = companionOrigin(str("url"), net) ?: continue
                    if (companions.none { it.url == url }) companions += Route.Local(url, net, priority)
                }
            }
        }
        for (one in companions.sortedBy { it.priority }.take(8)) if (seen.add(one.url)) out += one
        return out.take(10)
    }

    /** shared/pairing-link.ts qrEndpoints: a hosted companion is https, every other kind plain http on the phone's own network. */
    private fun companionOrigin(value: String?, net: String): String? {
        val url = runCatching { URI(value ?: return null) }.getOrNull() ?: return null
        val host = url.host?.lowercase()?.removeSuffix(".") ?: return null
        if (url.scheme != (if (net == "hosted") "https" else "http") || url.userInfo != null) return null
        if (host.split('.').any { it.isEmpty() } || net == "tailnet" && !host.endsWith(".ts.net")) return null
        if (!(url.rawPath.isNullOrEmpty() || url.rawPath == "/") || url.rawQuery != null || url.rawFragment != null) return null
        val port = url.port
        if (port != -1 && port !in 1..65_535) return null
        val default = if (url.scheme == "https") 443 else 80
        return "${url.scheme}://$host${if (port == -1 || port == default) "" else ":$port"}"
    }

    fun parsePayload(value: JsonElement): LinkPayload? {
        val one = value as? JsonObject ?: return null
        if ((one["v"] as? JsonPrimitive)?.intOrNull != MOBILE_LINK_VERSION) return null
        val workspace = one["workspace"] as? JsonObject ?: return null
        val grant = one["grant"] as? JsonObject ?: return null
        val name = (workspace["name"] as? JsonPrimitive)?.contentOrNull ?: return null
        val kind = (workspace["kind"] as? JsonPrimitive)?.contentOrNull?.takeIf { it in setOf("vps", "mac", "server") } ?: return null
        val id = (grant["id"] as? JsonPrimitive)?.contentOrNull ?: return null
        val secret = (grant["secret"] as? JsonPrimitive)?.contentOrNull ?: return null
        val expiresAt = (grant["expiresAt"] as? JsonPrimitive)?.longOrNull ?: return null
        val issuedAt = (grant["issuedAt"] as? JsonPrimitive)?.longOrNull?.takeIf { it <= expiresAt }
        val via = routes(one["via"] as? JsonArray ?: return null)
        if (via.isEmpty()) return null
        return LinkPayload(
            v = MOBILE_LINK_VERSION,
            workspace = Workspace(name.take(80), (workspace["environmentId"] as? JsonPrimitive)?.contentOrNull, kind),
            grant = Grant(id, secret, expiresAt, issuedAt),
            via = via,
        )
    }

    /** What a scanned QR or typed text is (src/mobile/connection/pair.ts readScanned and parseTypedPairing). */
    /** `openbot-native://signin?c=...&email=...&s=...` (shared/mobile-link.ts parseSignInLink). */
    fun signIn(link: String): Scanned.SignIn {
        val query = link.substringAfter('?', "").split('&').mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else try {
                it.substring(0, i) to URLDecoder.decode(it.substring(i + 1), "UTF-8")
            } catch (_: IllegalArgumentException) { null }
        }.toMap()
        val email = query["email"].orEmpty().trim().takeIf { it.length <= 254 && Regex("^[^\\s@]+@[^\\s@]+$").matches(it) }.orEmpty()
        val code = query["c"]?.uppercase()?.takeIf { Regex("^[A-Z]{8}$").matches(it) }
        return Scanned.SignIn(email, code, query["s"] == "preview")
    }

    // Preserve the selected range even when pasted text shares its prefix with the draft.
    fun insertedText(old: String, start: Int, end: Int, next: String): String {
        val limit = next.length - (old.length - end)
        if (limit >= start && next.startsWith(old.take(start)) && next.endsWith(old.drop(end))) {
            return next.substring(start, limit)
        }
        val removed = old.length - next.length
        if (removed > 0 && start == end) {
            if (removed <= start && old.removeRange(start - removed, start) == next) return ""
            if (start + removed <= old.length && old.removeRange(start, start + removed) == next) return ""
        }
        return next
    }

    private fun code(text: String): String? = text.replace(Regex("[-–\\s]"), "")
        .takeIf { Regex("[a-zA-Z0-9]{12}").matches(it) }?.uppercase(Locale.ROOT)

    fun readScanned(input: String): Scanned? {
        if (input.length > MAX_RETURN_LENGTH) return null
        if (input.trim().startsWith("openbot:", true) && !input.trim().startsWith("openbot-native:", true))
            return bot.openbot.nativeapp.protocol.openbot.parseMobileConnect(input.trim())?.let(Scanned::OpenBot)
        if (isStoreLink(input)) return Scanned.Store
        val value = appLinkFromUniversal(input) ?: input.trim()
        if (value.startsWith("openbot-native://signin")) return signIn(value)
        if (value.startsWith("openbot-native:")) return if (pairingLinkIsNewer(value)) Scanned.NewerApp else parseMobileLink(value)?.let(Scanned::Pair)
        serverPairQr(value)?.let { return it }
        code(value)?.let { return Scanned.Code(it) }
        val host = value.takeWhile { !it.isWhitespace() }
        val part = value.drop(host.length).trimStart()
        if (!HOST_CODE.matches(part)) return null
        val raw = code(part) ?: return null
        return Scanned.Code(raw, serverOrigin(host) ?: return null)
    }

    private fun serverPairQr(value: String): Scanned.Code? {
        val url = runCatching { URI(value) }.getOrNull() ?: return null
        if (url.scheme != "https" || url.userInfo != null || url.path != "/pair" || url.rawQuery != null) return null
        val origin = serverOrigin(value.substringBefore('#')) ?: return null
        return Scanned.Code(code(query(url.rawFragment)["code"] ?: return null) ?: return null, origin)
    }

    fun lookupId(code: String): String = Codec.hex(Codec.hkdf(code.toByteArray(), MOBILE_LOOKUP_SALT, "lookup", 16))

    fun lookupKey(code: String): ByteArray = Codec.hkdf(code.toByteArray(), MOBILE_LOOKUP_SALT, "seal", 32)

    fun openLookup(code: String, sealed: String): LinkPayload? {
        val id = lookupId(code)
        val plain = runCatching { Codec.unseal(lookupKey(code), id, sealed) }.getOrNull() ?: return null
        return runCatching { parsePayload(WireJson.parseToJsonElement(String(plain)).jsonObject) }.getOrNull()
    }

    /** `openbot-native://open?...` notification and view targets. */
    fun parseOpenLink(link: String): Map<String, String>? {
        val value = appLinkFromUniversal(link) ?: link.trim()
        val url = runCatching { URI(value) }.getOrNull() ?: return null
        if (url.scheme != "openbot-native" || (url.host ?: "") != "open") return null
        val params = runCatching { url.uniqueQuery() }.getOrNull() ?: return null
        if ("env" in params && !linkId.matches(params.getValue("env"))) return null
        return params.filter { (key, v) -> key in setOf("env", "bot", "group", "thread", "message", "view") && linkId.matches(v) }
    }
}
