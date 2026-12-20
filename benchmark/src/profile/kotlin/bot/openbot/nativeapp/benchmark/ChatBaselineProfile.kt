package bot.openbot.nativeapp.benchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatBaselineProfile {
    @get:Rule val rule = androidx.benchmark.macro.junit4.BaselineProfileRule()

    @Test fun startupAndChat() = rule.collect(packageName = PACKAGE) {
        pressHome()
        startActivityAndWait()
        scrollBothWays("home")
        openFirstChat()
        scrollBothWays("transcript")
        device.pressBack()
        check(device.wait(Until.hasObject(By.res("home")), 10_000))
        device.waitForIdle()
    }
}
