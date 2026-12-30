package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.HearWith
import bot.openbot.nativeapp.data.Phase3Prefs
import bot.openbot.nativeapp.data.ReadWith
import bot.openbot.nativeapp.data.SpeechClient
import bot.openbot.nativeapp.data.SpeechConfig
import bot.openbot.nativeapp.data.SpeechFailure
import bot.openbot.nativeapp.data.VoiceServer
import bot.openbot.nativeapp.data.VoiceServerModels
import bot.openbot.nativeapp.ui.common.CredentialDialog
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.editors.AskDialog
import bot.openbot.nativeapp.ui.editors.Hint
import bot.openbot.nativeapp.ui.editors.PickRow
import io.github.ichiro786.openbotnative.data.openbot.can
import io.github.ichiro786.openbotnative.data.openbot.HOST_HEARING
import io.github.ichiro786.openbotnative.data.openbot.LIVE_VOICE
import io.github.ichiro786.openbotnative.data.openbot.liveVoices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

private enum class SpeechDialog { Eleven, Groq, Server, DropEleven, DropGroq, DropServer }

/** Who reads aloud, who takes dictation, whose voice is on calls, and the services this phone has a key for. */
@Composable
internal fun SpeechSettings(model: AppModel) {
    val speech by model.speech.collectAsStateWithLifecycle()
    val gemini by model.voiceCall.collectAsStateWithLifecycle()
    val prefs by model.settings.phase3.collectAsStateWithLifecycle(Phase3Prefs())
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val peer = workspace?.integrations?.collectAsStateWithLifecycle()?.value
    val scope = rememberCoroutineScope()
    val client = remember { SpeechClient() }
    var dialog by remember { mutableStateOf<SpeechDialog?>(null) }
    var voices by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var models by remember { mutableStateOf<VoiceServerModels?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var speed by remember(prefs.voiceSpeed) { mutableFloatStateOf(prefs.voiceSpeed) }
    fun set(change: (SpeechConfig) -> SpeechConfig) { scope.launch { model.saveSpeech(change) } }

    LaunchedEffect(speech.elevenKey, tries) {
        voices = emptyList()
        val key = speech.elevenKey ?: return@LaunchedEffect
        try { voices = client.elevenVoices(key); problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.message }
    }
    LaunchedEffect(speech.server?.address, speech.server?.key, tries) {
        models = null
        val server = speech.server ?: return@LaunchedEffect
        try { models = client.models(server); problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.message }
    }

    if (peer?.can(LIVE_VOICE) == true) {
        SectionLabel("Calls through your server")
        Hint("Your server starts the call with its own ChatGPT account, and the sound goes straight between this phone and OpenAI. What you ask still goes to your agent and stays in its chat.")
        PickRow("Calls use", listOf(true to "The server's voice service", false to "Your own Gemini key"), speech.hostCalls ?: (gemini == null)) { choice -> set { it.copy(hostCalls = choice) } }
        PickRow("Voice", listOf<Pair<String?, String>>(null to "The agent's own, or the usual one") + liveVoices.map { it to it.replaceFirstChar(Char::uppercase) }, speech.callVoice) { choice -> set { it.copy(callVoice = choice) } }
    }

    SectionLabel("Read aloud")
    val readers = listOfNotNull(ReadWith.Phone to "This phone's voice", (ReadWith.ElevenLabs to "ElevenLabs").takeIf { speech.elevenKey != null }, (ReadWith.Server to "Your speech server").takeIf { speech.server?.speech != null })
    PickRow("Voice from", readers, speech.reader(), if (readers.size == 1) "Add ElevenLabs or a speech server below for more" else null) { choice -> set { it.copy(read = choice) } }
    if (speech.reader() == ReadWith.ElevenLabs) {
        val list = voices.ifEmpty { listOf((speech.elevenVoice ?: SpeechClient.ALICE) to (speech.elevenVoiceName ?: "Alice")) }
        PickRow("ElevenLabs voice", list, speech.elevenVoice ?: SpeechClient.ALICE) { id -> set { it.copy(elevenVoice = id, elevenVoiceName = list.firstOrNull { voice -> voice.first == id }?.second) } }
        PickRow("ElevenLabs model", SpeechClient.elevenModels, speech.elevenModel) { id -> set { it.copy(elevenModel = id) } }
    }
    SettingRow("Speed", "${"%.2f".format(Locale.getDefault(), speed)}×")
    Slider(speed, { speed = it }, Modifier.padding(horizontal = 20.dp).testTag("speech.speed"), valueRange = 0.5f..2f, steps = 5,
        onValueChangeFinished = { scope.launch { model.settings.setVoiceSpeed(speed) } })

    SectionLabel("Dictation")
    val host = peer?.can(HOST_HEARING) == true
    val offline = android.os.Build.VERSION.SDK_INT >= 31
    val listeners = listOfNotNull(HearWith.Phone to "This phone", (HearWith.Offline to "This phone, without the internet").takeIf { offline }, (HearWith.Host to "Your OpenBot server").takeIf { host },
        (HearWith.Groq to "Groq").takeIf { speech.groqKey != null }, (HearWith.ElevenLabs to "ElevenLabs").takeIf { speech.elevenKey != null }, (HearWith.Server to "Your speech server").takeIf { speech.server?.hearing != null })
    PickRow("Written down by", listeners, speech.listener(host).takeIf { choice -> listeners.any { it.first == choice } } ?: HearWith.Phone, "Tap the microphone in a chat to speak") { choice -> set { it.copy(hear = choice) } }
    val languages = remember { listOf("" to "This phone's language") + Locale.getAvailableLocales().filter { it.language.length == 2 && it.country.isEmpty() && it.variant.isEmpty() && it.script.isEmpty() }.map { it.toLanguageTag() to it.getDisplayName(Locale.getDefault()) }.distinctBy { it.first }.sortedBy { it.second } }
    PickRow("Language you speak", if (languages.any { it.first == prefs.voiceLanguage }) languages else languages + (prefs.voiceLanguage to prefs.voiceLanguage), prefs.voiceLanguage) { choice -> scope.launch { model.settings.setVoiceLanguage(choice) } }

    SectionLabel("Speech services")
    Hint("Keys are sealed on this phone, and each goes only to its own service. What you read aloud or dictate goes there too.")
    SettingRow("ElevenLabs", if (speech.elevenKey == null) "Add an API key" else "Key added", Icons.Rounded.Key, { dialog = if (speech.elevenKey == null) SpeechDialog.Eleven else SpeechDialog.DropEleven }, Modifier.testTag("speech.eleven"))
    SettingRow("Groq", if (speech.groqKey == null) "Add an API key" else "Key added", Icons.Rounded.Key, { dialog = if (speech.groqKey == null) SpeechDialog.Groq else SpeechDialog.DropGroq }, Modifier.testTag("speech.groq"))
    SettingRow("Your speech server", speech.server?.address ?: "Any server that speaks OpenAI's speech format", Icons.Rounded.Dns, { dialog = SpeechDialog.Server }, Modifier.testTag("speech.server"))
    speech.server?.let { server ->
        val found = models
        val none = listOf<Pair<String?, String>>(null to "Off")
        val heard = found?.hears().orEmpty().let { if (server.hearing == null || server.hearing in it) it else it + server.hearing }
        val spoken = found?.speaks().orEmpty().let { if (server.speech == null || server.speech in it) it else it + server.speech }
        PickRow("Its model for dictation", none + heard.map { it to it.substringAfterLast('/') }, server.hearing) { choice -> set { it.copy(server = it.server?.copy(hearing = choice)) } }
        PickRow("Its model for reading", none + spoken.map { it to it.substringAfterLast('/') }, server.speech) { choice ->
            val offered = found?.voicesFor(choice).orEmpty()
            set { it.copy(server = it.server?.copy(speech = choice, voice = it.server.voice?.takeIf { voice -> voice in offered } ?: offered.firstOrNull())) }
        }
        if (server.speech != null) {
            val names = found?.voicesFor(server.speech).orEmpty().let { if (server.voice == null || server.voice in it) it else it + server.voice }
            PickRow("Its voice", names.map { it to it }, server.voice.orEmpty()) { choice -> set { it.copy(server = it.server?.copy(voice = choice)) } }
        }
        SettingRow("Remove this server", onClick = { dialog = SpeechDialog.DropServer })
    }
    problem?.let {
        Text(it, Modifier.padding(horizontal = 20.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        SettingRow("Try again", onClick = { problem = null; tries++ })
    }

    val close = { dialog = null }
    when (dialog) {
        SpeechDialog.Eleven -> CredentialDialog("ElevenLabs", "API key", "speech.eleven.key", close, "Check and save", validate = ::keyProblem,
            before = { Text("Create a key in your ElevenLabs account that can read voices and use text to speech and speech to text.") }) { value ->
            val list = client.elevenVoices(value.trim())
            model.saveSpeech { it.copy(elevenKey = value.trim(), elevenVoice = null, elevenVoiceName = null) }
            voices = list
        }
        SpeechDialog.Groq -> CredentialDialog("Groq", "API key", "speech.groq.key", close, "Check and save", validate = ::keyProblem,
            before = { Text("Create a key at console.groq.com. Groq writes down what you dictate.") }) { value ->
            client.checkGroq(value.trim())
            model.saveSpeech { it.copy(groqKey = value.trim()) }
        }
        SpeechDialog.Server -> ServerDialog(speech.server, client, close) { server, list ->
            model.saveSpeech { it.copy(server = server) }
            models = list
        }
        SpeechDialog.DropEleven -> AskDialog("Remove the ElevenLabs key?", "Reading aloud and dictation go back to this phone where they used it.", "Remove key", close) { set { it.copy(elevenKey = null, elevenVoice = null, elevenVoiceName = null) } }
        SpeechDialog.DropGroq -> AskDialog("Remove the Groq key?", "Dictation goes back to this phone if it used Groq.", "Remove key", close) { set { it.copy(groqKey = null) } }
        SpeechDialog.DropServer -> AskDialog("Remove this speech server?", "Its address and key are taken off this phone. Reading aloud and dictation go back to this phone where they used it.", "Remove", close) { set { it.copy(server = null) } }
        null -> Unit
    }
}

private fun keyProblem(value: String): String? = when {
    value.isBlank() -> "Enter the key."
    !Regex("[\\x21-\\x7e]{8,512}").matches(value.trim()) -> "That doesn't look like an API key."
    else -> null
}

@Composable
private fun ServerDialog(saved: VoiceServer?, client: SpeechClient, close: () -> Unit, save: suspend (VoiceServer, VoiceServerModels) -> Unit) {
    var address by remember { mutableStateOf(saved?.address.orEmpty()) }
    CredentialDialog("Your speech server", "API key, if it needs one", "speech.server.key", close, "Check and save",
        validate = { if (address.isBlank()) "Enter its address." else if (it.isNotBlank()) keyProblem(it) else null },
        before = { enabled ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Works with Speaches, Kokoro, LocalAI, OpenAI, Groq and others. The address usually ends in /v1. Plain http works only on your own network.")
                OutlinedTextField(address, { address = it }, Modifier.testTag("speech.server.address"), enabled = enabled, singleLine = true,
                    label = { Text("Address") }, placeholder = { Text("http://192.168.1.10:8000/v1") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            }
        }) { value ->
        val place = address.trim().trimEnd('/')
        // A key stays with its own server: it never follows to another address.
        val same = saved != null && saved.address.substringAfter("://").substringBefore('/') == place.substringAfter("://").substringBefore('/') && saved.address.substringBefore("://") == place.substringBefore("://")
        val draft = VoiceServer(place, value.trim().ifEmpty { saved?.key?.takeIf { same } })
        val list = client.models(draft)
        val hearing = saved?.hearing?.takeIf { it in list.hears() } ?: list.hearing.firstOrNull()
        val speech = saved?.speech?.takeIf { it in list.speaks() } ?: list.speech.firstOrNull()
        val offered = list.voicesFor(speech)
        save(draft.copy(hearing = hearing, speech = speech, voice = saved?.voice?.takeIf { it in offered } ?: offered.firstOrNull()), list)
    }
}

/** Shown where a speech service refuses. */
internal fun speechProblem(e: Exception): String = (e as? SpeechFailure)?.message ?: "That didn't work. Try again."
