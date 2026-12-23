package bot.openbot.nativeapp.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopbackReturnTest {
    private val gmailAuth =
        "https://accounts.google.com/o/oauth2/v2/auth" +
            "?client_id=test-client.apps.googleusercontent.com" +
            "&redirect_uri=http%3A%2F%2F127.0.0.1%3A47615%2Foauth%2Fcallback" +
            "&response_type=code" +
            "&scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fgmail.readonly" +
            "&state=state-gmail-123" +
            "&code_challenge=abc&code_challenge_method=S256"

    @Test
    fun loopbackDetectionHandlesIPv4LocalhostIPv6AndRejectsSpoofs() {
        assertTrue(hasLoopback(gmailAuth))
        assertTrue(hasLoopback("https://example.org/auth?redirect_uri=http://localhost:8123/cb&state=s"))
        assertTrue(hasLoopback("https://example.org/auth?redirect_uri=http://[::1]:8123/&state=s"))
        assertTrue(hasLoopback("https://example.org/auth?redirect_uri=http://localhost/cb&state=s"))
        assertFalse(hasLoopback("https://example.org/auth?redirect_uri=https://openbot.run/mcp-sign-in/app&state=s"))
        assertFalse(hasLoopback("https://example.org/auth?redirect_uri=http://localhost.example.org:8123/cb&state=s"))
        assertFalse(hasLoopback("http://127.0.0.1:47615/oauth/callback"))
        assertTrue(isLoopbackUrl("http://127.0.0.1:47615/oauth/callback?code=a"))
        assertTrue(isLoopbackUrl("http://localhost:3000"))
        assertTrue(isLoopbackUrl("http://[::1]:8080/cb"))
        assertFalse(isLoopbackUrl("http://127.0.0.1.evil.com:8080/cb"))
    }

    @Test
    fun acceptsRealGmailLoopbackAndUserCopyShapes() {
        val accepted = listOf(
            // Exact Gmail OAuth callback with Google's extra parameters
            "http://127.0.0.1:47615/oauth/callback?state=state-gmail-123&code=4/0AanRRrt_example&scope=email+profile+https://www.googleapis.com/auth/gmail.readonly&authuser=0&prompt=consent",
            // Trailing whitespace and newlines from mobile copy-paste
            "  \nhttp://127.0.0.1:47615/oauth/callback?code=4/0AanRRrt_example&state=state-gmail-123\r\n ",
            // localhost and [::1] equivalence for 127.0.0.1 on same port
            "http://localhost:47615/oauth/callback?code=4/0AanRRrt_example&state=state-gmail-123",
            "http://[::1]:47615/oauth/callback?code=4/0AanRRrt_example&state=state-gmail-123",
            // Uppercase scheme/host
            "HTTP://LOCALHOST:47615/oauth/callback?code=4/0AanRRrt_example&state=state-gmail-123",
            // Scheme stripped when copying from Chrome omnibox
            "127.0.0.1:47615/oauth/callback?code=4/0AanRRrt_example&state=state-gmail-123",
            "localhost:47615/oauth/callback?code=4/0AanRRrt_example&state=state-gmail-123",
            // Percent-encoded path and extra harmless repeated param + trailing & / #
            "http://127.0.0.1:47615/oauth%2Fcallback?code=4%2F0AanRRrt_example&state=state-gmail-123&scope=a&scope=b&#",
            // Query-only paste
            "?code=4/0AanRRrt_example&state=state-gmail-123",
            "code=4/0AanRRrt_example&state=state-gmail-123",
            // Provider error callback (state matches so host receives refusal)
            "http://127.0.0.1:47615/oauth/callback?state=state-gmail-123&error=access_denied&error_description=User+cancelled",
        )
        for (candidate in accepted) {
            val result = validateCallback(gmailAuth, candidate, requireState = true)
            assertTrue("Expected valid for: $candidate -> $result", result is CallbackValidation.Valid)
            val valid = result as CallbackValidation.Valid
            assertTrue(valid.callbackUrl.startsWith("http://127.0.0.1:47615/oauth/callback?"))
            assertTrue(validCallback(gmailAuth, candidate, requireState = true))
        }
    }

    @Test
    fun acceptsEmptyVsSlashPathAndHostedOrDeepLinkCallbacks() {
        val rootEmptyAuth = "https://example.org/auth?redirect_uri=http://127.0.0.1:9000&state=s1"
        assertTrue(validCallback(rootEmptyAuth, "http://localhost:9000/?code=abc&state=s1", requireState = true))
        assertTrue(validCallback(rootEmptyAuth, "http://127.0.0.1:9000?code=abc&state=s1", requireState = true))

        val deepLinkAuth = "https://example.org/auth?redirect_uri=openbot%3A%2F%2Fmcp-sign-in&state=s2"
        assertTrue(validCallback(deepLinkAuth, "openbot://mcp-sign-in?code=xyz&state=s2", requireState = true))

        val hostedAuth = "https://example.org/auth?redirect_uri=https%3A%2F%2Fopenbot.run%2Fmcp-sign-in%2Fapp&state=s3"
        assertTrue(validCallback(hostedAuth, "https://openbot.run/mcp-sign-in/app?code=xyz&state=s3", requireState = true))
    }

    @Test
    fun rejectsMismatchesWithSpecificReasonsAndNeverRelaxesState() {
        fun problemOf(value: String, auth: String? = gmailAuth, requireState: Boolean = true): CallbackProblem {
            val res = validateCallback(auth, value, requireState = requireState)
            assertTrue("Expected invalid for $value", res is CallbackValidation.Invalid)
            return (res as CallbackValidation.Invalid).problem
        }

        assertEquals(CallbackProblem.Empty, problemOf("   "))
        assertEquals(CallbackProblem.TooLong, problemOf("http://127.0.0.1:47615/oauth/callback?code=" + "a".repeat(MAX_RETURN_LENGTH)))
        assertEquals(CallbackProblem.SessionMissingOrExpired, problemOf("http://127.0.0.1:47615/oauth/callback?code=ok&state=s", auth = null))
        assertEquals(CallbackProblem.WrongPortOrPath, problemOf("http://127.0.0.1:47616/oauth/callback?code=ok&state=state-gmail-123"))
        assertEquals(CallbackProblem.WrongPortOrPath, problemOf("http://127.0.0.1:47615/wrong?code=ok&state=state-gmail-123"))
        assertEquals(CallbackProblem.WrongSignInUrl, problemOf("https://evil.example/cb?code=ok&state=state-gmail-123"))
        assertEquals(CallbackProblem.UnsafeUrl, problemOf("http://localhost.example.org:47615/oauth/callback?code=ok&state=state-gmail-123"))
        assertEquals(CallbackProblem.UnsafeUrl, problemOf("http://127.0.0.1:47615/oauth/callback?code=ok&state=state-gmail-123#injected"))
        assertEquals(CallbackProblem.UnsafeUrl, problemOf("http://user@127.0.0.1:47615/oauth/callback?code=ok&state=state-gmail-123"))
        assertEquals(CallbackProblem.StateMismatch, problemOf("http://127.0.0.1:47615/oauth/callback?code=ok&state=wrong-state"))
        assertEquals(CallbackProblem.StateMismatch, problemOf("http://127.0.0.1:47615/oauth/callback?code=ok"))
        assertEquals(CallbackProblem.DuplicateParameter, problemOf("http://127.0.0.1:47615/oauth/callback?code=ok&state=state-gmail-123&state=state-gmail-123"))
        assertEquals(CallbackProblem.MissingCodeOrError, problemOf("http://127.0.0.1:47615/oauth/callback?state=state-gmail-123"))
        assertEquals(CallbackProblem.MissingCodeOrError, problemOf("http://127.0.0.1:47615/oauth/callback?code=ok&error=denied&state=state-gmail-123"))
    }

    @Test
    fun providerReturnAcceptsBareCodeOnlyWhenAllowedAndRejectsStateMismatch() {
        val flow = SignInFlow("waiting", "flow-1", gmailAuth, null, null)
        // Bare code accepted with whitespace trimmed when allowCode = true
        val codeRes = validateProviderReturn(flow, "  4/0AanRRrt_code#state-1  ", allowCode = true)
        assertTrue(codeRes is CallbackValidation.Valid)
        assertEquals("4/0AanRRrt_code#state-1", (codeRes as CallbackValidation.Valid).code)

        // Bare code rejected when allowCode = false
        val deniedCode = validateProviderReturn(flow, "4/0AanRRrt_code", allowCode = false)
        assertTrue(deniedCode is CallbackValidation.Invalid)

        // Callback URL still validates state even when allowCode = true
        val badState = validateProviderReturn(flow, "http://localhost:47615/oauth/callback?code=abc&state=wrong", allowCode = true)
        assertTrue(badState is CallbackValidation.Invalid)
        assertEquals(CallbackProblem.StateMismatch, (badState as CallbackValidation.Invalid).problem)
    }
}
