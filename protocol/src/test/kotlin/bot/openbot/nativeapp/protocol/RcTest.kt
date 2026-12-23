package bot.openbot.nativeapp.protocol

import kotlin.test.*

class RcTest {
    @Test fun invalidLinks() {
        for (id in listOf("", "a%2Fb", "%zz", "a".repeat(201))) {
            assertNull(DeepLinks.parse("openbot-native://bot/$id"))
            assertNull(DeepLinks.parse("https://github.com/Ichiro786/openbot-native$id"))
        }
        assertNull(Links.readScanned("openbot:pair?m=%25"))
        assertNull(DeepLinks.parse("openbot-native://bot/a/b"))
        assertNull(DeepLinks.parse("openbot-native://thread/t?bot=a%2Fb"))
        assertNotNull(DeepLinks.parse("openbot-native://bot/" + "a".repeat(200)))
        assertNull(Links.signIn("openbot-native://signin?c=%zz").code)
        assertEquals("ABCDEFGH", Links.signIn("openbot-native://signin?c=abcdefgh&email=%").code)
    }
}
