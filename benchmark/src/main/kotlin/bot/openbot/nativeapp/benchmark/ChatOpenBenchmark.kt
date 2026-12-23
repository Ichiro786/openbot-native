package bot.openbot.nativeapp.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * The reported stutter: launch, then open an agent chat at once. Each run starts the app ([StartupMode.COLD] kills it
 * first; WARM keeps the process), waits for the home's first chat row, taps it, and waits for the transcript.
 *
 * Measured: startup (time to initial and full display), the frames of the whole sequence (frame duration and overrun
 * percentiles, janky frame count), and the app's own trace sections: `theme.chat.open` (tap to the first frame with the
 * transcript drawn), `theme.restore` and `theme.snapshot.parse` (workspace work that used to run on the main thread).
 *
 * Needs the benchmark build paired to a workspace with at least one bot (pair it once by hand). `CompilationMode.None`
 * reproduces a phone that hasn't compiled the app yet (as right after an install); `Partial` applies the baseline
 * profile as an installed release would after its first background compilation.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalMetricApi::class)
class ChatOpenBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    private val metrics = listOf(
        StartupTimingMetric(),
        FrameTimingMetric(),
        TraceSectionMetric("theme.chat.open", TraceSectionMetric.Mode.First),
        TraceSectionMetric("theme.restore", TraceSectionMetric.Mode.Sum),
        TraceSectionMetric("theme.snapshot.parse", TraceSectionMetric.Mode.Sum),
    )

    @Test fun coldOpenChatNoProfile() = run(StartupMode.COLD, CompilationMode.None())
    @Test fun coldOpenChatBaselineProfile() = run(StartupMode.COLD, CompilationMode.Partial())
    @Test fun warmOpenChat() = run(StartupMode.WARM, CompilationMode.Partial())

    @Test fun scrollHomeAndChat() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            pressHome()
            startActivityAndWait()
            check(device.wait(Until.hasObject(By.res("home")), 30_000))
            device.waitForIdle()
        },
    ) {
        device.findObject(By.res(Pattern.compile("home\\.(carousel|pinned)")))?.visibleBounds?.let { bounds ->
            val left = bounds.left + bounds.width() / 5
            val right = bounds.right - bounds.width() / 5
            val y = bounds.centerY()
            check(device.swipe(right, y, left, y, 30))
            device.waitForIdle()
            check(device.swipe(left, y, right, y, 30))
            device.waitForIdle()
        }
        scrollBothWays("home")
        openFirstChat()
        scrollBothWays("transcript")
        device.pressBack()
        check(device.wait(Until.hasObject(By.res("home")), 10_000))
    }

    private fun run(startup: StartupMode, compilation: CompilationMode) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = metrics,
        iterations = (InstrumentationRegistry.getArguments().getString("iterations") ?: "10").toInt(),
        startupMode = startup,
        compilationMode = compilation,
    ) {
        pressHome()
        startActivityAndWait()
        openFirstChat()
    }
}

internal const val PACKAGE = "bot.openbot.nativeapp.benchmark"

internal fun MacrobenchmarkScope.openFirstChat() {
    val name = InstrumentationRegistry.getArguments().getString("bot")
    val row = By.res(if (name != null) Pattern.compile("(row|tile)\\.${Pattern.quote(name)}") else Pattern.compile("(row|tile)\\..+"))
    check(device.wait(Until.hasObject(row), 30_000)) { "No chat on the home: pair the benchmark build with a workspace first" }
    device.findObject(row).click()
    check(device.wait(Until.hasObject(By.res("transcript")), 15_000)) { "The chat didn't open" }
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.scrollBothWays(tag: String) {
    val bounds = checkNotNull(device.findObject(By.res(tag))).visibleBounds
    val x = bounds.centerX()
    val top = bounds.top + bounds.height() / 4
    val bottom = bounds.bottom - bounds.height() / 4
    check(device.swipe(x, bottom, x, top, 30))
    device.waitForIdle()
    check(device.swipe(x, top, x, bottom, 30))
    device.waitForIdle()
}
