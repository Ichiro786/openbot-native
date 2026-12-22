package bot.openbot.nativeapp.ui.settings

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ichiro786.openbotnative.data.openbot.connectorBrands
import java.io.FileNotFoundException
import java.util.Locale

private val brandId = Regex("[a-z0-9][a-z0-9-]{0,62}")
private val aliases = mapOf(
    "chatgpt" to "codex", "openai" to "codex", "anthropic" to "claude", "xai" to "grok",
    "googlecalendar" to "google-calendar", "googledrive" to "google-drive", "googledocs" to "google-docs",
    "googlesheets" to "google-sheets", "googleslides" to "google-slides",
    "githubcopilot" to "copilot", "github-copilot" to "copilot",
    "1password" to "onepassword", "proton-pass" to "protonpass",
)

internal fun String.brandKey(): String {
    val id = trim().lowercase(Locale.ROOT).removePrefix("connector:")
    val key = if (id.startsWith("app-") && id.endsWith("-mcp")) id.removePrefix("app-").removeSuffix("-mcp") else id
    return aliases[key] ?: key
}

internal fun brandAsset(id: String): String? = id.brandKey().takeIf(brandId::matches)?.let { "$it.webp" }

private val brandBitmaps = LruCache<String, ImageBitmap>(80)

@Composable
internal fun bundledBrandBitmap(id: String): ImageBitmap? {
    val assets = LocalContext.current.assets
    val path = brandAsset(id)
    return remember(assets, path) {
        path?.let {
            brandBitmaps.get(it) ?: try {
                assets.open("brands/$it").use { input -> BitmapFactory.decodeStream(input)?.asImageBitmap() }
                    ?.also { decoded -> brandBitmaps.put(it, decoded) }
            } catch (_: FileNotFoundException) { null }
        }
    }
}

@Composable
internal fun BrandLogo(id: String, label: String, size: Dp = 40.dp) {
    val connector = connectorBrands[id.brandKey()]
    if (connector != null) {
        ConnectorLogo(connector, size)
        return
    }
    val bitmap = bundledBrandBitmap(id)
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(size).clip(MaterialTheme.shapes.medium)
            .background(if (bitmap == null) scheme.secondaryContainer else Color(0xFFF5F6F7)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap == null) {
            Text(AppIconResolver.monogram(label), style = MaterialTheme.typography.titleMedium, color = scheme.onSecondaryContainer)
        } else {
            Image(bitmap, null, Modifier.fillMaxSize().padding(size * .15f))
        }
    }
}
