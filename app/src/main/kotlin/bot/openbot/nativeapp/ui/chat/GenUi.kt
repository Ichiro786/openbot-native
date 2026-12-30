package bot.openbot.nativeapp.ui.chat

import io.github.ichiro786.openbotnative.data.openbot.isChartLanguage
import io.github.ichiro786.openbotnative.data.openbot.isDiagramLanguage

/**
 * The generative layer over a reply's markdown: shapes an agent already writes (task lists, comparison tables,
 * "**Label:** value" lists, unified diffs, long code, closing offers of what to do next) are recognised and drawn as
 * native components instead of plain text. Recognition is pure and conservative: anything that does not fully match a
 * shape stays the markdown block it was, so a payload cut off mid-stream falls back to clean markdown on its own and is
 * promoted only once it settles.
 */
sealed interface Gen {
    data class Express(val root: ExpressNode) : Gen

    /** A plain markdown block, drawn as before. */
    data class Plain(val block: Block) : Gen

    /** Two or more consecutive task-list items: a status timeline. */
    data class Steps(val steps: List<Step>) : Gen

    /** A table with a label column and two or more value columns: a comparison card. */
    data class Compare(val header: List<String>, val rows: List<List<String>>) : Gen

    /** Three or more "**Label:** value" list items: a facts card. */
    data class Facts(val facts: List<Pair<String, String>>) : Gen

    /** A unified diff: a collapsible preview with added and removed counts. */
    data class Diff(val file: String?, val lines: List<DiffLine>, val added: Int, val removed: Int) : Gen

    /** Code longer than [GenUi.FOLD_LINES] lines: shown folded to its first lines until opened. */
    data class LongCode(val language: String, val code: String, val lineCount: Int) : Gen
}

data class Step(val done: Boolean, val text: String)

enum class DiffKind { Context, Added, Removed, Hunk, Header }

data class DiffLine(val kind: DiffKind, val text: String)

object GenUi {
    const val FOLD_LINES = 14
    const val MAX_CHIPS = 4
    const val CHIP_CHARS = 64

    private val FACT = Regex("^\\*\\*([^*]{1,40}?):?\\*\\*:?\\s+(.+)$")
    private val OFFER = Regex(
        "(would you like|do you want|want me to|shall i|should i|i can also|next steps?|options?|choose|pick one|which (one|would)|let me know)",
        RegexOption.IGNORE_CASE,
    )

    fun shape(blocks: List<Block>): List<Gen> {
        val out = mutableListOf<Gen>()
        var i = 0
        while (i < blocks.size) {
            val block = blocks[i]
            if (block is Block.Item && block.checked != null && block.depth == 0) {
                val run = run(blocks, i) { it is Block.Item && it.checked != null && it.depth == 0 }
                if (run.size >= 2) {
                    out += Gen.Steps(run.map { val item = it as Block.Item; Step(item.checked == true, item.text) })
                    i += run.size
                    continue
                }
            }
            if (block is Block.Item && block.checked == null && block.depth == 0 && FACT.matches(block.text)) {
                val run = run(blocks, i) { it is Block.Item && it.checked == null && it.depth == 0 && FACT.matches(it.text) }
                if (run.size >= 3) {
                    out += Gen.Facts(run.map { fact((it as Block.Item).text)!! })
                    i += run.size
                    continue
                }
            }
            out += when {
                block is Block.Code && block.language.lowercase() in setOf("a2ui", "a2ui-express") ->
                    ExpressParser.parse(block.code)?.let { Gen.Express(it) } ?: Gen.Plain(block)
                block is Block.Table && compares(block) -> Gen.Compare(block.header, block.rows.map { pad(it, block.header.size) })
                // A chart is drawn from its text, so it is never folded up as long code.
                block is Block.Code && (isChartLanguage(block.language) || isDiagramLanguage(block.language) || block.language.equals("stats", true)) -> Gen.Plain(block)
                block is Block.Code && isDiff(block) -> diff(block.code)
                block is Block.Code && block.code.lines().size > FOLD_LINES -> Gen.LongCode(block.language, block.code, block.code.lines().size)
                else -> Gen.Plain(block)
            }
            i++
        }
        return out
    }

    private inline fun run(blocks: List<Block>, from: Int, fits: (Block) -> Boolean): List<Block> {
        var end = from
        while (end < blocks.size && fits(blocks[end])) end++
        return blocks.subList(from, end)
    }

    fun fact(text: String): Pair<String, String>? = FACT.matchEntire(text)?.let { it.groupValues[1].trim().trimEnd(':') to it.groupValues[2].trim() }

    /** A table compares when it has a label column, at least two value columns and at least two rows of values. */
    fun compares(table: Block.Table): Boolean =
        table.header.size in 3..6 && table.rows.size >= 2 && table.rows.all { it.size >= table.header.size - 1 }

    private fun pad(row: List<String>, size: Int): List<String> = if (row.size >= size) row.take(size) else row + List(size - row.size) { "" }

    fun isDiff(code: Block.Code): Boolean {
        val language = code.language.lowercase()
        if (language == "diff" || language == "patch") return true
        val lines = code.code.lines()
        return lines.any { it.startsWith("@@ ") } && lines.any { it.startsWith("+") || it.startsWith("-") }
    }

    fun diff(code: String): Gen.Diff {
        var file: String? = null
        var added = 0
        var removed = 0
        val lines = code.lines().map { line ->
            when {
                line.startsWith("+++ ") -> { file = line.removePrefix("+++ ").removePrefix("b/").trim().takeIf { it != "/dev/null" } ?: file; DiffLine(DiffKind.Header, line) }
                line.startsWith("--- ") -> { if (file == null) file = line.removePrefix("--- ").removePrefix("a/").trim().takeIf { it != "/dev/null" }; DiffLine(DiffKind.Header, line) }
                line.startsWith("diff ") || line.startsWith("index ") -> DiffLine(DiffKind.Header, line)
                line.startsWith("@@") -> DiffLine(DiffKind.Hunk, line)
                line.startsWith("+") -> { added++; DiffLine(DiffKind.Added, line) }
                line.startsWith("-") -> { removed++; DiffLine(DiffKind.Removed, line) }
                else -> DiffLine(DiffKind.Context, line)
            }
        }
        return Gen.Diff(file, lines, added, removed)
    }

    /**
     * Replies the agent offers at the end of its message, as tap-to-send chips: a final list of two to [MAX_CHIPS]
     * short, single-line items right after a paragraph or heading that asks which one (or names next steps). Items
     * that hold links, code or formatting are not offers, and nothing is offered while the reply is still streaming.
     */
    fun chips(blocks: List<Block>): List<String> {
        val tail = blocks.takeLastWhile { it is Block.Item }
        if (tail.size !in 2..MAX_CHIPS || tail.any { (it as Block.Item).depth != 0 || it.checked != null }) return emptyList()
        val lead = blocks.getOrNull(blocks.size - tail.size - 1) ?: return emptyList()
        val ask = when (lead) { is Block.Paragraph -> lead.text; is Block.Heading -> lead.text; else -> return emptyList() }
        val lastLine = ask.lines().last().trim()
        if (!(OFFER.containsMatchIn(lastLine) || lastLine.endsWith("?") || lastLine.endsWith(":"))) return emptyList()
        val items = tail.map { clean((it as Block.Item).text) }
        if (items.any { it.isEmpty() || it.length > CHIP_CHARS || it.contains("http") || it.contains('`') }) return emptyList()
        return items
    }

    private fun clean(text: String): String = text.replace("**", "").replace("__", "").trim().trimEnd('.', ';', ',')
}
