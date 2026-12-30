package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.editors.moment
import io.github.ichiro786.openbotnative.data.openbot.can
import io.github.ichiro786.openbotnative.data.openbot.keepSkill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToInt

/** Opens a page of the server's dashboard. The screen that holds the chat provides it. */
internal val LocalDashboardPage = compositionLocalOf<(String) -> Unit> { {} }

/** What the server says about itself in a chat: a notice, a plan's usage, a dashboard page, or a skill it could keep. */
@Composable
internal fun EventCard(card: JsonObject, id: String, workspace: Workspace, agent: String?, thread: String) = when (card.str("kind")) {
    "dashboard-page" -> PageEvent(card)
    "skill-suggestion" -> SkillAsk(card, id, workspace, agent, thread)
    "usage" -> UsageCard(card)
    else -> Notice(card)
}

@Composable
private fun Notice(card: JsonObject) {
    val problem = card["problem"] == JsonPrimitive(true)
    val tint = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).testTag("chat.notice"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(when (card.str("icon")) {
            "skill" -> Icons.Rounded.Extension
            "routine" -> Icons.Rounded.Schedule
            "widget" -> Icons.Rounded.Widgets
            "site" -> Icons.Rounded.Language
            "reset" -> Icons.Rounded.CleaningServices
            else -> if (problem) Icons.Rounded.ErrorOutline else Icons.Rounded.Info
        }, null, Modifier.size(16.dp), tint)
        Text(card.str("text").orEmpty(), color = tint, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun EventSurface(tag: String, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) = Surface(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).testTag(tag),
    shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh, content = content)

@Composable
private fun PageEvent(card: JsonObject) {
    val open = LocalDashboardPage.current
    val page = card.str("pageId") ?: return
    EventSurface("chat.dashboardPage", { open(page) }) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(Icons.Rounded.Dashboard, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(card.str("title").orEmpty(), style = MaterialTheme.typography.titleMedium)
                Text(when (card.str("action")) { "created" -> "New dashboard page"; "updated" -> "Updated on the dashboard"; else -> "On the dashboard" }, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Text("Open", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun UsageCard(card: JsonObject) = EventSurface("chat.usage") {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
        Text("Plan limits", style = MaterialTheme.typography.titleMedium)
        (card["rows"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.forEach { row ->
            val used = (row["used"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(row.str("label").orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("${used.roundToInt()}% used", style = MaterialTheme.typography.bodyMedium)
                }
                LinearProgressIndicator({ (used / 100).toFloat() }, Modifier.fillMaxWidth(), color = if (used >= 90) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                // The host counts in seconds.
                (row["resets"] as? JsonPrimitive)?.longOrNull?.let { Text("Starts again ${moment(if (it < 100_000_000_000) it * 1000 else it)}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun SkillAsk(card: JsonObject, id: String, workspace: Workspace, agent: String?, thread: String) {
    val session by workspace.integrations.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val creates = card.str("action") == "create"
    var skipped by rememberSaveable(id) { mutableStateOf(false) }
    var done by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var busy by remember(id) { mutableStateOf(false) }
    val saved = card["saved"] == JsonPrimitive(true) || done == "saved"
    EventSurface("chat.skillSuggestion") {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                Text(card.str("name").orEmpty(), style = MaterialTheme.typography.titleMedium)
            }
            if (!skipped) Text(card.str("question").orEmpty(), style = MaterialTheme.typography.bodyMedium)
            when {
                saved -> Text(if (creates) "Saved as a skill" else "Skill updated", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                done == "asked" -> Text("Asked the agent to save it", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                skipped -> TextButton({ skipped = false }) { Text("Skipped. Show again") }
                else -> {
                    if (done != null) Text(done.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({
                            val peer = session ?: return@Button
                            busy = true
                            scope.launch {
                                try {
                                    // The server can say that it needs the agent for this, and then the answer goes into the chat.
                                    done = if (peer.keepSkill(agent!!, id)) "saved" else { workspace.send(agent, null, thread, if (creates) "Yes, save that as a skill." else "Yes, update the skill."); "asked" }
                                } catch (e: CancellationException) { throw e } catch (_: Exception) { done = "That couldn't be saved. Try again." } finally { busy = false }
                            }
                        }, enabled = !busy && agent != null && session?.can("skill-learning-v1") == true) { Text(if (busy) "Saving…" else if (creates) "Save skill" else "Update skill") }
                        TextButton({ skipped = true }, enabled = !busy) { Text("Skip") }
                    }
                }
            }
        }
    }
}
