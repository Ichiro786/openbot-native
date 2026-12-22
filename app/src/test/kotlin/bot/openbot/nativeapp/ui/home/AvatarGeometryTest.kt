package bot.openbot.nativeapp.ui.home

import bot.openbot.nativeapp.ui.avatar.avatarPlacement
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
}
