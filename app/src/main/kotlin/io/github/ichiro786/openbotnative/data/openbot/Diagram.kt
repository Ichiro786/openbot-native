package io.github.ichiro786.openbotnative.data.openbot

import java.time.LocalDate

// Mermaid text read into shapes that the app draws itself. A kind that isn't read here stays a code block.

internal enum class NodeShape { Box, Round, Pill, Circle, Diamond, Hexagon, Drum, Start, End, Bar }
internal enum class LineStyle { Plain, Dashed, Thick, Hidden }
/** What a line ends in. */
internal enum class Tip { None, Arrow, Hollow, Diamond, Open, Cross, Dot }

internal class DiagramNode(val id: String, val title: String, val shape: NodeShape, val lines: List<String> = emptyList(), val group: String? = null)
internal class DiagramLink(val from: String, val to: String, val label: String = "", val style: LineStyle = LineStyle.Plain, val start: Tip = Tip.None, val end: Tip = Tip.Arrow, val fromNote: String = "", val toNote: String = "")
internal class DiagramGroup(val id: String, val title: String, val parent: String?)

internal sealed interface Diagram {
    val title: String?
    class Graph(override val title: String?, val sideways: Boolean, val reversed: Boolean, val nodes: List<DiagramNode>, val links: List<DiagramLink>, val groups: List<DiagramGroup>) : Diagram
    class Sequence(override val title: String?, val actors: List<Pair<String, String>>, val steps: List<Step>) : Diagram
    class Pie(override val title: String?, val slices: List<Pair<String, Double>>) : Diagram
    class Plan(override val title: String?, val rows: List<PlanRow>) : Diagram
    class Story(override val title: String?, val rows: List<StoryRow>) : Diagram
}
internal sealed interface Step {
    class Message(val from: Int, val to: Int, val text: String, val dashed: Boolean, val tip: Tip) : Step
    class Note(val first: Int, val last: Int, val text: String) : Step
    class Open(val kind: String, val text: String) : Step
    class Turn(val text: String) : Step
    data object Close : Step
}
internal class PlanRow(val section: String?, val name: String, val start: LocalDate, val end: LocalDate, val done: Boolean, val active: Boolean, val critical: Boolean, val milestone: Boolean)
internal class StoryRow(val section: String?, val name: String, val notes: List<String>)

private const val MOST = 300

internal fun isDiagramLanguage(language: String?) = language.equals("mermaid", true) || language.equals("mmd", true)

internal fun parseDiagram(source: String): Diagram? = runCatching {
    var title: String? = null
    var text = source.replace("\r\n", "\n").trim()
    if (text.startsWith("---\n")) {
        val head = text.removePrefix("---\n").substringBefore("\n---", "")
        title = Regex("(?m)^title:\\s*(.+)$").find(head)?.groupValues?.get(1)?.trim()?.trim('"', '\'')
        text = text.removePrefix("---\n").substringAfter("\n---", text).trim()
    }
    val lines = text.replace(Regex("%%\\{[\\s\\S]*?\\}%%"), "").lines().map { it.substringBefore("%%").trimEnd() }.filter { it.isNotBlank() }
    val first = lines.firstOrNull()?.trim() ?: return null
    val rest = lines.drop(1)
    when (first.substringBefore(' ').lowercase()) {
        "graph", "flowchart", "flowchart-elk" -> flowchart(title, first.substringAfter(' ', "TB"), rest)
        "statediagram", "statediagram-v2" -> states(title, rest)
        "classdiagram", "classdiagram-v2" -> classes(title, rest)
        "erdiagram" -> entities(title, rest)
        "sequencediagram" -> sequence(title, rest)
        "pie" -> pie(title, first.substringAfter(' ', ""), rest)
        "gantt" -> gantt(title, rest)
        "mindmap" -> mindmap(title, rest)
        "timeline", "journey" -> story(title, rest)
        else -> null
    }
}.getOrNull()

/** Label text: quotes, line breaks, entities and Markdown marks become plain words. */
private fun words(raw: String): String = raw.trim().removeSurrounding("\"").removeSurrounding("`").replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace("\\n", "\n")
    .replace(Regex("</?(?:b|i|u|em|strong|small|code|span|sub|sup)(?: [^>]*)?>", RegexOption.IGNORE_CASE), "").replace(Regex("(\\*\\*|__)(.+?)\\1"), "$2")
    .replace("#quot;", "\"").replace("#35;", "#").replace("#lt;", "<").replace("#gt;", ">").replace("#amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
    .lines().joinToString("\n") { it.trim() }.trim().take(400)

private class GraphMaker {
    val nodes = LinkedHashMap<String, DiagramNode>()
    val links = mutableListOf<DiagramLink>()
    val groups = LinkedHashMap<String, DiagramGroup>()
    val open = ArrayDeque<String>()
    fun node(id: String, title: String? = null, shape: NodeShape? = null, lines: List<String>? = null) {
        val old = nodes[id]
        check(old != null || nodes.size < MOST)
        nodes[id] = DiagramNode(id, title ?: old?.title ?: id, shape ?: old?.shape ?: NodeShape.Box, lines ?: old?.lines.orEmpty(), old?.group ?: open.lastOrNull())
    }
    fun graph(title: String?, way: String): Diagram? {
        // A line to a group goes to the first thing inside it.
        fun real(id: String): String? = if (id in groups) nodes.values.firstOrNull { within(it.group, id) }?.id else id
        val kept = links.mapNotNull { link -> val from = real(link.from) ?: return@mapNotNull null; val to = real(link.to) ?: return@mapNotNull null; DiagramLink(from, to, link.label, link.style, link.start, link.end, link.fromNote, link.toNote) }
        val shown = nodes.values.filter { it.id !in groups }
        if (shown.isEmpty()) return null
        return Diagram.Graph(title, way.uppercase() in setOf("LR", "RL"), way.uppercase() in setOf("RL", "BT"), shown, kept, groups.values.toList())
    }
    private fun within(group: String?, wanted: String): Boolean { var at = group; while (at != null) { if (at == wanted) return true; at = groups[at]?.parent }; return false }
}

private val shapes = listOf(
    Triple("(((", ")))", NodeShape.Circle), Triple("([", "])", NodeShape.Pill), Triple("((", "))", NodeShape.Circle), Triple("[(", ")]", NodeShape.Drum), Triple("[[", "]]", NodeShape.Box),
    Triple("{{", "}}", NodeShape.Hexagon), Triple("[/", "/]", NodeShape.Box), Triple("[/", "\\]", NodeShape.Box), Triple("[\\", "\\]", NodeShape.Box), Triple("[\\", "/]", NodeShape.Box),
    Triple("[", "]", NodeShape.Box), Triple("(", ")", NodeShape.Round), Triple("{", "}", NodeShape.Diamond), Triple(">", "]", NodeShape.Box))
private val nodeName = Regex("""(?:[\p{L}\p{N}_:.]|-(?![-.>=]))+""")
private val plainLink = Regex("""\s*([<xo])?(-{2,}|={2,}|-\.+-|~{3,})(>|[xo](?=\s))?\s*(?:\|([^|]*)\|)?\s*""")
private val wordLink = Regex("""\s*([<xo])?(--|==|-\.)\s*(\S(?:.*?\S)??)\s*(-{2,}|={2,}|\.+-)(>|[xo](?=\s))?\s*""")

/** Splits statements at `;` outside quotes and brackets. */
private fun statements(lines: List<String>) = lines.flatMap { line ->
    val out = mutableListOf(StringBuilder()); var quoted = false; var depth = 0
    for (c in line) {
        if (c == '"') quoted = !quoted
        if (!quoted) { if (c in "[({") depth++; if (c in "])}") depth-- }
        if (c == ';' && !quoted && depth <= 0) out += StringBuilder() else out.last().append(c)
    }
    out.map { it.toString().trim() }.filter(String::isNotEmpty)
}

private fun flowchart(title: String?, way: String, lines: List<String>): Diagram? {
    val make = GraphMaker()
    for (line in statements(lines)) {
        val word = line.substringBefore(' ').lowercase()
        when (word) {
            "end" -> { make.open.removeLastOrNull(); continue }
            "classdef", "class", "style", "linkstyle", "click", "direction", "acctitle", "accdescr" -> continue
            "subgraph" -> {
                val said = line.substringAfter(' ', "").trim()
                val match = Regex("""^([^\s\[]+)\s*\[(.*)]$""").find(said)
                val id = match?.groupValues?.get(1) ?: said.ifEmpty { "group ${make.groups.size}" }.trim('"')
                make.groups[id] = DiagramGroup(id, words(match?.groupValues?.get(2) ?: said), make.open.lastOrNull())
                make.open.addLast(id); continue
            }
        }
        var at = 0
        fun nodes(): List<String>? {
            val found = mutableListOf<String>()
            while (true) {
                while (at < line.length && line[at] == ' ') at++
                val name = nodeName.matchAt(line, at) ?: return found.ifEmpty { null }
                val id = name.value; at = name.range.last + 1
                var label: String? = null; var shape: NodeShape? = null
                if (line.startsWith("@{", at)) {
                    val close = line.indexOf('}', at); if (close < 0) return null
                    label = Regex("""label:\s*"([^"]*)"""").find(line.substring(at, close))?.groupValues?.get(1)?.let(::words); at = close + 1
                } else for ((open, end, form) in shapes) {
                    if (!line.startsWith(open, at)) continue
                    val from = at + open.length
                    // Quoted labels may hold the closing marks themselves.
                    val quote = if (line.getOrNull(from) == '"') line.indexOf('"', from + 1) else -1
                    val close = line.indexOf(end, if (quote > 0) quote else from)
                    if (close < 0) continue
                    label = words(line.substring(from, close)); shape = form; at = close + end.length; break
                }
                if (line.startsWith(":::", at)) at = (nodeName.matchAt(line, at + 3)?.range?.last ?: (at + 2)) + 1
                if (id !in make.groups) make.node(id, label, shape)
                found += id
                val and = Regex("""\s*&\s*""").matchAt(line, at) ?: return found
                at = and.range.last + 1
            }
        }
        var from = nodes() ?: continue
        while (at < line.length) {
            val plain = plainLink.matchAt(line, at)?.takeIf { it.groupValues[2].length > 2 || it.groupValues[3].isNotEmpty() }
            val link = plain ?: wordLink.matchAt(line, at) ?: break
            at = link.range.last + 1
            val (start, body) = link.destructured
            val head = if (plain != null) link.groupValues[3] else link.groupValues[5]
            val said = if (plain != null) link.groupValues[4] else link.groupValues[3]
            val to = nodes() ?: break
            val style = when { body.startsWith("=") -> LineStyle.Thick; "." in body -> LineStyle.Dashed; body.startsWith("~") -> LineStyle.Hidden; else -> LineStyle.Plain }
            fun tip(mark: String) = when (mark) { ">", "<" -> Tip.Arrow; "x" -> Tip.Cross; "o" -> Tip.Dot; else -> Tip.None }
            for (a in from) for (b in to) if (make.links.size < MOST * 2) make.links += DiagramLink(a, b, words(said), style, tip(start), tip(head))
            from = to
        }
    }
    return make.graph(title, way.trim())
}

private fun states(title: String?, lines: List<String>): Diagram? {
    val make = GraphMaker(); var way = "TB"; var note = false
    fun name(raw: String, start: Boolean): String {
        val id = raw.trim().substringBefore(":::")
        if (id != "[*]") { val bare = id.substringBefore("<<").trim(); if (bare !in make.groups) make.node(bare); return bare }
        val scope = make.open.lastOrNull().orEmpty()
        return "${if (start) "start" else "end"} of $scope".also { make.node(it, "", if (start) NodeShape.Start else NodeShape.End) }
    }
    for (raw in lines) {
        val line = raw.trim()
        if (note) { if (line.equals("end note", true)) note = false; continue }
        when {
            line == "}" -> make.open.removeLastOrNull()
            line.startsWith("direction ") -> if (make.open.isEmpty()) way = line.substringAfter(' ').trim()
            line.startsWith("note ", true) -> note = ':' !in line
            line == "--" || line.startsWith("classDef") || line.startsWith("class ") || line.startsWith("hide ") || line.startsWith("scale ") -> Unit
            "-->" in line -> {
                val from = name(line.substringBefore("-->"), true); val right = line.substringAfter("-->")
                val to = name(Regex(""":(?!:)""").split(right, 2)[0], false)
                make.links += DiagramLink(from, to, words(right.substringAfter(':', "").takeUnless { ":::" in right } .orEmpty()))
            }
            line.startsWith("state ") -> {
                val said = line.removePrefix("state ").trim()
                val alias = Regex(""""([^"]*)"\s+as\s+([^\s{]+)""").find(said)
                val id = alias?.groupValues?.get(2) ?: said.substringBefore('{').substringBefore("<<").trim()
                if (said.endsWith("{")) { make.nodes.remove(id); make.groups[id] = DiagramGroup(id, words(alias?.groupValues?.get(1) ?: id), make.open.lastOrNull()); make.open.addLast(id) }
                else make.node(id, alias?.groupValues?.get(1)?.let(::words) ?: if ("<<" in said) "" else null, when { "<<choice>>" in said -> NodeShape.Diamond; "<<fork>>" in said || "<<join>>" in said -> NodeShape.Bar; else -> NodeShape.Round })
            }
            ':' in line -> line.substringBefore(':').trim().let { id -> make.node(id, words(line.substringAfter(':'))) }
            else -> name(line, true)
        }
    }
    return (make.graph(title, way) as Diagram.Graph?)?.let { graph ->
        Diagram.Graph(graph.title, graph.sideways, graph.reversed, graph.nodes.map { if (it.shape == NodeShape.Box) DiagramNode(it.id, it.title, NodeShape.Round, it.lines, it.group) else it }, graph.links, graph.groups)
    }
}

private val relation = Regex("""^(\S+?)(?:\s+"([^"]*)")?\s*(<\|--|--\|>|<\|\.\.|\.\.\|>|\*--|--\*|o--|--o|<--|-->|<\.\.|\.\.>|--|\.\.)\s*(?:"([^"]*)"\s+)?([^\s:]+)\s*(?::\s*(.*))?$""")
private fun generic(name: String) = name.replace(Regex("~([^~]*)~"), "<$1>")

private fun classes(title: String?, lines: List<String>): Diagram? {
    val make = GraphMaker(); var way = "TB"; var inside: String? = null
    fun add(id: String, line: String) { make.node(id, lines = make.nodes[id]?.lines.orEmpty() + generic(line.trim()).take(200)) }
    for (raw in lines) {
        val line = raw.trim(); val open = inside
        if (open != null) { if (line == "}") inside = null else add(open, line); continue }
        val link = relation.find(line)
        when {
            line == "}" -> make.open.removeLastOrNull()
            line.startsWith("direction ") -> way = line.substringAfter(' ').trim()
            line.startsWith("namespace ") -> line.removePrefix("namespace ").substringBefore('{').trim().let { make.groups[it] = DiagramGroup(it, it, make.open.lastOrNull()); make.open.addLast(it) }
            line.startsWith("class ") -> {
                val said = line.removePrefix("class ").substringBefore(":::").trim()
                val id = said.substringBefore('{').substringBefore('[').substringBefore('~').trim()
                make.node(id, Regex("""\["([^"]*)"]""").find(said)?.groupValues?.get(1) ?: generic(said.substringBefore('{').trim()))
                if (said.endsWith("{")) inside = id
                else if (said.endsWith("}")) said.substringAfter('{').removeSuffix("}").split(';').filter(String::isNotBlank).forEach { add(id, it) }
            }
            line.startsWith("<<") -> add(line.substringAfter(">>").trim(), line.substringBefore(">>") + ">>")
            line.startsWith("note") || line.startsWith("style ") || line.startsWith("click ") || line.startsWith("link ") || line.startsWith("callback ") || line.startsWith("classDef") || line.startsWith("cssClass") -> Unit
            link != null -> {
                val (left, leftNote, mark, rightNote, right, label) = link.destructured
                val a = left.substringBefore('~'); val b = right.substringBefore('~')
                make.node(a, make.nodes[a]?.title ?: generic(left)); make.node(b, make.nodes[b]?.title ?: generic(right))
                val start = when { mark.startsWith("<|") -> Tip.Hollow; mark.startsWith("*") -> Tip.Diamond; mark.startsWith("o") -> Tip.Open; mark.startsWith("<") -> Tip.Arrow; else -> Tip.None }
                val end = when { mark.endsWith("|>") -> Tip.Hollow; mark.endsWith("*") -> Tip.Diamond; mark.endsWith("o") -> Tip.Open; mark.endsWith(">") -> Tip.Arrow; else -> Tip.None }
                make.links += DiagramLink(a, b, words(label), if (".." in mark) LineStyle.Dashed else LineStyle.Plain, start, end, leftNote, rightNote)
            }
            ':' in line -> add(line.substringBefore(':').trim().also { make.node(it) }, line.substringAfter(':'))
        }
    }
    return make.graph(title, way)
}

private val entityLink = Regex("""^("[^"]+"|\S+)\s+([|}][|o])(--|\.\.)([|o][|{])\s+("[^"]+"|\S+)\s*(?::\s*(.*))?$""")
private fun entities(title: String?, lines: List<String>): Diagram? {
    val make = GraphMaker(); var way = "TB"; var inside: String? = null
    fun entity(raw: String): String { val match = Regex("""^([^\[]+)\[(.*)]$""").find(raw); val id = (match?.groupValues?.get(1) ?: raw).trim().trim('"'); make.node(id, match?.groupValues?.get(2)?.let(::words)); return id }
    fun many(mark: String) = when (mark.toSet()) { setOf('|') -> "1"; setOf('|', 'o') -> "0..1"; setOf('}', '|'), setOf('{', '|') -> "1..n"; else -> "0..n" }
    for (raw in lines) {
        val line = raw.trim(); val open = inside
        if (open != null) { if (line == "}") inside = null else make.node(open, lines = make.nodes[open]?.lines.orEmpty() + line.replace(Regex("\\s+"), " ").take(200)); continue }
        val link = entityLink.find(line)
        when {
            line.startsWith("direction ") -> way = line.substringAfter(' ').trim()
            link != null -> { val (a, left, body, right, b, label) = link.destructured; make.links += DiagramLink(entity(a), entity(b), words(label), if (body == "..") LineStyle.Dashed else LineStyle.Plain, Tip.None, Tip.None, many(left), many(right)) }
            line.endsWith("{") -> inside = entity(line.removeSuffix("{").trim())
            line.startsWith("style ") || line.startsWith("classDef") || line.startsWith("class ") -> Unit
            else -> entity(line)
        }
    }
    return make.graph(title, way)
}

private val messageLine = Regex("""^(.+?)\s*(<<-->>|<<->>|-->>|->>|--x|-x|--\)|-\)|-->|->)\s*[+-]?\s*(.+?)\s*:\s*(.*)$""")
private fun sequence(title: String?, lines: List<String>): Diagram? {
    var name = title; val actors = LinkedHashMap<String, String>(); val steps = mutableListOf<Step>(); var count = 0; var numbered = false; var boxes = 0; val kinds = ArrayDeque<Boolean>()
    fun actor(raw: String): Int { val id = raw.trim(); if (id !in actors) { check(actors.size < 40); actors[id] = id }; return actors.keys.indexOf(id) }
    for (raw in lines) {
        if (steps.size >= MOST * 2) break
        val line = raw.trim(); val word = line.substringBefore(' ').lowercase(); val rest = line.substringAfter(' ', "").trim()
        when (word) {
            "participant", "actor", "create" -> {
                val said = if (word == "create") rest.substringAfter(' ') else rest
                val parts = said.split(Regex("\\s+as\\s+"), 2); actor(parts[0].substringBefore("@{")); actors[parts[0].substringBefore("@{").trim()] = words(parts.getOrElse(1) { parts[0] })
            }
            "title", "title:" -> name = words(rest)
            "autonumber" -> numbered = true
            "activate", "deactivate", "destroy", "link", "links", "acctitle:", "accdescr:" -> Unit
            "note" -> {
                val match = Regex("""^(over|left of|right of)\s+([^:]+):\s*(.*)$""", RegexOption.IGNORE_CASE).find(rest) ?: continue
                val who = match.groupValues[2].split(',').map(::actor); steps += Step.Note(who.min(), who.max(), words(match.groupValues[3]))
            }
            "loop", "alt", "opt", "par", "critical", "break" -> { kinds.addLast(true); steps += Step.Open(word, words(rest)) }
            "rect", "box" -> { kinds.addLast(false); boxes++ }
            "else", "and", "option" -> steps += Step.Turn(words(rest).ifEmpty { word })
            "end" -> if (kinds.removeLastOrNull() == true) steps += Step.Close
            else -> {
                val match = messageLine.find(line) ?: continue
                val (from, mark, to, text) = match.destructured
                count++
                steps += Step.Message(actor(from), actor(to), (if (numbered) "$count. " else "") + words(text), mark.startsWith("--") || "-->>" in mark, when { mark.endsWith("x") -> Tip.Cross; mark.endsWith(")") -> Tip.Open; mark.endsWith(">>") -> Tip.Arrow; else -> Tip.None })
            }
        }
    }
    repeat(kinds.count { it }) { steps += Step.Close }
    return if (actors.isEmpty()) null else Diagram.Sequence(name, actors.toList(), steps)
}

private fun pie(title: String?, head: String, lines: List<String>): Diagram? {
    var name = title ?: head.substringAfter("title ", "").trim().ifEmpty { null }
    val slices = lines.mapNotNull { raw ->
        val line = raw.trim()
        if (line.startsWith("title ")) { name = line.removePrefix("title ").trim(); return@mapNotNull null }
        Regex("""^"([^"]*)"\s*:\s*([0-9.]+)$""").find(line)?.let { words(it.groupValues[1]) to (it.groupValues[2].toDoubleOrNull() ?: 0.0) }
    }.filter { it.second > 0 }.take(40)
    return if (slices.isEmpty()) null else Diagram.Pie(name, slices)
}

private fun gantt(title: String?, lines: List<String>): Diagram? {
    var name = title; var section: String? = null; var format = "yyyy-MM-dd"; val rows = mutableListOf<PlanRow>(); val ends = HashMap<String, LocalDate>(); val starts = HashMap<String, LocalDate>()
    fun date(raw: String) = runCatching { LocalDate.parse(raw.trim().let { if (format == "yyyy-MM-dd") it.take(10) else it }, java.time.format.DateTimeFormatter.ofPattern(format)) }.getOrNull()
    fun span(raw: String): Long? = Regex("""^(\d+(?:\.\d+)?)(ms|s|m|h|d|w|M|y)$""").find(raw.trim())?.let { val n = it.groupValues[1].toDouble(); when (it.groupValues[2]) { "d" -> n; "w" -> n * 7; "M" -> n * 30; "y" -> n * 365; else -> 1.0 }.toLong().coerceAtLeast(1) }
    for (raw in lines) {
        val line = raw.trim()
        when {
            line.startsWith("title ") -> name = line.removePrefix("title ").trim()
            line.startsWith("dateFormat ") -> format = line.removePrefix("dateFormat ").trim().replace("YYYY", "yyyy").replace("DD", "dd")
            line.startsWith("section ") -> section = line.removePrefix("section ").trim()
            line.substringBefore(' ') in setOf("axisFormat", "excludes", "todayMarker", "tickInterval", "weekday", "inclusiveEndDates", "includes", "click") -> Unit
            ':' in line -> {
                val marks = setOf("done", "active", "crit", "milestone", "vert")
                val parts = line.substringAfter(':').split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val flags = parts.filter { it in marks }.toSet(); val left = parts.filter { it !in marks }.toMutableList()
                val id = left.firstOrNull()?.takeIf { left.size > 1 && date(it) == null && !it.startsWith("after ") && span(it) == null || left.size == 3 }?.also { left.removeAt(0) }
                val begin = left.firstOrNull()?.let { said -> if (said.startsWith("after ")) said.removePrefix("after ").split(' ').mapNotNull { ends[it] }.maxOrNull() else date(said) }
                val start = begin ?: rows.lastOrNull()?.end ?: return null
                val said = if (begin != null || left.firstOrNull()?.startsWith("after ") == true) left.getOrNull(1) else left.firstOrNull()
                val end = said?.let { date(it) ?: span(it)?.let(start::plusDays) ?: it.takeIf { until -> until.startsWith("until ") }?.let { until -> starts[until.removePrefix("until ")] } } ?: start.plusDays(1)
                if (id != null) { ends[id] = end; starts[id] = start }
                if (rows.size < MOST) rows += PlanRow(section, line.substringBefore(':').trim(), start, maxOf(end, start), "done" in flags, "active" in flags, "crit" in flags, "milestone" in flags)
            }
        }
    }
    return if (rows.isEmpty()) null else Diagram.Plan(name, rows)
}

private fun mindmap(title: String?, lines: List<String>): Diagram? {
    val make = GraphMaker(); val above = ArrayDeque<Pair<Int, String>>()
    lines.forEachIndexed { index, line ->
        val said = line.trim()
        if (said.startsWith("::") || said.startsWith(":::")) return@forEachIndexed
        val depth = line.length - line.trimStart().length
        while (above.isNotEmpty() && above.last().first >= depth) above.removeLast()
        val shape = shapes.firstOrNull { (open, end) -> open in said && said.endsWith(end) }
        val id = "m$index"
        make.node(id, words(shape?.let { said.substringAfter(it.first).removeSuffix(it.second) } ?: said), shape?.third ?: if (above.isEmpty()) NodeShape.Pill else NodeShape.Round)
        above.lastOrNull()?.let { make.links += DiagramLink(it.second, id, end = Tip.None) }
        above.addLast(depth to id)
    }
    return make.graph(title, "LR")
}

private fun story(title: String?, lines: List<String>): Diagram? {
    var name = title; var section: String? = null; val rows = mutableListOf<StoryRow>()
    for (raw in lines) {
        val line = raw.trim()
        when {
            line.startsWith("title ") -> name = words(line.removePrefix("title "))
            line.startsWith("section ") -> section = words(line.removePrefix("section "))
            line.startsWith(":") -> rows.removeLastOrNull()?.let { rows += StoryRow(it.section, it.name, it.notes + line.split(':').map(::words).filter(String::isNotEmpty)) }
            rows.size < MOST -> line.split(Regex("\\s*:\\s+|\\s+:\\s*")).map(::words).let { rows += StoryRow(section, it[0], it.drop(1).filter(String::isNotEmpty)) }
        }
    }
    return if (rows.isEmpty()) null else Diagram.Story(name, rows)
}

// ---- Placing a graph.

internal class Placed(val x: Float, val y: Float, val width: Float, val height: Float) {
    val midX get() = x + width / 2
    val midY get() = y + height / 2
}
internal class GraphPlaces(val width: Float, val height: Float, val nodes: Map<String, Placed>, val routes: List<List<Pair<Float, Float>>>, val groups: Map<String, Placed>)

/**
 * Places a graph in layers: each arrow points to a later layer where it can, neighbours in a layer are ordered to cross
 * little, and a line over several layers gets its own lane past them. [size] measures a node; [label] measures a line's words.
 */
internal fun placeGraph(graph: Diagram.Graph, gap: Float, layerGap: Float, size: (DiagramNode) -> Pair<Float, Float>, label: (DiagramLink) -> Pair<Float, Float> = { 0f to 0f }): GraphPlaces {
    val ids = graph.nodes.map { it.id }; val at = ids.withIndex().associate { it.value to it.index }
    val sizes = graph.nodes.map(size)
    // Along the flow (deep) and across it (wide), whichever way the graph runs.
    val wide = sizes.map { if (graph.sideways) it.second else it.first }.toMutableList(); val deep = sizes.map { if (graph.sideways) it.first else it.second }.toMutableList()
    val links = graph.links.map { at.getValue(it.from) to at.getValue(it.to) }
    // Turn around the arrows that close a loop.
    val state = IntArray(ids.size); val back = HashSet<Int>(); val out = Array(ids.size) { mutableListOf<Int>() }
    links.forEachIndexed { index, (from, _) -> out[from] += index }
    val entry = ids.indices.sortedBy { node -> links.count { it.second == node && it.first != node } }
    fun visit(first: Int) {
        val stack = ArrayDeque<Pair<Int, Int>>(); stack.addLast(first to 0); state[first] = 1
        while (stack.isNotEmpty()) {
            val (node, next) = stack.removeLast()
            if (next >= out[node].size) { state[node] = 2; continue }
            stack.addLast(node to next + 1)
            val link = out[node][next]; val to = links[link].second
            if (state[to] == 1) back += link else if (state[to] == 0) { state[to] = 1; stack.addLast(to to 0) }
        }
    }
    entry.forEach { if (state[it] == 0) visit(it) }
    val forward = links.mapIndexed { index, (a, b) -> if (index in back) b to a else a to b }
    val rank = IntArray(ids.size)
    var moved = true; var rounds = 0
    while (moved && rounds++ <= ids.size) { moved = false; for ((a, b) in forward) if (a != b && rank[b] < rank[a] + 1) { rank[b] = rank[a] + 1; moved = true } }
    // A source sits right above what it leads to, not at the very top.
    for (node in ids.indices) if (forward.none { it.second == node && it.first != node }) forward.filter { it.first == node && it.second != node }.minOfOrNull { rank[it.second] }?.let { rank[node] = it - 1 }
    val ranks = rank.toMutableList(); val lanes = ArrayList<List<Int>>()
    for ((index, pair) in forward.withIndex()) {
        val (a, b) = pair; val through = mutableListOf<Int>(); val words = label(graph.links[index])
        for (level in rank[a] + 1 until rank[b]) { through += ranks.size; ranks += level; wide += maxOf(gap / 2, if (level == (rank[a] + rank[b]) / 2) (if (graph.sideways) words.second else words.first) else 0f); deep += 0f }
        lanes += through
    }
    val layers = (0..(ranks.maxOrNull() ?: 0)).map { level -> ranks.indices.filter { ranks[it] == level }.toMutableList() }
    val before = Array(ranks.size) { mutableListOf<Int>() }; val after = Array(ranks.size) { mutableListOf<Int>() }
    forward.forEachIndexed { index, (a, b) -> if (a != b) (listOf(a) + lanes[index] + b).zipWithNext { p, q -> after[p] += q; before[q] += p } }
    val groupOf = HashMap<Int, Int>().apply { graph.nodes.forEachIndexed { index, node -> put(index, graph.groups.indexOfFirst { it.id == node.group }) } }
    val order = IntArray(ranks.size); layers.forEach { layer -> layer.forEachIndexed { i, node -> order[node] = i } }
    repeat(8) { round ->
        for (layer in if (round % 2 == 0) layers else layers.asReversed()) {
            val near = if (round % 2 == 0) before else after
            val weight = layer.associateWith { node -> near[node].map { order[it] }.ifEmpty { null }?.average() ?: order[node].toDouble() }
            // Members of one group stay side by side.
            val middle = layer.groupBy { groupOf[it] ?: -1 }.filterKeys { it >= 0 }.mapValues { (_, nodes) -> nodes.map(weight::getValue).average() }
            layer.sortWith(compareBy({ middle[groupOf[it] ?: -1] ?: weight.getValue(it) }, { groupOf[it] ?: -1 }, { weight.getValue(it) }))
            layer.forEachIndexed { i, node -> order[node] = i }
        }
    }
    val across = FloatArray(ranks.size)
    for (layer in layers) { var x = -layer.sumOf { (wide[it] + gap).toDouble() }.toFloat() / 2; for (node in layer) { across[node] = x + wide[node] / 2; x += wide[node] + gap } }
    repeat(12) { round ->
        for (layer in if (round % 2 == 0) layers else layers.asReversed()) {
            val near = if (round % 2 == 0) before else after
            val wish = layer.map { node -> near[node].map { across[it] }.ifEmpty { null }?.average()?.toFloat() ?: across[node] }
            // Push overlapping neighbours apart, then move the row back over its wishes.
            val placed = wish.toMutableList()
            for (i in 1 until layer.size) placed[i] = maxOf(placed[i], placed[i - 1] + (wide[layer[i - 1]] + wide[layer[i]]) / 2 + gap)
            val shift = wish.indices.map { wish[it] - placed[it] }.average().toFloat()
            layer.forEachIndexed { i, node -> across[node] = placed[i] + shift }
        }
    }
    val depth = FloatArray(layers.size); val thick = layers.map { layer -> layer.maxOfOrNull { deep[it] } ?: 0f }
    val roomFor = FloatArray(layers.size)
    forward.forEachIndexed { index, (a, b) -> if (graph.links[index].label.isNotEmpty()) { val level = minOf((rank[a] + rank[b]) / 2, rank[b] - 1).coerceAtLeast(rank[a]); val words = label(graph.links[index]); roomFor[level] = maxOf(roomFor[level], if (graph.sideways) words.first else words.second) } }
    var down = 0f; layers.indices.forEach { level -> depth[level] = down + thick[level] / 2; down += thick[level] + layerGap + roomFor[level] }
    val total = down - layerGap - (roomFor.lastOrNull() ?: 0f)
    val left = ranks.indices.minOfOrNull { across[it] - wide[it] / 2 } ?: 0f; val right = ranks.indices.maxOfOrNull { across[it] + wide[it] / 2 } ?: 0f
    fun point(node: Int): Pair<Float, Float> { val a = across[node] - left; val d = depth[ranks[node]].let { if (graph.reversed) total - it else it }; return if (graph.sideways) d to a else a to d }
    val pad = gap / 2
    val spots = ids.indices.associate { node -> val (x, z) = point(node); ids[node] to Placed(x - sizes[node].first / 2, z - sizes[node].second / 2, sizes[node].first, sizes[node].second) }
    fun inside(group: String?, wanted: String): Boolean { var now = group; while (now != null) { if (now == wanted) return true; now = graph.groups.find { it.id == now }?.parent }; return false }
    fun nest(group: String): Int = 1 + (graph.groups.filter { it.parent == group }.maxOfOrNull { nest(it.id) } ?: 0)
    val boxes = LinkedHashMap<String, Placed>()
    for (group in graph.groups) {
        val members = graph.nodes.filter { inside(it.group, group.id) }.map { spots.getValue(it.id) }
        if (members.isEmpty()) continue
        val edge = pad * nest(group.id).coerceAtMost(4)
        val x = members.minOf { it.x } - edge; val top = members.minOf { it.y } - edge * 1.8f
        boxes[group.id] = Placed(x, top, members.maxOf { it.x + it.width } + edge - x, members.maxOf { it.y + it.height } + edge - top)
    }
    // Groups can reach past the nodes, so everything moves inside the picture.
    val all = spots.values + boxes.values
    val shiftX = -minOf(0f, all.minOfOrNull { it.x } ?: 0f); val shiftY = -minOf(0f, all.minOfOrNull { it.y } ?: 0f)
    fun moved(spot: Placed) = Placed(spot.x + shiftX, spot.y + shiftY, spot.width, spot.height)
    val routes = forward.mapIndexed { index, (a, b) -> (listOf(a) + lanes[index] + b).map(::point).map { (px, py) -> px + shiftX to py + shiftY }.let { if (index in back) it.asReversed() else it } }
    val nodes = spots.mapValues { moved(it.value) }; val groups = boxes.mapValues { moved(it.value) }
    return GraphPlaces((nodes.values + groups.values).maxOf { it.x + it.width }, (nodes.values + groups.values).maxOf { it.y + it.height }, nodes, routes, groups)
}
