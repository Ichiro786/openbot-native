package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.ui.theme.LocalCustom
import bot.openbot.nativeapp.data.Option
import bot.openbot.nativeapp.ui.settings.InlineDictation
import bot.openbot.nativeapp.data.Phase3Prefs
import bot.openbot.nativeapp.protocol.voiceClean
import androidx.compose.runtime.rememberUpdatedState
import bot.openbot.nativeapp.data.draftKey
import bot.openbot.nativeapp.data.HearWith
import bot.openbot.nativeapp.data.SpeechClient
import bot.openbot.nativeapp.data.SpeechConfig
import bot.openbot.nativeapp.data.SpeechFailure
import bot.openbot.nativeapp.data.SpeechRecorder
import bot.openbot.nativeapp.ui.settings.speechProblem
import bot.openbot.nativeapp.ui.settings.wrapPcmAsWav
import io.github.ichiro786.openbotnative.data.openbot.can
import io.github.ichiro786.openbotnative.data.openbot.HOST_HEARING
import io.github.ichiro786.openbotnative.data.openbot.integrationError
import io.github.ichiro786.openbotnative.data.openbot.ChatTag
import io.github.ichiro786.openbotnative.data.openbot.TagChoice
import io.github.ichiro786.openbotnative.data.openbot.tagChoices
import io.github.ichiro786.openbotnative.data.openbot.tagName
import io.github.ichiro786.openbotnative.data.openbot.transcribe
import io.github.ichiro786.openbotnative.data.openbot.writeTag
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import bot.openbot.nativeapp.ui.theme.tint
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.CallMerge
import bot.openbot.nativeapp.ui.common.MenuHeader
import bot.openbot.nativeapp.ui.common.MenuAction
import bot.openbot.nativeapp.ui.common.GlassDropdown
import bot.openbot.nativeapp.protocol.FollowUp
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.WebAsset
import bot.openbot.nativeapp.protocol.MESSAGE_REFS_MAX
import bot.openbot.nativeapp.protocol.MessageRef
import bot.openbot.nativeapp.protocol.MessageRefs
import bot.openbot.nativeapp.protocol.RefChoice
import bot.openbot.nativeapp.protocol.RefSection
import bot.openbot.nativeapp.protocol.ReferenceFile
import bot.openbot.nativeapp.protocol.Room
import kotlinx.coroutines.delay
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.rounded.Groups
import bot.openbot.nativeapp.protocol.everyoneCommand
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.data.Settings
import bot.openbot.nativeapp.data.Upload
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.Instance
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.ModelSelection
import bot.openbot.nativeapp.protocol.UploadMedia
import bot.openbot.nativeapp.protocol.mentioned
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.Surface
import bot.openbot.nativeapp.ui.theme.glass
import bot.openbot.nativeapp.ui.theme.motion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID

object ComposerTags {
    const val FIELD = "composer.field"
    const val PLUS = "composer.plus"
    const val PICKER = "composer.picker"
    const val SEND = "composer.send"
    const val STOP = "composer.stop"
}

const val MAX_UPLOAD_BYTES = UploadMedia.FILE_UPLOAD_MAX_BYTES
private const val MAX_IMAGE_DIMENSION = 2560

@Stable
class ComposerState {
    var text by mutableStateOf(TextFieldValue(""))
    val uploads = mutableStateListOf<Upload>()
    var replyTo by mutableStateOf<Message?>(null)
    internal var savingEdit by mutableStateOf(false)
    var editing by mutableStateOf<Message?>(null)
    var picker by mutableStateOf(false)
    val refs = mutableStateListOf<MessageRef>()

    internal var restored by mutableStateOf(false)
    private var beforeEdit by mutableStateOf<TextFieldValue?>(null)
    private var priorReply: Message? = null
    private var priorUploads = emptyList<Upload>()
    private var priorRefs = emptyList<MessageRef>()
    val draftText get() = beforeEdit?.text ?: text.text

    val busyUploading get() = uploads.any { it.path == null && it.failed == null }
    val hasFailedUploads get() = uploads.any { it.failed != null }
    val canSend get() = !savingEdit && !busyUploading && !hasFailedUploads && (text.text.isNotBlank() || uploads.any { it.path != null })

    fun insert(addition: String) {
        val current = text.text
        val glue = if (current.isEmpty() || current.endsWith(" ") || current.endsWith("\n")) "" else " "
        val next = current + glue + addition
        text = TextFieldValue(next, TextRange(next.length))
    }

    /** What follows an @ the cursor is in, while a name or reference is being typed; null when it isn't. */
    fun mentionQuery(): String? {
        val before = text.text.substring(0, text.selection.end.coerceIn(0, text.text.length))
        val at = before.lastIndexOf('@')
        if (at < 0 || (at > 0 && !MessageRefs.isMentionBoundary(before, at))) return null
        val query = before.substring(at + 1)
        return query.takeIf { it.length <= 40 && '\n' !in it && query.count { c -> c == ' ' } <= 3 }
    }

    /** Puts [name] in place of the @ being typed, with a space after it. */
    fun completeMention(name: String) {
        val end = text.selection.end.coerceIn(0, text.text.length)
        val at = text.text.substring(0, end).lastIndexOf('@')
        if (at < 0) return
        val next = text.text.substring(0, at) + "@" + name + " " + text.text.substring(end)
        text = TextFieldValue(next, TextRange(at + name.length + 2))
    }

    /** Selects a `@` reference (replacing any active `@query`, or inserting `@label ` at the end). */
    fun insertRef(ref: MessageRef) {
        val key = ref.key()
        val kept = refs.filterNot { it.key() == key }
        refs.clear()
        refs.addAll((kept + ref).takeLast(MESSAGE_REFS_MAX))
        if (mentionQuery() != null) completeMention(ref.label)
        else insert("@${ref.label} ")
    }

    /** Removes a picked reference and strips its `@label` token from the draft if present. */
    fun removeRef(ref: MessageRef) {
        refs.removeAll { it.key() == ref.key() }
        MessageRefs.removeTag(text.text, ref.label)?.let { (next, cursor) ->
            text = TextFieldValue(next, TextRange(cursor))
        }
    }

    fun activeRefs(targetText: String = text.text): List<MessageRef> =
        MessageRefs.activeInText(refs.toList(), targetText)

    fun startEdit(message: Message) {
        if (editing == null) {
            beforeEdit = text
            priorReply = replyTo
            priorUploads = uploads.toList()
            priorRefs = refs.toList()
        }
        editing = message
        replyTo = null
        uploads.clear()
        refs.clear()
        val shown = splitAttachments(message.text).text
        text = TextFieldValue(shown, TextRange(shown.length))
    }

    fun cancelEdit() {
        if (editing == null) return
        text = beforeEdit ?: TextFieldValue("")
        replyTo = priorReply
        uploads.clear()
        uploads.addAll(priorUploads)
        refs.clear()
        refs.addAll(priorRefs)
        editing = null
        beforeEdit = null
        priorReply = null
        priorUploads = emptyList()
        priorRefs = emptyList()
    }

    internal fun hasUpload(id: String) = uploads.any { it.id == id } || priorUploads.any { it.id == id }

    internal fun updateUpload(id: String, change: (Upload) -> Upload) {
        val at = uploads.indexOfFirst { it.id == id }
        if (at >= 0) uploads[at] = change(uploads[at])
        else priorUploads = priorUploads.map { if (it.id == id) change(it) else it }
    }

    fun clear() {
        if (editing != null) return cancelEdit()
        text = TextFieldValue("")
        uploads.clear()
        refs.clear()
        replyTo = null
        editing = null
    }

    /** The message text this composer sends: what was typed, then one line per finished upload. */
    fun outgoing(): String = composeMessage(
        text.text,
        uploads.filter { it.image && it.path != null }.map { FileRef(it.path!!, it.name) },
        uploads.filter { !it.image && it.path != null }.map { FileRef(it.path!!, it.name) },
    )
}

/** The input bar with its in-window attachment panel and inline Hermes-inspired model chip. */
@Composable
fun ComposerBar(
    state: ComposerState,
    working: Boolean,
    enabled: Boolean,
    placeholder: String,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onPhotos: () -> Unit,
    onCamera: () -> Unit,
    onFiles: () -> Unit,
    onVoice: (() -> Unit)?,
    modifier: Modifier = Modifier,
    focus: FocusRequester = remember { FocusRequester() },
    model: ModelSelection? = null,
    instances: List<Instance>? = null,
    onModel: (() -> Unit)? = null,
    onRetryUpload: ((Upload) -> Unit)? = null,
    onCall: (() -> Unit)? = null,
    onSendAs: ((String) -> Unit)? = null,
    previewWorkspace: Workspace? = null,
    /** More ways to attach, under Photos, Camera and Files. */
    more: List<MenuAction> = emptyList(),
) {
    val haptic = rememberHaptic()
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val m = motion
        val live = state.editing?.let { "Editing your message" to Icons.Rounded.Edit }
            ?: state.replyTo?.let { "Replying to: " + preview(it).removePrefix("You: ") to Icons.AutoMirrored.Rounded.Reply }
        // Keep the last banner while it animates out so the text doesn't vanish mid-collapse.
        var shownContext by remember { mutableStateOf(live) }
        if (live != null) shownContext = live
        AnimatedVisibility(
            live != null,
            enter = expandVertically(m.size, expandFrom = Alignment.Bottom) + fadeIn(m.effects()),
            exit = shrinkVertically(m.sizeFast, shrinkTowards = Alignment.Bottom) + fadeOut(m.effectsFast()),
        ) {
            val context = shownContext ?: return@AnimatedVisibility
            Row(
                Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp), elevated = false, style = LocalOpenBot.current.chat)
                    .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp).testTag("composer.context"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(context.second, null, Modifier.size(18.dp), tint = scheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(context.first, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                SmallIcon(Icons.Rounded.Close, "Cancel") {
                    if (state.editing != null) state.clear() else state.replyTo = null
                }
            }
        }
        AnimatedVisibility(
            state.uploads.isNotEmpty(),
            enter = expandVertically(m.size, expandFrom = Alignment.Bottom) + fadeIn(m.effects()),
            exit = shrinkVertically(m.sizeFast, shrinkTowards = Alignment.Bottom) + fadeOut(m.effectsFast()),
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.uploads, key = { it.id }) { upload ->
                    UploadChip(
                        workspace = previewWorkspace,
                        upload = upload,
                        onRemove = {
                            if (state.uploads.remove(upload)) upload.path?.let { previewWorkspace?.discardAttachment(it) }
                        },
                        onRetry = if (upload.failed != null && upload.sourceUri != null && onRetryUpload != null) ({ onRetryUpload(upload) }) else null,
                        modifier = if (m.still) Modifier else Modifier.animateItem(fadeInSpec = m.effects(), placementSpec = m.offset, fadeOutSpec = m.effectsFast()),
                    )
                }
            }
            val failure = state.uploads.firstOrNull { it.failed != null }
            var firstFailure by remember { mutableStateOf(failure) }
            if (failure != null) firstFailure = failure
            AnimatedVisibility(
                failure != null,
                enter = expandVertically(m.size) + fadeIn(m.effects()),
                exit = shrinkVertically(m.sizeFast) + fadeOut(m.effectsFast()),
            ) {
                val shown = firstFailure ?: return@AnimatedVisibility
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.errorContainer.copy(alpha = 0.85f))
                        .padding(horizontal = 12.dp, vertical = 8.dp).testTag("composer.uploadError"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(16.dp), tint = scheme.onErrorContainer)
                    Text(
                        "${shown.name}: ${shown.failed}",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onErrorContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (shown.sourceUri != null && onRetryUpload != null) {
                        Text(
                            "Retry",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.error,
                            modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { onRetryUpload(shown) }.padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("composer.uploadRetry"),
                        )
                    }
                }
            }
          }
        }

        // Composer card: text field on top, compact action row (+ attachment, model chip, mic, send/stop) below
        val still = m.still
        val hasModelChip = onModel != null && state.editing == null
        if (hasModelChip) {
            Column(
                Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp), style = LocalOpenBot.current.chat)
                    .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.fillMaxWidth().fieldGrowth(still).padding(horizontal = 4.dp, vertical = 2.dp)) {
                    if (state.text.text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(
                        state.text, { state.text = it },
                        enabled = enabled,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(ComposerTags.FIELD),
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PlusButton(state = state, enabled = enabled && state.editing == null, compact = true, haptic = haptic, onPhotos, onCamera, onFiles, more)
                    ModelChip(
                        selection = model,
                        instances = instances,
                        enabled = enabled,
                        onClick = onModel!!,

                    )
                    Spacer(Modifier.weight(1f))
                    if ((onVoice != null || onCall != null) && state.text.text.isEmpty() && !working) {
                        VoiceButton(onVoice, onCall)
                    }
                    SendOrStopButton(state = state, working = working, enabled = enabled, haptic = haptic, onSend = onSend, onStop = onStop, compact = true, onSendAs = onSendAs)
                }
            }
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                PlusButton(state = state, enabled = enabled && state.editing == null, compact = false, haptic = haptic, onPhotos, onCamera, onFiles, more)
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier.weight(1f).heightIn(min = 56.dp).glass(RoundedCornerShape(28.dp), style = LocalOpenBot.current.chat).padding(start = 20.dp, end = 4.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(Modifier.weight(1f).align(Alignment.CenterVertically).fieldGrowth(still).padding(vertical = 14.dp)) {
                        if (state.text.text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1)
                        BasicTextField(
                            state.text, { state.text = it },
                            enabled = enabled,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                            cursorBrush = SolidColor(scheme.primary),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            maxLines = 8,
                            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(ComposerTags.FIELD),
                        )
                    }
                    if ((onVoice != null || onCall != null) && state.text.text.isEmpty() && !working) VoiceButton(onVoice, onCall, Modifier.padding(bottom = 4.dp))
                    SendOrStopButton(state = state, working = working, enabled = enabled, haptic = haptic, onSend = onSend, onStop = onStop, compact = false, onSendAs = onSendAs)
                }
            }
        }
    }
}

/** A new line eases in. The transcript's inset follows this height, so both move as one. */
private fun Modifier.fieldGrowth(still: Boolean): Modifier =
    if (still) this else animateContentSize(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow))

// Touch must leave the text field and IME alone. Tab and D-pad can still reach every action.
@Composable
private fun Modifier.composerFocus(): Modifier {
    val input = androidx.compose.ui.platform.LocalInputModeManager.current
    return focusProperties { canFocus = input.inputMode == androidx.compose.ui.input.InputMode.Keyboard }
}

@Composable
private fun PlusButton(state: ComposerState, enabled: Boolean, compact: Boolean, haptic: (Int) -> Unit,
    onPhotos: () -> Unit, onCamera: () -> Unit, onFiles: () -> Unit, more: List<MenuAction>) {
    val scheme = MaterialTheme.colorScheme
    val menus = bot.openbot.nativeapp.ui.common.LocalMenus.current
    val active = menus.open?.takeIf { it.tag == ComposerTags.PICKER && menus.closingId != it.id }
    val expanded = state.picker || active != null
    val plusLabel = if (expanded) "Close attachments" else "Add attachment"
    val still = !LocalCustom.current.animate(Option.Composer, LocalOpenBot.current.reducedMotion)
    val open = animateFloatAsState(if (expanded) 1f else 0f, if (still) snap() else spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium), label = "plus")
    val size = if (compact) 48.dp else 56.dp
    val corner by animateDpAsState(if (expanded) (if (compact) 14.dp else 20.dp) else (if (compact) 19.dp else 28.dp), if (still) snap() else spring(stiffness = Spring.StiffnessMedium), label = "plusShape")
    val plusShape = remember {
        RoundedCornerShape(object : CornerSize {
            override fun toPx(shapeSize: Size, density: Density) = with(density) { corner.toPx() }
        })
    }
    val baseBg = if (compact) scheme.surfaceContainerHighest.copy(alpha = if (LocalOpenBot.current.dark) 0.55f else 0.8f) else Color.Transparent
    val baseMod = Modifier.size(size).composerFocus()
        .let { if (compact) it.clip(plusShape).background(baseBg) else it.glass(plusShape, style = LocalOpenBot.current.chat) }
    Box(
        baseMod
            .drawBehind { drawRect(scheme.primary.copy(alpha = open.value)) }
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = plusLabel) { haptic(Haptic.TAP); if (active != null) menus.clear(active.id) else state.picker = !state.picker }
            .semantics { contentDescription = plusLabel }
            .testTag(ComposerTags.PLUS),
        contentAlignment = Alignment.Center,
    ) {
        GlassDropdown(state.picker, { state.picker = false }, ComposerTags.PICKER, above = true) {
            listOf(
                MenuAction("Photos", Icons.Rounded.PhotoLibrary, "composer.photos", onClick = onPhotos),
                MenuAction("Camera", Icons.Rounded.PhotoCamera, "composer.camera", onClick = onCamera),
                MenuAction("Files", Icons.Rounded.Description, "composer.files", onClick = onFiles),
            ) + more
        }
        Icon(
            painter = rememberVectorPainter(Icons.Rounded.Add),
            contentDescription = null,
            modifier = Modifier.size(if (compact) 20.dp else 24.dp).graphicsLayer { rotationZ = 45f * open.value },
            tint = ColorProducer { lerp(scheme.onSurface, scheme.onPrimary, open.value) },
        )
    }
}

/**
 * Send, or Stop while the bot works with nothing typed. With [onSendAs], a long press on Send while the bot works
 * chooses how the message meets the running turn: steer it in, queue it for after, or stop and restart.
 */
@Composable
private fun SendOrStopButton(
    state: ComposerState,
    working: Boolean,
    enabled: Boolean,
    haptic: (Int) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    compact: Boolean,
    onSendAs: ((String) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val action = composerAction(working, state.canSend, state.savingEdit)
    val showStop = action == ComposerAction.Stop
    val lit = action != ComposerAction.Idle
    val chooses = onSendAs != null && working && state.canSend && state.editing == null
    var menu by remember { mutableStateOf(false) }
    val sendGround by animateColorAsState(
        if (lit) scheme.primary else if (LocalOpenBot.current.chat == Preset.Ink) Color.Transparent else scheme.surfaceContainerHighest,
        motion.effects(), label = "send",
    )
    val tap = { if (showStop) { haptic(Haptic.TAP); onStop() } else { haptic(Haptic.CONFIRM); onSend() } }
    Box(
        Modifier
            .let { if (compact) it.size(48.dp) else it.padding(vertical = 4.dp).size(width = 52.dp, height = 48.dp) }
            .composerFocus().clip(CircleShape)
            .drawBehind { drawRect(sendGround) }
            .let {
                if (chooses) it.combinedClickable(enabled = enabled, role = Role.Button, onLongClick = { haptic(Haptic.LONG); menu = true }, onClick = tap)
                else it.clickable(enabled = enabled && (showStop || state.canSend), role = Role.Button, onClick = tap)
            }
            .semantics { contentDescription = if (showStop) "Stop" else if (state.editing != null) "Save edit" else if (chooses) "Send. Hold to steer, queue or restart" else "Send" }
            .testTag(if (showStop) ComposerTags.STOP else ComposerTags.SEND),
        contentAlignment = Alignment.Center,
    ) {
        // One icon leaves before the other comes, so the button never shows both.
        AnimatedContent(showStop, transitionSpec = {
            (fadeIn(tween(90, delayMillis = 70)) + scaleIn(tween(90, delayMillis = 70), initialScale = 0.7f)) togetherWith fadeOut(tween(70))
        }, contentAlignment = Alignment.Center, label = "sendIcon") { stop ->
            Icon(
                if (stop) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                null,
                Modifier.size(if (compact) 20.dp else 22.dp),
                tint = if (lit) scheme.onPrimary else scheme.onSurfaceVariant,
            )
        }
        if (onSendAs != null) GlassDropdown(menu, { menu = false }, tag = "composer.followUp") {
            listOf(
                MenuHeader("While it works"),
                MenuAction("Steer into this turn", Icons.AutoMirrored.Rounded.CallMerge, "followUp.steer") { menu = false; haptic(Haptic.CONFIRM); onSendAs(FollowUp.STEER) },
                MenuAction("Queue for after", Icons.AutoMirrored.Rounded.PlaylistAdd, "followUp.queue") { menu = false; haptic(Haptic.CONFIRM); onSendAs(FollowUp.QUEUE) },
                MenuAction("Stop and restart", Icons.Rounded.RestartAlt, "followUp.restart", destructive = true) { menu = false; haptic(Haptic.CONFIRM); onSendAs(FollowUp.RESTART) },
            )
        }
    }
}

/**
 * The composer's voice button. With voice calls set up ([onCall]), a tap calls the bot and a long press dictates;
 * otherwise a tap dictates, as before.
 */
@Composable
private fun VoiceButton(onVoice: (() -> Unit)?, onCall: (() -> Unit)?, modifier: Modifier = Modifier) {
    val haptic = rememberHaptic()
    val label = when {
        onCall != null && onVoice != null -> "Voice call. Hold to dictate"
        onCall != null -> "Voice call"
        else -> "Dictate"
    }
    Box(
        modifier.size(48.dp).composerFocus().clip(CircleShape)
            .combinedClickable(
                role = Role.Button,
                onClickLabel = if (onCall != null) "Call" else "Dictate",
                onLongClickLabel = if (onCall != null && onVoice != null) "Dictate" else null,
                onLongClick = if (onCall != null && onVoice != null) ({ haptic(android.view.HapticFeedbackConstants.LONG_PRESS); onVoice() }) else null,
                onClick = { (onCall ?: onVoice)?.invoke() },
            )
            .semantics { contentDescription = label }
            .testTag(if (onCall != null) "composer.call" else "composer.dictate"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (onCall != null) Icons.Rounded.GraphicEq else Icons.Rounded.Mic, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SmallIcon(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).composerFocus().clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun UploadChip(workspace: Workspace?, upload: Upload, onRemove: () -> Unit, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val failed = upload.failed != null
    var show by remember(upload.id) { mutableStateOf(false) }
    val path = upload.path
    if (show && path != null && !failed) {
        val close = { show = false }
        androidx.compose.ui.window.Dialog(
            onDismissRequest = close,
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
                Column(Modifier.fillMaxSize().background(scheme.surface).safeDrawingPadding(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(upload.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = close) { Text("Close") }
                    }
                    val context = LocalContext.current
                    val source = upload.sourceUri?.let(Uri::parse)?.takeIf { it.scheme == "content" }
                    val bitmap by androidx.compose.runtime.produceState(upload.preview, path, source) {
                        if (!upload.image) return@produceState
                        val local = if (source == null) null else withContext(Dispatchers.IO) {
                            runCatching {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                    decodePhoto(ImageDecoder.createSource(context.contentResolver, source)).asImageBitmap()
                                } else {
                                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    context.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                                    val options = BitmapFactory.Options()
                                    while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > MAX_IMAGE_DIMENSION) {
                                        options.inSampleSize *= 2
                                    }
                                    context.contentResolver.openInputStream(source)?.use {
                                        BitmapFactory.decodeStream(it, null, options)?.asImageBitmap()
                                    }
                                }
                            }.getOrNull()
                        }
                        value = local ?: workspace?.let { runCatching { Images.load(it, path, 2048) }.getOrNull() }
                            ?: upload.preview
                    }
                    var unavailable by remember(upload.id) { mutableStateOf(false) }
                    if (source != null && upload.mime.startsWith("video/") && !unavailable) {
                        var player by remember(source) { mutableStateOf<android.widget.VideoView?>(null) }
                        var playing by remember(source) { mutableStateOf(false) }
                        var position by remember(source) { mutableStateOf(0f) }
                        androidx.compose.runtime.LaunchedEffect(playing) {
                            while (playing) {
                                position = player?.currentPosition?.toFloat() ?: 0f
                                kotlinx.coroutines.delay(250)
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                            androidx.compose.ui.viewinterop.AndroidView(
                                factory = { ctx ->
                                    android.widget.VideoView(ctx).apply {
                                        setOnErrorListener { _, _, _ -> playing = false; unavailable = true; true }
                                        setOnPreparedListener { player = this; it.seekTo(1) }
                                        setOnCompletionListener { playing = false; position = 0f; seekTo(0) }
                                        setVideoURI(source)
                                    }
                                },
                                onRelease = { it.stopPlayback() },
                            )
                        }
                        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.FilledTonalButton(enabled = player != null, onClick = {
                                if (playing) player?.pause() else player?.start()
                                playing = !playing
                            }) { Text(if (playing) "Pause" else "Play") }
                            androidx.compose.material3.Slider(
                                value = position, modifier = Modifier.weight(1f).padding(start = 12.dp),
                                valueRange = 0f..(player?.duration ?: 1).coerceAtLeast(1).toFloat(),
                                enabled = player != null,
                                onValueChange = { position = it; player?.seekTo(it.toInt()) },
                            )
                        }
                    } else {
                        bitmap?.let { Image(it, upload.name, Modifier.fillMaxWidth().weight(1f), contentScale = ContentScale.Fit) }
                        if (unavailable) Text("Video preview unavailable", Modifier.padding(16.dp))
                    }
                    if (source != null && upload.mime.startsWith("text/")) {
                        val excerpt by androidx.compose.runtime.produceState<String?>(null, source) {
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    context.contentResolver.openInputStream(source)?.bufferedReader()?.use { reader ->
                                        val chars = CharArray(2048)
                                        val length = reader.read(chars)
                                        if (length > 0) String(chars, 0, length) else null
                                    }
                                }.getOrNull()
                            }
                        }
                        excerpt?.let { Text(it, maxLines = 10, overflow = TextOverflow.Ellipsis) }
                    }
                    Text(upload.mime + " · " + android.text.format.Formatter.formatFileSize(context, upload.size),
                        Modifier.padding(16.dp), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                }
        }
    }
    Box(modifier.size(88.dp)) {
        Box(
            Modifier.align(Alignment.BottomStart).testTag("composer.preview.${upload.id}").size(72.dp).clip(RoundedCornerShape(18.dp))
                .background(if (failed) scheme.errorContainer else scheme.surfaceContainerHighest)
                .let {
                    when {
                        failed && onRetry != null -> it.clickable(role = Role.Button, onClickLabel = "Retry ${upload.name}", onClick = onRetry)
                        !failed && path != null -> it.clickable(role = Role.Button, onClickLabel = "Preview ${upload.name}") { show = true }
                        else -> it
                    }
                },
        ) {
            val image = upload.preview
            if (image != null) Image(image, upload.name, contentScale = ContentScale.Crop, modifier = Modifier.size(72.dp))
            else Column(Modifier.padding(8.dp)) {
                Icon(if (failed) Icons.Rounded.ErrorOutline else Icons.Rounded.Description, null, Modifier.size(20.dp), tint = if (failed) scheme.error else scheme.onSurfaceVariant)
                Text(upload.name, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (upload.path == null && !failed) Box(Modifier.size(72.dp).background(scheme.scrim.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                val progress = upload.progress
                if (progress == null) bot.openbot.nativeapp.ui.common.LoadingIndicator(Modifier.size(28.dp))
                else androidx.compose.material3.CircularProgressIndicator({ progress }, Modifier.size(28.dp), strokeWidth = 3.dp)
            }
            if (failed) Box(Modifier.size(72.dp).background(scheme.scrim.copy(alpha = 0.48f)), contentAlignment = Alignment.Center) {
                Icon(if (onRetry != null) Icons.Rounded.Refresh else Icons.Rounded.ErrorOutline, "Retry upload", Modifier.size(24.dp), tint = Color.White)
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).size(48.dp).composerFocus()
                .clickable(role = Role.Button, onClickLabel = "Remove ${upload.name}", onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, "Remove", Modifier.size(28.dp).background(scheme.scrim.copy(alpha = 0.65f), CircleShape).padding(5.dp), tint = scheme.inverseOnSurface) }
    }
}

private fun nameOf(context: Context, uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
    var size = -1L
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
    }
    return name to size
}

@androidx.annotation.RequiresApi(28)
internal fun decodePhoto(source: ImageDecoder.Source, limit: Int = MAX_IMAGE_DIMENSION): Bitmap =
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val w = info.size.width
        val h = info.size.height
        val maxDim = maxOf(w, h)
        if (maxDim > limit) {
            val scale = limit.toFloat() / maxDim.toFloat()
            decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
        }
    }

/**
 * Decodes HEIC/HEIF/AVIF or >10 MB images into a server-accepted JPEG <= 10 MB so photos upload reliably
 * to `/api/attachments` even on devices that shoot HEIC or high-megapixel RAW/JPEG.
 */
private fun prepareImageBytesForUpload(bytes: ByteArray, mime: String, name: String): Triple<ByteArray, String, String> {
    val isImage = mime.startsWith("image/") && mime != "image/svg+xml"
    if (!isImage) return Triple(bytes, mime, name)
    val needsTranscode = mime !in UploadMedia.DIRECT_IMAGE_MIMES || bytes.size.toLong() > UploadMedia.IMAGE_ATTACHMENT_MAX_BYTES
    if (!needsTranscode) return Triple(bytes, mime, name)

    val bitmap = photoFrom(bytes) ?: return Triple(bytes, mime, name)

    var current: Bitmap = bitmap
    try {
        // Lower the quality first, then the size: a busy 2560 px photo can still exceed the 10 MB image limit.
        repeat(3) {
            for (quality in intArrayOf(88, 76, 62)) {
                val out = ByteArrayOutputStream()
                if (current.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                    val encoded = out.toByteArray()
                    if (encoded.size.toLong() <= UploadMedia.IMAGE_ATTACHMENT_MAX_BYTES) {
                        val base = name.substringBeforeLast('.', name)
                        return Triple(encoded, "image/jpeg", "$base.jpg")
                    }
                }
            }
            val smaller = Bitmap.createScaledBitmap(current, (current.width * 0.7f).toInt().coerceAtLeast(1), (current.height * 0.7f).toInt().coerceAtLeast(1), true)
            if (smaller !== current) current.recycle()
            current = smaller
        }
    } finally {
        current.recycle()
    }
    return Triple(bytes, mime, name)
}

/** A picture the right way up, no larger than an upload may be. Null when the bytes are no picture. */
internal fun photoFrom(bytes: ByteArray): Bitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        decodePhoto(source)
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxDim / sample > MAX_IMAGE_DIMENSION) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?.let { upright(it, bytes) }
    }
}.getOrNull()

/**
 * BitmapFactory (used below API 28) ignores EXIF orientation, and the JPEG we re-encode carries none, so a portrait
 * camera photo would arrive sideways. Rotates/flips the decoded bitmap to how the camera meant it.
 */
private fun upright(bitmap: Bitmap, bytes: ByteArray): Bitmap {
    val orientation = runCatching {
        android.media.ExifInterface(bytes.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)
    val matrix = android.graphics.Matrix()
    when (orientation) {
        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
        android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
        android.media.ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.preScale(-1f, 1f) }
        android.media.ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.preScale(-1f, 1f) }
        else -> return bitmap
    }
    val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (turned !== bitmap) bitmap.recycle()
    return turned
}

internal fun uploadErrorMessage(e: Throwable): String = when (e) {
    is HttpError -> (e.answer as? JsonObject)?.str("error")?.takeIf { it.isNotBlank() } ?: "Upload refused (${e.status})"
    is SecurityException -> "Permission denied reading this file"
    else -> e.message?.takeIf { it.isNotBlank() && it.length <= 120 } ?: "Upload failed"
}

/** Hosts before message-attachments-v1 take ten files in a message. */
internal fun maxUploads(workspace: Workspace) =
    if (workspace.integrations.value?.offered?.contains(io.github.ichiro786.openbotnative.data.openbot.MANY_ATTACHMENTS) == true) 50 else 10

/** Reads a picked document/photo, normalizes MIME/HEIC/size, and uploads it to the workspace, surfacing errors cleanly. */
private val uploadLock = Mutex()

internal fun CoroutineScope.attach(
    context: Context,
    workspace: Workspace,
    state: ComposerState,
    uri: Uri,
    snackbar: SnackbarHostState?,
    replaceId: String? = null,
) {
    val most = maxUploads(workspace)
    if (replaceId == null && state.uploads.size >= most) {
        launch { snackbar?.showSnackbar("Attach up to $most files per message.") }
        return
    }
    val limit = if (workspace.isOpenBot) bot.openbot.nativeapp.data.openbot.OPENBOT_ATTACHMENT_BYTES.toLong() else MAX_UPLOAD_BYTES.toLong()
    val tooLarge = "Larger than ${limit / (1024 * 1024)} MB"
    var rawName = uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
    val id = replaceId ?: UUID.randomUUID().toString()
    val entry = Upload(id, rawName, "application/octet-stream", -1, sourceUri = uri.toString())
    val existingIndex = state.uploads.indexOfFirst { it.id == id }
    if (existingIndex >= 0) state.uploads[existingIndex] = entry else state.uploads += entry

    fun update(change: (Upload) -> Upload) = state.updateUpload(id, change)

    suspend fun fail(reason: String) {
        update { it.copy(failed = reason) }
        snackbar?.showSnackbar("Couldn't attach $rawName: $reason")
    }

    launch {
        try {
            uploadLock.withLock {
                if (!state.hasUpload(id)) return@withLock
                val (metadata, declaredMime) = withContext(Dispatchers.IO) {
                    nameOf(context, uri) to runCatching { context.contentResolver.getType(uri) }.getOrNull()
                }
                rawName = metadata.first
                val size = metadata.second
                update { it.copy(name = rawName, size = size) }
                require(size <= limit) { tooLarge }
                // Stage one bounded file at a time, avoiding a growing in-memory stream and its second
                // full-size copy, including for unknown-length URIs. A large one is sent from the file itself.
                val staged = withContext(Dispatchers.IO) { File.createTempFile("upload-", ".tmp", context.cacheDir) }
                try {
                val rawBytes = withContext(Dispatchers.IO) {
                    val file = staged
                        val input = context.contentResolver.openInputStream(uri) ?: error("Could not open attachment")
                        input.use {
                            file.outputStream().use { out ->
                                val buffer = ByteArray(64 * 1024)
                                var total = 0L
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    total += read
                                    require(total <= limit) { tooLarge }
                                    out.write(buffer, 0, read)
                                }
                                require(total > 0) { "The file is empty" }
                            }
                        }
                        // Pictures may be turned and shrunk first, so they need their bytes. The rest only needs a look.
                        if (file.length() <= MAX_UPLOAD_BYTES || declaredMime?.startsWith("image/") == true && file.length() <= 60L * 1024 * 1024) file.readBytes()
                        else file.inputStream().use { input -> ByteArray(4096).let { head -> head.copyOf(input.read(head).coerceAtLeast(0)) } }
                }
                val large = rawBytes.size.toLong() != staged.length()
                val detectedMime = UploadMedia.normalizeMime(declaredMime, rawName, rawBytes)
                val (uploadBytes, uploadMime, uploadName) = withContext(Dispatchers.IO) {
                    if (large) Triple(rawBytes, detectedMime, rawName) else prepareImageBytesForUpload(rawBytes, detectedMime, rawName)
                }
                val isImage = uploadMime.startsWith("image/") && uploadMime != "image/svg+xml"
                val thumbnail = when {
                    isImage && !large -> runCatching { Images.decode(uploadBytes, 128) }.getOrNull()
                    uploadMime.startsWith("video/") && android.os.Build.VERSION.SDK_INT >= 29 -> withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.loadThumbnail(uri, android.util.Size(512, 512), null).asImageBitmap()
                        }.getOrNull()
                    }
                    else -> null
                }
                if (!state.hasUpload(id)) return@withLock
                update { it.copy(name = uploadName, mime = uploadMime, size = if (large) staged.length() else uploadBytes.size.toLong(), image = isImage, preview = thumbnail) }
                require(uploadBytes.size <= limit) { tooLarge }
                val saved = coroutineScope {
                    val send = async {
                        if (large) workspace.uploadAttachment(uploadName, uploadMime, staged) { progress -> launch { update { it.copy(progress = progress) } } }
                        else workspace.uploadAttachment(uploadName, uploadMime, uploadBytes) { progress -> launch { update { it.copy(progress = progress) } } }
                    }
                    // Taking the file off the message also stops sending it.
                    val removed = launch { snapshotFlow { state.hasUpload(id) }.first { !it }; send.cancel() }
                    try { send.await() } finally { removed.cancel() }
                }
                if (!state.hasUpload(id)) workspace.discardAttachment(saved.path)
                else update { it.copy(path = saved.path, name = saved.name, mime = saved.mime ?: uploadMime, image = saved.image, size = saved.bytes, failed = null) }
                } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { staged.delete() } }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            fail("Upload timed out")
        } catch (e: CancellationException) {
            if (state.hasUpload(id)) throw e
        } catch (e: Exception) {
            fail(uploadErrorMessage(e))
        }
    }
}

/** The composer wired to the device: photo picker (with document fallback), camera, documents, dictation, drafts, and sending. */
@OptIn(FlowPreview::class)
@Composable
fun Composer(
    state: ComposerState,
    workspace: Workspace,
    settings: Settings,
    draftScope: CoroutineScope,
    singleWorkspace: Boolean,
    botId: String?,
    roomId: String?,
    threadId: String,
    working: Boolean,
    online: Boolean,
    placeholder: String,
    onSent: () -> Unit,
    modifier: Modifier = Modifier,
    members: List<Bot> = emptyList(),
    model: ModelSelection? = null,
    instances: List<Instance>? = null,
    onModel: (() -> Unit)? = null,
    onCall: (() -> Unit)? = null,
    messages: List<Message>? = null,
    bots: List<Bot> = emptyList(),
    rooms: List<Room> = emptyList(),
    referencesOffered: Boolean = true,
    referencesFiles: Boolean = true,
    /** Set where the message goes somewhere other than the chat itself, such as one of its threads. */
    deliver: ((text: String, attachments: List<bot.openbot.nativeapp.protocol.Attachment>, reply: String?) -> Unit)? = null,
    stop: (() -> Unit)? = null,
    speech: SpeechConfig = SpeechConfig(),
) {
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }

    val key = remember(state) { draftKey(workspace.saved.place.id, botId, roomId, threadId) }
    suspend fun saveDraft() {
        try { settings.saveDraft(key, state.draftText) }
        catch (_: java.io.IOException) { snackbar.showSnackbar("Draft kept in memory. Could not save it on this phone.") }
    }
    LaunchedEffect(state) {
        if (!state.restored) {
            val draft = try { settings.draft(key, threadId.takeIf { singleWorkspace && !workspace.isOpenBot }) }
            catch (_: java.io.IOException) { snackbar.showSnackbar("Could not load this draft."); return@LaunchedEffect }
            if (!state.restored && state.draftText.isEmpty() && draft.isNotEmpty() && state.editing == null) state.insert(draft)
            state.restored = true
        }
        snapshotFlow { state.draftText }.debounce(400).collect { saveDraft() }
    }
    DisposableEffect(state) {
        onDispose {
            state.picker = false
            if (state.restored || state.draftText.isNotEmpty()) draftScope.launch { saveDraft() }
        }
    }

    fun refocus() { runCatching { focus.requestFocus() } }

    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        uris.forEach { draftScope.attach(context.applicationContext, workspace, state, it, snackbar) }
        refocus()
    }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.take(50).forEach { draftScope.attach(context.applicationContext, workspace, state, it, snackbar) }
        refocus()
    }
    var shot by androidx.compose.runtime.saveable.rememberSaveable(key) { mutableStateOf<Uri?>(null) }
    var scanning by androidx.compose.runtime.saveable.rememberSaveable(key) { mutableStateOf(false) }
    var scanned by remember(state) { mutableStateOf<Uri?>(null) }
    fun attachFile(file: File) = draftScope.attach(context.applicationContext, workspace, state, FileProvider.getUriForFile(context, "${context.packageName}.files", file), snackbar)
    /** Keeps a copy: a keyboard or the clipboard lends its picture only for a moment. */
    fun attachPicture(uri: Uri, type: String?, release: () -> Unit = {}) {
        draftScope.launch {
            try {
                attachFile(withContext(Dispatchers.IO) {
                    val kind = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "png"
                    val file = File(File(context.cacheDir, "camera").apply { mkdirs() }, "picture-${System.currentTimeMillis()}.$kind")
                    checkNotNull(context.contentResolver.openInputStream(uri)).use { from -> file.outputStream().use { from.copyTo(it) } }
                    file
                })
            } catch (e: CancellationException) { throw e } catch (_: Exception) { snackbar.showSnackbar("Couldn't paste that picture") } finally { release() }
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = shot
        if (scanning) { scanning = false; if (ok) scanned = uri else if (scanned == null) refocus() }
        else { if (ok && uri != null) draftScope.attach(context.applicationContext, workspace, state, uri, snackbar); refocus() }
    }
    fun takePhoto() {
        runCatching {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File(dir, "photo-${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            shot = uri
            camera.launch(uri)
        }.onFailure {
            scope.launch { snackbar.showSnackbar("Couldn't open camera") }
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) takePhoto() else { scanning = false; scope.launch { snackbar.showSnackbar("Camera permission is needed to take photos") } }
    }
    val prefs by settings.phase3.collectAsStateWithLifecycle(Phase3Prefs())
    var partial by remember(state) { mutableStateOf<String?>(null) }
    val dictate by rememberUpdatedState<(String) -> Unit> { text ->
        partial = null
        state.insert(text)
        val original = state.text
        if (!workspace.isOpenBot && prefs.voiceCleanup) draftScope.launch {
            try {
                val cleaned = checkNotNull(workspace.client).voiceClean(text)
                if (state.text == original && cleaned.isNotBlank()) {
                    val next = original.text.removeSuffix(text) + cleaned
                    state.text = TextFieldValue(next, TextRange(next.length))
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { snackbar.showSnackbar("Cleanup unavailable. Kept your dictation.") }
        }
    }
    val hearingSession by workspace.integrations.collectAsStateWithLifecycle()
    val spoken = speech.listener(hearingSession?.can(HOST_HEARING) == true)
    val recorder = remember(state) { SpeechRecorder() }
    var recording by remember(state) { mutableStateOf<Job?>(null) }
    fun record() {
        partial = "Listening… tap the microphone when you're done"
        recording = scope.launch {
            try {
                val pcm = recorder.record()
                // Less than a third of a second holds no words.
                if (pcm.size > SpeechRecorder.RATE * 2 / 3) {
                    partial = "Writing it down…"
                    val wav = wrapPcmAsWav(pcm)
                    val text = if (spoken == HearWith.Host) (workspace.integrations.value ?: throw SpeechFailure("Your server isn't connected.")).transcribe(wav)
                        else SpeechClient().hear(speech, wav, prefs.voiceLanguage.substringBefore('-').takeIf { it.length == 2 })
                    if (text.isBlank()) snackbar.showSnackbar("No speech detected") else dictate(text)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: SpeechFailure) { snackbar.showSnackbar(speechProblem(e)) }
            catch (e: Exception) { snackbar.showSnackbar(integrationError(e)) }
            finally { partial = null; recording = null }
        }
    }
    DisposableEffect(recorder) { onDispose { recorder.stop() } }
    val inline = remember(state, context) {
        InlineDictation(context, { partial = it }, { dictate(it) }) { reason ->
            partial = null
            scope.launch { snackbar.showSnackbar(reason) }
        }
    }
    DisposableEffect(inline) { onDispose { inline.stop() } }
    fun listen() {
        partial = "Listening…"
        try { inline.start(prefs.voiceLanguage, offline = spoken == HearWith.Offline) }
        catch (_: Exception) {
            partial = null
            scope.launch { snackbar.showSnackbar("Speech recognition unavailable") }
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { if (spoken in listOf(HearWith.Phone, HearWith.Offline)) listen() else record() } else scope.launch { snackbar.showSnackbar("Allow microphone access to dictate") }
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { dictate(it) }
        refocus()
    }
    val voiceIntent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    }
    val useInline = remember(inline, prefs.voiceInlineDictation, spoken) { spoken !in listOf(HearWith.Phone, HearWith.Offline) || spoken == HearWith.Offline && inline.isAvailable(true) || prefs.voiceInlineDictation && inline.isAvailable() }
    val canDictate = remember(useInline) { useInline || voiceIntent.resolveActivity(context.packageManager) != null }

    fun sent() {
        state.clear()
        state.restored = true
        draftScope.launch { saveDraft() }
        onSent()
    }

    fun sendNow(followUp: String?) {
        val editing = state.editing
        if (editing != null && botId != null) {
            val text = state.text.text.trim()
            val kept = splitAttachments(editing.text)
            val full = composeMessage(text, kept.images, kept.files)
            if (state.savingEdit) return
            state.savingEdit = true
            workspace.actThen({ accepted ->
                state.savingEdit = false
                if (accepted && state.editing === editing && state.text.text.trim() == text) sent()
            }) { it.edit(botId, threadId, editing.id, full) }
        } else {
            val draft = if (workspace.isOpenBot) state.text.text.trim() else state.outgoing()
            val outgoing = if (roomId != null) everyoneCommand(draft) else if (workspace.isOpenBot) withTags(draft, state.activeRefs(draft)) else draft
            val attachments = if (workspace.isOpenBot) state.uploads.mapNotNull { upload ->
                upload.path?.let { bot.openbot.nativeapp.protocol.Attachment("openbot", it, upload.mime, upload.name, upload.size) }
            } else emptyList()
            if (deliver != null) {
                deliver(outgoing, attachments, state.replyTo?.id)
                sent()
                return
            }
            val activeRefs = state.activeRefs(outgoing)
            workspace.send(
                botId, roomId, threadId, outgoing, state.replyTo?.id,
                mentions = if (roomId != null) mentioned(outgoing, members) else emptyList(),
                refs = activeRefs,
                followUp = if (working) followUp else null,
                attachments = attachments,
            )
            sent()
        }
    }

    val query = state.mentionQuery()
    val matches = if (roomId != null && query != null) members.filter { it.name.startsWith(query, ignoreCase = true) || it.name.contains(" $query", ignoreCase = true) } else emptyList()
    val everyone = roomId != null && query != null && members.size > 1 && "everyone".startsWith(query, ignoreCase = true)
    val madeInChat = remember(messages) { MessageRefs.madeInChat(messages) }
    val activeRefs = state.activeRefs()
    val knownTagNames = remember(members, state.refs.toList(), madeInChat) {
        (members.map { it.name } + state.refs.map { it.label } + madeInChat.map { it.value.label }).distinct()
    }
    val refSearch = if (referencesOffered && !workspace.isOpenBot && state.editing == null && query != null && !MessageRefs.queryAfterTag(query, knownTagNames)) query else null
    val tagSearch = query?.takeIf { workspace.isOpenBot && botId != null && roomId == null && state.editing == null && !MessageRefs.queryAfterTag(it, knownTagNames) }
    val tagSession by workspace.integrations.collectAsStateWithLifecycle()
    var tagFinds by remember(threadId, tagSession) { mutableStateOf<List<TagChoice>>(emptyList()) }
    LaunchedEffect(threadId, tagSession, tagSearch != null) {
        val session = tagSession
        if (tagSearch != null && session != null && botId != null) tagFinds = session.tagChoices(botId, threadId)
    }
    val tagChoices = remember(tagSearch, tagFinds, bots) {
        if (tagSearch == null) emptyList() else {
            val agents = workspace.state.value.bots.filter { it.id != botId && !it.hidden }.map { TagChoice(ChatTag("agent", tagName(it.name), it.id), "Agent") }
            matchTags(agents + tagFinds, tagSearch)
        }
    }
    var remoteFiles by remember(threadId) { mutableStateOf<List<ReferenceFile>>(emptyList()) }
    LaunchedEffect(threadId, refSearch, referencesFiles, online) {
        if (refSearch == null || !referencesFiles || !online) {
            if (refSearch == null) remoteFiles = emptyList()
            return@LaunchedEffect
        }
        delay(150)
        remoteFiles = runCatching { workspace.client?.referenceFiles(threadId, refSearch) }.getOrNull().orEmpty()
    }
    val usePassed = bots.isNotEmpty() || rooms.isNotEmpty() || refSearch == null
    val refSourcesFlow = remember(workspace, usePassed, bots, rooms) {
        if (usePassed) kotlinx.coroutines.flow.flowOf(bots to rooms)
        else workspace.state.map { it.refTargets() }.distinctUntilChanged()
    }
    val (refBots, refRooms) = refSourcesFlow.collectAsStateWithLifecycle(
        remember(workspace, usePassed, bots, rooms) {
            if (usePassed) bots to rooms else workspace.state.value.refTargets()
        }
    ).value
    val refChoices = remember(refSearch, madeInChat, refBots, refRooms, threadId, remoteFiles) {
        if (refSearch == null) emptyList()
        else MessageRefs.choices(refSearch, madeInChat, refBots, refRooms, threadId, remoteFiles)
    }

    Column(modifier) {
        partial?.let { Text(it, Modifier.padding(horizontal = 20.dp), maxLines = 2, style = MaterialTheme.typography.bodyMedium) }
        if (botId != null && roomId == null) QueuedStrip(workspace, botId, threadId, working)
        AnimatedVisibility(tagChoices.isNotEmpty(), enter = fadeIn(motion.effects()) + expandVertically(motion.size), exit = fadeOut(motion.effectsFast()) + shrinkVertically(motion.sizeFast)) {
            TagPanel(tagChoices) { state.insertRef(MessageRef(kind = it.tag.kind, id = it.tag.id, label = it.tag.name)) }
        }
        AnimatedVisibility(refChoices.isNotEmpty(), enter = fadeIn(motion.effects()) + expandVertically(motion.size), exit = fadeOut(motion.effectsFast()) + shrinkVertically(motion.sizeFast)) {
            RefPickerPanel(
                choices = refChoices,
                onPick = { choice ->
                    state.insertRef(choice.value)
                    focus.requestFocus()
                },
            )
        }
        AnimatedVisibility(matches.isNotEmpty() || everyone, enter = fadeIn(motion.effects()) + expandVertically(motion.size), exit = fadeOut(motion.effectsFast()) + shrinkVertically(motion.sizeFast)) {
            MentionChips(matches, everyone, onEveryone = { state.completeMention("everyone"); focus.requestFocus() }) { state.completeMention(it.name); focus.requestFocus() }
        }
        AnimatedVisibility(activeRefs.isNotEmpty(), enter = fadeIn(motion.effects()) + expandVertically(motion.size), exit = fadeOut(motion.effectsFast()) + shrinkVertically(motion.sizeFast)) {
            ActiveRefsRow(refs = activeRefs, onRemove = { state.removeRef(it) })
        }
        PicturesFromKeyboard(::attachPicture) { ComposerBar(
            state = state,
            working = working,
            enabled = online,
            placeholder = placeholder,
            focus = focus,
            model = model,
            instances = instances,
            onModel = onModel,
            previewWorkspace = workspace,
            onRetryUpload = { failedUpload ->
                val rawUri = failedUpload.sourceUri ?: return@ComposerBar
                draftScope.attach(context.applicationContext, workspace, state, Uri.parse(rawUri), snackbar, replaceId = failedUpload.id)
            },
            onSend = { sendNow(null) },
            onSendAs = if (!workspace.isOpenBot && botId != null && roomId == null) ({ followUp -> sendNow(followUp) }) else null,
            onStop = { stop?.invoke() ?: workspace.interrupt(botId, roomId, threadId) },
            onPhotos = {
                val launched = runCatching {
                    photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }.isSuccess
                if (!launched) {
                    runCatching { documents.launch(arrayOf("image/*")) }
                        .onFailure { scope.launch { snackbar.showSnackbar("Couldn't open photo picker") } }
                }
            },
            onCamera = {
                scanning = false
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) takePhoto()
                else cameraPermission.launch(Manifest.permission.CAMERA)
            },
            onFiles = {
                runCatching { documents.launch(arrayOf("*/*")) }
                    .onFailure { scope.launch { snackbar.showSnackbar("Couldn't open file picker") } }
            },
            onVoice = if (canDictate) ({
                when {
                    recording != null -> recorder.stop()
                    !useInline -> voice.launch(voiceIntent)
                    partial != null -> { inline.stop(); partial = null }
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                        if (spoken in listOf(HearWith.Phone, HearWith.Offline)) listen() else record()
                    else -> mic.launch(Manifest.permission.RECORD_AUDIO)
                }
            }) else null,
            onCall = onCall,
            more = buildList {
                add(MenuAction("Scan a document", Icons.Rounded.DocumentScanner, "composer.scan") {
                    scanning = true
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) takePhoto()
                    else cameraPermission.launch(Manifest.permission.CAMERA)
                })
                copiedPicture(context)?.let { (uri, type) -> add(MenuAction("Paste picture", Icons.Rounded.ContentPaste, "composer.pastePicture") { attachPicture(uri, type) }) }
            },
        ) }
        scanned?.let { photo ->
            ScanDialog(photo, { scanned = null; refocus() }, { scanning = true; takePhoto() }) { file -> scanned = null; attachFile(file); refocus() }
        }
    }
}

/** The picture on the clipboard. Only its type is looked at here, so the phone shows no "pasted" note. */
private fun copiedPicture(context: Context): Pair<Uri, String>? = runCatching {
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
    val type = clipboard.primaryClipDescription?.let { about -> (0 until about.mimeTypeCount).map(about::getMimeType).firstOrNull { it.startsWith("image/") } } ?: return null
    clipboard.primaryClip?.getItemAt(0)?.uri?.let { it to type }
}.getOrNull()

/** Lets the keyboard put pictures, stickers and GIFs into the fields of [content]. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun PicturesFromKeyboard(take: (uri: Uri, type: String?, release: () -> Unit) -> Unit, content: @Composable () -> Unit) {
    val taker by rememberUpdatedState(take)
    // One interceptor for as long as the field lives: a new one would restart the keyboard.
    val interceptor = remember { androidx.compose.ui.platform.PlatformTextInputInterceptor { request, next ->
        next.startInputMethod(object : androidx.compose.ui.platform.PlatformTextInputMethodRequest {
            override fun createInputConnection(outAttributes: android.view.inputmethod.EditorInfo): android.view.inputmethod.InputConnection {
                val base = request.createInputConnection(outAttributes)
                androidx.core.view.inputmethod.EditorInfoCompat.setContentMimeTypes(outAttributes, arrayOf("image/*"))
                @Suppress("DEPRECATION")
                return androidx.core.view.inputmethod.InputConnectionCompat.createWrapper(base, outAttributes) { info, flags, _ ->
                    val asks = flags and androidx.core.view.inputmethod.InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0
                    if (asks && runCatching { info.requestPermission() }.isFailure) false
                    else {
                        val about = info.description
                        taker(info.contentUri, (0 until about.mimeTypeCount).map(about::getMimeType).firstOrNull { it.startsWith("image/") }) { runCatching { info.releasePermission() } }
                        true
                    }
                }
            }
        })
    } }
    androidx.compose.ui.platform.InterceptPlatformTextInput(interceptor, content)
}

@Composable
private fun ActiveRefsRow(refs: List<MessageRef>, onRemove: (MessageRef) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptic = rememberHaptic()
    LazyRow(
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("composer.refs"),
    ) {
        items(refs, key = { it.key() }) { ref ->
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(scheme.secondaryContainer)
                    .clickable(role = Role.Button, onClickLabel = "Remove ${ref.label}") {
                        haptic(Haptic.TAP)
                        onRemove(ref)
                    }
                    .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                    .testTag("composer.ref.${ref.kind}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(refKindIcon(ref.kind), null, Modifier.size(15.dp), tint = scheme.onSecondaryContainer)
                Spacer(Modifier.width(6.dp))
                Text(
                    ref.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Rounded.Close, "Remove", Modifier.size(14.dp), tint = scheme.onSecondaryContainer.copy(alpha = 0.75f))
            }
        }
    }
}

/** The draft with each tag it still holds written the way the server reads it, longest name first. */
internal fun withTags(text: String, refs: List<MessageRef>): String {
    val tags = refs.filter { it.kind in tagKinds && it.id != null && it.label.isNotBlank() }.sortedByDescending { it.label.length }
    if (tags.isEmpty()) return text
    val pattern = Regex("@(" + tags.joinToString("|") { Regex.escape(it.label) } + ")(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE)
    return pattern.replace(text) { match ->
        val tag = tags.first { it.label.equals(match.groupValues[1], ignoreCase = true) }
        if (MessageRefs.isMentionBoundary(text, match.range.first)) writeTag(ChatTag(tag.kind, tag.label, tag.id!!)) else match.value
    }
}
private val tagKinds = linkedMapOf("agent" to "Agents", "tab" to "Open tabs", "thread" to "Threads", "skill" to "Skills", "mcp" to "Apps")

/** At most five of each kind, those that start with what was typed first. */
internal fun matchTags(all: List<TagChoice>, query: String): List<TagChoice> {
    val typed = query.trim()
    fun rank(choice: TagChoice) = when { choice.tag.name.startsWith(typed, true) -> 0; choice.tag.name.contains(typed, true) -> 1; typed.length > 2 && choice.detail.contains(typed, true) -> 2; else -> 3 }
    return tagKinds.keys.flatMap { kind -> all.filter { it.tag.kind == kind && rank(it) < 3 }.sortedBy(::rank).take(5) }
}

@Composable
private fun TagPanel(choices: List<TagChoice>, onPick: (TagChoice) -> Unit) {
    val haptic = rememberHaptic()
    LazyColumn(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).heightIn(max = 260.dp)
            .glass(RoundedCornerShape(24.dp), surface = Surface.Overlay, style = LocalOpenBot.current.chat).padding(vertical = 6.dp).testTag("tag.picker"),
    ) {
        choices.groupBy { it.tag.kind }.forEach { (kind, rows) ->
            item(key = "head.$kind") { Text(tagKinds.getValue(kind), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(rows, key = { "$kind:${it.tag.id}" }) { choice ->
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Tag ${choice.tag.name}") { haptic(Haptic.TAP); onPick(choice) }.padding(horizontal = 16.dp, vertical = 9.dp).testTag("tag.choice")) {
                    Text(choice.tag.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (choice.detail.isNotBlank()) Text(choice.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun RefPickerPanel(choices: List<RefChoice>, onPick: (RefChoice) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptic = rememberHaptic()
    val grouped = remember(choices) { choices.groupBy { it.section } }
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .heightIn(max = 220.dp)
            .glass(RoundedCornerShape(24.dp), surface = Surface.Overlay, style = LocalOpenBot.current.chat)
            .padding(vertical = 6.dp)
            .testTag("ref.picker"),
    ) {
        grouped.forEach { (section, sectionChoices) ->
            item(key = "hdr.${section.name}") {
                val label = when (section) {
                    RefSection.MADE -> "In this chat"
                    RefSection.CHATS -> "Other chats"
                    RefSection.FILES -> "Files"
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            items(sectionChoices, key = { "${it.section.name}:${it.value.key()}" }) { choice ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClickLabel = "Reference ${choice.value.label}") {
                            haptic(Haptic.TAP)
                            onPick(choice)
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                        .testTag("ref.choice"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(32.dp).background(scheme.secondaryContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            refKindIcon(choice.value.kind),
                            contentDescription = null,
                            tint = scheme.onSecondaryContainer,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            choice.value.label,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!choice.detail.isNullOrBlank()) {
                            Text(
                                choice.detail!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MentionChips(bots: List<Bot>, everyone: Boolean, onEveryone: () -> Unit, onPick: (Bot) -> Unit) {
    val haptic = rememberHaptic()
    LazyRow(
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).testTag("mention.list"),
    ) {
        if (everyone) item(key = "@everyone") {
            Row(
                Modifier.clip(CircleShape).glass(CircleShape, style = LocalOpenBot.current.chat).clickable(role = Role.Button) { haptic(Haptic.TAP); onEveryone() }
                    .padding(start = 12.dp, end = 14.dp, top = 9.dp, bottom = 9.dp).testTag("mention.everyone"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Groups, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("@everyone", style = MaterialTheme.typography.labelLarge)
            }
        }
        items(bots, key = { it.id }) { bot ->
            Row(
                Modifier.clip(CircleShape).glass(CircleShape, style = LocalOpenBot.current.chat).clickable(role = Role.Button) { haptic(Haptic.TAP); onPick(bot) }
                    .padding(start = 4.dp, end = 14.dp, top = 4.dp, bottom = 4.dp).testTag("mention.${bot.name}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BotAvatar(bot.name, bot.body, bot.tint, 30.dp)
                Spacer(Modifier.width(8.dp))
                Text("@${bot.name}", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Messages waiting for the bot's running turn (the server's steer queue): each can be steered in now, or taken back.
 * They leave the strip when the server drains, steers or cancels them.
 */
@Composable
private fun QueuedStrip(workspace: Workspace, botId: String, threadId: String, working: Boolean) {
    val queue = remember(workspace, threadId) { workspace.state.map { it.steerQueue[threadId].orEmpty() }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(remember(workspace, threadId) { workspace.state.value.steerQueue[threadId].orEmpty() }).value
    val scheme = MaterialTheme.colorScheme
    val haptic = rememberHaptic()
    AnimatedVisibility(queue.isNotEmpty(), enter = fadeIn(motion.effects()) + expandVertically(motion.size), exit = fadeOut(motion.effectsFast()) + shrinkVertically(motion.sizeFast)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).testTag("composer.queue"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            queue.forEachIndexed { index, item ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainerHigh)
                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(item.why ?: "Waiting for this turn", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.text, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (working && (!workspace.isOpenBot || item.expectedTurn != null)) TextButton(onClick = { haptic(Haptic.CONFIRM); workspace.steerQueued(botId, threadId, item.queueId) }, modifier = Modifier.testTag("queue.steer")) { Text("Steer now") }
                    if (workspace.isOpenBot) QueueMenu(workspace, botId, queue, index)
                    IconButton(onClick = { haptic(Haptic.TAP); workspace.cancelQueued(botId, threadId, item.queueId) }, modifier = Modifier.testTag("queue.cancel")) {
                        Icon(Icons.Rounded.Close, "Take back", tint = scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private val EMPTY_REF_JSON = kotlinx.serialization.json.JsonObject(emptyMap())

/** Strips transcript messages and raw payloads so unrelated bot chatter does not recompose the `@` picker. */
private fun WorkspaceState.refTargets(): Pair<List<Bot>, List<Room>> =
    bots.map { it.copy(messages = null, raw = EMPTY_REF_JSON) } to
        rooms.map { it.copy(messages = null, raw = EMPTY_REF_JSON) }
