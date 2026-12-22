package bot.openbot.nativeapp.ui.settings

import io.github.ichiro786.openbotnative.data.openbot.connectorLabels
import io.github.ichiro786.openbotnative.data.openbot.connectorBrands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BrandLogoTest {
    private val assets = File("src/main/assets/brands")

    @Test fun providerAndConnectorIdsResolveToBundledArtwork() {
        val providers = """
            codex chatgpt openai claude grok xai opencode antigravity gemini cursor
            cline pi muse inception deepseek openrouter hermes acp kimi devin copilot mistral sunra higgsfield openbot
        """.trimIndent().split(Regex("\\s+"))
        requireArtwork(providers)
        connectorLabels.keys.forEach {
            val brand = connectorBrands["connector:$it".brandKey()]
            assertTrue("Missing bundled vector for $it", brand != null && connectorMark(brand.logo) != null)
        }
    }

    @Test fun everyCatalogListingResolvesToBundledArtwork() {
        val ids = checkNotNull(javaClass.getResourceAsStream("/openbot-plugin-logo-ids.txt"))
            .bufferedReader().use { it.readLines() }
        assertTrue(ids.size >= 267)
        requireArtwork(ids + ids.map { "app-$it-mcp" })
        requireArtwork(listOf("todoist", "ticktick", "trello", "gmail", "googlecalendar", "googledrive", "googledocs"))
    }

    @Test fun unknownIdsDoNotResolveToArtworkAndCannotAddressOtherAssets() {
        assertFalse(File(assets, brandAsset("my-custom-provider").orEmpty()).isFile)
        assertEquals(null, brandAsset("../bloub/forme-cercle"))
    }

    private fun requireArtwork(ids: Collection<String>) {
        val missing = ids.filter {
            val file = brandAsset(it)?.let { path -> File(assets, path) }
            file == null || !file.isFile || file.length() < 100
        }
        assertTrue("Missing bundled brand artwork: $missing", missing.isEmpty())
    }
}
