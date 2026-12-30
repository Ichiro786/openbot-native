package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import bot.openbot.nativeapp.ui.common.SettingsSkeleton
import kotlinx.coroutines.CancellationException

// Catalogue shape and ink, paired with the closest seed-compatible expression.
internal data class CharacterPreset(val shape: String, val eyes: String, val ink: String) {
    fun applyTo(avatar: AgentAvatar, exact: Boolean): AgentAvatar {
        val look = avatar.withFace(shape, eyes, flat = false).custom(ink)
        return if (exact) look else look.copy(color = null)
    }
}

internal val characters = mapOf(
    "Nexo" to CharacterPreset("squircle", "fier", "#e45206"),
    "Vita" to CharacterPreset("hexagone", "confus", "#22c377"),
    "Cloe" to CharacterPreset("triangle", "colere", "#df2986"),
    "Malu" to CharacterPreset("cercle", "curieux", "#9a55ef"),
    "Yoshi" to CharacterPreset("capsule", "heureux", "#e94741"),
    "Fred" to CharacterPreset("hexagone", "surpris", "#efb428"),
)

@Composable
internal fun AgentLook(avatar: AgentAvatar, exactColors: Boolean, showPreview: Boolean = true, select: (AgentAvatar) -> Unit) {
    var wheel by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    if (showPreview) AgentHero(avatar)
    LookCard("Characters") {
        val selected = characters.entries.firstOrNull { (_, preset) ->
            !avatar.flat && avatar.shape == preset.shape && avatar.expression == preset.eyes &&
                avatar.hex == preset.applyTo(avatar, exactColors).hex
        }?.key
        FaceOptions(characters.keys.toList(), selected, avatar, select, exactColors) {
            characters.getValue(it).applyTo(avatar, exactColors)
        }
    }
    LookCard("Shape") {
        FaceOptions(AgentAvatar.shapes, avatar.shape, avatar, select) { avatar.withFace(it, avatar.expression) }
    }
    LookCard("Eyes") {
        FaceOptions(AgentAvatar.expressions, avatar.expression, avatar, select) { avatar.withFace(avatar.shape, it) }
        Spacer(Modifier.height(12.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(false, true).forEachIndexed { index, flat ->
                SegmentedButton(
                    selected = avatar.flat == flat,
                    onClick = { select(avatar.withFace(avatar.shape, avatar.expression, flat)) },
                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                ) { Text(if (flat) "Flat" else "Fluffy") }
            }
        }
    }
    LookCard("Colour") {
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((name, hex) in AgentAvatar.swatches) {
                val hue = AgentAvatar.hues.entries.find { it.value == hex }?.key
                if (hue != null || exactColors) {
                    val selected = if (hue == null) avatar.color == hex else avatar.color == null && avatar.hue == hue
                    Swatch(BotColors.of(hex), selected, name, 52) {
                        // Tapping the chosen colour again returns to hidden automatic.
                        select(if (selected) avatar.copy(hue = null, color = null)
                            else if (hue == null) avatar.custom(hex) else avatar.copy(hue = hue, color = null))
                    }
                }
            }
            if (exactColors) {
                val custom = avatar.color != null && AgentAvatar.swatches.none { it.second == avatar.color }
                Box(
                    Modifier.size(52.dp).clip(CircleShape)
                        .background(Brush.sweepGradient(listOf(Color(0xFFE8483F), Color(0xFFF0B429), Color(0xFF3ECF8E), Color(0xFF3B93F0), Color(0xFF8B5CF6), Color(0xFFE8483F))))
                        .border(if (custom) 3.dp else 0.dp, scheme.onSurface, CircleShape)
                        .clickable(role = Role.Button) { wheel = true }
                        .semantics { contentDescription = "Custom colour"; selected = custom },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(scheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Add, null, tint = scheme.onSurface)
                    }
                }
            }
        }
        if (exactColors) {
            val base = BotColors.of(avatar.hue?.let(AgentAvatar.hues::get) ?: avatar.hex)
            val shades = listOf(0.25f, 0.50f, 0.70f).flatMap { fraction ->
                listOf(bot.openbot.nativeapp.ui.theme.mix(base, Color.Black, fraction),
                    bot.openbot.nativeapp.ui.theme.mix(base, Color.White, fraction))
            }
            Spacer(Modifier.height(16.dp))
            Text("Tonal palette", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                shades.forEachIndexed { index, shade ->
                    val hex = "#%06x".format(shade.toArgb() and 0xffffff)
                    Swatch(shade, avatar.color == hex, "Tone ${index + 1}", 48) { select(avatar.custom(hex)) }
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
            Text("This server supports preset hues only.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
    if (wheel) {
        fun hex(color: Color) = "#%06x".format(color.toArgb() and 0xffffff)
        CustomColorSheet(BotColors.of(avatar.hex), onDismiss = { wheel = false }, preview = { color ->
            BotAvatar("Colour preview", avatar.body, hex(color), 88.dp)
        }) { select(avatar.custom(hex(it))) }
    }
}

@Composable
internal fun AgentHero(avatar: AgentAvatar) {
    val scheme = MaterialTheme.colorScheme
    val tint = BotColors.of(avatar.hex)
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp))
            .background(Brush.verticalGradient(listOf(
                bot.openbot.nativeapp.ui.theme.mix(tint, scheme.surfaceContainerHigh, 0.45f),
                scheme.surfaceContainer)))
            .padding(vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        BotAvatar("${avatar.shape}, ${avatar.expression}, ${avatar.hex}", avatar.body, avatar.hex, 156.dp, identity = "editor")
    }
}

@Composable
internal fun LookCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun FaceOptions(options: List<String>, current: String?, avatar: AgentAvatar,
    select: (AgentAvatar) -> Unit, exactColors: Boolean = false, face: (String) -> AgentAvatar) {
    LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(end = 8.dp)) {
        items(options, key = { it }) { id ->
            val selected = id == current
            val option = remember(avatar, id, exactColors) { face(id) }
            Surface(
                modifier = Modifier.widthIn(min = 88.dp).selectable(selected, role = Role.RadioButton, onClick = { select(option) }),
                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(24.dp),
                border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    BotAvatar(id, option.body, option.hex, 62.dp, Modifier.clearAndSetSemantics {}, static = true)
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(id, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

internal val providerNames = mapOf(
    "codex" to "ChatGPT", "claude" to "Claude", "grok" to "Grok", "opencode" to "OpenCode",
    "antigravity" to "Gemini", "cursor" to "Cursor", "cline" to "Cline", "kimi" to "Kimi", "devin" to "Devin",
    "copilot" to "GitHub Copilot", "mistral" to "Mistral", "pi" to "Pi", "muse" to "Muse",
    "inception" to "Inception", "deepseek" to "DeepSeek", "openrouter" to "OpenRouter",
    "hermes" to "Hermes", "acp" to "Custom agent", "custom-endpoint" to "Custom provider",
)

@Composable
internal fun providerPicker(panel: Panel?, current: ModelChoice?, bots: List<bot.openbot.nativeapp.protocol.Bot>,
    select: (ModelChoice?) -> Unit): Boolean {
    val api = panel?.api
    val busy = panel?.busy == true
    val cached = remember(bots) {
        bots.mapNotNull { bot ->
            val model = bot.model ?: return@mapNotNull null
            val choice = ModelChoice(model.instanceId.orEmpty(), model.model.orEmpty())
            choice.takeIf { runCatching { it.validate() }.isSuccess }
        }.distinct().groupBy { it.provider }
    }
    var models by remember(api) { mutableStateOf<Map<String, List<ModelChoice>>?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(api, retry) {
        failed = false
        if (api == null) return@LaunchedEffect
        try {
            models = api.providerChoices()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    SectionLabel("Default provider")
    val providers = models ?: cached
    // Saved bot summaries omit the provider's default reasoning effort.
    if (models != null && current != null) {
        val live = providers.values.asSequence().flatten().find {
            it.provider == current.provider && it.model == current.model && it.account == current.account
        }
        if (live != null && live != current) SideEffect { select(live) }
    }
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
        models == null && providers.isNotEmpty() -> Text("Showing models from saved bots", style = MaterialTheme.typography.bodySmall)
        models == null && api != null -> SettingsSkeleton(1)
        current != null && providers.values.none { current in it } -> Text("That model is unavailable. Select another provider.")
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
    return current == null || models?.values?.any { current in it } == true
}
