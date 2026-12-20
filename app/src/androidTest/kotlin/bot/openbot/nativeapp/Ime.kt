package bot.openbot.nativeapp

import android.app.Activity
import android.graphics.Bitmap
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Whether the soft keyboard is up, by the window's insets or, failing that, the input method service's own state. */
fun Activity.imeVisible(): Boolean {
    var visible = false
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
        visible = ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }
    return visible || imeServiceShown()
}

private fun imeServiceShown(): Boolean {
    val pipe = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys input_method")
    val dump = android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe).bufferedReader().use { it.readText() }
    return Regex("(?i)\\binputShown=true").containsMatchIn(dump)
}

fun saveShot(name: String) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    instrumentation.waitForIdleSync()
    Thread.sleep(700)
    val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
    saveImage(name, bitmap)
}

fun saveImage(name: String, bitmap: Bitmap) {
    val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "shots").apply { mkdirs() }
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/** Runs a test body; on failure, saves a screenshot and puts the screen's semantics tree into the failure. */
fun ComposeTestRule.explained(name: String, body: () -> Unit) {
    try {
        body()
    } catch (e: Throwable) {
        runCatching { saveShot("failed-$name") }
        val roots: SemanticsNodeInteractionCollection = onAllNodes(isRoot())
        val tree = runCatching { roots.printToString(maxDepth = 12) }.getOrElse { "(no tree: ${it.message})" }
        throw AssertionError("${e.message}\n--- screen ---\n${tree.lines().take(120).joinToString("\n")}", e)
    }
}

/** Taps the field until the keyboard is up: the emulator's input method can drop the first show request after a launch. */
fun ComposeTestRule.openKeyboard(activity: Activity, field: androidx.compose.ui.test.SemanticsNodeInteraction) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    waitUntil(60_000) {
        var focused = false
        instrumentation.runOnMainSync { focused = activity.hasWindowFocus() }
        if (!focused) instrumentation.uiAutomation.executeShellCommand("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS").close()
        focused
    }
    repeat(4) {
        field.performClick()
        val shown = runCatching { waitUntil(15_000) { activity.imeVisible() } }.isSuccess
        if (shown) return
    }
    throw AssertionError("the keyboard never opened for the message field")
}
