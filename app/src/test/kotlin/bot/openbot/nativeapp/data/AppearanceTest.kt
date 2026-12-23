package bot.openbot.nativeapp.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Test

class AppearanceTest {
    @Test fun classicFurIsOptIn() {
        assertEquals(false, readAppearance(preferencesOf()).classicFur)
        for (enabled in listOf(true, false)) {
            val saved = preferencesOf(booleanPreferencesKey("appearance.classicFur") to enabled)
            assertEquals(enabled, readAppearance(saved).classicFur)
        }
    }

    @Test fun messageFooterIsShownUnlessHiddenInPreferences() {
        assertEquals(false, readAppearance(preferencesOf()).hideMessageFooter)
        val saved = preferencesOf(booleanPreferencesKey("appearance.hideMessageFooter") to true)
        assertEquals(true, readAppearance(saved).hideMessageFooter)
    }

    @Test
    fun freshInstallIsAmoledPixelOnTrueBlack() {
        val fresh = readAppearance(preferencesOf())
        assertEquals(AppTheme.Amoled, fresh.theme)
        assertEquals(Preset.Amoled, fresh.home)
        assertEquals(Preset.Amoled, fresh.chat)
        assertEquals(ThemeMode.Black, fresh.mode)
        assertEquals(true, fresh.materialYou)
        assertEquals(null, fresh.skin)
        assertEquals(1f, fresh.textScale)
    }

    @Test
    fun anEarlierSingleStyleCarriesIntoAllThree() {
        val before = readAppearance(preferencesOf(stringPreferencesKey("appearance.preset") to "Ink", stringPreferencesKey("appearance.mode") to "Light"))
        assertEquals(AppTheme.Ink, before.theme)
        assertEquals(Preset.Ink, before.home)
        assertEquals(Preset.Ink, before.chat)
        assertEquals(ThemeMode.Light, before.mode)
    }

    @Test
    fun eachChoiceOverridesOnlyItself() {
        val chosen = readAppearance(preferencesOf(
            stringPreferencesKey("appearance.preset") to "Ink",
            stringPreferencesKey("appearance.theme") to "System",
            stringPreferencesKey("appearance.chat") to "Tonal",
        ))
        assertEquals(AppTheme.System, chosen.theme)
        assertEquals(Preset.Ink, chosen.home)
        assertEquals(Preset.Tonal, chosen.chat)
    }

    @Test
    fun unknownValuesFallBack() {
        val odd = readAppearance(preferencesOf(stringPreferencesKey("appearance.theme") to "Neon", stringPreferencesKey("appearance.home") to "Tonal"))
        assertEquals(AppTheme.Amoled, odd.theme)
        assertEquals(Preset.Tonal, odd.home)
    }
}
