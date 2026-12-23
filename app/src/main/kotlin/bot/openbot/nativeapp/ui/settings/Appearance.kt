package bot.openbot.nativeapp.ui.settings

import androidx.compose.runtime.mutableStateOf
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.AppTheme
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.data.ThemeMode
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.Skin
import bot.openbot.nativeapp.ui.theme.Skins
import bot.openbot.nativeapp.ui.theme.bubbles
import bot.openbot.nativeapp.ui.theme.mix
import bot.openbot.nativeapp.ui.theme.schemeFor
import kotlinx.coroutines.launch

/** Theme, home style and conversation style are three choices, each saved alone; the preview at the top is the app itself. */
@Composable
fun AppearanceScreen(model: AppModel, onBack: () -> Unit) {
    val appearance by model.appearance.collectAsStateWithLifecycle()
    val a = appearance ?: return Loading(Modifier.fillMaxSize())
    val scope = rememberCoroutineScope()
    val s = model.settings
    var failed by remember { mutableStateOf(false) }
    fun save(write: suspend () -> Unit) {
        scope.launch { failed = !bot.openbot.nativeapp.data.saveSetting(write) }
    }
    val workspace by model.workspace.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("appearance")) {
        GlassTopBar("Appearance", onBack)
        if (failed) SettingRow("Couldn’t save", "Your previous settings are still in use. Try again.")
        LivePreview()
        workspace?.takeIf { it.isOpenBot }?.let { ws ->
            androidx.compose.runtime.key(ws) { CustomControls(s, ws.saved.place.id) }
        }

        SectionLabel("App theme")
        Hint("The app's colours. System follows your wallpaper and the phone's own palette.")
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTheme.entries.forEach { theme ->
                ChoiceCard(theme.label, a.theme == theme, "theme.${theme.name}", Modifier.weight(1f), ratio = 0.7f, onClick = { save { s.setTheme(theme) } }) {
                    ThemeSwatch(theme, a.mode, a.materialYou)
                }
            }
        }

        SectionLabel("Home screen")
        Hint("How your bots and chats are laid out.")
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Preset.entries.forEach { style ->
                ChoiceCard(style.label, a.home == style, "homestyle.${style.name}", Modifier.weight(1f), ratio = 0.62f, onClick = { save { s.setHome(style) } }) {
                    MiniHome(style)
                }
            }
        }

        SectionLabel("Conversations")
        Hint("How messages look inside a chat.")
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Preset.entries.forEach { style ->
                ChoiceCard(style.label, a.chat == style, "chatstyle.${style.name}", Modifier.weight(1f), ratio = 0.62f, onClick = { save { s.setChat(style) } }) {
                    MiniChat(style)
                }
            }
        }

        SectionLabel("Colours")
        Hint("Every theme and style works in each of these. Black uses true #000 surfaces, for OLED screens.")
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                ModeCard(mode, a.mode == mode, Modifier.weight(1f)) { save { s.setMode(mode) } }
            }
        }
        if (Build.VERSION.SDK_INT >= 31 && a.theme != AppTheme.System) {
            SettingRow("Material You", if (a.skin != null) "A skin is chosen, so its colours win" else "Colours from your wallpaper", trailing = {
                Switch(a.materialYou, { v -> save { s.setMaterialYou(v) } })
            })
        }
        SectionLabel("Skin")
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item { SkinChip("None", null, a.skin == null) { save { s.setSkin(null) } } }
            items(Skins.all, key = { it.id }) { skin -> SkinChip(skin.name, skin, a.skin == skin.id) { save { s.setSkin(skin.id) } } }
        }
        SectionLabel("Text size")
        var scale by remember(a.textScale) { mutableFloatStateOf(a.textScale) }
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("A", style = MaterialTheme.typography.bodySmall)
            Slider(scale, { scale = it }, Modifier.weight(1f).padding(horizontal = 12.dp), valueRange = 0.85f..1.3f, steps = 8, onValueChangeFinished = { save { s.setTextScale(scale) } })
            Text("A", style = MaterialTheme.typography.titleLarge)
        }
        Text("The quick reply reads like this.", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 24.dp))
        SectionLabel("Feel")
        SettingRow("Haptics", "A light tap on sends and choices", trailing = { Switch(a.haptics, { v -> save { s.setHaptics(v) } }) })
        SettingRow("Experimental procedural fur", "Draws denser strands for every bot on this phone. Still being tuned. Off uses the classic plush coat.", trailing = { Switch(a.proceduralFur, { v -> save { s.setProceduralFur(v) } }, Modifier.testTag("appearance.proceduralFur")) })
        SettingRow("Reduce motion", "Shorter transitions and still indicators", trailing = { Switch(a.reducedMotion, { v -> save { s.setReducedMotion(v) } }) })
        SettingRow("Clean mode", "Hide tool steps between messages", trailing = { Switch(a.hideTools, { v -> save { s.setHideTools(v) } }, Modifier.testTag("appearance.cleanMode")) })
        SettingRow("Hide message footer", "Hide message details and reply actions", trailing = { Switch(a.hideMessageFooter, { v -> save { s.setHideMessageFooter(v) } }, Modifier.testTag("appearance.hideMessageFooter")) })
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp))
}

/** Home and chat as they look now, side by side, in the live theme; each half fades to a newly chosen style. */
@Composable
private fun LivePreview() {
    val theme = LocalOpenBot.current
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).clip(RoundedCornerShape(32.dp))
            .background(scheme.surfaceContainer).padding(14.dp).testTag("appearance.preview"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        listOf(true, false).forEach { home ->
            Box(Modifier.weight(1f).aspectRatio(0.56f).clip(RoundedCornerShape(24.dp)).border(1.dp, scheme.outlineVariant, RoundedCornerShape(24.dp))) {
                if (home) Crossfade(theme.home, animationSpec = tween(if (theme.reducedMotion) 0 else 320), label = "home") { MiniHome(it) }
                else Crossfade(theme.chat, animationSpec = tween(if (theme.reducedMotion) 0 else 320), label = "chat") { MiniChat(it) }
            }
        }
    }
}

@Composable
private fun ChoiceCard(label: String, selected: Boolean, tag: String, modifier: Modifier, ratio: Float, onClick: () -> Unit, preview: @Composable BoxScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptic = rememberHaptic()
    val still = LocalOpenBot.current.reducedMotion
    val ring by animateDpAsState(if (selected) 3.dp else 1.dp, spring(stiffness = Spring.StiffnessMedium), label = "ring")
    val ringColor by animateColorAsState(if (selected) scheme.primary else scheme.outlineVariant, tween(220), label = "ringColor")
    val bounce by animateFloatAsState(if (selected) 1f else 0.96f, if (still) tween(0) else spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow), label = "bounce")
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.graphicsLayer { scaleX = bounce; scaleY = bounce }
            .clip(RoundedCornerShape(22.dp))
            .selectable(selected, role = Role.RadioButton) { haptic(Haptic.TAP); onClick() }
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(ratio).border(ring, ringColor, shape).padding(ring).clip(shape)) {
            preview()
            androidx.compose.animation.AnimatedVisibility(selected, Modifier.align(Alignment.BottomEnd).padding(6.dp), enter = scaleIn(spring(dampingRatio = 0.5f)) + fadeIn(), exit = scaleOut() + fadeOut()) {
                Box(Modifier.size(22.dp).background(scheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(15.dp), tint = scheme.onPrimary)
                }
            }
        }
        BasicText(
            label, Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 8.dp), maxLines = 2,
            style = MaterialTheme.typography.labelLarge.copy(color = scheme.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 14.sp),
        )
    }
}

/** A theme's own colours in the chosen mode: ground, a raised row, the accent and a bubble pair. */
@Composable
private fun ThemeSwatch(theme: AppTheme, mode: ThemeMode, materialYou: Boolean) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dark = when (mode) { ThemeMode.System -> systemDark; ThemeMode.Light -> false; else -> true }
    val black = dark && (mode == ThemeMode.Black || theme == AppTheme.Amoled && mode != ThemeMode.Dark)
    val scheme = remember(theme, dark, black, materialYou) { schemeFor(theme, dark, black, materialYou || theme == AppTheme.System, context) }
    val pair = bubbles(theme.family, scheme, dark, black)
    Column(Modifier.fillMaxSize().background(scheme.background).padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(scheme.primary, scheme.secondary, scheme.tertiary).forEach { Box(Modifier.size(12.dp).background(it, CircleShape)) }
        }
        Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(scheme.surfaceContainerHigh))
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth(0.7f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(if (theme.family == Preset.Tonal) scheme.onSurface.copy(alpha = 0.2f) else pair.bot))
        Box(Modifier.align(Alignment.End).fillMaxWidth(0.55f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(pair.user))
    }
}

private fun line(color: Color, fraction: Float, height: Dp = 6.dp) = Modifier.fillMaxWidth(fraction).height(height).clip(CircleShape).background(color)

/** A home screen in the live theme, drawn small: Pixel's big carousel, Tonal's grouped shapes, Ink's bare rows. */
@Composable
internal fun MiniHome(style: Preset) {
    val scheme = MaterialTheme.colorScheme
    val tints = listOf(BotColors.of("blue"), BotColors.of("pink"), BotColors.of("green"), BotColors.of("orange"))
    val text = scheme.onSurface
    Column(Modifier.fillMaxSize().background(scheme.background).padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(scheme.surfaceContainerHighest, CircleShape))
            Spacer(Modifier.weight(1f))
            Box(Modifier.width(if (style == Preset.Amoled) 22.dp else 10.dp).height(10.dp).background(if (style == Preset.Ink) scheme.surfaceContainerHighest else scheme.primaryContainer, CircleShape))
        }
        when (style) {
            Preset.Amoled -> {
                Box(line(text, 0.6f, 8.dp))
                Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.weight(2.2f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(mix(tints[0], scheme.background, 0.45f)))
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(mix(tints[1], scheme.background, 0.45f)))
                    Box(Modifier.weight(0.4f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(mix(tints[2], scheme.background, 0.45f)))
                }
                repeat(3) { i -> MiniRow(tints[i + 1], scheme.surface, text, round = true) }
            }
            Preset.Tonal -> {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    tints.take(3).forEachIndexed { i, tint ->
                        Box(Modifier.size(20.dp).clip(if (i == 1) RoundedCornerShape(6.dp) else CircleShape).background(mix(tint, scheme.surfaceContainerHigh, 0.5f)))
                    }
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(4) { i -> MiniRow(tints[i], scheme.surfaceContainerHigh, text, round = false) }
                }
            }
            Preset.Ink -> {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { tints.take(3).forEach { Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(it)) } }
                repeat(4) { i ->
                    MiniRow(tints[i], scheme.background, text, round = false)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant))
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(scheme.surfaceContainerHigh))
            }
        }
    }
}

@Composable
private fun MiniRow(tint: Color, ground: Color, text: Color, round: Boolean) {
    Row(Modifier.fillMaxWidth().background(ground).padding(horizontal = 3.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(if (round) CircleShape else RoundedCornerShape(3.dp)).background(tint))
        Spacer(Modifier.width(5.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(line(text.copy(alpha = 0.75f), 0.55f, 4.dp))
            Box(line(text.copy(alpha = 0.3f), 0.85f, 3.dp))
        }
    }
}

/** A conversation in the live theme, drawn small, with that style's own bubbles. */
@Composable
private fun MiniChat(style: Preset) {
    val scheme = MaterialTheme.colorScheme
    val theme = LocalOpenBot.current
    val pair = bubbles(style, scheme, theme.dark, theme.black)
    val text = scheme.onSurface
    Column(Modifier.fillMaxSize().background(scheme.background).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = if (style == Preset.Amoled) 10.dp else 0.dp, bottomEnd = if (style == Preset.Amoled) 10.dp else 0.dp))
                .background(if (style == Preset.Tonal) scheme.surfaceContainerLow else if (style == Preset.Amoled) scheme.surfaceContainerHigh else scheme.background)
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(12.dp).background(BotColors.of("blue"), CircleShape))
            Spacer(Modifier.width(4.dp))
            Box(line(text.copy(alpha = 0.7f), 0.5f, 5.dp))
        }
        Spacer(Modifier.weight(1f))
        BotMini(style, pair.bot, text, 0.78f)
        Box(Modifier.align(Alignment.End).fillMaxWidth(0.6f).clip(RoundedCornerShape(8.dp, 8.dp, 2.dp, 8.dp)).background(pair.user).padding(5.dp)) {
            Box(line(pair.onUser.copy(alpha = 0.7f), 0.8f, 4.dp))
        }
        BotMini(style, pair.bot, text, 0.9f)
        Box(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(scheme.surfaceContainerHigh))
    }
}

@Composable
private fun BotMini(style: Preset, ground: Color, text: Color, width: Float) {
    val flat = style == Preset.Tonal
    Column(
        Modifier.fillMaxWidth(width).clip(RoundedCornerShape(8.dp, 8.dp, 8.dp, 2.dp)).background(if (flat) Color.Transparent else ground).padding(if (flat) 1.dp else 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(line(text.copy(alpha = 0.55f), 1f, 4.dp))
        Box(line(text.copy(alpha = 0.55f), 0.7f, 4.dp))
    }
}

@Composable
private fun ModeCard(mode: ThemeMode, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val light = MiniPhone(Color(0xFFEEF0F6), Color.White, Color(0xFF3A3B40))
    val dark = MiniPhone(Color(0xFF1E1F23), Color(0xFF0F1013), Color(0xFFC4C6CC))
    val black = MiniPhone(Color.Black, Color(0xFF1B1C20), Color(0xFFC4C6CC))
    ChoiceCard(mode.label, selected, "mode.${mode.name}", modifier, ratio = 0.56f, onClick = onClick) {
        when (mode) {
            ThemeMode.Light -> MiniScreen(light)
            ThemeMode.Dark -> MiniScreen(dark)
            ThemeMode.Black -> MiniScreen(black)
            ThemeMode.System -> {
                MiniScreen(dark)
                Box(Modifier.fillMaxSize().clip(Diagonal)) { MiniScreen(light) }
            }
        }
    }
}

private data class MiniPhone(val ground: Color, val row: Color, val bar: Color)

private val Diagonal = GenericShape { size, _ ->
    moveTo(0f, 0f); lineTo(size.width * 0.78f, 0f); lineTo(size.width * 0.22f, size.height); lineTo(0f, size.height); close()
}

@Composable
private fun MiniScreen(phone: MiniPhone) {
    val sprites = listOf(BotColors.of("blue"), BotColors.of("pink"), BotColors.of("green"))
    Column(Modifier.fillMaxSize().background(phone.ground).padding(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth(0.42f).height(6.dp).clip(CircleShape).background(phone.bar))
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            sprites.forEach { tint -> Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(5.dp)).background(mix(tint, phone.ground, 0.3f))) }
        }
        repeat(3) { Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(5.dp)).background(phone.row)) }
    }
}

@Composable
private fun SkinChip(name: String, skin: Skin?, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val ring by animateDpAsState(if (selected) 3.dp else 1.dp, label = "skin")
    Column(
        Modifier.width(84.dp).clip(RoundedCornerShape(18.dp))
            .border(ring, if (selected) scheme.primary else scheme.outlineVariant, RoundedCornerShape(18.dp))
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.clip(CircleShape)) {
            val colors = skin?.let { listOf(it.scheme.background, it.scheme.surfaceContainerHigh, it.scheme.primary) } ?: listOf(scheme.background, scheme.surfaceContainerHigh, scheme.primary)
            colors.forEach { Box(Modifier.size(18.dp, 36.dp).background(it)) }
        }
        Spacer(Modifier.height(6.dp))
        Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
