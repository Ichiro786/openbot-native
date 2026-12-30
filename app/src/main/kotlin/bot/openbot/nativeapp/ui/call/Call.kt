package bot.openbot.nativeapp.ui.call

import bot.openbot.nativeapp.ui.common.CredentialDialog
import bot.openbot.nativeapp.data.keyError
import bot.openbot.nativeapp.ui.theme.tint
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.CallUi
import bot.openbot.nativeapp.data.HostVoiceCall
import bot.openbot.nativeapp.data.LiveCall
import bot.openbot.nativeapp.data.VoiceCall
import bot.openbot.nativeapp.data.CallService
import bot.openbot.nativeapp.data.VoiceCallConfig
import bot.openbot.nativeapp.protocol.GeminiLive
import bot.openbot.nativeapp.protocol.LiveCallInfo
import bot.openbot.nativeapp.protocol.currentLiveCall
import bot.openbot.nativeapp.protocol.endLiveCall
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.avatar.Mood
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.settings.SpeechSettings
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.glass
import io.github.ichiro786.openbotnative.data.openbot.can
import io.github.ichiro786.openbotnative.data.openbot.LIVE_VOICE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

// The navigation entry survives activity recreation and is cleared on a committed pop.
private class CallSession : androidx.lifecycle.ViewModel() {
    var call by mutableStateOf<LiveCall?>(null)
    var refused by mutableStateOf(false)
    override fun onCleared() { call?.end() }
}

/**
 * A live voice call with a bot, through the server's own voice service or with a Gemini key kept on this phone. The bot's
 * mascot is the caller's picture and listens, thinks and speaks with the call. Without either, the screen says how to set calls up and
 * offers dictation instead; a call running on the workspace (from the desktop) can be seen and ended either way.
 */
@Composable
fun LiveCallScreen(model: AppModel, botId: String, onBack: () -> Unit, openSetup: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return Loading(Modifier.fillMaxSize())
    val state by ws.state.collectAsStateWithLifecycle()
    val config by model.voiceCall.collectAsStateWithLifecycle()
    val speech by model.speech.collectAsStateWithLifecycle()
    val peer by ws.integrations.collectAsStateWithLifecycle()
    val offered = ws.isOpenBot && peer?.can(LIVE_VOICE) == true
    val byServer = offered && (speech.hostCalls ?: (config == null))
    val ready = byServer || config != null
    val scope = rememberCoroutineScope()
    val bot = state.bots.firstOrNull { it.id == botId } ?: return Loading(Modifier.fillMaxSize())
    val context = LocalContext.current
    val session = androidx.lifecycle.viewmodel.compose.viewModel<CallSession> { CallSession() }
    val activity = androidx.activity.compose.LocalActivity.current
    DisposableEffect(ws, bot.threadId) {
        val leave = if (ws.isOpenBot) ws.viewChat(bot.threadId) else null
        onDispose { leave?.invoke() }
    }
    DisposableEffect(session, activity, ws) {
        onDispose {
            if (activity?.isChangingConfigurations != true) session.call?.end("Call ended when you left the call screen")
        }
    }
    fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    fun begin() {
        if (!ready) return
        if (!granted(Manifest.permission.RECORD_AUDIO)) {
            session.refused = true
            return
        }
        if (session.call?.ui?.value?.phase?.let { it != CallUi.Phase.Ended } == true) return
        val server = peer.takeIf { byServer }
        val gemini = config
        val call: LiveCall = if (server != null) HostVoiceCall(context.applicationContext, server, bot.id, speech.callVoice) { words ->
            // They were said, but the agent never got them, so they wait in the chat to be sent.
            model.viewModelScope.launch { model.composer(ws.saved.place.id, bot.id, null, bot.threadId).insert(words) }
        } else VoiceCall(context.applicationContext, ws, bot.id, bot.name, gemini ?: return)
        session.call = call
        CallService.begin(context, call)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { begin() }
    fun startCall() {
        if (!ready) return
        session.refused = false
        val missing = buildList {
            if (!granted(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (android.os.Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (missing.isEmpty()) begin() else permission.launch(missing.toTypedArray())
    }
    LaunchedEffect(ready) { if (ready && session.call == null && !session.refused) startCall() }
    val active = session.call
    val ui by (active?.ui ?: remember { kotlinx.coroutines.flow.MutableStateFlow(CallUi(phase = CallUi.Phase.Ended)) }).collectAsStateWithLifecycle()

    val view = LocalView.current
    if (active != null && ui.phase != CallUi.Phase.Ended) DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("live.call"), horizontalAlignment = Alignment.CenterHorizontally) {
        GlassTopBar("Voice call", { active?.end(); onBack() }, subtitle = bot.name)
        WorkspaceCall(model, botName = bot.name)
        Spacer(Modifier.weight(1f))
        val mood = when {
            active == null -> Mood.Idle
            ui.phase == CallUi.Phase.Listening -> Mood.Listening
            ui.phase == CallUi.Phase.Thinking -> Mood.Thinking
            ui.phase == CallUi.Phase.Speaking -> Mood.Working
            ui.phase == CallUi.Phase.Ended && ui.ended != null -> Mood.Error
            else -> Mood.Idle
        }
        // The caller's picture breathes with the reply's loudness, read each frame in the draw phase only.
        val pulse = remember { mutableFloatStateOf(0f) }
        val still = LocalOpenBot.current.reducedMotion
        val ended = ui.phase == CallUi.Phase.Ended
        LaunchedEffect(active, still, ended) {
            pulse.floatValue = 0f
            if (active != null && !still && !ended) while (true) withFrameMillis { pulse.floatValue += (maxOf(active.outLevel, active.micLevel * 0.5f) - pulse.floatValue) * 0.25f }
        }
        BotAvatar(
            bot.name, bot.body, bot.tint, 168.dp, mood = mood,
            modifier = Modifier.graphicsLayer { val s = 1f + 0.08f * pulse.floatValue; scaleX = s; scaleY = s }.testTag("call.avatar"),
        )
        Spacer(Modifier.height(20.dp))
        Text(bot.name, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        val status = when {
            !ready -> "Voice calls aren't set up on this phone"
            session.refused -> "Calls need the microphone"
            active == null -> "Ready"
            else -> when (ui.phase) {
                CallUi.Phase.Connecting -> "Connecting…"
                CallUi.Phase.Listening -> if (ui.muted) "Muted" else "Listening"
                CallUi.Phase.Thinking -> if (byServer) "Thinking…" else "Asking ${bot.name}…"
                CallUi.Phase.Speaking -> "Speaking"
                CallUi.Phase.Ended -> ui.ended ?: "Call ended"
            }
        }
        val statusText: @Composable (String) -> Unit = { text ->
            Text(
                text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                color = if (ui.ended != null || session.refused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 32.dp).semantics { if (ended || session.refused) liveRegion = LiveRegionMode.Polite }.testTag("call.status"),
            )
        }
        if (still) statusText(status)
        else AnimatedContent(status, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "callStatus") { statusText(it) }
        if (active != null && ui.phase != CallUi.Phase.Ended) {
            Text("Calls continue in the background. End here or from the call notification if enabled.",
                style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.padding(12.dp))
            Waveform(active, BotColors.of(bot.tint), Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 48.dp))
            Spacer(Modifier.height(16.dp))
            val line = ui.asking?.let { "“$it”" } ?: ui.said.ifBlank { ui.heard }
            Text(
                line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp).heightIn(min = 64.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        when {
            !ready -> NotSetUp(openSetup, onBack)
            active == null || ui.phase == CallUi.Phase.Ended -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (offered && config != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(true to "Server's voice", false to "Gemini").forEach { (server, label) ->
                        FilterChip(byServer == server, { scope.launch { model.saveSpeech { it.copy(hostCalls = server) } } }, { Text(label) }, Modifier.testTag("call.by.$server"))
                    }
                }
                Button(onClick = ::startCall, shape = CircleShape, modifier = Modifier.size(72.dp).testTag("call.start")) { Icon(Icons.Rounded.Hearing, "Call ${bot.name}") }
                TextButton(openSetup) { Text("Voice settings") }
            }
            else -> CallControls(ui, active::setMuted, active::setSpeaker) { active.end(); onBack() }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
internal fun CallControls(ui: CallUi, mute: (Boolean) -> Unit, speaker: (Boolean) -> Unit, end: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconToggleButton(ui.muted, mute, Modifier.size(60.dp).testTag("call.mute")) {
            Icon(if (ui.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, "Mute")
        }
        Button(
            onClick = end,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            shape = CircleShape, modifier = Modifier.size(76.dp).testTag("call.end"),
        ) { Icon(Icons.Rounded.CallEnd, "End call") }
        FilledTonalIconToggleButton(ui.speaker, speaker, Modifier.size(60.dp).testTag("call.speaker")) {
            Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Speaker")
        }
    }
}

/** Mirrored bars from the live levels: the reply's when it speaks, the person's otherwise. Draw phase only. */
@Composable
private fun Waveform(call: LiveCall, tint: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    val bars = remember { FloatArray(24) }
    val tick = remember { mutableFloatStateOf(0f) }
    val still = LocalOpenBot.current.reducedMotion
    LaunchedEffect(call, still) {
        if (still) return@LaunchedEffect
        while (true) withFrameMillis { ms ->
            val level = maxOf(call.outLevel, call.micLevel)
            for (i in bars.indices) {
                val wobble = 0.55f + 0.45f * kotlin.math.sin(ms / 140f + i * 0.9f)
                bars[i] += (level * wobble - bars[i]) * 0.35f
            }
            tick.floatValue = ms.toFloat()
        }
    }
    val muted = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.testTag("call.wave")) {
        tick.floatValue
        val gap = size.width / bars.size
        val w = gap * 0.5f
        bars.forEachIndexed { i, v ->
            val h = (size.height * (0.08f + 0.92f * v)).coerceAtMost(size.height)
            drawRoundRect(
                if (v > 0.04f) tint else muted,
                Offset(i * gap + (gap - w) / 2, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2),
            )
        }
    }
}

@Composable
private fun NotSetUp(openSetup: () -> Unit, onBack: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 32.dp)) {
        Text(
            "Add your Gemini API key to talk with your bots by voice. The bot still does the work; Gemini is its voice.",
            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = openSetup, modifier = Modifier.testTag("call.setup")) { Icon(Icons.Rounded.Key, null); Spacer(Modifier.size(8.dp)); Text("Set up voice calls") }
        TextButton(onClick = onBack, modifier = Modifier.testTag("call.dictate")) { Text("Use dictation instead") }
    }
}

/** A call the workspace itself runs (started from the desktop), which this phone can see and end. */
@Composable
private fun WorkspaceCall(model: AppModel, botName: String) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val client = workspace?.client ?: return
    var running by remember { mutableStateOf<LiveCallInfo?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(client) { running = runCatching { client.currentLiveCall() }.getOrNull() }
    val call = running ?: return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).glass(RoundedCornerShape(20.dp), elevated = false)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp).testTag("call.workspace"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "A call with ${call.botName.ifBlank { botName }} is running on the workspace", style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        TextButton(onClick = {
            scope.launch {
                try { client.endLiveCall(call.callId); running = null } catch (e: CancellationException) { throw e } catch (_: Exception) { running = runCatching { client.currentLiveCall() }.getOrNull() }
            }
        }) { Text("End it") }
    }
}

/**
 * Settings → Voice: who reads aloud, takes dictation and speaks on calls, then the person's Gemini API key (sealed in this phone's vault, sent only to Gemini), checked by
 * listing the Live models it may use, then the model and voice.
 */
@Composable
fun VoiceCallSettingsScreen(model: AppModel, onBack: () -> Unit) {
    val saved by model.voiceCall.collectAsStateWithLifecycle()
    var entering by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var key by remember(saved) { mutableStateOf(saved?.geminiKey.orEmpty()) }
    var models by remember { mutableStateOf<List<String>?>(null) }
    var chosen by remember(saved) { mutableStateOf(saved?.model) }
    var voice by remember(saved) { mutableStateOf(saved?.voice) }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val http = remember { OkHttpClient.Builder().addInterceptor(bot.openbot.nativeapp.protocol.LocalCleartext).followRedirects(false).build() }
    fun check() {
        checking = true; problem = null
        scope.launch {
            try {
                val found = GeminiLive.liveModels(http, key.trim())
                models = found
                if (found.isEmpty()) problem = "This key works, but no model it can use supports live audio."
                else if (chosen !in found) chosen = found.first()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                models = null
                problem = "Could not check this key. Check your connection and try again."
            } finally { checking = false }
        }
    }
    LaunchedEffect(saved?.geminiKey) { if (saved != null && models == null) check() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("voice.settings")) {
        GlassTopBar("Voice", onBack)
        SpeechSettings(model)
        SectionLabel("Calls with your own Gemini key")
        Text(
            "These calls use Gemini Live with your own API key as the voice, and your bot as the brain: what you ask goes to the bot, " +
                "and its answer is spoken back and kept in the chat. The key is sealed on this phone and sent only to Google. " +
                "Create one at aistudio.google.com.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        FilledTonalButton(onClick = { entering = true }, enabled = !saving && !checking, modifier = Modifier.padding(horizontal = 20.dp)) {
            Text(if (key.isEmpty()) "Add Gemini API key" else "Replace Gemini API key")
        }
        if (entering) CredentialDialog("Gemini Live", "Gemini API key", "voice.key",
            onDismiss = { entering = false }, action = "Check", validate = ::keyError,
            before = { Text("Check the key with Google, then choose a model and save.") },
        ) { value ->
            val found = GeminiLive.liveModels(http, value.trim())
            check(found.isNotEmpty())
            key = value.trim()
            models = found
            if (chosen !in found) chosen = found.first()
            problem = null
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = ::check, enabled = key.isNotBlank() && !checking && !saving, modifier = Modifier.testTag("voice.check")) { Text("Check key") }
            if (checking) LoadingIndicator(Modifier.padding(start = 12.dp).size(28.dp))
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp).testTag("voice.problem")) }
        models?.takeIf { it.isNotEmpty() }?.let { list ->
            SectionLabel("Live model")
            list.forEach { name ->
                SettingRow(name, null, onClick = { chosen = name }, modifier = Modifier.testTag("voice.model.$name")) {
                    if (name == chosen) Icon(Icons.Rounded.Check, "Chosen", tint = MaterialTheme.colorScheme.primary)
                }
            }
            SectionLabel("Voice")
            (listOf<String?>(null) + GeminiLive.voices).forEach { name ->
                SettingRow(name ?: "Model's default", null, onClick = { voice = name }) {
                    if (name == voice) Icon(Icons.Rounded.Check, "Chosen", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = {
                    val config = VoiceCallConfig(key.trim(), checkNotNull(chosen), voice)
                    saving = true
                    scope.launch {
                        try {
                            if (model.saveVoiceCall(config)) { key = ""; onBack() }
                            else problem = "Could not save this key on the phone."
                        } finally { saving = false }
                    }
                },
                enabled = !saving && !checking && key.isNotBlank() && chosen != null && models?.contains(chosen) == true,
                modifier = Modifier.testTag("voice.save"),
            ) { Text(if (saving) "Saving…" else "Save") }
            if (saved != null) TextButton(enabled = !checking && !saving, onClick = {
                saving = true
                scope.launch {
                    try {
                        if (model.saveVoiceCall(null)) { key = ""; models = null; chosen = null }
                        else problem = "Could not remove this key."
                    } finally { saving = false }
                }
            }, modifier = Modifier.testTag("voice.remove")) {
                Text("Remove key", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
