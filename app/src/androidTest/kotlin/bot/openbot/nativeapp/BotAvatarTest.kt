package bot.openbot.nativeapp

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import bot.openbot.nativeapp.data.AgentAvatar
import bot.openbot.nativeapp.ui.avatar.Avatars
import bot.openbot.nativeapp.ui.avatar.Bloub
import bot.openbot.nativeapp.ui.avatar.BloubState
import bot.openbot.nativeapp.ui.avatar.sample
import androidx.compose.ui.graphics.Color
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.avatar.Felt
import bot.openbot.nativeapp.ui.avatar.FeltSide
import bot.openbot.nativeapp.ui.avatar.feltBounds
import bot.openbot.nativeapp.ui.avatar.furKey
import bot.openbot.nativeapp.ui.avatar.generateFur
import bot.openbot.nativeapp.ui.profile.hsv
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BotAvatarTest {
    @get:Rule val compose = createComposeRule()

    @Test fun namedSlotShowsTexturedPlushInsteadOfSolidPixelPaths() {
        compose.setContent {
            CompositionLocalProvider(LocalOpenBot provides LocalOpenBot.current.copy(reducedMotion = true)) {
                BotAvatar("Scout", "kit", "blue", 56.dp)
            }
        }
        val slot = compose.onNodeWithContentDescription("Scout")
            .assertWidthIsEqualTo(56.dp).assertHeightIsEqualTo(56.dp)
        // A cold cache draws the base path while the worker adds strands.
        compose.waitUntil(timeoutMillis = 5_000) {
            val pixels = slot.captureToImage().toPixelMap()
            val shades = mutableSetOf<Float>()
            for (y in pixels.height / 4 until pixels.height / 3) {
                for (x in pixels.width * 2 / 5 until pixels.width * 3 / 5) {
                    shades += pixels[x, y].green
                }
            }
            shades.size > 4
        }
    }

    @Test fun bothCoatsTrackTheSameEyesAcrossAllStates() {
        val res = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val body = AgentAvatar("test").withFace("cercle", "attentif").body
        val art = Bloub.load(res, body, Color.Red)
        val fur = art.render(art.key(160, procedural = true))
        val felt = art.render(art.key(160))
        assertTrue(!checkNotNull(fur).sameAs(checkNotNull(felt)))
        val frame = android.graphics.Bitmap.createBitmap(160, 160, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(frame)
        for (state in BloubState.entries) {
            val pose = state.sample(.4f)
            fun eyes(image: android.graphics.Bitmap): List<Int> {
                fun green(tint: Color): IntArray {
                    frame.eraseColor(0)
                    art.draw(canvas, 160f, image, pose, tint, 1f, 80f)
                    val pixels = IntArray(160 * 160)
                    frame.getPixels(pixels, 0, 160, 0, 0, 160, 160)
                    return IntArray(pixels.size) { android.graphics.Color.green(pixels[it]) }
                }
                val base = green(Color.Black)
                val lit = green(Color.Green)
                return base.indices.filter { lit[it] - base[it] > 60 }
            }
            val expected = eyes(fur)
            assertTrue(state.name, expected.isNotEmpty())
            assertEquals(state.name, expected, eyes(felt))
        }
    }

    @Test fun regeneratingAnEvictedBodyReproducesItsPixels() {
        val side = FeltSide
        fun far(i: Int) = kotlin.math.hypot(i % side - side / 2f, i / side - side / 2f)
        val felt = Felt(side, FloatArray(side * side) { (64f - far(it)).coerceIn(0f, 1f) }, FloatArray(side * side) { 140f })
        val base = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888)
        val key = furKey("cercle", 0xff2084a8.toInt(), 80, procedural = true)
        val first = generateFur(key, base, felt)
        assertTrue(first.sameAs(generateFur(key, base, felt)))
        assertEquals(0, first.getPixel(0, 0))
        assertTrue(first.getPixel(64, 64) != 0)
    }

    @Test fun theBoundsTableMatchesTheShippedArt() {
        val res = InstrumentationRegistry.getInstrumentation().targetContext.resources
        for ((shape, expected) in feltBounds) assertEquals(shape, expected, Bloub.measure(res, shape))
    }

    @Test fun bloubStillChangesWithShapeEyesStyleAndColour() {
        val res = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val base = AgentAvatar("mobile:test").withFace("cercle", "attentif")
        fun icon(look: AgentAvatar) = Avatars.renderBitmap(res, look.body, look.color ?: "#123456")
        val original = icon(base)
        for (other in listOf(base.withFace("poulpe", "attentif"), base.withFace("cercle", "heureux"),
            base.withFace("cercle", "attentif", true), base.custom("#ffffff"))) {
            assertTrue(!original.sameAs(icon(other)))
        }
        assertEquals(0xff00ff00.toInt(), hsv(120f, 1f, 1f).toArgb())
        assertEquals(0xff0000ff.toInt(), hsv(-120f, 1f, 1f).toArgb())
    }
}
