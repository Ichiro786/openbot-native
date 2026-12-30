package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.TableRows
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ichiro786.openbotnative.data.openbot.ChartCell
import io.github.ichiro786.openbotnative.data.openbot.ChartPlot
import io.github.ichiro786.openbotnative.data.openbot.ChartSpec
import io.github.ichiro786.openbotnative.data.openbot.ChartType
import io.github.ichiro786.openbotnative.data.openbot.StatTile
import io.github.ichiro786.openbotnative.data.openbot.chartTicks
import io.github.ichiro786.openbotnative.data.openbot.chartTime
import io.github.ichiro786.openbotnative.data.openbot.plainNumber
import io.github.ichiro786.openbotnative.data.openbot.shortNumber
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// Eight hues in a fixed order, picked so that neighbours stay apart for colour-blind readers on a light and on a dark surface.
private val lightSeries = listOf(0xFF257DE0, 0xFFF47230, 0xFF00B894, 0xFFF2A600, 0xFFEE7FAC, 0xFF008A17, 0xFF6A4CE2, 0xFFEC4647).map { Color(it) }
private val darkSeries = listOf(0xFF338CED, 0xFFE76624, 0xFF00A888, 0xFFD28E05, 0xFFE24D8B, 0xFF0AAC23, 0xFF9887EF, 0xFFEB6263).map { Color(it) }
private val GOOD = Color(0xFF0AAC23)
private val BAD = Color(0xFFDC3C3D)

@Composable
internal fun chartColors(): List<Color> = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) darkSeries else lightSeries

private class Ink(val text: Color, val soft: Color, val grid: Color, val axis: Color, val surface: Color, val series: List<Color>, val label: TextStyle, val measurer: TextMeasurer)

private typealias Rows = List<List<ChartCell>>
private fun List<ChartCell>.at(column: Int) = getOrNull(column)?.number

/** A chart with its title, its views, the values under the finger, a legend, and the same numbers as a table. */
@Composable
internal fun ChartCard(spec: ChartSpec, modifier: Modifier = Modifier, height: Dp = 220.dp) {
    val scheme = MaterialTheme.colorScheme
    var view by rememberSaveable { mutableIntStateOf(0) }
    var table by rememberSaveable { mutableStateOf(false) }
    val shown = view.coerceIn(spec.views.indices)
    val rows = spec.views[shown].rows
    var picked by remember(spec, shown) { mutableStateOf<Int?>(null) }
    val ink = Ink(scheme.onSurface, scheme.onSurfaceVariant, scheme.outlineVariant.copy(alpha = 0.5f), scheme.outlineVariant, scheme.surfaceContainerLow,
        chartColors(), MaterialTheme.typography.labelSmall, rememberTextMeasurer())
    val plot = remember(spec, shown) { spec.plot(rows) }
    fun amount(value: Double?) = value?.let { plainNumber(it) + if (spec.unit.isEmpty()) "" else if (spec.unit.length <= 2) spec.unit else " ${spec.unit}" } ?: "no value"
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(scheme.surfaceContainerLow).padding(14.dp).testTag("chart"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(spec.heading.ifEmpty { "Chart" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            IconButton({ table = !table }, Modifier.size(40.dp)) {
                Icon(if (table) Icons.Rounded.BarChart else Icons.Rounded.TableRows, if (table) "Show as a chart" else "Show as a table", Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
            }
        }
        if (spec.views.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            spec.views.forEachIndexed { i, each -> FilterChip(i == shown, { view = i }, { Text(each.label) }) }
        }
        if (table) {
            val cells = remember(spec, shown) { spec.table(shown) }
            TableBlock(Block.Table(cells[0], cells.drop(1)), scheme.onSurface)
        } else ChartBody(spec, rows, plot, ink, height, picked, { picked = it }, ::amount)
    }
}

@Composable
private fun ChartBody(spec: ChartSpec, rows: Rows, plot: ChartPlot?, ink: Ink, height: Dp, picked: Int?, pick: (Int?) -> Unit, amount: (Double?) -> String) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val description = remember(spec, rows) {
            "${spec.type.name} chart, ${spec.heading}. " + rows.take(30).joinToString("; ") { row -> row.joinToString(" ") { it.label } }
        }
        val spoken = Modifier.semantics { contentDescription = description }
        when {
            plot == ChartPlot.Rings || plot == ChartPlot.Radial -> RingsChart(rows, plot == ChartPlot.Rings, ink, spoken, amount)
            spec.type == ChartType.Pie -> PieChart(rows, ink, spoken, amount)
            spec.type == ChartType.Gauge -> GaugeChart(rows[0], spec, ink, spoken, amount)
            spec.type == ChartType.Radar -> RadarChart(rows, spec, ink, spoken, height)
            spec.type == ChartType.Funnel -> BarRows(rows, spec, null, ink, spoken, true, amount)
            spec.type == ChartType.Heatmap -> HeatChart(rows, ink, spoken, amount)
            spec.type == ChartType.Sankey -> FlowChart(rows, ink, spoken, height)
            spec.type == ChartType.Gantt -> PlanChart(rows, ink, spoken)
            spec.type == ChartType.Bar && spec.horizontal && (plot == null || plot == ChartPlot.Lollipop) -> BarRows(rows, spec, plot, ink, spoken, false, amount)
            else -> {
                AxisChart(rows, spec, plot, ink, spoken.height(height), picked, pick)
                Reading(rows, spec, plot, picked, ink, amount)
            }
        }
        val names = spec.columns.drop(1)
        if (names.size > 1 && names.all(String::isNotEmpty) && spec.type in setOf(ChartType.Line, ChartType.Area, ChartType.Bar, ChartType.Radar) &&
            plot !in setOf(ChartPlot.Band, ChartPlot.Rings, ChartPlot.Waterfall, ChartPlot.BoxPlot)) Legend(names, ink)
        val notes = listOfNotNull(spec.target?.let { listOf(it.second.ifEmpty { "Target" }, amount(it.first)).joinToString(" ") },
            spec.range?.let { "${it.third.ifEmpty { "Range" }} ${plainNumber(it.first)}–${amount(it.second)}" }, spec.forecastAfter(rows)?.let { "Dashed: forecast" })
        if (notes.isNotEmpty()) Text(notes.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
    }
}

@Composable
private fun Legend(names: List<String>, ink: Ink) = FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    names.forEachIndexed { i, name ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(ink.series[i % 8], CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(name, style = MaterialTheme.typography.labelMedium, color = ink.soft)
        }
    }
}

/** The numbers of the touched place, in words under the chart so that a finger never covers them. */
@Composable
private fun Reading(rows: Rows, spec: ChartSpec, plot: ChartPlot?, picked: Int?, ink: Ink, amount: (Double?) -> String) {
    val row = picked?.let(rows::getOrNull)
    if (row == null) {
        Text("Tap the chart for the numbers", style = MaterialTheme.typography.labelMedium, color = ink.soft)
        return
    }
    val names = spec.columns
    val parts = when {
        spec.type == ChartType.Scatter -> listOf(names[0].ifEmpty { "x" } to plainNumber(row.at(0) ?: 0.0), names[1].ifEmpty { "y" } to amount(row.at(1)))
        plot == ChartPlot.BoxPlot -> listOf("Low", "25%", "Middle", "75%", "High").mapIndexed { i, name -> name to amount(row.at(i + 1)) }
        plot == ChartPlot.Waterfall -> listOf((if (row.at(1) == null) "Total" else "Change") to amount(row.at(1) ?: row.at(2)))
        spec.type == ChartType.Candlestick -> listOf("Open", "High", "Low", "Close", "Volume").take(row.size - 1).mapIndexed { i, name -> name to amount(row.at(i + 1)) }
        row.size == 2 -> listOf("" to amount(row.at(1)))
        else -> row.indices.drop(1).map { names[it] to amount(row.at(it)) }
    }
    Column {
        val title = if (spec.type == ChartType.Scatter) row.getOrNull(2)?.label else row[0].label
        val note = spec.markers(rows).filter { it.first == picked }.joinToString { it.second }
        if (!title.isNullOrEmpty()) Text(listOf(title, note).filter(String::isNotEmpty).joinToString(" · "), style = MaterialTheme.typography.labelLarge)
        Text(parts.joinToString("  ·  ") { (name, value) -> "$name $value".trim() }, style = MaterialTheme.typography.bodySmall, color = ink.soft)
    }
}

private fun DrawScope.label(ink: Ink, text: String, x: Float, y: Float, width: Float, align: Float = 0f, color: Color = ink.soft) {
    if (width < 4f || text.isEmpty()) return
    val laid = ink.measurer.measure(text, ink.label, TextOverflow.Ellipsis, maxLines = 1, softWrap = false, constraints = Constraints(maxWidth = width.toInt()))
    drawText(laid, color, Offset(x - laid.size.width * align, y - laid.size.height / 2f))
}

/** The boxes of a chart that has two axes. [low] and [high] cover everything drawn, so nothing leaves the plot. */
@Composable
private fun AxisChart(rows: Rows, spec: ChartSpec, plot: ChartPlot?, ink: Ink, modifier: Modifier, picked: Int?, pick: (Int?) -> Unit) {
    val scatter = spec.type == ChartType.Scatter
    val candle = spec.type == ChartType.Candlestick
    val series = if (scatter) listOf(1) else if (candle) (1..4).toList() else (1 until spec.columns.size).toList()
    // A waterfall's bars float: each starts where the last one ended.
    val steps = remember(rows, plot) {
        var level = 0.0
        if (plot != ChartPlot.Waterfall) emptyList() else rows.map { row ->
            val total = row.at(2)
            if (total != null) { level = total; Triple(0.0, total, true) } else Triple(level, level + (row.at(1) ?: 0.0), false).also { level = it.second }
        }
    }
    val bars = plot == null && spec.type == ChartType.Bar
    val values = when {
        steps.isNotEmpty() -> steps.flatMap { listOf(it.first, it.second) }
        spec.stacked -> rows.flatMap { row -> val each = series.mapNotNull(row::at); listOf(each.filter { it > 0 }.sum(), each.filter { it < 0 }.sum()) }
        else -> rows.flatMap { row -> series.mapNotNull(row::at) }
    } + listOfNotNull(spec.target?.first, spec.range?.first, spec.range?.second)
    val based = bars || spec.type == ChartType.Area || plot in setOf(ChartPlot.Lollipop, ChartPlot.ProfitLoss, ChartPlot.Composed, ChartPlot.Waterfall)
    val low = (values.minOrNull() ?: 0.0).let { if (based) min(0.0, it) else it }
    val high = (values.maxOrNull() ?: 1.0).let { if (based) maxOf(0.0, it) else it }
    val ticks = remember(low, high) { chartTicks(low, high) }
    val xs = if (scatter) remember(rows) { chartTicks(rows.minOf { it.at(0)!! }, rows.maxOf { it.at(0)!! }) } else emptyList()
    val markers = spec.markers(rows)
    val forecast = spec.forecastAfter(rows)
    Canvas(modifier.fillMaxWidth().pointerInput(rows) {
        val left = 44.dp.toPx()
        detectTapGestures { at ->
            val wide = size.width - left
            pick(if (scatter) rows.indices.minByOrNull { i ->
                val x = left + ((rows[i].at(0)!! - xs.first()) / (xs.last() - xs.first())).toFloat() * wide
                val y = (1 - ((rows[i].at(1)!! - ticks.first()) / (ticks.last() - ticks.first())).toFloat()) * (size.height - 22.dp.toPx())
                (x - at.x) * (x - at.x) + (y - at.y) * (y - at.y)
            } else ((at.x - left) / (wide / rows.size)).toInt().coerceIn(rows.indices))
        }
    }) {
        val left = 44.dp.toPx(); val bottom = size.height - 22.dp.toPx(); val top = 8.dp.toPx(); val wide = size.width - left
        val slot = wide / rows.size
        fun y(value: Double) = bottom - ((value - ticks.first()) / (ticks.last() - ticks.first())).toFloat() * (bottom - top)
        fun x(i: Int) = if (scatter) left + ((rows[i].at(0)!! - xs.first()) / (xs.last() - xs.first())).toFloat() * wide else left + slot * (i + 0.5f)
        spec.range?.let { drawRect(GOOD.copy(alpha = 0.12f), Offset(left, y(it.second)), Size(wide, y(it.first) - y(it.second))) }
        for (tick in ticks) {
            drawLine(if (tick == 0.0) ink.axis else ink.grid, Offset(left, y(tick)), Offset(size.width, y(tick)), 1.dp.toPx())
            label(ink, shortNumber(tick), left - 6.dp.toPx(), y(tick), left - 8.dp.toPx(), 1f)
        }
        if (scatter) xs.forEach { tick -> label(ink, shortNumber(tick), left + ((tick - xs.first()) / (xs.last() - xs.first())).toFloat() * wide, size.height - 8.dp.toPx(), 60.dp.toPx(), if (tick == xs.last()) 1f else if (tick == xs.first()) 0f else 0.5f) }
        else {
            val every = maxOf(1, Math.ceil(rows.size / (wide / 56.dp.toPx()).coerceAtLeast(1f).toDouble()).toInt())
            rows.forEachIndexed { i, row -> if (i % every == 0) label(ink, row[0].label, x(i), size.height - 8.dp.toPx(), slot * every - 4.dp.toPx(), 0.5f) }
        }
        picked?.takeIf { it in rows.indices }?.let { drawLine(ink.soft, Offset(x(it), top), Offset(x(it), bottom), 1.dp.toPx()) }
        markers.forEach { (i, _) -> drawLine(ink.soft, Offset(x(i), top), Offset(x(i), bottom), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))) }
        val gap = 2.dp.toPx(); val round = CornerRadius(4.dp.toPx())
        fun bar(at: Float, width: Float, from: Double, to: Double, color: Color, i: Int) {
            val a = y(from); val b = y(to)
            drawRoundRect(color.copy(alpha = if (picked == null || picked == i) 1f else 0.5f), Offset(at, min(a, b)), Size(width.coerceAtLeast(1f), kotlin.math.abs(a - b).coerceAtLeast(1f)), round)
        }
        fun line(column: Int, color: Color, fill: Boolean, lift: List<Double>? = null) {
            val points = rows.indices.map { i -> rows[i].at(column)?.let { Offset(x(i), y(it + (lift?.get(i) ?: 0.0))) } }
            // A gap in the values is a gap in the line.
            var from = 0
            while (from < points.size) {
                if (points[from] == null) { from++; continue }
                var to = from; while (to + 1 < points.size && points[to + 1] != null) to++
                val run = points.subList(from, to + 1).map { it!! }
                fun path(part: List<Offset>) = Path().apply { part.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else { if (spec.step) lineTo(p.x, part[i - 1].y); lineTo(p.x, p.y) } } }
                if (fill) drawPath(path(run).apply {
                    val floor = lift?.let { base -> (to downTo from).map { Offset(x(it), y(base[it])) } }
                    if (floor == null) { lineTo(run.last().x, y(maxOf(0.0, ticks.first()))); lineTo(run.first().x, y(maxOf(0.0, ticks.first()))) } else floor.forEach { lineTo(it.x, it.y) }
                    close()
                }, color.copy(alpha = if (lift == null) 0.16f else 0.5f))
                val stroke = 2.dp.toPx()
                val cut = forecast?.let { (it - from).coerceIn(0, run.lastIndex) } ?: run.lastIndex
                drawPath(path(run.subList(0, cut + 1)), color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (cut < run.lastIndex) drawPath(path(run.subList(cut, run.size)), color, style = Stroke(stroke, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))))
                if (run.size == 1) drawCircle(color, 4.dp.toPx(), run[0])
                from = to + 1
            }
            picked?.let(points::getOrNull)?.let { drawCircle(ink.surface, 6.dp.toPx(), it); drawCircle(color, 4.dp.toPx(), it) }
        }
        when {
            scatter -> rows.indices.forEach { i ->
                val at = Offset(x(i), y(rows[i].at(1)!!)); val size = if (picked == i) 7.dp.toPx() else 4.dp.toPx()
                drawCircle(ink.surface, size + gap, at); drawCircle(ink.series[0], size, at)
            }
            candle -> rows.forEachIndexed { i, row ->
                val open = row.at(1)!!; val close = row.at(4)!!; val color = if (close >= open) GOOD else BAD
                drawLine(color, Offset(x(i), y(row.at(2)!!)), Offset(x(i), y(row.at(3)!!)), 1.5.dp.toPx())
                val width = min(slot * 0.6f, 24.dp.toPx())
                bar(x(i) - width / 2, width, open, close, color, i)
            }
            plot == ChartPlot.Waterfall -> steps.forEachIndexed { i, (from, to, total) ->
                val width = min(slot * 0.7f, 48.dp.toPx())
                bar(x(i) - width / 2, width, from, to, if (total) ink.series[0] else if (to >= from) GOOD else BAD, i)
            }
            plot == ChartPlot.BoxPlot -> rows.forEachIndexed { i, row ->
                val width = min(slot * 0.6f, 40.dp.toPx()); val color = ink.series[0]
                drawLine(color, Offset(x(i), y(row.at(1)!!)), Offset(x(i), y(row.at(5)!!)), 1.5.dp.toPx())
                drawRoundRect(color.copy(alpha = 0.3f), Offset(x(i) - width / 2, y(row.at(4)!!)), Size(width, (y(row.at(2)!!) - y(row.at(4)!!)).coerceAtLeast(1f)), round)
                drawLine(color, Offset(x(i) - width / 2, y(row.at(3)!!)), Offset(x(i) + width / 2, y(row.at(3)!!)), 2.5.dp.toPx())
            }
            plot == ChartPlot.Band -> {
                val inside = rows.indices.filter { rows[it].at(1) != null && rows[it].at(2) != null }
                if (inside.isNotEmpty()) drawPath(Path().apply {
                    inside.forEachIndexed { n, i -> if (n == 0) moveTo(x(i), y(rows[i].at(2)!!)) else lineTo(x(i), y(rows[i].at(2)!!)) }
                    inside.reversed().forEach { lineTo(x(it), y(rows[it].at(1)!!)) }; close()
                }, ink.series[0].copy(alpha = 0.22f))
                if (spec.columns.size > 3) line(3, ink.series[0], false) else { line(1, ink.series[0], false); line(2, ink.series[0], false) }
            }
            plot == ChartPlot.ProfitLoss -> { // The line keeps one colour; what lies above and below zero is told apart by the fill.
                val points = rows.indices.mapNotNull { i -> rows[i].at(1)?.let { Offset(x(i), y(it)) } }
                if (points.isNotEmpty()) for ((above, color) in listOf(true to GOOD, false to BAD)) {
                    val zero = y(0.0)
                    drawContext.canvas.save()
                    drawContext.canvas.clipRect(left, if (above) 0f else zero, size.width, if (above) zero else bottom)
                    drawPath(Path().apply { moveTo(points[0].x, zero); points.forEach { lineTo(it.x, it.y) }; lineTo(points.last().x, zero); close() }, color.copy(alpha = 0.28f))
                    drawContext.canvas.restore()
                }
                line(1, ink.series[0], false)
            }
            plot == ChartPlot.Lollipop -> rows.indices.forEach { i -> series.forEachIndexed { s, column -> rows[i].at(column)?.let { value ->
                val at = x(i) + (s - (series.size - 1) / 2f) * min(slot * 0.8f / series.size, 16.dp.toPx())
                drawLine(ink.series[s % 8], Offset(at, y(0.0)), Offset(at, y(value)), 2.dp.toPx()); drawCircle(ink.series[s % 8], 5.dp.toPx(), Offset(at, y(value)))
            } } }
            bars || plot == ChartPlot.Composed -> {
                val drawn = if (bars) series else series.filter { spec.marks[it - 1] == "bar" }
                rows.forEachIndexed { i, row ->
                    if (spec.stacked) {
                        val width = min(slot * 0.7f, 48.dp.toPx()); var up = 0.0; var down = 0.0
                        series.forEachIndexed { s, column -> row.at(column)?.let { value ->
                            val from = if (value >= 0) up else down
                            val a = y(from); val b = y(from + value)
                            drawRect(ink.series[s % 8], Offset(x(i) - width / 2, min(a, b)), Size(width, (kotlin.math.abs(a - b) - gap).coerceAtLeast(1f)))
                            if (value >= 0) up += value else down += value
                        } }
                    } else {
                        val each = min(slot * 0.8f / drawn.size, 40.dp.toPx())
                        drawn.forEachIndexed { n, column -> row.at(column)?.let { bar(x(i) + (n - drawn.size / 2f) * each, each - gap, 0.0, it, ink.series[(column - 1) % 8], i) } }
                    }
                }
                if (!bars) series.filter { it !in drawn }.forEach { line(it, ink.series[(it - 1) % 8], spec.marks[it - 1] == "area") }
            }
            spec.stacked -> {
                val lift = MutableList(rows.size) { 0.0 }
                series.forEachIndexed { s, column -> line(column, ink.series[s % 8], true, lift.toList()); rows.forEachIndexed { i, row -> lift[i] += row.at(column) ?: 0.0 } }
            }
            else -> series.forEachIndexed { s, column -> line(column, ink.series[s % 8], spec.type == ChartType.Area) }
        }
        if (spec.trend && rows.size > 1) series.forEachIndexed { s, column ->
            val known = rows.mapIndexedNotNull { i, row -> row.at(column)?.let { i.toDouble() to it } }
            val mx = known.map { it.first }.average(); val my = known.map { it.second }.average(); val spread = known.sumOf { (it.first - mx) * (it.first - mx) }
            if (known.size > 1 && spread > 0) {
                val slope = known.sumOf { (it.first - mx) * (it.second - my) } / spread
                fun point(i: Int) = Offset(x(i), y((my + slope * (i - mx)).coerceIn(ticks.first(), ticks.last())))
                drawLine(ink.series[s % 8], point(0), point(rows.lastIndex), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f)))
            }
        }
        if (spec.labels && slot > 24.dp.toPx() && series.size == 1) rows.forEachIndexed { i, row -> row.at(1)?.let { label(ink, shortNumber(it), x(i), (y(it) - 9.dp.toPx()).coerceAtLeast(6.dp.toPx()), slot, 0.5f, ink.text) } }
        spec.target?.let { drawLine(ink.text, Offset(left, y(it.first)), Offset(size.width, y(it.first)), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))) }
    }
}

/** Bars that lie down, one line each, so that long names fit. A funnel is the same with its bars in the middle. */
@Composable
private fun BarRows(rows: Rows, spec: ChartSpec, plot: ChartPlot?, ink: Ink, modifier: Modifier, funnel: Boolean, amount: (Double?) -> String) {
    var all by rememberSaveable { mutableStateOf(false) }
    val series = (1 until spec.columns.size).toList()
    val most = rows.maxOf { row -> if (spec.stacked) series.sumOf { maxOf(0.0, row.at(it) ?: 0.0) } else series.maxOf { kotlin.math.abs(row.at(it) ?: 0.0) } }.coerceAtLeast(1e-9)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (if (all) rows else rows.take(12)).forEach { row -> Column {
            Row {
                Text(row[0].label, style = MaterialTheme.typography.labelMedium, color = ink.soft, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (series.size == 1) amount(row.at(1)) + if (funnel && rows[0].at(1)!! > 0) "  ${(row.at(1)!! / rows[0].at(1)!! * 100).roundToInt()}%" else "" else series.joinToString(" · ") { row.at(it)?.let(::shortNumber) ?: "–" },
                    style = MaterialTheme.typography.labelMedium)
            }
            if (spec.stacked) Row(Modifier.fillMaxWidth().height(12.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val parts = series.map { maxOf(0.0, row.at(it) ?: 0.0) }
                parts.forEachIndexed { s, value -> if (value > 0) Box(Modifier.weight((value / most).toFloat().coerceAtLeast(0.001f)).fillMaxHeight().background(ink.series[s % 8], RoundedCornerShape(3.dp))) }
                (1 - parts.sum() / most).toFloat().takeIf { it > 0.001f }?.let { Spacer(Modifier.weight(it)) }
            } else series.forEachIndexed { s, column ->
                val value = row.at(column) ?: 0.0
                Box(Modifier.fillMaxWidth().padding(top = 2.dp), contentAlignment = if (funnel) Alignment.Center else Alignment.CenterStart) {
                    Box(Modifier.fillMaxWidth((kotlin.math.abs(value) / most).toFloat().coerceIn(0.004f, 1f)).height(if (funnel) 24.dp else if (plot == ChartPlot.Lollipop) 3.dp else 12.dp)
                        .background(if (value < 0) BAD else ink.series[s % 8], RoundedCornerShape(4.dp)))
                }
            }
        } }
        if (rows.size > 12) TextButton({ all = !all }) { Text(if (all) "Show fewer" else "Show all ${rows.size}") }
    }
}

@Composable
private fun PieChart(rows: Rows, ink: Ink, modifier: Modifier, amount: (Double?) -> String) {
    // More than eight parts would repeat colours, so the small ones go together.
    val parts = remember(rows) {
        val all = rows.map { it[0].label to maxOf(0.0, it.at(1)!!) }
        if (all.size <= 8) all else all.sortedByDescending { it.second }.let { it.take(7) + ("Other" to it.drop(7).sumOf { part -> part.second }) }
    }
    val total = parts.sumOf { it.second }.coerceAtLeast(1e-9)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(132.dp)) {
            val stroke = 26.dp.toPx(); var from = -90f
            parts.forEachIndexed { i, (_, value) ->
                val sweep = (value / total * 360).toFloat()
                drawArc(ink.series[i % 8], from, (sweep - if (parts.size > 1) 2f else 0f).coerceAtLeast(0.5f), false, Offset(stroke / 2, stroke / 2), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke))
                from += sweep
            }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            parts.forEachIndexed { i, (name, value) -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).background(ink.series[i % 8], CircleShape))
                Spacer(Modifier.width(6.dp))
                Column { Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${amount(value)} · ${(value / total * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = ink.soft) }
            } }
        }
    }
}

@Composable
private fun RingsChart(rows: Rows, rings: Boolean, ink: Ink, modifier: Modifier, amount: (Double?) -> String) {
    val most = rows.maxOf { it.at(1)!! }.coerceAtLeast(1e-9)
    val shown = rows.take(if (rings) 8 else 12)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(150.dp)) {
            val step = size.minDimension / 2 / (shown.size + 1.5f); val stroke = step * 0.72f
            shown.forEachIndexed { i, row ->
                val inset = step * i + stroke / 2; val box = Size(size.width - inset * 2, size.height - inset * 2)
                val part = (row.at(1)!! / if (rings) row.at(2)!! else most * 4 / 3).coerceAtMost(1.0).toFloat()
                if (rings) drawArc(ink.grid, -90f, 360f, false, Offset(inset, inset), box, style = Stroke(stroke))
                drawArc(ink.series[if (rings) i % 8 else 0], -90f, part * 360f, false, Offset(inset, inset), box, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { rows.forEachIndexed { i, row -> Row(verticalAlignment = Alignment.CenterVertically) {
            if (rings) { Box(Modifier.size(9.dp).background(ink.series[i % 8], CircleShape)); Spacer(Modifier.width(6.dp)) }
            Text(row[0].label + "  " + if (rings) "${plainNumber(row.at(1)!!)} of ${amount(row.at(2))}" else amount(row.at(1)), style = MaterialTheme.typography.labelMedium)
        } } }
    }
}

@Composable
private fun GaugeChart(row: List<ChartCell>, spec: ChartSpec, ink: Ink, modifier: Modifier, amount: (Double?) -> String) {
    val value = row.at(0)!!; val most = row.at(1)?.takeIf { it > 0 } ?: 100.0
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.BottomCenter) {
            Canvas(Modifier.width(190.dp).height(100.dp)) {
                val stroke = 16.dp.toPx(); val box = Size(size.width - stroke, size.width - stroke); val at = Offset(stroke / 2, stroke / 2)
                drawArc(ink.grid, 180f, 180f, false, at, box, style = Stroke(stroke, cap = StrokeCap.Round))
                if (value > 0) drawArc(ink.series[0], 180f, (value / most).coerceIn(0.0, 1.0).toFloat() * 180f, false, at, box, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            Text(amount(value), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
        Text(listOf(spec.columns[0].takeIf { it != spec.title }.orEmpty(), "of ${amount(most)}").filter(String::isNotEmpty).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = ink.soft)
    }
}

@Composable
private fun RadarChart(rows: Rows, spec: ChartSpec, ink: Ink, modifier: Modifier, height: Dp) {
    val series = (1 until spec.columns.size).toList()
    val most = chartTicks(0.0, rows.maxOf { row -> series.maxOf { row.at(it) ?: 0.0 } }.coerceAtLeast(1e-9)).last()
    Canvas(modifier.fillMaxWidth().height(height + 20.dp)) {
        val radius = min(size.width / 2 - 64.dp.toPx(), size.height / 2 - 20.dp.toPx()).coerceAtLeast(20.dp.toPx())
        fun point(i: Int, part: Float): Offset { val angle = -Math.PI / 2 + 2 * Math.PI * i / rows.size; return center + Offset((cos(angle) * radius * part).toFloat(), (sin(angle) * radius * part).toFloat()) }
        fun shape(part: (Int) -> Float) = Path().apply { rows.indices.forEach { i -> val p = point(i, part(i)); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }
        for (ring in 1..4) drawPath(shape { ring / 4f }, ink.grid, style = Stroke(1.dp.toPx()))
        rows.forEachIndexed { i, row -> drawLine(ink.grid, center, point(i, 1f), 1.dp.toPx())
            val at = point(i, 1.1f); label(ink, row[0].label, at.x, at.y, 62.dp.toPx(), if (at.x < center.x - 4) 1f else if (at.x > center.x + 4) 0f else 0.5f) }
        series.forEachIndexed { s, column -> val path = shape { i -> ((rows[i].at(column) ?: 0.0) / most).coerceIn(0.0, 1.0).toFloat() }
            drawPath(path, ink.series[s % 8].copy(alpha = 0.16f)); drawPath(path, ink.series[s % 8], style = Stroke(2.dp.toPx(), join = StrokeJoin.Round)) }
    }
}

/** One square a day, a week in each column. Darker means more. */
@Composable
private fun HeatChart(rows: Rows, ink: Ink, modifier: Modifier, amount: (Double?) -> String) {
    val days = remember(rows) { rows.mapNotNull { row -> chartTime(row[0].text!!)?.let { Math.floorDiv(it, 86_400_000L) to row.at(1)!! } }.groupBy({ it.first }) { it.second }.mapValues { it.value.sum() }.toSortedMap() }
    var picked by remember(rows) { mutableStateOf<Long?>(null) }
    val start = Math.floorDiv(days.firstKey() + 3, 7L) * 7 - 3 // Monday
    val weeks = ((days.lastKey() - start) / 7 + 1).toInt()
    val low = days.values.min(); val high = days.values.max()
    val scroll = rememberScrollState(Int.MAX_VALUE)
    Box(Modifier.horizontalScroll(scroll)) {
        Canvas(modifier.width((weeks * 16).dp).height(112.dp).pointerInput(rows) { detectTapGestures { at -> picked = start + (at.x / 16.dp.toPx()).toLong() * 7 + (at.y / 16.dp.toPx()).toLong().coerceIn(0, 6) } }) {
            val cell = 16.dp.toPx(); val box = 14.dp.toPx()
            for (week in 0 until weeks) for (day in 0..6) {
                val at = start + week * 7L + day
                if (at < days.firstKey() || at > days.lastKey()) continue
                val value = days[at]; val corner = Offset(week * cell, day * cell)
                drawRoundRect(if (value == null) ink.grid.copy(alpha = 0.4f) else ink.series[0].copy(alpha = if (high == low) 0.8f else 0.2f + 0.8f * ((value - low) / (high - low)).toFloat()), corner, Size(box, box), CornerRadius(3.dp.toPx()))
                if (at == picked) drawRoundRect(ink.text, corner, Size(box, box), CornerRadius(3.dp.toPx()), style = Stroke(1.5.dp.toPx()))
            }
        }
    }
    Text(picked?.let { "${java.time.LocalDate.ofEpochDay(it)} · ${amount(days[it])}" } ?: "${java.time.LocalDate.ofEpochDay(days.firstKey())} to ${java.time.LocalDate.ofEpochDay(days.lastKey())} · ${amount(low)} to ${amount(high)}",
        style = MaterialTheme.typography.labelMedium, color = ink.soft)
}

/** What flows from where to where: thicker means more. The reader rejects loops, so the columns always end. */
@Composable
private fun FlowChart(rows: Rows, ink: Ink, modifier: Modifier, height: Dp) {
    class Node(val name: String) { var column = 0; var into = 0.0; var out = 0.0; var y = 0f; var tall = 0f; var used = 0f; var given = 0f; val size get() = maxOf(into, out) }
    val (nodes, links) = remember(rows) {
        val nodes = LinkedHashMap<String, Node>()
        val links = rows.filter { it[0].text != it[1].text && it.at(2)!! > 0 }.map { row -> Triple(nodes.getOrPut(row[0].text!!) { Node(row[0].text!!) }, nodes.getOrPut(row[1].text!!) { Node(row[1].text!!) }, row.at(2)!!) }
        links.forEach { (from, to, value) -> from.out += value; to.into += value }
        repeat(nodes.size) { links.forEach { (from, to, _) -> to.column = maxOf(to.column, from.column + 1) } }
        nodes.values.toList() to links
    }
    if (nodes.isEmpty()) return
    val columns = nodes.groupBy { it.column }.toSortedMap()
    val tall = maxOf(height.value, columns.values.maxOf { it.size } * 44f).coerceAtMost(720f).dp
    Canvas(modifier.fillMaxWidth().height(tall)) {
        val wide = 10.dp.toPx(); val gap = 14.dp.toPx()
        val scale = columns.values.minOf { column -> (size.height - gap * (column.size - 1)) / column.sumOf { it.size } }.toFloat()
        columns.values.forEach { column -> var y = (size.height - column.sumOf { it.size }.toFloat() * scale - gap * (column.size - 1)) / 2
            column.forEach { it.y = y; it.tall = it.size.toFloat() * scale; it.used = 0f; it.given = 0f; y += it.tall + gap } }
        val last = columns.lastKey().coerceAtLeast(1)
        fun x(node: Node) = node.column * (size.width - wide) / last
        links.forEach { (from, to, value) ->
            val thick = value.toFloat() * scale; val a = x(from) + wide; val b = x(to); val up = from.y + from.given; val down = to.y + to.used; val mid = (a + b) / 2
            drawPath(Path().apply { moveTo(a, up); cubicTo(mid, up, mid, down, b, down); lineTo(b, down + thick); cubicTo(mid, down + thick, mid, up + thick, a, up + thick); close() }, ink.series[nodes.indexOf(from) % 8].copy(alpha = 0.32f))
            from.given += thick; to.used += thick
        }
        nodes.forEachIndexed { i, node ->
            drawRoundRect(ink.series[i % 8], Offset(x(node), node.y), Size(wide, node.tall.coerceAtLeast(2f)), CornerRadius(3.dp.toPx()))
            val right = node.column == last
            label(ink, "${node.name} ${shortNumber(node.size)}", if (right) x(node) - 5.dp.toPx() else x(node) + wide + 5.dp.toPx(), node.y + node.tall / 2, size.width / (last + 1) - 6.dp.toPx(), if (right) 1f else 0f, ink.text)
        }
    }
}

@Composable
private fun PlanChart(rows: Rows, ink: Ink, modifier: Modifier) {
    val times = remember(rows) { rows.map { chartTime(it[1].text!!)!! to chartTime(it[2].text!!)!! } }
    val from = times.minOf { it.first }; val span = (times.maxOf { it.second } - from).coerceAtLeast(1)
    val groups = remember(rows) { rows.mapNotNull { it.getOrNull(3)?.text }.distinct() }
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        rows.forEachIndexed { i, row -> Column {
            Row {
                Text(row[0].label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${row[1].label.take(10)} to ${row[2].label.take(10)}", style = MaterialTheme.typography.labelSmall, color = ink.soft)
            }
            Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                drawRoundRect(ink.grid.copy(alpha = 0.3f), size = size, cornerRadius = CornerRadius(4.dp.toPx()))
                val a = (times[i].first - from).toFloat() / span * size.width; val b = (times[i].second - from).toFloat() / span * size.width
                drawRoundRect(ink.series[maxOf(0, groups.indexOf(row.getOrNull(3)?.text)) % 8], Offset(min(a, b), 0f), Size(kotlin.math.abs(b - a).coerceAtLeast(4.dp.toPx()), size.height), CornerRadius(4.dp.toPx()))
            }
        } }
        if (groups.isNotEmpty()) Legend(groups.take(8), ink)
    }
}

/** A small line or row of bars with no axis, next to a number. */
@Composable
internal fun Sparkline(values: List<Double>, modifier: Modifier = Modifier, bars: Boolean = false, fill: Boolean = false) {
    val color = chartColors()[0]
    val words = "Trend from ${plainNumber(values.first())} to ${plainNumber(values.last())}"
    Canvas(modifier.semantics { contentDescription = words }) {
        val low = values.min().let { if (bars) min(0.0, it) else it }; val span = (values.max() - low).takeIf { it > 0 } ?: 1.0
        fun y(value: Double) = size.height - 2.dp.toPx() - ((value - low) / span).toFloat() * (size.height - 4.dp.toPx())
        if (bars) { val slot = size.width / values.size
            values.forEachIndexed { i, value -> drawRoundRect(color, Offset(i * slot, y(value)), Size((slot - 2.dp.toPx()).coerceAtLeast(1f), (size.height - y(value)).coerceAtLeast(1f)), CornerRadius(2.dp.toPx())) }
        } else {
            val points = values.mapIndexed { i, value -> Offset(if (values.size == 1) size.width / 2 else i * (size.width - 8.dp.toPx()) / (values.size - 1) + 4.dp.toPx(), y(value)) }
            val path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
            if (fill) drawPath(Path().apply { addPath(path); lineTo(points.last().x, size.height); lineTo(points.first().x, size.height); close() }, color.copy(alpha = 0.16f))
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(color, 3.dp.toPx(), points.last())
        }
    }
}

/** A `stats` block: up to eight numbers side by side. */
@Composable
internal fun StatTiles(tiles: List<StatTile>) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("stats")) {
        tiles.chunked(2).forEach { pair -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { tile -> Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainerLow).padding(14.dp), Arrangement.spacedBy(2.dp)) {
                Text(tile.label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(tile.value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                tile.note?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = when (tile.good) { true -> goodText(); false -> scheme.error; null -> scheme.onSurfaceVariant }) }
                if (tile.trend.isNotEmpty()) Sparkline(tile.trend, Modifier.fillMaxWidth().height(28.dp))
            } }
            if (pair.size == 1 && tiles.size > 1) Spacer(Modifier.weight(1f))
        } }
    }
}

@Composable
internal fun goodText() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF53C556) else Color(0xFF006C10)
