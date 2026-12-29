package bot.openbot.nativeapp.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import androidx.core.app.ServiceCompat
import bot.openbot.nativeapp.MainActivity
import bot.openbot.nativeapp.R
import bot.openbot.nativeapp.data.Reconnects
import bot.openbot.nativeapp.data.Vault
import bot.openbot.nativeapp.data.openbot.ConnectionError
import bot.openbot.nativeapp.data.openbot.ConnectionFailure
import io.github.ichiro786.openbotnative.data.openbot.*
import io.github.ichiro786.openbotnative.protocol.openbot.SyncNames
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Keeps the link to the servers up while the app is closed, so that alerts arrive without Firebase. The official push
 * service only delivers to the official app, and this is the one way that needs nobody's permission but the person's.
 * It is off until they turn it on, because an open link costs battery and Android shows a lasting notice for it.
 */
class StayConnected : Service() {
    private val scope = MainScope()
    private var watching: Job? = null
    private val links = mutableMapOf<String, HeadlessLink>()

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.platform_connected), NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val card = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.platform_connected)).setContentIntent(open).setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC).build()
        try {
            ServiceCompat.startForeground(this, NOTICE, card,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0)
        } catch (_: RuntimeException) {
            // Android refused, for example because the app is restricted. The next time the app opens tries again.
            stopSelf()
            return START_NOT_STICKY
        }
        if (!enabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        // The open app has its own link. A second one would only get in its way.
        if (watching == null) watching = scope.launch { appOpen.collectLatest { open -> if (!open) hold() } }
        return START_STICKY
    }

    private suspend fun hold() = coroutineScope {
        val network = MutableStateFlow(0)
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(available: Network) {
                network.update { it + 1 }
                scope.launch { links.values.forEach { it.networkChanged() } }
            }
        }
        val sessions = try { Vault(applicationContext).read().sessions } catch (_: java.io.IOException) { return@coroutineScope }
        try {
            runCatching { connectivity.registerDefaultNetworkCallback(callback) }
            for ((id, encoded) in sessions) launch {
                val record = runCatching { withContext(Dispatchers.Default) { restoreSession(id, encoded) } }.getOrNull() ?: return@launch
                val link = HeadlessLink(applicationContext, record, this)
                links[id] = link
                link.run(network)
            }
            NoticeAction.handler = { id, thread, text -> links[id]?.act(thread, text) == true }
            awaitCancellation()
        } finally {
            runCatching { connectivity.unregisterNetworkCallback(callback) }
            links.values.forEach { it.close() }
            links.clear()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** True while the app itself holds the links, on screen or behind other apps. */
        internal val appOpen = MutableStateFlow(false)
        private const val CHANNEL = "openbot.connected"
        private const val NOTICE = 9206

        fun enabled(context: Context) = context.widgets().getBoolean("stayConnected", false)

        fun set(context: Context, on: Boolean) {
            context.widgets().edit().putBoolean("stayConnected", on).apply()
            if (on) start(context) else context.stopService(Intent(context, StayConnected::class.java))
        }

        fun start(context: Context) {
            if (enabled(context)) runCatching { context.startForegroundService(Intent(context, StayConnected::class.java)) }
        }
    }
}

/** One server's link with no screen behind it: it only reads what the alerts need, and carries out what a notice asks. */
private class HeadlessLink(private val context: Context, record: StoredSession, private val scope: CoroutineScope) {
    private val live = LiveConnection(record)
    private val platform = PlatformSession(context, record, scope, live, TurnStops())

    fun networkChanged() { live.networkChanged() }

    suspend fun run(network: StateFlow<Int>) {
        val reconnects = Reconnects()
        while (currentCoroutineContext().isActive) {
            try {
                live.run(context) { state ->
                    if (state.needsResync || state.lastBarrier == null || SyncNames.AGENTS !in state.collections) return@run
                    reconnects.reset()
                    platform.publish(withContext(Dispatchers.Default) { state.projection(state.home(live.sync.canApprove), emptyList()) })
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                platform.disconnect()
                // Signed out for good. The app explains it when it opens, and nothing here may retry or delete.
                if (e is ConnectionFailure && e.error == ConnectionError.SESSION_REVOKED) return
                val now = network.value
                val pause = reconnects.next(e, background = true)
                // A new network is worth an attempt, unless the server itself asked for the pause.
                val server = Reconnects.refused(e) || (e as? ConnectionFailure)?.error == ConnectionError.RATE_LIMITED
                if (server) delay(pause) else withTimeoutOrNull(pause) { network.first { it != now } }
            }
        }
    }

    fun act(thread: String, text: String?): Boolean {
        val rpc = live.rpc ?: return false
        val kind = if (thread.startsWith("CHANNEL:")) TargetKind.CHANNEL else TargetKind.AGENT
        val chat = ChatKey(kind, thread.substringAfter(':'))
        val turn = if (kind == TargetKind.AGENT) live.sync.state.turn(chat.id) else live.sync.state.runningChannelTask(chat.id)
        if (text == null && turn == null) return false
        val id = UUID.randomUUID().toString()
        scope.launch {
            try {
                if (text != null) live.sends.send(rpc, chat, text, id, null)
                else rpc.stopTurn(chat, checkNotNull(turn))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                context.notice(platform.id, thread, context.getString(R.string.app_name),
                    if (text == null) "Couldn’t stop the running work. Open OpenBot to try again." else "Your reply wasn’t confirmed. Open OpenBot to check it.")
            }
        }
        return true
    }

    fun close() = platform.close()
}

/** After a restart or an update of the app, alerts carry on without opening it first. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) StayConnected.start(context)
    }
}
