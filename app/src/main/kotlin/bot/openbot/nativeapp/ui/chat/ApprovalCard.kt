package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.CardReply
import bot.openbot.nativeapp.protocol.Message
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*

private val shell = Regex("""^(?:/(?:usr/)?bin/)?(?:ba|z)?sh -l?c (?:'([^']*)'|"([^"\\$`]*)")$""", RegexOption.DOT_MATCHES_ALL)

/** The command itself, without the shell that the agent's program puts around it. */
internal fun shownCommand(command: String): String = shell.find(command)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.ifEmpty { null } ?: command
internal fun shortPath(path: String) = path.replace(Regex("^(?:/Users|/home)/[^/]+(?=/|$)"), "~")

/** A question from the agent's program: may it do this? The buttons stay off until all of the request is on screen. */
@Composable
internal fun ApprovalCard(message: Message, original: JsonObject, workspace: Workspace, bot: String, thread: String) {
    var full by remember(workspace, bot, message.raw) { mutableStateOf<JsonObject?>(null) }
    var attempt by remember(message.raw) { mutableIntStateOf(0) }
    var unread by remember(message.raw) { mutableStateOf(false) }
    val partial = original["partial"] == JsonPrimitive(true)
    if (partial && full == null) LaunchedEffect(message.raw, attempt) {
        unread = false
        try { full = workspace.fullApproval(bot, message) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { unread = true }
    }
    val card = full ?: original
    val request = card["approval"] as? JsonObject ?: return
    val kind = request.text("kind")
    val reason = request.text("reason")
    val report = reason?.startsWith("This becomes a public GitHub issue") == true && request["network"] == null
    val peer by workspace.integrations.collectAsStateWithLifecycle()
    var payment by remember(message.raw) { mutableStateOf<Pair<CardPayment, VaultItem>?>(null) }
    val id = (card["requestId"] as? JsonPrimitive)?.content
    LaunchedEffect(message.raw, peer) {
        val session = peer?.takeIf { !it.offline && it.can("vault-v5") && kind == "permissions" && request["network"] == null && !report } ?: return@LaunchedEffect
        // Only an administrator may read the vault. Anyone else sees the reason, which names the site too.
        payment = try { id?.let { session.editors().cardPayment(it) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    }
    var pending by remember(message.id) { mutableStateOf<String?>(null) }
    var sent by remember(message.raw) { mutableStateOf<String?>(null) }
    var failed by remember(message.raw) { mutableStateOf(false) }
    fun answer(option: String) {
        if (pending != null) return
        pending = option
        failed = false
        val done: (Boolean) -> Unit = { accepted -> pending = null; if (accepted) sent = option else failed = true }
        val reviewed = full
        if (reviewed != null && option != "Deny") workspace.answerReviewed(bot, message, CardReply.Choose(option), reviewed, done)
        else workspace.answer(bot, thread, message, CardReply.Choose(option), done)
    }
    val options = (card["options"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val scheme = MaterialTheme.colorScheme
    val pay = payment
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(scheme.surfaceContainerHigh).padding(18.dp).testTag("card"),
        Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).background(scheme.tertiaryContainer, CircleShape), Alignment.Center) {
                Icon(when { pay != null -> Icons.Rounded.CreditCard; report -> Icons.Rounded.BugReport; kind == "command" -> Icons.Rounded.Terminal; kind == "file-change" -> Icons.Rounded.EditNote; else -> Icons.Rounded.Lock },
                    null, Modifier.size(20.dp), scheme.onTertiaryContainer)
            }
            Spacer(Modifier.width(12.dp))
            Text(when {
                pay != null -> pay.first.amount?.let { "Pay ${dollars(it)} to ${pay.first.site}?" } ?: "Pay ${pay.first.site}?"
                report -> "Send this report?"
                kind == "command" -> "Run this command?"
                kind == "file-change" -> "Change these files?"
                else -> "Allow this?"
            }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        }
        if (pay != null) {
            val (asked, saved) = pay
            if (asked.what.isNotBlank()) Text(asked.what)
            Text("With ${saved.title}, which ends in ${saved.fields["last4"]}", color = scheme.onSurfaceVariant)
            saved.limit?.let { limit ->
                Text("The card’s limit is ${dollars(limit.payment)} a payment and ${dollars(limit.day)} a day. ${dollars(saved.spentToday)} is spent today.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            } ?: Text("This card asks before every payment.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            if (asked.frames.isNotEmpty()) Text("The card fields come from ${asked.frames.joinToString()}.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        if (!reason.isNullOrBlank() && pay == null) SelectionContainer { Text(reason, color = scheme.onSurfaceVariant) }
        request.text("command")?.let { command ->
            SelectionContainer {
                Text(if (report) command else shownCommand(command), Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainerHighest)
                    .verticalScroll(rememberScrollState()).padding(12.dp), style = if (report) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
        val facts = buildList {
            request.text("cwd")?.let { add(Icons.Rounded.Folder to "In ${shortPath(it)}") }
            if (kind == "file-change") add(Icons.Rounded.Folder to (request.text("grantRoot")?.let { "Files in ${shortPath(it)}" } ?: "Files in the agent’s workspace"))
            if (request["network"] == JsonPrimitive(true)) add(Icons.Rounded.Public to "Use the network")
            for ((mode, label) in listOf("read" to "Read", "write" to "Change")) (request[mode] as? JsonArray).orEmpty().forEach { path ->
                (path as? JsonPrimitive)?.contentOrNull?.let { add((if (mode == "read") Icons.Rounded.Visibility else Icons.Rounded.Edit) to "$label ${shortPath(it)}") }
            }
        }
        for ((icon, text) in facts) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), scheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        when {
            pending != null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            sent != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (sent == "Deny") Icons.Rounded.Block else Icons.Rounded.CheckCircle, null, Modifier.size(18.dp), scheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(if (sent == "Deny") "Denied" else if (sent == REQUEST_ALLOW) "Allowed for this request" else "Allowed", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
            }
            else -> {
                if (partial && full == null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (unread) "Couldn’t load the whole request." else "Loading the whole request…", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    if (unread) TextButton({ attempt++ }) { Text("Try again") }
                } else if (options.size == 1) Text("Open this request on the host to allow it.", style = MaterialTheme.typography.bodySmall)
                if (failed) Text("Couldn’t send your answer. The request may be closed already.", color = scheme.error, style = MaterialTheme.typography.bodySmall)
                for (option in options) when (option) {
                    "Allow once" -> Button({ answer(option) }, Modifier.fillMaxWidth().height(52.dp).testTag("card.option")) { Text(if (report) "Send report" else if (pay != null) "Pay" else "Allow once") }
                    "Deny" -> OutlinedButton({ answer(option) }, Modifier.fillMaxWidth().height(52.dp).testTag("card.option")) { Text(if (report) "Don’t send" else "Deny") }
                    else -> FilledTonalButton({ answer(option) }, Modifier.fillMaxWidth().height(52.dp).testTag("card.option")) { Text("Allow for this request") }
                }
            }
        }
    }
}
