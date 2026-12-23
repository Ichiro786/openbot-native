package bot.openbot.nativeapp

import androidx.activity.ComponentActivity
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.protocol.Room
import bot.openbot.nativeapp.ui.home.ChatEntry
import bot.openbot.nativeapp.ui.home.PinnedRow
import bot.openbot.nativeapp.ui.pair.CodeScreen
import bot.openbot.nativeapp.ui.pair.PairLanding
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PairUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun largeTextLanding() {
        lateinit var model: AppModel
        rule.runOnUiThread { model = ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.setContent {
            OpenBotTheme(Appearance()) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Box(Modifier.width(320.dp)) {
                        PairLanding(model, {}, {}, null, {})
                    }
                }
            }
        }
        for (tag in listOf("pair.email", "pair.scan", "pair.paste", "pair.code")) {
            rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
    }

    private val link = "openbot://mobile-connect?api=https%3A%2F%2Fapi.openbot.run&ticket=${"a".repeat(32)}&host=h&fingerprint=${"b".repeat(43)}"

    @Test fun manualAcceptsOnlyFullLink() {
        lateinit var model: AppModel
        rule.runOnUiThread { model = ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.setContent { OpenBotTheme(Appearance()) { CodeScreen(model, {}, {}, {}) } }
        val field = rule.onNodeWithTag("pair.link")
        field.performTextInput("ABCDEFGHIJKL")
        rule.onNodeWithTag("pair.submit").performClick()
        rule.runOnIdle { check(model.pair.value == PairState.Idle) }
        field.performTextReplacement(link)
        rule.onNodeWithTag("pair.submit").performClick()
        rule.runOnIdle { check((model.pair.value as PairState.Review).input is bot.openbot.nativeapp.protocol.Scanned.OpenBot) }
    }

    @Test fun pasteReadsCurrentClipboardUri() {
        lateinit var model: AppModel
        rule.runOnUiThread { model = ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.setContent { OpenBotTheme(Appearance()) { PairLanding(model, {}, {}, null, {}) } }
        rule.runOnIdle {
            rule.activity.getSystemService(android.content.ClipboardManager::class.java)!!
                .setPrimaryClip(android.content.ClipData.newRawUri("link", android.net.Uri.parse(link)))
        }
        rule.onNodeWithTag("pair.paste").performScrollTo().performClick()
        rule.runOnIdle { check((model.pair.value as PairState.Review).input is bot.openbot.nativeapp.protocol.Scanned.OpenBot) }
    }

    @Test fun pinnedGestures() {
        val rooms = List(10) { i ->
            ChatEntry.OfRoom(Room("$i", "Room $i", "", emptyList(), false, false, null, 0L, null, JsonObject(emptyMap())))
        }
        val pinned = mutableStateOf(rooms)
        var taps = 0
        var holds = 0
        rule.setContent {
            OpenBotTheme(Appearance()) {
                PinnedRow(pinned.value, wide = true) { item, layer, _, _ ->
                    Box(layer.size(228.dp, 188.dp).testTag(item.key).combinedClickable(
                        onClick = { taps++ }, onLongClick = { holds++ }))
                }
            }
        }
        val row = rule.onNodeWithTag("home.carousel")
        row.performTouchInput { swipeLeft() }
        rule.waitForIdle()
        val range = row.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
        rule.runOnIdle { check(range.value() > 0f && taps == 0 && holds == 0) }
        row.performScrollToIndex(0)
        val first = rule.onNodeWithTag(rooms.first().key)
        rule.runOnIdle { pinned.value = rooms.drop(1) }
        rule.waitForIdle()
        first.assertDoesNotExist()
        rule.runOnIdle { pinned.value = listOf(rooms[1], rooms[0]) + rooms.drop(2) }
        row.performScrollToIndex(0)
        first.assertIsDisplayed()
        rule.runOnIdle { pinned.value = rooms }
        row.performScrollToIndex(0)
        first.assertIsDisplayed()
        first.performTouchInput { click() }
        first.performTouchInput { longClick() }
        rule.runOnIdle { check(taps == 1 && holds == 1) }
    }
}
