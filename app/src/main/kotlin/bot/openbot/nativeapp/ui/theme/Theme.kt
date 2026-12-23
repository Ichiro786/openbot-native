package bot.openbot.nativeapp.ui.theme

import bot.openbot.nativeapp.data.Customization
import bot.openbot.nativeapp.data.Option
import android.app.Activity
import android.os.Build
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import bot.openbot.nativeapp.R
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.data.AppTheme
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.data.ThemeMode

@Immutable
data class OpenBotTokens(
    val theme: AppTheme,
    val home: Preset,
    val chat: Preset,
    val dark: Boolean,
    val black: Boolean,
    val userBubble: Color,
    val onUserBubble: Color,
    val botBubble: Color,
    val onBotBubble: Color,
    val glassTint: Color,
    val glassBorder: Color,
    val glassShadow: Color,
    val haptics: Boolean,
    val reducedMotion: Boolean,
    val hideTools: Boolean = false,
    val hideMessageFooter: Boolean = false,
    val proceduralFur: Boolean = false,
)

val LocalOpenBot = staticCompositionLocalOf {
    OpenBotTokens(AppTheme.Amoled, Preset.Amoled, Preset.Amoled, true, true, Color.DarkGray, Color.White, Color.Black, Color.White, Color.Black, Color.White, Color.Black, true, false)
}

/** The desktop's bot palette (src/lib/bot-colors), with its older names. */
object BotColors {
    private val palette = mapOf(
        "blue" to Color(0xFF286EF9), "purple" to Color(0xFF894EF0), "violet" to Color(0xFF894EF0),
        "pink" to Color(0xFFF12B93), "coral" to Color(0xFFF75E51), "orange" to Color(0xFFFB7C01),
        "tangerine" to Color(0xFFFB7C01), "yellow" to Color(0xFFE5A915), "sun" to Color(0xFFE5A915),
        "green" to Color(0xFF10A760), "emerald" to Color(0xFF10A760), "teal" to Color(0xFF26CB96),
        "mint" to Color(0xFF26CB96), "cyan" to Color(0xFF04A2ED), "sky" to Color(0xFF04A2ED),
        "red" to Color(0xFFEF3A3F), "brown" to Color(0xFFA8672F), "silver" to Color(0xFFA3AAB3),
        "chrome" to Color(0xFFB3BAC4),
    )
    /** The 13 colours the workspace stores for a bot (MAUS_COLOR_NAMES); every other colour is a phone-local tint. */
    val choices = listOf("blue", "purple", "pink", "coral", "orange", "yellow", "green", "teal", "cyan", "red", "brown", "silver", "chrome")

    /** The workspace colour nearest [color] by hue, saturation and value: what other devices show for a local tint. */
    fun nearest(color: Color): String {
        val target = FloatArray(3).also { android.graphics.Color.colorToHSV(color.toArgbInt(), it) }
        return choices.minBy { name ->
            val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(of(name).toArgbInt(), it) }
            val dh = kotlin.math.abs(hsv[0] - target[0]).let { minOf(it, 360f - it) } / 180f
            val grey = target[1] < 0.15f
            if (grey) kotlin.math.abs(hsv[1] - target[1]) * 2f + kotlin.math.abs(hsv[2] - target[2]) else dh * 2f + kotlin.math.abs(hsv[1] - target[1]) + kotlin.math.abs(hsv[2] - target[2]) * 0.5f
        }
    }

    private fun Color.toArgbInt(): Int = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

    fun hex(color: Color): String = "#%06X".format(color.toArgbInt() and 0xFFFFFF)

    fun of(name: String?): Color {
        val key = name?.lowercase() ?: return palette.getValue("blue")
        palette[key]?.let { return it }
        if (key.startsWith("#") && (key.length == 7 || key.length == 9)) runCatching { return Color(android.graphics.Color.parseColor(key)) }
        return palette.getValue("blue")
    }
}

private fun amoled(base: ColorScheme): ColorScheme = base.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = base.surfaceContainerLowest.takeIf { it != Color.Black } ?: Color(0xFF0B0B0C),
    surfaceContainer = base.surfaceContainerLow,
    surfaceContainerHigh = base.surfaceContainer,
    surfaceContainerHighest = base.surfaceContainerHigh,
)

private fun ink(base: ColorScheme, dark: Boolean): ColorScheme = if (!dark) base.copy(
    primary = Color(0xFF18181B), onPrimary = Color(0xFFFAFAFA),
    primaryContainer = Color(0xFFE4E4E8), onPrimaryContainer = Color(0xFF18181B),
    secondaryContainer = Color(0xFFEBEBEE), onSecondaryContainer = Color(0xFF18181B),
    background = Color(0xFFFBFBFC), surface = Color(0xFFFBFBFC), surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF6F6F8),
    surfaceContainer = Color(0xFFF1F1F3), surfaceContainerHigh = Color(0xFFEBEBEE), surfaceContainerHighest = Color(0xFFE4E4E8),
    onSurface = Color(0xFF151518), onBackground = Color(0xFF151518), onSurfaceVariant = Color(0xFF6B6B73),
    outline = Color(0xFF9A9AA3), outlineVariant = Color(0xFFE1E1E6),
) else base.copy(
    primary = Color(0xFFFAFAFA), onPrimary = Color(0xFF18181B),
    primaryContainer = Color(0xFF2A2A2E), onPrimaryContainer = Color(0xFFFAFAFA),
    secondaryContainer = Color(0xFF26262A), onSecondaryContainer = Color(0xFFF4F4F5),
    background = Color(0xFF0E0E10), surface = Color(0xFF0E0E10), surfaceBright = Color(0xFF2A2A2E),
    surfaceContainerLowest = Color(0xFF09090B), surfaceContainerLow = Color(0xFF141417),
    surfaceContainer = Color(0xFF18181B), surfaceContainerHigh = Color(0xFF1F1F23), surfaceContainerHighest = Color(0xFF27272B),
    onSurface = Color(0xFFF2F2F4), onBackground = Color(0xFFF2F2F4), onSurfaceVariant = Color(0xFFA1A1AA),
    outline = Color(0xFF6B6B73), outlineVariant = Color(0xFF2A2A2E),
)

@Composable
fun OpenBotTheme(appearance: Appearance, content: @Composable () -> Unit) =
    OpenBotTheme(appearance, Customization(), content)

internal val LocalCustom = staticCompositionLocalOf { Customization() }

@Composable
internal fun OpenBotTheme(appearance: Appearance, custom: Customization, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val skin = appearance.skin?.let(Skins::of)
    val dark = skin?.dark ?: when (appearance.mode) {
        ThemeMode.System -> systemDark
        ThemeMode.Light -> false
        ThemeMode.Dark, ThemeMode.Black -> true
    }
    val theme = appearance.theme
    val black = dark && skin == null && (appearance.mode == ThemeMode.Black || theme == AppTheme.Amoled && appearance.mode != ThemeMode.Dark)
    val dynamic = (appearance.materialYou || theme == AppTheme.System) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scheme = skin?.scheme ?: schemeFor(theme, dark, black, dynamic, context)

    val glassTint = when {
        skin != null -> scheme.surfaceContainer.copy(alpha = 0.72f)
        theme == AppTheme.Ink -> scheme.surface.copy(alpha = 0.78f)
        else -> (if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainer).copy(alpha = if (dark) 0.62f else 0.70f)
    }
    val bubbles = if (skin != null) Bubbles(skin.userBubble, skin.onUserBubble, scheme.surfaceContainer) else bubbles(appearance.chat, scheme, dark, black)
    val (user, onUser, bot) = when (custom[Option.Messages]) {
        "Mint" -> Bubbles(Color(0xFFADF5D9), Color.Black, bubbles.bot)
        "Lilac" -> Bubbles(Color(0xFFE0CAFF), Color.Black, bubbles.bot)
        "Peach" -> Bubbles(Color(0xFFFFD1B8), Color.Black, bubbles.bot)
        else -> bubbles
    }
    // Android's "Remove animations" (animator duration scale 0) counts as reduced motion too: the transforms, halos and
    // pulses the app draws itself then cut instead of running at zero length.
    val resolver = context.contentResolver
    val scale = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
    fun animationsOff() = android.provider.Settings.Global.getFloat(resolver, scale, 1f) == 0f
    val systemStill = androidx.compose.runtime.produceState(animationsOff(), resolver) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { value = animationsOff() }
        }
        resolver.registerContentObserver(android.provider.Settings.Global.getUriFor(scale), false, observer)
        value = animationsOff()
        awaitDispose { resolver.unregisterContentObserver(observer) }
    }.value
    val tokens = OpenBotTokens(
        theme, appearance.home, appearance.chat, dark, black, user, onUser, bot, scheme.onSurface,
        glassTint, scheme.onSurface.copy(alpha = if (dark) (if (theme == AppTheme.Ink) 0.12f else 0.10f) else (if (theme == AppTheme.Ink) 0.08f else 0.07f)),
        Color.Black.copy(alpha = if (dark) 0.8f else if (theme == AppTheme.Ink) 0.18f else 0.28f),
        appearance.haptics, appearance.reducedMotion || systemStill, appearance.hideTools, appearance.hideMessageFooter, appearance.proceduralFur,
    )

    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalCustom provides custom,
        LocalOpenBot provides tokens,
        LocalDensity provides Density(density.density, density.fontScale * appearance.textScale),
    ) {
        MaterialTheme(colorScheme = scheme, typography = OpenBotType.typography, shapes = OpenBotShapes, content = content)
    }
}

/** A theme's colours for a mode; [dynamic]: from the wallpaper, Android 12 and later. */
fun schemeFor(theme: AppTheme, dark: Boolean, black: Boolean, dynamic: Boolean, context: android.content.Context): ColorScheme {
    var scheme = when {
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        theme == AppTheme.Amoled -> if (dark) FallbackSchemes.warmDark else FallbackSchemes.warmLight
        theme == AppTheme.Ink -> if (dark) FallbackSchemes.inkDark else FallbackSchemes.inkLight
        else -> if (dark) FallbackSchemes.tonalDark else FallbackSchemes.tonalLight
    }
    if (theme == AppTheme.Ink) scheme = ink(scheme, dark)
    if (black) scheme = amoled(scheme)
    return scheme
}

data class Bubbles(val user: Color, val onUser: Color, val bot: Color)

/** Each conversation style's bubbles in the given colours; Tonal Expressive sets bot replies on the page instead. */
fun bubbles(chat: Preset, scheme: ColorScheme, dark: Boolean, black: Boolean): Bubbles = when (chat) {
    Preset.Ink -> Bubbles(
        if (dark) Color(0xFF2A2A2E) else Color(0xFF18181B), if (dark) Color(0xFFF4F4F5) else Color(0xFFFAFAFA),
        when { black -> Color(0xFF161618); dark -> Color(0xFF1F1F23); else -> Color(0xFFF0F0F2) },
    )
    Preset.Amoled -> {
        val (user, onUser) = if (dark) amoledUserBubble(scheme) else scheme.primary to scheme.onPrimary
        Bubbles(user, onUser, if (black) Color(0xFF141416) else scheme.surfaceContainerHigh)
    }
    Preset.Tonal -> Bubbles(scheme.primary, scheme.onPrimary, scheme.surfaceContainerHigh)
}

/** The person's bubble on dark AMOLED: the accent's container, unless a grey palette (Material You's monochrome) makes it near white. */
private fun amoledUserBubble(scheme: ColorScheme): Pair<Color, Color> =
    if (scheme.primaryContainer.luminance() > 0.45f) Color(0xFF2C2C31) to Color(0xFFF4F4F5)
    else scheme.primaryContainer to scheme.onPrimaryContainer

fun mix(top: Color, bottom: Color, amount: Float): Color = lerp(bottom, top, amount).copy(alpha = 1f).compositeOver(bottom)

val OpenBotShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

object OpenBotType {
    private fun flex(weight: Int, round: Float = 0f) = Font(
        R.font.google_sans_flex,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.Setting("ROND", round)),
    )

    val sans = FontFamily(flex(300), flex(400), flex(500), flex(600), flex(700), flex(800))
    val rounded = FontFamily(flex(400, 100f), flex(500, 100f), flex(600, 100f), flex(700, 100f))
    val mono = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal), Font(R.font.jetbrains_mono, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))))

    /** Every family and weight the app draws, for loading them ahead of first use (App.kt Warmup). */
    val weights: List<Pair<FontFamily, Int>> = listOf(300, 400, 500, 600, 700, 800).map { sans to it } +
        listOf(400, 500, 600, 700).map { rounded to it } + listOf(400, 500).map { mono to it }

    private fun style(size: Int, line: Int, weight: Int, family: FontFamily = sans, tracking: Float = 0f) =
        TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = tracking.sp)

    val typography = Typography(
        displayLarge = style(57, 64, 400, rounded),
        displayMedium = style(45, 52, 400, rounded),
        displaySmall = style(36, 44, 500, rounded),
        headlineLarge = style(32, 40, 600, rounded),
        headlineMedium = style(28, 36, 600, rounded),
        headlineSmall = style(24, 32, 600, rounded),
        titleLarge = style(22, 28, 600),
        titleMedium = style(16, 24, 600, tracking = 0.1f),
        titleSmall = style(14, 20, 600, tracking = 0.1f),
        bodyLarge = style(16, 24, 400),
        bodyMedium = style(14, 20, 400),
        bodySmall = style(12, 16, 400),
        labelLarge = style(14, 20, 600, tracking = 0.1f),
        labelMedium = style(12, 16, 600, tracking = 0.4f),
        labelSmall = style(11, 16, 600, tracking = 0.4f),
    )
}


/**
 * Phone-local bot tints: a colour picked beyond the workspace's 13 names is kept on this phone only (the workspace
 * stores the nearest name), and drawn wherever this phone shows the bot.
 */
object BotTints {
    private const val PREFS = "bot_tints"
    private val tints = androidx.compose.runtime.mutableStateMapOf<String, String>()
    private var prefs: android.content.SharedPreferences? = null

    fun load(context: android.content.Context) {
        val store = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        prefs = store
        store.all.forEach { (id, value) -> (value as? String)?.let { tints[id] = it } }
    }

    operator fun get(botId: String): String? = tints[botId]

    fun set(botId: String, hex: String?) {
        if (hex == null) tints.remove(botId) else tints[botId] = hex
        prefs?.edit()?.apply { if (hex == null) remove(botId) else putString(botId, hex) }?.apply()
    }
}

/** The colour this phone draws [Bot] in: its local tint when one is set, else the workspace colour. */
val bot.openbot.nativeapp.protocol.Bot.tint: String get() = BotTints[id] ?: color
