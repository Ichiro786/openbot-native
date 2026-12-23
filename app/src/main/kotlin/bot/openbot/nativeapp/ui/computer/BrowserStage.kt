package bot.openbot.nativeapp.ui.computer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.common.Haptic
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A picture of the page and the page's own size, which the host's pointer and scroll distances use. */
internal class BrowserPage(val image: ImageBitmap, val width: Int, val height: Int)

/**
 * The page covers the box, so there are never bars beside it. Zoom 1 is that cover; [minZoom] shows the whole page.
 * The pan moves the page's centre away from the box's centre.
 */
internal data class StageGeometry(val boxW: Float, val boxH: Float, val pageW: Float, val pageH: Float) {
    val cover = maxOf(boxW / pageW, boxH / pageH)
    val minZoom = minOf(boxW / pageW, boxH / pageH) / cover
    private val center = Offset(boxW / 2f, boxH / 2f)

    private fun reach(zoom: Float) = Offset(
        ((pageW * cover * zoom - boxW) / 2f).coerceAtLeast(0f), ((pageH * cover * zoom - boxH) / 2f).coerceAtLeast(0f))

    fun bounded(pan: Offset, zoom: Float): Offset {
        val r = reach(zoom)
        return Offset(pan.x.coerceIn(-r.x, r.x), pan.y.coerceIn(-r.y, r.y))
    }

    /** The page's top left corner in the box's top left corner. */
    fun start(zoom: Float): Offset = reach(zoom)

    fun topLeft(pan: Offset, zoom: Float): Offset =
        center + pan - Offset(pageW * cover * zoom / 2f, pageH * cover * zoom / 2f)

    /** Where a touch lands, as a fraction of the page; null beside it. */
    fun toPage(at: Offset, pan: Offset, zoom: Float): Offset? {
        val p = at - topLeft(pan, zoom)
        val x = p.x / (pageW * cover * zoom)
        val y = p.y / (pageH * cover * zoom)
        return if (x in 0f..1f && y in 0f..1f) Offset(x, y) else null
    }

    /** The pan that brings [point] (a fraction of the page) as near the middle of the box as the edges allow. */
    fun centred(point: Offset, zoom: Float): Offset =
        bounded(Offset((0.5f - point.x) * pageW, (0.5f - point.y) * pageH) * (cover * zoom), zoom)

    /** A finger's distance in the box as the page's own scroll distance. */
    fun scroll(delta: Offset, zoom: Float): Offset = -delta / (cover * zoom)

    fun zoomed(centroid: Offset, move: Offset, pan: Offset, from: Float, to: Float): Offset =
        bounded(centroid - center - (centroid - center - pan) * (to / from) + move, to)
}

internal fun browserPointer(action: String, p: Offset, clicks: Int = 1, delta: Offset = Offset.Zero): JsonObject = buildJsonObject {
    put("type", "pointer")
    put("action", action)
    put("button", "left")
    put("clickCount", clicks)
    put("x", p.x)
    put("y", p.y)
    put("deltaX", delta.x.coerceIn(-4096f, 4096f))
    put("deltaY", delta.y.coerceIn(-4096f, 4096f))
}

/**
 * The live page. Two fingers always zoom and move the picture. One finger moves a zoomed picture first; what is left
 * scrolls the page while [controlling], with momentum. A hold and drag selects, like a mouse. A tap without control
 * calls [onViewOnlyTap].
 */
@Composable
internal fun BrowserStage(page: BrowserPage, controlling: Boolean, dimmed: Boolean, description: String, haptic: (Int) -> Unit,
    send: (List<JsonObject>) -> Unit, onViewOnlyTap: () -> Unit, modifier: Modifier = Modifier) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf<Offset?>(null) }
    var mark by remember { mutableStateOf<Offset?>(null) }
    var lastPoint by remember { mutableStateOf<Offset?>(null) }
    val scope = rememberCoroutineScope()
    val sender by rememberUpdatedState(send)
    val viewOnly by rememberUpdatedState(onViewOnlyTap)
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val geometry = StageGeometry(constraints.maxWidth.toFloat().coerceAtLeast(1f), constraints.maxHeight.toFloat().coerceAtLeast(1f),
            page.width.toFloat(), page.height.toFloat())
        val shape by rememberUpdatedState(geometry)
        // The keyboard makes the box shorter. Keep the place that was tapped in view, it is usually the field being typed in.
        LaunchedEffect(geometry) {
            zoom = zoom.coerceIn(geometry.minZoom, 5f)
            val point = lastPoint
            pan = if (point != null && controlling) geometry.centred(point, zoom) else pan?.let { geometry.bounded(it, zoom) }
        }
        fun panNow() = pan ?: shape.start(zoom)
        Box(
            Modifier.fillMaxSize().testTag("browser.screen").semantics { contentDescription = description }
                .pointerInput(controlling) {
                    val slop = viewConfiguration.touchSlop
                    val hold = viewConfiguration.longPressTimeoutMillis
                    var fling: Job? = null
                    var lastTapAt = 0L
                    var lastTap = Offset.Zero
                    var owed = Offset.Zero
                    var sentAt = 0L
                    fun scroll(at: Offset, delta: Offset, now: Long, flush: Boolean = false) {
                        owed += delta
                        // One wheel step a frame is plenty, and a slow link must not queue hundreds.
                        if (owed == Offset.Zero || !flush && now - sentAt < 16) return
                        shape.toPage(at, panNow(), zoom)?.let { sender(listOf(browserPointer("wheel", it, delta = shape.scroll(owed, zoom)))) }
                        owed = Offset.Zero
                        sentAt = now
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fling?.cancel()
                        owed = Offset.Zero
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var scrolling = false
                        var pinched = false
                        var holding = false
                        var last = down.position
                        try {
                            while (true) {
                                val event = if (!scrolling && !pinched && !holding && controlling)
                                    withTimeoutOrNull(hold) { awaitPointerEvent() } else awaitPointerEvent()
                                if (event == null) {
                                    val at = shape.toPage(last, panNow(), zoom) ?: return@awaitEachGesture
                                    haptic(Haptic.LONG)
                                    holding = true
                                    sender(listOf(browserPointer("move", at), browserPointer("down", at)))
                                    continue
                                }
                                val pressed = event.changes.filter { it.pressed }
                                if (event.changes.any { it.isConsumed }) return@awaitEachGesture
                                if (pressed.isEmpty()) {
                                    event.changes.singleOrNull { it.id == down.id && it.changedToUp() }?.let { last = it.position }
                                    break
                                }
                                if (pressed.size > 1 && !holding) {
                                    pinched = true
                                    val next = (zoom * event.calculateZoom()).coerceIn(shape.minZoom, 5f)
                                    pan = shape.zoomed(event.calculateCentroid(useCurrent = true), event.calculatePan(), panNow(), zoom, next)
                                    zoom = next
                                    event.changes.forEach { it.consume() }
                                    continue
                                }
                                val change = pressed.first()
                                tracker.addPosition(change.uptimeMillis, change.position)
                                if (holding) {
                                    shape.toPage(change.position, panNow(), zoom)?.let { sender(listOf(browserPointer("move", it))) }
                                    change.consume()
                                } else if (!pinched) {
                                    val delta = if (scrolling) change.positionChange() else pastSlop(down.position, change.position, slop)
                                    if (scrolling || delta != Offset.Zero) {
                                        scrolling = true
                                        val before = panNow()
                                        val next = shape.bounded(before + delta, zoom)
                                        pan = next
                                        if (controlling) scroll(change.position, delta - (next - before), change.uptimeMillis)
                                        change.consume()
                                    }
                                }
                                last = change.position
                            }
                        } finally {
                            // Always let go of the page's mouse button, even when the gesture is taken away.
                            if (holding) shape.toPage(last, panNow(), zoom).let { sender(listOf(browserPointer("up", it ?: Offset(0.5f, 0.5f)))) }
                        }
                        when {
                            holding || pinched -> Unit
                            scrolling -> if (controlling) {
                                scroll(last, Offset.Zero, sentAt, flush = true)
                                val velocity = tracker.calculateVelocity()
                                var vx = velocity.x
                                var vy = velocity.y
                                if (hypot(vx, vy) > 600f) fling = scope.launch {
                                    var then = withFrameNanos { it }
                                    while (isActive && hypot(vx, vy) > 80f) {
                                        val now = withFrameNanos { it }
                                        val dt = (now - then) / 1e9f
                                        then = now
                                        scroll(last, Offset(vx * dt, vy * dt), now / 1_000_000)
                                        val decay = exp(-3.2f * dt)
                                        vx *= decay
                                        vy *= decay
                                    }
                                }
                            }
                            !controlling -> viewOnly()
                            else -> shape.toPage(last, panNow(), zoom)?.let { at ->
                                val now = System.currentTimeMillis()
                                val double = now - lastTapAt < 400 && (last - lastTap).getDistance() < 16.dp.toPx()
                                val clicks = if (double) 2 else 1
                                sender(listOf(browserPointer("move", at), browserPointer("down", at, clicks), browserPointer("up", at, clicks)))
                                haptic(Haptic.TAP)
                                lastPoint = at
                                lastTapAt = if (double) 0L else now
                                lastTap = last
                                mark = last
                                scope.launch { delay(220); if (mark == last) mark = null }
                            }
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val at = geometry.topLeft(geometry.bounded(pan ?: geometry.start(zoom), zoom), zoom)
                val scale = geometry.cover * zoom
                drawImage(page.image, dstOffset = IntOffset(at.x.roundToInt(), at.y.roundToInt()),
                    dstSize = IntSize((geometry.pageW * scale).roundToInt(), (geometry.pageH * scale).roundToInt()),
                    alpha = if (dimmed) 0.45f else 1f, filterQuality = FilterQuality.Medium)
                mark?.let { point ->
                    drawCircle(Color.Black.copy(alpha = 0.6f), 14.dp.toPx(), point, style = Stroke(4.dp.toPx()))
                    drawCircle(Color.White, 14.dp.toPx(), point, style = Stroke(2.dp.toPx()))
                }
            }
        }
    }
}
