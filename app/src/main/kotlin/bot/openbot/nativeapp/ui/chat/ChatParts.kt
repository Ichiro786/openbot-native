package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.ui.theme.tint
import bot.openbot.nativeapp.ui.avatar.Mood
import androidx.compose.runtime.derivedStateOf
import bot.openbot.nativeapp.ui.theme.motion
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import bot.openbot.nativeapp.ui.avatar.RoomAvatar
import bot.openbot.nativeapp.ui.common.MenuAction
import bot.openbot.nativeapp.ui.common.TeamFace
import bot.openbot.nativeapp.ui.common.GlassDropdown
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.ui.theme.Surface
import bot.openbot.nativeapp.ui.theme.glass
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.mix
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.animation.Crossfade
import androidx.compose.material3.CircularProgressIndicator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import bot.openbot.nativeapp.data.PcmPlayer
import bot.openbot.nativeapp.data.ReadWith
import bot.openbot.nativeapp.data.SpeechClient
import bot.openbot.nativeapp.data.SpeechConfig
import bot.openbot.nativeapp.data.spokenText
import bot.openbot.nativeapp.ui.settings.speechProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.bool
import bot.openbot.nativeapp.protocol.long
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.home.mood
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

fun sessionLabel(at: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
    return when (day) {
        today -> "Today $time"
        today.minusDays(1) -> "Yesterday $time"
        else -> "${day.format(if (day.year == today.year) DateTimeFormatter.ofPattern("EEE d MMM") else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))} $time"
    }
}

@Composable
fun SessionLabel(at: Long) {
    Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        Text(sessionLabel(at), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun stepName(message: Message): String =
    message.tool?.str("spoken") ?: message.tool?.str("summary") ?: message.tool?.str("name") ?: "Used a tool"

@Composable
fun StepsChip(steps: List<Message>, running: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable(steps.first().id) { mutableStateOf(false) }
    val m = motion
    val turn by animateFloatAsState(if (open) 180f else 0f, m.spatialFast(), label = "steps")
    val failed = steps.count { it.tool?.bool("ok") == false }
    val stopped = steps.any { it.tool?.str("status") == "stopped" }
    val end = if (steps.first().id.startsWith("trace:")) {
        if (steps.all { it.tool?.long("endedAt") != null }) steps.maxOf { it.tool!!.long("endedAt")!! } else null
    } else steps.last().at.takeIf { steps.size > 1 }
    val seconds = end?.let { (it - steps.first().at) / 1000 }?.takeIf { it > 0 }
    val title = if (steps.size == 1) stepName(steps.first()) else "${steps.size} steps · ${stepName(steps.last())}"
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            Modifier.widthIn(max = 360.dp).clip(CircleShape).background(scheme.surfaceContainerHigh)
                .clickable(role = Role.Button, onClickLabel = if (open) "Hide steps" else "Show steps") { open = !open }
                .padding(start = 10.dp, end = 10.dp, top = 7.dp, bottom = 7.dp).testTag("tool"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Crossfade(running, label = "steps") { busy ->
                if (busy) CircularProgressIndicator(Modifier.size(18.dp).padding(1.dp).testTag("tool.running"), strokeWidth = 2.dp, trackColor = scheme.outlineVariant)
                else Icon(
                    when {
                        failed > 0 -> Icons.Rounded.ErrorOutline
                        stopped -> Icons.Rounded.Cancel
                        else -> Icons.Rounded.CheckCircle
                    }, null, Modifier.size(18.dp),
                    tint = when {
                        failed > 0 -> scheme.error
                        stopped -> scheme.onSurfaceVariant
                        else -> scheme.primary
                    },
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (seconds != null) {
                Spacer(Modifier.width(8.dp))
                Text("$seconds s", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            }
            Icon(Icons.Rounded.ExpandMore, null, Modifier.padding(start = 4.dp).size(18.dp).rotate(turn), tint = scheme.onSurfaceVariant)
        }
        AnimatedVisibility(
            open,
            enter = expandVertically(m.size, expandFrom = Alignment.Top) + fadeIn(m.effects()),
            exit = shrinkVertically(m.sizeFast, shrinkTowards = Alignment.Top) + fadeOut(m.effectsFast()),
        ) {
            Column(Modifier.padding(start = 8.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                steps.forEach { ToolLine(it) }
            }
        }
    }
}

/**
 * Reads one message at a time, with the phone's voice or the speech service that was chosen; [speaking] is the id being
 * read. When a service fails, the phone's voice takes over and [onProblem] says why.
 */
@Stable
class Reader internal constructor(private val appContext: android.content.Context, private val speech: () -> SpeechConfig = { SpeechConfig() }, private val speed: () -> Float = { 1f }, private val onProblem: (String) -> Unit = {}) {
    private val scope = kotlinx.coroutines.MainScope()
    private var service: kotlinx.coroutines.Job? = null
    var speaking by mutableStateOf<String?>(null)
        private set
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: Message? = null

    private fun ensureTts(): TextToSpeech {
        tts?.let { return it }
        var created: TextToSpeech? = null
        val engine = TextToSpeech(appContext) { status ->
            val current = created ?: return@TextToSpeech
            if (tts !== current) return@TextToSpeech
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                val queued = pending
                pending = null
                if (queued != null && speaking == queued.id) speakNow(current, queued)
            } else {
                ready = false
                if (speaking == pending?.id) speaking = null
                pending = null
                tts = null
                current.shutdown()
            }
        }
        created = engine
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { finished(utteranceId) }
            @Deprecated("Required by the abstract class on API 21+")
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onError(utteranceId: String?) { finished(utteranceId) }
        })
        tts = engine
        return engine
    }

    private fun speakNow(engine: TextToSpeech, message: Message) {
        engine.setSpeechRate(speed())
        engine.speak(spokenText(splitAttachments(message.text).text).take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, message.id)
    }

    fun toggle(message: Message) {
        if (speaking == message.id) {
            pending = null
            tts?.stop()
            service?.cancel()
            speaking = null
            return
        }
        pending = null
        tts?.stop()
        service?.cancel()
        speaking = message.id
        val config = speech()
        if (config.reader() == ReadWith.Phone) byPhone(message) else service = scope.launch {
            try {
                PcmPlayer().use { player ->
                    player.speed = speed()
                    SpeechClient().speak(config, spokenText(splitAttachments(message.text).text), player::play)
                    player.finish()
                }
                finished(message.id)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                onProblem("${speechProblem(e)} Reading with this phone's voice instead.")
                if (speaking == message.id) byPhone(message)
            }
        }
    }

    private fun byPhone(message: Message) {
        val engine = ensureTts()
        if (ready) speakNow(engine, message) else pending = message
    }

    internal fun finished(id: String?) {
        if (speaking == id) speaking = null
    }

    internal fun shutdown() {
        pending = null
        ready = false
        speaking = null
        scope.cancel()
        tts?.shutdown()
        tts = null
    }
}

@Composable
internal fun rememberReader(speech: SpeechConfig = SpeechConfig(), speed: Float = 1f, onProblem: (String) -> Unit = {}): Reader {
    val context = LocalContext.current.applicationContext
    val config by rememberUpdatedState(speech)
    val rate by rememberUpdatedState(speed)
    val report by rememberUpdatedState(onProblem)
    val reader = remember(context) { Reader(context, { config }, { rate }, { report(it) }) }
    DisposableEffect(reader) { onDispose { reader.shutdown() } }
    return reader
}

@Composable
fun ReplyActions(message: Message, reader: Reader, onCopy: () -> Unit, onShare: () -> Unit, onMore: () -> Unit) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    val reading = reader.speaking == message.id
    Row(Modifier.padding(start = 8.dp, top = 2.dp).testTag("reply.actions")) {
        IconButton(onClick = onCopy) { Icon(Icons.Rounded.ContentCopy, "Copy reply", Modifier.size(20.dp), tint = tint) }
        IconButton(onClick = { reader.toggle(message) }) {
            Icon(if (reading) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp, if (reading) "Stop reading" else "Read aloud", Modifier.size(20.dp), tint = tint)
        }
        IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, "Share reply", Modifier.size(20.dp), tint = tint) }
        IconButton(onClick = onMore) { Icon(Icons.Rounded.MoreHoriz, "More actions", Modifier.size(20.dp), tint = tint) }
    }
}

/** The chat's top bar: back, who you're talking to, the current conversation (tap to switch), and more. Its ground follows [preset]. */
@Composable
fun ChatBar(
    preset: Preset,
    state: WorkspaceState,
    bot: Bot?,
    roomName: String?,
    members: List<Bot>,
    onBack: () -> Unit,
    openProfile: () -> Unit,
    room: bot.openbot.nativeapp.protocol.Room? = null,
    openTasks: () -> Unit,
    newTask: () -> Unit,
    openComputer: (() -> Unit)? = null,
    shareChat: (() -> Unit)? = null,
    scrolledUnder: () -> Boolean = { false },
    listening: () -> Boolean = { false },
    activeSpeakers: List<Bot> = emptyList(),
    roomWorking: Boolean = false,
    openBot: Boolean = false,
    more: List<MenuAction> = emptyList(),
) {
    val scheme = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val ground = when (preset) {
        Preset.Amoled -> Modifier.glass(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp), elevated = false, surface = Surface.Header, style = preset)
        Preset.Tonal -> Modifier.glass(RectangleShape, elevated = false, surface = Surface.Header, style = preset)
        Preset.Ink -> Modifier.glass(RectangleShape, elevated = false, surface = Surface.Header, style = preset).hairlineWhen(scrolledUnder, scheme.outlineVariant)
    }
    Row(
        Modifier.fillMaxWidth().then(ground).statusBarsPadding()
            .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = if (preset == Preset.Tonal) 16.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("back")) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        if (bot != null) Box(
            Modifier.clip(if (openBot) RoundedCornerShape(12.dp) else CircleShape).clickable(role = Role.Button, onClickLabel = "Open profile", onClick = openProfile).testTag("chat.header"),
        ) { RoundFace(bot, state, listening, openBot) }
        else Box(Modifier.clip(RoundedCornerShape(15.dp)).clickable(role = Role.Button, onClickLabel = "Room settings", onClick = openProfile).testTag("chat.header")) {
            RoomAvatar(members, 44.dp, room = room)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                bot?.name ?: roomName ?: "Room", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = if (bot != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open profile", onClick = openProfile) else Modifier,
            )
            if (bot != null) Row(
                Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Conversations", onClick = openTasks).padding(end = 4.dp).testTag("chat.tasks"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (openBot) "Threads" else bot.task?.title?.takeIf { it.isNotBlank() } ?: "New conversation", style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
            } else if (activeSpeakers.isNotEmpty() || roomWorking) {
                val description = when (activeSpeakers.size) {
                    0 -> "Room is replying"
                    1 -> "${activeSpeakers.single().name} is replying"
                    else -> activeSpeakers.joinToString { it.name } + " are replying"
                }
                Row(
                    Modifier.testTag("room.live").semantics { contentDescription = description }
                        .clickable(role = Role.Button, onClickLabel = "Room settings", onClick = openProfile),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    activeSpeakers.take(3).forEach { speaker ->
                        Box(Modifier.testTag("room.speaker.${speaker.id}")) {
                            BotAvatar(speaker.name, speaker.body, speaker.tint, 20.dp)
                        }
                    }
                    if (activeSpeakers.size > 3) Text("+${activeSpeakers.size - 3}", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.width(6.dp))
                    TypingDots(scheme.onSurfaceVariant, dot = 5)
                }
            } else Text(
                if (members.size == 1) "1 bot" else "${members.size} bots", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
                modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Room settings", onClick = openProfile),
            )
        }
        if (bot != null && openComputer != null) Box(contentAlignment = Alignment.Center) {
            val live = bot.busy
            IconButton(onClick = openComputer, modifier = Modifier.testTag("chat.computer")) {
                Icon(Icons.Rounded.Monitor, if (openBot) "Browser" else if (live) "Computer, live" else "Computer")
            }
            if (live) Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp).size(8.dp).background(Color(0xFF34C759), CircleShape))
        }
        if (bot == null && more.isNotEmpty()) Box {
            androidx.compose.material3.FilledTonalIconButton(onClick = { menu = true }, modifier = Modifier.testTag("chat.more")) { Icon(Icons.Rounded.MoreVert, "Channel options") }
            GlassDropdown(menu, { menu = false }, tag = "chat.menu") { more + MenuAction("Channel settings", Icons.Rounded.Settings, "chat.menu.room") { openProfile() } }
        }
        if (bot != null) Box {
            if (openBot) androidx.compose.material3.FilledTonalIconButton(
                onClick = { menu = true }, modifier = Modifier.testTag("chat.more")
            ) { Icon(Icons.Rounded.MoreVert, "Bot commands") }
            else IconButton(onClick = { menu = true }, modifier = Modifier.testTag("chat.more")) { Icon(Icons.Rounded.MoreVert, "More") }
            GlassDropdown(menu, { menu = false }, tag = "chat.menu") {
                listOfNotNull(
                    if (openBot) null else MenuAction("New conversation", Icons.Rounded.Add, "chat.new") { newTask() },
                    MenuAction(if (openBot) "Threads" else "Conversations", Icons.Rounded.Forum, "chat.menu.tasks") { openTasks() },
                    MenuAction("Bot profile", Icons.Rounded.Person, "chat.menu.profile") { openProfile() },
                    openComputer?.let { MenuAction(if (openBot) "Browser" else "Watch its computer", Icons.Rounded.Monitor, "chat.menu.computer") { it() } },
                    shareChat?.let { MenuAction("Share this conversation", Icons.Rounded.Share, "chat.menu.share") { it() } },
                ) + more
            }
        }
    }
}

@Composable
private fun RoundFace(bot: Bot, state: WorkspaceState, listening: () -> Boolean, morph: Boolean) {
    val tint = BotColors.of(bot.tint)
    val ground = if (LocalOpenBot.current.dark) mix(tint, MaterialTheme.colorScheme.surface, 0.28f) else mix(tint, Color.White, 0.16f)
    val typing by remember(listening) { derivedStateOf(listening) }
    val radius by animateFloatAsState(if (morph && (typing || bot.busy)) 12f else 22f,
        motion.spatialFast(), label = "Bot header")
    Box(Modifier.size(44.dp).background(ground, RoundedCornerShape(radius.coerceIn(0f, 22f).dp)), contentAlignment = Alignment.Center) {
        val mood = bot.mood(state).let { if (it == Mood.Idle && typing) Mood.Listening else it }
        TeamFace(bot, Modifier.size(44.dp)) { PixelSprite(bot.body, tint, Modifier.size(26.dp), mood, smooth = true, identity = bot.id, followTouch = true) }
    }
}

/** A one-pixel line along the bottom edge that fades in while [show] is true. */
@Composable
private fun Modifier.hairlineWhen(show: () -> Boolean, color: Color): Modifier {
    val alpha by animateFloatAsState(if (show()) 1f else 0f, tween(220), label = "hairline")
    return drawWithContent {
        drawContent()
        if (alpha > 0f) drawLine(color.copy(alpha = color.alpha * alpha), Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
    }
}
