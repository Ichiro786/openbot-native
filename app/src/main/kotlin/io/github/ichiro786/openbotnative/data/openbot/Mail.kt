package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// ipc-email.ts and email-v1.ts: the server reads the mailboxes, so the phone holds no mail password.
internal const val MAIL = "email-v1"
internal const val MAIL_FILE_BYTES = 100 * 1024 * 1024
internal val mailErrors = mapOf(
    "auth" to "The mail server refused the sign-in. Check the user name and the password.",
    "app-password" to "This provider wants an app password in place of the normal one.",
    "oauth-only" to "This provider only takes its own sign-in page, which this server can’t use here.",
    "network" to "The server couldn’t reach the mail server.",
    "tls" to "The mail server’s secure connection failed.",
    "timeout" to "The mail server took too long. Try again.",
    "server" to "The mail server answered with an error. Try again later.",
    "keywords" to "This mail server can’t store tags.",
    "duplicate" to "That is already there.",
    "limit" to "The limit is reached.",
    "missing" to "It isn’t there any more. Refresh the list.",
    "too-large" to "The mail is too large.",
    "files-gone" to "An attached file is gone. Attach it again.",
    "sender-refused" to "The mail server refused this sender address.",
    "recipient-refused" to "The mail server refused a recipient. Check the addresses.",
    "message-refused" to "The mail server refused this mail.",
    "busy" to "The mailbox is busy. Try again in a moment.",
    "maybe-sent" to "The mail may have been sent. Look in Sent before you send it again.",
    "picture" to "The server can’t use this picture.",
)
internal class MailFailure(val code: String) : Exception(mailErrors[code] ?: "The server couldn’t do that.")
internal fun mailProblem(e: Exception) = if (e is MailFailure) e.message.orEmpty() else if (e is RpcFailure.Http && e.detail != null) e.detail else integrationError(e)

internal data class MailServer(val host: String, val port: Int, val security: String) {
    fun json() = buildJsonObject { put("host", host); put("port", port); put("security", security) }
}
private fun JsonObject.mailServer(key: String) = (get(key) as? JsonObject)?.let { MailServer(it.string("host"), it.count("port").toInt(), it.string("security")) }
internal data class MailAccount(val id: String, val address: String, val name: String, val hue: Int, val username: String, val imap: MailServer, val smtp: MailServer, val aliases: List<String>, val catchAll: Boolean, val error: String?, val signIn: String?)
internal data class MailFolder(val account: String, val path: String, val name: String, val parent: String?, val role: String?, val unread: Int, val total: Int, val selectable: Boolean, val icon: String?)
internal data class MailTag(val id: String, val name: String, val hue: Int)
internal data class MailRule(val account: String, val from: String, val folder: String, val domain: Boolean)
internal data class MailOverview(val accounts: List<MailAccount>, val default: String?, val folders: List<MailFolder>, val tags: List<MailTag>, val rules: List<MailRule>, val sync: Map<String, Pair<Int, Int>>)
internal data class MailPerson(val name: String, val address: String) { val shown get() = name.ifBlank { address } }
internal data class MailRef(val folder: String, val uid: Long) {
    fun json() = buildJsonObject { put("folderPath", folder); put("uid", uid) }
}
internal data class MailRow(val id: String, val account: String, val folder: String, val subject: String, val from: MailPerson, val preview: String, val at: Long, val unread: Boolean, val starred: Boolean, val files: Boolean, val tags: List<String>, val count: Int, val refs: List<MailRef>)
internal data class MailFile(val name: String, val size: Long, val type: String, val part: String?)
internal data class MailInline(val cid: String, val part: String)
internal data class MailMessage(val ref: MailRef, val from: MailPerson, val replyTo: List<MailPerson>, val to: List<MailPerson>, val cc: List<MailPerson>, val bcc: List<MailPerson>, val subject: String, val at: Long, val text: String, val cut: Boolean, val unread: Boolean, val starred: Boolean,
    val outgoing: Boolean, val files: List<MailFile>, val html: String?, val inline: List<MailInline>, val draft: Boolean, val styled: Boolean)

private fun JsonObject.person() = MailPerson(string("name"), string("address"))
private fun JsonObject.people(key: String) = if (get(key) is JsonArray) rows(key).map { it.person() } else emptyList()
private fun JsonObject.mailRef() = MailRef(string("folderPath"), count("uid"))
private fun JsonObject.words(key: String) = (get(key) as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
private fun JsonObject.mailAccount() = MailAccount(string("id"), string("address"), string("name"), count("hue").toInt(), string("username"), mailServer("imap") ?: malformed(), mailServer("smtp") ?: malformed(), words("aliases"), flag("catchAll"),
    text("errorCode").takeIf { text("state") == "error" }, text("signIn"))

internal suspend fun IntegrationSession.mailEnabled() = ask(MAIL, "email/settings").obj().flag("enabled")
internal suspend fun IntegrationSession.setMailEnabled(on: Boolean) = ask(MAIL, "email/set-settings", buildJsonObject { put("enabled", on) }, true).obj().flag("enabled")
internal suspend fun IntegrationSession.mailOverview(): MailOverview = ask(MAIL, "email/overview", wait = 60_000).obj().let { raw ->
    MailOverview(raw.rows("accounts").map { it.mailAccount() }, raw.text("defaultAccountId"), raw.rows("folders").map {
        MailFolder(it.string("accountId"), it.string("path"), it.string("name"), it.text("parentPath"), it.text("role"), it.count("unread").toInt(), it.count("total").toInt(), it.flag("selectable"), it.text("icon"))
    }, raw.rows("tags").map { MailTag(it.string("id"), it.string("name"), it.count("hue").toInt()) },
        raw.rows("rules").map { MailRule(it.string("accountId"), it.string("address"), it.string("folderPath"), false) } +
            (if (raw["domainRules"] is JsonArray) raw.rows("domainRules").map { MailRule(it.string("accountId"), it.string("domain"), it.string("folderPath"), true) } else emptyList()),
        (if (raw["sync"] is JsonArray) raw.rows("sync") else emptyList()).associate { it.string("accountId") to (it.count("loaded").toInt() to it.count("total").toInt()) })
}
internal fun JsonObject.mailRow() = MailRow(string("id"), string("accountId"), string("folderPath"), string("subject"), ((get("sentRecipient") as? JsonObject) ?: record("from")).person(), string("preview"), string("at").millis(),
    flag("unread"), flag("starred"), flag("attachments"), words("tagIds"), count("count").toInt(), rows("refs").map { it.mailRef() })

internal class MailPage(val rows: List<MailRow>, val next: Long?, val unsearchable: Boolean)
internal suspend fun IntegrationSession.mailList(account: String, folder: String, query: String = "", before: Long? = null, tag: String? = null, flag: String? = null): MailPage =
    ask(MAIL, "email/list", buildJsonObject {
        put("accountId", account); put("folderPath", folder)
        if (query.isNotBlank()) put("query", query.trim().take(200))
        before?.let { put("before", it) }
        tag?.let { put("tagId", it) }
        flag?.let { put("flag", it) }
    }, wait = 60_000).obj().let { page -> MailPage(page.rows("threads").map { it.mailRow() }, (page["next"] as? JsonPrimitive)?.longOrNull, page["unsearchable"] == JsonPrimitive(true)) }

internal suspend fun IntegrationSession.mailThread(account: String, refs: List<MailRef>): List<MailMessage> =
    ask(MAIL, "email/thread", buildJsonObject { put("accountId", account); put("refs", JsonArray(refs.map { it.json() })); if (can("email-drafts-v1")) put("drafts", true) }, wait = 60_000).obj().rows("messages").map { row ->
        MailMessage(row.record("ref").mailRef(), row.record("from").person(), row.people("replyTo"), row.people("to"), row.people("cc"), row.people("bcc"), row.string("subject"), row.string("at").millis(), row.string("text"), row.flag("truncated"), row.flag("unread"), row.flag("starred"),
            row.flag("outgoing"), row.rows("attachments").map { MailFile(it.string("name"), it.count("size"), it.string("type"), it.text("part")) }, row.text("html"),
            if (row["inline"] is JsonArray) row.rows("inline").map { MailInline(it.string("contentId"), it.string("part")) } else emptyList(), row["draft"] == JsonPrimitive(true), row["template"] is JsonObject)
    }

private fun JsonObject.mailDone(): JsonObject { if (!flag("ok")) throw MailFailure(string("error")); return this }
/** Everything that changes a mailbox goes through this one call. */
internal suspend fun IntegrationSession.changeMail(kind: String, account: String? = null, refs: List<MailRef>? = null, body: JsonObjectBuilder.() -> Unit = {}): JsonObject =
    ask(MAIL, "email/apply", buildJsonObject {
        put("kind", kind); account?.let { put("accountId", it) }; refs?.let { put("refs", JsonArray(it.map(MailRef::json))) }; body()
    }, true, 60_000).obj().mailDone()

internal data class MailDraft(val account: String, val from: String, val to: List<String>, val cc: List<String>, val bcc: List<String>, val subject: String, val text: String, val replyTo: MailRef?, val saved: MailRef? = null, val files: List<String> = emptyList(), val style: JsonObject? = null, val card: String? = null) {
    private fun JsonObjectBuilder.common() {
        put("accountId", account); put("from", from); put("to", JsonArray(to.map(::JsonPrimitive))); put("cc", JsonArray(cc.map(::JsonPrimitive)))
        // An older server refuses the field, so it is only there when it says something.
        if (bcc.isNotEmpty()) put("bcc", JsonArray(bcc.map(::JsonPrimitive)))
        put("subject", subject); put("text", text); put("replyTo", replyTo?.json() ?: JsonNull)
    }
    fun send() = buildJsonObject {
        common()
        if (files.isNotEmpty()) put("attachments", JsonArray(files.map(::JsonPrimitive)))
        saved?.let { put("draft", it.json()) }
        style?.let { put("template", it) }
        card?.let { put("signature", it) }
    }
    fun save() = buildJsonObject { common(); put("replaces", saved?.json() ?: JsonNull) }
}
/** Sent once. When the answer is lost the mail may be out, so it is never sent again by itself. */
internal suspend fun IntegrationSession.sendMail(draft: MailDraft) {
    // With email-send-refusals-v1 the host says which part the mail server refused, in place of a plain server error.
    val answer = try { ask(if (can("email-send-refusals-v1")) "email-send-refusals-v1" else MAIL, "email/send", draft.send(), true, 120_000) }
        catch (e: java.io.IOException) { throw MailFailure("maybe-sent") }
    answer.obj().mailDone()
}
internal suspend fun IntegrationSession.saveMailDraft(draft: MailDraft): MailRef = ask("email-drafts-v1", "email/save-draft", draft.save(), wait = 60_000).obj().mailDone().record("ref").mailRef()
internal suspend fun IntegrationSession.deleteMailDraft(account: String, ref: MailRef) { ask("email-drafts-v1", "email/delete-draft", buildJsonObject { put("accountId", account); put("ref", ref.json()) }, true, 60_000).obj().mailDone() }
internal suspend fun IntegrationSession.mailPart(account: String, ref: MailRef, part: String): ByteArray =
    editors().fetch(MAIL, "/v1/email/attachment", buildJsonObject { put("accountId", account); put("ref", ref.json()); put("part", part) }, MAIL_FILE_BYTES)

/** Three replies, or one text written another way. */
internal suspend fun IntegrationSession.suggestMail(account: String, refs: List<MailRef>, from: String, instruction: String, draft: String, rewrite: String?): List<Pair<String, String>> =
    ask("email-suggest-v1", "email/suggest", buildJsonObject {
        put("accountId", account); put("refs", JsonArray(refs.takeLast(12).map { it.json() })); put("from", from); put("instruction", instruction); put("draft", draft); put("rewrite", rewrite); put("provider", JsonNull); put("model", JsonNull)
    }, wait = 120_000).obj().rows("replies").map { it.string("label") to it.string("text") }
/** Turns spoken words into a clean text. */
internal suspend fun IntegrationSession.tidyMail(text: String): String = ask(MAIL, "email/enhance", buildJsonObject { put("text", text); put("provider", JsonNull); put("model", JsonNull) }, wait = 120_000).obj().string("text")

// Accounts: for owners and administrators.
internal class MailFound(val auth: String, val imap: MailServer?, val smtp: MailServer?, val help: String?, val signIn: String?)
internal suspend fun IntegrationSession.findMailServer(address: String) = ask(MAIL, "email/detect", buildJsonObject { put("address", address) }, wait = 60_000).obj().let { MailFound(it.string("auth"), it.mailServer("imap"), it.mailServer("smtp"), it.text("helpUrl"), it.text("signIn")) }
private fun JsonObject.accountDone(): MailAccount { if (!flag("ok")) throw text("reason")?.takeIf { it == "imap-off" }?.let { RpcFailure.Http(400, "Turn on IMAP in the settings of this mail account first.") } ?: MailFailure(string("error")); return record("account").mailAccount() }
internal suspend fun IntegrationSession.addMailAccount(address: String, name: String, username: String, password: String, imap: MailServer, smtp: MailServer) = ask(MAIL, "email/add-account", buildJsonObject {
    put("address", address); put("name", name); put("username", username); put("password", password); put("imap", imap.json()); put("smtp", smtp.json())
}, true, 90_000).obj().accountDone()
internal suspend fun IntegrationSession.editMailAccount(id: String, body: JsonObjectBuilder.() -> Unit) = ask(MAIL, "email/update-account", buildJsonObject { put("accountId", id); body() }, true, 90_000).obj().accountDone()
internal suspend fun IntegrationSession.removeMailAccount(id: String) { ask(MAIL, "email/remove-account", ref("accountId", id), true, 60_000).obj().mailDone() }
internal suspend fun IntegrationSession.mailSignIn(address: String): String = ask(MAIL, "email/sign-in", buildJsonObject { put("address", address) }, true).obj().string("flowId")

// Templates and signatures.
internal data class MailTemplate(val id: String?, val name: String, val subject: String, val text: String, val style: JsonObject)
internal data class MailSignature(val id: String?, val name: String, val text: String, val card: JsonObject? = null)
internal data class MailLibrary(val templates: List<MailTemplate>, val signatures: List<MailSignature>, val defaults: Map<String, String?>)
internal val mailDesigns = listOf("banner" to "Banner", "card" to "Card", "letter" to "Letter", "editorial" to "Editorial")
internal fun mailStyle(design: String, color: String = "#7c5cbf", logo: JsonElement = JsonNull, picture: JsonElement = JsonNull) = buildJsonObject { put("design", design); put("color", color); put("logo", logo); put("picture", picture) }
private fun JsonObject.style() = mailStyle(string("design"), string("color"), get("logo") ?: JsonNull, get("picture") ?: JsonNull)
internal suspend fun IntegrationSession.mailLibrary(): MailLibrary {
    val raw = ask("email-templates-v1", "email/templates").obj()
    val cards = if (can("email-signature-cards-v1")) ask("email-signature-cards-v1", "email/signature-cards").obj().rows("cards").associate { it.string("signatureId") to it.record("card") } else emptyMap()
    return MailLibrary(raw.rows("templates").map { MailTemplate(it.string("id"), it.string("name"), it.string("subject"), it.string("text"), it.style()) },
        raw.rows("signatures").map { MailSignature(it.string("id"), it.string("name"), it.string("text"), cards[it.string("id")]) }, raw.rows("defaults").associate { it.string("accountId") to it.text("signatureId") })
}
internal suspend fun IntegrationSession.saveMailTemplate(row: MailTemplate) { ask("email-templates-v1", "email/save-template", buildJsonObject { put("id", row.id); put("name", row.name); put("subject", row.subject); put("text", row.text); row.style.forEach { (key, value) -> put(key, value) } }, true).obj().mailDone() }
internal suspend fun IntegrationSession.saveMailSignature(row: MailSignature) {
    if (row.card == null) ask("email-templates-v1", "email/save-signature", buildJsonObject { put("id", row.id); put("name", row.name); put("text", row.text) }, true).obj().mailDone()
    else ask("email-signature-cards-v1", "email/save-signature-card", buildJsonObject { put("id", row.id); put("name", row.name); put("card", row.card) }, true).obj().mailDone()
}
internal suspend fun IntegrationSession.removeMailItem(template: Boolean, id: String) { ask("email-templates-v1", if (template) "email/remove-template" else "email/remove-signature", ref("id", id), true).obj().mailDone() }
internal suspend fun IntegrationSession.setMailSignature(account: String, id: String?) { ask("email-templates-v1", "email/set-default-signature", buildJsonObject { put("accountId", account); put("signatureId", id) }, true).obj().mailDone() }
internal suspend fun IntegrationSession.addMailPicture(jpeg: ByteArray): JsonObject = ask("email-templates-v1", "email/add-picture", buildJsonObject { put("type", "image/jpeg"); put("data", java.util.Base64.getEncoder().encodeToString(jpeg)) }, wait = 60_000).obj().mailDone().record("picture")

// Writing.
private val mailAddress = Regex("""^[^\s@<>()",;:\\\[\]]+@[^\s@<>()",;:\\\[\]]+\.[^\s@<>()",;:\\\[\]]+$""")
internal fun isMailAddress(text: String) = text.length <= 320 && mailAddress.matches(text)
/** "Ada <ada@x.org>, bo@y.org" typed or pasted, split into bare addresses. */
internal fun mailAddresses(text: String): List<String> = text.split(',', ';', '\n').mapNotNull { part ->
    part.trim().let { if (it.endsWith('>') && '<' in it) it.substringAfterLast('<').dropLast(1).trim() else it }.ifEmpty { null }
}.distinctBy { it.lowercase() }
internal fun MailAccount.owns(address: String) = address.trim().lowercase().let { key -> (listOf(this.address) + aliases).any { it.lowercase() == key } || catchAll && isMailAddress(key) && key.substringAfter('@') == this.address.substringAfter('@').lowercase() }
internal fun signed(text: String, signature: String) = if (signature.isBlank()) text else "$text\n\n-- \n${signature.trim()}"
/** Swaps the signature at the end. A text that no longer ends with the old one is left alone. */
internal fun resigned(text: String, old: String, new: String): String {
    if (old.isBlank()) return signed(text, new)
    val tail = signed("", old)
    return if (text.endsWith(tail)) signed(text.dropLast(tail.length), new) else text
}

/** What an answer to [thread] starts with. */
internal fun mailReply(account: MailAccount, thread: List<MailMessage>, all: Boolean): MailDraft {
    val said = thread.filterNot { it.draft }
    val source = said.lastOrNull { !it.outgoing } ?: said.lastOrNull()
    val to = if (source == null) "" else if (source.outgoing) source.to.firstOrNull()?.address ?: source.from.address else source.replyTo.firstOrNull { isMailAddress(it.address) }?.address ?: source.from.address
    val others = if (all && source != null) (source.to + source.cc).map { it.address.trim() }.filter { isMailAddress(it) && !account.owns(it) && !it.equals(to, true) }.distinctBy { it.lowercase() } else emptyList()
    val from = source?.let { row -> (row.to + row.cc).firstOrNull { account.owns(it.address) }?.address } ?: account.address
    val subject = said.lastOrNull()?.subject.orEmpty()
    return MailDraft(account.id, from, listOf(to).filter { it.isNotBlank() }, others, emptyList(), if (subject.startsWith("re: ", true)) subject else "Re: $subject".take(1000), "", said.lastOrNull()?.ref)
}
internal fun mailForward(account: MailAccount, message: MailMessage) = MailDraft(account.id, account.address, emptyList(), emptyList(), emptyList(), if (message.subject.startsWith("fwd: ", true)) message.subject else "Fwd: ${message.subject}".take(1000),
    "\n\n---------- Forwarded message ----------\nFrom: ${message.from.shown} <${message.from.address}>\nDate: ${java.util.Date(message.at)}\nSubject: ${message.subject}\nTo: ${message.to.joinToString { it.address }}\n\n${message.text}", null)
internal suspend fun IntegrationSession.setMailRule(rule: MailRule, folder: String?) =
    changeMail(if (rule.domain) "domain-rule-set" else "rule-set", rule.account) { put(if (rule.domain) "domain" else "address", rule.from.lowercase()); put("folderPath", folder) }
