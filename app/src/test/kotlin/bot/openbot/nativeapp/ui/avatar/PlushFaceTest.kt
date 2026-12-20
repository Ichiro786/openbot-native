package bot.openbot.nativeapp.ui.avatar

import org.junit.Assert.assertEquals
import org.junit.Test

class PlushFaceTest {
    @Test fun everyMoodSelectsItsPlushExpression() {
        assertEquals(PlushFace.Idle, Mood.Idle.face)
        assertEquals(PlushFace.Wide, Mood.Listening.face)
        assertEquals(PlushFace.Wink, Mood.Thinking.face)
        assertEquals(PlushFace.Wide, Mood.Working.face)
        assertEquals(PlushFace.Wide, Mood.Waiting.face)
        assertEquals(PlushFace.Happy, Mood.Happy.face)
        assertEquals(PlushFace.Wide, Mood.Error.face)
        assertEquals(PlushFace.Idle, Mood.Sleeping.face)
    }
}
