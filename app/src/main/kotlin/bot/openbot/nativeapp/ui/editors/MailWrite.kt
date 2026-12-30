package bot.openbot.nativeapp.ui.editors

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.LocalModel
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.data.Upload
import bot.openbot.nativeapp.ui.chat.ComposerState
import bot.openbot.nativeapp.ui.chat.attach
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

private const val UNDO_SECONDS = 5

/** Writes a new mail, an answer, a forward, or goes on with a draft. What is written goes to the server's drafts on its own. */
@Composable
internal fun MailWritePage(ws: Workspace, peer: IntegrationSession, mode: String, target: String, back: () -> Unit) {
    val (first, refs) = remember(target) { mailTarget(target) } ?: return Empty("Nothing to write on", "Open the mail from the list again.")
    val desk = rememberMailDesk(peer)
    val model = LocalModel.current
    val snackbar = LocalSnackbar.current
    val context = LocalContext.current
    var box by remember(peer) { mutableStateOf<MailOverview?>(null) }
    var library by remember(peer) { mutableStateOf<MailLibrary?>(null) }
    var ready by rememberSaveable { mutableStateOf(false) }
    var account by rememberSaveable { mutableStateOf(first) }
    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    var cc by rememberSaveable { mutableStateOf("") }
    var bcc by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(false) }
    var subject by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable { mutableStateOf("") }
    var signature by rememberSaveable { mutableStateOf<String?>(null) }
    var style by rememberSaveable { mutableStateOf<String?>(null) }
    var kept by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf<String?>(null) }
    var savedIn by rememberSaveable { mutableStateOf(first) }
    var answers by rememberSaveable { mutableStateOf<String?>(null) }
    var locked by rememberSaveable { mutableStateOf(false) }
    val uploads = remember { ComposerState() }
    val lock = remember { Mutex() }
    var left by remember { mutableIntStateOf(0) }
    val gone = remember { mutableStateOf(false) }
    val done = remember { mutableStateOf(false) }

    fun MailRef.packed() = json().toString()
    fun String.unpacked() = Json.parseToJsonElement(this).jsonObject.let { MailRef(it.string("folderPath"), it.count("uid")) }
    fun fill(row: MailDraft) {
        account = row.account; from = row.from; to = row.to.joinToString(", "); cc = row.cc.joinToString(", "); bcc = row.bcc.joinToString(", ")
        more = cc.isNotEmpty() || bcc.isNotEmpty(); subject = row.subject; text = row.text; answers = row.replyTo?.packed()
    }
    LaunchedEffect(peer) {
        val all = desk.read { peer.mailOverview() } ?: return@LaunchedEffect
        box = all
        if (peer.can("email-templates-v1")) library = desk.read { peer.mailLibrary() }
        if (ready) return@LaunchedEffect
        val owner = all.accounts.find { it.id == first } ?: all.accounts.firstOrNull() ?: return@LaunchedEffect
        val thread = if (refs.isEmpty()) emptyList() else desk.read { peer.mailThread(owner.id, refs) } ?: return@LaunchedEffect
        when (mode) {
            "reply", "all" -> fill(mailReply(owner, thread, mode == "all"))
            "forward" -> thread.firstOrNull()?.let { fill(mailForward(owner, it)) }
            "draft" -> thread.lastOrNull { it.draft }?.let { row ->
                fill(MailDraft(owner.id, row.from.address.takeIf(owner::owns) ?: owner.address, row.to.map { it.address }, row.cc.map { it.address }, row.bcc.map { it.address }, row.subject, row.text, null))
                // A draft with files or its own look would lose them if it was written again here.
                if (row.files.isNotEmpty() || row.cut || row.styled) locked = true else { saved = row.ref.packed(); savedIn = owner.id }
            }
            else -> { account = owner.id; from = owner.address }
        }
        if (mode != "draft") {
            signature = library?.defaults?.get(owner.id)
            library?.signatures?.find { it.id == signature }?.let { text = if (mode == "forward") signed("", it.text) + text else signed(text, it.text) }
        }
        kept = listOf(account, from, to, cc, bcc, subject, text).joinToString("\u0000")
        ready = true
    }
    val owner = box?.accounts?.find { it.id == account }
    fun tail() = library?.signatures?.find { it.id == signature }?.text.orEmpty()
    val signText = tail()
    fun draft() = MailDraft(account, from.trim(), mailAddresses(to), mailAddresses(cc), mailAddresses(bcc), subject.trim(), text, answers?.unpacked(), saved?.unpacked(), uploads.uploads.mapNotNull { it.path },
        style?.let { Json.parseToJsonElement(it).jsonObject }, signature?.takeIf { id -> library?.signatures?.find { it.id == id }?.card != null && tail().isNotBlank() && text.endsWith(signed("", tail())) })
    val print = listOf(account, from, to, cc, bcc, subject, text).joinToString("\u0000")
    fun drafts() = peer.can("email-drafts-v1") && !locked
    suspend fun keep() = lock.withLock {
        val now = listOf(account, from, to, cc, bcc, subject, text).joinToString("\u0000")
        if (!drafts() || done.value || now == kept || !isMailAddress(from.trim())) return@withLock
        val row = draft()
        // An address that isn't finished yet would make the server refuse the draft.
        val clean = row.copy(to = row.to.filter(::isMailAddress), cc = row.cc.filter(::isMailAddress), bcc = row.bcc.filter(::isMailAddress), saved = row.saved.takeIf { savedIn == account })
        val old = saved?.takeIf { savedIn != account }?.unpacked()
        val oldIn = savedIn
        saved = peer.saveMailDraft(clean).packed(); savedIn = account; kept = now
        if (old != null) try { peer.deleteMailDraft(oldIn, old) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
    LaunchedEffect(print, ready) {
        if (!ready || !drafts() || print == kept) return@LaunchedEffect
        delay(3000)
        try { keep() } catch (e: CancellationException) { throw e } catch (_: Exception) { /* Tried again with the next change and when the page closes. */ }
    }
    fun deliver() {
        left = 0
        if (done.value) return
        done.value = true
        desk.busy = true
        val row = draft()
        val stale = saved?.takeIf { savedIn != account }?.unpacked()
        val staleIn = savedIn
        model.viewModelScope.launch {
            try {
                lock.withLock { peer.sendMail(row.copy(saved = row.saved.takeIf { stale == null })) }
                if (stale != null) try { peer.deleteMailDraft(staleIn, stale) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                if (!gone.value) back()
                snackbar.showSnackbar("Mail sent")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                done.value = false
                desk.busy = false
                desk.problem = mailProblem(e)
                if (gone.value) {
                    kept = ""
                    try { keep() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                    snackbar.showSnackbar("Not sent. ${mailProblem(e)}" + if (drafts()) " It is in Drafts." else "")
                }
            }
        }
    }
    LaunchedEffect(left) { if (left > 0) { delay(1000); if (left == 1) deliver() else left -= 1 } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (left > 0) deliver() else if (ready) model.viewModelScope.launch { try { keep() } catch (e: CancellationException) { throw e } catch (_: Exception) { } } }
    DisposableEffect(Unit) {
        onDispose {
            gone.value = true
            if (left > 0) deliver() else if (ready && !done.value) model.viewModelScope.launch { try { keep() } catch (e: CancellationException) { throw e } catch (_: Exception) { snackbar.showSnackbar("This draft couldn’t be saved on the server.") } }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.take(10 - uploads.uploads.size).forEach { model.viewModelScope.attach(context.applicationContext, ws, uploads, it, snackbar) }
    }
    if (!ready || owner == null) { Column { MailNote(desk); if (desk.problem == null) SettingsSkeleton(6) }; return }
    val bad = listOf(to, cc, bcc).flatMap(::mailAddresses).filterNot(::isMailAddress)
    val waiting = uploads.uploads.any { it.path == null }
    val editable = left == 0 && !done.value
    Column(Modifier.fillMaxSize()) {
        MailNote(desk)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
            if (locked) Hint("This draft has files or a design from another program. Sending from here leaves them out, and the draft stays as it is.")
            else if (!peer.can("email-drafts-v1")) Hint("This server can’t keep drafts. Send the mail before you leave this page.")
            if (box?.accounts.orEmpty().size > 1 && answers == null) PickRow("Account", box?.accounts.orEmpty().map { it.id to it.address }, account) { id ->
                account = id
                box?.accounts?.find { it.id == id }?.let { from = it.address }
                val next = library?.defaults?.get(id)
                text = resigned(text, signText, library?.signatures?.find { it.id == next }?.text.orEmpty()); signature = next
            }
            if (owner.catchAll) MailField("From", from, editable) { from = it }
            else if (owner.aliases.isNotEmpty()) PickRow("From", (listOf(owner.address) + owner.aliases).map { it to it }, from) { from = it }
            MailField("To", to, editable) { to = it }
            if (more) { MailField("Cc", cc, editable) { cc = it }; if (peer.can("email-bcc-v1")) MailField("Bcc", bcc, editable) { bcc = it } }
            else TextButton({ more = true }) { Text(if (peer.can("email-bcc-v1")) "Cc and Bcc" else "Cc") }
            OutlinedTextField(subject, { subject = it.replace('\n', ' ').take(1000) }, Modifier.fillMaxWidth(), enabled = editable, label = { Text("Subject") }, shape = RoundedCornerShape(24.dp))
            OutlinedTextField(text, { text = it.take(200_000) }, Modifier.fillMaxWidth().heightIn(min = 220.dp), enabled = editable, label = { Text("Your mail") }, shape = RoundedCornerShape(24.dp))
            if (peer.can("email-suggest-v1")) MailHelp(peer, desk, account, refs, from, { if (signText.isNotBlank()) text.removeSuffix(signed("", signText)) else text }, editable) { text = if (signText.isBlank()) it else signed(it, signText) }
            library?.let { shelf ->
                if (shelf.signatures.isNotEmpty()) PickRow("Signature", listOf<Pair<String?, String>>(null to "None") + shelf.signatures.map { it.id to it.name }, signature) { id ->
                    text = resigned(text, signText, shelf.signatures.find { it.id == id }?.text.orEmpty()); signature = id
                }
                PickRow("Design", listOf<Pair<String?, String>>(null to "Plain") + mailDesigns.map { (key, name) -> "design:$key" to name } + shelf.templates.map { it.id to it.name },
                    style?.let { chosen -> shelf.templates.find { it.style.toString() == chosen }?.id ?: "design:" + Json.parseToJsonElement(chosen).jsonObject.text("design") }) { key ->
                    val template = shelf.templates.find { it.id == key }
                    style = when { key == null -> null; template != null -> template.style.toString(); else -> mailStyle(key.removePrefix("design:")).toString() }
                    if (template != null) {
                        if (text.removeSuffix(signed("", signText)).isBlank()) text = signed(template.text, signText)
                        if (subject.isBlank()) subject = template.subject
                    }
                }
            }
            uploads.uploads.forEach { file: Upload ->
                SettingRow(file.name, file.failed ?: if (file.path == null) "Uploading…" else bytes(file.size.toLong()), Icons.Rounded.AttachFile) {
                    IconButton({ uploads.uploads.removeAll { it.id == file.id }; file.path?.let(ws::discardAttachment) }) { Icon(Icons.Rounded.Close, "Remove ${file.name}") }
                }
            }
            if (bad.isNotEmpty() && !desk.busy) Hint("Not a mail address: ${bad.joinToString()}")
            Spacer(Modifier.height(8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp)) {
            if (left > 0) {
                Text("Sending in $left s", Modifier.weight(1f).padding(top = 12.dp))
                OutlinedButton({ left = 0 }) { Text("Undo") }
                Button({ deliver() }) { Text("Now") }
            } else {
                if (peer.can("email-files-v1")) FilledTonalIconButton({ picker.launch(arrayOf("*/*")) }, enabled = editable && uploads.uploads.size < 10) { Icon(Icons.Rounded.AttachFile, "Attach files") }
                if (saved != null) FilledTonalIconButton({
                    desk.act { done.value = true; try { lock.withLock { peer.deleteMailDraft(savedIn, checkNotNull(saved).unpacked()) } } catch (e: Exception) { done.value = false; throw e }; back() }
                }, enabled = editable && !desk.busy) { Icon(Icons.Rounded.Delete, "Delete this draft") }
                Button({ left = UNDO_SECONDS }, Modifier.weight(1f), enabled = editable && !desk.busy && !waiting && bad.isEmpty() && mailAddresses(to).isNotEmpty() && owner.owns(from) && (mailAddresses(to) + mailAddresses(cc) + mailAddresses(bcc)).distinctBy { it.lowercase() }.size <= 50) {
                    Icon(Icons.Rounded.Send, null); Spacer(Modifier.width(8.dp)); Text(if (waiting) "Uploading…" else if (done.value) "Sending…" else "Send")
                }
            }
        }
    }
}

@Composable
private fun MailField(label: String, value: String, enabled: Boolean, change: (String) -> Unit) =
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), enabled = enabled, label = { Text(label) }, shape = RoundedCornerShape(24.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))

/** Suggested answers, and the written text in another tone. The text before stays one tap away. */
@Composable
private fun MailHelp(peer: IntegrationSession, desk: MailDesk, account: String, refs: List<MailRef>, from: String, text: () -> String, enabled: Boolean, use: (String) -> Unit) {
    var replies by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var before by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<String?>(null) }
    fun rewrite(kind: String, how: String = "") = desk.act {
        val old = text()
        val answer = peer.suggestMail(account, refs, from, how, old.take(20_000), kind).firstOrNull() ?: throw RpcFailure.Http(400, "No other version came back.")
        before = old
        use(answer.second)
    }
    if (refs.isEmpty()) {
        // The server rewrites with the conversation in view, so a new mail is only cleaned up.
        if (text().isNotBlank()) TextButton({ desk.act { val old = text(); val better = peer.tidyMail(old.take(20_000)); before = old; use(better) } }, enabled = enabled && !desk.busy) { Text("Tidy this text") }
    } else Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        AssistChip({ asking = "reply" }, { Text("Suggest an answer") }, enabled = enabled && !desk.busy, leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) })
        if (text().isNotBlank()) {
            listOf("improve" to "Improve", "shorter" to "Shorter", "friendlier" to "Friendlier", "formal" to "More formal").forEach { (kind, label) -> AssistChip({ rewrite(kind) }, { Text(label) }, enabled = enabled && !desk.busy) }
            AssistChip({ asking = "custom" }, { Text("Tell it how") }, enabled = enabled && !desk.busy)
        }
    }
    before?.let { old -> TextButton({ use(old); before = null }) { Text("Bring back what I wrote") } }
    replies.forEach { (label, reply) -> SettingRow(label, reply.take(160), Icons.Rounded.AutoAwesome, onClick = { before = text().ifBlank { null }; use(reply); replies = emptyList() }) }
    when (asking) {
        "reply" -> TextDialog("Suggest an answer", "", "What should it say?", 2000, { asking = null }, "Suggest", multi = true, blank = true, note = "Leave it empty for a few ideas.") { how -> desk.act { replies = peer.suggestMail(account, refs, from, how, "", null) } }
        "custom" -> TextDialog("Change the text", "", "How should it change?", 2000, { asking = null }, "Change", multi = true) { how -> rewrite("custom", how) }
    }
}
