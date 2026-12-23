package bot.openbot.nativeapp

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.data.Upload
import bot.openbot.nativeapp.ui.chat.ComposerBar
import bot.openbot.nativeapp.ui.chat.ComposerState
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A failed upload is never silent: it shows why, offers Retry, and holds Send until it is retried or removed. */
@RunWith(AndroidJUnit4::class)
class AttachmentUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun shareStreamsRequireReadableContentAndDeduplicateClipData() {
        val image = Uri.parse("content://photos/1")
        val file = Uri.parse("content://docs/2")
        val denied = Uri.parse("content://docs/3")
        val single = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, image)
        assertEquals(listOf(image), single.sharedStreams { true })
        val multiple = Intent(Intent.ACTION_SEND_MULTIPLE)
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(image, file))
        multiple.clipData = ClipData.newRawUri("image", image).apply { addItem(ClipData.Item(file)) }
        assertEquals(listOf(image, file), multiple.sharedStreams { true })
        multiple.clipData!!.addItem(ClipData.Item(denied))
        assertEquals(null, multiple.sharedStreams { it != denied })
        single.putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///private"))
        assertEquals(null, single.sharedStreams { true })
        multiple.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList((1..11).map { Uri.parse("content://docs/$it") }))
        assertEquals(null, multiple.sharedStreams { error("Reject oversized batches before checking grants") })
    }

    @Test
    fun failedUploadShowsWhyOffersRetryAndHoldsSend() = rule.explained("attachments") {
        val state = ComposerState()
        val retried = mutableListOf<String>()
        rule.setContent {
            OpenBotTheme(Appearance()) {
                Box(Modifier.fillMaxSize()) {
                    ComposerBar(
                        state, working = false, enabled = true, placeholder = "Message",
                        onSend = {}, onStop = {}, onPhotos = {}, onCamera = {}, onFiles = {}, onVoice = null,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        onRetryUpload = { retried += it.id },
                    )
                }
            }
        }
        rule.runOnUiThread {
            state.uploads += Upload("ok", "cat.jpg", "image/jpeg", 1_000, path = "uploads/cat.jpg", image = true, preview = ImageBitmap(8, 8))
            state.uploads += Upload("bad", "scan.heic", "image/heic", 2_000, failed = "Upload refused (413)", image = true, sourceUri = "content://test/scan")
        }
        rule.waitUntil(5_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("composer.uploadError")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("composer.uploadError").assertIsDisplayed()
        assertFalse("Send waits while an upload has failed", state.canSend)
        saveShot("60-upload-failed")

        rule.onNodeWithTag("composer.uploadRetry").performClick()
        assertEquals(listOf("bad"), retried)

        rule.runOnUiThread {
            val at = state.uploads.indexOfFirst { it.id == "bad" }
            state.uploads[at] = state.uploads[at].copy(failed = null, path = "uploads/scan.jpg", mime = "image/jpeg", name = "scan.jpg")
        }
        rule.waitUntil(5_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("composer.uploadError")).fetchSemanticsNodes().isEmpty() }
        assertTrue("Send is ready once every upload is in", state.canSend)
        saveShot("61-upload-retried")
        rule.onNodeWithTag("composer.preview.ok").performClick()
        rule.onNodeWithText("cat.jpg").assertIsDisplayed()
        rule.onNodeWithText("image/jpeg · ", substring = true).assertIsDisplayed()
        rule.onNode(hasContentDescription("cat.jpg") and hasAnyAncestor(isDialog()), useUnmergedTree = true)
            .assertIsDisplayed()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("cat.jpg").assertDoesNotExist()
        rule.runOnIdle { assertEquals(2, state.uploads.size) }
    }
}
