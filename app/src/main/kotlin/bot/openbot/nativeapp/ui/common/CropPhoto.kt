package bot.openbot.nativeapp.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.chat.decodePhoto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val SIDE = 512
private const val MOST = 512 * 1024

/** How far a picture of [width] by [height] may move inside a square of [side], at [zoom] times its smallest covering size. */
internal fun cropBounds(width: Int, height: Int, side: Float, zoom: Float): Offset {
    val scale = side / minOf(width, height) * zoom
    return Offset(((width * scale - side) / 2).coerceAtLeast(0f), ((height * scale - side) / 2).coerceAtLeast(0f))
}

/** Picks a picture, lets the person choose the square to use, and answers a JPEG that fits every picture limit the host has. */
@Composable
internal fun CropPhoto(title: String, round: Boolean = true, dismiss: () -> Unit, use: (ByteArray) -> Unit) {
    val context = LocalContext.current
    var uri by remember { mutableStateOf<Uri?>(null) }
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it == null) dismiss() else uri = it }
    LaunchedEffect(Unit) { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    LaunchedEffect(uri) {
        val chosen = uri ?: return@LaunchedEffect
        try { image = withContext(Dispatchers.IO) { context.photo(chosen) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    if (failed) return GlassDialog("Can’t open this picture", "Choose another picture and try again.", dismiss, DialogAction("OK", onClick = dismiss))
    val bitmap = image ?: return
    var zoom by remember(bitmap) { mutableFloatStateOf(1f) }
    var move by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var side by remember { mutableFloatStateOf(1f) }
    GlassDialog(title, dismiss, DialogAction("Use picture") { use(crop(bitmap, side, zoom, move)) }, DialogAction("Cancel", onClick = dismiss)) {
        Text("Drag to move it, and pinch to zoom.")
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(if (round) CircleShape else RoundedCornerShape(28.dp)).onSizeChanged { side = it.width.coerceAtLeast(1).toFloat() }
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, by, _ ->
                    zoom = (zoom * by).coerceIn(1f, 6f)
                    val most = cropBounds(bitmap.width, bitmap.height, size.width.toFloat(), zoom)
                    move = Offset((move.x + pan.x).coerceIn(-most.x, most.x), (move.y + pan.y).coerceIn(-most.y, most.y))
                }
            }) {
            Image(bitmap.asImageBitmap(), "Picture to crop", Modifier.fillMaxSize().graphicsLayer {
                // Crop fills the square with the shorter side. The rest of the picture has to stay reachable, so it is drawn from its full size.
                val wide = bitmap.width.toFloat() / minOf(bitmap.width, bitmap.height)
                val tall = bitmap.height.toFloat() / minOf(bitmap.width, bitmap.height)
                scaleX = zoom * wide; scaleY = zoom * tall
                translationX = move.x; translationY = move.y
            }, contentScale = ContentScale.FillBounds)
        }
    }
}

private fun Context.photo(uri: Uri): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) return decodePhoto(ImageDecoder.createSource(contentResolver, uri), 2048)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
    val options = BitmapFactory.Options().apply {
        inSampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 2048) inSampleSize *= 2
    }
    return checkNotNull(contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) })
}

private fun crop(source: Bitmap, side: Float, zoom: Float, move: Offset): ByteArray {
    val result = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
    val scale = SIDE.toFloat() / minOf(source.width, source.height) * zoom
    val ratio = SIDE / side
    Canvas(result).apply {
        drawColor(android.graphics.Color.WHITE)
        drawBitmap(source, Matrix().apply {
            setScale(scale, scale)
            postTranslate((SIDE - source.width * scale) / 2 + move.x * ratio, (SIDE - source.height * scale) / 2 + move.y * ratio)
        }, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    }
    for (quality in listOf(92, 80, 65, 50)) {
        val bytes = ByteArrayOutputStream().also { result.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        if (bytes.size <= MOST) return bytes
    }
    error("Picture is too large")
}
