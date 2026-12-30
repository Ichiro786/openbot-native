package bot.openbot.nativeapp.ui.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import bot.openbot.nativeapp.data.OfficePage
import bot.openbot.nativeapp.data.OfficeText
import bot.openbot.nativeapp.protocol.Attachment
import bot.openbot.nativeapp.protocol.parseCsvGrid
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.LocalTeam
import io.github.ichiro786.openbotnative.data.openbot.IntegrationSession
import io.github.ichiro786.openbotnative.data.openbot.integrationError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal enum class MediaKind { IMAGE, VIDEO, AUDIO, PDF, OFFICE, TEXT, TABLE, MARKDOWN, OTHER }

private val texts = setOf("txt", "log", "json", "xml", "yaml", "yml", "toml", "ini", "conf", "kt", "kts", "java", "ts", "tsx", "js", "jsx", "py", "rb", "go", "rs",
    "c", "h", "cpp", "cs", "swift", "sh", "sql", "css", "html", "htm", "gradle", "properties", "diff", "patch")

internal fun mediaKind(name: String?, mime: String): MediaKind {
    val extension = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
    return when {
        mime == "image/svg+xml" || extension == "svg" -> MediaKind.TEXT
        mime.startsWith("image/") || extension in setOf("png", "jpg", "jpeg", "gif", "webp", "heic", "bmp") -> MediaKind.IMAGE
        mime.startsWith("video/") || extension in setOf("mp4", "webm", "mov", "mkv", "3gp") -> MediaKind.VIDEO
        mime.startsWith("audio/") || extension in setOf("mp3", "m4a", "wav", "ogg", "opus", "flac", "aac") -> MediaKind.AUDIO
        mime == "application/pdf" || extension == "pdf" -> MediaKind.PDF
        extension in OfficeText.extensions -> MediaKind.OFFICE
        extension in setOf("csv", "tsv") || mime == "text/csv" -> MediaKind.TABLE
        extension in setOf("md", "markdown") || mime == "text/markdown" -> MediaKind.MARKDOWN
        extension in texts || mime.startsWith("text/") || mime == "application/json" -> MediaKind.TEXT
        else -> MediaKind.OTHER
    }
}

/** Every picture and video of the open chat, oldest first, so that the viewer can go from one to the next. */
internal val LocalGallery = compositionLocalOf<List<Attachment>> { emptyList() }

/** Where opened files wait. The app's own cache, trimmed at each start and emptied when the server is left. */
internal fun mediaFile(context: Context, id: String, name: String?): File {
    val clean = (name ?: "attachment").replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").takeLast(80).ifBlank { "attachment" }
    return File(File(File(context.cacheDir, "shared/media"), id.replace(Regex("[^A-Za-z0-9_-]"), "_")), clean)
}

internal fun openFile(context: Context, file: File, mime: String, share: Boolean) = open(context, file, mime, share)

private fun open(context: Context, file: File, mime: String, share: Boolean): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val type = mime.ifBlank { "application/octet-stream" }
    val intent = if (share) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        else Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return try { context.startActivity(Intent.createChooser(intent, null)); true } catch (_: ActivityNotFoundException) { false }
}

/** A message's attachments: pictures and videos as they are, everything else as a card. */
@Composable
internal fun TeamAttachments(files: List<Attachment>) {
    if (files.isEmpty()) return
    val gallery = LocalGallery.current
    var viewing by remember { mutableStateOf<Attachment?>(null) }
    val visual = files.filter { mediaKind(it.name, it.mime) in setOf(MediaKind.IMAGE, MediaKind.VIDEO) }
    if (visual.size == 1) MediaTile(visual.single(), Modifier.padding(bottom = 4.dp).sizeIn(maxWidth = 280.dp, maxHeight = 340.dp), false) { viewing = it }
    else if (visual.isNotEmpty()) FlowRow(Modifier.widthIn(max = 300.dp).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), maxItemsInEachRow = 3) {
        visual.forEach { MediaTile(it, Modifier.size(if (visual.size == 2) 146.dp else 96.dp), true) { file -> viewing = file } }
    }
    (files - visual.toSet()).forEach { file ->
        FileCard(file) { viewing = file }
    }
    viewing?.let { first ->
        val pages = if (first in visual) gallery.takeIf { first in it } ?: visual else listOf(first)
        MediaViewer(pages, first) { viewing = null }
    }
}

@Composable
private fun MediaTile(file: Attachment, modifier: Modifier, square: Boolean, open: (Attachment) -> Unit) {
    val peer = LocalTeam.current
    val video = mediaKind(file.name, file.mime) == MediaKind.VIDEO
    val image by produceState(Images.cached("tile:${file.path}"), file.path, peer) {
        if (value == null && peer != null) value = try { peer.thumbnail(file, video) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .clickable(role = Role.Button, onClickLabel = if (video) "Play video" else "Open picture") { open(file) }.testTag("chat.media"),
        contentAlignment = Alignment.Center) {
        val loaded = image
        if (loaded != null) Image(loaded, file.name, if (square) Modifier.fillMaxSize() else Modifier, contentScale = if (square) ContentScale.Crop else ContentScale.Fit)
        else Column(Modifier.let { if (square) it else it.size(220.dp, 150.dp) }, Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(if (video) Icons.Rounded.Movie else Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!square) Text(file.name.orEmpty(), Modifier.padding(8.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (video) Icon(Icons.Rounded.PlayArrow, null, Modifier.size(48.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape).padding(8.dp), tint = Color.White)
    }
}

private suspend fun IntegrationSession.thumbnail(file: Attachment, video: Boolean): ImageBitmap? {
    val bytes = if ("attachment-preview-v1" in offered) try { preview(file.path, video) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } else null
    val data = bytes ?: if (video || (file.bytes ?: 0) > 10L * 1024 * 1024) return null else download(file.path)
    return Images.decode(data, 768)?.also { Images.put("tile:${file.path}", it) }
}

@Composable
private fun FileCard(file: Attachment, open: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val model = remember(file.name, file.mime) { artifactFileModel(file.name, file.mime) }
    Row(Modifier.padding(vertical = 4.dp).widthIn(max = 340.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(scheme.surfaceContainerHigh)
        .clickable(role = Role.Button, onClickLabel = "Open file", onClick = open).padding(14.dp).testTag("card.artifactFile"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(scheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(when (mediaKind(file.name, file.mime)) {
                MediaKind.AUDIO -> Icons.Rounded.AudioFile
                MediaKind.PDF -> Icons.Rounded.PictureAsPdf
                MediaKind.TABLE -> Icons.Rounded.TableChart
                else -> Icons.Rounded.Description
            }, null, tint = scheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(model.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(model.typeLabel, file.bytes?.let(::sizeText)).joinToString(" · "), style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun sizeText(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
    else -> "%.1f GB".format(bytes / 1073741824.0)
}

/** Full-screen viewer for one file, or for all pictures and videos of a chat side by side. */
@Composable
internal fun MediaViewer(files: List<Attachment>, first: Attachment, close: () -> Unit) {
    val peer = LocalTeam.current
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        CompositionLocalProvider(LocalTeam provides peer) {
            val state = rememberPagerState(files.indexOf(first).coerceAtLeast(0)) { files.size }
            var zoomed by remember { mutableStateOf(false) }
            val current = files[state.currentPage.coerceIn(files.indices)]
            Surface(Modifier.fillMaxSize().testTag("media.viewer"), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                    ViewerBar(current, if (files.size > 1) "${state.currentPage + 1} of ${files.size}" else null, close)
                    HorizontalPager(state, Modifier.weight(1f), userScrollEnabled = !zoomed, key = { files[it].path }) { page ->
                        MediaPage(files[page], page == state.currentPage) { zoomed = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerBar(file: Attachment, count: String?, close: () -> Unit) {
    val context = LocalContext.current
    val peer = LocalTeam.current
    val scope = rememberCoroutineScope()
    var busy by remember(file.path) { mutableStateOf(false) }
    var note by remember(file.path) { mutableStateOf<String?>(null) }
    fun withFile(run: suspend (File) -> String?) {
        if (busy) return
        busy = true
        note = null
        scope.launch {
            try {
                val local = mediaFile(context, file.path, file.name)
                note = run(peer?.fetch(file.path, file.bytes, local) ?: local.takeIf { it.length() > 0 } ?: throw java.io.IOException())
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { note = integrationError(e) }
            finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(file.mime.ifBlank { "application/octet-stream" })) { uri ->
        if (uri != null) withFile { local ->
            withContext(Dispatchers.IO) { checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { out -> local.inputStream().use { it.copyTo(out) } } }
            "Saved"
        }
    }
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(close) { Icon(Icons.Rounded.Close, "Close") }
        Column(Modifier.weight(1f)) {
            Text(file.name ?: "Attachment", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            (note ?: count ?: file.bytes?.let(::sizeText))?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
        }
        if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        IconButton({ save.launch(file.name ?: "attachment") }, enabled = !busy) { Icon(Icons.Rounded.Download, "Save to this phone") }
        IconButton({ withFile { open(context, it, file.mime, share = true); null } }, enabled = !busy) { Icon(Icons.Rounded.Share, "Share") }
        IconButton({ withFile { if (open(context, it, file.mime, share = false)) null else "No app on this phone opens this file" } }, enabled = !busy) {
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open in another app")
        }
    }
}

@Composable
private fun MediaPage(file: Attachment, front: Boolean, zoomed: (Boolean) -> Unit) {
    val context = LocalContext.current
    val peer = LocalTeam.current
    var attempt by remember { mutableIntStateOf(0) }
    var progress by remember { mutableFloatStateOf(0f) }
    var failure by remember { mutableStateOf<String?>(null) }
    val local by produceState<File?>(null, file.path, peer, attempt) {
        failure = null
        val target = mediaFile(context, file.path, file.name)
        value = try {
            if (peer != null) peer.fetch(file.path, file.bytes, target) { progress = it }
            else target.takeIf { it.length() > 0 } ?: throw java.io.IOException()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure = integrationError(e); null }
    }
    val ready = local
    val problem = failure
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            ready != null -> when (mediaKind(file.name, file.mime)) {
                MediaKind.IMAGE -> PicturePage(ready, front, zoomed)
                MediaKind.VIDEO, MediaKind.AUDIO -> PlayerPage(ready, front)
                MediaKind.PDF -> PdfPage(ready)
                MediaKind.OFFICE -> OfficePageView(ready)
                MediaKind.TABLE, MediaKind.TEXT, MediaKind.MARKDOWN -> TextPage(ready, mediaKind(file.name, file.mime))
                MediaKind.OTHER -> Notice("This kind of file has no preview here", "Save it, or open it in another app from the bar above.")
            }
            problem != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Notice("Couldn’t load this file", problem)
                FilledTonalButton({ attempt++ }) { Text("Try again") }
            }
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (progress > 0f) CircularProgressIndicator({ progress }) else CircularProgressIndicator()
                file.bytes?.let { Text(sizeText(it), style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

@Composable
private fun Notice(title: String, text: String) = Column(Modifier.padding(32.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PicturePage(file: File, front: Boolean, zoomed: (Boolean) -> Unit) {
    var failed by remember(file) { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { Images.decode(file.readBytes(), 2880) }.getOrNull() }
        failed = value == null
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    fun zoom(next: Float) { scale = next.coerceIn(1f, 8f); if (scale == 1f) offset = Offset.Zero; zoomed(scale > 1f) }
    LaunchedEffect(front) { if (!front) zoom(1f) }
    val transform = rememberTransformableState { change, pan, _ -> zoom(scale * change); if (scale > 1f) offset += pan }
    val shown = image
    if (failed) Notice("This picture can’t be shown", "Open it in another app from the bar above.")
    else if (shown == null) CircularProgressIndicator()
    else Image(shown, null, Modifier.fillMaxSize().transformable(transform, canPan = { scale > 1f })
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom(if (scale > 1f) 1f else 2.5f) }) }
        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }, contentScale = ContentScale.Fit)
}

@Composable
private fun PlayerPage(file: File, front: Boolean) {
    var failed by remember { mutableStateOf(false) }
    if (failed) return Notice("This file can’t be played here", "Open it in another app from the bar above.")
    var view by remember { mutableStateOf<VideoView?>(null) }
    LaunchedEffect(front) { if (!front) view?.pause() }
    AndroidView({ context ->
        VideoView(context).apply {
            val controls = MediaController(context)
            controls.setAnchorView(this)
            setMediaController(controls)
            setOnErrorListener { _, _, _ -> failed = true; true }
            setOnPreparedListener { controls.show(); if (front) start() }
            setVideoURI(Uri.fromFile(file))
            view = this
        }
    }, Modifier.fillMaxWidth().padding(8.dp), onRelease = { it.stopPlayback() })
}

/** One page is drawn at a time, because Android's renderer can hold only one open page. */
private class PdfFile(file: File) : AutoCloseable {
    private val renderer = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
    val pages = renderer.pageCount

    @Synchronized fun page(index: Int, width: Int): Bitmap = renderer.openPage(index).use { page ->
        val target = width.coerceIn(320, 2048)
        val height = (target.toLong() * page.height / page.width.coerceAtLeast(1)).toInt().coerceIn(1, 4096)
        Bitmap.createBitmap(target, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.WHITE)
            page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }

    @Synchronized override fun close() = renderer.close()
}

@Composable
private fun PdfPage(file: File) {
    var failed by remember { mutableStateOf(false) }
    val document by produceState<PdfFile?>(null, file) {
        val opened = withContext(Dispatchers.IO) { runCatching { PdfFile(file) }.getOrNull() }
        failed = opened == null
        value = opened
        awaitDispose { opened?.close() }
    }
    val pdf = document
    if (failed) return Notice("This PDF can’t be shown here", "It may need a password. Open it in another app from the bar above.")
    if (pdf == null) return CircularProgressIndicator()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth
        LazyColumn(contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items((0 until pdf.pages).toList(), key = { it }) { index ->
                val page by produceState<ImageBitmap?>(null, pdf, index) {
                    value = withContext(Dispatchers.IO) { runCatching { pdf.page(index, width).asImageBitmap() }.getOrNull() }
                }
                val drawn = page
                if (drawn == null) Box(Modifier.fillMaxWidth().aspectRatio(0.7f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else Image(drawn, "Page ${index + 1} of ${pdf.pages}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
            }
        }
    }
}

@Composable
private fun OfficePageView(file: File) {
    var failure by remember { mutableStateOf<String?>(null) }
    val pages by produceState<List<OfficePage>?>(null, file) {
        value = withContext(Dispatchers.IO) {
            try { OfficeText.read(file, file.extension) } catch (e: Exception) { failure = e.message?.take(120) ?: "Unknown format"; null }
        }
    }
    val shown = pages
    if (failure != null) return Notice("This document can’t be shown here", "Open it in another app from the bar above.")
    if (shown == null) return CircularProgressIndicator()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Words only. Open it in another app to see the layout.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        shown.forEach { page ->
            if (shown.size > 1) item { Text(page.title, style = MaterialTheme.typography.titleMedium) }
            items(page.paragraphs) { SelectionContainer { Text(it) } }
            if (page.rows.isNotEmpty()) item { Grid(page.rows) }
        }
    }
}

@Composable
private fun Grid(rows: List<List<String>>) {
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        rows.forEachIndexed { index, row ->
            Row(Modifier.background(if (index == 0) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)) {
                row.forEach { Text(it, Modifier.width(140.dp).padding(8.dp), style = if (index == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium, maxLines = 6) }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun TextPage(file: File, kind: MediaKind) {
    val limit = 512 * 1024
    val text by produceState<String?>(null, file) {
        value = withContext(Dispatchers.IO) { file.inputStream().use { input -> ByteArray(minOf(file.length(), limit.toLong()).toInt()).also { java.io.DataInputStream(input).readFully(it) } }.decodeToString() }
    }
    val shown = text ?: return CircularProgressIndicator()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (file.length() > limit) item { Text("Showing the first ${sizeText(limit.toLong())}", style = MaterialTheme.typography.labelMedium) }
        when (kind) {
            MediaKind.TABLE -> item { Grid(remember(shown) { parseCsvGrid(if (file.extension.equals("tsv", true)) shown.replace('\t', ',') else shown).take(500) }) }
            MediaKind.MARKDOWN -> item { SelectionContainer { MarkdownText(shown, MaterialTheme.colorScheme.onSurface) } }
            // In pieces, because one text of half a megabyte freezes the page.
            else -> items(shown.lines().chunked(60).map { it.joinToString("\n") }) { block ->
                SelectionContainer { Text(block, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)) }
            }
        }
    }
}
