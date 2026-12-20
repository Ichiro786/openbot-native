package bot.openbot.nativeapp

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bot.openbot.nativeapp.data.Link
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on a phone where the last release was installed and paired, then replaced in place by this build
 * (`-e upgradedFrom <its version>`): the pairing it saved still opens the workspace.
 */
@RunWith(AndroidJUnit4::class)
class UpgradeTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val from = InstrumentationRegistry.getArguments().getString("upgradedFrom")

    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun keepsWhatTheLastReleaseSaved() {
        assumeTrue("no earlier release was installed first", from != null)
        val activity = rule.activity
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        assertTrue("installed over $from, not fresh", info.firstInstallTime < info.lastUpdateTime)
        assertTrue("now ${info.versionName}", info.versionName != from)
        val model = ViewModelProvider(activity)[AppModel::class.java]
        rule.waitUntil(15_000) { model.places.value != null }
        assertEquals("the workspace paired in $from is still paired", 1, model.places.value!!.places.size)
        rule.waitUntil(60_000) { has("home") }
        rule.waitUntil(90_000) { model.workspace.value?.state?.value?.link is Link.Online }
        rule.waitUntil(30_000) { has("tile.Rivet") }
        Thread.sleep(600)
        saveShot("46-after-upgrade")
    }
}
