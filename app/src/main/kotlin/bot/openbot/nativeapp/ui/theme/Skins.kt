package bot.openbot.nativeapp.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

class Skin(val id: String, val name: String, val dark: Boolean, val scheme: ColorScheme, val userBubble: Color, val onUserBubble: Color)

/** The desktop skins (src/lib/skins.ts, src/styles.css): ground, raised, card, hairline, ink and accent as each one paints them. */
object Skins {
    private fun c(hex: Long) = Color(hex)

    private fun skin(id: String, name: String, dark: Boolean, app: Long, raised: Long, card: Long, hairline: Long, ink: Long, inkSecondary: Long, accent: Long, accentInk: Long, bubble: Long, bubbleInk: Long): Skin {
        val base = if (dark) darkColorScheme() else lightColorScheme()
        val scheme = base.copy(
            primary = c(accent), onPrimary = c(accentInk),
            primaryContainer = mix(c(accent), c(card), 0.22f), onPrimaryContainer = c(ink),
            secondary = c(inkSecondary), onSecondary = c(app),
            secondaryContainer = c(raised), onSecondaryContainer = c(ink),
            tertiary = c(accent), onTertiary = c(accentInk),
            tertiaryContainer = mix(c(accent), c(card), 0.15f), onTertiaryContainer = c(ink),
            background = c(app), onBackground = c(ink),
            surface = c(app), onSurface = c(ink), surfaceVariant = c(raised), onSurfaceVariant = c(inkSecondary),
            surfaceDim = c(app), surfaceBright = c(raised),
            surfaceContainerLowest = c(app), surfaceContainerLow = mix(c(card), c(app), 0.5f),
            surfaceContainer = c(card), surfaceContainerHigh = c(raised), surfaceContainerHighest = mix(c(ink), c(raised), 0.06f),
            outline = mix(c(ink), c(app), 0.4f), outlineVariant = c(hairline),
            inversePrimary = c(accent), inverseSurface = c(ink), inverseOnSurface = c(app),
        )
        return Skin(id, name, dark, scheme, c(bubble), c(bubbleInk))
    }

    val all: List<Skin> = listOf(
        skin("midnight", "Midnight", true, 0xFF121212, 0xFF202020, 0xFF1F1F1F, 0xFF383838, 0xFFF5F5F5, 0xFFADADAD, 0xFF1084FE, 0xFFFFFFFF, 0xFF5A5A5A, 0xFFF5F5F5),
        skin("atelier", "Atelier", false, 0xFFF5F1EB, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFC8BDA8, 0xFF1A1A18, 0xFF6B6559, 0xFFA05F25, 0xFFFFFFFF, 0xFFF2E9DC, 0xFF1A1A18),
        skin("foundry", "Foundry", true, 0xFF100E0B, 0xFF262019, 0xFF1E1A14, 0xFF3D3529, 0xFFF4EFE4, 0xFFB0A696, 0xFFD99A3E, 0xFF1C150C, 0xFF2A2318, 0xFFF4EFE4),
        skin("lagoon", "Lagoon", false, 0xFFDFECEB, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFAEBFBD, 0xFF14201F, 0xFF4D5C5B, 0xFF11736D, 0xFFFFFFFF, 0xFFCFE4E1, 0xFF14201F),
        skin("graphite", "Graphite", true, 0xFF111214, 0xFF2A2D32, 0xFF22252A, 0xFF3B4048, 0xFFF2F4F7, 0xFFB3B8C2, 0xFF4F75A2, 0xFFFFFFFF, 0xFF30343A, 0xFFF2F4F7),
        skin("linen", "Linen", false, 0xFFECEFF3, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFB4BBC5, 0xFF1D2229, 0xFF59616C, 0xFF355F8A, 0xFFFFFFFF, 0xFFE1E6ED, 0xFF1D2229),
        skin("twilight", "Twilight", true, 0xFF121014, 0xFF2B2630, 0xFF231F27, 0xFF403847, 0xFFF4EFF6, 0xFFB9AFBD, 0xFF765683, 0xFFFFFFFF, 0xFF332B38, 0xFFF4EFF6),
        skin("daylight", "Daylight", false, 0xFFFDFDFD, 0xFFE4E4E4, 0xFFEFEFEF, 0xFFC7C7C7, 0xFF1C1C1C, 0xFF5F5F5F, 0xFF126FD4, 0xFFFFFFFF, 0xFF1C1C1C, 0xFFFCFCFC),
        skin("meadow", "Meadow", false, 0xFFFFFFFF, 0xFFE9EEEA, 0xFFF1F5F2, 0xFFC9D3CC, 0xFF0F1A13, 0xFF3E4A42, 0xFF1A7A48, 0xFFFFFFFF, 0xFFE1E9E3, 0xFF0F1A13),
        skin("pop", "Pop", false, 0xFFFDF5EA, 0xFFEFE3D1, 0xFFFFFFFF, 0xFF1B1613, 0xFF1B1613, 0xFF3A322D, 0xFF7F52F0, 0xFFFFFFFF, 0xFF1B1613, 0xFFFFFFFF),
        skin("grok", "Grok", false, 0xFFFDFDFD, 0xFFE4E4E4, 0xFFEFEFEF, 0xFFC7C7C7, 0xFF1C1C1C, 0xFF5F5F5F, 0xFF126FD4, 0xFFFFFFFF, 0xFF1C1C1C, 0xFFFCFCFC),
        skin("grok-dark", "Grok Dark", true, 0xFF121212, 0xFF202020, 0xFF1F1F1F, 0xFF3A3A3A, 0xFFF5F5F5, 0xFFADADAD, 0xFF116DD2, 0xFFFFFFFF, 0xFF3B3B3B, 0xFFF5F5F5),
        skin("halloween", "Halloween", true, 0xFF110D16, 0xFF262030, 0xFF201A29, 0xFF3B3048, 0xFFF8EFE2, 0xFFC2B3CC, 0xFFFF7F1F, 0xFF1D0E02, 0xFF3D2818, 0xFFFFF1E2),
    )

    fun of(id: String): Skin? = all.firstOrNull { it.id == id }
}
