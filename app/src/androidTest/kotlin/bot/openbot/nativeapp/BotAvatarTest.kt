package bot.openbot.nativeapp

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.theme.LocalDusk
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BotAvatarTest {
    @get:Rule val compose = createComposeRule()

    @Test fun namedSlotShowsTexturedPlushInsteadOfSolidPixelPaths() {
        compose.setContent {
            CompositionLocalProvider(LocalDusk provides LocalDusk.current.copy(reducedMotion = true)) {
                BotAvatar("Scout", "kit", "blue", 56.dp)
            }
        }
        val pixels = compose.onNodeWithContentDescription("Scout")
            .assertWidthIsEqualTo(56.dp).assertHeightIsEqualTo(56.dp)
            .captureToImage().toPixelMap()
        // Sample the forehead inside the 66% art slot, away from edges and eyes.
        val shades = mutableSetOf<Float>()
        for (y in pixels.height / 4 until pixels.height / 3) {
            for (x in pixels.width * 2 / 5 until pixels.width * 3 / 5) {
                shades += pixels[x, y].green
            }
        }
        assertTrue("Expected fur shading", shades.size > 4)
    }
}
