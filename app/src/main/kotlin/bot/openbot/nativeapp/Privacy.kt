package bot.openbot.nativeapp

import android.app.KeyguardManager
import android.os.SystemClock
import android.util.AtomicFile
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.data.LockState
import bot.openbot.nativeapp.ui.avatar.PlushFace
import bot.openbot.nativeapp.ui.avatar.PlushMascot
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.theme.OpenBotTheme
import java.io.File

internal val LocalPrivacy = staticCompositionLocalOf<Privacy?> { null }

// Only a timeout and capture policy are stored. Android owns the credential.
internal class Privacy(private val activity: MainActivity) {
    private val file by lazy { AtomicFile(File(activity.noBackupFilesDir, "privacy-v1")) }
    private val keyguard get() = activity.getSystemService(KeyguardManager::class.java)
    private var seconds by mutableStateOf<Int?>(null)
    private var secure by mutableStateOf(false)
    private var lock by mutableStateOf(LockState())
    private var error by mutableStateOf<String?>(null)
    private val confirm = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == android.app.Activity.RESULT_OK) lock = LockState(unlocked = true)
        else error = "Unlock cancelled"
    }

    fun load() {
        try {
            val raw = file.readFully().decodeToString().split(',')
            require(raw.size == 2)
            seconds = raw.first().toInt().also { require(it in listOf(-1,0,60,300)) }.takeIf { it >= 0 }
            secure = raw.last().toBooleanStrict()
        } catch (_: java.io.FileNotFoundException) {
            if (file.baseFile.exists()) failClosed()
        } catch (_: Exception) { failClosed() }
        protect()
    }

    private fun failClosed() {
        secure = true
        seconds = 0
        error = "Privacy settings couldn’t be read. Unlock to reset them."
    }

    private fun protect() {
        val push = bot.openbot.nativeapp.platform.DevicePush
        push.privacyLock = seconds != null
        push.revision.value++
        if (seconds != null) {
            val manager = activity.getSystemService(android.app.NotificationManager::class.java)
            for (notice in manager.activeNotifications) if (notice.tag?.startsWith("ob:") == true)
                manager.cancel(notice.tag, notice.id)
        }
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        if (secure || seconds != null) activity.window.addFlags(flag) else activity.window.clearFlags(flag)
    }

    fun background() {
        if (seconds != null) lock = lock.copy(awayAt = SystemClock.elapsedRealtime())
    }

    fun foreground() {
        lock = LockState(unlocked = !lock.locked(seconds, SystemClock.elapsedRealtime()))
    }

    private fun save(timeout: Int?, captureBlocked: Boolean) {
        if (timeout != null && keyguard?.isDeviceSecure != true) {
            error = "Set up a device PIN, pattern or password first."
            return
        }
        try {
            val output = file.startWrite()
            try {
                output.write("${timeout ?: -1},$captureBlocked".toByteArray())
                file.finishWrite(output)
            } catch (e: Exception) {
                file.failWrite(output)
                throw e
            }
            seconds = timeout
            secure = captureBlocked
            lock = LockState(unlocked = true)
            protect()
            error = null
        } catch (_: Exception) { error = "Couldn’t save privacy settings." }
    }

    @Suppress("DEPRECATION")
    private fun unlock() {
        try {
            val intent = keyguard?.createConfirmDeviceCredentialIntent("OpenBot Native", "Unlock this device")
            confirm.launch(checkNotNull(intent))
        } catch (_: Exception) { error = "Device unlock unavailable. Check your Android screen lock." }
    }

    @Composable
    fun Gate(content: @Composable () -> Unit) {
        if (seconds != null && (!lock.unlocked || lock.awayAt != null)) {
            OpenBotTheme(Appearance()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        PlushMascot(PlushFace.Idle, Modifier.size(88.dp))
                        Text("OpenBot is locked", style = MaterialTheme.typography.headlineSmall)
                        error?.let { Text(it) }
                        Button(onClick = ::unlock) { Text("Unlock") }
                    }
                }
            }
        } else CompositionLocalProvider(LocalPrivacy provides this, content = content)
    }

    @Composable
    fun Controls() {
        SectionLabel("Privacy on this device")
        SettingRow("Block screenshots and recordings", if (seconds != null) "Always on while app lock is enabled" else null,
            trailing = { Switch(secure || seconds != null, { save(seconds, it) }, enabled = seconds == null) })
        SettingRow("Lock after leaving the app", "Uses your Android screen lock. Cold starts always lock when enabled.")
        for ((timeout, label) in listOf(null to "Off", 0 to "Immediately", 60 to "1 minute", 300 to "5 minutes")) {
            SettingRow(label, onClick = { save(timeout, secure) },
                trailing = { RadioButton(seconds == timeout, onClick = null) })
        }
        error?.let { SettingRow(it) }
    }
}
