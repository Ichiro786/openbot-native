package bot.openbot.nativeapp

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.ui.settings.OpenBotTemplates
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test

class TemplateUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun rendersLiveCatalogAndValidatesLinksBeforePreview() {
        val session = IntegrationSession(OpenBotRpc { _, _, _ ->
            Json.parseToJsonElement("""{"status":200,"body":[]}""")
        })
        val market = Marketplace {
            Json.parseToJsonElement("""{"agents":[{"id":"audit","name":"Audit","description":"Check changes","creatorName":"Creator","version":3,"updatedAt":"today"}],"nextCursor":null}""").jsonObject
        }
        rule.setContent {
            OpenBotTheme(Appearance()) { OpenBotTemplates(session, 0L, null, {}, market) }
        }
        rule.waitUntil(5000) { rule.onAllNodesWithText("Audit").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Audit").assertIsDisplayed()
        rule.onNodeWithTag("templates.tab.1").performClick()
        rule.onNodeWithText("Organization packages", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("templates.tab.2").performClick()
        rule.onNodeWithTag("templates.import.link").performTextInput("https://other.example.org/agents/invalid")
        rule.onNodeWithTag("templates.import.preview").assertIsNotEnabled()
    }
}
