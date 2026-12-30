package bot.openbot.nativeapp.ui.chat

sealed interface Block {
    data class Paragraph(val text: String) : Block
    data class Heading(val level: Int, val text: String) : Block
    data class Code(val language: String, val code: String) : Block
    data class Quote(val text: String) : Block
    data class Item(val ordered: Boolean, val number: Int, val depth: Int, val checked: Boolean?, val text: String) : Block
    data class Table(val header: List<String>, val rows: List<List<String>>) : Block
    data object Rule : Block
}

sealed interface Span {
    data class Text(val text: String, val bold: Boolean = false, val italic: Boolean = false, val strike: Boolean = false) : Span
    data class Code(val text: String) : Span
    data class Link(val text: String, val url: String) : Span
}

object Markdown {
    private val FENCE = Regex("^ {0,3}(`{3,}|~{3,})\\s*([\\w+#.-]*).*$")
    private val HEADING = Regex("^ {0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val ITEM = Regex("^(\\s*)([-*+]|\\d{1,9}[.)])\\s+(\\[([ xX])]\\s+)?(.*)$")
    private val RULE = Regex("^ {0,3}([-*_])(\\s*\\1){2,}\\s*$")
    private val TABLE_SEP = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    /**
     * Where [source] can be cut so that blocks before the cut never change as more text is appended: the start of its
     * last blank line outside a code fence. Parsing the two halves gives the same blocks as parsing it whole.
     */
    fun settled(source: String): Int {
        var cut = 0
        var marker: String? = null
        var start = 0
        while (start <= source.length) {
            val end = source.indexOf('\n', start).let { if (it < 0) source.length else it }
            val line = source.substring(start, end).trimEnd('\r')
            val open = marker
            if (open != null) {
                if (line.trimStart().let { it.startsWith(open) && it.trim().all { c -> c == open[0] } }) marker = null
            } else {
                val trimmed = line.trimStart()
                if ((trimmed.startsWith("```") || trimmed.startsWith("~~~")) && end < source.length) FENCE.matchEntire(line)?.let { marker = it.groupValues[1] }
                else if (line.isBlank() && end < source.length) cut = start
            }
            start = end + 1
        }
        return cut
    }

    /** One live row owns this cache. Keep the separator too, so edits that join paragraphs invalidate it. */
    class Stream {
        private var prefix = ""
        private val closed = mutableListOf<Block>()
        private var head = emptyList<Gen>()
        private var lastTail = ""
        private var lastTailGens = emptyList<Gen>()
        private var lastOutput = emptyList<Gen>()

        fun render(text: String): List<Gen> {
            if (!text.startsWith(prefix)) {
                prefix = ""
                closed.clear()
                head = emptyList()
                lastTail = ""
                lastTailGens = emptyList()
                lastOutput = emptyList()
            }
            var tail = text.substring(prefix.length)
            var headChanged = false
            val cut = settled(tail)
            if (cut > 0) {
                closed += blocks(tail.substring(0, cut))
                // Shape together because adjacent lists can form a single component across blank lines.
                head = GenUi.shape(closed)
                val next = tail.indexOf('\n', cut) + 1
                prefix = text.substring(0, prefix.length + next)
                tail = tail.substring(next)
                headChanged = true
            }
            if (!headChanged && tail == lastTail) return lastOutput
            val tailGens = if (tail == lastTail) lastTailGens else blocks(tail).map { Gen.Plain(it) }.also {
                lastTail = tail
                lastTailGens = it
            }
            return (head + tailGens).also { lastOutput = it }
        }
    }

    fun blocks(source: String): List<Block> {
        val out = mutableListOf<Block>()
        val lines = source.replace("\r\n", "\n").split('\n')
        var i = 0
        val paragraph = StringBuilder()
        fun flush() {
            if (paragraph.isNotBlank()) out += Block.Paragraph(paragraph.toString().trim())
            paragraph.clear()
        }
        while (i < lines.size) {
            val line = lines[i]
            val fence = FENCE.matchEntire(line)
            if (fence != null) {
                flush()
                val marker = fence.groupValues[1]
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().let { it.startsWith(marker) && it.trim().all { c -> c == marker[0] } }) {
                    code.append(lines[i]).append('\n')
                    i++
                }
                out += Block.Code(fence.groupValues[2], code.toString().trimEnd('\n'))
                i++
                continue
            }
            if (line.isBlank()) { flush(); i++; continue }
            val heading = HEADING.matchEntire(line)
            if (heading != null) {
                flush(); out += Block.Heading(heading.groupValues[1].length, heading.groupValues[2]); i++
                continue
            }
            if (RULE.matches(line)) { flush(); out += Block.Rule; i++; continue }
            if (line.trimStart().startsWith(">")) {
                flush()
                val quote = StringBuilder()
                while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                    quote.append(lines[i].trimStart().removePrefix(">").removePrefix(" ")).append('\n')
                    i++
                }
                out += Block.Quote(quote.toString().trim())
                continue
            }
            if (line.contains('|') && i + 1 < lines.size && TABLE_SEP.matches(lines[i + 1])) {
                flush()
                val header = cells(line)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) { rows += cells(lines[i]); i++ }
                out += Block.Table(header, rows)
                continue
            }
            val item = ITEM.matchEntire(line)
            if (item != null) {
                flush()
                val marker = item.groupValues[2]
                val ordered = marker.first().isDigit()
                val text = StringBuilder(item.groupValues[5])
                i++
                while (i < lines.size && lines[i].isNotBlank() && ITEM.matchEntire(lines[i]) == null && FENCE.matchEntire(lines[i]) == null && lines[i].startsWith("  ")) {
                    text.append(' ').append(lines[i].trim())
                    i++
                }
                out += Block.Item(
                    ordered, if (ordered) marker.dropLast(1).toIntOrNull() ?: 1 else 0,
                    item.groupValues[1].replace("\t", "    ").length / 2,
                    item.groupValues[4].takeIf { it.isNotEmpty() }?.let { it.equals("x", true) },
                    text.toString(),
                )
                continue
            }
            if (paragraph.isNotEmpty()) paragraph.append('\n')
            paragraph.append(line.trimEnd())
            i++
        }
        flush()
        return out
    }

    private fun cells(line: String): List<String> = line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    private val URL = Regex("""https?://[^\s<>()\[\]]+[^\s<>()\[\].,;:!?'"]""")

    /** Inline markup: code, links, autolinks, bold, italic and strikethrough, with backslash escapes. */
    fun spans(text: String): List<Span> {
        val out = mutableListOf<Span>()
        val plain = StringBuilder()
        var bold = false
        var italic = false
        var strike = false
        fun flush() {
            if (plain.isNotEmpty()) out += Span.Text(plain.toString(), bold, italic, strike)
            plain.clear()
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length && text[i + 1] in "\\`*_{}[]()#+-.!~|<>") { plain.append(text[i + 1]); i += 2; continue }
            if (c == '`') {
                val ticks = text.drop(i).takeWhile { it == '`' }.length
                val end = text.indexOf("`".repeat(ticks), i + ticks)
                if (end > 0) { flush(); out += Span.Code(text.substring(i + ticks, end).trim()); i = end + ticks; continue }
            }
            if (c == '[') {
                val close = findClose(text, i)
                if (close > 0 && close + 1 < text.length && text[close + 1] == '(') {
                    val end = text.indexOf(')', close + 2)
                    if (end > 0) {
                        val url = text.substring(close + 2, end).trim().substringBefore(' ')
                        if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("mailto:")) {
                            flush(); out += Span.Link(text.substring(i + 1, close), url); i = end + 1; continue
                        }
                    }
                }
            }
            if (c == '<') {
                val end = text.indexOf('>', i)
                val inner = if (end > 0) text.substring(i + 1, end) else ""
                if (inner.startsWith("http://") || inner.startsWith("https://")) { flush(); out += Span.Link(inner, inner); i = end + 1; continue }
            }
            if (c == 'h' && (text.startsWith("http://", i) || text.startsWith("https://", i)) && (i == 0 || !text[i - 1].isLetterOrDigit())) {
                val m = URL.find(text, i)
                if (m != null && m.range.first == i) { flush(); out += Span.Link(m.value, m.value); i = m.range.last + 1; continue }
            }
            if ((c == '*' || c == '_') && text.startsWith("$c$c", i)) {
                val opening = !bold
                if (!opening || text.indexOf("$c$c", i + 2) > 0) { flush(); bold = !bold; i += 2; continue }
            }
            if (c == '~' && text.startsWith("~~", i)) {
                if (strike || text.indexOf("~~", i + 2) > 0) { flush(); strike = !strike; i += 2; continue }
            }
            if (c == '*' || c == '_') {
                val wordInside = c == '_' && i > 0 && text[i - 1].isLetterOrDigit() && i + 1 < text.length && text[i + 1].isLetterOrDigit()
                val canOpen = !italic && i + 1 < text.length && !text[i + 1].isWhitespace() && text.indexOf(c, i + 1) > 0
                val canClose = italic && i > 0 && !text[i - 1].isWhitespace()
                if (!wordInside && (canOpen || canClose)) { flush(); italic = !italic; i++; continue }
            }
            plain.append(c)
            i++
        }
        flush()
        return out
    }

    private fun findClose(text: String, open: Int): Int {
        var depth = 0
        for (j in open until text.length) {
            when (text[j]) { '[' -> depth++; ']' -> { depth--; if (depth == 0) return j } }
        }
        return -1
    }
}

enum class Token { Plain, Keyword, Text, Comment, Number }

object Highlight {
    private val KEYWORDS = setOf(
        "fun", "val", "var", "class", "object", "interface", "return", "if", "else", "when", "for", "while", "do", "in", "is", "as",
        "import", "package", "def", "function", "const", "let", "async", "await", "export", "from", "new", "this", "self", "true",
        "false", "null", "None", "True", "False", "nil", "try", "catch", "finally", "throw", "raise", "except", "with", "yield",
        "public", "private", "protected", "static", "void", "int", "string", "bool", "struct", "enum", "type", "impl", "pub", "fn",
        "match", "use", "mod", "go", "func", "package", "select", "case", "break", "continue", "default", "switch", "lambda", "elif",
        "SELECT", "FROM", "WHERE", "INSERT", "UPDATE", "DELETE", "JOIN", "ORDER", "BY", "GROUP", "echo", "then", "fi", "done", "esac",
    )

    fun tokens(code: String): List<Pair<Token, String>> {
        val out = mutableListOf<Pair<Token, String>>()
        var i = 0
        val plain = StringBuilder()
        fun flush() { if (plain.isNotEmpty()) { out += Token.Plain to plain.toString(); plain.clear() } }
        while (i < code.length) {
            val c = code[i]
            val rest = code.length - i
            when {
                c == '/' && rest > 1 && code[i + 1] == '/' || c == '#' && (i == 0 || code[i - 1] == '\n' || code[i - 1] == ' ') -> {
                    flush(); val end = code.indexOf('\n', i).let { if (it < 0) code.length else it }
                    out += Token.Comment to code.substring(i, end); i = end
                }
                c == '/' && rest > 1 && code[i + 1] == '*' -> {
                    flush(); val end = code.indexOf("*/", i + 2).let { if (it < 0) code.length else it + 2 }
                    out += Token.Comment to code.substring(i, end); i = end
                }
                c == '"' || c == '\'' || c == '`' -> {
                    flush()
                    var j = i + 1
                    while (j < code.length && code[j] != c && code[j] != '\n') { if (code[j] == '\\') j++; j++ }
                    val end = minOf(code.length, j + 1)
                    out += Token.Text to code.substring(i, end); i = end
                }
                c.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit() && code[i - 1] != '_') -> {
                    flush(); var j = i
                    while (j < code.length && (code[j].isLetterOrDigit() || code[j] == '.' || code[j] == '_')) j++
                    out += Token.Number to code.substring(i, j); i = j
                }
                c.isLetter() || c == '_' -> {
                    var j = i
                    while (j < code.length && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                    val word = code.substring(i, j)
                    if (word in KEYWORDS) { flush(); out += Token.Keyword to word } else plain.append(word)
                    i = j
                }
                else -> { plain.append(c); i++ }
            }
        }
        flush()
        return out
    }
}

/** A table as it was written, ready for another Markdown reader. */
internal fun tableMarkdown(table: Block.Table): String {
    val wide = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
    fun line(cells: List<String>) = (0 until wide).joinToString(" | ", "| ", " |") { cells.getOrElse(it) { "" }.replace("\n", " ").replace(Regex("(?<!\\\\)\\|"), "\\\\|") }
    return (listOf(line(table.header), line(List(wide) { "---" })) + table.rows.map(::line)).joinToString("\n")
}

/** A table for a spreadsheet: each cell's words without their Markdown marks. */
internal fun tableCsv(table: Block.Table): String = (listOf(table.header) + table.rows).joinToString("\n") { row ->
    row.joinToString(",") { cell -> plainCell(cell).let { if (it.any { c -> c in ",\"\r\n" }) "\"${it.replace("\"", "\"\"")}\"" else it } }
}

private fun plainCell(cell: String) = cell
    .replace(Regex("""!?\[([^\]]*)]\([^)]*\)"""), "$1")
    .replace(Regex("""(\*\*|__|~~|`)(.+?)\1"""), "$2")
    .replace(Regex("""(?<![\w*])\*(\S(?:.*?\S)?)\*(?![\w*])"""), "$1")
    .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), " ")
    .replace(Regex("""\\([\\|*_`~\[\]])"""), "$1").trim()
