package bot.openbot.nativeapp.ui.editors

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Vault
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.settings.authenticate
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Keeps secrets out of screenshots and the list of recent apps. */
@Composable
internal fun PrivateScreen() {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val before = (activity?.window?.attributes?.flags ?: 0) and flag != 0
        activity?.window?.addFlags(flag)
        onDispose { if (!before) activity?.window?.clearFlags(flag) }
    }
}

private fun strong(context: android.content.Context) = android.os.Build.VERSION.SDK_INT >= 30 &&
    context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
        .canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG) == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS

@Composable
internal fun Panel.vaultPage(server: String) {
    PrivateScreen()
    var editing by remember { mutableStateOf<VaultItem?>(null) }
    var adding by remember { mutableStateOf<VaultKind?>(null) }
    val kind = editing?.kind ?: adding
    if (kind != null) return vaultEditor(server, kind, editing) { editing = null; adding = null }
    load({ vaultItems() }) { vault ->
        if (vault.status == "unavailable") return@load Hint("The server can’t open its vault now. Its keychain may be locked.")
        if (vault.status == "unreadable") {
            Hint("The server can’t read this vault any more. You can start with an empty one.")
            return@load action("Start a new vault", warning = "This permanently removes every saved item.") { resetVault() }
        }
        Hint("Agents use these without seeing the secrets. They fill them in on websites and programs for you.")
        for (group in VaultKind.entries) {
            if (group == VaultKind.API_KEY && api.vaultVersion < 2) continue
            val rows = vault.items.filter { it.kind == group }
            SectionLabel(when (group) { VaultKind.LOGIN -> "Logins"; VaultKind.CARD -> "Cards"; VaultKind.CONTACT -> "Contacts"; VaultKind.API_KEY -> "API keys" })
            if (rows.isNotEmpty()) records(rows) { item ->
                SettingRow(item.title, listOfNotNull(item.detail.ifBlank { null }, item.agents?.let { if (it.isEmpty()) "No agents" else "${it.size} agent${if (it.size == 1) "" else "s"}" }, item.addedBy?.let { "added by $it" }).joinToString(" · ").ifEmpty { null },
                    icon(group), onClick = { editing = item })
            }
            SettingRow("Add ${group.label.replaceFirstChar { if (group == VaultKind.API_KEY) it else it.lowercaseChar() }}", icon = Icons.Rounded.Add, onClick = { adding = group })
        }
        if (api.has("vault-import-v1")) importLogins()
    }
}

private fun icon(kind: VaultKind) = when (kind) {
    VaultKind.LOGIN -> Icons.Rounded.Key
    VaultKind.CARD -> Icons.Rounded.CreditCard
    VaultKind.CONTACT -> Icons.Rounded.ContactMail
    VaultKind.API_KEY -> Icons.Rounded.Code
}

@Composable
private fun Panel.importLogins() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var csv by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            csv = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { input ->
                    val bytes = ByteArray(VAULT_IMPORT_BYTES + 1)
                    var count = 0
                    while (count < bytes.size) { val read = input.read(bytes, count, bytes.size - count); if (read < 0) break; count += read }
                    if (count in 1..VAULT_IMPORT_BYTES) String(bytes, 0, count) else null
                } }.getOrNull()
            }
            if (csv == null) result = "Choose a CSV file of up to 256 KB."
        }
    }
    SectionLabel("Import")
    SettingRow("Import logins", "From a CSV file that a browser or password manager exported", Icons.Rounded.UploadFile, onClick = { pick.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) })
    result?.let { Hint(it) }
    csv?.let { text ->
        GlassDialog("Import logins?", "The file goes to the server’s vault. Delete it from this phone afterwards, because anyone can read it.", { csv = null },
            DialogAction("Import") {
                csv = null
                scope.launch {
                    result = try { api.importVault(text).let { (added, skipped) -> "$added imported" + if (skipped > 0) ", $skipped skipped" else "" } }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { integrationError(e) }
                    delay(2_500)
                    reload()
                }
            }, DialogAction("Cancel") { csv = null })
    }
}

@Composable
private fun secret(label: String, value: String, saved: Boolean, number: Boolean = false, change: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = { if (saved) Text("Saved. Type to replace it.") }, singleLine = true, shape = RoundedCornerShape(24.dp),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (number) KeyboardType.NumberPassword else KeyboardType.Password),
        trailingIcon = { IconButton({ visible = !visible }) { Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (visible) "Hide" else "Show") } })
}

@Composable
private fun Panel.vaultEditor(server: String, kind: VaultKind, before: VaultItem?, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = api.vaultVersion
    val values = remember { mutableStateMapOf<String, String>().apply { before?.fields?.let(::putAll) } }
    var agents by remember { mutableStateOf(before?.agents) }
    var sites by remember { mutableStateOf(before?.sites.orEmpty().joinToString("\n")) }
    var spends by remember { mutableStateOf(before?.limit != null) }
    var payment by remember { mutableStateOf(((before?.limit?.payment ?: 5_000) / 100.0).toString().removeSuffix(".0")) }
    var day by remember { mutableStateOf(((before?.limit?.day ?: 10_000) / 100.0).toString().removeSuffix(".0")) }
    var shown by remember { mutableStateOf<Pair<String, String>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var copy by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(onBack = close)
    fun set(key: String, value: String) { values[key] = value }
    SectionLabel(before?.title ?: "New ${kind.label}")
    when (kind) {
        VaultKind.LOGIN -> {
            field("Website", values["website"].orEmpty(), 512) { set("website", it) }
            field("Username or email", values["username"].orEmpty(), 512) { set("username", it) }
            secret("Password", values["password"].orEmpty(), before != null) { set("password", it) }
            if (version >= 3) secret("Two-step setup key (optional)", values["twoStepKey"].orEmpty(), before?.twoStep == true) { set("twoStepKey", it) }
            field("Notes", values["notes"].orEmpty(), 4_096, true) { set("notes", it) }
        }
        VaultKind.CARD -> {
            field("Label", values["label"].orEmpty(), 512) { set("label", it) }
            field("Name on card", values["nameOnCard"].orEmpty(), 512) { set("nameOnCard", it) }
            secret("Card number", values["number"].orEmpty(), before != null, true) { set("number", it.filter(Char::isDigit)) }
            field("Expiry (MM/YY)", values["expiry"].orEmpty(), 5) { set("expiry", it) }
            secret("Security code", values["securityCode"].orEmpty(), before != null, true) { set("securityCode", it.filter(Char::isDigit).take(4)) }
            load({ vaultItems().items.filter { it.kind == VaultKind.CONTACT } }) { contacts ->
                if (contacts.isNotEmpty()) PickRow("Billing address", listOf("" to "None") + contacts.map { it.id to it.title }, values["billingContactId"].orEmpty()) { set("billingContactId", it) }
            }
            if (version >= 5) {
                toggle("Pay small amounts without asking", spends) { spends = it }
                if (spends) {
                    field("Most for one payment, in US dollars", payment, 9) { payment = it }
                    field("Most for one day, in US dollars", day, 9) { day = it }
                    field("On these websites, one on each line", sites, 8_000, true) { sites = it }
                    Hint("Other websites and larger payments still ask you in the chat.")
                } else Hint("Every payment asks you in the chat first.")
            }
        }
        VaultKind.CONTACT -> for ((key, label) in listOf("label" to "Label", "fullName" to "Full name", "email" to "Email", "phone" to "Phone", "address" to "Address", "address2" to "Address line 2",
            "city" to "City", "region" to "State or region", "postalCode" to "Postal code", "country" to "Country code, such as IN")) field(label, values[key].orEmpty(), 512) { set(key, it) }
        VaultKind.API_KEY -> {
            field("Name, such as SERVICE_KEY", values["name"].orEmpty(), 64) { set("name", it.uppercase()) }
            secret("Key", values["key"].orEmpty(), before != null) { set("key", it.trim()) }
            field("Notes", values["notes"].orEmpty(), 4_096, true) { set("notes", it) }
        }
    }
    if (version >= 4) {
        SectionLabel("Who may use it")
        toggle("Every agent", agents == null) { agents = if (it) null else emptyList() }
        val chosen = agents
        if (chosen != null) load({ agents() }) { rows ->
            records(rows) { row ->
                val id = row.string("id")
                toggle(row.string("name"), id in chosen) { on -> agents = if (on) chosen + id else chosen - id }
            }
        }
    }
    val phoneForm = when (kind) { VaultKind.LOGIN -> VaultForm.LOGIN; VaultKind.CARD -> VaultForm.CARD; else -> null }
    if (phoneForm != null && strong(context)) toggle("Also keep a copy on this phone, to fill in requests", copy) { copy = it }
    val limit = if (kind == VaultKind.CARD && spends) CardLimit(cents(payment) ?: 0, cents(day) ?: 0) else null
    val ready = remember(values.toMap(), agents, limit) { runCatching { vaultBody(version, kind, before, values.toMap(), agents, emptyList(), limit) }.isSuccess }
    action("Save", ready) {
        val typed = values.toMap()
        saveVault(kind, before, typed, agents, sites.lines().map(String::trim).filter(String::isNotEmpty).distinct().take(100), limit)
        if (copy && phoneForm != null) {
            val fields = typed.filterKeys { it in phoneForm.fields }
            if (phoneForm.error(fields) == null) Vault(context.applicationContext).rememberForm(server, "$server:${phoneForm.name}", fields)
        }
    }
    if (before != null && (before.hasSecret || before.twoStep)) {
        SectionLabel("Secrets")
        fun reveal(field: String, label: String) {
            scope.launch {
                failure = null
                if (strong(context) && !(android.os.Build.VERSION.SDK_INT >= 30 && authenticate(context, "Show $label"))) return@launch
                try { shown = label to api.revealVault(before.id, field) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { failure = integrationError(e) }
            }
        }
        for ((field, label) in when (kind) {
            VaultKind.LOGIN -> listOf("password" to "Password")
            VaultKind.CARD -> listOf("number" to "Card number", "securityCode" to "Security code")
            VaultKind.API_KEY -> listOf("key" to "API key")
            VaultKind.CONTACT -> emptyList()
        }) SettingRow("Show ${label.replaceFirstChar { if (it == 'A') it else it.lowercaseChar() }}", icon = Icons.Rounded.Visibility, onClick = { reveal(field, label) })
        if (before.twoStep) twoStepCode(before.id)
        failure?.let { Hint(it) }
    }
    shown?.let { (label, value) -> SecretValue(label, value) { shown = null } }
    if (before != null) action("Delete", warning = "Permanently delete ${before.title} from the vault? Agents can’t use it any more.") { deleteVault(before.id) }
    TextButton(close, enabled = !busy) { Text("Cancel") }
}

@Composable
private fun SecretValue(label: String, value: String, close: () -> Unit) {
    val context = LocalContext.current
    GlassDialog(label, close, DialogAction("Copy") { copySecret(context, label, value); close() }, DialogAction("Close", onClick = close), scrollBody = true) {
        androidx.compose.foundation.text.selection.SelectionContainer { Text(value, style = MaterialTheme.typography.bodyLarge) }
    }
}

/** Android 13 and later keep a sensitive copy out of the clipboard preview. */
internal fun copySecret(context: android.content.Context, label: String, value: String) {
    val clip = android.content.ClipData.newPlainText(label, value)
    if (android.os.Build.VERSION.SDK_INT >= 33) clip.description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
    context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
}

@Composable
private fun Panel.twoStepCode(id: String) {
    val context = LocalContext.current
    var code by remember { mutableStateOf<VaultCode?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(id) {
        while (true) {
            now = System.currentTimeMillis()
            if ((code?.until ?: 0) <= now) try { code = api.vaultCodes(now)[id] }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { code = null; delay(10_000) }
            delay(1_000)
        }
    }
    val shown = code
    SettingRow("Two-step code", shown?.let { "${it.code.chunked(3).joinToString(" ")} · ${((it.until - now) / 1_000).coerceAtLeast(0)} s left" } ?: "Loading…", Icons.Rounded.Timer,
        onClick = shown?.let { { copySecret(context, "Two-step code", it.code) } }) { if (shown != null) Icon(Icons.Rounded.ContentCopy, "Copy") }
}
