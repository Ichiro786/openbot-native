package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProvidersTest {
    private fun provider(json: String) = Provider.from(WireJson.parseToJsonElement(json).jsonObject)

    @Test fun mobileReturns() {
        assertEquals(SignIn.Browser, provider("""{"instanceId":"p","authentication":{"method":"browser"}}""")!!.signIn)
        assertEquals(SignIn.PasteCode, provider("""{"instanceId":"p","driverKind":"antigravityAgent","authentication":{"method":"paste-code"}}""")!!.signIn)
    }

    @Test fun aReadyEngineSignedInByPastedCode() {
        val p = provider("""{"instanceId":"claude","driverKind":"claudeAgent","displayName":"Claude","snapshot":{"state":"available","version":"2.1","authenticated":true},
            "models":{"default":"a","options":[{"id":"a","label":"A"},{"id":"b","label":"B"}]},"access":"subscription",
            "install":{"docsUrl":"https://claude.com/claude-code","server":{"script":true}},"authentication":{"method":"paste-code","signOut":true}}""")!!
        assertTrue(p.ready)
        assertEquals(2, p.models)
        assertEquals(SignIn.PasteCode, p.signIn)
        assertTrue(p.canSignOut && p.installable && !p.keyed && !p.missing)
    }

    @Test fun aMissingProgramAndAKeyedProviderAndABrowserSignIn() {
        val missing = provider("""{"instanceId":"cline","driverKind":"clineAgent","displayName":"Cline","snapshot":{"state":"unavailable","reason":"`cline` isn't installed, or isn't on this app's PATH."},"access":"subscription","install":{"docsUrl":"https://docs.cline.bot"}}""")!!
        assertTrue(missing.missing)
        assertFalse(missing.installable, "no server install offered")
        val keyed = provider("""{"instanceId":"groq","driverKind":"groq","displayName":"Groq (API)","snapshot":{"state":"unavailable","reason":"No Groq API key"},"access":"api","install":{"docsUrl":"https://console.groq.com/keys"}}""")!!
        assertTrue(keyed.keyed && !keyed.ready)
        val chatgpt = provider("""{"instanceId":"chatgpt","driverKind":"codex","displayName":"ChatGPT","snapshot":{"state":"unavailable","reason":"`codex` CLI not found"},"authentication":{"method":"browser-pkce","signOut":true}}""")!!
        assertEquals(SignIn.OnComputer, chatgpt.signIn)
    }

    @Test fun unknownDriversBadIdsAndInsecureLinksAreLeftOut() {
        assertNull(provider("""{"instanceId":"x","driverKind":"not-a-real-driver","unknownDriver":true}"""))
        assertNull(provider("""{"instanceId":"../etc","displayName":"x"}"""))
        assertNull(provider("""{"instanceId":"m","install":{"docsUrl":"http://example.test"}}""")!!.docsUrl)
        val managed = provider("""{"instanceId":"m","managed":{"by":"desktop"},"install":{"server":{}},"authentication":{"method":"device-code","signOut":true}}""")!!
        assertTrue(managed.readOnly && !managed.installable && !managed.canSignOut)
        assertEquals(SignIn.None, managed.signIn)
    }

    @Test fun oversizedDeviceCodeIsRejectedInsteadOfCopiedPartially() {
        val code = "a".repeat(33)
        val flow = SignInFlow.from(WireJson.parseToJsonElement("""{"auth":{"phase":"waiting","flowId":"f","userCode":"$code"}}""").jsonObject)!!
        assertEquals("failed", flow.phase)
        assertNull(flow.userCode)
        assertTrue(!flow.message.isNullOrBlank())
    }

    @Test fun aDeviceSignInFlow() {
        val flow = SignInFlow.from(WireJson.parseToJsonElement("""{"auth":{"phase":"waiting","flowId":"f","authorizationUrl":"https://example.test/device","userCode":"ABCD-1234"}}""").jsonObject)!!
        assertTrue(flow.waiting)
        assertEquals("ABCD-1234", flow.userCode)
        assertNull(SignInFlow.from(WireJson.parseToJsonElement("""{"auth":{"phase":"waiting","authorizationUrl":"javascript:x"}}""").jsonObject)!!.url)
    }
}
