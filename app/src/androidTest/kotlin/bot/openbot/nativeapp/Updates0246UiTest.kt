package bot.openbot.nativeapp

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.protocol.ArtifactDraft
import bot.openbot.nativeapp.protocol.ChatArtifactCard
import bot.openbot.nativeapp.protocol.ChatDocumentCard
import bot.openbot.nativeapp.protocol.FailedReplyInfo
import bot.openbot.nativeapp.protocol.MessageRef
import bot.openbot.nativeapp.ui.chat.ArtifactCardView
import bot.openbot.nativeapp.ui.chat.ArtifactLiveRow
import bot.openbot.nativeapp.ui.chat.BubbleBody
import bot.openbot.nativeapp.ui.chat.DocumentCardView
import bot.openbot.nativeapp.ui.chat.FailedReplyCardView
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Updates0246UiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun artifactCardAndLiveRowRenderWithOpenAndMention() {
        val opened = mutableListOf<Pair<String, String>>()
        val mentioned = mutableListOf<MessageRef>()
        val card = ChatArtifactCard(
            id = "a0123456789abcdefghijk",
            title = "Release Roadmap",
            kind = "doc",
            format = "pm",
            version = 2,
            url = "https://artifacts.openbot.run/a0123456789abcdefghijk",
            change = "updated",
            note = "Added Android milestones",
            lines = listOf("Release Roadmap", "Phase 1", "Ship v1.1.0 to testers"),
            share = "link",
            updatedAt = 2_000L,
            raw = JsonObject(emptyMap()),
        )
        val draft = ArtifactDraft(
            action = "create",
            id = null,
            title = "Budget Calculator",
            kind = "app",
            lines = 85,
            section = "Controls",
            note = null,
        )
        rule.setContent {
            OpenBotTheme(Appearance()) {
                Column {
                    ArtifactLiveRow(draft, messages = null)
                    ArtifactCardView(
                        card = card,
                        onOpen = { url, title -> opened += url to title },
                        onMention = { mentioned += it },
                    )
                }
            }
        }
        rule.onNodeWithTag("chat.artifactLive").assertIsDisplayed()
        rule.onNodeWithText("Writing Budget Calculator").assertIsDisplayed()
        rule.onNodeWithTag("card.artifact").assertIsDisplayed()
        rule.onNodeWithText("Release Roadmap").assertIsDisplayed()
        rule.onNodeWithText("Added Android milestones").assertIsDisplayed()
        rule.onNodeWithTag("card.artifact.open").performClick()
        rule.onNodeWithTag("card.artifact.mention").performClick()
        rule.waitForIdle()
        assertEquals(listOf("https://artifacts.openbot.run/a0123456789abcdefghijk" to "Release Roadmap"), opened)
        assertEquals(1, mentioned.size)
        assertEquals("artifact", mentioned[0].kind)
    }

    @Test
    fun documentCardAccountCheckAndRefChipsRenderProperly() {
        var docOpened = false
        var docDownloaded = false
        val doc = ChatDocumentCard(
            botId = "b1",
            id = "d_1234567890ab",
            title = "Q1 Spend",
            kind = "sheet",
            bytes = 1024,
            rows = 4,
            columns = 2,
            lines = emptyList(),
            grid = listOf(listOf("Item", "Amount"), listOf("Cloud", "40")),
            updatedAt = 1_000L,
            version = 1,
            change = "created",
            raw = JsonObject(emptyMap()),
        )
        val failed = FailedReplyInfo(
            title = "Account verification needed",
            detail = "Verify this Google account to continue.",
            errorRef = "D-42",
            signIn = false,
            pickModel = false,
            resetsAt = null,
            retryAt = null,
            reason = "account_check",
            verifyUrl = "https://accounts.google.com/signin/continue",
        )
        val ref = MessageRef(kind = "artifact", id = "a1", label = "Release Roadmap")
        rule.setContent {
            OpenBotTheme(Appearance()) {
                Column {
                    DocumentCardView(
                        card = doc,
                        onOpen = { docOpened = true },
                        onDownload = { docDownloaded = true },
                    )
                    FailedReplyCardView(info = failed, onRetry = {}, onPickModel = null)
                    BubbleBody(
                        text = "Please review @Release Roadmap",
                        mine = true,
                        highlighted = false,
                        refs = listOf(ref),
                    )
                }
            }
        }
        rule.onNodeWithTag("card.document").assertIsDisplayed()
        rule.onNodeWithTag("card.document.open").performClick()
        rule.onNodeWithTag("card.document.download").performClick()
        rule.onNodeWithTag("card.failed.verify").assertIsDisplayed()
        rule.onNodeWithText("Verify").assertIsDisplayed()
        rule.onNodeWithTag("bubble.refChip", useUnmergedTree = true).assertIsDisplayed()
        rule.waitForIdle()
        assertEquals(true, docOpened)
        assertEquals(true, docDownloaded)
    }
}
