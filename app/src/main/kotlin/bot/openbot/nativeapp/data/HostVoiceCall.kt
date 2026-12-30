package bot.openbot.nativeapp.data

import android.content.Context
import android.content.res.Resources
import bot.openbot.nativeapp.data.openbot.TeamPeer
import io.github.ichiro786.openbotnative.data.openbot.IntegrationSession
import io.github.ichiro786.openbotnative.data.openbot.VoiceNews
import io.github.ichiro786.openbotnative.data.openbot.VoiceTurn
import io.github.ichiro786.openbotnative.data.openbot.agentCallVoice
import io.github.ichiro786.openbotnative.data.openbot.browserError
import io.github.ichiro786.openbotnative.data.openbot.startVoice
import io.github.ichiro786.openbotnative.data.openbot.stopVoice
import io.github.ichiro786.openbotnative.data.openbot.voiceLanguages
import io.github.ichiro786.openbotnative.data.openbot.voiceNews
import io.github.ichiro786.openbotnative.data.openbot.voiceTurn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.sqrt

/**
 * A voice call that the server starts with its own ChatGPT account. The phone makes the offer, the server passes it on, and
 * the sound then goes straight between the phone and OpenAI. The server hears what is asked and gives it to the agent, so
 * the exchange stays in the agent's chat. [keep] gets words that never reached the agent.
 */
internal class HostVoiceCall(
    private val context: Context,
    private val session: IntegrationSession,
    private val agent: String,
    private val voice: String?,
    private val keep: (String) -> Unit,
) : LiveCall {
    private val audio = CallAudio(context) { end("Call interrupted by another app") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Outlives the call for the one request that ends it on the server. */
    private val farewell = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _ui = MutableStateFlow(CallUi())
    override val ui: StateFlow<CallUi> = _ui
    @Volatile override var micLevel = 0f
        private set
    @Volatile override var outLevel = 0f
        private set
    private var device: JavaAudioDeviceModule? = null
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var channel: DataChannel? = null
    private var source: AudioSource? = null
    private var microphone: AudioTrack? = null
    @Volatile private var call: String? = null

    @Synchronized
    override fun start() {
        if (audio.held || _ui.value.phase == CallUi.Phase.Ended) return
        try {
            val speaker = audio.take() ?: return end("Another app is using audio")
            _ui.update { it.copy(speaker = speaker) }
        } catch (_: RuntimeException) { return end("Couldn't start call audio") }
        // The server can end the call or send words before its answer to our offer arrives.
        val early = mutableListOf<kotlinx.serialization.json.JsonObject>()
        scope.launch { session.voiceEvents.collect { event -> synchronized(early) { val id = call; if (id == null) early += event else voiceNews(event, id)?.let(::news) } } }
        scope.launch {
            try {
                TeamPeer.prepare(context)
                val offer = connect()
                val chosen = voice ?: try { session.agentCallVoice(agent) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                val answer = session.startVoice(agent, offer, chosen, voiceLanguages(Resources.getSystem().configuration.locales.let { list -> List(list.size()) { list[it].toLanguageTag() } }))
                synchronized(early) { call = answer.id }
                if (_ui.value.phase == CallUi.Phase.Ended) return@launch stopOnHost()
                synchronized(early) { early.mapNotNull { voiceNews(it, answer.id) }.forEach(::news); early.clear() }
                val open = peer ?: return@launch
                describe { open.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer.sdp)) }
                _ui.update { if (it.phase == CallUi.Phase.Connecting) it.copy(phase = CallUi.Phase.Listening) else it }
                while (isActive) { measure(open); delay(120) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { end(browserError(e)) }
        }
    }

    private suspend fun connect(): String {
        val module = JavaAudioDeviceModule.builder(context.applicationContext).setAudioAttributes(CallAudio.attributes).createAudioDeviceModule()
        val made = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory()
        val open = made.createPeerConnection(PeerConnection.RTCConfiguration(emptyList()).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }, Watcher()) ?: throw java.io.IOException("No connection")
        val sound = made.createAudioSource(MediaConstraints())
        val track = made.createAudioTrack("voice", sound)
        synchronized(this) {
            device = module; factory = made; peer = open; source = sound; microphone = track
            if (_ui.value.phase == CallUi.Phase.Ended) { free(); throw CancellationException("ended") }
        }
        track.setEnabled(!_ui.value.muted)
        open.addTrack(track, listOf("voice"))
        channel = open.createDataChannel("oai-events", DataChannel.Init())?.also { it.registerObserver(Turns()) }
        val offer = suspendCancellableCoroutine<SessionDescription> { waiting ->
            open.createOffer(object : Describing({ if (waiting.isActive) waiting.resumeWithException(java.io.IOException(it)) }) {
                override fun onCreateSuccess(sdp: SessionDescription) { if (waiting.isActive) waiting.resume(sdp) }
            }, MediaConstraints())
        }
        describe { open.setLocalDescription(it, offer) }
        return open.localDescription?.description ?: offer.description
    }

    private suspend fun describe(run: (SdpObserver) -> Unit) = withTimeout(20_000) { suspendCancellableCoroutine<Unit> { waiting ->
        run(object : Describing({ if (waiting.isActive) waiting.resumeWithException(java.io.IOException(it)) }) { override fun onSetSuccess() { if (waiting.isActive) waiting.resume(Unit) } })
    } }

    private fun measure(open: PeerConnection) = open.getStats { report ->
        fun loud(kind: String) = report.statsMap.values.filter { it.type == kind && it.members["kind"] == "audio" }.maxOfOrNull { (it.members["audioLevel"] as? Double) ?: 0.0 } ?: 0.0
        if (_ui.value.phase == CallUi.Phase.Ended) return@getStats
        micLevel = if (_ui.value.muted) 0f else (sqrt(loud("media-source")) * 1.4).coerceIn(0.0, 1.0).toFloat()
        outLevel = (sqrt(loud("inbound-rtp")) * 1.4).coerceIn(0.0, 1.0).toFloat()
    }

    private fun news(news: VoiceNews) {
        when (news) {
            is VoiceNews.Ended -> { call = null; end(news.error ?: "The call ended") }
            is VoiceNews.Words -> _ui.update { if (news.mine) it.copy(heard = news.text, said = "") else it.copy(said = news.text) }
        }
    }

    private fun turn(turn: VoiceTurn) = _ui.update {
        if (it.phase == CallUi.Phase.Ended) it else when (turn) {
            VoiceTurn.Listening -> it.copy(phase = CallUi.Phase.Listening, heard = "", said = "", asking = null)
            VoiceTurn.Heard, VoiceTurn.Asking -> if (it.phase == CallUi.Phase.Speaking) it else it.copy(phase = CallUi.Phase.Thinking)
            VoiceTurn.Speaking -> it.copy(phase = CallUi.Phase.Speaking, said = "")
            VoiceTurn.Spoken -> if (it.phase == CallUi.Phase.Speaking) it.copy(phase = CallUi.Phase.Listening) else it
        }
    }

    @Synchronized
    override fun setMuted(muted: Boolean) { _ui.update { it.copy(muted = muted) }; runCatching { microphone?.setEnabled(!muted) } }

    @Synchronized
    override fun setSpeaker(on: Boolean) {
        if (_ui.value.phase == CallUi.Phase.Ended) return
        try { audio.route(on); _ui.update { it.copy(speaker = on) } } catch (_: RuntimeException) { end("Couldn’t change call audio output") }
    }

    override fun end(reason: String?) {
        synchronized(this) {
            if (_ui.value.phase == CallUi.Phase.Ended) return
            _ui.update { it.copy(phase = CallUi.Phase.Ended, ended = reason, asking = null) }
            scope.cancel()
            audio.release()
            micLevel = 0f; outLevel = 0f
            // WebRTC may call this from its own thread, and can't be taken apart from there.
            farewell.launch { synchronized(this@HostVoiceCall) { free() }; stopOnHost() }
        }
    }

    private suspend fun stopOnHost() {
        val id = call ?: return
        call = null
        try { session.stopVoice(id)?.let(keep) } catch (e: CancellationException) { throw e } catch (_: Exception) { /* The server ends it by itself once the sound stops. */ }
    }

    private fun free() {
        runCatching { channel?.close(); channel?.dispose() }; channel = null
        runCatching { peer?.dispose() }; peer = null
        runCatching { microphone?.dispose() }; microphone = null
        runCatching { source?.dispose() }; source = null
        runCatching { factory?.dispose() }; factory = null
        runCatching { device?.release() }; device = null
    }

    private open class Describing(private val failed: (String) -> Unit) : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        // The reason can hold addresses, so it stays out of the message.
        override fun onCreateFailure(reason: String?) = failed("The call couldn't be set up")
        override fun onSetFailure(reason: String?) = failed("The call couldn't be set up")
    }

    private inner class Turns : DataChannel.Observer {
        override fun onBufferedAmountChange(before: Long) = Unit
        override fun onStateChange() = Unit
        override fun onMessage(buffer: DataChannel.Buffer) {
            val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
            voiceTurn(bytes.decodeToString())?.let(::turn)
        }
    }

    private inner class Watcher : PeerConnection.Observer {
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) { if (state == PeerConnection.PeerConnectionState.FAILED) end("The call dropped") }
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidate(candidate: IceCandidate?) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
    }
}
