package bot.openbot.nativeapp.protocol

import java.net.URI
import java.net.URLDecoder

const val MAX_RETURN_LENGTH = 16_384

enum class CallbackProblem {
    Empty,
    TooLong,
    SessionMissingOrExpired,
    UnsafeUrl,
    WrongSignInUrl,
    WrongPortOrPath,
    StateMismatch,
    DuplicateParameter,
    MissingCodeOrError,
}

sealed interface CallbackValidation {
    data class Valid(
        val callbackUrl: String,
        val query: String,
        val code: String?,
        val error: String?,
        val errorDescription: String? = null,
    ) : CallbackValidation

    data class Invalid(
        val problem: CallbackProblem,
        val message: String,
    ) : CallbackValidation
}

private class DuplicateQueryKeyException : IllegalArgumentException()

private fun parseQueryParams(rawQuery: String?, uniqueKeys: Set<String>? = null): Map<String, String> = buildMap {
    fun decode(value: String) = URLDecoder.decode(value, "UTF-8").also { require(it.none(Char::isISOControl)) }
    for (segment in rawQuery.orEmpty().split('&')) {
        if (segment.isEmpty()) continue
        val key = decode(segment.substringBefore('='))
        require(key.isNotBlank())
        val decoded = decode(segment.substringAfter('=', ""))
        val previous = putIfAbsent(key, decoded)
        if (previous != null && (uniqueKeys == null || key in uniqueKeys)) {
            throw DuplicateQueryKeyException()
        }
    }
}

internal fun URI.uniqueQuery(): Map<String, String> = parseQueryParams(rawQuery, uniqueKeys = null)

fun safeAuthorizationUrl(url: String?): Boolean = runCatching {
    val uri = URI(url?.trim() ?: return false)
    uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null
}.getOrDefault(false)

private fun URI.loopbackHost(): Boolean = host?.lowercase() in setOf("localhost", "127.0.0.1", "[::1]", "::1")

private fun URI.effectivePort(): Int = when {
    port != -1 -> port
    scheme.equals("http", ignoreCase = true) -> 80
    scheme.equals("https", ignoreCase = true) -> 443
    else -> -1
}

private fun URI.loopback(): Boolean =
    scheme.equals("http", ignoreCase = true) &&
        (port == -1 || port in 1..65535) &&
        loopbackHost()

private fun normalizedPath(uri: URI): String {
    val decoded = URLDecoder.decode(uri.rawPath.orEmpty().replace("+", "%2B"), "UTF-8")
    require(decoded.none(Char::isISOControl))
    return decoded.ifEmpty { "/" }
}

private fun sameLoopbackTarget(expected: URI, actual: URI): Boolean =
    expected.loopback() &&
        actual.loopback() &&
        actual.scheme.equals(expected.scheme, ignoreCase = true) &&
        actual.effectivePort() == expected.effectivePort() &&
        normalizedPath(actual) == normalizedPath(expected)

private fun isAllowedRedirectTarget(actual: URI): Boolean =
    actual.loopback() ||
        (actual.scheme.equals("https", ignoreCase = true) && !actual.host.isNullOrBlank()) ||
        (actual.scheme != null &&
            actual.scheme.lowercase().matches(Regex("[a-z][a-z0-9+.\\-]*")) &&
            actual.scheme.lowercase() !in setOf("http", "https", "file", "content", "javascript", "intent", "data") &&
            !actual.isOpaque &&
            !actual.rawAuthority.isNullOrBlank() &&
            (actual.rawPath.isNullOrEmpty() || actual.rawPath.startsWith("/")))

fun isLoopbackUrl(url: String?): Boolean = runCatching {
    val trimmed = url?.trim() ?: return false
    URI(trimmed).loopback()
}.getOrDefault(false)

fun hasLoopback(url: String?): Boolean = runCatching {
    safeAuthorizationUrl(url) && URI(URI(url?.trim()).uniqueQuery().getValue("redirect_uri")).loopback()
}.getOrDefault(false)

private val BARE_LOOPBACK_PREFIX = Regex("""^(?:localhost|127\.0\.0\.1|\[::1])(?::\d+)?(?:[/?#]|$)""", RegexOption.IGNORE_CASE)

private fun normalizeUserResponse(raw: String, expected: URI, allowQueryOnly: Boolean): String {
    val trimmed = raw.trim()
    return when {
        allowQueryOnly && trimmed.startsWith("?") -> {
            val base = buildString {
                append(expected.scheme)
                append("://")
                append(expected.rawAuthority)
                append(expected.rawPath.orEmpty())
            }
            "$base$trimmed"
        }
        allowQueryOnly && "://" !in trimmed &&
            (trimmed.startsWith("code=") || trimmed.startsWith("state=") || trimmed.startsWith("error=")) -> {
            val base = buildString {
                append(expected.scheme)
                append("://")
                append(expected.rawAuthority)
                append(expected.rawPath.orEmpty())
            }
            "$base?$trimmed"
        }
        expected.loopback() && BARE_LOOPBACK_PREFIX.containsMatchIn(trimmed) -> "http://$trimmed"
        else -> trimmed
    }
}

// Never propagate URI parser exceptions: they contain the input.
fun validateCallback(
    authorizationUrl: String?,
    value: String,
    requireState: Boolean = false,
    allowQueryOnly: Boolean = true,
): CallbackValidation {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) {
        return CallbackValidation.Invalid(CallbackProblem.Empty, "Paste the callback URL from your browser.")
    }
    if (trimmed.length > MAX_RETURN_LENGTH) {
        return CallbackValidation.Invalid(
            CallbackProblem.TooLong,
            "That response is too long. Copy only the return URL from the address bar.",
        )
    }
    if (!safeAuthorizationUrl(authorizationUrl)) {
        return CallbackValidation.Invalid(
            CallbackProblem.SessionMissingOrExpired,
            "This sign-in session is no longer active. Start again for a new link.",
        )
    }
    val start = try {
        parseQueryParams(URI(authorizationUrl!!.trim()).rawQuery, uniqueKeys = setOf("state", "code", "error", "redirect_uri"))
    } catch (_: Exception) {
        return CallbackValidation.Invalid(
            CallbackProblem.SessionMissingOrExpired,
            "This sign-in session has an invalid authorization link. Start again.",
        )
    }
    val expected = runCatching { URI(start.getValue("redirect_uri")) }.getOrNull()
        ?: return CallbackValidation.Invalid(
            CallbackProblem.SessionMissingOrExpired,
            "This sign-in session has no redirect address. Start again.",
        )
    if (!expected.rawFragment.isNullOrEmpty()) {
        return CallbackValidation.Invalid(
            CallbackProblem.SessionMissingOrExpired,
            "This sign-in session has an invalid redirect address. Start again.",
        )
    }

    val normalized = normalizeUserResponse(trimmed, expected, allowQueryOnly)
    val actual = runCatching { URI(normalized) }.getOrNull()
        ?: return CallbackValidation.Invalid(
            CallbackProblem.UnsafeUrl,
            "That doesn’t look like a valid callback URL. Copy the entire address from the browser bar.",
        )
    if (actual.rawUserInfo != null || !actual.rawFragment.isNullOrEmpty() || !isAllowedRedirectTarget(actual)) {
        return CallbackValidation.Invalid(
            CallbackProblem.UnsafeUrl,
            "That URL isn’t a safe callback for this sign-in. Copy the final redirect URL from the browser.",
        )
    }

    val expectedPath = runCatching { normalizedPath(expected) }.getOrNull()
        ?: return CallbackValidation.Invalid(
            CallbackProblem.SessionMissingOrExpired,
            "This sign-in session has an invalid redirect path. Start again.",
        )
    val actualPath = runCatching { normalizedPath(actual) }.getOrNull()
        ?: return CallbackValidation.Invalid(
            CallbackProblem.UnsafeUrl,
            "That callback URL has an invalid path.",
        )

    if (expected.loopback() && actual.loopback()) {
        if (actual.effectivePort() != expected.effectivePort()) {
            return CallbackValidation.Invalid(
                CallbackProblem.WrongPortOrPath,
                "That callback uses a different port than this sign-in. Copy the URL from the latest sign-in tab or start again.",
            )
        }
        if (actualPath != expectedPath) {
            return CallbackValidation.Invalid(
                CallbackProblem.WrongPortOrPath,
                "That callback path doesn’t match this sign-in. Copy the full return URL from the browser.",
            )
        }
    } else {
        if (!actual.scheme.equals(expected.scheme, ignoreCase = true) ||
            !actual.rawAuthority.equals(expected.rawAuthority, ignoreCase = true)
        ) {
            return CallbackValidation.Invalid(
                CallbackProblem.WrongSignInUrl,
                "That URL doesn’t match this sign-in’s return address. Copy the final redirect URL from the browser.",
            )
        }
        if (actualPath != expectedPath) {
            return CallbackValidation.Invalid(
                CallbackProblem.WrongPortOrPath,
                "That callback path doesn’t match this sign-in. Copy the full return URL from the browser.",
            )
        }
    }

    val expectedQuery = runCatching {
        if (expected.rawQuery != null) parseQueryParams(expected.rawQuery, uniqueKeys = null) else emptyMap()
    }.getOrNull() ?: return CallbackValidation.Invalid(
        CallbackProblem.SessionMissingOrExpired,
        "This sign-in session is invalid. Start again.",
    )

    val protectedKeys = buildSet {
        add("state")
        add("code")
        add("error")
        addAll(expectedQuery.keys)
    }
    val params = try {
        parseQueryParams(actual.rawQuery, uniqueKeys = protectedKeys)
    } catch (_: DuplicateQueryKeyException) {
        return CallbackValidation.Invalid(
            CallbackProblem.DuplicateParameter,
            "That URL has duplicate sign-in parameters. Copy the callback URL once from the address bar or start again.",
        )
    } catch (_: Exception) {
        return CallbackValidation.Invalid(
            CallbackProblem.UnsafeUrl,
            "That callback URL couldn’t be read. Copy the full address from the browser.",
        )
    }

    if (expectedQuery.isNotEmpty() && !params.entries.containsAll(expectedQuery.entries)) {
        return CallbackValidation.Invalid(
            CallbackProblem.WrongSignInUrl,
            "That URL is missing parameters from this sign-in. Copy the full callback URL from the browser.",
        )
    }

    val expectedState = start["state"]
    val actualState = params["state"]
    if (requireState || "state" in start) {
        if (expectedState.isNullOrBlank()) {
            return CallbackValidation.Invalid(
                CallbackProblem.SessionMissingOrExpired,
                "This sign-in session has no state token. Start again for a new link.",
            )
        }
        if (actualState.isNullOrBlank()) {
            return CallbackValidation.Invalid(
                CallbackProblem.StateMismatch,
                "That URL is missing the sign-in state parameter. Copy the entire URL from the browser address bar.",
            )
        }
        if (actualState != expectedState) {
            return CallbackValidation.Invalid(
                CallbackProblem.StateMismatch,
                "That response belongs to a different sign-in attempt. Copy the latest callback URL or start again.",
            )
        }
    } else if ("state" in params && actualState.isNullOrBlank()) {
        return CallbackValidation.Invalid(
            CallbackProblem.StateMismatch,
            "That callback URL has a blank state parameter. Copy the full URL again or start over.",
        )
    }

    val code = params["code"]
    val error = params["error"]
    if ((code?.length ?: 0) > 4096) {
        return CallbackValidation.Invalid(
            CallbackProblem.UnsafeUrl,
            "The authorization code in that URL is too long.",
        )
    }
    if (("code" in params) == ("error" in params)) {
        return CallbackValidation.Invalid(
            CallbackProblem.MissingCodeOrError,
            "That URL doesn’t contain an authorization code yet. Finish signing in on the page first, then copy the final redirect URL.",
        )
    }
    val payload = code ?: error
    if (payload.isNullOrBlank()) {
        return CallbackValidation.Invalid(
            CallbackProblem.MissingCodeOrError,
            "The authorization response in that URL is empty. Try signing in again.",
        )
    }

    val canonicalCallbackUrl = buildString {
        append(expected.scheme.lowercase())
        append("://")
        append(expected.rawAuthority)
        append(expected.rawPath.orEmpty())
        actual.rawQuery?.takeIf { it.isNotEmpty() }?.let {
            append('?')
            append(it)
        }
    }
    return CallbackValidation.Valid(
        callbackUrl = canonicalCallbackUrl,
        query = actual.rawQuery.orEmpty(),
        code = code,
        error = error,
        errorDescription = params["error_description"],
    )
}

// Never propagate URI parser exceptions: they contain the input.
fun validCallback(authorizationUrl: String?, value: String, requireState: Boolean = false): Boolean =
    validateCallback(authorizationUrl, value, requireState) is CallbackValidation.Valid
