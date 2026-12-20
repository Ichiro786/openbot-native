package bot.openbot.nativeapp.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhenTextTest {
    @Test
    fun formatsRelativeAndCalendarTimestamps() {
        val now = 1_733_800_000_000L
        assertEquals("", whenText(0L, now))
        assertEquals("", whenText(-10L, now))
        assertEquals("now", whenText(now - 30_000L, now))
        assertEquals("5m", whenText(now - 5 * 60_000L, now))

        val sameDay = whenText(now - 2 * 3_600_000L, now)
        assertTrue("Expected short time for same day, got: $sameDay", sameDay.isNotBlank() && !sameDay.endsWith("m"))

        val threeDaysAgo = whenText(now - 3 * 86_400_000L, now)
        assertTrue("Expected weekday for <7d, got: $threeDaysAgo", threeDaysAgo.isNotBlank())

        val twoWeeksAgo = whenText(now - 14 * 86_400_000L, now)
        assertTrue("Expected short date for >=7d, got: $twoWeeksAgo", twoWeeksAgo.isNotBlank())
    }
}
