package bot.openbot.nativeapp.data

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Plays sound as it arrives. Close it to stop at once. */
internal class PcmPlayer : AutoCloseable {
    var speed = 1f
    private var track: AudioTrack? = null
    private var made = 0 to 0
    private var frames = 0L

    suspend fun play(rate: Int, channels: Int, pcm: ByteArray, size: Int) {
        val out = track?.takeIf { made == rate to channels } ?: run {
            finish(); close()
            val mask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT), rate * channels))
                .build().also { track = it; made = rate to channels; frames = 0; if (speed != 1f) runCatching { it.playbackParams = it.playbackParams.setSpeed(speed.coerceIn(0.5f, 2f)) }; it.play() }
        }
        val wrote = runInterruptible(Dispatchers.IO) { out.write(pcm, 0, size) }
        if (wrote > 0) frames += wrote / (2 * channels)
    }

    /** Waits until everything written has been heard. */
    suspend fun finish() {
        val out = track ?: return
        runCatching { out.stop() }
        var last = -1
        while (true) {
            val at = runCatching { out.playbackHeadPosition }.getOrDefault(last)
            if (at >= frames || at == last) return
            last = at
            delay(200)
        }
    }

    override fun close() { track?.let { runCatching { it.pause(); it.flush() }; it.release() }; track = null }
}

/** Records speech for a dictation service, up to [LIMIT] seconds. The recording stays in memory. */
internal class SpeechRecorder {
    @Volatile private var going = false
    fun stop() { going = false }

    @SuppressLint("MissingPermission")
    suspend fun record(): ByteArray = withContext(Dispatchers.IO) {
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        try {
            if (mic.state != AudioRecord.STATE_INITIALIZED) throw SpeechFailure("The microphone is in use.")
            going = true
            mic.startRecording()
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(RATE / 5)
            while (going && out.size() < LIMIT * RATE * 2) {
                val read = mic.read(chunk, 0, chunk.size)
                if (read < 0) throw SpeechFailure("The microphone stopped.")
                out.write(chunk, 0, read)
                if (!coroutineContext[kotlinx.coroutines.Job]!!.isActive) throw CancellationException("stopped")
            }
            out.toByteArray()
        } finally { going = false; runCatching { mic.stop() }; mic.release() }
    }

    companion object { const val RATE = 16_000; const val LIMIT = 600 }
}
