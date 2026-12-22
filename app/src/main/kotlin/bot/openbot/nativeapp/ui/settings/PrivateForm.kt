package bot.openbot.nativeapp.ui.settings

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import bot.openbot.nativeapp.ui.common.SettingRow
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Vault
import bot.openbot.nativeapp.data.Workspace
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.*
import kotlin.coroutines.resume

@androidx.annotation.RequiresApi(30)
internal suspend fun authenticate(context: android.content.Context, action: String) =
    suspendCancellableCoroutine { result ->
        val signal = CancellationSignal()
        result.invokeOnCancellation { signal.cancel() }
        fun finish(success: Boolean) {
            if (result.isActive) result.resume(success)
        }
        BiometricPrompt.Builder(context)
            .setTitle(action)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setConfirmationRequired(true)
            .setNegativeButton("Cancel", context.mainExecutor) { _, _ -> finish(false) }
            .build().authenticate(signal, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(value: BiometricPrompt.AuthenticationResult) = finish(true)
                override fun onAuthenticationError(code: Int, text: CharSequence) = finish(false)
            })
    }

@Composable
internal fun PrivateForm(workspace: Workspace, form: VaultForm) {
    val context = LocalContext.current
    val peer by workspace.integrations.collectAsStateWithLifecycle()
    val session = peer
    if (session == null || session.offline || "vault-v1" in session.absent ||
        Build.VERSION.SDK_INT < 30 || context.getSystemService(BiometricManager::class.java)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
        if (form == VaultForm.LOGIN) SettingRow("Read only",
            "Requires a connected Team vault and strong biometrics on Android 11 or later.", Icons.Rounded.Fingerprint)
        return
    }
    val server = workspace.saved.place.id
    val key = "$server:${form.name}"
    val vault = remember { Vault(context.applicationContext) }
    var open by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<String?>(null) }
    val title = if (form == VaultForm.LOGIN) "Save login" else "Save payment card"
    SettingRow(title, saved, if (form == VaultForm.LOGIN) Icons.Rounded.Key else Icons.Rounded.CreditCard,
        onClick = { open = true }) { Icon(Icons.Rounded.Add, null) }
    if (!open) return

    val scope = rememberCoroutineScope()
    val fields = remember { mutableStateMapOf<String, String>() }
    var busy by remember { mutableStateOf(false) }
    var rememberLocal by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val validation = form.error(fields)
    LifecycleStartEffect(Unit) {
        onStopOrDispose { fields.clear(); open = false }
    }
    fun verified(action: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                if (authenticate(context, action)) {
                    ensureActive()
                    if (workspace.integrations.value === session && open) block()
                } else error = "Biometric check cancelled."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Couldn’t complete this request. Check the vault before retrying." }
            finally { busy = false }
        }
    }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = { if (!busy) open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Server vault · ${workspace.saved.shown}")
                Text("Adds an item to the server vault. Nothing is submitted to a conversation.")
                for (field in form.fields) {
                    val secret = field == form.secret
                    OutlinedTextField(fields[field].orEmpty(), {
                        if (it.length <= 1024) fields[field] = it
                    }, enabled = !busy, singleLine = true,
                        label = { Text(when (field) {
                            "nameOnCard" -> "Name on card"
                            "expiry" -> "Expiry MM/YY"
                            "website" -> "Website (https://)"
                            else -> field.replaceFirstChar { it.uppercase() }
                        }) },
                        keyboardOptions = KeyboardOptions(keyboardType = when (field) {
                            "password" -> KeyboardType.Password
                            "number" -> KeyboardType.NumberPassword
                            else -> KeyboardType.Text
                        }),
                        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
                }
                if (validation != null && fields.isNotEmpty()) Text(validation, color = MaterialTheme.colorScheme.error)
                TextButton(enabled = !busy, onClick = {
                    verified("Unlock saved details") {
                        val values = vault.autofill(key)
                        if (values == null) error = "No details saved for this bot."
                        else if (form.error(values) == null) { fields.clear(); fields.putAll(values) }
                        else error = "Saved details are invalid or expired."
                    }
                }) { Text("Fill from this phone") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(rememberLocal, { rememberLocal = it }, enabled = !busy)
                    Text("Remember on this phone for this server")
                }
                TextButton(enabled = !busy, onClick = {
                    verified("Forget saved details") { vault.rememberForm(server, key, null); fields.clear() }
                }) { Text("Forget phone copy") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator()
            }
        },
        confirmButton = {
            Button(enabled = !busy && validation == null, onClick = {
                verified("Save to ${workspace.saved.shown.take(48)}") {
                    val values = fields.toMap()
                    session.savePrivateItem(form, values)
                    saved = "Saved to the server vault"
                    if (rememberLocal) {
                        try { vault.rememberForm(server, key, values) }
                        catch (_: java.io.IOException) { saved = "Saved on the server. Phone copy failed." }
                    }
                    open = false
                }
            }) { Text("Verify and save") }
        },
        dismissButton = { TextButton({ open = false }, enabled = !busy) { Text("Cancel") } },
    )
}
