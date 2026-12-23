package bot.openbot.nativeapp

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.protocol.TurnDigest
import bot.openbot.nativeapp.ui.chat.ComposerBar
import bot.openbot.nativeapp.ui.chat.ComposerState
import bot.openbot.nativeapp.ui.chat.DigestLine
import bot.openbot.nativeapp.ui.chat.ThinkingBlock
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import bot.openbot.nativeapp.ui.common.LocalMenus
import bot.openbot.nativeapp.ui.common.MenuLayer
import bot.openbot.nativeapp.ui.common.Menus
import androidx.compose.runtime.CompositionLocalProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The turn's own parts: steering a follow-up, the thinking block and the reply's digest. */
@RunWith(AndroidJUnit4::class)
class ChatPartsUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun roomTypingTracksParallelReplies() {
        val members = listOf("Dom", "Rook").map { name ->
            requireNotNull(bot.openbot.nativeapp.protocol.Bot.from(kotlinx.serialization.json.buildJsonObject {
                put("id", kotlinx.serialization.json.JsonPrimitive(name))
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
            }))
        }
        val count = androidx.compose.runtime.mutableIntStateOf(0)
        rule.setContent {
            OpenBotTheme(Appearance()) {
                bot.openbot.nativeapp.ui.chat.ChatBar(
                    bot.openbot.nativeapp.data.Preset.Tonal, bot.openbot.nativeapp.data.WorkspaceState(),
                    null, "Coding", members, {}, {}, {}, {},
                    activeSpeakers = members.take(count.intValue.coerceAtLeast(0)), roomWorking = count.intValue >= 0,
                )
            }
        }
        rule.onNodeWithTag("room.live").assertIsDisplayed()
        rule.runOnIdle { count.intValue = 2 }
        for (name in listOf("Dom", "Rook")) {
            rule.onNodeWithTag("room.speaker.$name", useUnmergedTree = true).assertIsDisplayed()
        }
        rule.runOnIdle { count.intValue = -1 }
        rule.onNodeWithTag("room.live").assertDoesNotExist()
        rule.onNodeWithText("2 bots").assertIsDisplayed()
    }

    @Test
    fun holdingSendWhileWorkingOffersSteerQueueRestart() = rule.explained("follow-up") {
        val state = ComposerState()
        val chosen = mutableListOf<String>()
        var sent = 0
        rule.setContent {
            val menus = androidx.compose.runtime.remember { Menus() }
            OpenBotTheme(Appearance()) { CompositionLocalProvider(LocalMenus provides menus) {
                Box(Modifier.fillMaxSize()) {
                    ComposerBar(
                        state, working = true, enabled = true, placeholder = "Message",
                        onSend = { sent++ }, onStop = {}, onPhotos = {}, onCamera = {}, onFiles = {}, onVoice = null,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        onSendAs = { chosen += it },
                    )
                    MenuLayer(menus)
                }
            } }
        }
        rule.runOnUiThread { state.text = TextFieldValue("also run the tests") }
        rule.onNodeWithTag("composer.send").performTouchInput { longClick() }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("followUp.steer")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("followUp.queue").assertIsDisplayed()
        rule.onNodeWithTag("followUp.restart").assertIsDisplayed()
        saveShot("70-follow-up-menu")
        rule.onNodeWithTag("followUp.steer").performClick()
        rule.waitForIdle()
        assertEquals(listOf("steer"), chosen)
        assertEquals("A long press doesn't also send plainly", 0, sent)
    }

    @Test
    fun thinkingOpensAndDigestShowsWhatTheTurnDid() = rule.explained("thinking") {
        val digest = TurnDigest(
            turnId = "t1", durationMs = 130_000, firstReplyMs = 2_400,
            tools = listOf(TurnDigest.Tool("Bash", 12, 1, "npm test")), toolCalls = 12,
            changed = listOf("src/a.kt"), added = emptyList(), deleted = emptyList(), memory = emptyList(),
            model = "model-1", input = 1_200, output = 340, costUsd = null,
        )
        rule.setContent {
            OpenBotTheme(Appearance()) {
                Column {
                    ThinkingBlock("Reading the failing test.\nThe fixture has a stray quote.")
                    DigestLine(digest)
                }
            }
        }
        rule.onNodeWithText("The fixture has a stray quote.").assertIsDisplayed()
        rule.onNodeWithTag("chat.thinking").performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasTestTag("chat.thinking.text"), useUnmergedTree = true).fetchSemanticsNodes().any {
                it.boundsInRoot.height > 0f
            }
        }
        rule.onNodeWithTag("chat.thinking.text", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("2m 10s · 12 tool calls · 1 file").performClick()
        rule.onNodeWithText("~ src/a.kt").assertIsDisplayed()
        saveShot("71-thinking-digest")
    }
}
