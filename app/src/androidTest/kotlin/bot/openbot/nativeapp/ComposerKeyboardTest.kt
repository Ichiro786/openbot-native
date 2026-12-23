package bot.openbot.nativeapp

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.ui.chat.ComposerBar
import bot.openbot.nativeapp.ui.chat.ComposerState
import bot.openbot.nativeapp.ui.chat.ComposerTags
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ComposerKeyboardTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun plusOpensThePickerWithoutDroppingFocusTheKeyboardOrTheField() = rule.explained("composer") {
        val state = ComposerState()
        rule.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(rule.activity.window, false) }
        rule.setContent {
            OpenBotTheme(Appearance()) {
                val menus = androidx.compose.runtime.remember { bot.openbot.nativeapp.ui.common.Menus() }
                androidx.compose.runtime.CompositionLocalProvider(bot.openbot.nativeapp.ui.common.LocalMenus provides menus) {
                    Box(Modifier.fillMaxSize().imePadding()) {
                        ComposerBar(
                            state, working = false, enabled = true, placeholder = "Message",
                            onSend = {}, onStop = {}, onPhotos = {}, onCamera = {}, onFiles = {}, onVoice = null,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                        bot.openbot.nativeapp.ui.common.MenuLayer(menus)
                    }
                }
            }
        }
        val field = rule.onNodeWithTag(ComposerTags.FIELD)
        rule.openKeyboard(rule.activity, field)
        field.performTextInput("hello")
        Thread.sleep(800)
        rule.waitForIdle()
        val before = field.getBoundsInRoot()

        rule.onNodeWithTag(ComposerTags.PLUS).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(ComposerTags.PICKER).assertIsDisplayed()
        field.assertIsFocused()
        Thread.sleep(800)
        rule.waitForIdle()
        assertTrue("the keyboard closed when + was tapped", rule.activity.imeVisible())
        val after = field.getBoundsInRoot()
        assertEquals("the field moved when the picker opened", before.top.value, after.top.value, 1f)
        assertEquals(before.bottom.value, after.bottom.value, 1f)
        saveShot("10-composer-keyboard-picker")

        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag(ComposerTags.PICKER).assertDoesNotExist()
        field.assertIsFocused()
        assertTrue(rule.activity.imeVisible())
        assertEquals("hello", state.text.text)
    }
}
