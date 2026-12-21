package bot.openbot.nativeapp.ui.pair

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.PairState
import bot.openbot.nativeapp.protocol.*
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.theme.DuskType
import bot.openbot.nativeapp.ui.theme.motion
import java.util.Locale

class PairDraft {
    var entered = false
    var pasted = false
    var value by mutableStateOf(TextFieldValue())
    var address by mutableStateOf("")
    var rejectedAddress by mutableStateOf(false)
    var advanced by mutableStateOf(false)

    fun clear() {
        pasted = false
        value = TextFieldValue()
        rejectedAddress = false
        address = ""
        advanced = false
    }
}

@Composable
fun CodeScreen(model: AppModel, onBack: () -> Unit, onScan: () -> Unit, onAccount: () -> Unit) {
    val draft = model.pairDraft
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val state by model.pair.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    var problem by remember { mutableStateOf<String?>(null) }
    var link by remember { mutableStateOf("") }
    val origin = Links.serverOrigin(draft.address)
    val addressError = when {
        draft.rejectedAddress -> "Enter only the server address. Paste pairing links in the code field."
        draft.address.isBlank() || origin != null -> null
        draft.address.trim().startsWith("http:", true) -> "Use an https address"
        else -> "That address isn’t valid. Use a host and an optional port from 1 to 65535."
    }
    LaunchedEffect(Unit) {
        if (state.editing && context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(state) {
        if (!state.editing) keyboard?.hide()
        if ((state as? PairState.Failed)?.failure == PairFailure.Unknown) draft.advanced = true
    }
    fun edit() {
        if (model.pair.value.editing) model.resetPairing()
        problem = null
    }
    fun paste(input: Scanned?) {
        edit()
        when (input) {
            null -> problem = "Paste a pairing link or a 12-character code."
            is Scanned.Code -> {
                draft.pasted = true
                draft.value = TextFieldValue(input.code, TextRange(input.code.length))
                draft.rejectedAddress = false
                draft.address = input.origin.orEmpty()
                draft.advanced = input.origin != null
            }
            else -> model.pairingInput(input, paste = true)
        }
    }
    fun submit() {
        if (!model.pair.value.editing) return
        when {
            link.isNotBlank() -> {
                val parsed = Links.readScanned(link)
                if (parsed is Scanned.OpenBot) {
                    link = ""
                    paste(parsed)
                } else problem = "Enter the full OpenBot mobile pairing link."
            }
            draft.value.text.length != 12 -> problem = "Enter all 12 characters"
            addressError != null -> { draft.advanced = true; problem = addressError }
            else -> {
                problem = null
                keyboard?.hide()
                val input = Scanned.Code(draft.value.text, origin)
                if (draft.pasted && origin == null) model.pairingInput(input, paste = true)
                else model.connectCode(input)
            }
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
        .testTag("pair.manual"), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f).widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PairBack(model, onBack)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Enter pairing link", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                if (state.editing) GlassIconButton(Icons.Rounded.ContentPaste, "Paste pairing code or link",
                    { paste(context.clipboardInput()) }, Modifier.testTag("pair.codePaste"))
            }
            OutlinedTextField(link, {
                edit()
                if (it.length <= MAX_RETURN_LENGTH) link = it
            }, Modifier.fillMaxWidth().testTag("pair.link").focusRequester(focus),
                enabled = state.editing, singleLine = true, label = { Text("OpenBot mobile link") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }))
            if (!model.openBotActive) {
                Text("Legacy 12-character code", color = MaterialTheme.colorScheme.onSurfaceVariant)
                CodeField(draft.value, remember { FocusRequester() }, state.editing) { next ->
                    val old = draft.value
                    if (next.text == old.text) draft.value = next
                    else {
                        val inserted = Links.insertedText(old.text, old.selection.min, old.selection.max, next.text)
                        when {
                            inserted.length > 1 -> paste(Links.readScanned(inserted))
                            next.text.length <= 12 && next.text.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } -> {
                                edit()
                                draft.pasted = false
                                draft.value = next.copy(text = next.text.uppercase(Locale.ROOT))
                            }
                            else -> problem = "Use only letters A–Z and digits 0–9."
                        }
                    }
                }
            }
            problem?.let { Problem(it) }
            val retry = (state as? PairState.Failed)?.input == Scanned.Code(draft.value.text, origin)
            if (state.editing) PairStatus(model, onAccount, if (retry) ::submit else null)
            if (!model.openBotActive) {
                Column(Modifier.fillMaxWidth().animateContentSize(motion.size)) {
                    if (!draft.advanced) {
                        TextButton({ draft.advanced = true }, Modifier.testTag("pair.advanced"), enabled = state.editing) {
                            Text("Code from your own server? Add its address")
                        }
                    } else {
                        OutlinedTextField(draft.address, {
                            edit()
                            draft.rejectedAddress = it.length > MAX_RETURN_LENGTH || it.any { ch -> ch == '#' || ch == '?' || ch == '@' }
                            if (!draft.rejectedAddress) draft.address = it
                        }, Modifier.fillMaxWidth().testTag("pair.address"), enabled = state.editing, maxLines = 3,
                            label = { Text("Server address") }, isError = addressError != null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            supportingText = {
                                when {
                                    addressError != null -> Problem(addressError)
                                    origin != null -> Text("Connecting to $origin")
                                    else -> Text("Only for codes issued by your own server. Leave blank for a standard pairing code.")
                                }
                            })
                    }
                }
            }
        }
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            if (state.editing) {
                Button(::submit, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("pair.submit"), enabled = link.isNotBlank() || draft.value.text.isNotEmpty()) {
                    Text("Connect")
                }
                TextButton({ model.resetPairing(); onScan() }, Modifier.fillMaxWidth()) { Text("Scan instead") }
            } else PairStatus(model, onAccount)
        }
    }
}

@Composable
internal fun CodeField(value: TextFieldValue, focus: FocusRequester, enabled: Boolean, change: (TextFieldValue) -> Unit) {
    val stacked = LocalDensity.current.fontScale > 1.5f
    val keyboard = LocalSoftwareKeyboardController.current
    val palette = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BasicTextField(value, change,
            Modifier.fillMaxWidth().testTag("pair.codeField").focusRequester(focus).onFocusChanged { focused = it.isFocused }
                .semantics {
                    contentDescription = "Pairing code"
                    stateDescription = "${value.text.length} of 12 characters entered. " + value.text.toList().joinToString(" ")
                },
            enabled = enabled, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { keyboard?.hide() }),
            decorationBox = { inner ->
                Box {
                    Box(Modifier.matchParentSize().graphicsLayer { alpha = 0f }) { inner() }
                    Column(Modifier.clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(if (stacked) 3 else 1) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                repeat(if (stacked) 4 else 12) { col ->
                                    val i = row * 4 + col
                                    if (col > 0 && col % 4 == 0) Spacer(Modifier.width(4.dp))
                                    val selected = i in value.selection.min until value.selection.max
                                    val active = focused && (selected || value.selection.collapsed && i == value.selection.end.coerceAtMost(11))
                                    val stroke by animateColorAsState(if (active) palette.primary else palette.outlineVariant, motion.effects())
                                    val scale by animateFloatAsState(if (active) 1.04f else 1f, motion.spatialFast())
                                    val shape = RoundedCornerShape(8.dp)
                                    BoxWithConstraints(Modifier.weight(1f).heightIn(min = 52.dp)
                                        .graphicsLayer { scaleX = scale; scaleY = scale }
                                        .background(if (selected) palette.secondaryContainer else palette.surfaceContainerHigh, shape)
                                        .border(if (active) 2.dp else 1.dp, stroke, shape)
                                        .pointerInput(enabled, value, i) {
                                            if (enabled) detectTapGestures { point ->
                                                focus.requestFocus()
                                                keyboard?.show()
                                                val pos = (i + if (point.x > size.width / 2) 1 else 0).coerceAtMost(value.text.length)
                                                change(value.copy(selection = TextRange(pos)))
                                            }
                                        }, contentAlignment = Alignment.Center) {
                                        val font = with(LocalDensity.current) { minOf(26.dp.toPx() * fontScale, maxWidth.toPx() * 1.35f).toSp() }
                                        Text(value.text.getOrNull(i)?.toString().orEmpty(), fontFamily = DuskType.mono,
                                            fontSize = font, lineHeight = font * 1.15f, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            })
    }
}
