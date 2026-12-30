package bot.openbot.nativeapp.ui.pair

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.PairState
import bot.openbot.nativeapp.protocol.openbot.InviteLink
import bot.openbot.nativeapp.protocol.Links
import bot.openbot.nativeapp.protocol.MAX_RETURN_LENGTH
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

@Composable
fun ScannerScreen(model: AppModel, onBack: () -> Unit, onCode: () -> Unit, onAccount: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    fun permission() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(permission()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            ask.launch(Manifest.permission.CAMERA)
        }
    }
    var unavailable by remember { mutableStateOf(false) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = permission()
                unavailable = false
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    var camera by remember { mutableStateOf<Camera?>(null) }
    DisposableEffect(camera, owner) {
        val status = camera?.cameraInfo?.cameraState
        val observer = androidx.lifecycle.Observer<CameraState> {
            if (it.error?.type == CameraState.ErrorType.CRITICAL) unavailable = true
        }
        status?.observe(owner, observer)
        onDispose { status?.removeObserver(observer) }
    }
    var torch by remember(camera) { mutableStateOf(false) }
    var unreadable by remember { mutableStateOf(false) }
    val state by model.pair.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf<String?>(null) }
    var paused by remember { mutableStateOf(false) }
    var at by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state) {
        if (state is PairState.Idle) {
            paused = last != null
            at = SystemClock.elapsedRealtime()
            unreadable = false
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("pair.scanner")) {
        if (granted && !unavailable) CameraScan({ camera = it }, { unavailable = true }) { text ->
            if (model.pair.value !is PairState.Idle || model.linkPrompt.value != null) return@CameraScan
            val now = SystemClock.elapsedRealtime()
            if (text == last && (paused || now - at < 2000)) return@CameraScan
            paused = false
            last = text
            at = now
            val invite = InviteLink.parse(text)
            if (invite != null) {
                unreadable = false
                model.invite.value = invite
                return@CameraScan
            }
            val input = Links.readScanned(text)
            unreadable = input == null
            if (input != null) model.pairingInput(input)
        }
        Viewfinder(Modifier.fillMaxSize())
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PairBack(model, onBack)
            Spacer(Modifier.weight(1f))
            camera?.takeIf { it.cameraInfo.hasFlashUnit() }?.let { cam ->
                FilledTonalButton({
                    torch = !torch
                    cam.cameraControl.enableTorch(torch)
                }) { Text(if (torch) "Torch off" else "Torch on") }
            }
        }
        Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().wrapContentHeight(),
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.heightIn(max = 340.dp).navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state !is PairState.Idle) PairStatus(model, onAccount)
                else when {
                    unavailable -> Problem("Camera unavailable")
                    !granted && asked -> {
                        Text("Allow camera access to scan a QR code.")
                        TextButton({
                            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
                                .onFailure { unavailable = true }
                        }) { Text("Open settings") }
                    }
                    paused -> TextButton({ last = null; paused = false }) { Text("Scan again") }
                    unreadable -> Problem("That isn’t a pairing QR. Scan the mobile QR on the OpenBot host.")
                    else -> Text("Point at the OpenBot mobile QR code", style = MaterialTheme.typography.titleMedium)
                }
                if (state.editing) FilledTonalButton({ model.resetPairing(); onCode() },
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Enter pairing link") }
            }
        }
    }
}

@Composable
private fun Viewfinder(modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
        val side = size.minDimension * 0.68f
        val topLeft = Offset((size.width - side) / 2, (size.height - side) / 2.4f)
        drawRect(Color.Black.copy(alpha = 0.55f))
        drawRoundRect(Color.Transparent, topLeft, Size(side, side), CornerRadius(48f, 48f), blendMode = BlendMode.Clear)
        drawRoundRect(accent, topLeft, Size(side, side), CornerRadius(48f, 48f), style = Stroke(width = 6f))
    }
}

@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@Composable
private fun CameraScan(bound: (Camera?) -> Unit, failed: () -> Unit, onRead: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember(context) { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val read by rememberUpdatedState(onRead)
    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
    DisposableEffect(owner, view) {
        val executor = Executors.newSingleThreadExecutor()
        val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        var disposed = false
        var frameFailures = 0
        fun frameFailed() {
            if (!disposed && ++frameFailures >= 3) failed()
        }
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        var provider: ProcessCameraProvider? = null
        analysis.setAnalyzer(executor) { proxy ->
            val image = proxy.image
            if (image == null) { proxy.close(); return@setAnalyzer }
            try {
                scanner.process(InputImage.fromMediaImage(image, proxy.imageInfo.rotationDegrees))
                    .addOnSuccessListener { codes ->
                        frameFailures = 0
                        val text = codes.firstNotNullOfOrNull { it.rawValue } ?: return@addOnSuccessListener
                        if (!disposed && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) read(text.take(MAX_RETURN_LENGTH + 1))
                    }
                    .addOnFailureListener { frameFailed() }
                    .addOnCompleteListener { proxy.close() }
            } catch (_: Exception) {
                proxy.close()
                ContextCompat.getMainExecutor(context).execute { frameFailed() }
            }
        }
        try {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (!disposed) try {
                    val cameras = future.get()
                    provider = cameras
                    bound(cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis))
                } catch (_: Exception) { failed() }
            }, ContextCompat.getMainExecutor(context))
        } catch (_: Exception) { failed() }
        onDispose {
            disposed = true
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis)
            bound(null)
            scanner.close()
            executor.shutdown()
        }
    }
}
