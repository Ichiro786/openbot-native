package bot.openbot.nativeapp.ui.computer

import android.Manifest
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.chat.phoneLocation
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.SettingRow
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the page last told the person who uses it. */
internal class PageNotes {
    var menu by mutableStateOf<BrowserNote.Menu?>(null)
    var dialog by mutableStateOf<BrowserNote.Dialog?>(null)
    var files by mutableStateOf<BrowserNote.Files?>(null)
    var problem by mutableStateOf<String?>(null)
    var cutting = false
    var onCopied: (String?) -> Unit = {}

    fun take(note: BrowserNote) {
        when (note) {
            is BrowserNote.Copied -> onCopied(note.text)
            BrowserNote.TooLong -> { cutting = false; onCopied(null) }
            is BrowserNote.Menu -> menu = note
            is BrowserNote.Dialog -> dialog = note.takeIf { it.id != null }
            is BrowserNote.Files -> { files = note.takeIf { it.id != null }; if (note.failed) problem = "The page couldn't take the files." }
        }
    }
    fun clear() { menu = null; dialog = null; files = null; cutting = false }
}

@Composable
internal fun PageNotesView(notes: PageNotes, ws: Workspace, tab: BrowserTab, send: (List<JsonObject>) -> Unit, copy: (String) -> Unit, paste: () -> Unit, copyFromPage: () -> Unit, act: (String) -> Unit) {
    val snackbar = LocalSnackbar.current
    notes.problem?.let { text -> LaunchedEffect(text) { notes.problem = null; snackbar.showSnackbar(text) } }
    notes.menu?.let { menu ->
        val shut = { notes.menu = null }
        GlassSheet(shut, "browser.page.menu") { sheet ->
            @Composable fun Row(title: String, run: () -> Unit) = SettingRow(title, null, onClick = { sheet.close { shut(); run() } })
            if (menu.items.isEmpty()) {
                Row("Previous page") { act("back") }
                Row("Next page") { act("forward") }
                Row("Reload") { act("reload") }
            }
            for (item in menu.items) when (item) {
                "copy-link" -> menu.link?.let { link -> Row("Copy the link") { copy(link) } }
                "copy-image-address" -> menu.image?.let { link -> Row("Copy the picture's address") { copy(link) } }
                "cut" -> Row("Cut") { notes.cutting = true; copyFromPage() }
                "copy" -> Row("Copy") { copyFromPage() }
                "paste" -> Row("Paste") { paste() }
                "select-all" -> Row("Select everything") { send(browserKey("a", true, META)) }
            }
        }
    }
    notes.dialog?.let { dialog ->
        fun answer(yes: Boolean) { notes.dialog = null; send(listOf(buildJsonObject { put("type", "dialog"); put("id", dialog.id); put("accept", yes) })) }
        GlassDialog("${tab.host ?: "The page"} says", dialog.message, { answer(false) }, DialogAction("OK") { answer(true) }, if (dialog.asks) DialogAction("Cancel") { answer(false) } else null, tag = "browser.page.dialog")
    }
    notes.files?.let { PageFiles(it, ws, tab, send, notes) }
}

/** The page asks for files. The person picks them on the phone; they go to the server first and then to the page. */
@Composable
private fun PageFiles(ask: BrowserNote.Files, ws: Workspace, tab: BrowserTab, send: (List<JsonObject>) -> Unit, notes: PageNotes) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(ask) { mutableStateOf(false) }
    fun answer(ids: List<String>) {
        if (notes.files === ask) notes.files = null
        send(listOf(buildJsonObject { put("type", "files"); put("id", ask.id); put("attachmentIds", JsonArray(ids.map(::JsonPrimitive))) }))
    }
    fun take(uris: List<Uri>) {
        if (uris.isEmpty()) return
        busy = true
        scope.launch {
            val sent = mutableListOf<String>()
            try {
                for (uri in uris.take(10)) {
                    val resolver = context.contentResolver
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file"
                    val mime = resolver.getType(uri) ?: "application/octet-stream"
                    val copy = java.io.File.createTempFile("page", null, context.cacheDir)
                    try {
                        withContext(Dispatchers.IO) { checkNotNull(resolver.openInputStream(uri)).use { from -> copy.outputStream().use { from.copyTo(it) } } }
                        if (copy.length() !in 1..100L * 1024 * 1024) throw BrowserFailure("$name is empty or larger than 100 MB.")
                        sent += ws.uploadAttachment(name, mime, copy) {}.path
                    } finally { copy.delete() }
                }
                // The page may have closed its question while the files were on their way.
                if (notes.files === ask) answer(sent) else sent.forEach(ws::discardAttachment)
            } catch (e: CancellationException) { sent.forEach(ws::discardAttachment); throw e }
            catch (e: Exception) { sent.forEach(ws::discardAttachment); busy = false; notes.problem = (e as? BrowserFailure)?.message ?: browserError(e) }
        }
    }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { take(listOfNotNull(it)) }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { take(it) }
    val types = remember(ask) { chooserTypes(ask.accept) { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) } }
    GlassDialog(if (busy) "Sending the files…" else "${tab.host ?: "The page"} asks for ${if (ask.many) "files" else "a file"}", { answer(emptyList()) },
        DialogAction("Choose", enabled = !busy) { if (ask.many) many.launch(types) else one.launch(types) }, DialogAction("Cancel") { answer(emptyList()) }, tag = "browser.page.files", dismissible = !busy) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Text("The page gets only what you choose.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A site can ask where you are or for a name and password. Whoever watches the tab can answer, in control or not. */
@Composable
internal fun SiteQuestions(peer: IntegrationSession, tab: BrowserTab) {
    val revision by peer.browserAsks.collectAsStateWithLifecycle()
    var asks by remember(peer) { mutableStateOf<BrowserAsks?>(null) }
    var again by remember { mutableIntStateOf(0) }
    val snackbar = LocalSnackbar.current
    LaunchedEffect(peer, revision, again) { try { asks = peer.browserAsks() } catch (e: CancellationException) { throw e } catch (_: Exception) { /* The next event reads them again. */ } }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun run(block: suspend () -> Unit) {
        busy = true
        scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(browserError(e)) } finally { busy = false; again++ }
        }
    }
    val place = asks?.places?.firstOrNull { it.tab == tab.id }
    val signIn = asks?.signIns?.firstOrNull { it.tab == tab.id }
    if (place != null) PlaceQuestion(peer, place, busy, ::run)
    else if (signIn != null) SignInQuestion(peer, signIn, busy, ::run)
}

@Composable
private fun PlaceQuestion(peer: IntegrationSession, ask: PlaceAsk, busy: Boolean, run: (suspend () -> Unit) -> Unit) {
    val context = LocalContext.current
    var always by remember(ask.id) { mutableStateOf(false) }
    fun share() = run {
        val place = phoneLocation(context) ?: throw BrowserFailure("The phone couldn't find its location. Check that location is on.")
        peer.answerPlace(ask, Triple(place.latitude, place.longitude, if (place.hasAccuracy()) place.accuracy.toDouble() else null), always)
    }
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) share() else run { throw BrowserFailure("Allow location for this app in Android settings to share it.") }
    }
    GlassDialog("${ask.site} wants to know where you are", { run { peer.answerPlace(ask, null) } }, DialogAction("Share", enabled = !busy) {
        val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (permissions.any { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) share() else allow.launch(permissions)
    }, DialogAction("Don't share", enabled = !busy) { run { peer.answerPlace(ask, null) } }, tag = "browser.place", dismissible = !busy) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("The site runs in the server's browser. Sharing gives it this phone's place.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(always, { always = it }); Text("Always share with this site") }
        }
    }
}

@Composable
private fun SignInQuestion(peer: IntegrationSession, ask: SignInAsk, busy: Boolean, run: (suspend () -> Unit) -> Unit) {
    var name by remember(ask.tab, ask.origin) { mutableStateOf("") }
    var password by remember(ask.tab, ask.origin, ask.refused) { mutableStateOf("") }
    GlassDialog("Sign in to ${browserHost(ask.origin) ?: ask.origin}", { run { peer.cancelSignIn(ask) } }, DialogAction("Sign in", enabled = !busy && name.isNotEmpty()) { run { peer.answerSignIn(ask, name, password) } },
        DialogAction("Cancel", enabled = !busy) { run { peer.cancelSignIn(ask) } }, tag = "browser.http.signin", dismissible = !busy, scrollBody = true) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ask.refused) Text("The site didn't accept that name and password.", color = MaterialTheme.colorScheme.error)
            if (ask.origin.startsWith("http:")) Text("This site has no encryption. Others on its network could read what you type here.", color = MaterialTheme.colorScheme.error)
            OutlinedTextField(name, { name = it.take(1_024) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, shape = RoundedCornerShape(24.dp))
            OutlinedTextField(password, { password = it.take(4_096) }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true, shape = RoundedCornerShape(24.dp),
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
        }
    }
}
