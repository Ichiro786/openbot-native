package bot.openbot.nativeapp.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.*
import bot.openbot.nativeapp.ui.avatar.Mood
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.theme.LocalCustom
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import kotlinx.coroutines.launch

@Composable
internal fun CustomControls(settings: Settings, id: String) {
    val prefs = LocalCustom.current
    var expanded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save(change: (Customization) -> Customization) {
        scope.launch { failed = !saveSetting { settings.customize(id, change) } }
    }
    SettingRow("Fluffy faces & customization", if (expanded) "Collapse" else "For this account and server",
        onClick = { expanded = !expanded })
    if (!expanded) return
    if (failed) SettingRow("Couldn’t save changes", "Try again. Saved preferences are unchanged.")
    var seed by remember(prefs.seed) { mutableStateOf(prefs.seed) }
    var hex by remember(prefs.tint) { mutableStateOf(prefs.tint.orEmpty()) }
    val valid = hex.isEmpty() || hex.matches(Regex("#[a-fA-F0-9]{6}"))
    val preview = prefs.copy(seed = seed, tint = if (valid) hex.ifEmpty { null } else prefs.tint)
    Choices("Preview", Option.Tab.choices, prefs[Option.Tab]) { value ->
        save { it.copy(options = it.options + (Option.Tab to value)) }
    }
    CustomPreview(preview)
    SectionLabel("Fluffy face · Lilac plush")
    OutlinedTextField(seed, { seed = it.take(64) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        label = { Text("Search by seed") }, singleLine = true)
    OutlinedTextField(hex, { hex = it.take(7) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        label = { Text("Color override · #RRGGBB") }, isError = !valid, singleLine = true)
    SettingRow("Apply seed and color", "Color overrides hue, then seed. Clear overrides to see the seed.",
        onClick = if (valid) ({ save { it.copy(seed = seed, tint = hex.ifEmpty { null }) } }) else null)
    SettingRow("Shuffle seed", "Clear color and hue", onClick = {
        seed = java.util.UUID.randomUUID().toString().take(8)
        hex = ""
        save { it.copy(seed = seed, tint = null, hue = null) }
    })
    Choices("Hue", listOf("Seed") + (0..345 step 15).map { it.toString() }, prefs.hue?.toString() ?: "Seed") { hue ->
        save { it.copy(hue = hue.toIntOrNull()) }
    }
    Choices("Avatar size", (80..130 step 5).map { "$it%" }, "${prefs.size}%") { size ->
        save { it.copy(size = size.dropLast(1).toInt()) }
    }
    SectionLabel("Expressions · tap in order")
    SettingRow("First expression at rest", prefs.moods.joinToString(" → ").ifEmpty { "Automatic" })
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(expressions) { mood ->
            FilterChip(mood in prefs.moods, {
                save { it.copy(moods = if (mood in it.moods) it.moods - mood else it.moods + mood) }
            }, { Text(mood) })
        }
    }
    SettingRow("Reset face", "Restore the original tint, expression and size", onClick = {
        seed = ""
        hex = ""
        save { Customization(strength = it.strength, options = it.options - Option.Flat) }
    })
    for (option in Option.entries) {
        when (option) {
            Option.Tab -> continue
            Option.Messages -> SectionLabel("Messages")
            Option.Thinking -> SectionLabel("Behavior")
            Option.Springs -> SectionLabel("Motion · first five effects in preview only")
            else -> Unit
        }
        val label = option.label + if (option.available) "" else " · saved only"
        Choices(label, option.choices, prefs[option]) { value ->
            save { it.copy(options = it.options + (option to value)) }
        }
    }
    Choices("Wallpaper strength · saved only", (10..100 step 5).map { "$it%" }, "${prefs.strength}%") { value ->
        save { it.copy(strength = value.dropLast(1).toInt()) }
    }
}

@Composable
private fun Choices(label: String, values: List<String>, selected: String, change: (String) -> Unit) {
    Text(label, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp), style = MaterialTheme.typography.titleMedium)
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(values) { value -> FilterChip(selected == value, { change(value) }, { Text(value) }) }
    }
}

@Composable
private fun CustomPreview(prefs: Customization) {
    val theme = LocalOpenBot.current
    val scheme = MaterialTheme.colorScheme
    val pulse = remember { Animatable(0f) }
    fun enabled(key: Option) = prefs.animate(key, theme.reducedMotion)
    val active = listOf(Option.Springs, Option.Stretch, Option.Zoom, Option.Sweep).any(::enabled)
    LaunchedEffect(prefs, scheme.primary, active) {
        pulse.snapTo(if (active) 1f else 0f)
        if (active) pulse.animateTo(0f, spring(if (enabled(Option.Springs)) .55f else 1f, 280f))
    }
    val glass = enabled(Option.Glass)
    val zoom = enabled(Option.Zoom) || enabled(Option.Springs)
    val stretch = enabled(Option.Stretch)
    val sweep = enabled(Option.Sweep)
    Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().graphicsLayer {
        scaleX = 1f + pulse.value * (if (zoom) .06f else 0f)
        scaleY = scaleX - pulse.value * (if (stretch) .15f else 0f)
    }.background(if (glass) scheme.primary.copy(alpha = .12f) else scheme.surfaceContainer, MaterialTheme.shapes.extraLarge)
        .padding(24.dp), contentAlignment = Alignment.Center) {
        if (sweep) Box(Modifier.matchParentSize().graphicsLayer {
            translationX = (1f - pulse.value) * size.width
            alpha = pulse.value.coerceIn(0f,1f)
        }.background(scheme.primaryContainer, MaterialTheme.shapes.large))
        when (prefs[Option.Tab]) {
            "Messages" -> Text("Hello, OpenBot", Modifier.background(theme.userBubble, MaterialTheme.shapes.large).padding(16.dp), color = theme.onUserBubble)
            "Home" -> MiniHome(theme.home)
            else -> CompositionLocalProvider(LocalCustom provides prefs) {
                PixelSprite(null, scheme.primary, Modifier.size(80.dp), Mood.Idle)
            }
        }
    }
}
