package bot.openbot.nativeapp.ui.avatar

import org.junit.Assert.assertEquals
import org.junit.Test

class PlushFaceTest {
    @Test fun everyMoodSelectsItsPlushExpression() {
        assertEquals(BloubState.Idle, Mood.Idle.state)
        assertEquals(BloubState.Listening, Mood.Listening.state)
        assertEquals(BloubState.Thinking, Mood.Thinking.state)
        assertEquals(BloubState.Working, Mood.Working.state)
        assertEquals(BloubState.Waiting, Mood.Waiting.state)
        assertEquals(BloubState.Happy, Mood.Happy.state)
        assertEquals(BloubState.Failed, Mood.Error.state)
        assertEquals(BloubState.Sleep, Mood.Sleeping.state)
    }
}
