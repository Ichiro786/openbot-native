package bot.openbot.nativeapp.ui.pair

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.protocol.*
import bot.openbot.nativeapp.protocol.openbot.InviteLink
import bot.openbot.nativeapp.ui.common.GlassIconButton

@Composable
fun CodeScreen(model: AppModel, onBack: () -> Unit, onScan: () -> Unit, onAccount: () -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val state by model.pair.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    var problem by remember { mutableStateOf<String?>(null) }
    var link by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (state.editing && context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(state) {
        if (!state.editing) keyboard?.hide()
    }
    fun submit(input: Scanned.OpenBot?) {
        if (!model.pair.value.editing) return
        model.resetPairing()
        if (input?.pairing?.binding == null) {
            problem = "Enter the full openbot://mobile-connect link from your host, or an invitation link."
            return
        }
        problem = null
        link = ""
        model.pairingInput(input, paste = true)
    }
    fun connect() {
        val invite = InviteLink.parse(link)
        if (invite == null) return submit(Links.readScanned(link) as? Scanned.OpenBot)
        problem = null
        link = ""
        model.invite.value = invite
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
        .testTag("pair.manual"), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f).widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PairBack(model, onBack)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Enter pairing link", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                if (state.editing) GlassIconButton(Icons.Rounded.ContentPaste, "Paste OpenBot pairing link",
                    { submit(context.clipboardInput()) }, Modifier.testTag("pair.codePaste"))
            }
            OutlinedTextField(link, {
                model.resetPairing()
                problem = null
                if (it.length <= MAX_RETURN_LENGTH) link = it
            }, Modifier.fillMaxWidth().testTag("pair.link").focusRequester(focus),
                enabled = state.editing, singleLine = true, label = { Text("OpenBot mobile or invitation link") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { connect() }))
            problem?.let { Problem(it) }
            if (state.editing) PairStatus(model, onAccount)
        }
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            if (state.editing) {
                Button(::connect, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("pair.submit"), enabled = link.isNotBlank()) {
                    Text("Connect")
                }
                TextButton({ model.resetPairing(); onScan() }, Modifier.fillMaxWidth()) { Text("Scan instead") }
            } else PairStatus(model, onAccount)
        }
    }
}
