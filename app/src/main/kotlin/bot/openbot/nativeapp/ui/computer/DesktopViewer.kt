package bot.openbot.nativeapp.ui.computer

import bot.openbot.nativeapp.protocol.desktopLease
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeoutOrNull
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.protocol.ComputerFrameItem
import bot.openbot.nativeapp.protocol.DirectTransport
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.RfbProtocol
import bot.openbot.nativeapp.protocol.RfbSession
import bot.openbot.nativeapp.protocol.RfbStatus
import bot.openbot.nativeapp.protocol.computerFrames
import bot.openbot.nativeapp.protocol.desktopScreenshot
import bot.openbot.nativeapp.protocol.forBot
import bot.openbot.nativeapp.protocol.joinDesktop
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Loading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

private fun decodeFrame(base64: String?): ImageBitmap? {
    if (base64.isNullOrBlank()) return null
    val cleaned = base64.substringAfter("base64,", base64)
    val bytes = runCatching { Base64.decode(cleaned, Base64.DEFAULT) }.getOrNull() ?: return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}

// Cancel directly on STOP, even when the window no longer delivers composition frames.
@Composable
private fun VisibleEffect(vararg keys: Any?, block: suspend CoroutineScope.() -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, *keys) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED, block)
    }
}

@Composable
fun DesktopViewerScreen(model: AppModel, botId: String?, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return Loading(Modifier.fillMaxSize())
    if (ws.isOpenBot) return ServerScreen(ws, onBack)

    var computers by remember(ws) { mutableStateOf<List<ComputerFrameItem>>(emptyList()) }
    var selectedId by remember(ws, botId) { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var showTrackpad by remember { mutableStateOf(true) }
    var showKeyboard by remember { mutableStateOf(false) }
    var typeBuffer by remember { mutableStateOf("") }
    var ctrlHeld by remember { mutableStateOf(false) }
    var altHeld by remember { mutableStateOf(false) }
    var cursorNorm by remember { mutableStateOf(Offset(0.5f, 0.5f)) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 4f)
        offset = if (scale <= 1f) Offset.Zero else offset + panChange
    }

    val client = ws.client
    VisibleEffect(reload, client) {
        if (client == null) {
            error = "${ws.saved.shown} isn't connected"; loading = false; return@VisibleEffect
        }
        val versions = mutableMapOf<String, String>()
        while (true) {
            try {
                val snap = client.computerFrames(versions)
                val merged = snap.computers.map { fresh ->
                    fresh.version?.let { versions[fresh.id] = it }
                    if (fresh.imageBase64 != null) fresh
                    else computers.firstOrNull { it.id == fresh.id }?.let { prev -> fresh.copy(imageBase64 = prev.imageBase64) } ?: fresh
                }
                computers = merged
                error = if (!snap.configured) "No desktop or VM computer is configured on ${ws.saved.shown}." else null
                loading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = when (e) {
                    is HttpError -> (e.answer as? JsonObject)?.str("error") ?: "Workspace answered ${e.status}"
                    else -> e.message ?: "Couldn't load computer screen"
                }
                loading = false
                break
            }
            delay(2_000)
        }
    }

    val selected = computers.firstOrNull { it.id == selectedId } ?: computers.forBot(botId)
    val active = selected ?: computers.firstOrNull()
    val direct = client?.transport as? DirectTransport
    // A fallback preview must not silently connect input to an unrelated bot.
    val desktopBot = if (botId == null || selected != null) active?.desktopBotId(botId) else null
    val connectionKeys = arrayOf(client, active?.id, desktopBot, reload)
    var rfbStatus by remember(*connectionKeys) { mutableStateOf<RfbStatus>(RfbStatus.Disconnected) }
    var connection by remember(*connectionKeys) { mutableStateOf<RfbSession?>(null) }
    VisibleEffect(*connectionKeys) {
        if (client == null || direct == null || desktopBot == null) return@VisibleEffect
        rfbStatus = RfbStatus.Connecting
        val lease = java.util.UUID.randomUUID().toString()
        try {
            check(client.desktopLease(desktopBot, lease, "take")) { "Another viewer holds control" }
            coroutineScope {
                launch {
                    while (true) {
                        delay(20_000)
                        check(client.desktopLease(desktopBot, lease, "check")) { "Control expired" }
                    }
                }
                val target = client.joinDesktop(desktopBot)
                val session = direct.desktopSession(target, desktopBot, lease) { if (isActive) rfbStatus = it }
                connection = session
                try {
                    session.connect()
                    awaitCancellation()
                } finally {
                    connection = null
                    rfbStatus = RfbStatus.Disconnected
                    session.close()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = ((e as? HttpError)?.answer as? JsonObject)?.str("error")
            rfbStatus = RfbStatus.Failed(reason ?: "Could not keep control. Retry when the desktop is available.")
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(3_000) { runCatching { client.desktopLease(desktopBot, lease, "release") } }
            }
        }
    }

    val ready = rfbStatus as? RfbStatus.Ready
    var frameBitmap by remember(ws, active?.id, desktopBot) { mutableStateOf<ImageBitmap?>(null) }
    var hasScreen by remember(connection, ready) { mutableStateOf(false) }
    // Map captures pause under human control and can show a different team member's screen.
    if (ready != null && client != null && desktopBot != null) {
        VisibleEffect(connection, ready, client, desktopBot) {
            if (connection?.isReady != true) return@VisibleEffect
            var previous: String? = null
            while (true) {
                val decoded = try {
                    val image = client.desktopScreenshot(desktopBot)
                    withContext(Dispatchers.Default) {
                        if (previous != null && previous == image) frameBitmap
                        else decodeFrame(image)?.also { previous = image }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) { null }
                if (decoded != null) frameBitmap = decoded
                hasScreen = decoded != null
                delay(2_000)
            }
        }
    } else {
        LaunchedEffect(ws, active?.id, desktopBot, active?.imageBase64) {
            val decoded = withContext(Dispatchers.Default) { decodeFrame(active?.imageBase64) }
            if (decoded != null) frameBitmap = decoded
        }
    }

    val rfbSession = connection.takeIf { hasScreen }
    val width = (ready?.width ?: frameBitmap?.width ?: active?.width ?: 1).coerceAtLeast(1)
    val height = (ready?.height ?: frameBitmap?.height ?: active?.height ?: 1).coerceAtLeast(1)
    fun remoteX() = (cursorNorm.x * width).toInt().coerceIn(0, width - 1)
    fun remoteY() = (cursorNorm.y * height).toInt().coerceIn(0, height - 1)

    val inputLabel = when (val st = rfbStatus) {
        is RfbStatus.Ready -> if (hasScreen) "RFB input connected" else "View only (waiting for screen)"
        RfbStatus.Connecting -> "Connecting RFB input…"
        is RfbStatus.Failed -> "View only (${st.reason})"
        RfbStatus.Disconnected -> if (direct == null) "View only (direct connection required)" else "View only"
    }

    Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding().testTag("desktop.viewer")) {
        GlassTopBar(active?.label ?: "Computer screen", onBack, subtitle = inputLabel) {
            IconButton(enabled = rfbSession != null, onClick = { showKeyboard = !showKeyboard }) { Icon(Icons.Rounded.Keyboard, "Toggle keyboard") }
            IconButton(enabled = rfbSession != null, onClick = { showTrackpad = !showTrackpad }) { Icon(Icons.Rounded.Mouse, "Toggle trackpad") }
            IconButton(onClick = { reload++ }) { Icon(Icons.Rounded.Refresh, "Refresh") }
        }
        if (computers.size > 1 || (active != null && selected == null && botId != null)) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(computers, key = { it.id }) { comp ->
                    FilterChip(selected = comp.id == active?.id && (selected != null || botId == null), onClick = { selectedId = comp.id }, label = { Text(comp.label) })
                }
            }
        }
        when {
            loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            error != null && active == null -> Empty("Computer screen unavailable", error!!, Modifier.fillMaxWidth()) {
                TextButton(onClick = { reload++ }) { Text("Try again") }
            }
            else -> {
                Box(
                    Modifier.weight(1f).fillMaxWidth().padding(12.dp)
                        .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .transformable(transform)
                        // A tap on the screen itself clicks exactly there: undo the zoom and pan, then the letterboxing.
                        .pointerInput(rfbSession, width, height) {
                            detectTapGestures(
                                onTap = { pos -> screenPoint(pos, size.width.toFloat(), size.height.toFloat(), frameBitmap, scale, offset)?.let { cursorNorm = it; rfbSession?.click(remoteX(), remoteY(), right = false) } },
                                onLongPress = { pos -> screenPoint(pos, size.width.toFloat(), size.height.toFloat(), frameBitmap, scale, offset)?.let { cursorNorm = it; rfbSession?.click(remoteX(), remoteY(), right = true) } },
                            )
                        }
                        .testTag("desktop.screen"),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = frameBitmap
                    if (bmp != null) {
                        Image(
                            bmp,
                            contentDescription = "Remote computer screen",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                scaleX = scale; scaleY = scale
                                translationX = offset.x; translationY = offset.y
                            },
                        )
                    } else {
                        Text("Waiting for frame from ${active?.label ?: "computer"}…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (showKeyboard && rfbSession != null) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = ctrlHeld, onClick = { ctrlHeld = !ctrlHeld }, label = { Text("Ctrl") })
                            FilterChip(selected = altHeld, onClick = { altHeld = !altHeld }, label = { Text("Alt") })
                            OutlinedButton(onClick = { rfbSession?.pressKey(RfbProtocol.KEY_ESCAPE, ctrlHeld, altHeld) }) { Text("Esc") }
                            OutlinedButton(onClick = { rfbSession?.pressKey(RfbProtocol.KEY_TAB, ctrlHeld, altHeld) }) { Text("Tab") }
                            OutlinedButton(onClick = { rfbSession?.pressKey(RfbProtocol.KEY_RETURN, ctrlHeld, altHeld) }) { Text("Enter") }
                            OutlinedButton(onClick = { rfbSession?.pressKey(RfbProtocol.KEY_BACKSPACE, ctrlHeld, altHeld) }) { Text("Bksp") }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = typeBuffer,
                                onValueChange = { typeBuffer = it },
                                modifier = Modifier.weight(1f).testTag("desktop.textInput"),
                                placeholder = { Text("Type text to send…") },
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            IconButton(
                                enabled = typeBuffer.isNotEmpty(),
                                onClick = {
                                    rfbSession?.typeText(typeBuffer)
                                    typeBuffer = ""
                                },
                            ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send text") }
                        }
                    }
                }
                if (showTrackpad && rfbSession != null) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                            .clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier.fillMaxWidth().height(104.dp)
                                .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                                .pointerInput(rfbSession, width, height) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        if (size.width > 0 && size.height > 0) {
                                            val nx = (cursorNorm.x + dragAmount.x / size.width).coerceIn(0f, 1f)
                                            val ny = (cursorNorm.y + dragAmount.y / size.height).coerceIn(0f, 1f)
                                            cursorNorm = Offset(nx, ny)
                                            rfbSession?.move(remoteX(), remoteY())
                                        }
                                    }
                                }
                                .pointerInput(rfbSession, width, height) {
                                    detectTapGestures(
                                        onTap = { rfbSession?.click(remoteX(), remoteY(), right = false) },
                                        onLongPress = { rfbSession?.click(remoteX(), remoteY(), right = true) },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "Trackpad · (${remoteX()}, ${remoteY()}) · tap to click, drag to move",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { rfbSession?.click(remoteX(), remoteY(), right = false) }, modifier = Modifier.weight(1f)) { Text("Click") }
                            OutlinedButton(onClick = { rfbSession?.click(remoteX(), remoteY(), right = true) }, modifier = Modifier.weight(1f)) { Text("Right") }
                            IconButton(onClick = { rfbSession?.scroll(remoteX(), remoteY(), up = true) }) { Icon(Icons.Rounded.KeyboardArrowUp, "Scroll up") }
                            IconButton(onClick = { rfbSession?.scroll(remoteX(), remoteY(), up = false) }) { Icon(Icons.Rounded.KeyboardArrowDown, "Scroll down") }
                        }
                    }
                }
            }
        }
    }
}


/**
 * Where a tap at [at] in a box of [boxW] x [boxH] lands on the remote screen, as a fraction of its width and height:
 * the view's zoom ([scale] about the centre) and pan ([offset]) are undone, then the Fit letterboxing. Null outside
 * the picture.
 */
internal fun screenPoint(at: Offset, boxW: Float, boxH: Float, frame: ImageBitmap?, scale: Float, offset: Offset): Offset? =
    frame?.let { screenPoint(at, boxW, boxH, it.width, it.height, scale, offset) }

internal fun screenPoint(at: Offset, boxW: Float, boxH: Float, frameW: Int, frameH: Int, scale: Float, offset: Offset): Offset? {
    if (boxW <= 0f || boxH <= 0f || frameW <= 0 || frameH <= 0) return null
    val center = Offset(boxW / 2f, boxH / 2f)
    val p = (at - center - offset) / scale + center
    val fit = minOf(boxW / frameW, boxH / frameH)
    val left = (boxW - frameW * fit) / 2f
    val top = (boxH - frameH * fit) / 2f
    val x = (p.x - left) / (frameW * fit)
    val y = (p.y - top) / (frameH * fit)
    return if (x in 0f..1f && y in 0f..1f) Offset(x, y) else null
}
