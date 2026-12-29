package bot.openbot.nativeapp.ui.chat

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.platform.widgets
import io.github.ichiro786.openbotnative.data.openbot.TeamPrompt
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import kotlin.coroutines.resume

private fun Context.mayLocate() = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    .any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/** Where the phone is now, or null when it can't tell within 15 seconds. */
@SuppressLint("MissingPermission")
internal suspend fun phoneLocation(context: Context): Location? {
    if (!context.mayLocate()) return null
    val manager = context.getSystemService(LocationManager::class.java)
    val providers = manager.getProviders(true) - LocationManager.PASSIVE_PROVIDER
    val provider = listOfNotNull(if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .firstOrNull { it in providers } ?: return null
    val now = withTimeoutOrNull(15_000) {
        suspendCancellableCoroutine<Location?> { waiting ->
            if (Build.VERSION.SDK_INT >= 30) {
                val signal = android.os.CancellationSignal()
                waiting.invokeOnCancellation { signal.cancel() }
                manager.getCurrentLocation(provider, signal, context.mainExecutor) { if (waiting.isActive) waiting.resume(it) }
            } else {
                val listener = object : android.location.LocationListener {
                    override fun onLocationChanged(location: Location) { if (waiting.isActive) waiting.resume(location) }
                    @Deprecated("Called by Android 9 and earlier") override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                waiting.invokeOnCancellation { manager.removeUpdates(listener) }
                @Suppress("DEPRECATION") manager.requestSingleUpdate(provider, listener, android.os.Looper.getMainLooper())
            }
        }
    }
    // A last known place counts only while it is fresh. An old one would mislead the agent.
    return now ?: providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        ?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000 }
}

/** The agent asks where the person is. Nothing leaves the phone before a tap here, or an earlier choice to always share with this agent. */
@Composable
internal fun LocationAnswer(message: Message, prompt: TeamPrompt, workspace: Workspace, bot: String, enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.widgets() }
    val key = "location:${workspace.saved.place.id}:$bot"
    var busy by remember(message.id) { mutableStateOf(false) }
    var problem by remember(message.id) { mutableStateOf<String?>(null) }
    var always by remember(message.id) { mutableStateOf(false) }
    fun send(body: (TeamPrompt) -> kotlinx.serialization.json.JsonObject?) = workspace.answerOpenBotPrompt(bot, message, { accepted ->
        busy = false
        if (!accepted) problem = "Couldn’t send your answer. Try again."
    }, body)
    fun share() {
        busy = true
        problem = null
        scope.launch {
            val place = phoneLocation(context)
            if (place == null) {
                busy = false
                problem = "The phone couldn’t find its location. Check that location is on."
                return@launch
            }
            if (always) prefs.edit().putBoolean(key, true).apply()
            send { it.locationAnswer(place.latitude, place.longitude, if (place.hasAccuracy()) place.accuracy.toDouble() else null, Instant.ofEpochMilli(place.time).toString()) }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) share() else problem = "Allow location for this app in Android settings to share it."
    }
    fun start(remember: Boolean) {
        always = remember
        if (context.mayLocate()) share() else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    LaunchedEffect(message.id, enabled) { if (enabled && !busy && prefs.getBoolean(key, false) && context.mayLocate()) share() }
    Text("Your phone sends its current place to this agent.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    else {
        Button({ start(false) }, Modifier.fillMaxWidth().height(52.dp), enabled) { Text("Share once") }
        FilledTonalButton({ start(true) }, Modifier.fillMaxWidth().height(52.dp), enabled) { Text("Always share with this agent") }
        OutlinedButton({ busy = true; send { it.skip() } }, Modifier.fillMaxWidth().height(52.dp), enabled) { Text("Don’t share") }
    }
}

/** Shown once a place was shared, for as long as the agent may have it without asking. */
@Composable
internal fun LocationSharing(workspace: Workspace, bot: String) {
    val prefs = LocalContext.current.widgets()
    val key = "location:${workspace.saved.place.id}:$bot"
    var on by remember(key) { mutableStateOf(prefs.getBoolean(key, false)) }
    if (on) TextButton({ prefs.edit().remove(key).apply(); on = false }) { Text("Ask me every time instead") }
}
