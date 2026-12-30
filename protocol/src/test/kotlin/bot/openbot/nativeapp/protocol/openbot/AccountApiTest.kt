package bot.openbot.nativeapp.protocol.openbot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AccountApiTest {
    private val server = "3f0c1b9e-6d5a-4c1e-9a55-1b2c3d4e5f60"
    private val print = "a".repeat(43)
    private val token = "b".repeat(43)
    private fun link(api: String = "https%3A%2F%2Fapi.openbot.run%2F", start: String = "https://openbot.run/join") = "$start?api=$api&server=$server&fingerprint=$print&invite=$token"

    @Test fun anInviteLinkGoesBothWays() {
        val link = assertNotNull(InviteLink.parse(link()))
        assertEquals(server, link.server)
        assertEquals(link.web(), assertNotNull(InviteLink.parse(link.web())).web())
        assertNotNull(InviteLink.parse(link(start = "openbot://join")))
        assertEquals("InviteLink([redacted])", link.toString())
    }

    @Test fun anInviteLinkCanNotSendTheSignInElsewhere() {
        for (bad in listOf(link(api = "https%3A%2F%2Fevil.example%2F"), link(start = "https://openbot.run.evil.example/join"), link(start = "http://openbot.run/join"), link(start = "https://openbot.run/joined"),
            link() + "&extra=1", link() + "&invite=$token", link() + "#x", link().replace(server, "not-a-server"), "https://openbot.run/join", ""))
            assertNull(InviteLink.parse(bad), bad)
    }
}
