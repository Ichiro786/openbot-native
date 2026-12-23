package bot.openbot.nativeapp.ui.home

import bot.openbot.nativeapp.data.AgentAvatar
import bot.openbot.nativeapp.ui.avatar.BloubTileFill
import bot.openbot.nativeapp.ui.avatar.avatarPlacement
import bot.openbot.nativeapp.ui.avatar.feltBounds
import bot.openbot.nativeapp.ui.avatar.feltInk
import bot.openbot.nativeapp.ui.avatar.fitAvatarPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarGeometryTest {
    @Test fun avatarInkFillsTheSlotAndCentersAsymmetricShapes() {
        val placement = avatarPlacement(-83f, -109f, 112f, 72f, 56f, 1f)
        assertEquals(28f, placement.x + 14.5f * placement.scale, .01f)
        assertEquals(28f, placement.y - 18.5f * placement.scale, .01f)
        assertTrue(195f * placement.scale in 48f..54f)
    }

    @Test fun evenLargestUserSettingLeavesRoomForTheShape() {
        val placement = avatarPlacement(-110f, -62f, 110f, 62f, 64f, 1.3f)
        assertTrue(220f * placement.scale < 64f)
    }

    @Test fun aJumpStaysInsideTheSlotAndPreservesTheSilhouetteSizeWhenItFits() {
        val placement = fitAvatarPose(3f, -5f, 53f, 45f, 56f)
        assertEquals(1f, placement.scale, .001f)
        assertEquals(0f, placement.x, .001f)
        assertEquals(1.12f, -5f + placement.y, .001f)
    }

    @Test fun aTiltCanFitTheSilhouetteWithTheSameScaleOnBothAxes() {
        val placement = fitAvatarPose(-3f, -5f, 57f, 56f, 56f)
        assertTrue(placement.scale < 1f)
        assertTrue(-3f * placement.scale + placement.x >= 1.11f)
        assertTrue(56f * placement.scale + placement.y <= 54.89f)
    }

    /** Width and height in dp of the drawn body in a slot, as rc16 drew it. */
    private fun body(shape: String, slot: Float): Pair<Float, Float> {
        val (left, top, right, bottom) = feltInk(shape)!!.toList()
        val placement = avatarPlacement(left, top, right, bottom, slot, 1f)
        return (right - left) * placement.scale to (bottom - top) * placement.scale
    }

    @Test fun everyBodyFillsItsSlotAsBeforeTheProceduralCoat() {
        assertEquals(AgentAvatar.shapes.toSet() - "goutte", feltBounds.keys)
        // Pinned card, chat row tile and one quarter of a room tile.
        for (slot in listOf(PinnedCardFace.value, RowBotFace.value * BloubTileFill, 27f * .8f)) {
            for (shape in feltBounds.keys) {
                val (width, height) = body(shape, slot)
                assertEquals(shape, .91f * slot, maxOf(width, height), .01f)
            }
        }
    }

    @Test fun pinnedCrownAndCluckKeepTheirRc16Size() {
        // rc18 drew these 60.3 and 68.2 dp wide.
        val crown = body("poulpe", PinnedCardFace.value)
        assertEquals(76.4f, crown.first, .1f)
        assertEquals(74.3f, crown.second, .1f)
        assertEquals(76.4f, body("losange", PinnedCardFace.value).second, .1f)
    }
}
