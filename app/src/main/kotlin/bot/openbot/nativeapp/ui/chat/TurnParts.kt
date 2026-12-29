package bot.openbot.nativeapp.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.TurnDigest
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.Motion

/** A chevron that turns with the spring the rest of the app uses; still under Reduced Motion. */
@Composable
private fun Chevron(open: Boolean) {
    val still = LocalOpenBot.current.reducedMotion
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.spatial(still), label = "chevron")
    Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp).graphicsLayer { rotationZ = turn }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * The running turn's reasoning, as the engine streams it. Collapsed it shows the latest line; open, the whole
 * stream so far, following the end as it grows.
 */
@Composable
fun ThinkingBlock(text: String, modifier: Modifier = Modifier, preview: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable { mutableStateOf(false) }
    val latest = remember(text) { text.trimEnd().lineSequence().lastOrNull { it.isNotBlank() }?.trim().orEmpty() }
    Column(
        modifier.padding(start = 56.dp, end = 48.dp, top = 2.dp, bottom = 2.dp).fillMaxWidth()
            .clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainerLow)
            .clickable(role = Role.Button) { open = !open }
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("chat.thinking"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Psychology, null, Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text("Thinking", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Chevron(open)
        }
        if (!open && preview && latest.isNotEmpty()) {
            Text(latest, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            val scroll = rememberScrollState()
            LaunchedEffect(text.length) { scroll.scrollTo(scroll.maxValue) }
            Text(
                text.trim(), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(scroll).testTag("chat.thinking.text"),
            )
        }
    }
}

/** What a turn did, under its reply (shared/digest.ts): one line, opening to tools, files, memory and usage. */
@Composable
fun DigestLine(digest: TurnDigest, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable(digest.turnId) { mutableStateOf(false) }
    Column(
        modifier.padding(start = 56.dp, end = 24.dp, top = 2.dp).fillMaxWidth().testTag("chat.digest"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Insights, null, Modifier.size(14.dp), tint = scheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(digest.summary(), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            Spacer(Modifier.width(2.dp))
            Chevron(open)
        }
        AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.surfaceContainerLow).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                @Composable fun line(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                @Composable fun head(text: String) = Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                val timing = listOfNotNull(
                    digest.model,
                    digest.firstReplyMs?.takeIf { it > 0 }?.let { "first words in ${TurnDigest.duration(it)}" },
                    digest.durationMs.takeIf { it > 0 }?.let { "${TurnDigest.duration(it)} in all" },
                )
                if (timing.isNotEmpty()) line(timing.joinToString(" · "))
                val usage = listOfNotNull(
                    digest.input?.let { "%,d in".format(it) },
                    digest.output?.let { "%,d out".format(it) },
                    digest.costUsd?.let { "$%.4f".format(it) },
                )
                if (usage.isNotEmpty()) line("Tokens: " + usage.joinToString(" · "))
                if (digest.tools.isNotEmpty()) {
                    head("Tools")
                    digest.tools.forEach { t ->
                        line("${t.name} ×${t.count}${if (t.failed > 0) " (${t.failed} failed)" else ""}${t.sample?.let { " · $it" }.orEmpty()}")
                    }
                }
                if (digest.files > 0) {
                    head("Files")
                    digest.added.forEach { line("+ $it") }
                    digest.changed.forEach { line("~ $it") }
                    digest.deleted.forEach { line("− $it") }
                }
                if (digest.memory.isNotEmpty()) {
                    head("Memory")
                    digest.memory.forEach { line(it) }
                }
            }
        }
    }
}

/** What of an agent's work the person chose not to see. */
@androidx.compose.runtime.Immutable
internal data class HiddenWork(val thinking: Boolean, val helpers: Boolean, val memory: Boolean)

@Composable
internal fun hiddenWork(): HiddenWork {
    val custom = bot.openbot.nativeapp.ui.theme.LocalCustom.current
    return HiddenWork(custom[bot.openbot.nativeapp.data.Option.Thinking] == "Hide", custom[bot.openbot.nativeapp.data.Option.Subagents] == "Off",
        custom[bot.openbot.nativeapp.data.Option.Memory] == "Off")
}

internal fun List<bot.openbot.nativeapp.protocol.Message>.visible(hidden: HiddenWork) =
    if (!hidden.thinking && !hidden.helpers && !hidden.memory) this else filterNot { row ->
        hidden.thinking && row.tool?.str("kind") in setOf("reasoning", "message") || hidden.helpers && row.card?.str("kind") in setOf("plan", "subagents") ||
            hidden.memory && row.card?.str("kind") == "memory-receipt"
    }
