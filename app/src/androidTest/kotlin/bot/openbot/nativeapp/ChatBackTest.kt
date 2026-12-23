package bot.openbot.nativeapp

import android.content.Intent
import android.net.Uri
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import bot.openbot.nativeapp.data.SavedPlace
import bot.openbot.nativeapp.data.SealedPlaceStore
import bot.openbot.nativeapp.data.Vault
import bot.openbot.nativeapp.protocol.Place
import bot.openbot.nativeapp.protocol.Snapshot
import bot.openbot.nativeapp.protocol.WireJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertSame
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicitly opt in on a clean emulator. Exercise the real NavHost without a server or pairing secret. */
@RunWith(AndroidJUnit4::class)
class ChatBackTest {
    @Test fun cancelCommitAndResume() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("offlineFixture") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val vault = Vault(context)
        val place = Place("rc-test", "test", "Offline", "vps", "https", "https://127.0.0.1:1", addedAt = 0)
        val store = SealedPlaceStore(context, place.id)
        val snapshot = Snapshot.from(WireJson.parseToJsonElement("""{"bots":[
            {"id":"a","name":"Nova","pinned":true,"threadId":"ta","messages":[]},
            {"id":"b","name":"Nick","threadId":"tb","messages":[]}
        ]}""").jsonObject)
        runBlocking {
            vault.update {
                check(it.places.isEmpty()) { "Requires an unpaired emulator" }
                it.copy(places = listOf(SavedPlace(place, "fake")), active = place.id)
            }
        }
        try {
            runBlocking { store.saveSnapshot(snapshot) }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                fun await(tag: String) {
                    check(device.wait(Until.hasObject(By.res(tag)), 15_000)) { "Missing $tag" }
                    device.waitForIdle()
                }
                fun capture(name: String) {
                    // A retained graphics layer can outlive the semantics node that drew it.
                    val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
                    if (output == null) saveShot(name)
                    else {
                        Thread.sleep(700)
                        check(device.takeScreenshot(File(output, "$name.png")))
                    }
                }
                fun swipe(commit: Boolean) {
                    // Synthetic predictive dispatch crashes SwiftShader shared-element draw;
                    // finger seek is covered by BackMotion unit tests + device verification.
                    if (commit) device.pressBack()
                }
                await("home")
                lateinit var model: AppModel
                scenario.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }
                scenario.recreate()
                scenario.onActivity { assertSame(model, ViewModelProvider(it)[AppModel::class.java]) }
                for ((visit, wanted) in listOf("Nick", "Nick", "Nova", "Nova").withIndex()) {
                    // Home style decides row vs tile; either anchor must open and shrink back.
                    val deadline = System.currentTimeMillis() + 15_000
                    var found: String? = null
                    var searches = 0
                    while (found == null && System.currentTimeMillis() < deadline) {
                        found = listOf("row.$wanted", "tile.$wanted").firstOrNull { device.hasObject(By.res(it)) }
                        if (found == null) {
                            runCatching { UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView(wanted) }
                            // Offline/recovery cards can push chats below the fold; UiScrollable
                            // does not always drive the nested home list on the emulator.
                            val w = device.displayWidth; val h = device.displayHeight
                            if (searches++ % 4 == 3) device.swipe(w / 2, h / 3, w / 2, h * 3 / 4, 24)
                            else device.swipe(w / 2, h * 3 / 4, w / 2, h / 3, 24)
                            Thread.sleep(300)
                        }
                    }
                    val tag = found ?: wanted
                    if (found != null) await(tag)
                    capture("$tag-before")
                    (device.findObject(By.res(tag)) ?: device.findObject(By.text(wanted)) ?: error("Missing row/tile/text for $wanted")).click()
                    await("chat")
                    if (visit == 0) {
                        await("chat.header")
                        device.findObject(By.res("chat.header")).click()
                        await("profile")
                        device.pressBack()
                        await("chat")
                        check(device.wait(Until.gone(By.res("profile")), 5_000))
                    }
                    swipe(false)
                    await("chat")
                    check(device.wait(Until.gone(By.res("home")), 5_000))
                    capture("$tag-cancelled")
                    swipe(true)
                    if (wanted == "Nova" && tag.startsWith("tile")) {
                        Thread.sleep(50)
                        scenario.moveToState(Lifecycle.State.CREATED)
                        scenario.moveToState(Lifecycle.State.RESUMED)
                    }
                    if (tag.contains('.')) await(tag) else await("home")
                    check(device.wait(Until.gone(By.res("chat")), 5_000))
                    check(scenario.state == Lifecycle.State.RESUMED)
                    capture("$tag-returned")
                }
                lateinit var target: MainActivity
                lateinit var launchIntent: Intent
                scenario.onActivity { activity ->
                    target = activity
                    launchIntent = activity.intent
                }
                try {
                    scenario.onActivity { activity ->
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("openbot-native://open?bot=a"), activity, MainActivity::class.java))
                    }
                    await("chat")
                    // The deep link can change the intent used by ActivityScenario to track the
                    // activity. Check the focused MainActivity directly after singleTask delivery.
                    fun awaitResumed() {
                        val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
                        while (android.os.SystemClock.elapsedRealtime() < deadline) {
                            var focused = false
                            instrumentation.runOnMainSync {
                                focused = ActivityLifecycleMonitorRegistry.getInstance()
                                    .getActivitiesInStage(Stage.RESUMED)
                                    .any { it is MainActivity && it.hasWindowFocus() }
                            }
                            if (focused) return
                            android.os.SystemClock.sleep(50)
                        }
                        error("Expected focused, resumed MainActivity, scenario reported ${scenario.state} in ${device.currentPackageName}")
                    }
                    awaitResumed()
                    device.pressBack()
                    await("home")
                    check(device.wait(Until.gone(By.res("chat")), 5_000))
                    awaitResumed()
                    capture("notification-returned")
                } finally {
                    // onNewIntent replaces the launch intent. ActivityScenario filters lifecycle
                    // events by intent, so restore it before close waits for DESTROYED.
                    instrumentation.runOnMainSync { target.setIntent(launchIntent) }
                }
            }
        } finally {
            runBlocking {
                vault.update { it.copy(places = it.places.filterNot { p -> p.place.id == place.id }, active = null) }
                store.clear()
            }
        }
    }
}
