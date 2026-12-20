package bot.openbot.nativeapp

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.common.LocalRowAnchors
import bot.openbot.nativeapp.ui.common.RowAnchors
import bot.openbot.nativeapp.ui.common.containerBackLayer
import bot.openbot.nativeapp.ui.common.rowAnchor
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ContainerBackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lateRowShrinksPageAndSurvivesDisposal() {
        val page = RowAnchors.Page()
        val anchors = RowAnchors().apply { this.page = page }
        var placed by mutableStateOf(false)
        var progress by mutableFloatStateOf(.4f)
        compose.setContent {
            Box(Modifier.size(200.dp).background(Color.Black).testTag("frame")) {
                Box(Modifier.fillMaxSize().onGloballyPositioned { page.coordinates = it }) {
                    CompositionLocalProvider(LocalRowAnchors provides anchors) {
                        if (placed) Box(Modifier.fillMaxWidth().height(40.dp).rowAnchor("nick", 0.dp, Color.Red))
                    }
                }
                Box(Modifier.fillMaxSize().containerBackLayer({ progress }, anchors, "nick").background(Color.Red))
            }
        }

        fun checkPage(bottom: Color) {
            val pixels = compose.onNodeWithTag("frame").captureToImage().toPixelMap()
            assertEquals(Color.Red, pixels[pixels.width / 2, pixels.height / 10])
            assertEquals(bottom, pixels[pixels.width / 2, pixels.height * 3 / 4])
        }
        checkPage(Color.Red)
        compose.runOnIdle { placed = true }
        compose.waitForIdle()
        compose.runOnIdle { progress = .45f }
        checkPage(Color.Red)
        compose.runOnIdle { placed = false }
        compose.waitForIdle()
        compose.runOnIdle { progress = .8f }
        checkPage(Color.Black)
        compose.runOnIdle { progress = 0f }
        checkPage(Color.Red)
    }
}
