package bot.openbot.nativeapp.ui.pair

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.PairState
import bot.openbot.nativeapp.R
import bot.openbot.nativeapp.data.SavedPlace
import bot.openbot.nativeapp.protocol.*
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.Cookie9
import bot.openbot.nativeapp.ui.theme.Motion
import bot.openbot.nativeapp.ui.theme.motion
import kotlinx.coroutines.delay

fun failureText(failure: PairFailure): Pair<String, String> = when (failure) {
    PairFailure.Expired -> "That code has expired" to "Codes last ten minutes. Make a new one on the computer and scan it again."
    PairFailure.Unknown -> "No workspace has that code" to "Check the twelve characters, or make a new code on the computer."
    PairFailure.StoreQr -> "That's the download QR" to "Open Phone on the computer and scan the code it shows there."
    PairFailure.Used -> "That code was already used" to "Each code joins one phone. Make a new one on the computer."
    PairFailure.SignIn -> "Sign in on this workspace instead" to "This workspace adds phones by signing in, not by code. Use the dusk bot web app to sign in."
    PairFailure.Limited -> "Too many tries" to "Wait a minute, then try again."
    PairFailure.Unreachable -> "Couldn't reach the workspace" to "Check that the computer is awake and on the same network, or that the workspace is online."
    PairFailure.Mismatch -> "That's a different workspace" to "The address answered for another workspace than the code was made for."
    PairFailure.Refused -> "The workspace said no" to "It refused this phone. Make a new code and try again."
    PairFailure.Invalid -> "Invalid OpenBot link" to "Scan the mobile QR or enter the full OpenBot link."
    PairFailure.Unsupported -> "This route needs a newer app" to "Try another way to connect, or update the app."
    PairFailure.NewerApp -> "Update dusk bot to keep chatting" to "This QR code comes from a newer dusk bot than this app knows. Update the app, then scan it again."
}

internal fun Context.clipboardInput(): Scanned? = runCatching {
    val clip = getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
    val text = clip.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text ?: return null
    if (text.length > MAX_RETURN_LENGTH) null else Links.readScanned(text.toString())
}.getOrNull()

@Composable
internal fun Problem(message: String) {
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun PairStatus(model: AppModel, onAccount: () -> Unit, retry: (() -> Unit)? = null) {
    val state by model.pair.collectAsStateWithLifecycle()
    val current = state
    Column(Modifier.fillMaxWidth().animateContentSize(motion.size), horizontalAlignment = Alignment.CenterHorizontally) {
        when (current) {
            is PairState.Working, PairState.Saving, PairState.Done -> {
                Row(Modifier.testTag("pair.working").semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically) {
                    if (current is PairState.Done) {
                        var show by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) { show = true }
                        val scale by animateFloatAsState(if (show) 1f else .7f, motion.spatialFast())
                        Icon(Icons.Rounded.CheckCircle, null, Modifier.size(36.dp).graphicsLayer { scaleX = scale; scaleY = scale },
                            tint = MaterialTheme.colorScheme.primary)
                    } else LoadingIndicator(Modifier.size(36.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(when (current) {
                        is PairState.Working -> current.label
                        PairState.Done -> "Paired"
                        else -> "Saving connection"
                    }, maxLines = 2)
                }
                if (current is PairState.Working) TextButton({ model.resetPairing(current) }) { Text("Cancel") }
            }
            is PairState.Failed, PairState.StorageError -> {
                val failure = (current as? PairState.Failed)?.failure
                val account = (current as? PairState.Failed)?.input is Scanned.SignIn
                val clear = retry != null && (failure == PairFailure.Expired || failure == PairFailure.Used)
                val (title, body) = when (failure) {
                    null -> "Couldn’t access saved connections" to "Check storage on this phone and try again."
                    PairFailure.SignIn -> if (account) "This is an account sign-in code" to "Open Account to sign in." else failureText(failure)
                    else -> failureText(failure)
                }
                Column(Modifier.testTag("pair.error").fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive }) {
                    Text(title, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
                    Text(body)
                    TextButton({
                        model.resetPairing(current)
                        if (account) onAccount()
                        else if (clear) model.pairDraft.clear()
                        else if (failure == PairFailure.Unreachable) retry?.invoke()
                    }) {
                        Text(when {
                            account -> "Open Account"
                            clear -> "Clear code"
                            failure == PairFailure.Unreachable && retry != null -> "Try again"
                            else -> "OK"
                        })
                    }
                }
            }
            else -> Unit
        }
    }
}

@Composable
internal fun PairReview(model: AppModel, review: PairState.Review, places: List<SavedPlace>) {
    val replacements = model.replacements(review, places)
    val payload = (review.input as? Scanned.Pair)?.payload
    val openBot = (review.input as? Scanned.OpenBot)?.pairing
    val server = openBot?.api ?: (review.input as? Scanned.Code)?.origin
    val candidate = review.candidate?.place
    val dismiss = { model.resetPairing(review) }
    GlassSheet(dismiss, "pair.review") {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (review.lookupCode != null) "Look up this code?" else "Connect to this workspace?", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            if (openBot != null) {
                Text("OpenBot host · ${openBot.binding?.hostId}")
                Text("Check this address before connecting. Pairing again replaces the saved session for this account and host.")
            }
            if (payload != null) Text("Name supplied by link · ${payload.workspace.name}")
            else if (candidate != null) Text("Name supplied by server · ${candidate.label}")
            Text(payload?.workspace?.kind ?: candidate?.kind ?: if (server != null) "Server" else "Pairing code",
                style = MaterialTheme.typography.labelLarge)
            val addresses = (payload?.via ?: candidate?.via).orEmpty().map {
                when (it) {
                    is Route.Https -> it.url
                    is Route.Local -> it.url
                    is Route.Relay -> "Encrypted relay"
                }
            }.ifEmpty { listOf(server ?: "Destination shown after lookup") }
            for (address in addresses.distinct()) {
                Text(address, style = MaterialTheme.typography.titleMedium)
                if (address.startsWith("http://")) Text("On your local network · This address uses unencrypted HTTP.")
            }
            replacements.forEach { Text("Replaces your current connection to ${it.shown}", color = MaterialTheme.colorScheme.error) }
            if (review.external) Text("Only continue if you requested it.")
            Button({ model.acceptPair(review, replacements) }, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("pair.accept")) {
                Text(if (review.lookupCode != null) "Look up" else if (replacements.isEmpty()) "Connect" else "Replace")
            }
            TextButton(dismiss, Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}

@Composable
internal fun PairBack(model: AppModel, onBack: (() -> Unit)?) {
    val state by model.pair.collectAsStateWithLifecycle()
    val back = {
        if (state.editing) {
            model.resetPairing(state)
            model.pairDraft.clear()
            onBack?.invoke()
        }
    }
    BackHandler(enabled = onBack != null && (state is PairState.Failed || state is PairState.StorageError), onBack = back)
    if (onBack != null && state.editing) GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", back)
}

@Composable
fun PairLanding(model: AppModel, onScan: () -> Unit, onCode: () -> Unit, onBack: (() -> Unit)?, onAccount: () -> Unit) {
    val context = LocalContext.current
    val state by model.pair.collectAsStateWithLifecycle()
    val focused = LocalWindowInfo.current.isWindowFocused
    val hint = remember(focused) {
        focused && runCatching {
            context.getSystemService(ClipboardManager::class.java)?.primaryClipDescription?.hasMimeType("text/*")
        }.getOrNull() == true
    }
    var missing by remember { mutableStateOf(false) }
    val still = motion.still
    var step by remember { mutableIntStateOf(if (still || model.pairDraft.entered || onBack != null) 3 else 0) }
    LaunchedEffect(still) {
        model.pairDraft.entered = true
        if (still) step = 3
        while (step < 3) { delay(Motion.StaggerMs.toLong()); step++ }
    }
    @Composable fun action(index: Int): Modifier {
        val shown by animateFloatAsState(if (index <= step) 1f else 0f, motion.effects())
        return Modifier.fillMaxWidth().heightIn(min = if (index == 1) 64.dp else 56.dp)
            .graphicsLayer { alpha = shown; translationY = (1f - shown) * 12.dp.toPx() }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("pair.landing"), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { PairBack(model, onBack) }
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                listOf("drip" to "purple", "kit" to "orange", "loaf" to "green").forEachIndexed { i, (body, color) ->
                    val size = if (i == 1) 108.dp else 68.dp
                    Box(Modifier.size(size).background(BotColors.of(color).copy(alpha = .18f), Cookie9), contentAlignment = Alignment.Center) {
                        PixelSprite(body, BotColors.of(color), Modifier.size(size * .65f))
                        if (i == 1) Image(painterResource(R.drawable.openbot_logo), null,
                            Modifier.align(Alignment.BottomEnd).size(32.dp).clip(Cookie9))
                    }
                }
            }
            Text("Your bots,\nin your pocket", Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
            Text("Open mobile pairing on your OpenBot host.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            PairStatus(model, onAccount)
            Button({ model.resetPairing(state); onScan() }, action(1).testTag("pair.scan"), enabled = state.editing) {
                Icon(Icons.Rounded.QrCodeScanner, null)
                Spacer(Modifier.width(10.dp))
                Text("Scan QR code", style = MaterialTheme.typography.titleMedium)
            }
            FilledTonalButton({
                val input = context.clipboardInput()
                missing = input == null
                if (input != null) model.pairingInput(input, paste = true)
            }, action(2).testTag("pair.paste"), enabled = state.editing) {
                Icon(Icons.Rounded.ContentPaste, null)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("Paste pairing link")
                    if (hint) Text("Use what you copied", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (missing) Problem("No pairing link or code on the clipboard")
            FilledTonalButton({ model.resetPairing(state); onCode() }, action(3).testTag("pair.code"), enabled = state.editing) {
                Icon(Icons.Rounded.Keyboard, null)
                Spacer(Modifier.width(10.dp))
                Text("Enter pairing link")
            }
        }
    }
}
