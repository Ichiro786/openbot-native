package bot.openbot.nativeapp.ui.computer

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.rounded.Keyboard
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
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
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.Empty
import androidx.compose.ui.text.input.PasswordVisualTransformation
import bot.openbot.nativeapp.ui.common.GlassTopBar
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private data class BrowserTab(val id: String, val title: String, val url: String)

private suspend fun IntegrationSession.tabs(bot: String): List<BrowserTab> =
    call(Route("GET", "/v1/browser/tabs")).rows().filter { (it.text("ownerAgentId") ?: it.text("ownerBotId")) == bot }
        .map { BrowserTab(segment(it.string("id")), it.string("title"), it.string("url")) }

@Composable
internal fun requestedTakeover(session: IntegrationSession?, bot: String?): JsonObject? {
    val requests = session?.browserRequests?.collectAsStateWithLifecycle()?.value.orEmpty()
    if (bot == null || requests.isEmpty() || session?.offline != false) return null
    var now by remember(requests) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(requests, now) {
        val next = requests.map { it.text("expiresAt").millis() }.filter { it > now }.minOrNull()
        if (next != null) {
            kotlinx.coroutines.delay((next - System.currentTimeMillis()).coerceAtLeast(1))
            now = System.currentTimeMillis()
        }
    }
    return requests.firstOrNull { it.takeoverTab(bot, now) != null }
}

@Composable
internal fun OpenBotBrowser(ws: Workspace, botId: String, name: String, threadId: String?, startUrl: String?, takeControl: Boolean, back: () -> Unit) {
    val session by ws.integrations.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val focus = LocalFocusManager.current
    val request = requestedTakeover(session, botId)
    val requested = request?.text("tabId")
    val requestId = request?.get("requestId") as? JsonPrimitive
    var owner by remember(session, botId) { mutableStateOf<JsonPrimitive?>(null) }
    var tabs by remember(ws, botId, session) { mutableStateOf<List<BrowserTab>?>(null) }
    var selected by remember(ws, botId) { mutableStateOf<String?>(null) }
    var autoTake by remember(ws, botId) { mutableStateOf(takeControl) }
    val tab = tabs.orEmpty().find { it.id == (selected ?: requested) } ?: tabs?.firstOrNull()
    var address by remember(ws, botId, tab?.id, tab?.url) { mutableStateOf(tab?.url ?: startUrl.orEmpty()) }
    var preview by remember(session, tab?.id) { mutableStateOf<ImageBitmap?>(null) }
    var issue by remember(session, botId) { mutableStateOf<String?>(null) }
    var listError by remember(session, botId) { mutableStateOf<String?>(null) }
    var busy by remember(session, botId) { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var input by remember(session, tab?.id, refresh) { mutableStateOf<(suspend (JsonObject) -> Unit)?>(null) }
    var previewOnly by remember(session, tab?.id, refresh) { mutableStateOf(false) }
    var held by remember(session, botId) { mutableStateOf<String?>(null) }
    val holds = session?.browserHolds?.collectAsStateWithLifecycle()?.value.orEmpty()
    val controlling = held != null && held == tab?.id && held in holds && owner == requestId && held == requested
    val inUse = !controlling && tab?.id in holds
    LaunchedEffect(holds) { if (held !in holds) held = null }
    val ready = session != null && !busy && tabs != null && listError == null
    val canTake = requested != null && requested == tab?.id && ready && !inUse && input != null && preview != null && session?.absent?.contains("browser-user-control") == false
    var typing by remember(session, tab?.id, controlling) { mutableStateOf(false) }
    val showKeyboard = typing && controlling && input != null
    var text by remember(tab?.id, showKeyboard) { mutableStateOf("") }
    val scope = key(session) { rememberCoroutineScope() }
    val queue = remember(session, botId) { Mutex() }
    fun send(values: List<JsonObject>) {
        val live = input ?: return
        if (!controlling || busy) return
        scope.launch {
            try {
                queue.withLock {
                    val peer = session ?: return@withLock
                    val id = held ?: return@withLock
                    for (value in values) {
                        if (input !== live || id != tab?.id || id !in peer.browserHolds.value ||
                            requestId == null || peer.takeover(botId, id, requestId) == null) break
                        live(value)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { issue = "Browser input could not reach the server." }
        }
    }

    fun runCommand(block: suspend IntegrationSession.() -> Unit) {
        val peer = session ?: return
        if (busy) return
        busy = true
        issue = null
        scope.launch {
            try { queue.withLock { peer.block() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { issue = integrationError(e) }
            finally { busy = false }
        }
    }

    suspend fun IntegrationSession.release() {
        val id = held ?: return
        browserControl(id, false)
        held = null
    }

    fun take() {
        val id = tab?.id ?: return
        if (!canTake || requestId == null) return
        autoTake = false
        runCommand {
            if (takeover(botId, id, requestId) == null) return@runCommand
            browserControl(id, true)
            if (takeover(botId, id, requestId) == null) {
                browserControl(id, false)
                return@runCommand
            }
            owner = requestId
            selected = id
            held = id
        }
    }

    fun leave(complete: Boolean) {
        if (busy) return
        val id = held
        if (id == null) back() else runCommand {
            release()
            if (complete && requestId != null) completeBrowserRequest(botId, id, requestId)
            back()
        }
    }
    BackHandler(held != null || busy) { leave(false) }
    LaunchedEffect(held, requestId, requested, busy) {
        if (!busy && held != null && (owner != requestId || held != requested)) runCommand { release() }
    }
    LaunchedEffect(canTake, tab?.id, requested) {
        if (autoTake && canTake && requested == tab?.id) take()
    }
    LaunchedEffect(session, held) {
        val peer = session ?: return@LaunchedEffect
        val id = held ?: return@LaunchedEffect
        try { kotlinx.coroutines.awaitCancellation() }
        finally {
            if (held == id) withContext(kotlinx.coroutines.NonCancellable) {
                try { peer.browserControl(id, false) } catch (_: Exception) { /* Peer close also releases the tab. */ }
            }
        }
    }

    fun control(action: String, url: String? = null, target: String? = tab?.id) {
        if (!ready || action != "open" && target == null) return
        focus.clearFocus()
        runCommand {
            if (action == "open" || action == "close" && target == held) release()
            val body = buildJsonObject {
                if (action == "open") {
                    put("ownerAgentId", segment(botId))
                    put("ownerThreadId", threadId?.takeUnless { it.startsWith("AGENT:") })
                    put("focus", true)
                    put("url", url)
                } else {
                    put("tabId", target)
                    when (action) {
                        "back", "forward" -> put("direction", action)
                        "load" -> put("url", url)
                    }
                }
            }
            val path = if (action == "back" || action == "forward") "navigate" else action
            val result = call(Route("POST", "/v1/browser/$path"), body, write = true)
            if (action == "open") selected = result.obj().checked().string("id")
            refresh++
        }
    }

    LaunchedEffect(session, refresh) {
        val peer = session ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                try {
                    tabs = peer.tabs(botId)
                    listError = null
                    if (tabs.orEmpty().none { it.id == held }) held = null
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { listError = integrationError(e); break }
                delay(4_000)
            }
        }
    }
    LaunchedEffect(session, tab?.id, refresh) {
        val peer = session ?: return@LaunchedEffect
        val id = tab?.id ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                peer.browserView(id, { input = it; previewOnly = false }) { frame ->
                    preview = withContext(Dispatchers.Default) { decodeBrowserBitmap(frame.image) }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
            finally { input = null }
            previewOnly = true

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
    val url = remember(address) { browserUrl(address) }
    val canLoad = ready && !inUse && url != null && (tab == null || session?.absent?.contains("browser-navigation") == false)
    fun go() { if (canLoad) control(if (tab == null) "open" else "load", url) }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().testTag("browser")) {
        GlassTopBar("Browser", { leave(false) }, subtitle = name) {
            IconButton(onClick = { issue = null; refresh++ }, enabled = session != null && !busy) {
                Icon(Icons.Rounded.Refresh, "Refresh preview")
            }
        }
        if (!showKeyboard) {
            val strip = rememberLazyListState()
            LaunchedEffect(tab?.id) {
                val index = tabs.orEmpty().indexOfFirst { it.id == tab?.id }
                if (index >= 0) strip.scrollToItem(index)
            }
            LazyRow(state = strip, contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                items(tabs.orEmpty(), key = { it.id }) { entry ->
                    val title = entry.title.ifBlank { entry.url }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(tab?.id == entry.id, {
                            autoTake = false
                            runCommand { release(); selected = entry.id }
                        }, { Text(title, Modifier.widthIn(max = 160.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            enabled = ready && entry.id != held)
                        IconButton({ control("close", target = entry.id) }, enabled = ready && (entry.id !in holds || held == entry.id)) {
                            Icon(Icons.Rounded.Close, "Close $title")
                        }
                    }
                }
                item {
                    FilledTonalIconButton({ control("open", "https://duckduckgo.com/") }, enabled = ready) {
                        Icon(Icons.Rounded.Add, "New tab")
                    }
                }
            }
            OutlinedTextField(address, { address = it.take(2048) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                singleLine = true, label = { Text("Search or web address", maxLines = 1) }, shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { go() }),
                trailingIcon = {
                    IconButton({ go() }, enabled = canLoad) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Go") }
                })
            if (tab != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton({ control("back") }, enabled = ready && !inUse) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous page") }
                IconButton({ control("forward") }, enabled = ready && !inUse) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next page") }
                IconButton({ control("reload") }, enabled = ready && !inUse) { Icon(Icons.Rounded.Refresh, "Reload page") }
                FilledTonalIconButton({ typing = true }, enabled = controlling && input != null && ready) {
                    Icon(Icons.Rounded.Keyboard, "Type on page")
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val detail = issue ?: listError ?: when {
            session == null -> "Disconnected. Reconnect to use the browser."
            inUse -> "Another device is controlling this tab."
            previewOnly || session?.absent?.contains("browser-user-control") == true -> "Preview only. Live control is unavailable."
            else -> null
        }
        detail?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val frame = preview
            if (frame != null) {
                val currentFrame by rememberUpdatedState(frame)
                val gestures = if (!ready || input == null || !controlling) Modifier else Modifier
                    .pointerInput(tab?.id, input) {
                        fun point(at: Offset) = screenPoint(at, size.width.toFloat(), size.height.toFloat(),
                            currentFrame, 1f, Offset.Zero)
                        fun click(at: Offset, count: Int) {
                            val p = point(at) ?: return
                            text = ""
                            send((1..count).flatMap { n -> listOf(browserPointer("down", p, n), browserPointer("up", p, n)) })
                        }
                        detectTapGestures(onTap = { click(it, 1) }, onDoubleTap = { click(it, 2) })
                    }
                    .pointerInput(tab?.id, input) {
                        detectDragGestures { change, drag ->
                            val p = screenPoint(change.position, size.width.toFloat(), size.height.toFloat(),
                                currentFrame, 1f, Offset.Zero)
                            if (p != null) {
                                change.consume()
                                send(listOf(browserPointer("wheel", p, delta = -drag)))
                            }
                        }
                    }
                Image(frame, "Server browser", Modifier.fillMaxSize().then(gestures), contentScale = ContentScale.Fit)
            } else if (session == null) Empty("Browser offline", "Reconnect to open the server’s tabs.", action = {
                FilledTonalButton({ ws.retry() }) { Text("Reconnect") }
            }) else if (tabs?.isEmpty() == true) Empty("No tabs", "Search or enter a web address above.", action = {
                FilledTonalButton({ control("open", "https://duckduckgo.com/") }, enabled = ready) { Text("New tab") }
            }) else if (detail == null) LoadingIndicator()
        }
        if (showKeyboard) {
            val requester = remember { FocusRequester() }
            LaunchedEffect(Unit) { requester.requestFocus() }
            fun key(key: String) {
                send(browserKey(key))
                text = ""
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(28.dp)).padding(8.dp)) {
                OutlinedTextField(text, { next ->
                    if (next.length <= 512) {
                        send(browserEdit(text, next))
                        text = next
                    }
                }, Modifier.fillMaxWidth().focusRequester(requester), singleLine = true, enabled = ready,
                    label = { Text("Type on page") }, shape = RoundedCornerShape(24.dp),
                    trailingIcon = { IconButton({ typing = false }) { Icon(Icons.Rounded.Close, "Hide keyboard") } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Send,
                        autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onSend = { key("Enter") }))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for ((label, code) in listOf("Tab" to "Tab", "Esc" to "Escape", "⌫" to "Backspace", "Enter" to "Enter")) {
                        TextButton({ key(code) }, enabled = ready, contentPadding = PaddingValues(4.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            if (code == "Backspace") Icon(Icons.AutoMirrored.Rounded.Backspace, "Backspace")
                            else Text(label, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (tab != null && (controlling || requested == tab.id)) Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
            Button(onClick = { if (controlling) leave(true) else take() },
                enabled = if (controlling) !busy else canTake,
                modifier = Modifier.heightIn(min = 52.dp).testTag("browser.control"), shape = CircleShape) {
                Text(if (controlling) "Hand back" else "Take control", maxLines = 1)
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
