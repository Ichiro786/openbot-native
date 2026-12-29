package bot.openbot.nativeapp.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.protocol.arr
import bot.openbot.nativeapp.protocol.bool
import bot.openbot.nativeapp.protocol.obj
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The widget nodes beyond text and fields (shared/widget.ts): charts, images, tables, progress, icons, labels and
 * choice groups, drawn natively in the transcript in the conversation style's colours.
 */
internal object WidgetNodes {
    val handled = setOf("Chart", "Image", "Table", "Progress", "Icon", "Label", "RadioGroup", "ListView", "Transition", "DatePicker", "TimePicker", "DayPicker")
}

/** ChatKit's colour names, as the widget's palette asks for them. */
@Composable
private fun ink(name: String?): Color {
    val scheme = MaterialTheme.colorScheme
    return when (name) {
        "secondary" -> scheme.onSurfaceVariant
        "success" -> Color(0xFF2E9E5B)
        "danger" -> scheme.error
        "warning" -> Color(0xFFE8A13A)
        "info" -> scheme.primary
        "discovery" -> scheme.tertiary
        "tertiary" -> scheme.outline
        "emphasis", "prose", null -> scheme.onSurface
        else -> scheme.onSurface
    }
}

/** Series colours: the theme's own accents, then two fixed ones, so every preset and colour mode stays readable. */
@Composable
private fun seriesColors(): List<Color> {
    val scheme = MaterialTheme.colorScheme
    return listOf(scheme.primary, scheme.tertiary, scheme.secondary, Color(0xFFE8A13A))
}

@Composable
internal fun WidgetExtraNode(
    node: JsonObject,
    values: MutableMap<String, String>,
    other: MutableMap<String, String>,
    child: @Composable (JsonObject) -> Unit,
) {
    val children = node.arr("children")?.mapNotNull { it as? JsonObject }.orEmpty()
    when (node.str("type")) {
        "Chart" -> WidgetChart(node)
        "Image" -> WidgetImage(node)
        "Table" -> WidgetTable(children, child)
        "Progress" -> {
            val value = (node["value"] as? JsonPrimitive)?.doubleOrNull?.toFloat()?.coerceIn(0f, 1f) ?: 0f
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                node.str("label")?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                LinearProgressIndicator(progress = { value }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${(value * 100).toInt()}%" })
            }
        }
        "Icon" -> Icon(widgetIcon(node.str("name")), null, Modifier.size(iconSize(node.str("size"))), tint = ink(node.str("color")))
        "Label" -> Text(node.str("value").orEmpty(), style = MaterialTheme.typography.labelLarge, color = ink(node.str("color")), fontWeight = FontWeight.Medium)
        "RadioGroup" -> {
            val name = node.str("name").orEmpty()
            val current = values[name] ?: node.str("defaultValue").orEmpty()
            val options = node.arr("options")?.mapNotNull { it as? JsonObject }.orEmpty()
            val row = node.str("direction") == "row"
            val items: @Composable () -> Unit = {
                options.forEach { option ->
                    val value = option.str("value") ?: return@forEach
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = current == value, onClick = { other.remove(name); values[name] = value }, enabled = option.bool("disabled") != true)
                        Text(option.str("label") ?: value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Column {
                node.str("label")?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (row) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items() } else Column { items() }
                OtherAnswer(node, name, values, other)
            }
        }
        "ListView" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { (children.ifEmpty { node.arr("items")?.mapNotNull { it as? JsonObject }.orEmpty() }).forEach { child(it) } }
        "Transition" -> children.firstOrNull()?.let { child(it) }
        "DatePicker", "TimePicker", "DayPicker" -> WidgetPicker(node, values)
    }
}

/** Bar, line and area series over the widget's rows, with an optional y axis and legend. Bars grow in on a spring. */
@Composable
private fun WidgetChart(node: JsonObject) {
    val rows = node.arr("data")?.mapNotNull { it as? JsonObject }.orEmpty()
    val series = node.arr("series")?.mapNotNull { it as? JsonObject }.orEmpty()
    if (rows.isEmpty() || series.isEmpty()) return
    val xKey = node.obj("xAxis")?.str("dataKey") ?: (node["xAxis"] as? JsonPrimitive)?.contentOrNull
    fun value(row: JsonObject, key: String) = (row[key] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 0f
    // Stacked series share a bar: their tops add up.
    val stacks = series.groupBy { it.str("stack") ?: it.str("dataKey") }
    val top = rows.maxOf { row -> stacks.values.maxOf { group -> group.sumOf { value(row, it.str("dataKey").orEmpty()).toDouble() } }.toFloat() }.coerceAtLeast(1e-6f)
    val bottom = minOf(0f, rows.minOf { row -> series.minOf { value(row, it.str("dataKey").orEmpty()) } })
    val colors = seriesColors()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val still = LocalOpenBot.current.reducedMotion
    val grow = remember(node) { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(grow) { grow.animateTo(1f, Motion.spatialSlow(false)) }
    val description = series.joinToString { it.str("label") ?: it.str("dataKey").orEmpty() }
    Column(Modifier.fillMaxWidth().testTag("widget.chart"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            if (node.bool("showYAxis") != false) Column(Modifier.height(160.dp).padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(compact(top), style = MaterialTheme.typography.labelSmall, color = label)
                Text(compact(bottom), style = MaterialTheme.typography.labelSmall, color = label)
            }
            Canvas(Modifier.weight(1f).height(160.dp).semantics { contentDescription = "Chart: $description" }) {
                val span = (top - bottom).coerceAtLeast(1e-6f)
                fun y(v: Float) = size.height * (1f - (v - bottom) / span)
                if (node.bool("showGrid") == true) for (i in 0..3) drawLine(grid, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1f)
                val slot = size.width / rows.size
                val bars = stacks.entries.filter { group -> group.value.any { (it.str("type") ?: "bar") == "bar" } }
                val barWidth = slot * 0.7f / bars.size.coerceAtLeast(1)
                rows.forEachIndexed { i, row ->
                    bars.forEachIndexed { b, group ->
                        var base = 0f
                        group.value.forEach { s ->
                            val v = value(row, s.str("dataKey").orEmpty()) * grow.value
                            val color = colors[series.indexOf(s) % colors.size]
                            val x = i * slot + slot * 0.15f + b * barWidth
                            drawRoundRect(color, Offset(x, y(base + v)), Size(barWidth * 0.86f, y(base) - y(base + v)), CornerRadius(3.dp.toPx()))
                            base += v
                        }
                    }
                }
                series.filter { it.str("type") == "line" || it.str("type") == "area" }.forEach { s ->
                    val color = colors[series.indexOf(s) % colors.size]
                    val points = rows.mapIndexed { i, row -> Offset(i * slot + slot / 2, y(value(row, s.str("dataKey").orEmpty()) * grow.value)) }
                    val path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
                    if (s.str("type") == "area") {
                        val fill = Path().apply { addPath(path); lineTo(points.last().x, y(bottom)); lineTo(points.first().x, y(bottom)); close() }
                        drawPath(fill, color.copy(alpha = 0.22f))
                    }
                    drawPath(path, color, style = Stroke(2.5.dp.toPx()))
                    points.forEach { drawCircle(color, 3.dp.toPx(), it) }
                }
            }
        }
        if (xKey != null) Row(Modifier.fillMaxWidth().padding(start = if (node.bool("showYAxis") != false) 36.dp else 0.dp)) {
            rows.forEach { row ->
                Text(
                    (row[xKey] as? JsonPrimitive)?.contentOrNull.orEmpty(), style = MaterialTheme.typography.labelSmall, color = label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        if (node.bool("showLegend") == true || series.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            series.forEachIndexed { i, s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(colors[i % colors.size], CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(s.str("label") ?: s.str("dataKey").orEmpty(), style = MaterialTheme.typography.labelSmall, color = label)
                }
            }
        }
    }
}

private fun compact(v: Float): String = when {
    kotlin.math.abs(v) >= 1_000_000 -> "%.1fM".format(v / 1_000_000)
    kotlin.math.abs(v) >= 1_000 -> "%.1fk".format(v / 1_000)
    v == v.toInt().toFloat() -> v.toInt().toString()
    else -> "%.1f".format(v)
}

private val imageHttp by lazy { OkHttpClient.Builder().addInterceptor(bot.openbot.nativeapp.protocol.LocalCleartext).build() }

/**
 * An https image the widget names, downsampled to the bubble's width and kept in the transcript's image cache; a
 * fixed-ratio placeholder holds its place so the row doesn't jump when it arrives.
 */
@Composable
private fun WidgetImage(node: JsonObject) {
    val src = node.str("src")?.takeIf { it.startsWith("https://") } ?: return
    val image by produceState(Images.cached("widget:$src"), src) {
        if (value != null) return@produceState
        value = runCatching {
            val bytes = withContext(Dispatchers.IO) {
                imageHttp.newCall(Request.Builder().url(src).build()).execute().use { r -> if (r.isSuccessful) r.body.bytes().takeIf { it.size <= 12 * 1024 * 1024 } else null }
            } ?: return@runCatching null
            Images.decode(bytes, 1080)?.also { Images.put("widget:$src", it) }
        }.getOrNull()
    }
    val ratio = (node["aspectRatio"] as? JsonPrimitive)?.doubleOrNull?.toFloat()
        ?: image?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: (16f / 9f)
    val fit = when (node.str("fit")) { "contain", "scale-down" -> ContentScale.Fit; "fill" -> ContentScale.FillBounds; "none" -> ContentScale.None; else -> ContentScale.Crop }
    Box(
        Modifier.fillMaxWidth().widthIn(max = 420.dp).aspectRatio(ratio.coerceIn(0.4f, 3f)).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest).testTag("widget.image"),
    ) {
        image?.let { Image(it as ImageBitmap, node.str("alt"), contentScale = fit, modifier = Modifier.matchParentSize()) }
    }
}

@Composable
private fun WidgetTable(rows: List<JsonObject>, child: @Composable (JsonObject) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, scheme.outlineVariant, RoundedCornerShape(12.dp))
            .horizontalScroll(rememberScrollState()).testTag("widget.table"),
    ) {
        rows.forEachIndexed { i, row ->
            val header = row.bool("header") == true
            Row(
                Modifier.background(if (header) scheme.surfaceContainerHigh else if (i % 2 == 1) scheme.surfaceContainerLow else Color.Transparent)
                    .heightIn(min = 36.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                row.arr("children")?.mapNotNull { it as? JsonObject }.orEmpty().forEach { cell ->
                    Box(Modifier.widthIn(min = 72.dp, max = 220.dp).padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Column { cell.arr("children")?.mapNotNull { it as? JsonObject }.orEmpty().forEach { child(it) } }
                    }
                }
            }
        }
    }
}

/** Date, time and weekday fields: the value is the ISO text the server reads (YYYY-MM-DD, HH:MM, mon,tue,…). */
@Composable
private fun WidgetPicker(node: JsonObject, values: MutableMap<String, String>) {
    val name = node.str("name").orEmpty()
    val type = node.str("type")
    if (type == "DayPicker") {
        val days = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        val chosen = (values[name] ?: node.str("defaultValue").orEmpty()).split(',').filter { it in days }.toSet()
        Column {
            node.str("label")?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                days.forEach { d ->
                    val on = d in chosen
                    Box(
                        Modifier.size(36.dp).clip(CircleShape)
                            .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
                            .semantics { contentDescription = d }
                            .clickable { values[name] = days.filter { (it == d) != (it in chosen) }.joinToString(",") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(d.take(2).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelMedium, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        return
    }
    val hint = if (type == "TimePicker") "HH:MM" else "YYYY-MM-DD"
    val pattern = if (type == "TimePicker") Regex("^\\d{0,2}:?\\d{0,2}$") else Regex("^\\d{0,4}-?\\d{0,2}-?\\d{0,2}$")
    androidx.compose.material3.OutlinedTextField(
        value = values[name] ?: node.str("defaultValue").orEmpty(),
        onValueChange = { if (pattern.matches(it)) values[name] = it },
        label = { Text(node.str("label") ?: node.str("placeholder") ?: hint) },
        placeholder = { Text(hint) },
        leadingIcon = { Icon(if (type == "TimePicker") Icons.Rounded.Schedule else Icons.Rounded.CalendarMonth, null) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun iconSize(size: String?) = when (size) { "xs" -> 12.dp; "sm" -> 16.dp; "lg" -> 24.dp; "xl" -> 28.dp; "2xl" -> 32.dp; "3xl" -> 40.dp; else -> 20.dp }

/** ChatKit icon names (WIDGET_ICON_NAMES) mapped onto Material symbols; unknown names draw a dot. */
internal fun widgetIcon(name: String?): ImageVector = when (name) {
    "info", "circle-question", "lifesaver" -> Icons.Rounded.Info
    "bolt", "batch" -> Icons.Rounded.Bolt
    "calendar" -> Icons.Rounded.CalendarMonth
    "check" -> Icons.Rounded.Check
    "check-circle", "check-circle-filled" -> Icons.Rounded.CheckCircle
    "chart", "analytics" -> Icons.Rounded.BarChart
    "document", "page-blank", "file", "notebook", "notebook-pencil", "square-text" -> Icons.Rounded.Description
    "download" -> Icons.Rounded.Download
    "upload" -> Icons.Rounded.Upload
    "folder", "suitcase" -> Icons.Rounded.Folder
    "globe", "compass" -> Icons.Rounded.Language
    "lightbulb" -> Icons.Rounded.Lightbulb
    "link", "external-link" -> Icons.Rounded.Link
    "lock", "keys" -> Icons.Rounded.Lock
    "mail" -> Icons.Rounded.Mail
    "bell" -> Icons.Rounded.Notifications
    "user", "profile", "profile-card", "name", "agent" -> Icons.Rounded.Person
    "phone", "mobile" -> Icons.Rounded.Phone
    "map-pin", "maps" -> Icons.Rounded.Place
    "play" -> Icons.Rounded.PlayArrow
    "search" -> Icons.Rounded.Search
    "settings-slider" -> Icons.Rounded.Settings
    "star", "star-filled" -> Icons.Rounded.Star
    "warning", "bug" -> Icons.Rounded.Warning
    "clock", "book-clock" -> Icons.Rounded.Schedule
    "sparkle", "sparkle-double", "confetti", "wreath" -> Icons.Rounded.AutoAwesome
    "plus" -> Icons.Rounded.Add
    "reload" -> Icons.Rounded.Refresh
    "write", "write-alt", "write-alt2" -> Icons.Rounded.Edit
    "close" -> Icons.Rounded.Close
    else -> Icons.Rounded.Circle
}

@Composable
internal fun OtherAnswer(node: JsonObject, name: String, values: MutableMap<String, String>, other: MutableMap<String, String>) {
    if (name.isBlank() || node.bool("allowOther") != true || node.bool("disabled") == true) return
    if (name in other) {
        androidx.compose.material3.OutlinedTextField(other[name].orEmpty(), { other[name] = it },
            label = { Text("Other") }, modifier = Modifier.fillMaxWidth())
    } else {
        androidx.compose.material3.OutlinedButton(onClick = { values[name] = ""; other[name] = "" }) { Text("Other") }
    }
}
