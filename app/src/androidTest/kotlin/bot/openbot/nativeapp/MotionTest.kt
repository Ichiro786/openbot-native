package bot.openbot.nativeapp

import android.app.Activity
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Display
import android.view.FrameMetrics
import android.view.Window
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import bot.openbot.nativeapp.data.AppTheme
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.data.Settings
import bot.openbot.nativeapp.data.ThemeMode
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Frame timing while a person uses the app: real swipes and taps through UiAutomator with animations on, measured by
 * the system's own frame statistics (`dumpsys gfxinfo`) and the window's FrameMetrics for each style. Needs a paired workspace with the fixture's
 * long chat (Ledger), so CI runs it after [JourneyTest]. Each result is reported as an instrumentation status line.
 */
@RunWith(AndroidJUnit4::class)
class MotionTest {
    private companion object {
        /** Words in the newest message of the fixture's long chat, on screen once it opens. */
        const val LEDGER_TEXT = "35 minutes"
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val pkg = instrumentation.targetContext.packageName

    private fun shell(command: String): String = device.executeShellCommand(command)

    private fun animations(scale: String) {
        for (name in listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")) shell("settings put global $name $scale")
    }

    private fun resumed(): Activity? {
        var found: Activity? = null
        instrumentation.runOnMainSync { found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull() }
        return found
    }

    /** Every frame the app's window draws, from the platform's per-window FrameMetrics (API 24+). */
    private fun windowFrames(run: () -> Unit): List<Long> {
        val durations = Collections.synchronizedList(mutableListOf<Long>())
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ -> durations += metrics.getMetric(FrameMetrics.TOTAL_DURATION) }
        val thread = HandlerThread("frames").apply { start() }
        val window = resumed()?.window
        instrumentation.runOnMainSync { window?.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }
        try {
            run()
        } finally {
            instrumentation.runOnMainSync { runCatching { window?.removeOnFrameMetricsAvailableListener(listener) } }
            thread.quitSafely()
        }
        return synchronized(durations) { durations.toList() }
    }

    private fun summary(durations: List<Long>): String {
        if (durations.isEmpty()) return "window=0"
        val budget = (1_000_000_000.0 / instrumentation.targetContext.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).refreshRate).toLong()
        val sorted = durations.sorted()
        fun pct(p: Int) = sorted[((sorted.size - 1) * p) / 100] / 1_000_000
        val over = durations.count { it > budget }
        return "window=${durations.size} over=${over * 100 / durations.size}% w50=${pct(50)}ms w90=${pct(90)}ms w99=${pct(99)}ms"
    }

    private fun measure(name: String, run: () -> Unit) {
        shell("dumpsys gfxinfo $pkg reset")
        val durations = windowFrames(run)
        val stats = shell("dumpsys gfxinfo $pkg")
        fun field(label: String) = Regex("$label: ([^\\n]+)").find(stats)?.groupValues?.get(1)?.trim().orEmpty()
        val line = listOf(
            "frames=" + field("Total frames rendered"),
            "janky=" + field("Janky frames"),
            "p50=" + field("50th percentile"),
            "p90=" + field("90th percentile"),
            "p99=" + field("99th percentile"),
            "slowUi=" + field("Number Slow UI thread"),
            "slowDraw=" + field("Number Slow issue draw commands"),
            summary(durations),
        ).joinToString(" ")
        instrumentation.sendStatus(0, Bundle().apply { putString("frames", "$name $line") })
    }

    private fun fling(up: Boolean, times: Int) {
        val x = device.displayWidth / 2
        val top = device.displayHeight * 3 / 10
        val bottom = device.displayHeight * 7 / 10
        repeat(times) {
            if (up) device.swipe(x, bottom, x, top, 12) else device.swipe(x, top, x, bottom, 12)
            Thread.sleep(700)
        }
    }

    @Test
    fun framesWhileScrollingTypingAndNavigatingInEachStyle() {
        val settings = Settings(instrumentation.targetContext)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        var ledger: String? = null
        val deadline = System.currentTimeMillis() + 90_000
        while (ledger == null && System.currentTimeMillis() < deadline) {
            scenario.onActivity { activity ->
                ledger = ViewModelProvider(activity)[AppModel::class.java].workspace.value?.state?.value?.bots?.firstOrNull { it.name == "Ledger" }?.id
            }
            if (ledger == null) Thread.sleep(500)
        }
        assumeTrue("the workspace with the long chat is paired", ledger != null)
        animations("1")
        try {
            for ((preset, mode) in listOf(Preset.Amoled to ThemeMode.Black, Preset.Tonal to ThemeMode.Dark, Preset.Ink to ThemeMode.Dark)) {
                runBlocking {
                    settings.setTheme(AppTheme.of(preset)); settings.setHome(preset); settings.setChat(preset); settings.setMode(mode)
                }
                device.pressBack(); device.pressBack()
                shell("am start -W -n $pkg/bot.openbot.nativeapp.MainActivity")
                device.wait(Until.hasObject(By.textContains("Ledger")), 30_000)
                Thread.sleep(1_500)
                val style = preset.name.lowercase()
                measure("$style.home.scroll") { fling(up = true, times = 3); fling(up = false, times = 3) }
                saveShot("motion-$style-home")
                measure("$style.chat.open") {
                    shell("am start -W -a android.intent.action.VIEW -d 'openbot-native://open?bot=${Uri.encode(ledger)}' $pkg")
                    check(device.wait(Until.hasObject(By.textContains(LEDGER_TEXT)), 15_000)) { "Ledger's chat did not open" }
                    Thread.sleep(1_500)
                }
                saveShot("motion-$style-chat")
                measure("$style.chat.scroll") { fling(up = false, times = 5); fling(up = true, times = 5) }
                measure("$style.keyboard") {
                    repeat(3) {
                        device.findObject(By.textStartsWith("Message"))?.click() ?: device.click(device.displayWidth / 2, device.displayHeight * 93 / 100)
                        Thread.sleep(1_200)
                        device.pressBack()
                        Thread.sleep(1_000)
                    }
                }
                measure("$style.back.home") {
                    device.pressBack()
                    device.wait(Until.hasObject(By.textContains("Ledger")), 10_000)
                    Thread.sleep(1_500)
                }
            }
        } finally {
            animations("0")
            runBlocking { settings.setTheme(AppTheme.Amoled); settings.setHome(Preset.Amoled); settings.setChat(Preset.Amoled); settings.setMode(ThemeMode.Black) }
            scenario.close()
        }
    }

    /**
     * Each style in dark and light, and mixed combinations, on home and in the long chat with messages scrolled under
     * the header and the composer, saved as `m-` screenshots.
     */
    @Test
    fun appearanceMatrix() {
        val settings = Settings(instrumentation.targetContext)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        var ledger: String? = null
        val deadline = System.currentTimeMillis() + 90_000
        while (ledger == null && System.currentTimeMillis() < deadline) {
            scenario.onActivity { activity ->
                ledger = ViewModelProvider(activity)[AppModel::class.java].workspace.value?.state?.value?.bots?.firstOrNull { it.name == "Ledger" }?.id
            }
            if (ledger == null) Thread.sleep(500)
        }
        assumeTrue("the workspace with the long chat is paired", ledger != null)
        val matched = Preset.entries.flatMap { p -> listOf(Triple(p, p, p) to (if (p == Preset.Amoled) ThemeMode.Black else ThemeMode.Dark), Triple(p, p, p) to ThemeMode.Light) }
        val mixed = listOf(
            Triple(Preset.Tonal, Preset.Amoled, Preset.Ink) to ThemeMode.Dark,
            Triple(Preset.Ink, Preset.Tonal, Preset.Amoled) to ThemeMode.Dark,
            Triple(Preset.Amoled, Preset.Ink, Preset.Tonal) to ThemeMode.Black,
        )
        try {
            for ((combo, mode) in matched + mixed) {
                val (theme, home, chat) = combo
                runBlocking { settings.setTheme(AppTheme.of(theme)); settings.setHome(home); settings.setChat(chat); settings.setMode(mode) }
                val name = "m-${theme.name.lowercase()}-${home.name.lowercase()}-${chat.name.lowercase()}-${mode.name.lowercase()}"
                device.pressBack(); device.pressBack()
                shell("am start -W -n $pkg/bot.openbot.nativeapp.MainActivity")
                device.wait(Until.hasObject(By.textContains("Ledger")), 30_000)
                Thread.sleep(1_200)
                device.swipe(device.displayWidth / 2, device.displayHeight * 6 / 10, device.displayWidth / 2, device.displayHeight * 5 / 10, 20)
                Thread.sleep(900)
                saveShot("$name-home")
                shell("am start -W -a android.intent.action.VIEW -d 'openbot-native://open?bot=${Uri.encode(ledger)}' $pkg")
                check(device.wait(Until.hasObject(By.textContains(LEDGER_TEXT)), 15_000)) { "Ledger's chat did not open" }
                Thread.sleep(1_200)
                device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 10, device.displayWidth / 2, device.displayHeight * 6 / 10, 20)
                Thread.sleep(900)
                saveShot("$name-chat")
                device.pressBack()
            }
        } finally {
            runBlocking { settings.setTheme(AppTheme.Amoled); settings.setHome(Preset.Amoled); settings.setChat(Preset.Amoled); settings.setMode(ThemeMode.Black) }
            scenario.close()
        }
    }
}
