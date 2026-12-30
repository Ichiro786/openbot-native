package bot.openbot.nativeapp.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import bot.openbot.nativeapp.BuildConfig
import bot.openbot.nativeapp.protocol.AppRelease
import bot.openbot.nativeapp.protocol.Releases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Where checking for and installing a newer APK from this app's GitHub releases stands. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val newest: String?) : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val progress: Float) : UpdateState
    data class Ready(val release: AppRelease, val apk: File) : UpdateState
    data class Failed(val message: String, val release: AppRelease? = null) : UpdateState
}

/**
 * In-app update from GitHub releases: finds the newest APK of the installed build type, downloads it, checks it against
 * the release's SHA256SUMS, and hands it to the system package installer (which asks the person, and refuses an APK
 * signed by anyone else). Lives as long as the process so a download carries on while the person looks elsewhere.
 */
object Updater {
    private val http by lazy { OkHttpClient.Builder().addInterceptor(bot.openbot.nativeapp.protocol.LocalCleartext).callTimeout(5, TimeUnit.MINUTES).build() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state

    val installed: String get() = BuildConfig.VERSION_NAME.removeSuffix("-${BuildConfig.BUILD_TYPE}")

    private fun prefs(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    fun daily(context: Context) = prefs(context).getBoolean("daily", true)
    fun setDaily(context: Context, on: Boolean) = prefs(context).edit().putBoolean("daily", on).apply()

    /** At most one look a day, when the app opens. A failure stays quiet, because nobody asked. */
    fun checkDaily(context: Context) {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        if (!daily(context) || now - prefs.getLong("checked", 0) < 24 * 3_600_000L || _state.value != UpdateState.Idle) return
        prefs.edit().putLong("checked", now).apply()
        look(quiet = true)
    }

    fun check() = look(quiet = false)

    private fun look(quiet: Boolean) {
        if (job?.isActive == true) return
        if (!quiet) _state.value = UpdateState.Checking
        job = scope.launch {
            _state.value = try {
                val newest = Releases.fetch(http, BuildConfig.BUILD_TYPE, Build.SUPPORTED_ABIS.toList())
                if (newest != null && Releases.compare(newest.version, installed) > 0) UpdateState.Available(newest)
                else UpdateState.UpToDate(newest?.version)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (quiet) UpdateState.Idle else UpdateState.Failed("Couldn't reach GitHub: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun download(context: Context, release: AppRelease) {
        if (job?.isActive == true) return
        val target = File(File(context.cacheDir, "updates").apply { mkdirs() }, release.apkName)
        _state.value = UpdateState.Downloading(release, 0f)
        job = scope.launch {
            _state.value = try {
                Releases.download(http, release, target) { p -> _state.value = UpdateState.Downloading(release, p) }
                UpdateState.Ready(release, target)
            } catch (e: CancellationException) {
                target.delete()
                throw e
            } catch (e: Exception) {
                UpdateState.Failed(e.message ?: "Download failed", release)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        _state.value = UpdateState.Idle
    }

    /** Whether Android lets this app open the installer; if not, [allowInstalls] opens the switch for it. */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun allowInstalls(context: Context) {
        context.startActivity(
            Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
