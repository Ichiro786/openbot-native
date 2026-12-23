package bot.openbot.nativeapp.ui.settings

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.protocol.PluginKind
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.protocol.siteIconBytes
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import io.github.ichiro786.openbotnative.data.openbot.connectorBrands
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.Collections

/** Pure resolution of `/api/site-icon` lookup parameters for any plugin/connector entry. */
object AppIconResolver {
    data class Query(val appSlug: String? = null, val domain: String? = null) {
        val cacheKey: String get() = when {
            !appSlug.isNullOrBlank() -> "app:${appSlug.trim().lowercase()}"
            !domain.isNullOrBlank() -> "domain:${domain.trim().lowercase()}"
            else -> ""
        }
    }

    fun extractHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching { URI(url.trim()).host?.removePrefix("www.")?.takeIf { it.contains('.') } }.getOrNull()
    }

    /** Primary and fallback `/api/site-icon` queries matching `server/routes/site-icon.ts`. */
    fun queriesFor(slug: String, domain: String?, kind: PluginKind, remoteUrl: String? = null): List<Query> {
        val cleanSlug = slug.removePrefix("mcp:").trim().lowercase()
        val cleanDomain = domain?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: extractHost(remoteUrl)
        return when (kind) {
            PluginKind.Composio -> listOfNotNull(
                Query(appSlug = cleanSlug).takeIf { cleanSlug.isNotBlank() },
                cleanDomain?.let { Query(domain = it) },
            )
            PluginKind.RemoteMcp, PluginKind.HostedMcp, PluginKind.NativeEmail, PluginKind.NativeX, PluginKind.NativeOnePassword -> listOfNotNull(
                cleanDomain?.let { Query(domain = it) },
                Query(appSlug = cleanSlug).takeIf { cleanSlug.isNotBlank() },
            )
            PluginKind.CustomMcp -> listOfNotNull(cleanDomain?.let { Query(domain = it) })
        }
    }

    fun monogram(label: String): String {
        val trimmed = label.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.first().uppercase()
    }
}

/** In-memory LRU cache + bounded-concurrency loader for server-proxied `/api/site-icon` PNGs. */
object AppIconCache {
    private val bitmaps = LruCache<String, ImageBitmap>(160)
    private val misses = Collections.synchronizedSet(HashSet<String>())
    private val gate = Semaphore(6)

    fun peek(key: String): ImageBitmap? = if (key.isEmpty()) null else bitmaps.get(key)

    fun isKnownMiss(key: String): Boolean = key.isNotEmpty() && misses.contains(key)

    fun clear() {
        bitmaps.evictAll()
        misses.clear()
    }

    suspend fun load(client: WorkspaceClient, queries: List<AppIconResolver.Query>): ImageBitmap? {
        for (q in queries) {
            val key = q.cacheKey
            if (key.isEmpty()) continue
            peek(key)?.let { return it }
            if (isKnownMiss(key)) continue
            val decoded = gate.withPermit {
                peek(key)?.let { return@withPermit it }
                val bytes = try {
                    client.siteIconBytes(appSlug = q.appSlug, domain = q.domain)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (bytes == null) {
                    misses.add(key)
                    null
                } else {
                    withContext(Dispatchers.Default) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                        var sample = 1
                        while (maxDim / sample > 128) sample *= 2
                        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                    }?.also { bitmaps.put(key, it) }
                }
            }
            if (decoded != null) return decoded
        }
        return null
    }
}

/**
 * Renders a real server-cached plugin/app icon (`/api/site-icon?app=...` or `?domain=...`)
 * with adaptive AMOLED/dark/light contrast backing, smooth crossfade, and graceful monogram/kind fallback.
 */
@Composable
fun PluginIcon(
    client: WorkspaceClient?,
    slug: String,
    label: String,
    kind: PluginKind,
    domain: String? = null,
    remoteUrl: String? = null,
    connected: Boolean = false,
    size: Dp = 42.dp,
    modifier: Modifier = Modifier,
) {
    if (slug.brandKey() in connectorBrands || bundledBrandBitmap(slug) != null) {
        Box(modifier) { BrandLogo(slug, label, size) }
        return
    }
    val scheme = MaterialTheme.colorScheme
    val dark = LocalOpenBot.current.dark
    val reducedMotion = LocalOpenBot.current.reducedMotion
    val queries = remember(slug, domain, kind, remoteUrl) { AppIconResolver.queriesFor(slug, domain, kind, remoteUrl) }
    val initial = remember(queries) { queries.firstNotNullOfOrNull { AppIconCache.peek(it.cacheKey) } }
    var bitmap by remember(slug, domain, kind) { mutableStateOf(initial) }

    LaunchedEffect(client, queries) {
        if (bitmap == null && client != null && queries.isNotEmpty()) {
            bitmap = AppIconCache.load(client, queries)
        }
    }

    val shape = RoundedCornerShape(if (size >= 52.dp) 18.dp else 13.dp)
    Crossfade(
        targetState = bitmap,
        animationSpec = tween(if (reducedMotion) 0 else 180),
        label = "plugin-icon",
        modifier = modifier.size(size),
    ) { bmp ->
        if (bmp != null) {
            // Soft light plate in dark/AMOLED themes keeps dark brand marks (GitHub, Notion, X, Linear) crisp.
            val plate = if (dark) Color(0xFFF3F4F6) else scheme.surfaceContainerLowest
            val rim = if (dark) Color.White.copy(alpha = 0.14f) else scheme.outlineVariant.copy(alpha = 0.5f)
            Box(
                Modifier.fillMaxSize().clip(shape).background(plate).border(0.75.dp, rim, shape).padding(if (size >= 52.dp) 9.dp else 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(bmp, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        } else {
            val bg = if (connected) scheme.primaryContainer else scheme.secondaryContainer
            val fg = if (connected) scheme.onPrimaryContainer else scheme.onSecondaryContainer
            Box(Modifier.fillMaxSize().clip(shape).background(bg), contentAlignment = Alignment.Center) {
                when (kind) {
                    PluginKind.NativeOnePassword -> Icon(Icons.Rounded.Key, null, tint = fg, modifier = Modifier.size(size * 0.48f))
                    PluginKind.NativeEmail -> Icon(Icons.Rounded.Mail, null, tint = fg, modifier = Modifier.size(size * 0.48f))
                    PluginKind.CustomMcp -> Icon(Icons.Rounded.Dns, null, tint = fg, modifier = Modifier.size(size * 0.48f))
                    else -> {
                        val letter = AppIconResolver.monogram(label)
                        if (letter.isNotEmpty()) {
                            Text(letter, style = if (size >= 52.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = fg)
                        } else {
                            Icon(Icons.Rounded.Extension, null, tint = fg, modifier = Modifier.size(size * 0.48f))
                        }
                    }
                }
            }
        }
    }
}
