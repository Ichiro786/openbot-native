package bot.openbot.nativeapp.protocol.openbot

import org.junit.Assert.*
import org.junit.Test

class MobileConnectTest {
    private val ticket = "a_-1".repeat(8)
    private val fingerprint = "F".repeat(43)
    private val link = "openbot://mobile-connect?api=https%3A%2F%2FEXAMPLE.org%3A443%2F&ticket=$ticket"

    @Test fun normalizesAndAllowsUnboundCodes() {
        val pairing = parseMobileConnect(link.replace("?", "/?") + "%20&host=h-1&fingerprint=$fingerprint")!!
        assertEquals("https://example.org", pairing.api)
        assertEquals(ticket, pairing.ticket)
        assertEquals(HostBinding("h-1", fingerprint), pairing.binding)
        assertNull(parseMobileConnect(link)!!.binding)
        assertFalse(pairing.toString().contains(ticket))
    }

    @Test fun rejectsAmbiguousOrMalformedCodes() {
        for (suffix in listOf("#", "#bad", "&api=x", "&%74icket=$ticket", "&extra=1", "&host=h",
            "&fingerprint=$fingerprint", "&host=&fingerprint=", "&host=h_&fingerprint=$fingerprint",
            "&host=h&fingerprint=${fingerprint}a", "&host=h&host=h&fingerprint=$fingerprint")) {
            assertNull(parseMobileConnect(link + suffix))
        }
        for (bad in listOf(link.replace("openbot:", "https:"), link.replace("?", "/bad?"),
            link.replace("connect", "connect:80"), link.substringBefore("&"), link.dropLast(1),
            link + "!", link + "a".repeat(97), "openbot://mobile-connect?ticket=$ticket")) {
            assertNull(parseMobileConnect(bad))
        }
    }

    @Test fun restrictsOrigins() {
        fun parse(api: String) = parseMobileConnect("openbot://mobile-connect?ticket=$ticket&api=$api")
        for (host in listOf("localhost:8080", "127.0.0.1", "10.0.0.1", "172.16.0.1", "172.31.255.255", "192.168.0.1")) {
            assertNotNull(host, parse("http://$host"))
        }
        for (host in listOf("example.com", "127.0.0.2", "10.evil.org", "10.999.1.1", "172.15.0.1", "172.32.0.1", "192.169.0.1")) {
            assertNull(host, parse("http://$host"))
        }
        for (api in listOf("https://a/x", "https://a?", "https://a%23x", "ftp://a", "https://user@a", "https:///a")) {
            assertNull(api, parse(api))
        }
    }
}
