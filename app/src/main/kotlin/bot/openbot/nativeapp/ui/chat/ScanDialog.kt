package bot.openbot.nativeapp.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import bot.openbot.nativeapp.data.Corner
import bot.openbot.nativeapp.data.ScanPage
import bot.openbot.nativeapp.data.findPage
import bot.openbot.nativeapp.data.pageSize
import bot.openbot.nativeapp.data.scanPdf
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.editors.ChoiceChips
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.hypot

private enum class Look(val label: String) { Document("Document"), Gray("Gray"), Photo("Photo") }

private val wholePhoto = listOf(Corner(0f, 0f), Corner(1f, 0f), Corner(1f, 1f), Corner(0f, 1f))
private val inset = listOf(Corner(0.08f, 0.08f), Corner(0.92f, 0.08f), Corner(0.92f, 0.92f), Corner(0.08f, 0.92f))

/**
 * Turns photos of paper into a PDF: the page is found, its corners can be moved, and it is flattened and brightened.
 * [photo] is the newest shot. [another] takes one more, and [done] gets the finished file.
 */
@Composable
internal fun ScanDialog(photo: Uri, dismiss: () -> Unit, another: () -> Unit, done: (File) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pages by remember { mutableStateOf<List<ScanPage>>(emptyList()) }
    var shot by remember { mutableStateOf<Bitmap?>(null) }
    var corners by remember { mutableStateOf(inset) }
    var look by remember { mutableStateOf(Look.Document) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(photo) {
        shot = null; problem = null
        try {
            val read = withContext(Dispatchers.Default) { readPhoto(context, photo).let { it to (sheetIn(it) ?: inset) } }
            corners = read.second; shot = read.first
        } catch (e: CancellationException) { throw e } catch (_: Exception) { problem = "Couldn't read this photo. Take it again." }
    }
    fun finish(next: (List<ScanPage>) -> Unit) {
        val source = shot ?: return next(pages)
        busy = true; problem = null
        scope.launch {
            try {
                val page = withContext(Dispatchers.Default) { flatten(source, corners, look) }
                pages = pages + page
                shot = null
                next(pages)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { problem = "Couldn't make the page. Try again." } finally { busy = false }
        }
    }
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize().testTag("scan"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                GlassTopBar("Scan", dismiss, subtitle = if (pages.isEmpty()) "Drag the corners to the edges of the page" else "Page ${pages.size + 1}")
                Box(Modifier.weight(1f).fillMaxWidth().padding(20.dp), Alignment.Center) {
                    val source = shot
                    if (source != null) PageEditor(source, corners) { corners = it } else if (pages.isNotEmpty()) Text(if (pages.size == 1) "1 page ready" else "${pages.size} pages ready", style = MaterialTheme.typography.titleLarge)
                    else if (problem == null) LoadingIndicator()
                }
                problem?.let { Text(it, Modifier.padding(horizontal = 20.dp), MaterialTheme.colorScheme.error) }
                ChoiceChips(Look.entries.map { it to it.label }, look, !busy) { look = it }
                Row(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(12.dp)) {
                    OutlinedButton({ if (problem != null && shot == null) another() else finish { another() } }, Modifier.weight(1f).testTag("scan.more"), enabled = !busy && (shot != null || problem != null || pages.isNotEmpty())) { Text(if (shot == null && problem != null) "Take again" else "Add a page") }
                    Button({
                        finish { all ->
                            scope.launch {
                                busy = true
                                try {
                                    done(withContext(Dispatchers.IO) {
                                        val name = "Scan ${java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.ROOT).format(java.util.Date())}.pdf"
                                        File(File(context.cacheDir, "camera").apply { mkdirs() }, name).apply { writeBytes(scanPdf(all)) }
                                    })
                                } catch (e: CancellationException) { throw e } catch (_: Exception) { problem = "Couldn't save the scan. Check the free space." } finally { busy = false }
                            }
                        }
                    }, Modifier.weight(1f).testTag("scan.done"), enabled = !busy && (shot != null || pages.isNotEmpty())) { Text(if (busy) "Working…" else "Attach PDF") }
                }
            }
        }
    }
}

@Composable
private fun PageEditor(photo: Bitmap, corners: List<Corner>, change: (List<Corner>) -> Unit) {
    val picture = remember(photo) { photo.asImageBitmap() }
    val tint = MaterialTheme.colorScheme.primary
    val now by androidx.compose.runtime.rememberUpdatedState(corners)
    Box(Modifier.aspectRatio(photo.width / photo.height.toFloat())) {
        Image(picture, "Photo of the page", Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize().testTag("scan.corners").semantics { contentDescription = "Page corners. Drag one to move it" }.pointerInput(photo) {
            var held = -1
            detectDragGestures(
                onDragStart = { at -> held = now.indices.minBy { hypot(now[it].x * size.width - at.x, now[it].y * size.height - at.y) } },
                onDragEnd = { held = -1 }, onDragCancel = { held = -1 },
            ) { event, drag ->
                event.consume()
                if (held >= 0) change(now.mapIndexed { index, corner ->
                    if (index != held) corner else Corner((corner.x + drag.x / size.width).coerceIn(0f, 1f), (corner.y + drag.y / size.height).coerceIn(0f, 1f))
                })
            }
        }) {
            val points = corners.map { Offset(it.x * size.width, it.y * size.height) }
            val outline = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }
            drawPath(outline, tint.copy(alpha = 0.18f))
            drawPath(outline, tint, style = Stroke(2.dp.toPx()))
            points.forEach { drawCircle(tint, 11.dp.toPx(), it); drawCircle(androidx.compose.ui.graphics.Color.White, 6.dp.toPx(), it) }
        }
    }
}

private fun readPhoto(context: Context, uri: Uri): Bitmap {
    val bytes = checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }
    return checkNotNull(photoFrom(bytes))
}

private fun sheetIn(photo: Bitmap): List<Corner>? {
    val wide = 160; val tall = (160f * photo.height / photo.width).toInt().coerceIn(40, 640)
    val small = Bitmap.createScaledBitmap(photo, wide, tall, true)
    val pixels = IntArray(wide * tall)
    small.getPixels(pixels, 0, wide, 0, 0, wide, tall)
    if (small !== photo) small.recycle()
    return findPage(IntArray(pixels.size) { at -> val c = pixels[at]; ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 }, wide, tall)
}

private fun flatten(photo: Bitmap, corners: List<Corner>, look: Look): ScanPage {
    val (wide, tall) = pageSize(corners, photo.width, photo.height)
    val from = corners.flatMap { listOf(it.x * photo.width, it.y * photo.height) }.toFloatArray()
    val to = floatArrayOf(0f, 0f, wide.toFloat(), 0f, wide.toFloat(), tall.toFloat(), 0f, tall.toFloat())
    val turn = Matrix()
    // Corners that cross each other describe no page, so the whole photo is used.
    if (!turn.setPolyToPoly(from, 0, to, 0, 4)) return flatten(photo, wholePhoto, look)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    if (look != Look.Photo) paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply {
        if (look == Look.Gray) setSaturation(0f)
        val push = 1.45f; val lift = 255 * 0.5f * (1 - push) + 22f
        postConcat(ColorMatrix(floatArrayOf(push, 0f, 0f, 0f, lift, 0f, push, 0f, 0f, lift, 0f, 0f, push, 0f, lift, 0f, 0f, 0f, 1f, 0f)))
    })
    val page = Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888)
    try {
        Canvas(page).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(photo, turn, paint) }
        val out = ByteArrayOutputStream()
        check(page.compress(Bitmap.CompressFormat.JPEG, 82, out))
        return ScanPage(wide, tall, out.toByteArray())
    } finally { page.recycle() }
}
