package bot.openbot.nativeapp.ui.computer

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.rounded.Keyboard
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassTopBar
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private data class BrowserTab(val id: String, val title: String, val url: String)

private suspend fun IntegrationSession.tabs(bot: String): List<BrowserTab> =
    call(Route("GET", "/v1/browser/tabs")).rows().filter { (it.text("ownerAgentId") ?: it.text("ownerBotId")) == bot }
        .map { BrowserTab(segment(it.string("id")), it.string("title"), it.string("url")) }

@Composable
internal fun OpenBotBrowser(ws: Workspace, botId: String, name: String, threadId: String?, startUrl: String?, back: () -> Unit) {
    val session by ws.integrations.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var tabs by remember(ws, botId) { mutableStateOf<List<BrowserTab>?>(null) }
    var selected by remember(ws, botId) { mutableStateOf<String?>(null) }
    val tab = tabs.orEmpty().find { it.id == selected } ?: tabs?.firstOrNull()
    var address by remember(ws, botId, tab?.url) { mutableStateOf(tab?.url ?: startUrl.orEmpty()) }
    var preview by remember(ws, botId, tab?.id) { mutableStateOf<ImageBitmap?>(null) }
    var issue by remember(ws, botId) { mutableStateOf<String?>(null) }
    var busy by remember(ws, botId) { mutableStateOf(false) }
    var input by remember(ws, botId, session, tab?.id) { mutableStateOf<(suspend (JsonObject) -> Unit)?>(null) }
    var typing by remember(ws, botId, tab?.id) { mutableStateOf(false) }
    var controlling by remember(ws, botId) { mutableStateOf(false) }
    fun send(vararg values: JsonObject) {
        val live = input ?: return
        scope.launch {
            try { values.forEach { live(it) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { issue = "Browser input could not reach the server." }
        }
    }
    var refresh by remember { mutableIntStateOf(0) }

    fun control(action: String, url: String? = null) {
        val peer = session ?: return
        if (busy) return
        busy = true
        issue = null
        scope.launch {
            try {
                val body = buildJsonObject {
                    if (action == "open") {
                        put("ownerAgentId", segment(botId))
                        put("ownerBotId", segment(botId))
                        put("ownerThreadId", threadId?.takeUnless { it.startsWith("AGENT:") })
                        put("focus", true)
                        put("url", url)
                    } else {
                        put("tabId", checkNotNull(tab).id)
                        when (action) {
                            "back", "forward" -> put("direction", action)
                            "load" -> put("url", url)
                        }
                    }
                }
                val path = if (action == "back" || action == "forward") "navigate" else action
                val result = peer.call(Route("POST", "/v1/browser/$path"), body, write = true)
                if (action == "open") selected = result.obj().checked().string("id")
                refresh++
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { issue = integrationError(e) }
            finally { busy = false }
        }
    }

    LaunchedEffect(session, refresh) {
        val peer = session ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                try {
                    tabs = peer.tabs(botId)
                    issue = null
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { issue = integrationError(e); break }
                delay(4_000)
            }
        }
    }
    LaunchedEffect(session, tab?.id, refresh) {
        val peer = session ?: return@LaunchedEffect
        val id = tab?.id ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                peer.browserView(id, { input = it }) { frame ->
                    preview = withContext(Dispatchers.Default) { decodeBrowserBitmap(frame.image) }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
            finally { input = null }

            while (isActive) {
                try {
                    val result = peer.call(Route("POST", "/v1/browser/preview"), ref("tabId", id)).obj()
                    val data = result.string("dataUrl")
                    preview = withContext(Dispatchers.Default) {
                        val match = Regex("^data:image/(?:webp|png|jpeg);base64,").find(data)
                        if (match == null || data.length > 2_800_000) malformed()
                        val bytes = Base64.decode(data.substring(match.range.last + 1), Base64.DEFAULT)
                        decodeBrowserBitmap(bytes) ?: malformed()
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { issue = "Preview unavailable."; break }
                delay(2_000)
            }
        }
    }
    val url = address.trim().let { raw ->
        val candidate = when {
            raw.isEmpty() -> ""
            raw.contains("://") -> raw
            raw.contains('.') && !raw.contains(' ') -> "https://$raw"
            else -> "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(raw, "UTF-8")
        }
        candidate.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().testTag("browser")) {
        GlassTopBar("Browser", back, subtitle = name) {
            IconButton(onClick = { refresh++ }, enabled = session != null) { Icon(Icons.Rounded.Refresh, "Refresh preview") }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tabs.orEmpty(), key = { it.id }) { entry ->
                FilterChip(tab?.id == entry.id, { selected = entry.id }, { Text(entry.title.ifBlank { entry.url }, maxLines = 1) })
            }
        }
        OutlinedTextField(address, { address = it.take(2048) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            singleLine = true, label = { Text("Search or web address") }, shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { if (url != null) control(if (tab == null) "open" else "load", url.toString()) }),
            trailingIcon = {
                IconButton({ control(if (tab == null) "open" else "load", url.toString()) }, enabled = url != null && !busy && session != null) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Go")
                }
            })
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ control("back") }, enabled = tab != null && session != null && !busy) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous page")
            }
            IconButton({ control("forward") }, enabled = tab != null && session != null && !busy) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next page")
            }
            IconButton({ control("reload") }, enabled = tab != null && session != null && !busy) { Icon(Icons.Rounded.Refresh, "Reload page") }
            Spacer(Modifier.weight(1f))
            IconButton({ controlling = true; typing = !typing }, enabled = input != null) { Icon(Icons.Rounded.Keyboard, "Type on page") }
            IconButton({ control("open", url?.toString() ?: "https://duckduckgo.com/") }, enabled = session != null && !busy) { Icon(Icons.Rounded.Add, "Open new tab") }
            IconButton({ control("close") }, enabled = tab != null && session != null && !busy) { Icon(Icons.Rounded.Close, "Close tab") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val detail = issue ?: if (session == null) "Waiting for server" else null
        detail?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val frame = preview
            if (frame != null) {
                val currentFrame by rememberUpdatedState(frame)
                val gestures = if (input == null || !controlling) Modifier else Modifier
                    .pointerInput(tab?.id) {
                        fun point(at: Offset) = screenPoint(at, size.width.toFloat(), size.height.toFloat(),
                            currentFrame, 1f, Offset.Zero)
                        fun click(at: Offset, count: Int) {
                            val p = point(at) ?: return
                            send(browserPointer("down", p, count), browserPointer("up", p, count))
                        }
                        detectTapGestures(onTap = { click(it, 1) }, onDoubleTap = { click(it, 2) })
                    }
                    .pointerInput(tab?.id) {
                        detectDragGestures { change, drag ->
                            val p = screenPoint(change.position, size.width.toFloat(), size.height.toFloat(),
                                currentFrame, 1f, Offset.Zero)
                            if (p != null) {
                                change.consume()
                                send(browserPointer("wheel", p, delta = -drag))
                            }
                        }
                    }
                Image(frame, "Server browser", Modifier.fillMaxSize().then(gestures), contentScale = ContentScale.Fit)
            } else if (tabs?.isEmpty() == true) Empty("No tabs", "Enter a web address to open a tab on the server.")
            else if (detail == null && session != null) CircularProgressIndicator()
        }
        if (typing && controlling) {
            var text by remember(tab?.id) { mutableStateOf("") }
            fun key(name: String, code: String = "") = buildJsonObject {
                put("type", "key"); put("action", "down"); put("key", name); put("code", code); put("text", "")
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(28.dp)).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(text, { next ->
                    val added = next.removePrefix(text)
                    if (next.length < text.length) send(key("Backspace", "Backspace"))
                    added.codePoints().toArray().forEach { code -> send(buildJsonObject {
                        put("type", "key"); put("action", "char"); put("text", String(Character.toChars(code))); put("key", ""); put("code", "")
                    }) }
                    text = next.take(512)
                }, Modifier.weight(1f), singleLine = true, label = { Text("Type on page") }, shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onSend = { send(key("Enter", "Enter")); text = "" }))
                FilledTonalButton(onClick = { send(key("Tab", "Tab")) }) { Text("Tab") }
                FilledTonalButton(onClick = { send(key("Escape", "Escape")) }) { Text("Esc") }
                FilledTonalButton(onClick = { send(key("Enter", "Enter")); text = "" }) { Text("↵") }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
            if (controlling) Button(onClick = { controlling = false; typing = false; back() },
                modifier = Modifier.fillMaxWidth(0.72f).height(56.dp), shape = CircleShape) { Text("Hand back to $name") }
            else Button(onClick = { controlling = true }, enabled = tab != null,
                modifier = Modifier.fillMaxWidth(0.72f).height(56.dp), shape = CircleShape) { Text(if (tab == null) "Open a tab to take control" else "Take control") }
        }
        if (false) {
            var text by remember { mutableStateOf("") }
            GlassDialog("Type on page", { typing = false }, DialogAction("Send", enabled = text.isNotEmpty() && input != null) {
                typing = false
                val keys = text.codePoints().toArray().map { code ->
                    buildJsonObject {
                        put("type", "key")
                        put("action", "char")
                        put("text", String(Character.toChars(code)))
                        put("key", "")
                        put("code", "")
                    }
                }
                send(*keys.toTypedArray())
            }, DialogAction("Cancel") { typing = false }) {
                OutlinedTextField(text, { text = it.take(512) }, label = { Text("Text") }, singleLine = true)
            }
        }
    }
}

private fun browserPointer(action: String, p: Offset, clicks: Int = 1, delta: Offset = Offset.Zero) = buildJsonObject {
    put("type", "pointer")
    put("action", action)
    put("button", "left")
    put("clickCount", clicks)
    put("x", p.x)
    put("y", p.y)
    put("deltaX", delta.x.coerceIn(-4096f, 4096f))
    put("deltaY", delta.y.coerceIn(-4096f, 4096f))
}

private fun decodeBrowserBitmap(bytes: ByteArray): ImageBitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth !in 1..4096 || options.outHeight !in 1..4096) return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}
