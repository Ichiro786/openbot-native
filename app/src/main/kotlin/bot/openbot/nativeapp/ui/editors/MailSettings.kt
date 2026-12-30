package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.settings.RelayReturn
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*

@Composable
internal fun MailAccountsPage(peer: IntegrationSession, revision: Long, navigate: (String) -> Unit) {
    val desk = rememberMailDesk(peer)
    var enabled by remember(peer) { mutableStateOf<Boolean?>(null) }
    var box by remember(peer) { mutableStateOf<MailOverview?>(null) }
    var removing by remember { mutableStateOf<MailAccount?>(null) }
    LaunchedEffect(peer, revision) { enabled = desk.read { peer.mailEnabled() } ?: enabled; if (enabled == true) desk.read { peer.mailOverview() }?.let { box = it } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        MailNote(desk)
        enabled?.let { on -> toggle("Mail on this server", on) { desk.act { enabled = peer.setMailEnabled(it); if (!it) box = null } } } ?: SettingsSkeleton(2)
        if (enabled == true) {
            Hint("Every member of this server can read these mailboxes and send from them.")
            box?.accounts?.forEach { row ->
                SettingRow(row.address, listOfNotNull(row.name.ifBlank { null }, if (row.id == box?.default) "default" else null, row.error?.let { mailErrors[it] ?: "Can’t connect" }).joinToString(" · "), onClick = { navigate(Routes.editors("mail-account", row.id)) }, leading = { Dot(row.hue) }) {
                    IconButton({ removing = row }) { Icon(Icons.Rounded.Delete, "Remove ${row.address}") }
                }
            }
            val count = box?.accounts?.size
            if (count == 0 || count != null && count < 10 && peer.can("email-multi-account-v1")) SettingRow("Connect an account", icon = Icons.Rounded.Add, onClick = { navigate(Routes.editors("mail-account")) })
            if ((count ?: 0) > 1) box?.let { all -> PickRow("Default account", listOf<Pair<String?, String>>(null to "None") + all.accounts.map { it.id to it.address }, all.default) { id -> desk.act { peer.changeMail("default-account") { put("accountId", id) } } } }
        }
    }
    removing?.let { row -> AskDialog("Remove ${row.address}?", "Its mail, sorting and drafts leave this server. The mail stays at the provider.", "Remove", { removing = null }) { desk.act { peer.removeMailAccount(row.id) } } }
}

/** Connects an account, or changes one. The password goes to the server and is never kept on the phone. */
@Composable
internal fun MailAccountPage(peer: IntegrationSession, id: String, back: () -> Unit) {
    PrivateScreen()
    val desk = rememberMailDesk(peer)
    var old by remember { mutableStateOf<MailAccount?>(null) }
    var ready by remember { mutableStateOf(id.isEmpty()) }
    var found by remember { mutableStateOf<MailFound?>(null) }
    var address by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var hue by remember { mutableIntStateOf(210) }
    var aliases by remember { mutableStateOf("") }
    var all by remember { mutableStateOf(false) }
    var imap by remember { mutableStateOf(MailServer("", 993, "tls")) }
    var smtp by remember { mutableStateOf(MailServer("", 465, "tls")) }
    var servers by remember { mutableStateOf(false) }
    var flow by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(peer, id) {
        if (id.isEmpty()) return@LaunchedEffect
        desk.read { peer.mailOverview() }?.accounts?.find { it.id == id }?.let { row ->
            old = row; address = row.address; name = row.name; user = row.username; hue = row.hue; aliases = row.aliases.joinToString(", "); all = row.catchAll; imap = row.imap; smtp = row.smtp; ready = true
        }
    }
    val valid = { row: MailServer -> row.host.isNotBlank() && row.port in 1..65535 }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(10.dp)) {
        MailNote(desk)
        if (!ready) { if (desk.problem == null) SettingsSkeleton(4); return@Column }
        val first = id.isEmpty() && found == null
        if (id.isEmpty()) field("Mail address", address, 320) { address = it.trim(); found = null } else Text(address, style = MaterialTheme.typography.titleLarge)
        if (first) {
            Button({ desk.act {
                val answer = peer.findMailServer(address)
                found = answer; answer.imap?.let { imap = it }; answer.smtp?.let { smtp = it }; servers = answer.imap == null || answer.smtp == null; user = address
            } }, Modifier.fillMaxWidth(), enabled = isMailAddress(address) && !desk.busy) { Text("Go on") }
            return@Column
        }
        val signIn = found?.signIn ?: old?.signIn
        field("Your name on mail", name, 200) { name = it }
        if (signIn != null && peer.can("sign-in-relay-v1")) {
            Hint("This provider uses its own sign-in page.")
            Button({ desk.act { flow = peer.mailSignIn(address) } }, Modifier.fillMaxWidth(), enabled = !desk.busy) { Text(if (old == null) "Sign in with ${signIn.replaceFirstChar { it.uppercase() }}" else "Sign in again") }
        } else {
            if (found?.auth == "oauth-only") Hint(mailErrors.getValue("oauth-only"))
            if (found?.auth == "app-password") Hint("This provider wants an app password. Make one in the security settings of your mail account, and type it here.")
            field("User name", user, 320) { user = it }
            OutlinedTextField(password, { password = it.take(1024) }, Modifier.fillMaxWidth(), label = { Text(if (old == null) "Password" else "New password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(24.dp))
            if (!servers) TextButton({ servers = true }) { Text("Server addresses") } else {
                MailServerFields("Incoming mail (IMAP)", imap) { imap = it }
                MailServerFields("Outgoing mail (SMTP)", smtp) { smtp = it }
            }
        }
        if (old != null) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Colour"); Spacer(Modifier.width(12.dp)); Dot(hue); Slider(hue.toFloat(), { hue = it.toInt() }, Modifier.weight(1f).padding(start = 12.dp), valueRange = 0f..359f) }
            field("Other addresses of this mailbox", aliases, 4000, true) { aliases = it }
            toggle("Mail to any name at this domain is mine", all) { all = it }
        }
        val names = mailAddresses(aliases)
        if (old != null || signIn == null || !peer.can("sign-in-relay-v1")) Button({ desk.act {
            val before = old
            if (before == null) peer.addMailAccount(address, name.trim(), user.trim(), password, imap, smtp)
            else peer.editMailAccount(id) {
                if (name.trim() != before.name) put("name", name.trim())
                if (hue != before.hue) put("hue", hue)
                if (user.trim() != before.username) put("username", user.trim())
                if (password.isNotEmpty()) put("password", password)
                if (imap != before.imap) put("imap", imap.json())
                if (smtp != before.smtp) put("smtp", smtp.json())
                if (names != before.aliases) putJsonArray("aliases") { names.forEach { add(it) } }
                if (all != before.catchAll) put("catchAll", all)
            }
            password = ""
            back()
        } }, Modifier.fillMaxWidth(), enabled = !desk.busy && user.isNotBlank() && (old != null || password.isNotEmpty()) && valid(imap) && valid(smtp) && names.all(::isMailAddress)) { Text(if (old == null) "Connect" else "Save") }
    }
    flow?.let { id -> GlassDialog("Browser sign-in", { flow = null }, DialogAction("Close") { flow = null }, scrollBody = true) {
        RelayReturn(peer, id, desk.busy, { run -> desk.act { run() } }, { flow = null }, "your mail account", { desk.act { flow = peer.mailSignIn(address) } }) { back() }
        desk.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    } }
}

@Composable
private fun MailServerFields(label: String, row: MailServer, change: (MailServer) -> Unit) {
    SectionLabel(label)
    field("Server", row.host, 253) { change(row.copy(host = it.trim())) }
    field("Port", if (row.port == 0) "" else row.port.toString(), 5) { text -> change(row.copy(port = text.filter { it.isDigit() }.toIntOrNull() ?: 0)) }
    ChoiceChips(listOf("tls" to "TLS", "starttls" to "STARTTLS"), row.security) { change(row.copy(security = it)) }
}

/** Which senders go straight to a folder. */
@Composable
internal fun MailRulesPage(peer: IntegrationSession, revision: Long) {
    val desk = rememberMailDesk(peer)
    var box by remember(peer) { mutableStateOf<MailOverview?>(null) }
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(peer, revision) { desk.read { peer.mailOverview() }?.let { box = it } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        MailNote(desk)
        val all = box ?: return@Column SettingsSkeleton(4)
        Hint("New mail from these senders goes to the folder you choose.")
        all.rules.forEach { row ->
            SettingRow(row.from, "To ${all.folders.find { it.account == row.account && it.path == row.folder }?.shown() ?: row.folder}" + if (all.accounts.size > 1) " · ${all.accounts.find { it.id == row.account }?.address}" else "", if (row.domain) Icons.Rounded.Language else Icons.Rounded.Person) {
                IconButton({ desk.act { peer.setMailRule(row, null) } }, enabled = !desk.busy) { Icon(Icons.Rounded.Delete, "Remove the rule for ${row.from}") }
            }
        }
        if (all.rules.isEmpty()) Hint("No rules yet.")
        if (all.accounts.isNotEmpty()) SettingRow("New rule", icon = Icons.Rounded.Add, onClick = { adding = true })
        if (adding) {
            var account by remember { mutableStateOf(all.default ?: all.accounts.first().id) }
            var from by remember { mutableStateOf("") }
            var folder by remember(account) { mutableStateOf<String?>(null) }
            val domains = peer.can("email-domain-rules-v1")
            val sender = from.trim().removePrefix("@")
            val domain = domains && '@' !in sender
            GlassDialog("New rule", { adding = false }, DialogAction("Save", enabled = folder != null && if (domain) isMailAddress("a@$sender") else isMailAddress(sender)) {
                adding = false
                desk.act { peer.setMailRule(MailRule(account, sender, folder.orEmpty(), domain), folder) }
            }, DialogAction("Cancel") { adding = false }, scrollBody = true) {
                field(if (domains) "Sender’s address or domain" else "Sender’s address", from, 320) { from = it }
                if (all.accounts.size > 1) PickRow("Account", all.accounts.map { it.id to it.address }, account) { account = it }
                PickRow("Folder", all.folders.filter { it.account == account && it.selectable && it.role !in setOf("all", "flagged", "drafts", "sent") }.map { it.path as String? to it.shown() }, folder) { folder = it }
            }
        }
    }
}

/** Designs with their own text, and signatures. */
@Composable
internal fun MailLibraryPage(peer: IntegrationSession, revision: Long) {
    val desk = rememberMailDesk(peer)
    var shelf by remember(peer) { mutableStateOf<MailLibrary?>(null) }
    var box by remember(peer) { mutableStateOf<MailOverview?>(null) }
    var template by remember { mutableStateOf<MailTemplate?>(null) }
    var signature by remember { mutableStateOf<MailSignature?>(null) }
    var removing by remember { mutableStateOf<Triple<Boolean, String, String>?>(null) }
    LaunchedEffect(peer, revision) { desk.read { peer.mailLibrary() }?.let { shelf = it }; if (box == null) box = desk.read { peer.mailOverview() } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 0.dp, vertical = 8.dp)) {
        MailNote(desk)
        val all = shelf ?: return@Column SettingsSkeleton(4)
        template?.let { row -> return@Column TemplateEditor(peer, desk, row, { template = null }) { next -> desk.act { peer.saveMailTemplate(next); shelf = peer.mailLibrary(); template = null } } }
        signature?.let { row -> return@Column SignatureEditor(peer, desk, row, { signature = null }) { next -> desk.act { peer.saveMailSignature(next); shelf = peer.mailLibrary(); signature = null } } }
        SectionLabel("Templates")
        all.templates.forEach { row -> SettingRow(row.name, listOf(mailDesigns.toMap()[row.style.text("design")], row.subject).filterNot { it.isNullOrBlank() }.joinToString(" · "), Icons.Rounded.Article, onClick = { template = row }) { IconButton({ removing = Triple(true, row.id.orEmpty(), row.name) }) { Icon(Icons.Rounded.Delete, "Delete ${row.name}") } } }
        if (all.templates.size < 100) SettingRow("New template", icon = Icons.Rounded.Add, onClick = { template = MailTemplate(null, "", "", "", mailStyle("letter")) })
        SectionLabel("Signatures")
        all.signatures.forEach { row -> SettingRow(row.name, row.text.lineSequence().firstOrNull().orEmpty(), Icons.Rounded.Draw, onClick = { signature = row }) { IconButton({ removing = Triple(false, row.id.orEmpty(), row.name) }) { Icon(Icons.Rounded.Delete, "Delete ${row.name}") } } }
        if (all.signatures.size < 50) {
            SettingRow("New signature", icon = Icons.Rounded.Add, onClick = { signature = MailSignature(null, "", "") })
            if (peer.can("email-signature-cards-v1")) SettingRow("New signature card", "With a logo, your job and links", Icons.Rounded.ContactMail, onClick = { signature = MailSignature(null, "", "", emptyCard) })
        }
        if (all.signatures.isNotEmpty()) box?.accounts?.forEach { row -> PickRow("Signature of ${row.address}", listOf<Pair<String?, String>>(null to "None") + all.signatures.map { it.id to it.name }, all.defaults[row.id]) { id -> desk.act { peer.setMailSignature(row.id, id); shelf = peer.mailLibrary() } } }
    }
    removing?.let { (kind, id, name) -> AskDialog("Delete $name?", if (kind) "The template is deleted for everyone on this server." else "The signature is deleted for everyone on this server.", "Delete", { removing = null }) { desk.act { peer.removeMailItem(kind, id); shelf = peer.mailLibrary() } } }
}

private val emptyCard = buildJsonObject { put("color", "#7c5cbf"); put("logo", JsonNull); put("fullName", ""); put("jobTitle", ""); put("lines", JsonArray(emptyList())); put("links", JsonArray(emptyList())) }
private val hexColor = Regex("#[0-9a-fA-F]{6}")

@Composable
private fun PictureRow(peer: IntegrationSession, desk: MailDesk, label: String, value: JsonElement?, change: (JsonElement) -> Unit) {
    var pick by remember { mutableStateOf(false) }
    val set = value is JsonObject
    SettingRow(label, if (set) "Set" else "None", Icons.Rounded.Image, onClick = { pick = true }) { if (set) TextButton({ change(JsonNull) }) { Text("Remove") } }
    if (pick) CropPhoto(label, round = false, dismiss = { pick = false }) { jpeg -> pick = false; desk.act { change(peer.addMailPicture(jpeg)) } }
}

@Composable
private fun TemplateEditor(peer: IntegrationSession, desk: MailDesk, row: MailTemplate, cancel: () -> Unit, save: (MailTemplate) -> Unit) {
    var now by remember { mutableStateOf(row) }
    fun style(key: String, value: JsonElement) { now = now.copy(style = JsonObject(now.style + (key to value))) }
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
        field("Name", now.name, 100) { now = now.copy(name = it) }
        ChoiceChips(mailDesigns, now.style.text("design")) { style("design", JsonPrimitive(it)) }
        field("Colour, like #7c5cbf", now.style.text("color").orEmpty(), 7) { style("color", JsonPrimitive(it.trim())) }
        PictureRow(peer, desk, "Logo", now.style["logo"]) { style("logo", it) }
        PictureRow(peer, desk, "Picture", now.style["picture"]) { style("picture", it) }
        field("Subject", now.subject, 1000) { now = now.copy(subject = it.replace('\n', ' ')) }
        field("Text", now.text, 200_000, true) { now = now.copy(text = it) }
        Button({ save(now.copy(name = now.name.trim())) }, Modifier.fillMaxWidth(), enabled = !desk.busy && now.name.isNotBlank() && hexColor.matches(now.style.text("color").orEmpty())) { Text("Save") }
        TextButton(cancel, Modifier.fillMaxWidth()) { Text("Cancel") }
    }
}

@Composable
private fun SignatureEditor(peer: IntegrationSession, desk: MailDesk, row: MailSignature, cancel: () -> Unit, save: (MailSignature) -> Unit) {
    var now by remember { mutableStateOf(row) }
    fun card(key: String, value: JsonElement) { now = now.copy(card = JsonObject(now.card.orEmpty() + (key to value))) }
    var links by remember { mutableStateOf(row.card?.rows("links").orEmpty().joinToString("\n") { "${it.string("label")} ${it.string("url")}" }) }
    val typed = links.lines().filter { it.isNotBlank() }.map { line -> line.trim().substringBeforeLast(' ', "").trim() to line.trim().substringAfterLast(' ') }
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
        field("Name of the signature", now.name, 100) { now = now.copy(name = it) }
        val card = now.card
        if (card == null) field("Text", now.text, 2000, true) { now = now.copy(text = it) } else {
            field("Your name", card.string("fullName"), 200) { card("fullName", JsonPrimitive(it)) }
            field("Your job", card.string("jobTitle"), 200) { card("jobTitle", JsonPrimitive(it)) }
            field("More lines, like a phone number", (card["lines"] as? JsonArray).orEmpty().joinToString("\n") { it.jsonPrimitive.content }, 1200, true) { card("lines", JsonArray(it.lines().take(6).map(::JsonPrimitive))) }
            field("Links, one to a line: a word, then the address", links, 8000, true) { links = it }
            field("Colour, like #7c5cbf", card.string("color"), 7) { card("color", JsonPrimitive(it.trim())) }
            PictureRow(peer, desk, "Logo", card["logo"]) { card("logo", it) }
        }
        val fits = card == null && now.text.isNotBlank() || card != null && card.string("fullName").isNotBlank() && hexColor.matches(card.string("color")) && typed.size <= 4 && typed.all { (label, url) -> label.isNotEmpty() && Regex("(https?://|mailto:|tel:).+").matches(url) }
        Button({
            save(now.copy(name = now.name.trim(), card = card?.let { JsonObject(it + ("lines" to JsonArray((it["lines"] as? JsonArray).orEmpty().filter { line -> line.jsonPrimitive.content.isNotBlank() })) + ("links" to JsonArray(typed.map { (label, url) -> buildJsonObject { put("label", label); put("url", url) } }))) }))
        }, Modifier.fillMaxWidth(), enabled = !desk.busy && now.name.isNotBlank() && fits) { Text("Save") }
        TextButton(cancel, Modifier.fillMaxWidth()) { Text("Cancel") }
    }
}
