package bot.openbot.nativeapp.ui.profile

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.BotTints
import bot.openbot.nativeapp.ui.theme.motion
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** Curated tonal palettes: each hue in five tones, light to deep. */
internal object TonalPalettes {
    val hues = listOf(
        "Rose" to 345f, "Red" to 2f, "Coral" to 14f, "Orange" to 28f, "Amber" to 42f, "Lime" to 80f,
        "Green" to 140f, "Teal" to 168f, "Cyan" to 192f, "Blue" to 218f, "Indigo" to 238f, "Violet" to 262f, "Plum" to 290f, "Magenta" to 318f,
    )
    private val tones = listOf(0.42f to 0.96f, 0.62f to 0.92f, 0.80f to 0.86f, 0.86f to 0.70f, 0.82f to 0.52f)

    fun tone(hue: Float, step: Int): Color = hsv(hue, tones[step].first, tones[step].second)
    val steps get() = tones.indices
}

internal fun hsv(h: Float, s: Float, v: Float): Color = Color(android.graphics.Color.HSVToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))))

internal fun parseHex(text: String): Color? {
    val clean = text.trim().removePrefix("#")
    if (clean.length != 6 || clean.any { it.lowercaseChar() !in "0123456789abcdef" }) return null
    return Color(0xFF000000 or clean.toLong(16))
}

/**
 * A bot's colour as a grid: the workspace's 13 colours first (stored on the bot, seen on every device), then curated
 * tonal palettes and a custom HSV wheel with hex entry. A colour beyond the 13 is kept as this phone's tint for the
 * bot, and the workspace is given the nearest of its names so other devices show a close match. Without [botId]
 * (a bot not created yet) only the workspace colours are offered.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorChoices(selected: String?, botId: String? = null, onPick: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val local = botId?.let { BotTints[it] }
    var custom by remember { mutableStateOf(false) }
    fun pickLocal(color: Color) {
        val id = botId ?: return
        BotTints.set(id, BotColors.hex(color))
        val near = BotColors.nearest(color)
        if (near != selected) onPick(near)
    }
    Column(Modifier.padding(horizontal = 20.dp).testTag("colors"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BotColors.choices.forEach { name ->
                Swatch(BotColors.of(name), chosen = local == null && name == selected, label = name, size = 40) {
                    botId?.let { BotTints.set(it, null) }
                    onPick(name)
                }
            }
        }
        if (botId != null) {
            Text("Tonal palettes · this phone", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            Column(Modifier.testTag("colors.tonal"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TonalPalettes.hues.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        pair.forEach { (name, hue) ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TonalPalettes.steps.forEach { step ->
                                    val color = TonalPalettes.tone(hue, step)
                                    Swatch(color, chosen = local.equals(BotColors.hex(color), ignoreCase = true), label = "$name ${step + 1}", size = 26, square = true) { pickLocal(color) }
                                }
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { custom = true }, modifier = Modifier.testTag("colors.custom")) {
                    Icon(Icons.Rounded.Palette, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Custom colour")
                }
                if (local != null) {
                    Box(Modifier.size(18.dp).background(BotColors.of(local), CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("$local on this phone", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                }
            }
        }
    }
    if (custom && botId != null) CustomColorSheet(local?.let { BotColors.of(it) } ?: BotColors.of(selected), onDismiss = { custom = false }) { pickLocal(it) }
}

@Composable
internal fun Swatch(color: Color, chosen: Boolean, label: String, size: Int, square: Boolean = false, onClick: () -> Unit) {
    val ring by animateDpAsState(if (chosen) 3.dp else 0.dp, motion.dp, label = "swatch")
    val shape = if (square) RoundedCornerShape(8.dp) else CircleShape
    Box(
        Modifier.size(size.dp).clip(shape).background(color)
            .border(ring, MaterialTheme.colorScheme.onSurface, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label; this.selected = chosen },
        contentAlignment = Alignment.Center,
    ) { if (chosen) Icon(Icons.Rounded.Check, null, Modifier.size((size * 0.5f).dp), tint = if (luminance(color) > 0.6f) Color.Black else Color.White) }
}

private fun luminance(c: Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

/** A hue and saturation wheel with a brightness slider and hex entry. */
@Composable
internal fun CustomColorSheet(start: Color, onDismiss: () -> Unit,
    preview: (@Composable (Color) -> Unit)? = null, onPick: (Color) -> Unit) {
    val initial = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(android.graphics.Color.rgb((start.red * 255).toInt(), (start.green * 255).toInt(), (start.blue * 255).toInt()), it) } }
    var hue by remember { mutableFloatStateOf(initial[0]) }
    var sat by remember { mutableFloatStateOf(initial[1]) }
    var value by remember { mutableFloatStateOf(initial[2]) }
    val color = hsv(hue, sat, value)
    var hex by remember { mutableStateOf(BotColors.hex(start)) }
    GlassSheet(onDismiss, tag = "colors.sheet") { sheet ->
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Custom colour", style = MaterialTheme.typography.titleLarge)
            if (preview != null) preview(color) else Text("Kept on this phone. The workspace keeps the nearest of its colours.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.size(240.dp).aspectRatio(1f).testTag("colors.wheel")) {
                fun pick(at: Offset, w: Float) {
                    val r = w / 2f
                    val dx = at.x - r
                    val dy = at.y - r
                    hue = ((Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()) + 360f) % 360f
                    sat = (hypot(dx, dy) / r).coerceIn(0f, 1f)
                    hex = BotColors.hex(hsv(hue, sat, value))
                }
                Canvas(
                    Modifier.matchParentSizeCompat()
                        .pointerInput(Unit) { detectTapGestures { pick(it, size.width.toFloat()) } }
                        .pointerInput(Unit) { detectDragGestures { change, _ -> pick(change.position, size.width.toFloat()) } },
                ) {
                    val r = min(size.width, size.height) / 2f
                    val hues = (0..12).map { hsv(it * 30f, 1f, value) }
                    drawCircle(Brush.sweepGradient(hues, center), r)
                    drawCircle(Brush.radialGradient(listOf(hsv(0f, 0f, value), Color.Transparent), center, r), r)
                    val a = Math.toRadians(hue.toDouble())
                    val at = Offset(center.x + (cos(a) * sat * r).toFloat(), center.y + (sin(a) * sat * r).toFloat())
                    drawCircle(Color.White, 13.dp.toPx(), at, style = Stroke(3.dp.toPx()))
                    drawCircle(color, 10.dp.toPx(), at)
                }
            }
            Text("Hue", style = MaterialTheme.typography.labelLarge)
            Slider(hue, { hue = it; hex = BotColors.hex(hsv(hue, sat, value)) },
                Modifier.semantics { contentDescription = "Hue" }, valueRange = 0f..359f)
            Text("Saturation", style = MaterialTheme.typography.labelLarge)
            Slider(sat, { sat = it; hex = BotColors.hex(hsv(hue, sat, value)) },
                Modifier.semantics { contentDescription = "Saturation" })
            Text("Brightness", style = MaterialTheme.typography.labelLarge)
            Slider(value, { value = it; hex = BotColors.hex(hsv(hue, sat, value)) }, Modifier.semantics { contentDescription = "Brightness" }.testTag("colors.value"))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(44.dp).background(color, CircleShape))
                OutlinedTextField(
                    hex, { text ->
                        hex = text.take(7)
                        parseHex(text)?.let { c ->
                            val out = FloatArray(3)
                            android.graphics.Color.colorToHSV(android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), out)
                            hue = out[0]; sat = out[1]; value = out[2]
                        }
                    },
                    label = { Text("Hex") }, singleLine = true, shape = RoundedCornerShape(16.dp),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    isError = parseHex(hex) == null, modifier = Modifier.width(160.dp).testTag("colors.hex"),
                )
            }
            Button(onClick = { onPick(color); sheet.close {} }, Modifier.fillMaxWidth().height(52.dp).testTag("colors.apply"), enabled = parseHex(hex) != null) { Text("Use this colour") }
        }
    }
}

private fun Modifier.matchParentSizeCompat(): Modifier = this.then(Modifier.fillMaxWidth().aspectRatio(1f))
