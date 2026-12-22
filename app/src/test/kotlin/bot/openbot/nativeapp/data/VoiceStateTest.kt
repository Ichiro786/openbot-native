package bot.openbot.nativeapp.data

import org.junit.Assert.*
import org.junit.Test

class VoiceStateTest {
    @Test fun callConfigNeverPrintsKey() {
        assertFalse(VoiceCallConfig("test-placeholder", "model").toString().contains("test-placeholder"))
    }
    @Test fun notificationOnlyControlsTheCurrentLiveCall() {
        assertTrue(CallUi().acceptsControl(2, 2))
        assertFalse(CallUi().acceptsControl(2, 1))
        assertFalse(CallUi(phase = CallUi.Phase.Ended).acceptsControl(2, 2))
    }
    @Test fun cancellingTheLastAskResumesListeningWithoutRevivingEndedCalls() {
        val asking = CallUi(phase = CallUi.Phase.Thinking, asking = "two")
        assertEquals("one", asking.afterRequest("one").asking)
        assertEquals(CallUi.Phase.Listening, asking.afterRequest(null).phase)
        assertNull(asking.afterRequest(null).asking)
        val ended = CallUi(phase = CallUi.Phase.Ended)
        assertEquals(ended, ended.afterRequest("late"))
    }
}
