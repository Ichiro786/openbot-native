package bot.openbot.nativeapp.data

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import bot.openbot.nativeapp.protocol.GeminiLive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/** Where a voice call stands, for its screen. Levels are 0..1 and change many times a second: read them in draw. */
data class CallUi(
    val phase: Phase = Phase.Connecting,
    val muted: Boolean = false,
    val speaker: Boolean = true,
    val heard: String = "",
    val said: String = "",
    /** What was passed to the bot and not yet answered. */
    val asking: String? = null,
    val ended: String? = null,
) {
    enum class Phase { Connecting, Listening, Thinking, Speaking, Ended }

    internal fun acceptsControl(current: Int, requested: Int) = current == requested && phase != Phase.Ended

    internal fun afterRequest(next: String?): CallUi = if (phase == Phase.Ended) this else copy(
        asking = next,
        phase = if (next == null && phase == Phase.Thinking) Phase.Listening else phase,
    )
}

/**
 * One live voice call with a bot: the person's voice goes to Gemini Live over a WebSocket, Gemini's speech plays back
 * as it streams, and every real request is passed to the bot through [Workspace.askAndWait], so the bot answers and
 * the exchange is kept in its conversation. Speaking over the reply interrupts it (barge-in): Gemini says so and the
 * queued audio is dropped at once. [end] releases the microphone, speaker and socket.
 */
class VoiceCall(
    context: Context,
    private val workspace: Workspace,
    private val botId: String,
    private val botName: String,
    private val config: VoiceCallConfig,
) : ServiceCall {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _ui = MutableStateFlow(CallUi())
    override val ui: StateFlow<CallUi> = _ui

    /** Microphone and playback loudness, 0..1, for the waveform; written from audio threads. */
    @Volatile var micLevel = 0f
        private set
    @Volatile var outLevel = 0f
        private set

    private var socket: WebSocket? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var echo: AcousticEchoCanceler? = null
    private var noise: NoiseSuppressor? = null
    private val playback = Channel<ByteArray>(Channel.UNLIMITED)
    private val asks = linkedMapOf<String, Pair<String, Job>>()
    @Volatile private var ready = false
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                end("Call interrupted by another app")
            }
        }.build()
    private var previousMode: Int? = null

    @Synchronized
    override fun start() {
        if (previousMode != null || _ui.value.phase == CallUi.Phase.Ended) return
        try {
            val mode = audio.mode
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                end("Another app is using audio")
                return
            }
            previousMode = mode
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            val speaker = headset() == null
            route(speaker)
            _ui.update { it.copy(speaker = speaker) }
            val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
            socket = http.newWebSocket(Request.Builder().url(GeminiLive.url(config.geminiKey)).build(), Listener())
            startPlayback()
        } catch (_: RuntimeException) {
            end("Couldn't start call audio")
        }
    }

    override fun setMuted(muted: Boolean) {
        _ui.update { it.copy(muted = muted) }
        if (muted) socket?.send(GeminiLive.audioEnd())
    }

    @Synchronized
    fun setSpeaker(on: Boolean) {
        if (_ui.value.phase == CallUi.Phase.Ended) return
        try {
            route(on)
            _ui.update { it.copy(speaker = on) }
        } catch (_: RuntimeException) { end("Couldn’t change call audio output") }
    }

    @Synchronized
    override fun end(reason: String?) {
        if (_ui.value.phase == CallUi.Phase.Ended) return
        _ui.update { it.copy(phase = CallUi.Phase.Ended, ended = reason, asking = null) }
        socket?.close(1000, "call ended")
        socket = null
        scope.cancel()
        runCatching { record?.stop() }; record?.release(); record = null
        echo?.release(); noise?.release()
        runCatching { track?.stop() }; track?.release(); track = null
        previousMode?.let { mode ->
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audio.clearCommunicationDevice()
                else @Suppress("DEPRECATION") { audio.isSpeakerphoneOn = false }
            }
            runCatching { audio.mode = mode }
            audio.abandonAudioFocusRequest(focus)
            previousMode = null
        }
        micLevel = 0f; outLevel = 0f
    }

    private fun headset(): AudioDeviceInfo? {
        val devices = if (Build.VERSION.SDK_INT >= 31) audio.availableCommunicationDevices
            else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        return devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }

    private fun route(speaker: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wanted = if (speaker) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            val device = (if (speaker) null else headset()) ?: audio.availableCommunicationDevices.firstOrNull { it.type == wanted }
            if (device == null || !audio.setCommunicationDevice(device)) audio.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = speaker
        }
    }

    @SuppressLint("MissingPermission") // The call screen asks for RECORD_AUDIO before it starts a call.
    private fun startMicrophone() {
        val rate = GeminiLive.INPUT_RATE
        val chunk = rate / 25 * 2 // 40 ms of 16-bit mono
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, chunk * 4))
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            end("The microphone is in use by another app")
            return
        }
        record = recorder
        // Echo cancellation lets the person talk over the reply on speaker without Gemini hearing itself.
        if (AcousticEchoCanceler.isAvailable()) echo = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
        if (NoiseSuppressor.isAvailable()) noise = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
        recorder.startRecording()
        scope.launch {
            val buffer = ByteArray(chunk)
            while (isActive) {
                val read = try { recorder.read(buffer, 0, buffer.size) } catch (_: RuntimeException) { -1 }
                if (read <= 0) {
                    end("Microphone stopped responding")
                    return@launch
                }
                micLevel = level(buffer, read)
                if (!_ui.value.muted && ready) socket?.send(GeminiLive.audio(buffer, read))
            }
        }
    }

    private fun startPlayback() {
        val rate = GeminiLive.OUTPUT_RATE
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val player = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(min * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = player
        player.play()
        scope.launch {
            for (pcm in playback) {
                outLevel = level(pcm, pcm.size)
                player.write(pcm, 0, pcm.size)
                if (playback.isEmpty) outLevel = 0f
            }
        }
    }

    /** Barge-in: drop everything queued and what the speaker still holds. */
    private fun silence() {
        while (playback.tryReceive().isSuccess) Unit
        track?.let { runCatching { it.pause(); it.flush(); it.play() } }
        outLevel = 0f
    }

    @Synchronized
    private fun handle(event: GeminiLive.Event) {
        if (_ui.value.phase == CallUi.Phase.Ended) return
        when (event) {
            GeminiLive.Event.Ready -> {
                ready = true
                _ui.update { it.copy(phase = CallUi.Phase.Listening) }
                try { startMicrophone() } catch (_: RuntimeException) { end("Couldn’t start the microphone") }
            }
            is GeminiLive.Event.Audio -> {
                playback.trySend(event.pcm)
                if (_ui.value.phase != CallUi.Phase.Speaking) _ui.update { it.copy(phase = CallUi.Phase.Speaking) }
            }
            GeminiLive.Event.Interrupted -> {
                silence()
                _ui.update { it.copy(phase = CallUi.Phase.Listening) }
            }
            GeminiLive.Event.TurnComplete -> _ui.update { if (it.asking == null) it.copy(phase = CallUi.Phase.Listening, said = it.said.trim()) else it }
            is GeminiLive.Event.Heard -> _ui.update { it.copy(heard = (if (it.phase == CallUi.Phase.Listening) it.heard else "") + event.text, said = "") }
            is GeminiLive.Event.Said -> _ui.update { it.copy(said = it.said + event.text) }
            is GeminiLive.Event.Call -> ask(event)
            is GeminiLive.Event.Cancelled -> {
                event.ids.forEach { asks.remove(it)?.second?.cancel() }
                _ui.update { it.afterRequest(asks.values.lastOrNull()?.first) }
            }
            GeminiLive.Event.GoingAway -> Unit
        }
    }

    private fun ask(call: GeminiLive.Event.Call) {
        val request = GeminiLive.request(call)
        if (request == null) {
            socket?.send(GeminiLive.toolResponse(call.id, call.name, "This app has no tool called ${call.name}.", failed = true))
            return
        }
        _ui.update { it.copy(phase = CallUi.Phase.Thinking, asking = request) }
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val answer = try {
                GeminiLive.toolResponse(call.id, call.name, workspace.askAndWait(botId, request))
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                GeminiLive.toolResponse(call.id, call.name, "$botName is still working on it; the answer will be in the chat.", failed = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                GeminiLive.toolResponse(call.id, call.name, e.message ?: "$botName couldn't be reached", failed = true)
            }
            synchronized(this@VoiceCall) {
                if (!isActive || asks.remove(call.id) == null) return@launch
                socket?.send(answer)
                _ui.update { it.afterRequest(asks.values.lastOrNull()?.first) }
            }
        }
        asks.put(call.id, request to job)?.second?.cancel()
        job.start()
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(GeminiLive.setup(config.model, botName, config.voice))
        }

        override fun onMessage(webSocket: WebSocket, text: String) = GeminiLive.parse(text).forEach(::handle)

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = GeminiLive.parse(bytes.utf8()).forEach(::handle)

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            end(if (code == 1000) null else closeReason(code, reason))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val why = when (response?.code) {
                400, 403 -> "Gemini refused the key or the model: check Voice calls in Settings"
                429 -> "Gemini's rate limit for this key was reached"
                else -> t.message?.takeIf { it.isNotBlank() } ?: "The call dropped"
            }
            end(why)
        }
    }

    companion object {
        fun closeReason(code: Int, reason: String): String = when {
            reason.isNotBlank() -> "Gemini ended the call: ${reason.take(160)}"
            code == 1008 -> "Gemini refused the key or the model: check Voice calls in Settings"
            else -> "The call ended ($code)"
        }

        /** RMS loudness of 16-bit little-endian PCM, eased into 0..1. */
        fun level(pcm: ByteArray, length: Int): Float {
            var sum = 0.0
            var count = 0
            var i = 0
            while (i + 1 < length) {
                val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
                sum += sample.toDouble() * sample
                count++
                i += 2
            }
            if (count == 0) return 0f
            val rms = sqrt(sum / count) / 32768.0
            return (sqrt(rms) * 1.6).coerceIn(0.0, 1.0).toFloat()
        }
    }
}
