package bot.openbot.nativeapp.ui.pair

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.protocol.openbot.*
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.settings.accountError
import kotlinx.coroutines.*
import java.util.UUID

@Composable
internal fun EmailSheet(model: AppModel, invite: InviteLink? = null, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val auth = remember { EmailAuth() }
    var email by remember { mutableStateOf("") }
    var requestId by remember(email) { mutableStateOf(UUID.randomUUID().toString()) }
    var challenge by remember { mutableStateOf<EmailChallenge?>(null) }
    var code by remember { mutableStateOf("") }
    var login by remember { mutableStateOf<EmailSession?>(null) }
    var hosts by remember { mutableStateOf<List<RemoteHost>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var resend by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { login?.let(model::discardLogin) }
    }
    LaunchedEffect(challenge) {
        resend = false
        challenge?.let {
            delay((it.resendAt - System.currentTimeMillis()).coerceAtLeast(0))
            resend = true
        }
    }

    var preview by remember { mutableStateOf<InvitePreview?>(null) }
    // Reading an invitation needs no account, so the server's name shows before anyone signs in.
    LaunchedEffect(invite) {
        if (invite == null) return@LaunchedEffect
        try { preview = withContext(Dispatchers.IO) { InviteReader().preview(invite) } }
        catch (e: CancellationException) { throw e }
        catch (e: TransportError.IdentityMismatch) { error = "This invitation doesn’t match its server. Ask for a new one." }
        catch (e: TransportError.Http) { error = if (e.status == 429) "Too many requests. Please wait before trying again." else "This invitation no longer works. Ask for a new one." }
        catch (_: Exception) { error = "Couldn’t read the invitation. Check your connection and open it again." }
    }

    fun request(block: suspend () -> Unit) {
        if (busy) return
        error = null
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: TransportError.Http) {
                error = when {
                    login != null && e.status == 401 -> {
                        login = null
                        challenge = null
                        hosts = null
                        "Your session ended. Please sign in again."
                    }
                    e.code == "sign_in_code_expired" -> "Your email code expired. Request a new code."
                    e.code == "invalid_sign_in_code" -> "Check the code in your email and try again."
                    e.code == "company_sign_in_required" -> "Company sign-in is unavailable here. Try mobile pairing."
                    e.code == "too_many_code_attempts" -> "Too many incorrect codes. Request a new code."
                    e.status == 429 -> "Too many requests. Please wait before trying again."
                    invite != null && login != null -> accountError(e)
                    else -> "OpenBot couldn’t complete this request. Please try again."
                }
            } catch (_: IllegalArgumentException) {
                error = if (challenge == null) "Enter a valid email address." else "Enter the eight characters from your email."
            } catch (_: Exception) {
                error = "Couldn’t complete sign-in. Check your connection and try again."
            } finally {
                busy = false
            }
        }
    }

    fun send() = request {
        challenge = withContext(Dispatchers.IO) { auth.start(email, requestId) }
        requestId = UUID.randomUUID().toString()
        code = ""
    }

    fun connect(session: EmailSession, host: RemoteHost) {
        if (model.selectServer(session, host)) {
            login = null // The connection now owns cleanup, including cancellation.
            dismiss()
        }
    }

    suspend fun refresh(session: EmailSession) {
        hosts = withContext(Dispatchers.IO) { auth.hosts(session) }
    }

    suspend fun join(session: EmailSession, link: InviteLink) {
        withContext(Dispatchers.IO) { AccountApi(session).accept(link) }
        refresh(session)
        hosts?.find { it.hostId == link.server }?.let { connect(session, it) }
    }

    GlassSheet(dismiss, tag = "openbot.login") { sheet ->
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val current = login
            val sent = challenge
            val full = Modifier.fillMaxWidth()
            Text(when {
                invite != null -> preview?.let { "Join ${it.server}" } ?: "Join a server"
                current == null -> "Sign in to OpenBot"
                else -> "Choose a server"
            }, style = MaterialTheme.typography.headlineSmall)
            if (invite != null && current == null) preview?.let {
                Text("You were invited as ${if (it.role == "admin") "an admin" else "a member"}. " +
                    if (it.emailBound) "Sign in with the address that the invitation was sent to." else "Sign in with your OpenBot account, or make one with your email.")
            }
            when {
                current != null -> {
                    Text(current.user.email)
                    if (invite == null) { if (hosts?.isEmpty() == true) Text("No servers with a device key yet. Add a server to this account and refresh.")
                    }
                    if (invite == null) hosts.orEmpty().forEach { host ->
                        FilledTonalButton({
                            connect(current, host)
                        }, full.heightIn(min = 56.dp), enabled = !busy) {
                            Column(full) {
                                Text(host.name, style = MaterialTheme.typography.titleMedium)
                                Text("${host.role} · ${host.hostId}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (invite == null) TextButton({ request { refresh(current) } }, enabled = !busy) { Text("Refresh servers") }
                    else Button({ request { join(current, invite) } }, full, enabled = !busy) { Text("Join and connect") }
                }
                sent != null -> {
                    Text("Enter the eight-character code sent to ${sent.email}.")
                    OutlinedTextField(code, { code = it.take(32) }, full.testTag("openbot.code"),
                        enabled = !busy, singleLine = true, label = { Text("Email code") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    Button({
                        request {
                            val verified = model.verifyEmail(auth, sent, code)
                            login = verified
                            code = ""
                            if (invite == null) refresh(verified) else join(verified, invite)
                        }
                    }, full, enabled = !busy && code.isNotBlank()) { Text(if (invite == null) "Verify and show servers" else "Verify and join") }
                    TextButton(::send, enabled = !busy && resend) { Text("Resend code") }
                    TextButton({ code = ""; challenge = null; error = null }, enabled = !busy) { Text("Change email") }
                }
                else -> {
                    OutlinedTextField(email, { email = it }, full.testTag("openbot.email"),
                        enabled = !busy, singleLine = true, label = { Text("Email address") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    Button(::send, full, enabled = !busy && email.isNotBlank() && (invite == null || preview != null)) { Text("Send code") }
                }
            }
            if (busy) LinearProgressIndicator(full)
            error?.let { Problem(it) }
            TextButton({ sheet.close {} }) { Text(if (current == null) "Cancel" else "Sign out") }
        }
    }
}
