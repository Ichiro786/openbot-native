package bot.openbot.nativeapp.ui.common

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import bot.openbot.nativeapp.protocol.Bot
import io.github.ichiro786.openbotnative.data.openbot.IntegrationSession
import kotlinx.coroutines.*

internal val LocalTeam = compositionLocalOf<IntegrationSession?> { null }

@Composable
internal fun TeamFace(bot: Bot, modifier: Modifier, fallback: @Composable () -> Unit) {
    val peer = LocalTeam.current
    val version = remember(bot.avatarUrl) {
        runCatching { bot.avatarUrl?.let { Uri.parse(it).getQueryParameter("v") } }.getOrNull()
    }
    if (version == null || peer == null) {
        fallback()
        return
    }
    key(peer, bot.id, version) {
        val image by produceState<android.graphics.Bitmap?>(null) {
            try {
                val bytes = peer.download(bot.id, version)
                value = withContext(Dispatchers.Default) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    require(bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048)
                    bounds.inJustDecodeBounds = false
                    bounds.inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 256)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { value = null }
        }
        val photo = image
        if (photo == null) fallback()
        else Image(photo.asImageBitmap(), null, modifier.clip(CircleShape), contentScale = ContentScale.Crop)
    }
}

@Composable
internal fun SaveDocument(name: String, label: String = "Download", read: suspend () -> ByteArray) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            status = null
            try {
                val bytes = read()
                withContext(Dispatchers.IO) {
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                status = "Saved"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "Couldn’t save file" }
            finally { busy = false }
        }
    }
    TextButton(enabled = !busy, onClick = {
        picker.launch(name.replace(Regex("[\\p{Cntrl}/\\\\]"), "_").take(150).ifBlank { "attachment" })
    }) { Text(if (busy) "Saving…" else label) }
    status?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
}
