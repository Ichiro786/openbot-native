package bot.openbot.nativeapp

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.test.ext.junit.runners.AndroidJUnit4
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.protocol.ComputerControlState
import bot.openbot.nativeapp.protocol.ComputerHelp
import bot.openbot.nativeapp.ui.chat.ControlPill
import bot.openbot.nativeapp.ui.chat.MarkdownText
import bot.openbot.nativeapp.ui.chat.ReplyChips
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The generative components drawn from a reply's markdown, the reply chips and the Take Control pill. */
@RunWith(AndroidJUnit4::class)
class GenUiUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun replyShapesBecomeComponents() {
        val md = "- [x] Clone\n- [ ] Test\n\n| | A | B |\n|---|---|---|\n| Price | 1 | 2 |\n| Size | S | M |\n\n```diff\n@@ -1 +1 @@\n-a\n+b\n```"
        rule.setContent { OpenBotTheme(Appearance()) { MarkdownText(md, MaterialTheme.colorScheme.onSurface) } }
        rule.onNodeWithTag("gen.steps").assertIsDisplayed()
        rule.onNodeWithTag("gen.compare").assertIsDisplayed()
        rule.onNodeWithTag("gen.diff").assertIsDisplayed()
        rule.onAllNodesWithTag("gen.compare.column")[0].performClick()
    }

    @Test
    fun streamingTailStaysMarkdown() {
        rule.setContent { OpenBotTheme(Appearance()) { MarkdownText("- [x] One\n- [ ] Two", MaterialTheme.colorScheme.onSurface, cursor = true) } }
        assertEquals(0, rule.onAllNodesWithTag("gen.steps").fetchSemanticsNodes().size)
    }

    @Test
    fun chipSends() {
        val sent = mutableListOf<String>()
        rule.setContent { OpenBotTheme(Appearance()) { ReplyChips(listOf("Open a PR", "Run tests"), onSend = { sent += it }) } }
        rule.onNodeWithText("Run tests").performClick()
        assertEquals(listOf("Run tests"), sent)
    }

    @Test
    fun takeThenHandBack() {
        var took = 0
        var gave = 0
        val ask = ComputerControlState(false, null, ComputerHelp("b", "t", "m", "github.com", "browser", false))
        rule.setContent {
            OpenBotTheme(Appearance()) {
                Column {
                    ControlPill("Rook", ask, enabled = true, onTake = { took++ }, onHandBack = { gave++ })
                    ControlPill("Rook", ask.copy(held = true), enabled = true, onTake = { took++ }, onHandBack = { gave++ })
                }
            }
        }
        rule.onNodeWithText("Rook needs you to sign in to github.com").assertIsDisplayed()
        rule.onNodeWithTag("control.take").performClick()
        rule.onNodeWithTag("control.handBack").performClick()
        assertEquals(1, took); assertEquals(1, gave)
    }
}
