package bot.openbot.nativeapp.data.openbot

import bot.openbot.nativeapp.protocol.openbot.SignalMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.webrtc.DataChannel
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.webrtc.PeerConnection

class TeamPeerTest {
    @Test fun readyPreservesTurnUrlsAndDefaultsMissingCredentials() {
        val urls = listOf("turn:host:3478", "turns:host:5349")
        val ready = SignalMessage.Ready(null, "resume", listOf(
            SignalMessage.IceServer(listOf("stun:host"), null, null),
            SignalMessage.IceServer(urls, "user", "secret"),
        ), emptyList(), null)
        val (stun, turn) = ready.iceServersForPeer()
        assertEquals(listOf("stun:host"), stun.urls)
        assertEquals("", stun.username)
        assertEquals("", stun.password)
        assertEquals(urls, turn.urls)
        assertEquals("user", turn.username)
        assertEquals("secret", turn.password)
        assertTrue(ready.copy(iceServers = emptyList()).iceServersForPeer().isEmpty())
    }

    @Test fun orderedTeamChannels() {
        assertEquals(listOf("openbot-team-v2-rpc", "openbot-team-v2-events", "openbot-team-v2-files",
            "openbot.remote-desktop.signal.v1"),
            TeamPeer.Channel.entries.map { it.label })
        assertTrue(TeamPeer.Channel.entries.all { it.init().ordered })
    }

    @Test fun connectionAndIceRetainDistinctStates() {
        for (state in PeerConnection.PeerConnectionState.values()) assertEquals(state.name, state.peerState().name)
        for (state in PeerConnection.IceConnectionState.values()) assertEquals(state.name, state.peerState().name)
    }

    @Test fun rapidChannelTransitionsSurviveDelayedDelivery() {
        val unblock = CountDownLatch(1)
        val events = LinkedBlockingQueue<String>()
        val peer = TeamPeer(object : TeamPeer.Callback {
            override fun onText(channel: TeamPeer.Channel, text: String) {
                unblock.await(5, TimeUnit.SECONDS)
                events.add(text)
            }
            override fun onOpen(channel: TeamPeer.Channel) { events.add("open") }
            override fun onClose(channel: TeamPeer.Channel) { events.add("close") }
            override fun onError(error: PeerError) { events.add(error.name) }
            override fun onBinary(channel: TeamPeer.Channel, bytes: ByteArray) { events.add(bytes.decodeToString()) }
            override fun onBufferedAmount(channel: TeamPeer.Channel, bytes: Long) = Unit
            override fun onLocalOffer(sdp: String, fingerprint: String) = Unit
            override fun onAnswerApplied(fingerprint: String) = Unit
            override fun onIceCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) = Unit
            override fun onConnectionState(state: TeamPeer.State) = Unit
            override fun onIceState(state: TeamPeer.State) = Unit
        })
        val data = object : DataChannel(0) {
            var current = State.OPEN
            override fun state() = current
        }
        val observer = peer.channelObserver(TeamPeer.Channel.RPC, data)
        try {
            observer.onMessage(DataChannel.Buffer(ByteBuffer.wrap("hold".encodeToByteArray()), false))
            observer.onStateChange()
            val bytes = "payload".encodeToByteArray()
            observer.onMessage(DataChannel.Buffer(ByteBuffer.wrap(bytes), true))
            bytes.fill(0)
            data.current = DataChannel.State.CLOSING
            observer.onStateChange()
            data.current = DataChannel.State.CLOSED
            observer.onStateChange()
            unblock.countDown()
            for (event in listOf("hold", "open", "payload", "close")) {
                assertEquals(event, events.poll(5, TimeUnit.SECONDS))
            }
        } finally {
            unblock.countDown()
            peer.dispose()
            peer.dispose()
        }
    }
}
