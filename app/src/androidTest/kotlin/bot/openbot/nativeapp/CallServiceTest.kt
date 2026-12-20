package bot.openbot.nativeapp

import android.Manifest
import android.app.ActivityManager
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.rule.GrantPermissionRule
import bot.openbot.nativeapp.data.CallService
import bot.openbot.nativeapp.data.CallUi
import bot.openbot.nativeapp.data.ServiceCall
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 34)
class CallServiceTest {
    @get:Rule val microphone = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private class Call : ServiceCall {
        override val ui = MutableStateFlow(CallUi())
        @Volatile var started = false
        override fun start() { started = true }
        override fun setMuted(muted: Boolean) { ui.value = ui.value.copy(muted = muted) }
        override fun end(reason: String?) { ui.value = CallUi(phase = CallUi.Phase.Ended, ended = reason) }
    }

    private fun await(condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            Thread.sleep(100)
        }
        fail("Call service did not reach expected state")
    }

    @Suppress("DEPRECATION")
    private fun exercise(doubleStart: Boolean, redial: Boolean) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val first = Call()
            val second = Call()
            lateinit var manager: ActivityManager
            scenario.onActivity { activity ->
                manager = activity.getSystemService(ActivityManager::class.java)
                CallService.begin(activity, first)
                if (!doubleStart && !redial) first.end()
                if (doubleStart) CallService.begin(activity, second)
            }
            if (redial) {
                await { first.started }
                scenario.onActivity { first.end(); CallService.begin(it, second) }
            } else assertFalse(first.started)
            if (doubleStart || redial) {
                await { second.started }
                assertEquals(CallUi.Phase.Ended, first.ui.value.phase)
                assertNull(second.ui.value.ended)
                second.end()
            }
            await { manager.getRunningServices(100).none { it.service.className == CallService::class.java.name } }
            assertNull(first.ui.value.ended)
        }
    }

    @Test fun immediateEnd() = exercise(false, false)
    @Test fun doubleStart() = exercise(true, false)
    @Test fun quickRedial() = exercise(false, true)
}
