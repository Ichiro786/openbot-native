package bot.openbot.nativeapp.ui.common

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.HOST_RETURNS
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.protocol.WakeStage
import bot.openbot.nativeapp.ui.avatar.PlushFace
import bot.openbot.nativeapp.ui.avatar.PlushMascot
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.glass
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
fun rememberHaptic(): (Int) -> Unit {
    val view = LocalView.current
    val enabled = LocalOpenBot.current.haptics
    return remember(view, enabled) { { kind: Int -> if (enabled) view.performHapticFeedback(kind) } }
}

object Haptic {
    const val TAP = HapticFeedbackConstants.VIRTUAL_KEY
    const val CONFIRM = HapticFeedbackConstants.CONFIRM
    const val LONG = HapticFeedbackConstants.LONG_PRESS
    const val REJECT = HapticFeedbackConstants.REJECT
}

@Composable
fun GlassIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Int = 48) {
    val haptic = rememberHaptic()
    Box(
        modifier
            .size(size.dp)
            .glass(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label) { haptic(Haptic.TAP); onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurface)
    }
}

/** A floating glass bar at the top of a screen, blurring what scrolls under it. */
@Composable
fun GlassTopBar(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, subtitle: String? = null, actions: @Composable () -> Unit = {}) {
    Row(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, Modifier.testTag("back"))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        actions()
    }
}

/** The dot beside a place's name: green when live, quiet while asleep or on the way, red when something is wrong. */
@Composable
fun Link.dot(): Color {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        is Link.Online -> Color(0xFF1E9E5A)
        Link.Connecting, is Link.Waking, Link.Syncing -> scheme.tertiary
        Link.Asleep, is Link.Limited -> scheme.outline
        is Link.Offline, Link.Removed, Link.Gone, is Link.SignedOut -> scheme.error
    }
}

/** What the place is doing in a few words, or null when it is live. */
fun Link.words(place: String): String? = when (this) {
    is Link.Online -> null
    Link.Connecting -> "Reconnecting…"
    is Link.Waking -> if (stage == WakeStage.Waking) "Waking workspace…" else "Starting services…"
    Link.Syncing -> "Synchronizing…"
    Link.Asleep -> "$place is asleep"
    is Link.Limited -> "$place was woken too often"
    is Link.Offline -> reason
    Link.Removed -> "This phone was removed from $place"
    is Link.SignedOut -> "Signed out of $place"
    Link.Gone -> "$place was deleted"
}

@Composable
fun ConnectionBanner(link: Link, place: String, onRetry: () -> Unit, onWake: () -> Unit, modifier: Modifier = Modifier) {
    val online = link is Link.Online
    val quick = link is Link.Connecting || link is Link.Syncing
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(online, quick) {
        settled = false
        if (quick) delay(2_500)
        settled = true
    }
    AnimatedVisibility(!online && settled, modifier, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(link) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
        val scheme = MaterialTheme.colorScheme
        val trouble = link is Link.Offline || link is Link.Removed || link is Link.Gone || link is Link.SignedOut
        val ground = if (trouble) scheme.errorContainer else scheme.secondaryContainer
        val ink = if (trouble) scheme.onErrorContainer else scheme.onSecondaryContainer
        Row(
            Modifier
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .fillMaxWidth()
                .background(ground, RoundedCornerShape(28.dp))
                .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp)
                .testTag("connection.banner"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (link) {
                Link.Removed, Link.Gone, is Link.Offline, is Link.SignedOut -> Icon(Icons.Rounded.LinkOff, null, tint = ink)
                Link.Asleep, is Link.Limited -> Icon(Icons.Rounded.Bedtime, null, tint = ink)
                else -> CircularProgressIndicator(Modifier.size(24.dp), color = ink, trackColor = ink.copy(alpha = 0.2f), strokeWidth = 3.dp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(link.words(place).orEmpty(), style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("connection.title"))
                val detail = when (link) {
                    is Link.Offline -> if (link.retryAt == HOST_RETURNS) "Connects by itself when the server is back. Your messages wait here" else if (link.retryAt == 0L) "Retry after checking the server" else ((link.retryAt - now) / 1000).coerceAtLeast(0).let { s -> if (s > 0) "Still linked. Trying again in ${duration(s)}" else "Still linked. Trying again" }
                    Link.Removed -> "Pair again from the computer to keep using it"
                    is Link.SignedOut -> if (link.waiting.isEmpty()) "Sign in again to keep using it" else "${link.waiting.size} unsent ${if (link.waiting.size == 1) "message is" else "messages are"} kept on this phone"
                    Link.Gone -> "Forget it in Settings, or pair a new one"
                    Link.Asleep -> "Wakes when you message. Your chats are here meanwhile"
                    is Link.Limited -> ((link.until - now) / 1000).coerceAtLeast(0).let { s -> if (s > 0) "It can wake again in ${duration(s)}" else "It can wake again now" }
                    is Link.Waking, Link.Syncing, Link.Connecting -> "Messages you send now go when it's ready"
                    is Link.Online -> null
                }
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.85f))
            }
            when (link) {
                is Link.Offline -> {
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError)) { Text("Try now") }
                }
                Link.Asleep -> {
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onWake, modifier = Modifier.testTag("connection.wake")) { Text("Wake now") }
                }
                else -> Unit
            }
        }
    }
}

private fun duration(seconds: Long): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
    else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) { LoadingIndicator() }
}

@Composable
fun Empty(title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Box(modifier, propagateMinConstraints = true) {
        // Use the existing top padding without moving the title or actions.
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.TopCenter) {
            PlushMascot(PlushFace.Idle, Modifier.size(28.dp))
        }
        Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null) { Spacer(Modifier.height(8.dp)); action() }
        }
    }
}

@Composable
internal fun SettingsSkeleton(count: Int) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        .semantics { contentDescription = "Loading" }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(count) {
            Row(Modifier.fillMaxWidth().background(scheme.surfaceContainerLow, RoundedCornerShape(24.dp))
                .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(scheme.surfaceContainerHigh, CircleShape))
                Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.fillMaxWidth(0.6f).height(12.dp).background(scheme.surfaceContainerHigh, CircleShape))
                    Box(Modifier.fillMaxWidth(0.4f).height(8.dp).background(scheme.surfaceContainerHigh, CircleShape))
                }
            }
        }
    }
}

@Composable
fun SettingRow(title: String, subtitle: String? = null, icon: ImageVector? = null, onClick: (() -> Unit)? = null, modifier: Modifier = Modifier,
    badge: Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color>? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit = {}) {
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .let { if (onClick != null) it.pressScale(press).clickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let { it(); Spacer(Modifier.width(16.dp)) }
        if (icon != null) {
            Box(Modifier.size(if (badge == null) 40.dp else 36.dp).background(badge?.first ?: MaterialTheme.colorScheme.secondaryContainer,
                if (badge == null) CircleShape else RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, modifier = if (badge == null) Modifier else Modifier.size(18.dp), tint = badge?.second ?: MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = modifier.semantics { heading() }.padding(start = 20.dp, top = 20.dp, bottom = 6.dp))
}

val contentPadding = PaddingValues(bottom = 24.dp)

private val TIME_FMT = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val DAY_FMT = DateTimeFormatter.ofPattern("EEE")
private val DATE_FMT = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)

fun whenText(at: Long, now: Long = System.currentTimeMillis()): String {
    if (at <= 0) return ""
    val diff = now - at
    if (diff < 60_000) return "now"
    if (diff < 3_600_000) return "${diff / 60_000}m"
    val zone = ZoneId.systemDefault()
    val thenDate = Instant.ofEpochMilli(at).atZone(zone)
    val todayDate = Instant.ofEpochMilli(now).atZone(zone)
    val locale = Locale.getDefault()
    if (thenDate.year == todayDate.year && thenDate.dayOfYear == todayDate.dayOfYear) {
        return TIME_FMT.withLocale(locale).format(thenDate)
    }
    if (diff < 7 * 86_400_000L) return DAY_FMT.withLocale(locale).format(thenDate)
    return DATE_FMT.withLocale(locale).format(thenDate)
}

/** Springs the element down a little while [source] is pressed, and back when released. */
@Composable
fun Modifier.pressScale(source: InteractionSource, pressed: Float = 0.96f): Modifier {
    val down by source.collectIsPressedAsState()
    val still = LocalOpenBot.current.reducedMotion
    val scale = animateFloatAsState(if (down && !still) pressed else 1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium), label = "press")
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}
