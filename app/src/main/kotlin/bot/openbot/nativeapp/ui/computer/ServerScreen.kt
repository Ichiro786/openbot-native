package bot.openbot.nativeapp.ui.computer

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.data.openbot.LocalAnswer
import bot.openbot.nativeapp.data.openbot.LocalSocket
import bot.openbot.nativeapp.data.openbot.ScreenProxy
import bot.openbot.nativeapp.data.openbot.ScreenStream
import bot.openbot.nativeapp.data.openbot.SocketHandler
import bot.openbot.nativeapp.protocol.typedEdit
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.editors.PrivateScreen
import bot.openbot.nativeapp.ui.theme.glass
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private const val VIEWER_POLICY = "default-src 'self'; script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; connect-src 'self'; img-src 'self' data:; media-src 'self' blob:; worker-src 'self' blob:"

private class Quality(val name: String, val note: String, val fps: Int, val bitrate: Int, val width: Int)
private val qualities = listOf(Quality("Fast", "120 pictures a second", 120, 20_000, 1920), Quality("Smooth", "60 pictures a second", 60, 10_000, 1920), Quality("Saver", "30 pictures a second, less data", 30, 3_000, 1280))

private class OpenScreen(val session: ScreenSession, val proxy: ScreenProxy) { val url = proxy.origin + proxy.prefix + "$REMOTE_SCREEN/sessions/${session.id}/viewer#${session.grant}" }

/** The screen of the computer that runs the server. It closes when the app leaves the screen, so nobody else can carry on with it. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ServerScreen(ws: Workspace, onBack: () -> Unit) {
    val peer by ws.integrations.collectAsStateWithLifecycle()
    val session = peer
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<OpenScreen?>(null) }
    var state by remember { mutableStateOf<ScreenState?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var quality by rememberSaveable { mutableIntStateOf(1) }
    var trackpad by rememberSaveable { mutableStateOf(true) }
    var typing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf<WebView?>(null) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    // Nothing of the server's screen shows in the list of recent apps or in a screenshot.
    PrivateScreen()
    LifecycleStartEffect(Unit) { if (paused) { paused = false; attempt++ }; onStopOrDispose { paused = true } }
    LaunchedEffect(session, attempt, paused) {
        if (session == null || paused) return@LaunchedEffect
        problem = null; state = null
        // Calls of the page end with the session, not with a recomposition.
        val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var current: OpenScreen? = null
        try {
            val opened = session.openScreen()
            val proxy = ScreenProxy({ request -> session.screenAnswer(opened, request.method, request.path, request.mime, request.body, current?.proxy?.prefix.orEmpty()) { report -> work.launch(Dispatchers.Main) { state = report } } }) { path, socket ->
                if (path != "$REMOTE_SCREEN/sessions/${opened.id}/stream") null else session.screenSocket(path, socket)
            }
            current = OpenScreen(opened, proxy)
            proxy.start()
            open = current
            kotlinx.coroutines.awaitCancellation()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { problem = browserError(e) }
        finally {
            open = null
            current?.let { ended -> ended.proxy.stop(); withContext(NonCancellable) { runCatching { session.closeScreen(ended.session.id) } } }
        }
    }
    val connected = state?.state == "connected"
    LaunchedEffect(open, state?.state) {
        if (open == null || connected || state?.state == "error") return@LaunchedEffect
        delay(45_000)
        problem = "The picture didn’t arrive. The network may block direct connections; try another one."
    }
    val failed = problem ?: state?.takeIf { it.state == "error" }?.let { it.message ?: "The screen stopped." }
    fun run(script: String) { page?.evaluateJavascript("window.nativeScreen&&($script)", null) }
    fun key(code: String, name: String = code) = run("nativeScreen.key(${JsonPrimitive(code)},${JsonPrimitive(name)})")
    fun type(text: String) = run("nativeScreen.type(${JsonPrimitive(text)})")
    BackHandler(typing) { typing = false }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("server.screen")) {
        open?.let { screen -> key(screen) {
            val display = screen.session.displays.find { it.id == screen.session.display } ?: screen.session.displays.firstOrNull()
            AndroidView({ WebView(it).apply {
                settings.apply {
                    javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false; allowContentAccess = false; mediaPlaybackRequiresUserGesture = false
                    setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false; cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                }
                setBackgroundColor(android.graphics.Color.BLACK)
                val script = viewerScript(qualities[quality], trackpad, display, screen.session.platform)
                val early = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
                if (early) WebViewCompat.addDocumentStartJavaScript(this, script, setOf(screen.proxy.origin))
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !request.url.toString().startsWith(screen.proxy.origin + screen.proxy.prefix)
                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) { if (!early) view.evaluateJavascript(script, null) }
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { problem = "The viewer stopped. Try again."; return true }
                }
                page = this
                loadUrl(screen.url)
            } }, Modifier.fillMaxSize().imePadding(), onRelease = { if (page === it) page = null; it.stopLoading(); it.destroy() })
        } }
        if (!connected || failed != null) Column(Modifier.align(Alignment.Center).padding(32.dp).glass(RoundedCornerShape(32.dp)).padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            if (failed == null && session != null) CircularProgressIndicator()
            Text(failed ?: if (session == null) "The server is offline" else "Connecting to the screen…", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            if (failed != null) Button({ attempt++ }) { Text("Try again") }
        }
        Row(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(10.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            FloatingIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Leave the screen", onBack)
            Spacer(Modifier.weight(1f))
            if (connected) {
                FloatingIcon(Icons.Rounded.Keyboard, "Type on the computer", { typing = !typing })
                FloatingIcon(Icons.Rounded.ContentPaste, "Type what was copied", {
                    context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.take(4_000)?.let(::type)
                })
            }
            FloatingIcon(Icons.Rounded.Tune, "Screen settings", { menu = true })
        }
        if (typing) ScreenKeys(open?.session?.platform.orEmpty(), Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding(), ::key, ::type, { code, down -> run("nativeScreen.hold(${JsonPrimitive(code)},$down)") }) { typing = false }
    }
    if (menu) GlassSheet({ menu = false }, "server.screen.menu") { sheet ->
        val shown = open?.session
        SettingRow("Trackpad", if (trackpad) "Your finger moves the pointer" else "The pointer goes where you touch", onClick = { trackpad = !trackpad; run("nativeScreen.touch($trackpad)"); sheet.close { menu = false } })
        SettingRow("Show the whole screen", "Undo zooming", onClick = { run("nativeScreen.fit()"); sheet.close { menu = false } })
        qualities.forEachIndexed { i, each -> SettingRow(each.name, each.note + if (i == quality) " · in use" else "", onClick = { sheet.close { menu = false; if (i != quality) { quality = i; attempt++ } } }) }
        if (shown != null && shown.displays.size > 1) for (display in shown.displays) SettingRow(display.label.ifBlank { "Screen" }, "${display.width} × ${display.height}" + if (display.id == shown.display) " · shown" else "", onClick = {
            sheet.close { menu = false; scope.launch { try { session?.showDisplay(display.id); attempt++ } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = browserError(e) } } }
        })
        state?.direct?.let { SettingRow("Connection", if (it) "Straight to the computer" else "Through a relay") }
    }
}

private suspend fun IntegrationSession.screenAnswer(session: ScreenSession, method: String, path: String, mime: String, bytes: ByteArray, prefix: String, report: (ScreenState) -> Unit): LocalAnswer {
    val target = screenPath(session.id, path) ?: return LocalAnswer(404, "text/plain", ByteArray(0))
    val json = if (method != "GET" && bytes.isNotEmpty() && "json" in mime) Json.parseToJsonElement(bytes.decodeToString()) else null
    if (json != null && target.substringBefore('?').endsWith("/viewer-state")) screenState(json)?.let(report)
    val upload = if (method != "GET" && bytes.isNotEmpty() && json == null) mime to bytes else null
    val answer = screenCall(method, target, json ?: if (upload == null) JsonObject(emptyMap()) else JsonNull, upload)
    val file = answer.file ?: return LocalAnswer(answer.status, "application/json", if (answer.status == 204) ByteArray(0) else answer.body.toString().encodeToByteArray())
    val kind = answer.mime ?: "application/octet-stream"
    val html = "text/html" in kind
    return LocalAnswer(answer.status, kind, if (html || "javascript" in kind) throughProxy(file.decodeToString(), prefix).encodeToByteArray() else file, if (html) mapOf("Content-Security-Policy" to VIEWER_POLICY) else emptyMap())
}

private suspend fun IntegrationSession.screenSocket(path: String, socket: LocalSocket): SocketHandler? {
    val stream: ScreenStream = try { screenStream(path, socket::send, socket::send) { socket.close(1011) } } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
    return object : SocketHandler {
        override suspend fun text(text: String) = stream.send(text)
        override suspend fun binary(bytes: ByteArray) = stream.send(bytes)
        override suspend fun closed() = stream.close()
    }
}

/** What the viewer page needs on a phone: its settings, keys from the phone's keyboard, and zooming with two fingers. */
private fun viewerScript(quality: Quality, trackpad: Boolean, display: ScreenDisplay?, platform: String): String {
    val wide = display?.width?.takeIf { it > 0 } ?: quality.width; val tall = display?.height?.takeIf { it > 0 } ?: (quality.width * 9 / 16)
    val scale = minOf(1f, quality.width / wide.toFloat(), 2160f / tall)
    fun even(value: Int) = maxOf(2, (value * scale / 2).toInt() * 2)
    val settings = buildJsonObject {
        put("fps", quality.fps); put("bitrate", quality.bitrate); put("videoSize", "custom"); putJsonObject("videoSizeCustom") { put("width", even(wide)); put("height", even(tall)) }
        put("videoCodec", "h264"); put("touchMode", if (trackpad) "localCursor" else "pointAndDrag"); put("mouseMode", "follow")
    }
    // A key goes by its place on the keyboard, except on Windows, which takes the letters themselves whatever its layout.
    val keys = buildJsonObject { for (code in 9..126) code.toChar().let { c -> screenKey(c)?.let { (key, shift) -> put(c.toString(), (if (shift) "+" else "") + key) } } }
    return """(()=>{
try{const old=JSON.parse(localStorage.getItem("mlSettings")||"{}");localStorage.setItem("mlSettings",JSON.stringify(Object.assign(old,$settings)));}catch{}
if(window.nativeScreen)return;
const css=()=>{const s=document.createElement("style");s.textContent="html,body,#root,.video-stream{background:#000 !important}body::before,.video-stats{display:none !important}.video-stream{transition:none !important}";(document.head||document.documentElement).appendChild(s);};
if(document.documentElement)css();else addEventListener("DOMContentLoaded",css);
const KEYS=$keys,WORDS=${platform == "win32"},HELD={ShiftLeft:"shiftKey",ControlLeft:"ctrlKey",AltLeft:"altKey",MetaLeft:"metaKey"},held=new Set();
const fire=(type,code,key,shift)=>{const f={code,key,bubbles:true,cancelable:true};for(const h of held)f[HELD[h]]=true;if(shift)f.shiftKey=true;document.dispatchEvent(new KeyboardEvent(type,f));};
const tap=(code,key,shift)=>{const add=shift&&!held.has("ShiftLeft");if(add)fire("keydown","ShiftLeft","Shift",true);fire("keydown",code,key,shift);fire("keyup",code,key,shift);if(add)fire("keyup","ShiftLeft","Shift",false);};
const input=()=>{const a=window.app;return a&&a.stream&&a.stream.getInput?a.stream.getInput():null;};
const view={s:1,x:0,y:0};
const draw=()=>{for(const v of document.querySelectorAll(".video-stream"))v.style.transform=view.s===1?"":"translate("+view.x+"px,"+view.y+"px) translate(-50%,-50%) scale("+view.s+")";};
window.nativeScreen={
 key(code,key){tap(code,key,false);},
 hold(code,down){if(!(code in HELD))return;if(down){held.add(code);fire("keydown",code,code.replace("Left",""),false);}else{held.delete(code);fire("keyup",code,code.replace("Left",""),false);}},
 type(text){let rest="";const flush=()=>{const i=input();if(i&&rest)i.sendText(rest);rest="";};
  for(const c of Array.from(text)){const k=WORDS&&!held.size&&!" \n\t".includes(c)?null:KEYS[c];if(k){flush();tap(k.replace("+",""),c,k[0]==="+");}else{rest+=c;if(rest.length>63)flush();}}flush();},
 touch(pad){const a=window.app;if(a&&a.getInputConfig&&a.setInputConfig)a.setInputConfig(Object.assign({},a.getInputConfig(),{touchMode:pad?"localCursor":"pointAndDrag"}));},
 fit(){view.s=1;view.x=0;view.y=0;draw();}};
let pinch=null,start=null;
const at=t=>({x:(t[0].clientX+t[1].clientX)/2,y:(t[0].clientY+t[1].clientY)/2,d:Math.max(1,Math.hypot(t[0].clientX-t[1].clientX,t[0].clientY-t[1].clientY))});
const own=e=>{e.stopImmediatePropagation();if(e.cancelable)e.preventDefault();};
const o={capture:true,passive:false};
addEventListener("touchstart",e=>{if(pinch)return own(e);start=e.touches.length===2?at(e.touches):null;},o);
addEventListener("touchmove",e=>{
 if(!pinch&&start&&e.touches.length===2&&Math.abs(at(e.touches).d/start.d-1)>0.12){pinch=start;const i=input(),a=window.app;if(i&&a&&a.getStreamRect)i.onTouchCancel({changedTouches:[]},a.getStreamRect());}
 if(!pinch)return;own(e);if(e.touches.length!==2)return;
 const now=at(e.touches),next=Math.min(5,Math.max(1,view.s*now.d/pinch.d)),k=next/view.s,cx=innerWidth/2,cy=innerHeight/2;
 view.x=now.x-cx-(pinch.x-cx-view.x)*k;view.y=now.y-cy-(pinch.y-cy-view.y)*k;view.s=next;
 const mx=innerWidth*(next-1)/2,my=innerHeight*(next-1)/2;view.x=Math.min(mx,Math.max(-mx,view.x));view.y=Math.min(my,Math.max(-my,view.y));
 if(next<1.02){view.s=1;view.x=0;view.y=0;}draw();pinch=now;},o);
const up=e=>{if(e.touches.length<2)start=null;if(!pinch)return;own(e);if(!e.touches.length)pinch=null;};
addEventListener("touchend",up,o);addEventListener("touchcancel",up,o);
})();"""
}

@Composable
private fun ScreenKeys(platform: String, modifier: Modifier, key: (String, String) -> Unit, type: (String) -> Unit, hold: (String, Boolean) -> Unit, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var held by remember { mutableStateOf(emptySet<String>()) }
    var value by remember { mutableStateOf(TextFieldValue(" ", TextRange(1))) }
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    fun release() { held.forEach { hold(it, false) }; held = emptySet() }
    DisposableEffect(Unit) { onDispose { held.forEach { hold(it, false) } } }
    Row(modifier.fillMaxWidth().padding(8.dp).glass(RoundedCornerShape(24.dp)).padding(6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        for ((code, label) in listOf("ControlLeft" to "Ctrl", "AltLeft" to if (platform == "darwin") "Option" else "Alt", "ShiftLeft" to "Shift", "MetaLeft" to when (platform) { "darwin" -> "⌘"; "win32" -> "Win"; else -> "Super" }))
            FilterChip(code in held, { val down = code !in held; hold(code, down); held = if (down) held + code else held - code }, { Text(label) })
        for ((code, label) in listOf("Escape" to "Esc", "Tab" to "Tab", "ArrowLeft" to "←", "ArrowUp" to "↑", "ArrowDown" to "↓", "ArrowRight" to "→", "Backspace" to "⌫", "Delete" to "Del", "Enter" to "Enter", "Home" to "Home", "End" to "End", "PageUp" to "PgUp", "PageDown" to "PgDn") + (1..12).map { "F$it" to "F$it" })
            TextButton({ key(code, code); release() }) { Text(label) }
        BasicTextField(value, { next ->
            val edit = typedEdit(value.text, next.text, " ")
            repeat(edit.erased) { key("Backspace", "Backspace") }
            if (edit.typed.isNotEmpty()) { type(edit.typed); release() }
            value = if (edit.restart || next.composition == null && next.text.length > 64) TextFieldValue(" ", TextRange(1)) else next
        }, Modifier.size(1.dp).focusRequester(focus), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Send, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSend = { key("Enter", "Enter"); release() }))
        TextButton({ keyboard?.hide(); close() }) { Text("Done") }
    }
}
