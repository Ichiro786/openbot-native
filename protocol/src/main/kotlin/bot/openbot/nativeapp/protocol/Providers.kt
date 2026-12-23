package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** How a provider is signed in from another device, as the workspace offers it. */
enum class SignIn { PasteCode, Browser, DeviceCode, OnComputer, None }

/**
 * One AI provider the workspace knows (`GET /api/instances`): whether it is ready, why not, and what can be done about it
 * from here. [installable]: the workspace can install it itself. [keyed]: it runs on an API key, which is added on the
 * computer.
 */
data class Provider(
    val id: String,
    val name: String,
    val driver: String,
    val ready: Boolean,
    val reason: String?,
    val version: String?,
    val signedIn: Boolean?,
    val keyed: Boolean,
    val installable: Boolean,
    val signIn: SignIn,
    val canSignOut: Boolean,
    val docsUrl: String?,
    val models: Int,
    val update: String?,
    val readOnly: Boolean,
    val cli: String? = null,
    val cliDefault: String? = null,
    val configDir: String? = null,
    val replyWaitMinutes: Int? = null,
    val url: String? = null,
    val providerId: String? = null,
) {
    val isClaude: Boolean get() = driver == "claudeAgent"
    val isOpenAiCompat: Boolean get() = driver == "openai-compat"
    /** Drivers whose PATCH accepts the tools toggle (server/routes/instances.ts). */
    val toolsEditable: Boolean get() = driver in setOf("openai-compat", "grok", "minimax", "mistral", "cerebras", "groq", "greenference", "meta")
    /** Not installed, rather than installed and refusing: the workspace's own words for a missing program. */
    val missing: Boolean get() = !ready && reason != null && MISSING.containsMatchIn(reason)

    companion object {
        private val ID = Regex("^[\\w.-]{1,128}$")
        private val MISSING = Regex("CLI not found|isn't installed|not installed", RegexOption.IGNORE_CASE)

        fun valid(id: String) = ID.matches(id)

        fun from(o: JsonObject): Provider? {
            val id = o.str("instanceId")?.takeIf(::valid) ?: return null
            if (o.bool("unknownDriver") == true) return null
            val snapshot = o.obj("snapshot")
            val install = o.obj("install")
            val auth = o.obj("authentication")
            val managed = o["managed"] != null && o["managed"] !is kotlinx.serialization.json.JsonNull
            val method = auth?.str("method")
            return Provider(
                id = id,
                name = o.str("displayName")?.take(80) ?: id,
                driver = o.str("driverKind").orEmpty(),
                ready = snapshot?.str("state") == "available",
                reason = snapshot?.str("authenticationUnavailableReason") ?: snapshot?.str("reason"),
                version = snapshot?.str("version")?.take(60),
                signedIn = snapshot?.bool("authenticated"),
                keyed = o.str("access") == "api",
                installable = install?.obj("server") != null && !managed,
                signIn = when {
                    managed || o.bool("readOnly") == true -> SignIn.None
                    method == "paste-code" && o.str("driverKind") in setOf("claudeAgent", "antigravityAgent") -> SignIn.PasteCode
                    method == "device-code" -> SignIn.DeviceCode
                    method == "browser" -> SignIn.Browser
                    method == "browser-pkce" -> SignIn.OnComputer
                    else -> SignIn.None
                },
                canSignOut = auth?.bool("signOut") == true && !managed,
                docsUrl = install?.str("docsUrl")?.takeIf { it.startsWith("https://") },
                models = o.obj("models")?.arr("options")?.size ?: 0,
                update = snapshot?.obj("update")?.str("title"),
                readOnly = o.bool("readOnly") == true || managed,
                cli = o.str("cli")?.take(4096),
                cliDefault = o.str("cliDefault")?.take(4096),
                configDir = o.obj("claudeAccount")?.str("configDir")?.take(4096),
                replyWaitMinutes = o.long("replyWaitMinutes")?.toInt()?.takeIf { it in 1..60 },
                url = o.str("url")?.take(512),
                providerId = o.str("providerId")?.take(80),
            )
        }
    }
}

/** A sign-in under way: open [url] (and enter [userCode] there, for a device code), then come back. */
data class SignInFlow(val phase: String, val flowId: String?, val url: String?, val userCode: String?, val message: String?, val expiresAt: String? = null) {
    val waiting: Boolean get() = phase == "waiting"
    val done: Boolean get() = phase == "succeeded"

    companion object {
        fun from(o: JsonObject?): SignInFlow? {
            val auth = o?.obj("auth") ?: return null
            val code = auth.str("userCode")
            if (code != null && code.length > 32) {
                return SignInFlow("failed", auth.str("flowId"), null, null, "The sign-in code is too long. Start again.")
            }
            return SignInFlow(
                auth.str("phase") ?: return null,
                auth.str("flowId"),
                auth.str("authorizationUrl")?.takeIf { it.startsWith("https://") },
                code,
                auth.str("message") ?: auth.str("error"),
                auth.str("expiresAt"),
            )
        }
    }
}

/** How far an install has got: bytes of a known total while downloading, then setting up. */
data class InstallProgress(val settingUp: Boolean, val received: Long, val total: Long?)

suspend fun WorkspaceClient.providers(fresh: Boolean = false): List<Provider> =
    (request("GET", "/api/instances" + if (fresh) "?fresh=1" else "") as? JsonObject)?.arr("instances")
        ?.mapNotNull { (it as? JsonObject)?.let(Provider::from) }.orEmpty()

private fun path(id: String, action: String): String {
    require(Provider.valid(id))
    return "/api/instances/$id/$action"
}

/** A real one-line message through the provider: null when it has no way to check, else what went wrong or nothing. */
suspend fun WorkspaceClient.checkProvider(id: String): Result<Boolean?> = runCatching {
    val answer = request("POST", path(id, "check"), buildJsonObject {}, timeoutMs = 120_000) as? JsonObject
    when ((answer?.get("ok") as? JsonPrimitive)?.content) {
        "true" -> true
        "false" -> throw ProviderRefusal(answer?.str("error") ?: "It didn't answer.")
        else -> null
    }
}

/** Refresh answers the whole instance list; use it directly, a fresh GET can re-probe and shrink an ACP catalog. */
suspend fun WorkspaceClient.refreshProviderModels(id: String): List<Provider> =
    (request("POST", path(id, "refresh-models"), buildJsonObject {}, timeoutMs = 60_000) as? JsonObject)?.arr("instances")
        ?.mapNotNull { (it as? JsonObject)?.let(Provider::from) }.orEmpty()

/** Holds until the install ends; the workspace keeps installing if this phone lets go, and [installProgress] tells how far. */
suspend fun WorkspaceClient.installProvider(id: String) { request("POST", path(id, "install"), buildJsonObject {}, timeoutMs = 15 * 60_000L) }

suspend fun WorkspaceClient.installProgress(id: String): Pair<Boolean, InstallProgress?> {
    val o = request("GET", path(id, "install")) as? JsonObject
    val p = o?.obj("progress")
    return (o?.bool("installing") == true) to p?.let { InstallProgress(it.str("phase") == "setup", it.long("received") ?: 0, it.long("total")) }
}

suspend fun WorkspaceClient.startSignIn(id: String): SignInFlow? =
    SignInFlow.from(request("POST", path(id, "auth/start"), buildJsonObject { put("browser", false) }, timeoutMs = 60_000) as? JsonObject)

suspend fun WorkspaceClient.signInStatus(id: String, flowId: String): SignInFlow? =
    SignInFlow.from(request("GET", path(id, "auth/status") + "?flowId=" + java.net.URLEncoder.encode(flowId, "UTF-8")) as? JsonObject)

/** The code the provider's page showed after signing in, pasted back. Security: sent only to the workspace that started the flow. */
fun validateProviderReturn(flow: SignInFlow, value: String, allowCode: Boolean): CallbackValidation {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) {
        return CallbackValidation.Invalid(CallbackProblem.Empty, "Paste the code or return URL from your browser.")
    }
    if (allowCode && ':' !in trimmed && !trimmed.startsWith("?") &&
        !trimmed.startsWith("code=", ignoreCase = true) &&
        !trimmed.startsWith("state=", ignoreCase = true) &&
        !trimmed.startsWith("error=", ignoreCase = true)
    ) {
        if (trimmed.length > 4096) {
            return CallbackValidation.Invalid(CallbackProblem.TooLong, "That authorization code is too long.")
        }
        if (trimmed.all { it in '!'..'~' }) {
            return CallbackValidation.Valid(
                callbackUrl = trimmed,
                query = "",
                code = trimmed,
                error = null,
            )
        }
        return CallbackValidation.Invalid(
            CallbackProblem.UnsafeUrl,
            "Authorization codes cannot contain spaces or control characters.",
        )
    }
    val validation = validateCallback(flow.url, trimmed)
    if (!allowCode && validation is CallbackValidation.Invalid && ':' !in trimmed && !trimmed.startsWith("?")) {
        return CallbackValidation.Invalid(
            CallbackProblem.WrongSignInUrl,
            "This sign-in requires the full callback URL from the browser address bar, not just a code.",
        )
    }
    return validation
}

fun validProviderReturn(flow: SignInFlow, value: String, allowCode: Boolean) =
    validateProviderReturn(flow, value, allowCode) is CallbackValidation.Valid

suspend fun WorkspaceClient.finishSignIn(id: String, flow: SignInFlow, value: String, allowCode: Boolean) {
    val validated = validateProviderReturn(flow, value, allowCode) as? CallbackValidation.Valid
    require(flow.waiting && validated != null)
    val payload = if (validated.query.isEmpty() && validated.code != null && ':' !in validated.callbackUrl) {
        validated.code
    } else {
        validated.callbackUrl
    }
    request("POST", path(id, "auth/complete"), buildJsonObject {
        put("flowId", requireNotNull(flow.flowId))
        put(if (':' in payload) "callbackUrl" else "code", payload)
    }, timeoutMs = 60_000)
}

suspend fun WorkspaceClient.cancelSignIn(id: String, flowId: String) {
    request("POST", path(id, "auth/cancel"), buildJsonObject { put("flowId", flowId) })
}

suspend fun WorkspaceClient.signOutProvider(id: String) { request("POST", path(id, "auth/sign-out"), buildJsonObject {}) }

/** The workspace's own explanation of why a check failed. */
class ProviderRefusal(override val message: String) : Exception(message)

/** The kinds of account the workspace adds more of (server/routes/instances.ts): each lands signed out, as its own engine. */
enum class AccountKind(val route: String, val label: String) {
    Claude("/api/instances/claude-accounts", "Claude account"),
    ChatGpt("/api/instances/chatgpt-accounts", "ChatGPT account"),
}

/** Adds another account of [kind] named [displayName]; answers its new instance id, to open and sign in. */
suspend fun WorkspaceClient.addAccount(kind: AccountKind, displayName: String): String? =
    (request("POST", kind.route, buildJsonObject { put("displayName", displayName.trim().take(80)) }) as? JsonObject)?.str("instanceId")

/** Only accounts and endpoints added this way can be removed; the workspace refuses one a bot still uses. */
fun removableAccount(id: String): Boolean =
    listOf("claude-", "chatgpt-", "antigravity-", "openai-compat-").any { id.startsWith(it) }

suspend fun WorkspaceClient.removeAccount(id: String) { request("DELETE", "/api/instances/${java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")}") }

/** Claude Code self-update on the workspace (`POST /api/instances/:id/claude-update`); answers the new version. */
suspend fun WorkspaceClient.updateClaudeProvider(id: String): String? =
    (request("POST", path(id, "claude-update"), buildJsonObject {}, timeoutMs = 10 * 60_000L) as? JsonObject)?.str("version")?.take(60)

/** Fields `PATCH /api/instances/:id` accepts; null means leave alone, except [replyWaitMinutes] where [clearReplyWait] resets. */
data class ProviderEdit(
    val cli: String? = null,
    val displayName: String? = null,
    val configDir: String? = null,
    val tools: Boolean? = null,
    val replyWaitMinutes: Int? = null,
    val clearReplyWait: Boolean = false,
) {
    fun toJson(): JsonObject = buildJsonObject {
        cli?.let { put("cli", it) }
        displayName?.let { put("displayName", it) }
        configDir?.let { put("configDir", it) }
        tools?.let { put("tools", it) }
        if (clearReplyWait) put("replyWaitMinutes", kotlinx.serialization.json.JsonNull)
        else replyWaitMinutes?.let { put("replyWaitMinutes", it) }
    }
    val empty: Boolean get() = cli == null && displayName == null && configDir == null && tools == null && replyWaitMinutes == null && !clearReplyWait
}

suspend fun WorkspaceClient.editProvider(id: String, edit: ProviderEdit): List<Provider> {
    require(!edit.empty)
    edit.replyWaitMinutes?.let { require(it in 1..60) }
    require(Provider.valid(id))
    return (request("PATCH", "/api/instances/$id", edit.toJson(), timeoutMs = 60_000) as? JsonObject)?.arr("instances")
        ?.mapNotNull { (it as? JsonObject)?.let(Provider::from) }.orEmpty()
}

/**
 * Adds an OpenAI-compatible endpoint (`POST /api/instances/openai-compat`), the same route the desktop uses.
 * Security: [key] goes only to this workspace over its existing connection and is never stored on the phone.
 */
suspend fun WorkspaceClient.addOpenAiCompatEndpoint(displayName: String, url: String, key: String, models: List<String> = emptyList()): String {
    val name = displayName.trim(); val base = url.trim(); val secret = key.trim()
    require(name.length in 1..80 && base.length in 1..512 && secret.length in 1..4096 && secret.none(Char::isWhitespace))
    val uri = java.net.URI(base)
    require(uri.scheme in setOf("https", "http") && uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null)
    val cleanModels = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(64)
    require(cleanModels.all { it.length <= 200 })
    val answer = request("POST", "/api/instances/openai-compat", buildJsonObject {
        put("displayName", name); put("url", base); put("key", secret)
        if (cleanModels.isNotEmpty()) put("models", kotlinx.serialization.json.buildJsonArray {
            cleanModels.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
        })
    }, timeoutMs = 60_000) as? JsonObject
    return answer?.str("instanceId")?.takeIf { Provider.valid(it) } ?: error("Missing provider instance")
}
