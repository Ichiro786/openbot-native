package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Schema
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import bot.openbot.nativeapp.ui.common.GlassTopBar
import io.github.ichiro786.openbotnative.data.openbot.ChartCell
import io.github.ichiro786.openbotnative.data.openbot.ChartSpec
import io.github.ichiro786.openbotnative.data.openbot.ChartType
import io.github.ichiro786.openbotnative.data.openbot.ChartView
import io.github.ichiro786.openbotnative.data.openbot.Diagram
import io.github.ichiro786.openbotnative.data.openbot.DiagramNode
import io.github.ichiro786.openbotnative.data.openbot.GraphPlaces
import io.github.ichiro786.openbotnative.data.openbot.LineStyle
import io.github.ichiro786.openbotnative.data.openbot.NodeShape
import io.github.ichiro786.openbotnative.data.openbot.Placed
import io.github.ichiro786.openbotnative.data.openbot.Step
import io.github.ichiro786.openbotnative.data.openbot.Tip
import io.github.ichiro786.openbotnative.data.openbot.placeGraph
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private class Pen(val text: Color, val soft: Color, val line: Color, val fill: Color, val accent: Color, val onAccent: Color, val panel: Color, val edge: Color, val body: TextStyle, val small: TextStyle, val measurer: TextMeasurer, val density: Density) {
    fun lay(text: String, style: TextStyle, width: Float) = measurer.measure(text, style, TextOverflow.Ellipsis, maxLines = 12, constraints = Constraints(maxWidth = width.toInt().coerceAtLeast(1)))
}

/** Something with a size that can draw itself. Everything is measured once, and only drawn again when it is moved. */
private class Picture(val width: Float, val height: Float, val draw: DrawScope.() -> Unit)

/** A Mermaid diagram, drawn on the phone. Its text stays one tap away. */
@Composable
internal fun DiagramCard(diagram: Diagram, source: String) {
    val scheme = MaterialTheme.colorScheme
    var code by rememberSaveable { mutableStateOf(false) }
    var full by rememberSaveable { mutableStateOf(false) }
    val drawable = diagram !is Diagram.Pie && diagram !is Diagram.Story
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(scheme.surfaceContainerLow).padding(14.dp).testTag("diagram"), Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(diagram.title ?: "Diagram", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (drawable && !code) IconButton({ full = true }, Modifier.size(40.dp)) { Icon(Icons.Rounded.OpenInFull, "Open larger", Modifier.size(18.dp), tint = scheme.onSurfaceVariant) }
            IconButton({ code = !code }, Modifier.size(40.dp)) { Icon(if (code) Icons.Rounded.Schema else Icons.Rounded.Code, if (code) "Show as a diagram" else "Show its text", Modifier.size(18.dp), tint = scheme.onSurfaceVariant) }
        }
        if (code) CodeBlock("mermaid", source) else when (diagram) {
            is Diagram.Pie -> ChartCard(remember(diagram) { pieChart(diagram) })
            is Diagram.Story -> Story(diagram)
            else -> {
                val picture = rememberPicture(diagram)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val wide = constraints.maxWidth.toFloat()
                    // Words stay readable: a wide diagram scrolls instead of shrinking away.
                    val scale = (wide / picture.width).coerceIn(0.62f, 1f)
                    val density = LocalDensity.current
                    Box(Modifier.fillMaxWidth().heightIn(max = 460.dp).clipToBounds().clickable(role = Role.Button, onClickLabel = "Open larger") { full = true }.horizontalScroll(rememberScrollState())) {
                        with(density) {
                            Canvas(Modifier.size(maxOf(picture.width * scale, wide).toDp(), (picture.height * scale).toDp()).semantics { contentDescription = spoken(diagram) }) {
                                withTransform({ translate(maxOf(0f, (size.width - picture.width * scale) / 2), 0f); scale(scale, scale, Offset.Zero) }) { picture.draw(this) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (full) Dialog({ full = false }, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = scheme.background) {
            Column(Modifier.fillMaxSize()) {
                GlassTopBar(diagram.title ?: "Diagram", { full = false })
                val picture = rememberPicture(diagram)
                BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
                    val fit = minOf(constraints.maxWidth / picture.width, constraints.maxHeight / picture.height, 1f)
                    var zoom by remember { mutableFloatStateOf(fit) }
                    var at by remember { mutableStateOf(Offset((constraints.maxWidth - picture.width * fit) / 2, (constraints.maxHeight - picture.height * fit) / 2)) }
                    Canvas(Modifier.fillMaxSize().testTag("diagram.full").semantics { contentDescription = spoken(diagram) }.pointerInput(picture) {
                        detectTransformGestures { middle, pan, change, _ ->
                            val next = (zoom * change).coerceIn(minOf(fit, 0.2f), 4f)
                            at = middle + pan - (middle - at) * (next / zoom); zoom = next
                        }
                    }) { withTransform({ translate(at.x, at.y); scale(zoom, zoom, Offset.Zero) }) { picture.draw(this) } }
                }
            }
        }
    }
}

private fun pieChart(pie: Diagram.Pie) = ChartSpec(ChartType.Pie, "", "", false, false, listOf("", ""),
    listOf(ChartView("", pie.slices.map { (name, value) -> listOf(ChartCell(name, null), ChartCell(null, value)) })), emptyMap(), emptyList())

private fun spoken(diagram: Diagram): String = when (diagram) {
    is Diagram.Graph -> { val names = diagram.nodes.associate { it.id to it.title.ifBlank { it.shape.name } }; "Diagram. " + diagram.links.take(40).joinToString(". ") { "${names[it.from]} to ${names[it.to]}" + if (it.label.isEmpty()) "" else ", ${it.label}" }.ifEmpty { names.values.joinToString() } }
    is Diagram.Sequence -> "Sequence. " + diagram.steps.filterIsInstance<Step.Message>().take(40).joinToString(". ") { "${diagram.actors[it.from].second} to ${diagram.actors[it.to].second}: ${it.text}" }
    is Diagram.Plan -> "Plan. " + diagram.rows.take(40).joinToString(". ") { "${it.name}, ${it.start} to ${it.end}" }
    is Diagram.Pie -> diagram.slices.joinToString { "${it.first} ${it.second}" }
    is Diagram.Story -> diagram.rows.joinToString { it.name }
}

@Composable
private fun rememberPicture(diagram: Diagram): Picture {
    val scheme = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium; val small = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer(); val density = LocalDensity.current
    return remember(diagram, scheme, body, small, density) {
        val pen = Pen(scheme.onSurface, scheme.onSurfaceVariant, scheme.outline, scheme.surfaceContainerHighest, scheme.primary, scheme.onPrimary, scheme.surfaceContainer, scheme.outlineVariant, body.copy(textAlign = TextAlign.Center), small, measurer, density)
        when (diagram) {
            is Diagram.Graph -> graphPicture(diagram, pen)
            is Diagram.Sequence -> sequencePicture(diagram, pen)
            is Diagram.Plan -> planPicture(diagram, pen)
            else -> Picture(1f, 1f) {}
        }
    }
}

private class NodeWords(val title: TextLayoutResult?, val lines: List<TextLayoutResult>)

private fun graphPicture(graph: Diagram.Graph, pen: Pen): Picture = with(pen.density) {
    val most = 200.dp.toPx(); val padX = 14.dp.toPx(); val padY = 9.dp.toPx()
    val words = graph.nodes.associate { node ->
        val listed = node.lines.isNotEmpty()
        node.id to NodeWords(node.title.takeIf(String::isNotBlank)?.let { pen.lay(it, if (listed) pen.body.copy(fontWeight = FontWeight.SemiBold) else pen.body, most) }, node.lines.take(40).map { pen.lay(it, pen.small, most * 1.4f) })
    }
    val labels = graph.links.associateWith { link -> link.label.takeIf(String::isNotBlank)?.let { pen.lay(it, pen.small.copy(textAlign = TextAlign.Center), most * 0.8f) } }
    val places = placeGraph(graph, 26.dp.toPx(), 34.dp.toPx(), { node -> nodeSize(node, words.getValue(node.id), padX, padY, this) }) { link -> labels[link]?.let { it.size.width + 10.dp.toPx() to it.size.height + 6.dp.toPx() } ?: (0f to 0f) }
    val edge = 8.dp.toPx()
    val notes = graph.links.map { link -> listOf(link.fromNote, link.toNote).map { note -> note.takeIf(String::isNotBlank)?.let { pen.lay(it, pen.small, most) } } }
    val groupNames = graph.groups.associate { it.id to pen.lay(it.title, pen.small, most * 2) }
    val routes = graph.links.mapIndexed { index, link -> route(graph, places, index, places.nodes.getValue(link.from), places.nodes.getValue(link.to), shape(graph, link.from), shape(graph, link.to), 26.dp.toPx()) }
    Picture(places.width + edge * 2, places.height + edge * 2) {
        withTransform({ translate(edge, edge) }) {
            for (group in graph.groups) {
                val box = places.groups[group.id] ?: continue
                drawRoundRect(pen.panel, Offset(box.x, box.y), Size(box.width, box.height), CornerRadius(12.dp.toPx()))
                drawRoundRect(pen.edge, Offset(box.x, box.y), Size(box.width, box.height), CornerRadius(12.dp.toPx()), Stroke(1.dp.toPx()))
                drawText(groupNames.getValue(group.id), pen.soft, Offset(box.x + 8.dp.toPx(), box.y + 3.dp.toPx()))
            }
            graph.links.forEachIndexed { index, link ->
                if (link.style == LineStyle.Hidden) return@forEachIndexed
                val points = routes[index]
                drawPath(smooth(points), pen.line, style = Stroke(if (link.style == LineStyle.Thick) 3.dp.toPx() else 1.5.dp.toPx(), pathEffect = if (link.style == LineStyle.Dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null))
                tip(link.end, points[points.size - 2], points.last(), pen); tip(link.start, points[1], points.first(), pen)
                notes[index][0]?.let { drawText(it, pen.soft, beside(points.first(), points[1], it)) }
                notes[index][1]?.let { drawText(it, pen.soft, beside(points.last(), points[points.size - 2], it)) }
            }
            for (node in graph.nodes) drawNode(node, places.nodes.getValue(node.id), words.getValue(node.id), pen, padX, padY)
            graph.links.forEachIndexed { index, link ->
                val said = labels[link] ?: return@forEachIndexed
                val middle = middleOf(routes[index]); val w = said.size.width + 8.dp.toPx(); val h = said.size.height + 4.dp.toPx()
                drawRoundRect(pen.fill, Offset(middle.x - w / 2, middle.y - h / 2), Size(w, h), CornerRadius(6.dp.toPx()))
                drawText(said, pen.text, Offset(middle.x - said.size.width / 2f, middle.y - said.size.height / 2f))
            }
        }
    }
}

private fun shape(graph: Diagram.Graph, id: String) = graph.nodes.first { it.id == id }.shape

private fun nodeSize(node: DiagramNode, words: NodeWords, padX: Float, padY: Float, density: Density): Pair<Float, Float> = with(density) {
    val w = maxOf(words.title?.size?.width ?: 0, words.lines.maxOfOrNull { it.size.width } ?: 0) + padX * 2
    val h = (words.title?.size?.height ?: 0) + (if (words.lines.isEmpty()) 0f else words.lines.sumOf { it.size.height } + padY) + padY * 2
    when (node.shape) {
        NodeShape.Start, NodeShape.End -> 18.dp.toPx() to 18.dp.toPx()
        NodeShape.Bar -> 70.dp.toPx() to 6.dp.toPx()
        NodeShape.Circle -> maxOf(w, h).let { it to it }
        NodeShape.Diamond -> if (words.title == null) 26.dp.toPx().let { it to it } else w * 1.45f to h * 1.7f
        NodeShape.Hexagon -> w + padX * 1.4f to h
        NodeShape.Drum -> w to h + padY * 1.6f
        else -> maxOf(w, 44.dp.toPx()) to h
    }
}

private fun DrawScope.drawNode(node: DiagramNode, box: Placed, words: NodeWords, pen: Pen, padX: Float, padY: Float) {
    val at = Offset(box.x, box.y); val size = Size(box.width, box.height); val line = Stroke(1.5.dp.toPx())
    fun outline(path: Path) { drawPath(path, pen.fill); drawPath(path, pen.accent.copy(alpha = 0.7f), style = line) }
    fun rounded(radius: Float) { drawRoundRect(pen.fill, at, size, CornerRadius(radius)); drawRoundRect(pen.accent.copy(alpha = 0.7f), at, size, CornerRadius(radius), line) }
    when (node.shape) {
        NodeShape.Start -> { drawCircle(pen.text, box.width / 2, Offset(box.midX, box.midY)); return }
        NodeShape.End -> { drawCircle(pen.text, box.width / 2, Offset(box.midX, box.midY), style = line); drawCircle(pen.text, box.width / 3.4f, Offset(box.midX, box.midY)); return }
        NodeShape.Bar -> { drawRoundRect(pen.text, at, size, CornerRadius(box.height / 2)); return }
        NodeShape.Box -> rounded(6.dp.toPx())
        NodeShape.Round -> rounded(14.dp.toPx())
        NodeShape.Pill, NodeShape.Circle -> rounded(minOf(box.width, box.height) / 2)
        NodeShape.Diamond -> outline(Path().apply { moveTo(box.midX, box.y); lineTo(box.x + box.width, box.midY); lineTo(box.midX, box.y + box.height); lineTo(box.x, box.midY); close() })
        NodeShape.Hexagon -> { val cut = padX * 0.8f; outline(Path().apply { moveTo(box.x + cut, box.y); lineTo(box.x + box.width - cut, box.y); lineTo(box.x + box.width, box.midY); lineTo(box.x + box.width - cut, box.y + box.height); lineTo(box.x + cut, box.y + box.height); lineTo(box.x, box.midY); close() }) }
        NodeShape.Drum -> {
            val lid = Size(box.width, padY * 1.6f)
            outline(Path().apply { moveTo(box.x, box.y + lid.height / 2); lineTo(box.x, box.y + box.height - lid.height / 2); arcTo(androidx.compose.ui.geometry.Rect(Offset(box.x, box.y + box.height - lid.height), lid), 180f, -180f, false); lineTo(box.x + box.width, box.y + lid.height / 2); arcTo(androidx.compose.ui.geometry.Rect(at, lid), 0f, -180f, false) })
            drawOval(pen.accent.copy(alpha = 0.7f), at, lid, style = line)
        }
    }
    val lid = if (node.shape == NodeShape.Drum) padY * 0.8f else 0f
    if (words.lines.isEmpty()) words.title?.let { drawText(it, pen.text, Offset(box.midX - it.size.width / 2f, box.midY - it.size.height / 2f + lid)) }
    else {
        var y = box.y + padY
        words.title?.let { drawText(it, pen.text, Offset(box.midX - it.size.width / 2f, y)); y += it.size.height + padY / 2 }
        drawLine(pen.edge, Offset(box.x, y), Offset(box.x + box.width, y), 1.dp.toPx()); y += padY / 2
        words.lines.forEach { drawText(it, pen.soft, Offset(box.x + padX, y)); y += it.size.height }
    }
}

/** From the edge of one node to the edge of the other, by way of the lanes between them. */
private fun route(graph: Diagram.Graph, places: GraphPlaces, index: Int, from: Placed, to: Placed, first: NodeShape, last: NodeShape, loop: Float): List<Offset> {
    if (from === to) {
        val x = from.x + from.width
        return listOf(Offset(x, from.midY - from.height / 4), Offset(x + loop, from.midY - from.height / 4), Offset(x + loop, from.midY + from.height / 4), Offset(x, from.midY + from.height / 4))
    }
    val points = places.routes[index].map { Offset(it.first, it.second) }.toMutableList()
    // Two lines between the same nodes, or there and back, each get their own side.
    val twins = graph.links.indices.filter { val a = graph.links[it]; val b = graph.links[index]; a.from == b.from && a.to == b.to || a.from == b.to && a.to == b.from }
    if (points.size == 2 && twins.size > 1) {
        val aside = (twins.indexOf(index) - (twins.size - 1) / 2f) * loop
        val way = points[1] - points[0]; val long = hypot(way.x, way.y).coerceAtLeast(1f)
        val turn = if (graph.links[index].from < graph.links[index].to) 1f else -1f
        points.add(1, (points[0] + points[1]) / 2f + Offset(-way.y / long, way.x / long) * (aside * turn))
    }
    points[0] = border(from, first, points[1]); points[points.lastIndex] = border(to, last, points[points.lastIndex - 1])
    return points
}

/** Where the line from a node's middle towards [aim] leaves the node. */
private fun border(box: Placed, shape: NodeShape, aim: Offset): Offset {
    val dx = aim.x - box.midX; val dy = aim.y - box.midY
    if (dx == 0f && dy == 0f) return Offset(box.midX, box.y)
    val part = when (shape) {
        NodeShape.Circle, NodeShape.Start, NodeShape.End -> box.width / 2 / hypot(dx, dy)
        NodeShape.Diamond -> 1f / (abs(dx) / (box.width / 2) + abs(dy) / (box.height / 2))
        else -> minOf(if (dx == 0f) Float.MAX_VALUE else box.width / 2 / abs(dx), if (dy == 0f) Float.MAX_VALUE else box.height / 2 / abs(dy))
    }.coerceAtMost(1f)
    return Offset(box.midX + dx * part, box.midY + dy * part)
}

private fun smooth(points: List<Offset>) = Path().apply {
    moveTo(points[0].x, points[0].y)
    if (points.size == 2) lineTo(points[1].x, points[1].y)
    else {
        for (i in 1 until points.lastIndex) { val p = points[i]; val next = if (i == points.lastIndex - 1) points[i + 1] else (p + points[i + 1]) / 2f; quadraticTo(p.x, p.y, next.x, next.y) }
    }
}

private fun middleOf(points: List<Offset>): Offset {
    val total = points.zipWithNext { a, b -> (b - a).getDistance() }.sum(); var left = total / 2
    for ((a, b) in points.zipWithNext()) { val long = (b - a).getDistance(); if (left <= long) return a + (b - a) * (if (long == 0f) 0f else left / long); left -= long }
    return points.last()
}

private fun DrawScope.beside(end: Offset, next: Offset, words: TextLayoutResult): Offset {
    val way = next - end; val long = way.getDistance().coerceAtLeast(1f); val out = end + way / long * 16.dp.toPx()
    return if (abs(way.x) > abs(way.y)) Offset(out.x - words.size.width / 2f, out.y - words.size.height - 2.dp.toPx()) else Offset(out.x + 6.dp.toPx(), out.y - words.size.height / 2f)
}

private fun DrawScope.tip(kind: Tip, from: Offset, to: Offset, pen: Pen) {
    if (kind == Tip.None) return
    val angle = atan2(to.y - from.y, to.x - from.x); val long = 9.dp.toPx()
    fun back(far: Float, side: Float) = Offset(to.x - cos(angle) * far - sin(angle) * side, to.y - sin(angle) * far + cos(angle) * side)
    val line = Stroke(1.5.dp.toPx())
    // Offset is a value class, which Kotlin forbids as a vararg type.
    fun shape(points: List<Offset>) = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }
    when (kind) {
        Tip.Arrow -> drawPath(shape(listOf(to, back(long, long * 0.45f), back(long, -long * 0.45f))), pen.line)
        Tip.Hollow -> shape(listOf(to, back(long * 1.3f, long * 0.65f), back(long * 1.3f, -long * 0.65f))).let { drawPath(it, pen.panel); drawPath(it, pen.line, style = line) }
        Tip.Diamond -> drawPath(shape(listOf(to, back(long * 0.8f, long * 0.45f), back(long * 1.6f, 0f), back(long * 0.8f, -long * 0.45f))), pen.line)
        Tip.Open -> shape(listOf(to, back(long * 0.8f, long * 0.45f), back(long * 1.6f, 0f), back(long * 0.8f, -long * 0.45f))).let { drawPath(it, pen.panel); drawPath(it, pen.line, style = line) }
        Tip.Cross -> { drawLine(pen.line, back(long * 0.9f, long * 0.4f), back(0f, -long * 0.4f), line.width); drawLine(pen.line, back(long * 0.9f, -long * 0.4f), back(0f, long * 0.4f), line.width) }
        Tip.Dot -> drawCircle(pen.line, long * 0.35f, back(long * 0.35f, 0f))
        Tip.None -> Unit
    }
}

private fun sequencePicture(chart: Diagram.Sequence, pen: Pen): Picture = with(pen.density) {
    val pad = 8.dp.toPx(); val gap = 26.dp.toPx(); val most = 170.dp.toPx(); val left = pen.small.copy(textAlign = TextAlign.Start)
    val names = chart.actors.map { pen.lay(it.second, pen.body, 130.dp.toPx()) }
    // Neighbours stand far enough apart for what is said between them.
    val apart = FloatArray(names.size) { i -> if (i == 0) 0f else (names[i - 1].size.width + names[i].size.width) / 2f + gap + pad * 2 }
    val said = chart.steps.map { step -> when (step) { is Step.Message -> pen.lay(step.text, left, most); is Step.Note -> pen.lay(step.text, left, most); is Step.Open -> pen.lay("${step.kind}  ${step.text}".trim(), left, most * 1.5f); is Step.Turn -> pen.lay(step.text, left, most * 1.5f); Step.Close -> null } }
    chart.steps.forEachIndexed { i, step ->
        if (step is Step.Message) { val a = minOf(step.from, step.to); val b = maxOf(step.from, step.to); val need = said[i]!!.size.width + pad * 3; if (b == a) { if (a + 1 < apart.size) apart[a + 1] = maxOf(apart[a + 1], need + gap) } else for (k in a + 1..b) apart[k] = maxOf(apart[k], need / (b - a)) }
    }
    val margin = maxOf((names.maxOfOrNull { it.size.width } ?: 0) / 2f + pad * 2, 24.dp.toPx())
    val lanes = FloatArray(names.size); names.indices.forEach { lanes[it] = if (it == 0) margin else lanes[it - 1] + apart[it] }
    val head = (names.maxOfOrNull { it.size.height } ?: 0) + pad * 2
    class Row(val y: Float, val height: Float, val depth: Int)
    var y = head + pad * 1.5f; var depth = 0
    val rows = chart.steps.mapIndexed { i, step ->
        val tall = (said[i]?.size?.height ?: 0).toFloat()
        if (step == Step.Close) depth = maxOf(0, depth - 1)
        val height = when (step) { is Step.Message -> tall + pad * (if (step.from == step.to) 3.4f else 1.8f); is Step.Note -> tall + pad * 2.6f; is Step.Open -> tall + pad * 2; is Step.Turn -> tall + pad * 1.6f; Step.Close -> pad * 1.4f }
        Row(y, height, depth).also { y += height; if (step is Step.Open) depth++ }
    }
    val lastSelf = chart.steps.withIndex().filter { (_, s) -> s is Step.Message && s.from == s.to && s.from == names.lastIndex }.maxOfOrNull { said[it.index]!!.size.width + gap * 1.6f } ?: 0f
    val noteReach = chart.steps.withIndex().filter { it.value is Step.Note }.maxOfOrNull { (i, s) -> s as Step.Note; (lanes[s.first] + lanes[s.last]) / 2 + said[i]!!.size.width / 2f + pad * 2 } ?: 0f
    val width = maxOf((lanes.lastOrNull() ?: 0f) + maxOf(margin, lastSelf), noteReach) + pad; val bottom = y + pad
    Picture(width, bottom + pad) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())); val thin = 1.dp.toPx()
        lanes.forEach { drawLine(pen.edge, Offset(it, head), Offset(it, bottom), thin) }
        names.forEachIndexed { i, name -> val w = name.size.width + pad * 2.4f; drawRoundRect(pen.fill, Offset(lanes[i] - w / 2, 0f), Size(w, head), CornerRadius(10.dp.toPx())); drawText(name, pen.text, Offset(lanes[i] - name.size.width / 2f, (head - name.size.height) / 2)) }
        val opened = ArrayDeque<Int>()
        chart.steps.forEachIndexed { i, step ->
            val row = rows[i]; val words = said[i]
            when (step) {
                is Step.Open -> { opened.addLast(i); drawText(words!!, pen.accent, Offset(pad * (row.depth + 1) + pad, row.y + pad * 0.7f)) }
                is Step.Turn -> { val x = pad * row.depth.coerceAtLeast(1); drawLine(pen.edge, Offset(x, row.y), Offset(width - x, row.y), thin, pathEffect = dash); drawText(words!!, pen.accent, Offset(x + pad, row.y + pad * 0.4f)) }
                Step.Close -> opened.removeLastOrNull()?.let { from -> val top = rows[from]; val x = pad * (top.depth + 1) - pad / 2; drawRoundRect(pen.line, Offset(x, top.y), Size(width - x * 2, row.y + pad * 0.5f - top.y), CornerRadius(10.dp.toPx()), Stroke(thin)) }
                is Step.Note -> { val middle = (lanes[step.first] + lanes[step.last]) / 2; val w = maxOf(words!!.size.width + pad * 2, lanes[step.last] - lanes[step.first] + pad * 2); val x = (middle - w / 2).coerceAtLeast(0f); drawRoundRect(pen.panel, Offset(x, row.y), Size(w, row.height - pad), CornerRadius(6.dp.toPx())); drawRoundRect(pen.edge, Offset(x, row.y), Size(w, row.height - pad), CornerRadius(6.dp.toPx()), Stroke(thin)); drawText(words, pen.text, Offset(x + (w - words.size.width) / 2, row.y + pad * 0.8f)) }
                is Step.Message -> {
                    val a = lanes[step.from]; val b = lanes[step.to]; val stroke = Stroke(1.5.dp.toPx(), pathEffect = if (step.dashed) dash else null)
                    if (step.from == step.to) {
                        val top = row.y + words!!.size.height + pad * 0.6f; val end = top + pad * 1.8f
                        drawText(words, pen.text, Offset(a + pad, row.y))
                        drawPath(Path().apply { moveTo(a, top); lineTo(a + gap, top); lineTo(a + gap, end); lineTo(a, end) }, pen.line, style = stroke)
                        tip(step.tip, Offset(a + gap, end), Offset(a, end), pen)
                    } else {
                        val line = row.y + words!!.size.height + pad * 0.5f
                        drawText(words, pen.text, Offset((a + b - words.size.width) / 2, row.y))
                        drawPath(Path().apply { moveTo(a, line); lineTo(b, line) }, pen.line, style = stroke)
                        tip(step.tip, Offset(a, line), Offset(b, line), pen)
                    }
                }
            }
        }
    }
}

private fun planPicture(plan: Diagram.Plan, pen: Pen): Picture = with(pen.density) {
    val row = 40.dp.toPx(); val width = 520.dp.toPx(); val pad = 6.dp.toPx()
    val from = plan.rows.minOf { it.start }; val until = plan.rows.maxOf { it.end }
    val days = ChronoUnit.DAYS.between(from, until).coerceAtLeast(1).toFloat()
    val names = plan.rows.map { pen.lay(it.name, pen.small, width * 0.9f) }
    var last: String? = null; var y = 0f
    val places = plan.rows.map { item -> val head = item.section?.takeIf { it != last }; last = item.section; if (head != null) y += 24.dp.toPx(); (y to head).also { y += row } }
    val heads = places.map { it.second?.let { name -> pen.lay(name, pen.small.copy(fontWeight = FontWeight.SemiBold), width) } }
    val format = DateTimeFormatter.ofPattern(if (days > 700) "yyyy" else "d MMM")
    val ticks = (0..4).map { from.plusDays((days * it / 4).toLong()) }.distinct().map { it to pen.lay(it.format(format), pen.small, width / 4) }
    val foot = y + 6.dp.toPx(); fun x(day: java.time.LocalDate) = ChronoUnit.DAYS.between(from, day) / days * (width - pad * 2) + pad
    Picture(width, foot + 22.dp.toPx()) {
        ticks.forEach { (day, words) -> drawLine(pen.edge, Offset(x(day), 0f), Offset(x(day), foot), 1.dp.toPx()); drawText(words, pen.soft, Offset((x(day) - words.size.width / 2f).coerceIn(0f, maxOf(0f, width - words.size.width)), foot + 2.dp.toPx())) }
        plan.rows.forEachIndexed { i, item ->
            val top = places[i].first; heads[i]?.let { drawText(it, pen.accent, Offset(pad, top - 20.dp.toPx())) }
            val name = names[i]; val a = x(item.start); val b = maxOf(x(item.end), a + 4.dp.toPx())
            drawText(name, pen.text, Offset(a.coerceIn(0f, maxOf(0f, width - name.size.width)), top))
            val bar = top + name.size.height + 3.dp.toPx(); val tall = 9.dp.toPx()
            val color = if (item.critical) Color(0xFFDC3C3D) else pen.accent
            if (item.milestone) drawPath(Path().apply { moveTo(a, bar - 2f); lineTo(a + tall * 0.6f, bar + tall / 2); lineTo(a, bar + tall + 2f); lineTo(a - tall * 0.6f, bar + tall / 2); close() }, color)
            else drawRoundRect(color.copy(alpha = if (item.done) 0.4f else if (item.active) 1f else 0.75f), Offset(a, bar), Size(b - a, tall), CornerRadius(tall / 2))
        }
    }
}

@Composable
private fun Story(story: Diagram.Story) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    var last: String? = null
    story.rows.forEach { row ->
        if (row.section != null && row.section != last) Text(row.section, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        last = row.section
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(row.name, Modifier.weight(0.35f), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.weight(0.65f)) { row.notes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) } }
        }
    }
}
