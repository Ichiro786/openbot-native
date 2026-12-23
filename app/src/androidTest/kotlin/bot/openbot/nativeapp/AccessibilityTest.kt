package bot.openbot.nativeapp

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.data.CallUi
import bot.openbot.nativeapp.protocol.EmailConnectResult
import bot.openbot.nativeapp.protocol.McpSignInState
import bot.openbot.nativeapp.ui.call.CallControls
import bot.openbot.nativeapp.ui.chat.ComposerBar
import bot.openbot.nativeapp.ui.chat.ComposerState
import bot.openbot.nativeapp.ui.common.LocalMenus
import bot.openbot.nativeapp.ui.common.Menus
import bot.openbot.nativeapp.ui.settings.EmailSetup
import bot.openbot.nativeapp.ui.settings.ReturnSession
import bot.openbot.nativeapp.ui.settings.signInReturnDialog
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import org.junit.Rule
import org.junit.Test

class AccessibilityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun largeText(content: @Composable () -> Unit) = rule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
            OpenBotTheme(Appearance()) { content() }
        }
    }

    @Test fun callTogglesKeepNamesAndAnnounceState() {
        largeText {
            var ui by remember { mutableStateOf(CallUi(speaker = false)) }
            CallControls(ui, { ui = ui.copy(muted = it) }, { ui = ui.copy(speaker = it) }, {})
        }
        for (label in listOf("Mute", "Speaker")) {
            rule.onNodeWithContentDescription(label).assertIsDisplayed().assertIsOff().performClick()
            rule.onNodeWithContentDescription(label).assertIsOn()
        }
        rule.onNodeWithContentDescription("End call").assertHasClickAction().assertIsDisplayed()
    }

    @Test fun offlineReturnKeepsPasteAndCancelReachable() {
        lateinit var session: ReturnSession
        largeText { session = signInReturnDialog("fixture", null) {} }
        rule.runOnIdle {
            session.flow = McpSignInState("fixture", "waiting", null, null, pasteBack = true)
        }
        rule.onNodeWithText("Paste from clipboard").performScrollTo().assertHasClickAction()
        rule.onNodeWithText("Finish").assertIsNotEnabled()
        rule.onNodeWithText("Cancel").assertIsDisplayed().performClick()
        rule.onNodeWithText("Finish").assertDoesNotExist()
    }

    @Test fun mailboxDiscoveryFailureKeepsFieldsAndErrorReachable() {
        largeText {
            EmailSetup({}, {}) { _, _, _ -> EmailConnectResult(false, "Check the host", true, null) }
        }
        rule.onNodeWithText("Email address").performTextInput("a@example.org")
        rule.onNodeWithTag("email.connect.input").performTextInput("fixture")
        rule.onNodeWithTag("email.connect.confirm").assertIsDisplayed().performClick()
        rule.onNodeWithText("IMAP host").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Check the host").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test fun composerSendRemainsActionable() {
        largeText {
            CompositionLocalProvider(LocalMenus provides remember { Menus() }) {
                val state = remember { ComposerState().apply { text = TextFieldValue("hello") } }
                ComposerBar(state, working = false, enabled = true, placeholder = "Message",
                    onSend = {}, onStop = {}, onPhotos = {}, onCamera = {}, onFiles = {}, onVoice = null)
            }
        }
        rule.onNodeWithTag("composer.send").assertIsDisplayed().assertIsEnabled().assertHasClickAction()
    }
}
