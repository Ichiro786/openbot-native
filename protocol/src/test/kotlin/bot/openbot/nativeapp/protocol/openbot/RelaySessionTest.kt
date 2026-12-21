package bot.openbot.nativeapp.protocol.openbot

import kotlin.test.*

class RelaySessionTest {
    @Test fun relayBindsConnectionAndRejectsReplay() {
        val client = RelaySession()
        val host = RelaySession()
        client.bind("c", host.publicKey)
        host.bind("c", client.publicKey, client = false)
        assertEquals(host.localFingerprint, client.remoteFingerprint)
        val data = byteArrayOf(128.toByte(), 1, 2)
        val sealed = client.encrypt(data)
        assertContentEquals(data, host.decrypt(sealed))
        assertFails { host.decrypt(sealed) }
        assertContentEquals(data, client.decrypt(host.encrypt(data)))
        assertFails { RelaySession().bind("c", ByteArray(32)) }
    }
}
