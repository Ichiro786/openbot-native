package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.protocol.Attachment
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.str

data class FileRef(val path: String, val name: String)

data class Split(val text: String, val images: List<FileRef>, val files: List<FileRef>, val pastes: List<String>)

/** Unified view of inline `<attached-*>` tags and structured `message.attachments` (deduplicated by path). */
data class MessageMedia(
    val text: String,
    val images: List<FileRef>,
    val files: List<FileRef>,
    val audio: List<Attachment>,
    val pastes: List<String>,
)

/** Resolved quoted reply target shown above a bubble (missing/deleted targets set [found] = false). */
data class QuotedReply(
    val targetId: String,
    val author: String?,
    val snippet: String,
    val found: Boolean,
)

private val ATTACHED = Regex("""^\s*<attached-(image|file)\s+path="([^"]*)"(?:\s+name="([^"]*)")?\s*/>\s*$""")
private val PASTE_OPEN = Regex("""^\s*<pasted-text(?:\s+index="\d+")?>\s*$""")
private val DECODE_ATTR = Regex("&(quot|lt|gt|amp);|&#(9|10|13);")
private val WHITESPACE = Regex("\\s+")
private val FENCE_START = Regex("^(`{3,}|~{3,})")
private val PREVIEW_MARKUP = Regex("[#>*_`~]+")

/** src/lib/composer-attachments.ts decodeAttachmentAttribute: one pass only, so encoded markup stays text. */
fun decodeAttribute(value: String): String = DECODE_ATTR.replace(value) { m ->
    when (m.groupValues[1].ifEmpty { m.groupValues[2] }) {
        "quot" -> "\""; "lt" -> "<"; "gt" -> ">"; "amp" -> "&"; "9" -> "\t"; "10" -> "\n"; "13" -> "\r"; else -> m.value
    }
}

fun encodeAttribute(value: String): String = value
    .replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("\t", "&#9;").replace("\r", "&#13;").replace("\n", "&#10;")

private fun cleanName(path: String, supplied: String?): String {
    val decoded = supplied?.let(::decodeAttribute) ?: path
    val base = decoded.substringAfterLast('/').substringAfterLast('\\')
    val safe = base.map { c -> if (c.code <= 31 || c.code in 127..159 || c.code in 0x202A..0x202E || c.code in 0x2066..0x2069) ' ' else c }
        .joinToString("").replace(WHITESPACE, " ").trim()
    return safe.ifEmpty { "Attached file" }.take(180)
}

/** Attachment lines a message carries, outside code fences, split from the text it shows. */
fun splitAttachments(text: String): Split {
    val images = mutableListOf<FileRef>()
    val files = mutableListOf<FileRef>()
    val pastes = mutableListOf<String>()
    val shown = StringBuilder()
    var fence: String? = null
    val lines = text.split('\n')
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        val marker = FENCE_START.find(trimmed)?.value
        if (fence == null && marker != null) fence = marker
        else if (fence != null && marker != null && trimmed.startsWith(fence) && trimmed.trim().all { it == fence!![0] }) fence = null
        if (fence == null) {
            val m = ATTACHED.matchEntire(line)
            if (m != null) {
                val path = decodeAttribute(m.groupValues[2])
                val ref = FileRef(path, cleanName(path, m.groupValues[3].ifEmpty { null }))
                if (m.groupValues[1] == "image") images += ref else files += ref
                i++
                continue
            }
            if (PASTE_OPEN.matches(line)) {
                val end = (i + 1 until lines.size).firstOrNull { lines[it].trim() == "</pasted-text>" }
                if (end != null) {
                    pastes += lines.subList(i + 1, end).joinToString("\n")
                    i = end + 1
                    continue
                }
            }
        }
        shown.append(line).append('\n')
        i++
    }
    return Split(shown.toString().trim(), images, files, pastes)
}

/** Merges inline `<attached-*>` tags with structured `message.attachments` without duplicating paths. */
fun messageMedia(message: Message): MessageMedia {
    val split = splitAttachments(message.text)
    val images = split.images.toMutableList()
    val files = split.files.toMutableList()
    val audio = mutableListOf<Attachment>()
    val seenImages = images.mapTo(HashSet()) { it.path }
    val seenFiles = files.mapTo(HashSet()) { it.path }
    val seenAudio = HashSet<String>()
    for (att in message.attachments) {
        if (att.path.isBlank()) continue
        when (att.kind) {
            "image" -> if (seenImages.add(att.path)) images += FileRef(att.path, cleanName(att.path, att.name))
            "file" -> if (seenFiles.add(att.path)) files += FileRef(att.path, cleanName(att.path, att.name))
            "audio" -> if (seenAudio.add(att.path)) audio += att
        }
    }
    return MessageMedia(split.text, images, files, audio, split.pastes)
}

/** Resolves `message.replyToId` against the loaded transcript, returning a graceful fallback when missing/deleted. */
fun quotedReply(
    message: Message,
    messages: List<Message>?,
    botName: String? = null,
    memberNames: Map<String, String> = emptyMap(),
    byId: Map<String, Message>? = null,
): QuotedReply? {
    val targetId = message.replyToId ?: return null
    val target = byId?.get(targetId) ?: messages?.firstOrNull { it.id == targetId }
        ?: return QuotedReply(targetId = targetId, author = null, snippet = "Original message unavailable", found = false)
    val author = when {
        target.isUser -> "You"
        target.from != null -> memberNames[target.from] ?: botName ?: "Bot"
        else -> botName ?: "Bot"
    }
    val snippet = preview(target).removePrefix("You: ").ifBlank { "Message" }
    return QuotedReply(targetId = targetId, author = author, snippet = snippet, found = true)
}

fun preview(message: Message): String {
    val media = messageMedia(message)
    val text = media.text.replace(PREVIEW_MARKUP, "").replace(WHITESPACE, " ").trim()
    return when {
        message.card != null -> message.card?.str("title") ?: "Asked a question"
        message.secret != null -> "Requested ${message.secret!!.label.ifBlank { "a credential" }}"
        message.signIn != null -> "Sign in to ${message.signIn!!.site.ifBlank { "a site" }}"
        message.connector != null -> "Connect ${message.connector!!.label}"
        message.artifact != null -> "${if (message.artifact!!.isUpdated) "Updated" else "Created"} ${message.artifact!!.title}"
        message.document != null -> "${if (message.document!!.isUpdated) "Updated" else "Created"} ${message.document!!.title}"
        message.app != null -> text.ifEmpty { message.app!!.title }
        message.failedReply != null -> message.failedReply!!.title
        message.kind == "activity" -> message.tool?.str("spoken") ?: message.tool?.str("summary") ?: "Used a tool"
        text.isNotEmpty() -> (if (message.isUser) "You: " else "") + text
        media.audio.isNotEmpty() -> if (message.isUser) "You sent a voice note" else "Voice note"
        media.images.isNotEmpty() -> if (message.isUser) "You sent a photo" else "Photo"
        media.files.isNotEmpty() -> media.files.first().name
        else -> ""
    }
}

fun composeMessage(text: String, images: List<FileRef>, files: List<FileRef>): String {
    val parts = mutableListOf(text.trim())
    images.forEach { parts += "<attached-image path=\"${encodeAttribute(it.path)}\" name=\"${encodeAttribute(it.name)}\" />" }
    files.forEach { parts += "<attached-file path=\"${encodeAttribute(it.path)}\" name=\"${encodeAttribute(it.name)}\" />" }
    return parts.filter { it.isNotEmpty() }.joinToString("\n\n")
}

sealed interface Entry {
    val key: String
    val first: Message

    /** Set on the entry that opens a session: the first one, or the first after an hour's quiet or on a new day. */
    val opensAt: Long?

    data class One(val message: Message, override val opensAt: Long?) : Entry {
        override val key get() = message.sendId?.let { "send-$it" } ?: message.id
        override val first get() = message
    }

    data class Steps(val steps: List<Message>, override val opensAt: Long?) : Entry {
        override val key get() = "steps-${steps.first().id}"
        override val first get() = steps.first()
    }
}

private const val SESSION_GAP = 3_600_000L

private fun sameDay(a: Long, b: Long, zone: java.time.ZoneId): Boolean =
    java.time.Instant.ofEpochMilli(a).atZone(zone).toLocalDate() == java.time.Instant.ofEpochMilli(b).atZone(zone).toLocalDate()

/** Moves each time/idle fresh-start compaction marker right before its [firstKeptId] message. */
fun freshStartsFirst(messages: List<Message>): List<Message> {
    if (messages.none { it.compaction?.fresh != null && !it.compaction?.firstKeptId.isNullOrEmpty() }) return messages
    val out = messages.toMutableList()
    for (record in messages) {
        val firstKeptId = record.compaction?.takeIf { it.fresh != null }?.firstKeptId ?: continue
        val from = out.indexOf(record)
        val to = out.indexOfFirst { it.id == firstKeptId }
        if (to >= 0 && from > to) {
            out.removeAt(from)
            out.add(to, record)
        }
    }
    return out
}

/** Oldest first: consecutive tool steps fold into one entry, and each session gets its date label once. */
fun timeline(messages: List<Message>, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<Entry> {
    val groups = mutableListOf<MutableList<Message>>()
    for (message in freshStartsFirst(messages)) {
        if (message.hidden || message.raw["queuedDelivery"] != null ||
            message.raw["cancelledDelivery"] != null) continue
        val step = message.kind == "activity" && !message.isRichCard
        val last = groups.lastOrNull()
        if (step && last != null && last.last().let { it.kind == "activity" && !it.isRichCard }) last.add(message)
        else groups.add(mutableListOf(message))
    }
    var previous = 0L
    return groups.map { group ->
        val at = group.first().at
        val opens = at > 0 && (previous <= 0 || at - previous >= SESSION_GAP || !sameDay(previous, at, zone))
        if (group.last().at > 0) previous = group.last().at
        val label = if (opens) at else null
        if (group.size == 1 && group.first().let { it.kind != "activity" || it.isRichCard }) Entry.One(group.first(), label) else Entry.Steps(group, label)
    }
}

/** The newest bot reply that nothing from the person has followed, given entries newest first. */
fun latestReply(newestFirst: List<Entry>): Message? {
    for (entry in newestFirst) {
        if (entry is Entry.Steps || entry.first.kind == "compaction" || entry.first.card?.str("kind") == "memory-receipt") continue
        val message = entry.first
        return message.takeIf { !it.isUser && !it.isRichCard && messageMedia(it).text.isNotBlank() }
    }
    return null
}

/** Moves [index] forward so a cut never splits a surrogate pair, a variation selector or an emoji joined with ZWJ. */
fun safeCut(text: String, index: Int): Int {
    var at = index.coerceIn(0, text.length)
    while (at in 1 until text.length) {
        val next = text[at]
        val joined = next.isLowSurrogate() || next == '\u200D' || next in '\uFE00'..'\uFE0F' || text[at - 1] == '\u200D'
        if (joined) at++ else break
    }
    return at
}

/** Characters per second for a reveal [backlog] characters behind: steady when close, quicker the further it lags. */
fun revealSpeed(backlog: Int): Float = (backlog * 10f).coerceIn(55f, 1800f)

/**
 * Pure frame-aligned reveal coalescer (target ~24ms / ~41 updates/sec) so high-refresh displays (90/120Hz)
 * never recompose markdown paragraphs on every single VSync during streaming while keeping motion buttery smooth.
 */
object StreamReveal {
    const val MIN_EMIT_INTERVAL_NANOS: Long = 24_000_000L

    fun shouldEmit(lastEmitNanos: Long, nowNanos: Long, reachedTarget: Boolean): Boolean =
        reachedTarget || lastEmitNanos == 0L || (nowNanos - lastEmitNanos) >= MIN_EMIT_INTERVAL_NANOS
}

/** A frame clock lives as long as the visible reply, even across bursts. */
internal class RevealClock(start: Int) {
    private var pending = start
    private var visible = start
    private var carry = 0f
    private var lastFrame = 0L
    private var lastEmit = 0L

    fun advance(target: String, now: Long): Int {
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.1f)
        lastFrame = now
        pending = pending.coerceAtMost(target.length)
        carry += revealSpeed(target.length - pending) * dt
        val step = carry.toInt()
        carry -= step
        pending = safeCut(target, pending + step.coerceAtLeast(if (visible == 0) 1 else 0))
        if (pending != visible && StreamReveal.shouldEmit(lastEmit, now, pending == target.length)) {
            visible = pending
            lastEmit = now
        }
        return visible
    }
}

/** The typing placeholder may clear before the final row is composed. Preserve
 * the last drawn prefix, but never apply a raw character count to unrelated text. */
internal class ReplyHandoff {
    private var prefix = ""
    fun shown(text: String) {
        if (text.isNotEmpty()) prefix = text
    }
    fun take(text: String): Int {
        val shown = prefix
        prefix = ""
        return if (text.startsWith(shown)) safeCut(text, shown.length) else 0
    }
}
