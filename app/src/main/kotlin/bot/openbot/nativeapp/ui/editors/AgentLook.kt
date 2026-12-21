package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.AgentAvatar
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.profile.CustomColorSheet
import bot.openbot.nativeapp.ui.profile.Swatch
import bot.openbot.nativeapp.ui.theme.BotColors
import io.github.ichiro786.openbotnative.data.openbot.ModelChoice
import kotlinx.coroutines.CancellationException

@Composable
internal fun AgentLook(avatar: AgentAvatar, exactColors: Boolean, showPreview: Boolean = true, select: (AgentAvatar) -> Unit) {
    var wheel by remember { mutableStateOf(false) }
    if (showPreview) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BotAvatar("${avatar.shape}, ${avatar.expression}, ${avatar.hex}", avatar.body, avatar.hex, 112.dp)
    }
    SectionLabel("Look")
    FaceOptions("Shape", AgentAvatar.shapes, avatar.shape, avatar, select) { avatar.withFace(it, avatar.expression) }
    FaceOptions("Eyes", AgentAvatar.expressions, avatar.expression, avatar, select) { avatar.withFace(avatar.shape, it) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (flat in listOf(false, true)) {
            FilterChip(avatar.flat == flat, { select(avatar.withFace(avatar.shape, avatar.expression, flat)) },
                label = { Text(if (flat) "Flat" else "Fluffy") })
        }
    }
    SectionLabel("Colour")
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((name, hex) in AgentAvatar.swatches) {
            val hue = AgentAvatar.hues.entries.find { it.value == hex }?.key
            if (hue != null || exactColors) {
                val selected = if (hue == null) avatar.color == hex else avatar.color == null && avatar.hue == hue
                Swatch(BotColors.of(hex), selected, name, 48) {
                    select(if (hue == null) avatar.custom(hex) else avatar.copy(hue = hue, color = null))
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(avatar.hue == null && avatar.color == null, { select(avatar.copy(hue = null, color = null)) },
            label = { Text("Automatic") })
        if (exactColors) OutlinedButton(onClick = { wheel = true }) { Text("Custom colour") }
    }
    if (exactColors) {
        val base = BotColors.of(avatar.hue?.let(AgentAvatar.hues::get) ?: avatar.hex)
        val shades = listOf(0.25f, 0.50f, 0.70f).flatMap { fraction ->
            listOf(bot.openbot.nativeapp.ui.theme.mix(base, androidx.compose.ui.graphics.Color.Black, fraction),
                bot.openbot.nativeapp.ui.theme.mix(base, androidx.compose.ui.graphics.Color.White, fraction))
        }
        Text("Tonal palette", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            shades.forEachIndexed { index, shade ->
                val hex = "#%06x".format(shade.toArgb() and 0xffffff)
                Swatch(shade, avatar.color == hex, "Tone ${index + 1}", 40) { select(avatar.custom(hex)) }
            }
        }
    }
    if (!exactColors) Text("This server supports preset hues only.")
    if (wheel) {
        fun hex(color: androidx.compose.ui.graphics.Color) = "#%06x".format(color.toArgb() and 0xffffff)
        CustomColorSheet(BotColors.of(avatar.hex), onDismiss = { wheel = false }, preview = { color ->
            BotAvatar("Colour preview", avatar.body, hex(color), 88.dp)
        }) { select(avatar.custom(hex(it))) }
    }
}

@Composable
private fun FaceOptions(title: String, options: List<String>, current: String, avatar: AgentAvatar,
    select: (AgentAvatar) -> Unit, face: (String) -> AgentAvatar) {
    SectionLabel(title)
    LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options, key = { it }) { id ->
            val selected = id == current
            val option = remember(avatar.seed, id) { face(id) }.copy(color = avatar.color, hue = avatar.hue)
            Surface(
                modifier = Modifier.selectable(selected, role = Role.RadioButton, onClick = { select(option) }),
                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.large,
            ) {
                Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    BotAvatar(id, option.body, option.hex, 60.dp, Modifier.clearAndSetSemantics {})
                    Text(id, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private val providerNames = mapOf(
    "codex" to "ChatGPT", "claude" to "Claude", "grok" to "Grok", "opencode" to "OpenCode",
    "antigravity" to "Gemini", "cursor" to "Cursor", "cline" to "Cline", "kimi" to "Kimi", "devin" to "Devin",
    "copilot" to "GitHub Copilot", "mistral" to "Mistral", "pi" to "Pi", "muse" to "Muse",
    "inception" to "Inception", "deepseek" to "DeepSeek", "openrouter" to "OpenRouter",
    "hermes" to "Hermes", "acp" to "Custom agent", "custom-endpoint" to "Custom provider",
)

@Composable
internal fun Panel.providerPicker(current: ModelChoice?, select: (ModelChoice?) -> Unit) {
    var models by remember { mutableStateOf<Map<String, List<ModelChoice>>?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(api, retry) {
        failed = false
        try {
            models = api.providerChoices()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    SectionLabel("Default provider")
    val providers = models.orEmpty()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(current == null, { select(null) }, label = { Text("Server default") }, enabled = !busy)
        for ((id, choices) in providers) {
            FilterChip(current in choices, { if (current !in choices) select(choices.first()) }, enabled = !busy,
                label = { Text(providerNames[id] ?: id) })
        }
    }
    when {
        failed || models?.isEmpty() == true -> {
            Text(if (failed) "Could not load providers. Check the server connection."
                else "No models available. Configure a provider on the server or use its default.")
            TextButton(onClick = { models = null; retry++ }) { Text("Retry providers") }
        }
        models == null -> LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "Loading providers" })
        current != null -> {
            SectionLabel("Model")
            var expanded by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { expanded = true }, enabled = !busy) { Text(current.label()) }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    for (choice in providers.values.firstOrNull { current in it }.orEmpty()) {
                        DropdownMenuItem(text = { Text(choice.label()) }, onClick = {
                            select(choice)
                            expanded = false
                        })
                    }
                }
            }
        }
    }
}
