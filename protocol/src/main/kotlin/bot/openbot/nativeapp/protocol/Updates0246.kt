package bot.openbot.nativeapp.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI

/** Maximum number of `@` references allowed on a single sent message (`shared/references.ts`). */
const val MESSAGE_REFS_MAX = 5

/** One resolved line of a doc artifact's preview, with whether it reads as a heading (`artifact-data.ts`). */
data class ArtifactPeekLine(val text: String, val heading: Boolean)

/**
 * Chat card posted when a bot creates or updates an artifact (`shared/artifacts.ts` `ChatArtifactCard`).
 */
data class ChatArtifactCard(
    val id: String,
    val title: String,
    val kind: String,
    val format: String,
    val version: Int,
    val url: String,
    val change: String,
    val note: String?,
    val lines: List<String>,
    val share: String,
    val updatedAt: Long,
    val raw: JsonObject,
) {
    val isApp: Boolean get() = kind == "app"
    val isUpdated: Boolean get() = change == "updated"

    /** Doc opening lines with CommonMark backslash escapes stripped and duplicate title omitted. */
    fun peekLines(): List<ArtifactPeekLine> {
        if (kind != "doc") return emptyList()
        val cleaned = lines.map { it.replace(MARKDOWN_ESCAPE, "$1") }.toMutableList()
        if (cleaned.firstOrNull()?.trim()?.equals(title.trim(), ignoreCase = true) == true) {
            cleaned.removeAt(0)
        }
        return cleaned.map { line ->
            val trimmed = line.trim()
            val heading = trimmed.length <= HEADING_MAX && trimmed.isNotEmpty() && trimmed.last() !in HEADING_PUNCTUATION
            ArtifactPeekLine(line, heading)
        }
    }

    companion object {
        private const val HEADING_MAX = 48
        private val HEADING_PUNCTUATION = setOf('.', '!', '?', ':', ';', ',', '…', ')', '"', '”')
        private val MARKDOWN_ESCAPE = Regex("""\\([!-/:-@\[-`{-~])""")

        fun from(o: JsonObject): ChatArtifactCard? {
            val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
            val title = o.str("title").orEmpty().ifBlank { "Artifact" }
            return ChatArtifactCard(
                id = id,
                title = title,
                kind = o.str("kind") ?: "doc",
                format = o.str("format") ?: "pm",
                version = o.int("version") ?: 1,
                url = o.str("url").orEmpty(),
                change = o.str("change") ?: "created",
                note = o.str("note")?.takeIf { it.isNotBlank() },
                lines = o.arr("lines")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                share = o.str("share") ?: "private",
                updatedAt = o.long("updatedAt") ?: 0L,
                raw = o,
            )
        }
    }
}

/**
 * Live streaming artifact draft on `turn.progress` (`shared/artifacts.ts` `ArtifactDraft`).
 */
data class ArtifactDraft(
    val action: String,
    val id: String?,
    val title: String?,
    val kind: String?,
    val lines: Int?,
    val section: String?,
    val note: String?,
) {
    val isUpdate: Boolean get() = action == "update"

    companion object {
        private val ARTIFACT_TOOL = Regex("""(?:^|__|_|:|\.)(create|update)_artifact$""")

        /** Returns `"create"` or `"update"` for an engine's artifact tool name, else null. */
        fun writeAction(toolName: String?): String? =
            toolName?.let { ARTIFACT_TOOL.find(it)?.groupValues?.getOrNull(1) }

        fun from(o: JsonObject): ArtifactDraft? {
            val action = o.str("action")?.takeIf { it == "create" || it == "update" } ?: return null
            return ArtifactDraft(
                action = action,
                id = o.str("id")?.takeIf { it.isNotBlank() },
                title = o.str("title")?.takeIf { it.isNotBlank() },
                kind = o.str("kind")?.takeIf { it == "doc" || it == "app" },
                lines = o.int("lines"),
                section = o.str("section")?.takeIf { it.isNotBlank() },
                note = o.str("note")?.takeIf { it.isNotBlank() },
            )
        }
    }
}

/**
 * One item returned by `GET /api/artifacts` (`shared/artifacts.ts` `ArtifactMeta` + `ListedArtifact`).
 */
data class ListedArtifact(
    val id: String,
    val title: String,
    val kind: String,
    val format: String,
    val state: String,
    val head: Int,
    val shareLevel: String,
    val role: String,
    val ownerName: String?,
    val createdByKind: String,
    val createdByBotName: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val viewCount: Int,
    val url: String,
    val lines: List<String>,
    val raw: JsonObject,
) {
    val isOwner: Boolean get() = role == "owner"
    val isByBot: Boolean get() = createdByKind == "bot"

    companion object {
        fun from(o: JsonObject): ListedArtifact? {
            val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
            val share = o.obj("share")
            val owner = o.obj("owner")
            val createdBy = o.obj("createdBy")
            return ListedArtifact(
                id = id,
                title = o.str("title").orEmpty().ifBlank { "Untitled" },
                kind = o.str("kind") ?: "doc",
                format = o.str("format") ?: "pm",
                state = o.str("state") ?: "active",
                head = o.int("head") ?: 1,
                shareLevel = share?.str("level") ?: o.str("share") ?: "private",
                role = o.str("role") ?: "owner",
                ownerName = owner?.str("name")?.takeIf { it.isNotBlank() },
                createdByKind = createdBy?.str("kind") ?: "person",
                createdByBotName = createdBy?.str("botName")?.takeIf { it.isNotBlank() },
                createdAt = o.long("createdAt") ?: 0L,
                updatedAt = o.long("updatedAt") ?: 0L,
                viewCount = o.int("viewCount") ?: 0,
                url = o.str("url").orEmpty(),
                lines = o.arr("lines")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                raw = o,
            )
        }
    }
}

/** Response envelope for `GET /api/artifacts` (`server/routes/artifact-list.ts`). */
data class ArtifactsListAnswer(
    val ok: Boolean,
    val reason: String?,
    val artifacts: List<ListedArtifact>,
) {
    companion object {
        fun from(o: JsonObject): ArtifactsListAnswer = ArtifactsListAnswer(
            ok = o.bool("ok") == true,
            reason = o.str("reason")?.takeIf { it.isNotBlank() },
            artifacts = o.arr("artifacts")?.mapNotNull { (it as? JsonObject)?.let(ListedArtifact::from) }.orEmpty(),
        )
    }
}

/** Only allows `https:` anywhere, or `http:` on localhost for development (`artifact-data.ts`). */
fun safeArtifactUrl(url: String?): String? {
    val clean = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val uri = runCatching { URI(clean) }.getOrNull() ?: return null
    if (uri.userInfo != null) return null
    val scheme = uri.scheme?.lowercase() ?: return null
    val host = uri.host?.lowercase() ?: return null
    return when {
        scheme == "https" -> uri.toString()
        scheme == "http" && (host == "localhost" || host == "127.0.0.1" || host.endsWith(".localhost")) -> uri.toString()
        else -> null
    }
}

/** Only opens Google's own verification page for `account_check`, else Antigravity's homepage (`FailedReplyCard.tsx`). */
fun safeVerifyUrl(url: String?): String =
    if (url != null && url.startsWith("https://accounts.google.com/")) url else "https://antigravity.google"

/**
 * `@` reference in a message (`shared/references.ts` `MessageRef`).
 */
@Serializable
data class MessageRef(
    val kind: String,
    val threadId: String? = null,
    val id: String? = null,
    val botId: String? = null,
    val path: String? = null,
    val label: String = "",
) {
    fun key(): String = when (kind) {
        "thread" -> "thread:${threadId.orEmpty()}"
        "document" -> "document:${id.orEmpty()}"
        "artifact" -> "artifact:${id.orEmpty()}"
        "file" -> "file:${path.orEmpty()}"
        else -> "$kind:${id ?: threadId ?: path ?: label}"
    }

    /** Serializes to `MessageRefInput` (omitting `label`, which the server resolves). */
    fun toInputJson(): JsonObject = buildJsonObject {
        put("kind", kind)
        when (kind) {
            "thread" -> threadId?.let { put("threadId", it) }
            "document" -> {
                id?.let { put("id", it) }
                botId?.takeIf { it.isNotBlank() }?.let { put("botId", it) }
            }
            "artifact" -> id?.let { put("id", it) }
            "file" -> path?.let { put("path", it) }
        }
    }

    companion object {
        fun from(o: JsonObject): MessageRef? {
            val kind = o.str("kind")?.takeIf { it in setOf("thread", "document", "artifact", "file") } ?: return null
            val threadId = o.str("threadId")
            val id = o.str("id")
            val botId = o.str("botId")
            val path = o.str("path")
            val label = o.str("label")?.takeIf { it.isNotBlank() }
                ?: path?.let(::fileRefLabel)
                ?: id
                ?: threadId
                ?: return null
            return MessageRef(kind = kind, threadId = threadId, id = id, botId = botId, path = path, label = label)
        }
    }
}

/** Last segment of a file path, whichever separator it uses (`shared/references.ts`). */
fun fileRefLabel(path: String): String =
    path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { path }

/** One candidate file from `GET /api/threads/:id/reference-files` (`shared/references.ts`). */
data class ReferenceFile(val path: String, val name: String, val folder: String) {
    companion object {
        fun from(o: JsonObject): ReferenceFile? {
            val path = o.str("path")?.takeIf { it.isNotBlank() } ?: return null
            val name = o.str("name")?.takeIf { it.isNotBlank() } ?: fileRefLabel(path)
            val folder = o.str("folder").orEmpty()
            return ReferenceFile(path = path, name = name, folder = folder)
        }
    }
}

enum class RefSection { MADE, CHATS, FILES }

data class RefChoice(
    val value: MessageRef,
    val section: RefSection,
    val detail: String? = null,
)

sealed interface RefTextSpan {
    data class Text(val text: String) : RefTextSpan
    data class Ref(val text: String, val ref: MessageRef) : RefTextSpan
}

object MessageRefs {
    private const val MADE_SHOWN = 4
    private const val CHATS_SHOWN = 3
    private const val FILES_SHOWN = 4
    private val OPENING_BOUNDARY = setOf('(', '*', '_', '~', '[', '{', '<', '\'', '"', '\u2018', '\u201C', '\u3008', '\u300A', '\u300C', '\u300E', '\u3010', '\uFF08')
    private val DIGITS_ONLY = Regex("""^\d+$""")

    fun isMentionBoundary(text: String, at: Int): Boolean {
        if (at <= 0) return true
        val before = text[at - 1]
        return before.isWhitespace() || before in OPENING_BOUNDARY
    }

    fun isMentionNameContinuation(text: String, afterIndex: Int): Boolean {
        if (afterIndex >= text.length) return false
        val ch = text[afterIndex]
        return ch.isLetterOrDigit() || ch == '_' || Character.getType(ch) == Character.NON_SPACING_MARK.toInt()
    }

    fun containsTag(text: String, label: String): Boolean {
        if (label.isBlank()) return false
        val lower = text.lowercase()
        val tag = "@${label.lowercase()}"
        var at = lower.indexOf(tag)
        while (at >= 0) {
            if (isMentionBoundary(text, at) && !isMentionNameContinuation(text, at + tag.length)) return true
            at = lower.indexOf(tag, at + 1)
        }
        return false
    }

    /** Removes the first boundary-matched `@label` token from [text], returning `(updatedText, cursorIndex)` or null if absent. */
    fun removeTag(text: String, label: String): Pair<String, Int>? {
        if (label.isBlank()) return null
        val lower = text.lowercase()
        val tag = "@${label.lowercase()}"
        var at = lower.indexOf(tag)
        while (at >= 0) {
            val end = at + tag.length
            if (isMentionBoundary(text, at) && !isMentionNameContinuation(text, end)) {
                val removeStart: Int
                val removeEnd: Int
                if (end < text.length && text[end] == ' ') {
                    removeStart = at
                    removeEnd = end + 1
                } else if (at > 0 && text[at - 1] == ' ') {
                    removeStart = at - 1
                    removeEnd = end
                } else {
                    removeStart = at
                    removeEnd = end
                }
                val next = text.substring(0, removeStart) + text.substring(removeEnd)
                return next to removeStart
            }
            at = lower.indexOf(tag, at + 1)
        }
        return null
    }

    /** Filters picked refs to those still tagged in [text], preserving up to [MESSAGE_REFS_MAX]. */
    fun activeInText(picked: List<MessageRef>, text: String): List<MessageRef> =
        picked.filter { containsTag(text, it.label) }.takeLast(MESSAGE_REFS_MAX)

    /** True once [query] has already passed a completed `@name ` tag and is continuing the message. */
    fun queryAfterTag(query: String, names: List<String>): Boolean {
        val lower = query.lowercase()
        return names.any { name -> name.isNotBlank() && lower.startsWith("${name.lowercase()} ") }
    }

    /** Documents and artifacts created in this chat, newest first, deduplicated by key. */
    fun madeInChat(messages: List<Message>?): List<RefChoice> {
        if (messages.isNullOrEmpty()) return emptyList()
        val seen = HashSet<String>()
        val out = mutableListOf<RefChoice>()
        for (i in messages.lastIndex downTo 0) {
            val m = messages[i]
            val ref = when {
                m.document != null -> MessageRef(kind = "document", id = m.document!!.id, botId = m.document!!.botId, label = m.document!!.title)
                m.artifact != null -> MessageRef(kind = "artifact", id = m.artifact!!.id, label = m.artifact!!.title)
                else -> null
            } ?: continue
            if (ref.label.isBlank() || !seen.add(ref.key())) continue
            out += RefChoice(ref, RefSection.MADE, if (ref.kind == "document") "Document" else "Artifact")
        }
        return out
    }

    /** Builds picker choices across made-in-chat, other chats, and computer files matching [query]. */
    fun choices(
        query: String,
        made: List<RefChoice>,
        bots: List<Bot>,
        rooms: List<Room>,
        currentThreadId: String,
        files: List<ReferenceFile>,
    ): List<RefChoice> {
        val wanted = query.trim().lowercase()
        fun matches(label: String) = wanted.isEmpty() || label.lowercase().contains(wanted)

        val madeOut = made.filter { matches(it.value.label) }.take(MADE_SHOWN)

        data class ThreadCandidate(val ref: MessageRef, val detail: String, val updatedAt: Long)
        val candidates = mutableListOf<ThreadCandidate>()
        for (bot in bots) {
            if (bot.hidden) continue
            for (task in bot.tasks) {
                val title = task.title.trim()
                if (task.hidden || task.archived || task.threadId == currentThreadId || title.isEmpty() || title == "New thread" || DIGITS_ONLY.matches(title)) continue
                if (!matches(title)) continue
                candidates += ThreadCandidate(MessageRef(kind = "thread", threadId = task.threadId, label = title), bot.name, task.updatedAt)
            }
        }
        for (room in rooms) {
            val title = room.name.trim()
            if (room.threadId == currentThreadId || title.isEmpty()) continue
            if (!matches(title)) continue
            candidates += ThreadCandidate(MessageRef(kind = "thread", threadId = room.threadId, label = title), "Room", room.createdAt)
        }
        val chatOut = candidates
            .distinctBy { it.ref.threadId }
            .sortedByDescending { it.updatedAt }
            .take(CHATS_SHOWN)
            .map { RefChoice(it.ref, RefSection.CHATS, it.detail) }

        val fileOut = files.take(FILES_SHOWN).map { file ->
            RefChoice(
                MessageRef(kind = "file", path = file.path, label = file.name.ifBlank { fileRefLabel(file.path) }),
                RefSection.FILES,
                file.folder.takeIf { it.isNotBlank() },
            )
        }
        return madeOut + chatOut + fileOut
    }

    /** Splits [text] around `@label` tokens matching [refs], longest label first. */
    fun splitSpans(text: String, refs: List<MessageRef>): List<RefTextSpan> {
        if (text.isEmpty() || refs.isEmpty()) return listOf(RefTextSpan.Text(text))
        val unique = refs.filter { it.label.isNotBlank() }.distinctBy { it.label.lowercase() }.sortedByDescending { it.label.length }
        if (unique.isEmpty()) return listOf(RefTextSpan.Text(text))

        val lower = text.lowercase()
        val matches = mutableListOf<Triple<Int, Int, MessageRef>>()
        for (ref in unique) {
            val tag = "@${ref.label.lowercase()}"
            var at = lower.indexOf(tag)
            while (at >= 0) {
                val end = at + tag.length
                val overlaps = matches.any { (s, e, _) -> at < e && end > s }
                if (!overlaps && isMentionBoundary(text, at) && !isMentionNameContinuation(text, end)) {
                    matches += Triple(at, end, ref)
                }
                at = lower.indexOf(tag, at + 1)
            }
        }
        if (matches.isEmpty()) return listOf(RefTextSpan.Text(text))
        matches.sortBy { it.first }
        val out = mutableListOf<RefTextSpan>()
        var cursor = 0
        for ((start, end, ref) in matches) {
            if (start > cursor) out += RefTextSpan.Text(text.substring(cursor, start))
            out += RefTextSpan.Ref(text.substring(start, end), ref)
            cursor = end
        }
        if (cursor < text.length) out += RefTextSpan.Text(text.substring(cursor))
        return out
    }
}

/** Workspace capabilities read from `GET /api/config`. */
data class WorkspaceConfig(
    val cloudHome: Boolean = false,
    val vpsConfigured: Boolean = false,
    val referencesOffered: Boolean = false,
    val referencesFiles: Boolean = false,
) {
    companion object {
        fun from(o: JsonObject): WorkspaceConfig {
            val refs = o.obj("references")
            return WorkspaceConfig(
                cloudHome = o.bool("cloudHome") == true,
                vpsConfigured = o.obj("vps")?.bool("configured") == true,
                referencesOffered = refs != null,
                referencesFiles = refs?.bool("files") == true,
            )
        }
    }
}

/**
 * Chat card for a bot-created document (`shared/documents.ts` `ChatDocumentCard`).
 */
data class ChatDocumentCard(
    val botId: String,
    val id: String,
    val title: String,
    val kind: String,
    val bytes: Long,
    val rows: Int?,
    val columns: Int?,
    val lines: List<String>,
    val grid: List<List<String>>,
    val updatedAt: Long,
    val version: Int,
    val change: String,
    val raw: JsonObject,
) {
    val isSheet: Boolean get() = kind == "sheet"
    val isHtml: Boolean get() = kind == "html"
    val isUpdated: Boolean get() = change == "updated"

    fun shapeLine(): String {
        val kindWord = when (kind) {
            "sheet" -> "Sheet"
            "html" -> "Web page"
            else -> "Document"
        }
        if (kind == "sheet" && rows != null) {
            val rowText = if (rows == 1) "1 row" else "$rows rows"
            val cols = columns ?: 0
            val colText = if (cols == 1) "1 column" else "$cols columns"
            return "$kindWord · $rowText · $colText"
        }
        return "$kindWord · ${formatDocBytes(bytes)}"
    }

    companion object {
        fun from(o: JsonObject): ChatDocumentCard? {
            val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
            val botId = o.str("botId")?.takeIf { it.isNotBlank() } ?: return null
            return ChatDocumentCard(
                botId = botId,
                id = id,
                title = o.str("title").orEmpty().ifBlank { "Document" },
                kind = o.str("kind") ?: "markdown",
                bytes = o.long("bytes") ?: 0L,
                rows = o.int("rows"),
                columns = o.int("columns"),
                lines = o.arr("lines")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                grid = o.arr("grid")?.mapNotNull { row ->
                    (row as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                }.orEmpty(),
                updatedAt = o.long("updatedAt") ?: 0L,
                version = o.int("version") ?: 1,
                change = o.str("change") ?: "created",
                raw = o,
            )
        }
    }
}

/** Full document fetched from `GET /api/bots/:botId/documents/:id` (`shared/documents.ts`). */
data class DocumentWithContent(
    val id: String,
    val botId: String,
    val title: String,
    val kind: String,
    val bytes: Long,
    val rows: Int?,
    val columns: Int?,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Int,
    val by: String,
    val manual: Boolean,
    val content: String,
) {
    companion object {
        fun from(o: JsonObject): DocumentWithContent? {
            val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
            val botId = o.str("botId")?.takeIf { it.isNotBlank() } ?: return null
            return DocumentWithContent(
                id = id,
                botId = botId,
                title = o.str("title").orEmpty().ifBlank { "Document" },
                kind = o.str("kind") ?: "markdown",
                bytes = o.long("bytes") ?: 0L,
                rows = o.int("rows"),
                columns = o.int("columns"),
                createdAt = o.long("createdAt") ?: 0L,
                updatedAt = o.long("updatedAt") ?: 0L,
                version = o.int("version") ?: 1,
                by = o.str("by") ?: "bot",
                manual = o.bool("manual") == true,
                content = o.str("content").orEmpty(),
            )
        }
    }
}

fun formatDocBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    return if (kb < 10.0) String.format(java.util.Locale.US, "%.1f KB", kb) else "${Math.round(kb)} KB"
}

/** Safe file name matching `documentFileName` in `shared/documents.ts`. */
fun documentFileName(title: String, kind: String): String {
    val ext = when (kind) {
        "sheet" -> "csv"
        "html" -> "html"
        else -> "md"
    }
    val printable = buildString(title.length) {
        for (ch in title) append(if (ch.code < 32) '_' else ch)
    }
    val stem = printable.replace(Regex("""[\\/:*?"<>|]"""), "_")
        .trim { it == '.' || it.isWhitespace() }
        .take(150)
        .ifEmpty { "document" }
    return "$stem.$ext"
}

fun documentMime(kind: String): String = when (kind) {
    "sheet" -> "text/csv"
    "html" -> "text/html"
    else -> "text/markdown"
}

private val FORMULA_CELL = Regex("""^(?![+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:e[+-]?\d+)?$)[=+\-@\t\r]""", RegexOption.IGNORE_CASE)

/** Parses CSV/TSV into rectangular rows (`shared/documents.ts` `parseSheet`). */
fun parseCsvGrid(raw: String): List<List<String>> {
    val text = raw.removePrefix("\uFEFF")
    if (text.isBlank()) return listOf(listOf(""))
    val delimiter = if ('\t' in text && ',' !in text) '\t' else ','
    val rows = mutableListOf<List<String>>()
    val row = mutableListOf<String>()
    val cell = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (inQuotes) {
            if (ch == '"') {
                if (i + 1 < text.length && text[i + 1] == '"') {
                    cell.append('"')
                    i += 2
                    continue
                }
                inQuotes = false
            } else {
                cell.append(ch)
            }
        } else {
            when (ch) {
                '"' -> inQuotes = true
                delimiter -> {
                    row += cell.toString()
                    cell.clear()
                }
                '\r' -> {
                    if (i + 1 < text.length && text[i + 1] == '\n') i++
                    row += cell.toString()
                    cell.clear()
                    if (row.any { it.isNotEmpty() }) rows += row.toList()
                    row.clear()
                }
                '\n' -> {
                    row += cell.toString()
                    cell.clear()
                    if (row.any { it.isNotEmpty() }) rows += row.toList()
                    row.clear()
                }
                else -> cell.append(ch)
            }
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) {
        row += cell.toString()
        if (row.any { it.isNotEmpty() }) rows += row.toList()
    }
    if (rows.isEmpty()) return listOf(listOf(""))
    val width = maxOf(1, rows.maxOf { it.size })
    return rows.map { r -> List(width) { idx -> r.getOrElse(idx) { "" } } }
}

/** Exports a sheet as UTF-8 BOM CSV with formula neutralization (`shared/documents.ts` `sheetExportCsv`). */
fun sheetExportBytes(content: String): ByteArray {
    val grid = parseCsvGrid(content)
    val body = grid.joinToString("\r\n") { row ->
        row.joinToString(",") { value ->
            val safe = if (FORMULA_CELL.containsMatchIn(value)) "'$value" else value
            if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
                "\"${safe.replace("\"", "\"\"")}\""
            } else safe
        }
    }
    return ("\uFEFF" + body).toByteArray(Charsets.UTF_8)
}

fun documentExportBytes(kind: String, content: String): ByteArray =
    if (kind == "sheet") sheetExportBytes(content) else content.toByteArray(Charsets.UTF_8)
