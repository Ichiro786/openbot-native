package bot.openbot.nativeapp

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import bot.openbot.nativeapp.ui.home.HomePages
import bot.openbot.nativeapp.ui.home.PageTitle
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.ui.settings.OpenBotProviders
import bot.openbot.nativeapp.ui.chat.OpenBotModelSheet
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpenBotProvidersUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun titleIgnoresTapAndUnarmedSwipe() {
        var selected = 0
        val pages = HomePages(0) { selected = it }
        rule.setContent { OpenBotTheme(Appearance()) { PageTitle(pages, 0) } }
        val title = rule.onNodeWithText("Your bots")
        title.performTouchInput { click() }
        title.performTouchInput { swipeUp() }
        rule.runOnIdle { assertEquals(0, selected) }
    }

    @Test fun hostProviderOpensItsDetails() {
        val session = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val reply = when (payload.jsonObject["path"]?.jsonPrimitive?.content) {
                "/v1/me" -> """{"role":"admin","disabled":false}"""
                "/v1/agents/status" -> """{"providers":[{"id":"claude","displayName":"Hosted Claude","state":"available"}]}"""
                "/v1/admin/host/default-provider" -> """{"provider":"claude","model":null}"""
                "/v1/admin/provider-use/list" -> """{"off":[]}"""
                else -> "[]"
            }
            buildJsonObject { put("status", 200); put("body", Json.parseToJsonElement(reply)) }
        })
        var opened = ""
        rule.setContent { OpenBotTheme(Appearance()) { OpenBotProviders(session, 0L) { opened = it } } }
        rule.onNodeWithText("Hosted Claude").assertIsDisplayed()
        rule.onNodeWithTag("provider.claude").performClick()
        rule.runOnIdle { assertEquals("claude", opened) }
    }

    @Test fun botModelPickerUsesCurrentAgentAndHidesKeptModels() {
        var request: JsonObject? = null
        val session = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val reply = when (payload.jsonObject["path"]?.jsonPrimitive?.content) {
                "/v1/me" -> """{"role":"admin","disabled":false}"""
                "/v1/agents" -> """[{"id":"a","name":"Ada","provider":"claude","model":"one"}]"""
                "/v1/agents/models" -> """[{"provider":"claude","id":"one"},{"provider":"claude","id":"two"},
                    {"provider":"claude","id":"old","listing":"kept"}]"""
                "/v1/agent-fast-mode/models" -> """{"models":[]}"""
                "/v1/agent-pending-runtime/update" -> {
                    request = payload.jsonObject["body"]?.jsonObject
                    "{}"
                }
                else -> error("Unexpected route")
            }
            buildJsonObject { put("status", 200); put("body", Json.parseToJsonElement(reply)) }
        })
        rule.setContent { OpenBotTheme(Appearance()) { OpenBotModelSheet(session, 0L, "a", {}, null) } }
        rule.onNodeWithTag("model.pick.old").assertDoesNotExist()
        rule.onNodeWithContentDescription("Favourite two").performClick()
        rule.onNodeWithText("Favourites").assertIsDisplayed()
        rule.onNodeWithContentDescription("Remove two from favourites").performClick()
        rule.onNodeWithTag("model.pick.two").performClick()
        rule.onNodeWithTag("model.confirm").performClick()
        rule.runOnIdle {
            assertEquals(Json.parseToJsonElement("""{"agentId":"a","provider":"claude","model":"two"}"""), request)
        }
    }

    @Test fun addKeyUsesServerKeyStateAndProvider() {
        var saved = false
        val session = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val reply = when (payload.jsonObject["path"]?.jsonPrimitive?.content) {
                "/v1/me" -> """{"role":"admin","disabled":false}"""
                "/v1/agents/status" -> """{"providers":[{"id":"claude","state":"available"}]}"""
                "/v1/agents/models" -> "[]"
                "/v1/admin/providers/v8/runtimes/status" -> """{"providers":[]}"""
                "/v1/admin/providers/v8/api-key/state" -> """{"status":"missing"}"""
                "/v1/admin/providers/v8/api-key/set" -> {
                    saved = payload.jsonObject["body"]?.jsonObject?.get("provider") == JsonPrimitive("claude")
                    "{}"
                }
                else -> error("Unexpected route")
            }
            buildJsonObject { put("status", 200); put("body", Json.parseToJsonElement(reply)) }
        }, absent = setOf("provider-accounts-v1", "provider-use-v1", "provider-default-v1", "model-visibility-v1"))
        rule.setContent { OpenBotTheme(Appearance()) { OpenBotProviders(session, 0L, id = "claude") {} } }
        rule.onNodeWithTag("providers.key").performClick()
        rule.onNodeWithTag("provider.key.input").performTextInput("sample")
        rule.onNodeWithTag("provider.key.confirm").performClick()
        rule.runOnIdle { assertEquals(true, saved) }
    }
}
