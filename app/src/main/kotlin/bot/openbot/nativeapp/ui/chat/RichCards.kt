package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.protocol.addProviderKey
import bot.openbot.nativeapp.protocol.keyProviders
import bot.openbot.nativeapp.ui.common.CredentialProblem
import androidx.compose.animation.animateContentSize
import bot.openbot.nativeapp.ui.theme.motion
import bot.openbot.nativeapp.ui.common.CredentialDialog
import bot.openbot.nativeapp.data.emailError
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import bot.openbot.nativeapp.protocol.WidgetPress
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.interaction.MutableInteractionSource
import bot.openbot.nativeapp.ui.common.pressScale
import bot.openbot.nativeapp.data.keyError
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.ConnectorCard
import bot.openbot.nativeapp.protocol.PluginKind
import bot.openbot.nativeapp.ui.settings.PluginIcon
import bot.openbot.nativeapp.protocol.FailedReplyInfo
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.SecretCard
import bot.openbot.nativeapp.protocol.SignInCard
import bot.openbot.nativeapp.protocol.WidgetCard
import bot.openbot.nativeapp.protocol.arr
import bot.openbot.nativeapp.protocol.bool
import bot.openbot.nativeapp.protocol.obj
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.safeVerifyUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull

@Composable
internal fun CardShell(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    tag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(scheme.surfaceContainerHigh)
            .animateContentSize(motion.size)
            .padding(18.dp)
            .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).background(iconBg, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = iconTint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                }
            }
        }
        content()
    }
}

@Composable
private fun SettledLine(text: String, positive: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (positive) {
            Icon(Icons.Rounded.CheckCircle, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (positive) scheme.primary else scheme.onSurfaceVariant)
    }
}

/** SignInRequestCard: hooks into live BrowserScreen for browser sign-ins and settles via `/sign-in-cards/:id/(done|cancel)`. */
@Composable
fun SignInCardView(
    message: Message,
    card: SignInCard,
    workspace: Workspace,
    botId: String?,
    threadId: String,
    onOpenBrowser: ((String) -> Unit)?,
) {
    val scheme = MaterialTheme.colorScheme
    var sent by remember(message.id) { mutableStateOf<String?>(null) }
    val headline = if (card.check) "Check needed on ${card.site.ifBlank { "website" }}" else "Sign in to ${card.site.ifBlank { "website" }}"
    val whereLabel = when (card.place) {
        "browser" -> "Bot's browser"
        "local" -> "Your computer"
        "vm" -> "Bot's computer"
        else -> card.place
    }
    CardShell(
        icon = Icons.Rounded.Language,
        iconBg = scheme.primaryContainer,
        iconTint = scheme.onPrimaryContainer,
        title = headline,
        subtitle = whereLabel,
        tag = "card.signin",
    ) {
        if (!card.reason.isNullOrBlank()) MarkdownText(card.reason!!, scheme.onSurfaceVariant)
        AnimatedContent(card.superseded || card.stopped || card.answeredInChat || card.done || card.cancelled || sent != null, label = "signin") { finished ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    finished && card.superseded -> SettledLine("Replaced by a newer sign-in request", positive = false)
                    finished && card.stopped && !card.done -> SettledLine("Stopped before sign-in finished", positive = false)
                    finished && card.answeredInChat -> SettledLine("Answered in chat", positive = true)
                    finished && (card.done || sent == "done") -> {
                        val label = card.savedLogin?.let { "Saved login for $it" } ?: if (card.check) "Check cleared" else "Signed in"
                        SettledLine(label, positive = true)
                        if (!card.error.isNullOrBlank() && !card.resumed && botId != null) {
                            Text(card.error!!, style = MaterialTheme.typography.bodySmall, color = scheme.error)
                            TextButton(onClick = { workspace.answerSignIn(botId, message.id, threadId, "done") }) { Text("Retry continue") }
                        }
                    }
                    finished && (card.cancelled || sent == "cancel") -> SettledLine("Skipped", positive = false)
                    botId == null -> SettledLine("Sign in on the computer", positive = false)
                    else -> {
                        if (card.place == "browser" && onOpenBrowser != null) {
                            val pressOpenBrowser = remember { MutableInteractionSource() }
                            Button(interactionSource = pressOpenBrowser,
                                onClick = { onOpenBrowser(card.url) },
                                modifier = Modifier.pressScale(pressOpenBrowser).fillMaxWidth().height(50.dp).testTag("card.signin.openBrowser"),
                            ) {
                                Icon(Icons.Rounded.OpenInBrowser, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Open browser")
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val pressDone = remember { MutableInteractionSource() }
                            FilledTonalButton(interactionSource = pressDone,
                                onClick = { sent = "done"; workspace.answerSignIn(botId, message.id, threadId, "done") },
                                modifier = Modifier.pressScale(pressDone).weight(1f).height(48.dp).testTag("card.signin.done"),
                            ) { Text("Done") }
                            OutlinedButton(
                                onClick = { sent = "cancel"; workspace.answerSignIn(botId, message.id, threadId, "cancel") },
                                modifier = Modifier.weight(1f).height(48.dp).testTag("card.signin.cancel"),
                            ) { Text("Skip") }
                        }
                    }
                }
            }
        }
    }
}

/** SecretRequestCard: HPKE-seals custom secrets to `/secret-cards/:id/save` and supports dismiss/resume. */
@Composable
fun SecretCardView(
    message: Message,
    secret: SecretCard,
    workspace: Workspace,
    botId: String?,
    threadId: String,
) {
    val scheme = MaterialTheme.colorScheme
    var entering by remember(message.id, secret.requestKey) { mutableStateOf(false) }
    var submitted by remember(message.id, secret.requestKey) { mutableStateOf(false) }
    val isEmail = secret.delivery == "email"
    val isLogin = secret.delivery == "login"

    CardShell(
        icon = Icons.Rounded.Key,
        iconBg = scheme.tertiaryContainer,
        iconTint = scheme.onTertiaryContainer,
        title = secret.label.ifBlank { "Credential requested" },
        subtitle = secret.site?.takeIf { it.isNotBlank() },
        tag = "card.secret",
    ) {
        val body = secret.reason?.takeIf { it.isNotBlank() } ?: secret.description
        if (body.isNotBlank()) MarkdownText(body, scheme.onSurfaceVariant)
        val err = secret.error
        AnimatedContent(secret.superseded || secret.stopped || secret.provided || submitted || secret.dismissed, label = "secret") { finished ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    finished && secret.superseded -> SettledLine("Replaced by a newer request", positive = false)
                    finished && secret.stopped && !secret.provided -> SettledLine("Stopped before it was answered", positive = false)
                    finished && (secret.provided || submitted) -> {
                        SettledLine(if (secret.kept == "once") "Used once" else "Provided securely", positive = true)
                        if (!err.isNullOrBlank() && !secret.resumed && botId != null) {
                            Text(err, style = MaterialTheme.typography.bodySmall, color = scheme.error)
                            TextButton(onClick = { workspace.resumeSecret(botId, message.id, threadId) }) { Text("Continue task") }
                        }
                    }
                    finished && secret.dismissed -> SettledLine("Not provided", positive = false)
                    botId == null -> SettledLine("Provide this credential on the computer", positive = false)
                    !secret.isCustom -> {
                        val provider = secret.target.removeSuffix("ApiKey")
                        val supported = secret.target.endsWith("ApiKey") && provider in setOf(
                            "openai", "anthropic", "openrouter", "mistral", "cerebras", "groq", "greenference", "meta", "deepseek", "xai", "opencodeGo")
                        var saved by remember(message.id, secret.requestKey) { mutableStateOf(false) }
                        var error by remember(message.id, secret.requestKey) { mutableStateOf<String?>(null) }
                        var confirming by remember(message.id, secret.requestKey) { mutableStateOf(false) }
                        val scope = rememberCoroutineScope()
                        suspend fun finish() {
                            if (confirming) return
                            confirming = true
                            error = null
                            try {
                                checkNotNull(workspace.client).providerSaved(botId, message.id, threadId)
                                submitted = true
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { error = "Key saved. The workspace has not confirmed the request yet." }
                            finally { confirming = false }
                        }
                        val pressSave = remember { MutableInteractionSource() }
                        when {
                            saved -> TextButton(enabled = !confirming, onClick = { scope.launch { finish() } }) { Text("Retry confirmation") }
                            supported -> Button(interactionSource = pressSave, onClick = { entering = true }, modifier = Modifier.pressScale(pressSave).testTag("card.secret.save")) {
                                Text("Enter $provider API key")
                            }
                            else -> Text("This credential requires the workspace's desktop store.")
                        }
                        error?.let { Text(it, color = scheme.error) }
                        if (entering) CredentialDialog("Connect $provider", "API key", "card.secret", { entering = false },
                            validate = ::keyError, before = { Text("Save this provider connection on ${workspace.saved.shown}.") }) { key ->
                            val client = checkNotNull(workspace.client)
                            if (client.keyProviders().none { it.id == provider && it.fields.all { field -> field.optional } })
                                throw CredentialProblem("This provider needs setup in Settings first.")
                            client.addProviderKey(provider, key)
                            saved = true
                            finish()
                        }
                        if (!saved) TextButton(onClick = { workspace.dismissSecret(botId, message.id, threadId) },
                            modifier = Modifier.testTag("card.secret.dismiss")) { Text("Not now") }
                    }
                    else -> {
                        val press = remember { MutableInteractionSource() }
                        Button(interactionSource = press, onClick = { entering = true }, modifier = Modifier.pressScale(press).testTag("card.secret.save")) { Text("Enter securely") }
                        TextButton(onClick = { workspace.dismissSecret(botId, message.id, threadId) },
                            modifier = Modifier.testTag("card.secret.dismiss")) { Text("Not now") }
                        if (entering) {
                            var identity by remember { mutableStateOf(secret.address.orEmpty()) }
                            var keep by remember { mutableStateOf(true) }
                            CredentialDialog(
                                secret.label.ifBlank { "Credential requested" },
                                secret.placeholder.ifBlank { if (isEmail || isLogin) "Password" else "Secret value" },
                                "card.secret", onDismiss = { entering = false }, password = isEmail || isLogin,
                                validate = {
                                    when {
                                        isEmail && emailError(identity) != null -> emailError(identity)
                                        isLogin && identity.isBlank() -> "Enter a username or email."
                                        it.isBlank() -> "Enter the requested value."
                                        else -> null
                                    }
                                },
                                before = { enabled ->
                                    if (isEmail || isLogin) OutlinedTextField(
                                        identity, { identity = it }, Modifier.fillMaxWidth().semantics {
                                            contentType = if (isEmail) ContentType.EmailAddress else ContentType.Username
                                        }, enabled = enabled, shape = RoundedCornerShape(18.dp), label = { Text(if (isEmail) "Email address" else "Username or email") },
                                        singleLine = true, keyboardOptions = KeyboardOptions(
                                            keyboardType = if (isEmail) KeyboardType.Email else KeyboardType.Text,
                                            autoCorrectEnabled = false, imeAction = ImeAction.Next),
                                    )
                                    if (!isEmail) Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(keep, { keep = it }, enabled = enabled)
                                        Text("Save to Vault for this bot")
                                    }
                                },
                            ) { value ->
                                // The email request omits remember, so its authenticated data must use false.
                                workspace.saveSecret(botId, message.id, threadId, secret.requestKey, value, !isEmail && keep,
                                    username = if (isLogin) identity.trim() else null, address = if (isEmail) identity.trim() else null)
                                submitted = true
                            }
                        }
                    }
                }
            }
        }
    }
}

/** ConnectorCard: triggers `/connector-cards/:id/authorize`, opens OAuth in browser, and supports resume/dismiss. */
@Composable
fun ConnectorCardView(
    message: Message,
    connector: ConnectorCard,
    workspace: Workspace,
    botId: String?,
    threadId: String,
    onManageApp: ((String) -> Unit)? = null,
    openMcp: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(message.id) { mutableStateOf(false) }
    var localError by remember(message.id) { mutableStateOf<String?>(null) }
    var dismissed by remember(message.id) { mutableStateOf(false) }
    var inAppAuthUrl by remember(message.id) { mutableStateOf<String?>(null) }

    val activeInAppUrl = inAppAuthUrl
    if (activeInAppUrl != null) {
        bot.openbot.nativeapp.ui.settings.InAppAuthSheet(
            title = "Sign in · ${connector.label}",
            authorizationUrl = activeInAppUrl,
            requireState = false,
            onIntercepted = { inAppAuthUrl = null },
            onFallbackToBrowser = {
                val fallback = activeInAppUrl
                inAppAuthUrl = null
                if (!bot.openbot.nativeapp.ui.settings.openBrowserTab(context, fallback)) {
                    localError = "No browser could open the authorization link."
                }
            },
            onDismiss = { inAppAuthUrl = null },
        )
    }

    if (connector.dismissed || connector.superseded || dismissed) return

    val connected = connector.status == "connected"
    val authorizing = connector.status == "authorizing"
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(scheme.surfaceContainerHigh)
            .animateContentSize(motion.size)
            .padding(18.dp)
            .testTag("card.connector"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PluginIcon(
                client = workspace.client,
                slug = connector.slug,
                label = connector.label,
                kind = if (connector.isMcp) PluginKind.RemoteMcp else PluginKind.Composio,
                connected = connected,
                size = 38.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (connector.isMcp) "Sign in to ${connector.label}" else connector.label, style = MaterialTheme.typography.titleMedium)
                val sub = if (authorizing) "Waiting for sign-in…" else if (connected) "Connected" else null
                if (!sub.isNullOrBlank()) Text(sub, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            }
        }
        if (connector.description.isNotBlank()) Text(connector.description, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        val err = localError ?: connector.error
        if (connector.isMcp && !connected && openMcp != null) {
            TextButton(onClick = openMcp) { Text("Open MCP servers") }
        }
        if (!err.isNullOrBlank()) Text(err, style = MaterialTheme.typography.bodySmall, color = scheme.error)
        when {
            connector.stopped && !connected -> SettledLine("Stopped before connecting", positive = false)
            connected -> {
                SettledLine(if (connector.resumed) "Connected · continuing" else "Connected", positive = true)
                if (!connector.resumed && !connector.stopped && botId != null) {
                    FilledTonalButton(
                        onClick = { workspace.resumeConnector(botId, message.id, threadId) },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("card.connector.resume"),
                    ) { Text("Continue task") }
                }
                if (onManageApp != null && connector.slug.isNotBlank()) {
                    TextButton(
                        onClick = { onManageApp(connector.slug) },
                        modifier = Modifier.align(Alignment.End).testTag("card.connector.manage"),
                    ) { Text("Manage app") }
                }
            }
            botId == null -> SettledLine("Connect this app on the computer", positive = false)
            else -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true; localError = null
                            scope.launch {
                                try {
                                    val url = workspace.authorizeConnector(botId, message.id, threadId, connector.alias)
                                    if (url != null && bot.openbot.nativeapp.protocol.safeAuthorizationUrl(url)) {
                                        if (bot.openbot.nativeapp.protocol.hasLoopback(url)) {
                                            inAppAuthUrl = url
                                        } else if (!bot.openbot.nativeapp.ui.settings.openBrowserTab(context, url)) {
                                            localError = "No browser could open the authorization link."
                                        }
                                    } else {
                                        localError = "The workspace did not return an authorization link."
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: HttpError) {
                                    localError = (e.answer as? JsonObject)?.str("error") ?: "Could not start authorization (${e.status})"
                                } catch (e: Exception) {
                                    localError = e.message ?: "Could not connect"
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("card.connector.connect"),
                    ) {
                        Text(
                            when {
                                busy -> "Opening…"
                                authorizing -> "Open again"
                                connector.status == "failed" -> "Try again"
                                connector.isMcp -> "Sign in"
                                else -> "Connect"
                            },
                        )
                    }
                    TextButton(
                        enabled = !busy,
                        onClick = { dismissed = true; workspace.dismissConnector(botId, message.id, threadId) },
                        modifier = Modifier.testTag("card.connector.dismiss"),
                    ) { Text("Not now") }
                }
            }
        }
    }
}

/** FailedReplyCard: displays structured error cause, optional errorRef, and retry / model-picker / verify actions. */
@Composable
fun FailedReplyCardView(
    info: FailedReplyInfo,
    onRetry: (() -> Unit)?,
    onPickModel: (() -> Unit)?,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    CardShell(
        icon = Icons.Rounded.ErrorOutline,
        iconBg = scheme.errorContainer,
        iconTint = scheme.onErrorContainer,
        title = info.title,
        subtitle = info.errorRef?.let { "Ref $it" },
        tag = "card.failed",
    ) {
        Text(info.detail, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (info.reason == "account_check") {
                val verifyUrl = safeVerifyUrl(info.verifyUrl)
                Button(
                    onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(verifyUrl))) } },
                    modifier = Modifier.testTag("card.failed.verify"),
                ) {
                    Icon(Icons.Rounded.OpenInBrowser, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Verify")
                }
            }
            if (onRetry != null) {
                FilledTonalButton(onClick = onRetry, modifier = Modifier.testTag("card.failed.retry")) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Try again")
                }
            }
            if (info.pickModel && onPickModel != null) {
                OutlinedButton(onClick = onPickModel, modifier = Modifier.testTag("card.failed.model")) {
                    Text("Pick a model")
                }
            }
        }
    }
}

/** WidgetCardView: basic canonical renderer for `kind == "widget"` JSON trees (`Card`/`ListView`). */
@Composable
fun WidgetCardView(
    message: Message,
    widget: WidgetCard,
    workspace: Workspace,
    botId: String?,
    threadId: String,
    onOpenThread: ((botId: String?, roomId: String?, threadId: String) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val root = widget.root
    val title = root.str("title") ?: root.str("statusText") ?: "Widget"
    val caption = root.str("caption")
    val other = remember(message.id, widget.rev) { mutableStateMapOf<String, String>() }
    val values = remember(message.id, widget.rev) { mutableStateMapOf<String, String>() }
    var sentLabel by remember(message.id, widget.rev) { mutableStateOf<String?>(null) }
    var refusal by remember(message.id, widget.rev) { mutableStateOf<String?>(null) }
    val pressScope = rememberCoroutineScope()
    // A press whose answer never came may have reached the workspace: trying it again reuses its sendId, so the workspace
    // takes it once (src/components/widget/widget-send.ts). A refusal, or another press, starts afresh.
    var unanswered by remember(message.id, widget.rev) { mutableStateOf<Pair<String, String>?>(null) }

    fun trigger(ref: String, label: String, action: JsonObject?) {
        val type = action?.str("type")
        val payload = action?.obj("payload")
        if (type == "open_url") {
            payload?.str("url")?.let { url -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
            return
        }
        if (type == "open_thread") {
            val tid = payload?.str("threadId")
            if (tid != null) onOpenThread?.invoke(payload.str("botId"), payload.str("groupId"), tid)
            return
        }
        if (botId == null) { refusal = "Widgets can't be answered in rooms yet. Answer in text."; return }
        if (sentLabel != null) return
        // Only the pressed node's form, typed as the server checks it: a toggle as true/false, the rest as text.
        val formValues = WidgetPress.values(root, ref, values)
        val typed = WidgetPress.other(root, ref, values, other)
        val press = "$ref\u0000$formValues\u0000$typed"
        val sendId = unanswered?.takeIf { it.first == press }?.second ?: java.util.UUID.randomUUID().toString()
        sentLabel = label
        refusal = null
        pressScope.launch {
            val client = workspace.client
            if (client == null) { sentLabel = null; refusal = "Not connected. Try again when the workspace is back."; return@launch }
            try {
                client.sendWidgetAction(botId, threadId, message.id, ref, widget.rev, formValues, sendId, typed)
                unanswered = null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                sentLabel = null
                unanswered = if (e is HttpError) null else press to sendId
                refusal = ((e as? HttpError)?.answer as? JsonObject)?.str("error")?.takeIf { it.isNotBlank() } ?: "Couldn't send that. Try again."
            }
        }
    }

    CardShell(
        icon = Icons.Rounded.Widgets,
        iconBg = scheme.primaryContainer,
        iconTint = scheme.onPrimaryContainer,
        title = title,
        subtitle = caption,
        tag = "card.widget",
    ) {
        val settled = widget.settled
        AnimatedContent(settled != null || sentLabel != null, label = "widget") { finished ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (finished) {
                    SettledLine(settled?.label?.ifBlank { "Submitted" } ?: sentLabel ?: "Submitted", positive = settled?.tone != "cancel")
                } else {
                    val children = root.arr("children")?.mapNotNull { it as? JsonObject }.orEmpty()
                    children.forEach { node ->
                        WidgetNodeView(node, values, other, onAction = ::trigger)
                    }
                    refusal?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.error, modifier = Modifier.testTag("card.widget.error")) }
                    val confirm = root.obj("confirm")
                    val cancel = root.obj("cancel")
                    if (confirm != null || cancel != null) {
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            confirm?.let { spec ->
                                val label = spec.str("label") ?: "Confirm"
                                val pressConfirm = remember { MutableInteractionSource() }
                                Button(interactionSource = pressConfirm,
                                    onClick = { trigger("confirm", label, spec.obj("action")) },
                                    modifier = Modifier.pressScale(pressConfirm).weight(1f).height(46.dp).testTag("card.widget.confirm"),
                                ) { Text(label) }
                            }
                            cancel?.let { spec ->
                                val label = spec.str("label") ?: "Cancel"
                                OutlinedButton(
                                    onClick = { trigger("cancel", label, spec.obj("action")) },
                                    modifier = Modifier.weight(1f).height(46.dp).testTag("card.widget.cancel"),
                                ) { Text(label) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetNodeView(
    node: JsonObject,
    values: MutableMap<String, String>,
    other: MutableMap<String, String>,
    onAction: (ref: String, label: String, action: JsonObject?) -> Unit,
    depth: Int = 0,
) {
    if (depth > 8) return
    val scheme = MaterialTheme.colorScheme
    val id = node.str("id").orEmpty()
    val children = node.arr("children")?.mapNotNull { it as? JsonObject }.orEmpty()
    when (node.str("type")) {
        "Title" -> Text(node.str("value").orEmpty(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        "Text" -> Text(node.str("value").orEmpty(), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
        "Caption" -> Text(node.str("value").orEmpty(), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        "Markdown" -> MarkdownText(node.str("value").orEmpty(), scheme.onSurface)
        "Badge" -> Box(
            Modifier.clip(CircleShape).background(scheme.secondaryContainer).padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(node.str("label").orEmpty(), style = MaterialTheme.typography.labelMedium, color = scheme.onSecondaryContainer)
        }
        "Divider" -> HorizontalDivider(color = scheme.outlineVariant)
        "Spacer" -> Spacer(Modifier.height(8.dp))
        "Row" -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            children.forEach { WidgetNodeView(it, values, other, onAction, depth + 1) }
        }
        "ListViewItem" -> {
            // An item with its own action is pressed as its first text, as the desktop records it.
            val action = node.obj("onClickAction")
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .let { if (action != null) it.clickable(role = Role.Button) { onAction(id, WidgetPress.firstText(node), action) }.testTag("card.widget.item") else it }
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) { children.forEach { WidgetNodeView(it, values, other, onAction, depth + 1) } }
        }
        "Col", "Box", "Form" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            children.forEach { WidgetNodeView(it, values, other, onAction, depth + 1) }
        }
        "Button" -> {
            val label = node.str("label") ?: "Select"
            val action = node.obj("onClickAction") ?: node.obj("action")
            val style = node.str("style")
            if (style == "primary") {
                Button(onClick = { onAction(id, label, action) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
            } else {
                FilledTonalButton(onClick = { onAction(id, label, action) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
            }
        }
        "Input", "Textarea" -> {
            val name = node.str("name") ?: id
            val current = values[name] ?: node.str("defaultValue").orEmpty()
            OutlinedTextField(
                value = current,
                onValueChange = { values[name] = it },
                label = node.str("label")?.let { l -> { Text(l) } },
                placeholder = node.str("placeholder")?.let { p -> { Text(p) } },
                singleLine = node.str("type") == "Input",
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        "Checkbox", "Switch" -> {
            val name = node.str("name") ?: id
            val checked = (values[name] ?: node.bool("defaultChecked")?.toString()) == "true"
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (node.str("type") == "Switch") Switch(checked = checked, onCheckedChange = { values[name] = it.toString() })
                else Checkbox(checked = checked, onCheckedChange = { values[name] = it.toString() })
                Spacer(Modifier.width(8.dp))
                Text(node.str("label").orEmpty(), style = MaterialTheme.typography.bodyMedium)
            }
        }
        "Select" -> {
            val name = node.str("name") ?: id
            val current = values[name] ?: node.str("defaultValue").orEmpty()
            val options = node.arr("options")?.mapNotNull { it as? JsonObject }.orEmpty()
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                node.str("label")?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEach { opt ->
                        val optVal = opt.str("value") ?: return@forEach
                        val optLabel = opt.str("label") ?: optVal
                        val picked = current == optVal
                        if (picked) Button(onClick = { other.remove(name); values[name] = optVal }) { Text(optLabel) }
                        else OutlinedButton(onClick = { other.remove(name); values[name] = optVal }) { Text(optLabel) }
                    }
                }
                OtherAnswer(node, name, values, other)
            }
        }
        in WidgetNodes.handled -> WidgetExtraNode(node, values, other) { WidgetNodeView(it, values, other, onAction, depth + 1) }
        else -> {
            val fallback = node.str("value") ?: node.str("label")
            if (!fallback.isNullOrBlank()) Text(fallback, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Default)
            children.forEach { WidgetNodeView(it, values, other, onAction, depth + 1) }
        }
    }
}
