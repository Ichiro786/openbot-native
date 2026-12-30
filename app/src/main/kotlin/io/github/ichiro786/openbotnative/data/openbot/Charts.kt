package io.github.ichiro786.openbotnative.data.openbot

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import kotlin.math.abs

/** One cell of a chart's table: text, a number, or a gap. */
class ChartCell(val text: String?, val number: Double?) {
    val label get() = text ?: number?.let(::plainNumber).orEmpty()
}

enum class ChartType { Line, Area, Bar, Pie, Radar, Funnel, Scatter, Heatmap, Sankey, Gauge, Candlestick, Gantt }

/** The other ways a bar or line chart can be drawn. */
enum class ChartPlot { Lollipop, ProfitLoss, Band, Rings, Radial, Composed, Waterfall, BoxPlot }

class ChartView(val label: String, val rows: List<List<ChartCell>>)

/**
 * A chart an agent wrote as text (`packages/contracts/src/chat-chart.ts`): option lines such as `type: bar`, then a CSV table.
 * The host never draws it, so every client reads the same text.
 */
class ChartSpec(
    val type: ChartType,
    val title: String,
    val unit: String,
    val stacked: Boolean,
    val horizontal: Boolean,
    val columns: List<String>,
    val views: List<ChartView>,
    private val options: Map<String, String>,
    private val notes: List<String>,
) {
    val rows get() = views.first().rows
    val heading get() = when {
        title.isEmpty() -> unit
        unit.isEmpty() || title.split(Regex("[\\s()\\[\\]·]+")).contains(unit) -> title
        else -> "$title · $unit"
    }
    private val series get() = type == ChartType.Line || type == ChartType.Area
    private val extras get() = series || type == ChartType.Bar

    fun plot(rows: List<List<ChartCell>>): ChartPlot? {
        val variant = options["variant"].orEmpty().lowercase()
        val count = columns.size - 1
        if (type != ChartType.Bar) return when {
            !series -> null
            variant == "profit-loss" && count == 1 -> ChartPlot.ProfitLoss
            type == ChartType.Line && variant == "band" && count in 2..3 &&
                rows.all { (it[1].number ?: return@all true) <= (it[2].number ?: return@all true) } -> ChartPlot.Band
            else -> null
        }
        return when {
            stacked -> null
            variant == "lollipop" -> ChartPlot.Lollipop
            variant == "waterfall" && count == 2 && rows.all { (it[1].number == null) != (it[2].number == null) } -> ChartPlot.Waterfall
            variant == "boxplot" && count == 5 && rows.all { row ->
                val five = row.drop(1).mapNotNull { it.number }; five.size == 5 && five == five.sorted()
            } -> ChartPlot.BoxPlot
            horizontal -> null
            variant == "rings" && count == 2 && rows.size <= 8 && rows.all { (it[1].number ?: -1.0) >= 0 && (it[2].number ?: 0.0) > 0 } -> ChartPlot.Rings
            variant == "radial" && count == 1 && rows.size <= 48 && rows.all { (it[1].number ?: -1.0) >= 0 } -> ChartPlot.Radial
            marks.size == count && "bar" in marks && marks.toSet().size > 1 && marks.all { it in setOf("bar", "line", "area") } -> ChartPlot.Composed
            else -> null
        }
    }

    val marks get() = options["marks"].orEmpty().lowercase().split(Regex("\\s+")).filter(String::isNotEmpty)
    val target: Pair<Double, String>? get() = options["target"]?.takeIf { extras }?.let(::noted)?.let { (at, label) -> at.toDoubleOrNull()?.let { it to label } }
    val range: Triple<Double, Double, String>? get() = options["range"]?.takeIf { extras }?.let(::noted)?.let { (at, label) ->
        val ends = at.split("..").map { it.trim().toDoubleOrNull() }
        if (ends.size == 2 && ends[0] != null && ends[1] != null && ends[0]!! < ends[1]!!) Triple(ends[0]!!, ends[1]!!, label) else null
    }
    val labels get() = extras && options["labels"].yes()
    val trend get() = extras && !stacked && options["trend"].yes()
    val step get() = options["curve"].equals("step", true)

    /** The rows that carry a note, and the row after which the values are a forecast. */
    fun markers(rows: List<List<ChartCell>>): List<Pair<Int, String>> = if (!series) emptyList() else notes.take(8).mapNotNull { note ->
        val (at, label) = noted(note)
        only(rows, at)?.takeIf { label.isNotEmpty() }?.to(label)
    }
    fun forecastAfter(rows: List<List<ChartCell>>): Int? =
        options["forecastafter"]?.takeIf { series }?.let { only(rows, it) }?.takeIf { it < rows.lastIndex }

    private fun only(rows: List<List<ChartCell>>, at: String) = rows.indices.filter { rows[it][0].label == at }.singleOrNull()
    private fun noted(text: String) = text.split("|", limit = 2).let { it[0].trim() to it.getOrElse(1) { "" }.trim().take(60) }

    /** The table behind the chart, for reading out, copying and the "Show as table" view. */
    fun table(view: Int = 0): List<List<String>> = listOf(columns.mapIndexed { i, name -> name.ifEmpty { "Column ${i + 1}" } }) +
        views[view.coerceIn(views.indices)].rows.map { row -> row.map { it.label } }
}

private fun String?.yes() = this?.lowercase() in setOf("true", "yes", "1")

private enum class Kind { Label, Number, Gap, Date }
private class Rule(val required: List<Kind>, val optional: List<Kind> = emptyList(), val repeat: Boolean = false) {
    fun kinds(count: Int): List<Kind>? = when {
        count < required.size -> null
        repeat -> if (count - 1 > 8) null else List(count) { required.getOrElse(it) { Kind.Gap } }
        count > required.size + optional.size -> null
        else -> (required + optional).take(count)
    }
}
private val rules = mapOf(
    ChartType.Pie to Rule(listOf(Kind.Label, Kind.Number)), ChartType.Funnel to Rule(listOf(Kind.Label, Kind.Number)),
    ChartType.Scatter to Rule(listOf(Kind.Number, Kind.Number), listOf(Kind.Label)),
    ChartType.Heatmap to Rule(listOf(Kind.Date, Kind.Number)), ChartType.Sankey to Rule(listOf(Kind.Label, Kind.Label, Kind.Number)),
    ChartType.Gauge to Rule(listOf(Kind.Number), listOf(Kind.Number)),
    ChartType.Candlestick to Rule(listOf(Kind.Label) + List(4) { Kind.Number }, listOf(Kind.Number)),
    ChartType.Gantt to Rule(listOf(Kind.Label, Kind.Date, Kind.Date), listOf(Kind.Label)),
)
private fun rule(type: ChartType) = rules[type] ?: Rule(listOf(Kind.Label, Kind.Gap), repeat = true)
private val headerless = setOf(ChartType.Scatter, ChartType.Heatmap, ChartType.Sankey, ChartType.Candlestick, ChartType.Gantt)

private val OPTION = Regex("(?i)^(type|title|unit|stacked|horizontal|views|view|tabs|scenarios)\\s*:\\s*(.*)$")
private val OTHER_OPTION = Regex("(?i)^[a-z][\\w -]*:[^,]*$")
private val GROUPED = Regex("^[-+]?\\d{1,3}(,\\d{3})+(\\.\\d+)?$")
private val PLAIN = Regex("^[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?$")
private val MISSING = Regex("(?i)^(-|—|n/?a|null|none)$")
private val YEAR = Regex("^(19|20)\\d{2}$")

internal fun chartTypeNamed(name: String): ChartType? = when (val word = name.trim().split(Regex("\\s+")).first().lowercase()) {
    "donut", "doughnut" -> ChartType.Pie
    else -> ChartType.entries.firstOrNull { it.name.lowercase() == word }
}
fun isChartLanguage(language: String) = language.trim().split(Regex("\\s+")).first().lowercase() == "chart" || chartTypeNamed(language) != null

/** Null for a gap; [bad] when the text is no number. */
private fun number(text: String, bad: () -> Nothing): Double? {
    if (text.isEmpty() || MISSING.matches(text)) return null
    var plain = text.replace(Regex("[\\s_]"), "").replace(Regex("^([-+]?)[$€£¥]"), "$1").removeSuffix("%")
    if (GROUPED.matches(plain)) plain = plain.replace(",", "")
    return plain.takeIf { PLAIN.matches(it) }?.toDoubleOrNull()?.takeIf(Double::isFinite) ?: bad()
}

fun chartTime(text: String): Long? = runCatching {
    val at = if (text.length > 10 && text[10] == ' ') text.replaceRange(10, 11, "T") else text
    when {
        at.length == 7 -> YearMonth.parse(at).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant()
        at.length == 10 -> LocalDate.parse(at).atStartOfDay(ZoneOffset.UTC).toInstant()
        at.endsWith("Z") || Regex("[+-]\\d{2}:\\d{2}$").containsMatchIn(at.drop(16)) -> OffsetDateTime.parse(at).toInstant()
        else -> LocalDateTime.parse(at).toInstant(ZoneOffset.UTC)
    }.toEpochMilli()
}.getOrNull()

private object NotAChart : Exception() { private fun readResolve(): Any = NotAChart }
private fun bad(): Nothing = throw NotAChart

private fun cell(text: String, kind: Kind): ChartCell = when (kind) {
    Kind.Label -> if (text.isEmpty()) bad() else ChartCell(text, null)
    Kind.Date -> if (chartTime(text) == null) bad() else ChartCell(text, null)
    Kind.Number -> ChartCell(null, number(text, ::bad) ?: bad())
    Kind.Gap -> ChartCell(null, number(text, ::bad))
}

private fun fits(cells: List<String>, kinds: List<Kind>) = cells.size == kinds.size && runCatching { cells.zip(kinds) { c, k -> cell(c, k) } }.isSuccess

private fun csvLine(line: String): List<String> {
    if ('"' !in line) return line.split(",").map(String::trim)
    val cells = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false; var was = false; var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
            quoted -> if (c == '"') quoted = false else cell.append(c)
            c == '"' && cell.isBlank() && !was -> { quoted = true; was = true; cell.clear() }
            c == ',' -> { cells += if (was) cell.toString() else cell.toString().trim(); cell.clear(); was = false }
            !was -> cell.append(c)
            !c.isWhitespace() -> bad()
        }
        i++
    }
    if (quoted) bad()
    return cells + if (was) cell.toString() else cell.toString().trim()
}

private fun rowsOf(body: List<List<String>>, kinds: List<Kind>, type: ChartType): List<List<ChartCell>> {
    if (body.isEmpty() || body.size > 5_000 || type == ChartType.Radar && body.size < 3 || type == ChartType.Gauge && body.size != 1) bad()
    val rows = body.map { cells -> if (cells.size != kinds.size) bad() else cells.zip(kinds) { text, kind -> cell(text, kind) } }
    if (type == ChartType.Heatmap || type == ChartType.Gantt) {
        val times = rows.flatMap { row -> row.mapNotNull { it.text?.let(::chartTime) } }
        if ((times.max() - times.min()) / 86_400_000L > 3_660) bad()
    }
    if (type == ChartType.Sankey && loops(rows)) bad()
    return rows
}

private fun loops(rows: List<List<ChartCell>>): Boolean {
    val links = rows.filter { it[0].text != it[1].text && it[2].number!! > 0 }.map { it[0].text!! to it[1].text!! }
    val waiting = links.flatMap { it.toList() }.distinct().associateWithTo(HashMap()) { node -> links.count { it.second == node } }
    val ready = ArrayDeque(waiting.filterValues { it == 0 }.keys)
    var seen = 0
    while (ready.isNotEmpty()) {
        val node = ready.removeFirst(); seen++
        links.filter { it.first == node }.forEach { (_, to) -> if (waiting.merge(to, -1, Int::plus) == 0) ready += to }
    }
    return seen < waiting.size
}

/** Reads a chart, or null when the text is not a whole chart: the reader then sees the text itself. */
fun parseChart(source: String, language: String = "chart"): ChartSpec? = try { readChart(source, language) } catch (_: NotAChart) { null }

private fun readChart(source: String, language: String): ChartSpec {
    if (source.length > 200_000) bad()
    val lines = source.lines().map(String::trim).filter(String::isNotEmpty)
    var type = chartTypeNamed(language)
    var title = ""; var unit = ""; var stacked = false; var horizontal = false
    var views: List<String>? = null
    val options = mutableMapOf<String, String>()
    val notes = mutableListOf<String>()
    fun option(line: String): Boolean {
        val match = OPTION.matchEntire(line)
        if (match == null) {
            if (!OTHER_OPTION.matches(line)) return false
            val key = line.substringBefore(':').trim().lowercase(); val value = line.substringAfter(':').trim()
            if (key == "marker") notes += value else options[key] = value
            return true
        }
        val value = match.groupValues[2].trim()
        when (match.groupValues[1].lowercase()) {
            "type" -> type = chartTypeNamed(value) ?: bad()
            "title" -> title = value
            "unit" -> unit = value
            "stacked" -> stacked = value.yes()
            "horizontal" -> horizontal = value.yes()
            else -> views = if (value.yes()) emptyList() else value.split("|").map(String::trim).filter(String::isNotEmpty).take(8).ifEmpty { null }
        }
        return true
    }
    var start = 0
    while (start < lines.size && option(lines[start])) start++
    var end = lines.size
    while (end > start + 1 && ',' !in lines[end - 1] && (OPTION.matches(lines[end - 1]) || OTHER_OPTION.matches(lines[end - 1]))) end--
    lines.drop(end).forEach(::option)
    val shape = type ?: if (views != null) ChartType.Bar else bad()
    var table = lines.subList(start, end).map(::csvLine)
    if (table.isEmpty()) bad()
    val order = views
    if (order != null) {
        val columns = table[0].drop(1)
        if (columns.isEmpty() || columns.any(String::isEmpty)) bad()
        val kinds = rule(shape).kinds(columns.size) ?: bad()
        val groups = table.drop(1).onEach { if (it.size != table[0].size || it[0].isEmpty()) bad() }.groupBy({ it[0] }) { it.drop(1) }
        if (groups.isEmpty() || groups.size > 8) bad()
        val names = order.filter { it in groups } + groups.keys.filter { it !in order }
        return ChartSpec(shape, title, unit, stacked, horizontal, columns, names.map { ChartView(it, rowsOf(groups.getValue(it), kinds, shape)) }, options, notes)
    }
    if (shape == ChartType.Gauge && table.size == 2 && table[1].size >= 2 && runCatching { number(table[1][0], ::bad) }.isFailure) {
        if (title.isEmpty()) title = table[1][0]
        table = listOf(listOf(table[1][0]) + table[0].drop(2), table[1].drop(1))
    }
    val first = table[0]
    val kinds = rule(shape).kinds(first.size) ?: bad()
    val measured = kinds[0] == Kind.Label && first.drop(1).let { cells ->
        cells.all { runCatching { number(it, ::bad) }.getOrNull() != null } && !cells.all(YEAR::matches)
    }
    val bare = (shape in headerless || measured) && fits(first, kinds)
    if (!bare && first.any(String::isEmpty)) bad()
    return ChartSpec(shape, title, unit, stacked, horizontal, if (bare) first.map { "" } else first,
        listOf(ChartView("", rowsOf(if (bare) table else table.drop(1), kinds, shape))), options, notes)
}

/** 1234.5 as "1,234.5", and 12.0 as "12". */
fun plainNumber(value: Double): String {
    if (value == Math.rint(value) && abs(value) < 1e15) return "%,d".format(java.util.Locale.US, value.toLong())
    return "%,.2f".format(java.util.Locale.US, value).trimEnd('0').trimEnd('.')
}

fun shortNumber(value: Double): String {
    val size = abs(value)
    fun cut(by: Double, mark: String) = "%.1f".format(java.util.Locale.US, value / by).removeSuffix(".0") + mark
    return when { size >= 1e12 -> cut(1e12, "T"); size >= 1e9 -> cut(1e9, "B"); size >= 1e6 -> cut(1e6, "M"); size >= 1e4 -> cut(1e3, "k"); else -> plainNumber(value) }
}

/** Round axis values from [low] to [high], zero included when the values sit near it. */
fun chartTicks(low: Double, high: Double, count: Int = 4): List<Double> {
    if (low == high) return if (low == 0.0) listOf(0.0, 1.0) else chartTicks(minOf(0.0, low), maxOf(0.0, high), count)
    val raw = (high - low) / count
    val power = Math.pow(10.0, Math.floor(Math.log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * power >= raw * 0.999 } * power
    val from = Math.floor(low / step + 1e-9); val to = Math.ceil(high / step - 1e-9)
    return (0..(to - from).toInt()).map { (from + it) * step }
}

class StatTile(val value: String, val label: String, val note: String?, val good: Boolean?, val trend: List<Double>)

/** A ```stats block: `value | label | note | good or bad | trend: 1, 2, 3` on each line. */
fun parseStats(source: String): List<StatTile> = source.lines().map(String::trim).filter(String::isNotEmpty).mapNotNull { line ->
    val parts = line.split("|").map(String::trim)
    val value = parts[0].takeIf { it.length in 1..40 } ?: return@mapNotNull null
    fun trend(text: String?): List<Double>? {
        val list = text?.replace(Regex("(?i)^(trend|spark|sparkline)\\s*:\\s*"), "")?.trim()?.removeSurrounding("[", "]")?.takeIf { ',' in it } ?: return null
        return runCatching { list.split(",").map { number(it.trim(), ::bad) ?: bad() } }.getOrNull()?.takeIf { it.size in 2..24 }
    }
    val tone = parts.getOrNull(3)?.lowercase()?.takeIf { it == "good" || it == "bad" }
    StatTile(value, parts.getOrElse(1) { "" }.take(120), parts.getOrNull(2)?.takeIf(String::isNotEmpty)?.take(120), tone?.let { it == "good" },
        (if (tone != null) trend(parts.getOrNull(4)) else trend(parts.getOrNull(3)) ?: trend(parts.getOrNull(4))).orEmpty())
}.take(8)
