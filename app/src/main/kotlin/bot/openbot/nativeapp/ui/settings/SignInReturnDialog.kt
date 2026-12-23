package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import bot.openbot.nativeapp.protocol.*
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.SecretField
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Workspace
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

@Composable
internal fun Workspace.signInClient(): WorkspaceClient? =
    key(this) { remember { state.map { client } }.collectAsStateWithLifecycle(client).value }

internal fun HttpError.signInMessage(): String? =
    ((answer as? JsonObject)?.get("error") as? JsonPrimitive)?.content

// Scoped to the navigation entry. Only the authorization request survives rotation/app-switch in memory.
internal class ReturnSession : ViewModel() {
    var placeId by mutableStateOf<String?>(null)
        private set
    private var client: WorkspaceClient? = null
    private var lastClient: WorkspaceClient? = null

    fun bind(place: String, current: WorkspaceClient?) {
        if (placeId != place) {
            close()
            placeId = place
        }
        client = current
        if (current != null) lastClient = current
    }

    private var operation: kotlinx.coroutines.Job? = null
    var name = ""
    var provider: SignIn? = null
    var composio = false
    var flow by mutableStateOf<McpSignInState?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var opened = false
    var showInAppAuth by mutableStateOf(false)
    var useExternalFallback by mutableStateOf(false)
    val manualOpen: Boolean get() = provider == SignIn.PasteCode && name.contains("antigravity", ignoreCase = true)

    fun start(client: WorkspaceClient, name: String, initial: McpSignInState? = null,
              provider: SignIn? = null, composio: Boolean = false) {
        if (busy || flow?.terminal == false) return
        if (client !== this.client) return
        lastClient = client
        this.name = name
        this.provider = provider
        this.composio = composio
        opened = false
        showInAppAuth = false
        useExternalFallback = false
        error = null
        flow = initial
        if (initial != null) return
        busy = true
        operation = viewModelScope.launch {
            try {
                val next = if (provider == null) client.startMcpSignIn(name) else {
                    val f = checkNotNull(client.startSignIn(name))
                    McpSignInState(f.flowId, f.phase, f.url, f.message, true, f.expiresAt)
                }
                if (isActive) flow = next
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (isActive) flow = McpSignInState(null, "failed", null, (e as? HttpError)?.signInMessage()) }
            finally { if (isActive) busy = false }
        }
    }

    fun close() {
        operation?.cancel()
        busy = false
        showInAppAuth = false
        useExternalFallback = false
        val f = flow
        val id = f?.flowId
        val owner = lastClient
        val target = name
        val mcp = provider == null
        flow = null
        lastClient = null
        if (owner != null && id != null && f?.terminal == false) viewModelScope.launch {
            runCatching { if (mcp) owner.cancelMcpSignIn(target, id) else owner.cancelSignIn(target, id) }
        }
    }

    suspend fun poll(owner: WorkspaceClient, f: McpSignInState, id: String) {
        val retrying = "Can’t check sign-in yet. Retrying…"
        val next = try {
            if (provider == null) owner.mcpSignInStatus(name, id)
            else owner.signInStatus(name, id)?.let { f.copy(phase = it.phase, message = it.message) }
        } catch (e: CancellationException) { throw e }
        catch (e: HttpError) {
            if (e.status in listOf(401, 403, 404)) f.copy(phase = "failed", message = e.signInMessage()) else null
        }
        catch (_: Exception) { null }
        if (client !== owner || flow !== f || busy) return
        if (next == null) {
            if (error == null) error = retrying
        } else {
            if (error == retrying) error = null
            if (next.terminal) {
                showInAppAuth = false
                flow = next
            }
        }
    }

    fun finish(value: String) {
        val f = flow ?: return
        val owner = client ?: return
        if (busy || f.terminal) return
        val auth = SignInFlow(f.phase, f.flowId, f.url, null, null)
        val allowCode = provider == SignIn.PasteCode
        val validation = if (provider == null) validateCallback(f.url, value, requireState = true)
            else validateProviderReturn(auth, value, allowCode)
        if (validation is CallbackValidation.Invalid) {
            error = validation.message
            return
        }
        val normalized = (validation as CallbackValidation.Valid).let {
            val codeValue = it.code
            if (it.query.isEmpty() && codeValue != null && ':' !in it.callbackUrl) codeValue else it.callbackUrl
        }
        busy = true
        showInAppAuth = false
        error = null
        operation = viewModelScope.launch {
            try {
                val next = if (provider == null) owner.completeMcpSignIn(name, f, normalized) else {
                    owner.finishSignIn(name, auth, normalized, allowCode)
                    f.copy(phase = "succeeded")
                }
                if (isActive) flow = next
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (isActive) {
                    val reason = (e as? HttpError)?.signInMessage()
                    if (e is HttpError && e.status in listOf(401, 403, 404)) flow = f.copy(phase = "failed", message = reason)
                    else error = reason ?: "Couldn’t finish. Check the response or cancel and start again."
                }
            }
            finally { if (isActive) busy = false }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun signInReturnDialog(place: String, client: WorkspaceClient?, success: (ReturnSession) -> Unit): ReturnSession {
    val session = viewModel<ReturnSession>()
    SideEffect { session.bind(place, client) }
    val f = session.flow
    if (session.placeId != place) return session
    if (f == null) {
        if (session.busy) GlassDialog("Starting sign-in…", session::close, DialogAction("Cancel", onClick = session::close)) { LinearProgressIndicator() }
        return session
    }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var input by remember(f) { mutableStateOf("") }
    var resumeTick by remember { mutableIntStateOf(0) }
    val busy = session.busy
    val id = f.flowId
    val loopback = remember(f.url) { hasLoopback(f.url) }
    fun openExternal() {
        if (!openBrowserTab(context, f.url)) session.error = "Couldn’t open the sign-in page."
    }
    fun openAuth() {
        if (loopback && !session.useExternalFallback) {
            session.error = null
            session.showInAppAuth = true
        } else {
            openExternal()
        }
    }
    LifecycleResumeEffect(f, client) {
        resumeTick++
        onPauseOrDispose {}
    }
    LaunchedEffect(client, f, busy, resumeTick) {
        if (client == null || f.terminal || busy) return@LaunchedEffect
        if (id.isNullOrBlank() || !safeAuthorizationUrl(f.url)) {
            session.flow = f.copy(phase = "failed")
            return@LaunchedEffect
        }
        if (!session.opened && !session.manualOpen) {
            session.opened = true
            openAuth()
        }
        // Poll immediately on resume, then every 2s. Only the workspace knows whether the flow expired.
        while (session.flow === f && !session.busy) {
            if (resumeTick > 0) session.poll(client, f, id)
            delay(2_000)
            session.poll(client, f, id)
        }
    }

    if (session.showInAppAuth && !f.terminal && !busy && safeAuthorizationUrl(f.url)) {
        InAppAuthSheet(
            title = "Sign in · ${session.name}",
            authorizationUrl = requireNotNull(f.url),
            requireState = session.provider == null,
            onIntercepted = { valid ->
                session.showInAppAuth = false
                session.finish(valid.callbackUrl)
            },
            onFallbackToBrowser = {
                session.showInAppAuth = false
                session.useExternalFallback = true
                openExternal()
            },
            onDismiss = {
                session.showInAppAuth = false
                session.useExternalFallback = true
            },
        )
    }

    val done = f.phase == "succeeded"
    val close = {
        input = ""
        session.close()
        if (done) success(session)
    }
    GlassDialog("Sign in · ${session.name}", close,
        confirm = when {
            done -> DialogAction(if (session.composio) "Continue" else "Done", enabled = !session.composio || client != null, onClick = close)
            f.terminal -> DialogAction("Start again", enabled = client != null) {
                session.start(client ?: return@DialogAction, session.name, provider = session.provider, composio = session.composio)
            }
            f.canPaste -> DialogAction("Finish", enabled = client != null && !busy && input.isNotBlank()) {
                val response = input.trim()
                input = ""
                session.finish(response)
            }
            else -> DialogAction(if (loopback) "Sign in in app" else "Open page", onClick = ::openAuth)
        },
        dismiss = if (done) null else DialogAction("Cancel", enabled = !busy, onClick = close),
        tag = "signIn.return", dismissible = !busy, scrollBody = true,
    ) {
        if (client == null) Text("Reconnecting…")
        when {
            done -> Text("Signed in successfully.")
            f.terminal -> Text(f.message ?: when (f.phase) {
                "expired" -> "Sign-in expired. Tap Start again for a fresh link."
                "cancelled" -> "Sign-in cancelled."
                else -> "Sign-in failed. Check your connection and try again."
            })
            busy -> { Text("Finishing sign-in…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else -> {
                if (session.manualOpen) {
                    Text("Open Google in your browser or copy the link to sign in with another browser, then paste the code it shows here.")
                    TextButton(onClick = ::openExternal, modifier = Modifier.testTag("provider.openBrowser")) { Text("Open in browser") }
                    TextButton(onClick = { f.url?.let { clipboard.setText(AnnotatedString(it)) } }, modifier = Modifier.testTag("provider.copyLink")) { Text("Copy link") }
                } else if (loopback && !session.useExternalFallback) {
                    Text("Complete sign-in in the in-app window. You can also open it in your phone’s browser if needed.")
                    Button(
                        onClick = { session.showInAppAuth = true },
                        modifier = Modifier.fillMaxWidth().testTag("signIn.openInApp"),
                    ) { Text("Continue in app") }
                } else {
                    Text("Finish signing in with your browser, then return here.")
                }
                if (f.canPaste) {
                    val code = session.provider == SignIn.PasteCode
                    Text(if (code) "Paste the code shown or the full return URL."
                        else if (loopback) "If the browser shows a localhost / 127.0.0.1 error after signing in, copy the full URL from the browser address bar and paste it below."
                        else "Paste the return URL from the browser address bar.")
                    fun change(value: String) {
                        input = value.takeIf { it.length <= MAX_RETURN_LENGTH }.orEmpty()
                        session.error = if (value.length > MAX_RETURN_LENGTH) "Response too long." else null
                    }
                    SecretField(input, ::change, if (code) "Code or return URL" else "Return URL")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { change(runCatching { clipboard.getText()?.text }.getOrNull().orEmpty()) }) { Text("Paste") }
                        if (!session.manualOpen) {
                            TextButton(onClick = {
                                if (loopback) {
                                    session.useExternalFallback = true
                                    openExternal()
                                } else openExternal()
                            }) {
                                Icon(Icons.Rounded.OpenInBrowser, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (loopback) "Open in browser" else "Open page again")
                            }
                        }
                    }
                }
                session.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
    return session
}
