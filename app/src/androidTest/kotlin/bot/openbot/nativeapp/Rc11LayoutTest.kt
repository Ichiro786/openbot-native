package bot.openbot.nativeapp

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.ui.editors.AgentForm
import bot.openbot.nativeapp.ui.editors.newAgent
import bot.openbot.nativeapp.ui.profile.NotifyRuleChoices
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class Rc11LayoutTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun mentionLabelFitsWithoutClippingAt320dp() {
        rule.setContent {
            OpenBotTheme(Appearance()) { Box(Modifier.width(320.dp)) { NotifyRuleChoices("layout-test") } }
        }
        rule.onNodeWithTag("notify.Mentions").assertHeightIsAtLeast(48.dp)
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("@mentions", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        assertFalse(layouts.single().hasVisualOverflow)
    }

    @Test fun offlineBotDraftIsEditableButCannotSubmit() {
        val form = AgentForm()
        rule.setContent {
            OpenBotTheme(Appearance()) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                    newAgent(form, null, emptyList())
                }
            }
        }
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Draft")
        rule.runOnIdle { assertEquals("Draft", form.identity?.name) }
        rule.onNodeWithText("Create bot").performScrollTo().assertIsNotEnabled()
    }
}
