package bot.openbot.nativeapp

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.ui.settings.PluginList
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import io.github.ichiro786.openbotnative.data.openbot.pluginCatalog
import io.github.ichiro786.openbotnative.data.openbot.ConnectorSummary
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PluginListTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun failedInventoryNeverImpliesNoInstallations() {
        rule.setContent {
            OpenBotTheme(Appearance()) { PluginList(emptyList(), null, {}, {}, {}, emptyMap()) }
        }
        rule.onNodeWithTag("plugins.cat.connected").performClick()
        rule.onNodeWithText("No installed plugins found").assertDoesNotExist()
        rule.onNodeWithText("Installed plugins unavailable").assertExists()
    }

    @Test fun searchesAndOpensTheSelectedListing() {
        val plugins = pluginCatalog(Json.parseToJsonElement("""{"schemaVersion":1,"catalogSha256":"hash","updatedAt":"today",
            "plugins":[{"slug":"reports","name":"Reports","category":"data-analytics","tagline":"Track sales",
            "description":"Sales charts","creatorName":"Creator","version":"1","apps":[{"id":"charts","name":"Charts",
            "description":"Charts","server":{"name":"sales","transport":"http","url":"https://example.org/mcp"}}]}]}"""), true)
        var selected = ""
        rule.setContent {
            OpenBotTheme(Appearance()) { PluginList(plugins, emptyList(), { selected = it }, {}, {}, mapOf("github" to ConnectorSummary("Connected",true))) }
        }
        rule.onNodeWithText("Reports").assertExists()
        rule.onNodeWithTag("plugins.cat.connected").performClick()
        rule.onNodeWithText("Reports").assertDoesNotExist()
        rule.onNodeWithText("GitHub").assertExists()
        rule.onNodeWithTag("plugins.cat.all").performClick()
        rule.onNodeWithTag("plugins.search").performTextInput("missing")
        rule.onNodeWithText("Reports").assertDoesNotExist()
        rule.onNodeWithText("Show all apps").performScrollTo().performClick()
        rule.onNodeWithText("Reports").assertExists()
        rule.onNodeWithTag("plugins.search").performTextReplacement("SALES")
        rule.onNodeWithText("Reports").performScrollTo().performClick()
        rule.runOnIdle { assertEquals("reports", selected) }
    }
}
