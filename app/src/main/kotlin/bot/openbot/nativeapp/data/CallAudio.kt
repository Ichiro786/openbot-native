package bot.openbot.nativeapp.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/** A call with its own screen: how loud each side is, 0..1, and where it plays. */
interface LiveCall : ServiceCall {
    val micLevel: Float
    val outLevel: Float
    fun setSpeaker(on: Boolean)
}

/** The phone's sound while a call has it: focus, call mode, and speaker or headset. */
internal class CallAudio(context: Context, private val lost: () -> Unit) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) lost()
        }.build()
    private var previousMode: Int? = null
    val held get() = previousMode != null

    /** Whether the call plays on the speaker, or null when another app keeps the sound. */
    fun take(): Boolean? {
        val mode = audio.mode
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return null
        previousMode = mode
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        return (headset() == null).also(::route)
    }

    fun release() {
        val mode = previousMode ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audio.clearCommunicationDevice()
            else @Suppress("DEPRECATION") { audio.isSpeakerphoneOn = false }
        }
        runCatching { audio.mode = mode }
        audio.abandonAudioFocusRequest(focus)
        previousMode = null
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

    fun route(speaker: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wanted = if (speaker) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            val device = (if (speaker) null else headset()) ?: audio.availableCommunicationDevices.firstOrNull { it.type == wanted }
            if (device == null || !audio.setCommunicationDevice(device)) audio.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = speaker
        }
    }

    companion object {
        val attributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
