package bot.openbot.nativeapp.ui.settings

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.Phase3Prefs
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.LiveCallEvent
import bot.openbot.nativeapp.protocol.LiveCallInfo
import bot.openbot.nativeapp.protocol.LiveCallReducer
import bot.openbot.nativeapp.protocol.LiveCallState
import bot.openbot.nativeapp.protocol.TtsVoice
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.protocol.currentLiveCall
import bot.openbot.nativeapp.protocol.endLiveCall
import bot.openbot.nativeapp.protocol.patchLiveSettings
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.ttsSpeak
import bot.openbot.nativeapp.protocol.ttsVoices
import bot.openbot.nativeapp.protocol.voiceId
import bot.openbot.nativeapp.protocol.voiceNotesEnabled
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.rememberHaptic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Wraps raw 16kHz 16-bit mono PCM bytes into a standard WAV container for `POST /api/tts/transcribe`. */
fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int = 16_000, channels: Int = 1, bitsPerSample: Int = 16): ByteArray {
    val byteRate = sampleRate * channels * bitsPerSample / 8
    val blockAlign = (channels * bitsPerSample / 8).toShort()
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt(36 + pcm.size)
        put("WAVE".toByteArray())
        put("fmt ".toByteArray())
        putInt(16)
        putShort(1) // PCM
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(byteRate)
        putShort(blockAlign)
        putShort(bitsPerSample.toShort())
        put("data".toByteArray())
        putInt(pcm.size)
    }.array()
    return ByteArrayOutputStream(44 + pcm.size).apply {
        write(header)
        write(pcm)
    }.toByteArray()
}

/** Inline streaming dictation helper backed by Android's `SpeechRecognizer`. */
class InlineDictation(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var recognizer: SpeechRecognizer? = null

    fun isAvailable(offline: Boolean = false): Boolean = if (!offline) SpeechRecognizer.isRecognitionAvailable(context)
        else android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    fun start(languageTag: String = "", offline: Boolean = false) {
        stop()
        if (!isAvailable(offline)) {
            onError("On-device speech recognition is unavailable")
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            if (languageTag.isNotBlank()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
        }
        val sr = if (offline && android.os.Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) {
                if (offline && android.os.Build.VERSION.SDK_INT >= 33 && error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                    // The system asks the person before it downloads the language.
                    runCatching { sr.triggerModelDownload(intent) }
                    onError("This phone has to download that language first. Try again once it has.")
                } else onError(when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Dictation needs the internet"
                    SpeechRecognizer.ERROR_AUDIO -> "The microphone is in use"
                    else -> "Dictation stopped (code $error)"
                })
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) onFinal(text) else onError("No speech detected")
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) onPartial(text)
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer = sr
        sr.startListening(intent)
    }

    fun stop() {
        runCatching { recognizer?.stopListening() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }
}

/** Plays audio returned by `POST /api/tts/speak` at the requested speed. */
suspend fun playServerTts(context: Context, client: WorkspaceClient, text: String, voiceId: String?, speed: Float = 1f) {
    val spoken = client.ttsSpeak(text, voiceId)
    val ext = if (spoken.mime.contains("wav")) "wav" else "mp3"
    val file = withContext(Dispatchers.IO) {
        File(context.cacheDir, "tts_preview.$ext").apply { writeBytes(spoken.bytes) }
    }
    withContext(Dispatchers.Main) {
        val player = MediaPlayer()
        player.setOnCompletionListener { it.release() }
        player.setOnErrorListener { failed, _, _ -> failed.release(); true }
        try {
            player.setDataSource(file.absolutePath)
            player.prepare()
            player.playbackParams = player.playbackParams.setSpeed(speed.coerceIn(0.5f, 2.0f))
            player.start()
        } catch (e: Exception) {
            player.release()
            throw e
        }
    }
}

private fun voiceErr(e: Exception): String = when (e) {
    is HttpError -> (e.answer as? JsonObject)?.str("error") ?: "Workspace answered ${e.status}"
    else -> e.message ?: "Voice action failed"
}

@Composable
fun BotVoicePage(model: AppModel, ws: Workspace, bot: Bot, onBack: () -> Unit) {
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    val prefs by model.settings.phase3.collectAsStateWithLifecycle(Phase3Prefs())

    var query by remember { mutableStateOf("") }
    var voices by remember { mutableStateOf<List<TtsVoice>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var selectedVoice by remember(bot.voiceId) { mutableStateOf(bot.voiceId.orEmpty()) }
    var voiceNotes by remember(bot.voiceNotesEnabled) { mutableStateOf(bot.voiceNotesEnabled) }
    var speed by remember(prefs.voiceSpeed) { mutableFloatStateOf(prefs.voiceSpeed) }
    var readTypedInCall by remember(ws) { mutableStateOf<Boolean?>(null) }
    var updatingCall by remember { mutableStateOf(false) }

    LaunchedEffect(reload, query, ws.client) {
        val client = ws.client
        if (client == null) {
            loadError = "${ws.saved.shown} isn't connected"
            loading = false
            return@LaunchedEffect
        }
        loading = true
        loadError = null
        try {
            voices = client.ttsVoices(query.takeIf { it.isNotBlank() }, bot.voiceId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = voiceErr(e)
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("agent.voice")) {
        GlassTopBar("Voice", onBack, subtitle = bot.name)
        LazyColumn(Modifier.weight(1f)) {
            item(key = "notes_toggle") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Allow voice notes", style = MaterialTheme.typography.titleMedium)
                        Text("Let ${bot.name} send spoken audio replies", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = voiceNotes,
                        onCheckedChange = { on ->
                            voiceNotes = on
                            haptic(Haptic.TAP)
                            ws.patchBot(bot.id, buildJsonObject { put("voiceNotes", on) })
                        },
                        modifier = Modifier.testTag("voice.notesToggle"),
                    )
                }
            }
            item(key = "speed_slider") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                    Text("Preview speed · ${"%.2f".format(speed)}x", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = speed,
                        onValueChange = { speed = it },
                        onValueChangeFinished = { scope.launch { model.settings.setVoiceSpeed(speed) } },
                        valueRange = 0.75f..1.75f,
                    )
                }
            }
            item(key = "call_read") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Read typed replies on calls", style = MaterialTheme.typography.bodyLarge)
                        Text(if (updatingCall) "Saving…" else readTypedInCall?.let { if (it) "Enabled" else "Disabled" } ?: "Choose a setting for workspace calls", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    for (on in listOf(true, false)) {
                        TextButton(enabled = !updatingCall && readTypedInCall != on, onClick = {
                            updatingCall = true
                            scope.launch {
                                try {
                                    readTypedInCall = checkNotNull(ws.client).patchLiveSettings(readTypedReplies = on).readTypedReplies
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { snackbar.showSnackbar(voiceErr(e)) }
                                finally { updatingCall = false }
                            }
                        }) { Text(if (on) "On" else "Off") }
                    }
                }
            }
            item(key = "search_voices") {
                SectionLabel("Bot voice")
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                    placeholder = { Text("Search voices") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                )
            }
            when {
                loading -> item(key = "loading") { Loading(Modifier.fillMaxWidth().padding(24.dp)) }
                loadError != null -> item(key = "err") {
                    Empty("Voices unavailable", loadError!!, Modifier.fillMaxWidth()) {
                        TextButton(onClick = { reload++ }) { Text("Try again") }
                    }
                }
                voices.isEmpty() -> item(key = "empty") {
                    Empty("No voices configured", "Add a TTS provider key (ElevenLabs, OpenAI, Cartesia, or Fish Audio) in Settings on the host computer.", Modifier.fillMaxWidth())
                }
                else -> items(voices, key = { it.id }) { voice ->
                    val chosen = selectedVoice == voice.id
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selectedVoice = voice.id
                            haptic(Haptic.CONFIRM)
                            ws.patchBot(bot.id, buildJsonObject { put("voice", voice.id) })
                        }.padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(voice.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = listOfNotNull(voice.provider, voice.description).joinToString(" · ")
                            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = {
                            scope.launch {
                                try {
                                    val client = ws.client ?: throw IllegalStateException("Not connected")
                                    playServerTts(context, client, "Hello, I'm ${bot.name}.", voice.id, speed)
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { snackbar.showSnackbar(voiceErr(e)) }
                            }
                        }) { Icon(Icons.Rounded.PlayArrow, "Preview ${voice.name}") }
                        if (chosen) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

