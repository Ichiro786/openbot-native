package bot.openbot.nativeapp.ui.editors

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.NoticeRules
import bot.openbot.nativeapp.data.NotifyRule
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.platform.DevicePush
import bot.openbot.nativeapp.platform.StayConnected
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val kindLabels = listOf("input" to "Questions", "approval" to "Approvals", "sign-in" to "Sign-ins", "browser" to "Browser help",
    "reply" to "Answers", "failed" to "Failures", "workflow" to "Workflows", "channel" to "Channels", "thread" to "Threads")

internal enum class QuietTime(val label: String) {
    HOUR("1 hour"), EVENING("8 hours"), TOMORROW("Until tomorrow"), ALWAYS("Until I turn it on");

    fun until(now: ZonedDateTime = ZonedDateTime.now()): Long? = when (this) {
        HOUR -> now.plusHours(1)
        EVENING -> now.plusHours(8)
        TOMORROW -> now.toLocalDate().plusDays(1).atTime(LocalTime.of(8, 0)).atZone(now.zone)
        ALWAYS -> null
    }?.toInstant()?.toEpochMilli()
}

internal fun quietText(until: Long?): String {
    if (until == null || until == Long.MAX_VALUE) return "Quiet until you turn it on"
    val at = java.time.Instant.ofEpochMilli(until).atZone(ZoneId.systemDefault())
    val day = if (at.toLocalDate() == LocalDate.now()) "" else at.format(DateTimeFormatter.ofPattern("EEE "))
    return "Quiet until $day" + at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
}

/** Works without a connection: what the phone does is always here, and what the server decides appears once it is online. */
@Composable
internal fun NotificationSettings(workspace: Workspace, peer: IntegrationSession?) {
    val context = LocalContext.current
    val scope = workspace.saved.place.id
    val revision by DevicePush.revision.collectAsStateWithLifecycle()
    val state by workspace.state.collectAsStateWithLifecycle()
    val hosted = peer != null && NOTIFICATION_RULES in peer.offered
    val rules = remember(revision, scope) { DevicePush.rules(context, scope) }
    val work = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var quieting by remember { mutableStateOf(false) }
    var battery by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose {}
    }
    fun save(change: suspend IntegrationSession.() -> kotlinx.serialization.json.JsonObject) {
        val session = peer ?: return
        if (busy) return
        busy = true
        failure = null
        work.launch {
            try { DevicePush.keepRules(context, scope, session.change()) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure = integrationError(e) }
            finally { busy = false }
        }
    }
    LaunchedEffect(peer) { if (hosted) save { noticeRules() } }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp), Arrangement.spacedBy(4.dp)) {
        val on = remember(revision, scope) { DevicePush.enabled(context, scope) }
        toggle("Notifications from this server", on) { DevicePush.toggle(context, scope, "push", it) }
        if (!on) {
            Hint("Nothing from ${workspace.saved.shown} shows on this phone.")
            return@Column
        }
        var stay by remember { mutableStateOf(StayConnected.enabled(context)) }
        SectionLabel("While the app is closed")
        toggle("Stay connected for alerts", stay) {
            stay = it
            StayConnected.set(context, it)
        }
        Hint(when {
            DevicePush.registered(scope) -> "This phone is registered for push notifications, so alerts also arrive without this."
            stay -> "Alerts arrive while the app is closed. Android shows a lasting notice, and an open link uses some battery."
            else -> "Without this, alerts only arrive while OpenBot is still running behind other apps."
        })
        if (stay && !battery) SettingRow("Let OpenBot run in the background", "Battery saving can still delay alerts. Set OpenBot to Unrestricted or Don’t optimize.",
            Icons.Rounded.BatteryAlert, onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            })

        SectionLabel("Sound and preview")
        val preview = remember(revision, scope) { DevicePush.preview(context, scope) }
        toggle("Show the message on the notification", preview && !DevicePush.privacyLock) {
            if (!DevicePush.privacyLock) DevicePush.toggle(context, scope, "preview", it)
        }
        if (DevicePush.privacyLock) Hint("Hidden while the app lock is on.")
        val sound = remember(revision, scope) { DevicePush.sound(context, scope) }
        toggle("Sound", sound) { DevicePush.toggle(context, scope, "sound", it) }
        if (sound) SettingRow("Choose the sound", "Opens this notification in Android’s settings", Icons.Rounded.MusicNote, onClick = {
            context.ensureNoticeChannel()
            runCatching {
                context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, "openbot.messages"))
            }
        })

        SectionLabel("Quiet for a while")
        val quiet = NoticeRules.quietUntil(scope)
        SettingRow(if (quiet == null) "Quiet this server" else quietText(quiet),
            if (quiet == null) "Only questions and approvals still come through" else "Tap to turn notifications on again", Icons.Rounded.NotificationsPaused, onClick = {
                if (quiet == null) quieting = true else { NoticeRules.quiet(scope, null); DevicePush.revision.value++ }
            })

        SectionLabel("Tell me about")
        failure?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.error) }
        if (rules == null) {
            val level = remember(revision, scope) { DevicePush.level(context, scope) }
            ChoiceChips(listOf("all" to "Everything", "needs-me" to "Only when I’m needed"), level) { DevicePush.setLevel(context, scope, it) }
            if (hosted) Hint("Loading this server’s own rules…")
        } else {
            ManyChips(kindLabels, rules.kinds.toSet(), hosted && !busy) { chosen ->
                save { setNoticeDefaults(rules.defaults(noticeKinds.filter { it in chosen })) }
            }
            toggle("Only when I’m away from the computer", rules.onlyWhenAway) {
                if (hosted) save { setNoticeDefaults(rules.defaults(onlyWhenAway = it)) }
            }
            Hint(if (hosted) "The server keeps these for your account, so they hold on every device." else "Reconnect to change what the server tells you about.")
        }

        SectionLabel("Bots and channels")
        val bots = state.bots.filterNot { it.hidden }
        records(bots.map { Triple("agent", it.id, it.name) } + state.rooms.map { Triple("channel", it.id, it.name) }) { (kind, id, name) ->
            val bot = bots.find { it.id == id }
            SettingRow(name, noticeSummary(rules, kind, id), if (bot == null) Icons.Rounded.Groups else null,
                leading = bot?.let { { BotAvatar(it.name, it.body, it.color, 40.dp) } },
                onClick = { editing = kind to id })
        }
    }
    if (quieting) GlassDialog("Quiet ${workspace.saved.shown}", { quieting = false }, DialogAction("Cancel") { quieting = false }) {
        for (time in QuietTime.entries) SettingRow(time.label, onClick = {
            NoticeRules.quiet(scope, time.until() ?: Long.MAX_VALUE)
            DevicePush.revision.value++
            quieting = false
        })
    }
    editing?.let { (kind, id) ->
        val name = state.bots.find { it.id == id }?.name ?: state.rooms.find { it.id == id }?.name ?: "this chat"
        NoticeDialog(name, kind, id, rules?.takeIf { hosted }, { editing = null }) { rule -> save { setNoticeException(rule) } }
    }
}

private fun noticeSummary(rules: NoticeRulesSnapshot?, kind: String, id: String): String {
    NoticeRules.quietUntil(id)?.let { return quietText(it) }
    val own = NoticeRules[id]
    if (own != NotifyRule.All) return own.label + " on this phone"
    val rule = rules?.exception(kind, id) ?: return "Everything"
    if (rule.mutedAt(System.currentTimeMillis())) return quietText(rule.until)
    return rule.level.label
}

/** What one bot or channel may interrupt with. The server's rule holds on every device, and the phone's own only here. */
@Composable
internal fun NoticeDialog(name: String, kind: String, id: String, rules: NoticeRulesSnapshot?, dismiss: () -> Unit, save: (NoticeException) -> Unit) {
    GlassDialog("Notifications from $name", dismiss, DialogAction("Done", onClick = dismiss), scrollBody = true) {
        val quiet = NoticeRules.quietUntil(id)
        if (rules != null) {
            val rule = rules.exception(kind, id)
            val muted = rule.mutedAt(System.currentTimeMillis())
            ChoiceChips((NoticeLevel.entries - NoticeLevel.CUSTOM).map { it to it.label }, rule.level) { save(rule.copy(level = it)) }
            if (rule.level == NoticeLevel.CUSTOM) Hint("Now: " + kindLabels.filter { it.first in rule.kinds }.joinToString { it.second })
            SectionLabel("Mute on every device")
            if (muted) SettingRow(quietText(rule.until), "Tap to unmute", Icons.Rounded.NotificationsOff, onClick = { save(rule.copy(muted = false, until = null)) })
            else ChoiceChips(QuietTime.entries.map { it to it.label }, null) { save(rule.copy(muted = true, until = it.until())) }
        }
        SectionLabel(if (rules == null) "On this phone" else "Only on this phone")
        ChoiceChips(NotifyRule.entries.map { it to it.label }, NoticeRules[id]) { NoticeRules.set(id, it); DevicePush.revision.value++ }
        if (quiet != null) SettingRow(quietText(quiet), "Tap to turn on again", Icons.Rounded.NotificationsPaused, onClick = {
            NoticeRules.quiet(id, null); DevicePush.revision.value++
        }) else if (rules == null) ChoiceChips(QuietTime.entries.map { it to it.label }, null) {
            NoticeRules.quiet(id, it.until() ?: Long.MAX_VALUE); DevicePush.revision.value++
        }
        Hint("Questions and approvals still come through a timed mute.")
    }
}

private fun Context.ensureNoticeChannel() = getSystemService(NotificationManager::class.java).createNotificationChannel(
    android.app.NotificationChannel("openbot.messages", getString(bot.openbot.nativeapp.R.string.platform_notifications), NotificationManager.IMPORTANCE_DEFAULT))
