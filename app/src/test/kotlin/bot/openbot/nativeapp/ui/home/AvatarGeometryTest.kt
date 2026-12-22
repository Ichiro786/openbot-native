package bot.openbot.nativeapp.ui.home

import bot.openbot.nativeapp.ui.avatar.avatarPlacement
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
}
