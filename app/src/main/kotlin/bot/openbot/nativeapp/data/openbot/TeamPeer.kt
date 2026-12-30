package bot.openbot.nativeapp.data.openbot

import android.content.Context
import bot.openbot.nativeapp.protocol.openbot.SignalMessage
import bot.openbot.nativeapp.protocol.openbot.TeamAuth
import bot.openbot.nativeapp.protocol.openbot.TeamFraming
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal fun SignalMessage.Ready.iceServersForPeer() = iceServers.map {
    PeerConnection.IceServer.builder(it.urls)
        .setUsername(it.username.orEmpty())
        .setPassword(it.credential.orEmpty())
        .createIceServer()
}

internal fun PeerConnection.PeerConnectionState.peerState() = TeamPeer.State.valueOf(name)
internal fun PeerConnection.IceConnectionState.peerState() = TeamPeer.State.valueOf(name)

enum class PeerError { SETUP, OFFER, ANSWER, ICE, CHANNEL, SEND, DISPOSE }

/** One offerer. Operations and callbacks are asynchronous on the shared peer worker.
 * Keep callbacks short. Apply remote ICE after onAnswerApplied. Dispose on teardown.
 */
class TeamPeer(private val callback: Callback) : ConnectionPeer {
    enum class Channel(val label: String) {
        RPC(TeamFraming.RPC_CHANNEL), EVENTS(TeamFraming.EVENTS_CHANNEL), FILES(TeamFraming.FILES_CHANNEL),
        DESKTOP("openbot.remote-desktop.signal.v1");

        internal fun init() = DataChannel.Init().apply { ordered = true }
    }

    enum class State { NEW, CONNECTING, CHECKING, CONNECTED, COMPLETED, DISCONNECTED, FAILED, CLOSED }

    interface Callback {
        fun onLocalOffer(sdp: String, fingerprint: String)
        fun onAnswerApplied(fingerprint: String)
        fun onIceCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int)
        fun onConnectionState(state: State)
        fun onIceState(state: State)
        fun onOpen(channel: Channel)
        fun onText(channel: Channel, text: String)
        fun onBinary(channel: Channel, bytes: ByteArray)
        fun onBufferedAmount(channel: Channel, bytes: Long)
        fun onClose(channel: Channel)
        fun onError(error: PeerError)
    }

    companion object {
        /** Sets WebRTC up once for the whole app, on the one thread that does so. */
        suspend fun prepare(context: Context) = kotlinx.coroutines.suspendCancellableCoroutine<Unit> { ready -> worker.execute { ready.resumeWith(runCatching { factory(context); Unit }) } }

        // Serializes initialization and keeps disposal off WebRTC's native callback stack.
        private val worker = Executors.newSingleThreadExecutor()
        private var initialized = false
        private var factory: PeerConnectionFactory? = null

        private fun factory(context: Context): PeerConnectionFactory {
            factory?.let { return it }
            if (!initialized) {
                val options = PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                PeerConnectionFactory.initialize(options.createInitializationOptions())
                initialized = true
            }
            return PeerConnectionFactory.builder().createPeerConnectionFactory().also { factory = it }
        }
    }

    private val disposed = AtomicBoolean()
    private val channels = mutableMapOf<Channel, DataChannel>()
    private lateinit var peer: PeerConnection

    private fun post(error: PeerError, action: () -> Unit) {
        if (disposed.get()) return
        worker.execute { if (!disposed.get()) guarded(error, action) }
    }

    // Native failure details can include SDP, addresses or TURN credentials.
    private fun guarded(error: PeerError, action: () -> Unit) {
        try {
            action()
            return
        } catch (_: Exception) {
        } catch (_: LinkageError) {
        }
        if (error == PeerError.SETUP) dispose()
        worker.execute { callback.onError(error) }
    }

    private fun configuration(ready: SignalMessage.Ready) = PeerConnection.RTCConfiguration(ready.iceServersForPeer()).apply {
        bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
    }

    fun createOffer(context: Context, ready: SignalMessage.Ready) = post(PeerError.SETUP) {
        check(!::peer.isInitialized)
        peer = checkNotNull(factory(context).createPeerConnection(configuration(ready), observer))
        for (channel in Channel.entries) {
            val data = checkNotNull(peer.createDataChannel(channel.label, channel.init()))
            channels[channel] = data
            data.registerObserver(channelObserver(channel, data))
        }
        post(PeerError.OFFER) { offer() }
    }

    private fun offer() = peer.createOffer(object : DescriptionObserver(PeerError.OFFER) {
        override fun onCreateSuccess(description: SessionDescription) = post(PeerError.OFFER) {
            val sdp = description.description
            val fingerprint = TeamAuth.fingerprint(sdp)
            peer.setLocalDescription(DescriptionObserver(PeerError.OFFER) {
                callback.onLocalOffer(sdp, fingerprint)
            }, description)
        }
    }, MediaConstraints())

    override fun refreshServers(ready: SignalMessage.Ready) = post(PeerError.ICE) {
        check(peer.setConfiguration(configuration(ready)))
    }

    override fun restartIce() = post(PeerError.OFFER) {
        peer.restartIce()
        offer()
    }

    override fun applyAnswer(sdp: String) = post(PeerError.ANSWER) {
        val fingerprint = TeamAuth.fingerprint(sdp)
        peer.setRemoteDescription(DescriptionObserver(PeerError.ANSWER) {
            callback.onAnswerApplied(fingerprint)
        }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    private open inner class DescriptionObserver(
        private val error: PeerError,
        private val onApplied: () -> Unit = {},
    ) : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = Unit
        override fun onSetSuccess() = post(error, onApplied)
        override fun onCreateFailure(reason: String) = post(error) { callback.onError(error) }
        override fun onSetFailure(reason: String) = onCreateFailure(reason)
    }

    override fun addIceCandidate(candidate: SignalMessage.IceCandidate) = post(PeerError.ICE) {
        require(candidate.channel == "team")
        // A data-only offer has a single application media section.
        check(peer.addIceCandidate(IceCandidate(candidate.sdpMid, candidate.sdpMLineIndex ?: 0, candidate.candidate)))
    }

    override fun sendText(channel: Channel, text: String) {
        val bytes = text.encodeToByteArray()
        if (bytes.size <= TeamFraming.MAX_BINARY_FRAME_BYTES) return send(channel, bytes, false)
        for (part in bot.openbot.nativeapp.protocol.openbot.webRtcFragments(
            bytes, TeamFraming.MAX_BINARY_FRAME_BYTES, kotlin.random.Random.nextInt()
        )) sendBinary(channel, part)
    }
    override fun sendBinary(channel: Channel, bytes: ByteArray) = send(channel, bytes.copyOf(), true)

    private fun send(channel: Channel, bytes: ByteArray, binary: Boolean) = post(PeerError.SEND) {
        val data = channels.getValue(channel)
        check(data.state() == DataChannel.State.OPEN)
        check(data.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), binary)))
    }

    fun bufferedAmount(channel: Channel) = post(PeerError.CHANNEL) {
        callback.onBufferedAmount(channel, channels.getValue(channel).bufferedAmount())
    }

    fun close(channel: Channel) = post(PeerError.CHANNEL) { channels.getValue(channel).close() }

    internal fun channelObserver(channel: Channel, data: DataChannel): DataChannel.Observer = object : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) = bufferedAmount(channel)

        // A later worker lookup could collapse OPEN and CLOSED into two closes.
        override fun onStateChange() = guarded(PeerError.CHANNEL) {
            when (data.state()) {
                DataChannel.State.OPEN -> post(PeerError.CHANNEL) { callback.onOpen(channel) }
                DataChannel.State.CLOSED -> post(PeerError.CHANNEL) { callback.onClose(channel) }
                else -> Unit
            }
        }

        override fun onMessage(buffer: DataChannel.Buffer) {
            // WebRTC releases the receive buffer when this callback returns.
            val bytes = ByteArray(buffer.data.remaining())
            buffer.data.get(bytes)
            val binary = buffer.binary
            post(PeerError.CHANNEL) {
                if (binary) callback.onBinary(channel, bytes)
                else callback.onText(channel, bytes.decodeToString(throwOnInvalidSequence = true))
            }
        }
    }

    private val observer = object : PeerConnection.Observer {
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) = post(PeerError.CHANNEL) {
            callback.onConnectionState(state.peerState())
        }

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = post(PeerError.ICE) {
            callback.onIceState(state.peerState())
        }

        override fun onIceCandidate(candidate: IceCandidate) = post(PeerError.ICE) {
            callback.onIceCandidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex)
        }

        // The offerer owns all four channels. Never bind unsolicited remote channels.
        override fun onDataChannel(channel: DataChannel) {
            worker.execute {
                guarded(PeerError.CHANNEL) { channel.close() }
                guarded(PeerError.CHANNEL) { channel.dispose() }
            }
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    override fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        worker.execute {
            for (data in channels.values) {
                guarded(PeerError.DISPOSE) { data.unregisterObserver() }
                guarded(PeerError.DISPOSE) { data.close() }
                guarded(PeerError.DISPOSE) { data.dispose() }
            }
            channels.clear()
            if (::peer.isInitialized) guarded(PeerError.DISPOSE) { peer.dispose() }
        }
    }
}
