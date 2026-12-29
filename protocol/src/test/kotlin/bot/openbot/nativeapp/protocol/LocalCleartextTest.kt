package bot.openbot.nativeapp.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalCleartextTest {
    @Test fun allowsOnlyThePhonesOwnNetworks() {
        for (host in listOf("localhost", "127.0.0.1", "10.0.2.2", "192.168.1.20", "172.16.0.1", "172.31.255.1", "100.64.0.9", "169.254.1.1",
            "macbook.local", "nas", "mac.tail1234.ts.net", "[::1]", "[fd12:3456::1]", "fe80::1")) assertTrue(LocalCleartext.isLocal(host), host)
        for (host in listOf("openbot.run", "example.com", "8.8.8.8", "172.32.0.1", "192.169.0.1", "100.128.0.1", "10.0.0", "10.0.0.256",
            "[2001:db8::1]", "local.example.com", "192.168.1.20.example.com", "ts.net.example.com")) assertFalse(LocalCleartext.isLocal(host), host)
    }
}
