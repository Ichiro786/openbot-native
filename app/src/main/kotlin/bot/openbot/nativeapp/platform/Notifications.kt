package bot.openbot.nativeapp.platform

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import bot.openbot.nativeapp.BuildConfig
import bot.openbot.nativeapp.R
import bot.openbot.nativeapp.data.Vault
import bot.openbot.nativeapp.ui.avatar.Avatars
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.Locale
import kotlin.coroutines.resume

internal object DevicePush {
    val configured = with(BuildConfig::class.java) {
        listOf(BuildConfig.FCM_APP_ID, BuildConfig.FCM_API_KEY, BuildConfig.FCM_PROJECT_ID,
            BuildConfig.FCM_SENDER_ID).all { it.isNotBlank() }
    }
    val status = MutableStateFlow<Map<String, String>>(emptyMap())
    val revision = MutableStateFlow(0)
    @Volatile var privacyLock = true
    fun enabled(context: Context, id: String) = context.widgets().getBoolean("push:$id", true)
    fun preview(context: Context, id: String) = context.widgets().getBoolean("preview:$id", false)
    fun toggle(context: Context, id: String, key: String, value: Boolean) {
        context.widgets().edit().putBoolean("$key:$id", value).apply()
        context.clearNotices(id)
        revision.update { it + 1 }
    }
    val away = MutableStateFlow(true)
    val token = MutableStateFlow<String?>(null)

    private suspend fun fetch(context: Context): String? {
        if (FirebaseApp.getApps(context).none { it.name == FirebaseApp.DEFAULT_APP_NAME }) {
            FirebaseApp.initializeApp(context, FirebaseOptions.Builder()
                .setApplicationId(BuildConfig.FCM_APP_ID).setApiKey(BuildConfig.FCM_API_KEY)
                .setProjectId(BuildConfig.FCM_PROJECT_ID).setGcmSenderId(BuildConfig.FCM_SENDER_ID).build())
        }
        return suspendCancellableCoroutine { continuation ->
            FirebaseMessaging.getInstance().token.addOnCompleteListener {
                continuation.resume(if (it.isSuccessful) it.result else null)
            }
        }
    }

    suspend fun register(context: Context, session: StoredSession, rpc: OpenBotRpc, state: Registration, selected: StateFlow<Boolean>) {
        state.prepare(configured && !session.needsPushKey)
        if (state.phase == Phase.UNCONFIGURED) return
        val changes = combine(token, away, selected, revision) { t, a, foreground, version ->
            Triple(t, a || !foreground, version)
        }
        var removed = false
        while (currentCoroutineContext().isActive) {
            val before = changes.first()
            try {
                if (!context.allowed() || !enabled(context, session.id)) {
                    if (!removed) rpc.push(session, null, true, "")
                    removed = true
                    state.prepare(true)
                } else {
                    removed = false
                    if (token.value == null) token.compareAndSet(null, withTimeoutOrNull(15000) { fetch(context) })
                    val value = checkNotNull(token.value)
                    val preview = !privacyLock && preview(context, session.id)
                    if (state.start(value, before.second, preview)) {
                        rpc.push(session, value, before.second, Locale.getDefault().toLanguageTag(), preview)
                        state.complete(true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.complete(false)
            }
            status.update { it + (session.id to when {
                state.phase == Phase.FAILED_RETRY -> "Registration failed · retrying"
                removed -> "Off"
                state.phase == Phase.REGISTERED -> "Registered · sealed notifications"
                else -> "Waiting for Firebase"
            }) }
            val wait = if (state.phase == Phase.FAILED_RETRY) 30_000L else 300_000L
            withTimeoutOrNull(wait) { changes.first { it != before } }
        }
    }
}

private fun Context.allowed() = (Build.VERSION.SDK_INT < 33 ||
    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
    getSystemService(NotificationManager::class.java).areNotificationsEnabled()

internal fun Context.clearNotices(scope: String, turnsOnly: Boolean = false) {
    val manager = getSystemService(NotificationManager::class.java)
    for (n in manager.activeNotifications) {
        if (n.tag?.startsWith("ob:$scope:") == true && (!turnsOnly || n.id == 2)) manager.cancel(n.tag, n.id)
    }
}

@SuppressLint("MissingPermission") // allowed() checks runtime permission before posting.
internal fun Context.notice(scope: String, thread: String, title: String, text: String?, turn: Turn? = null,
                            silent: Boolean = false) {
    val manager = getSystemService(NotificationManager::class.java)
    if (turn == Turn.DONE) {
        manager.cancel("ob:$scope:$thread", 2)
        return
    }
    if (!allowed() || !DevicePush.enabled(this, scope)) return
    val channel = when {
        turn != null -> "openbot.turn"
        silent -> "openbot.silent"
        else -> "openbot.messages"
    }
    val label = getString(if (turn != null) R.string.platform_working else R.string.platform_notifications)
    manager.createNotificationChannel(NotificationChannel(channel, label,
        if (turn != null || silent) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT))
    val tap = tap(scope, targetId(scope, thread))
    fun base() = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notification)
    val ongoing = turn != null
    val redact = DevicePush.privacyLock || !DevicePush.preview(this, scope) || getSystemService(KeyguardManager::class.java).isDeviceLocked
    val card = base().setContentTitle(if (redact) getString(R.string.app_name) else title.take(160))
        .setContentText(if (redact && turn == null) null else text)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setPublicVersion(base().setContentTitle(getString(R.string.app_name)).build())
        .setLargeIcon(Avatars.renderBitmap(resources, null, null)).setContentIntent(tap)
        .setLocalOnly(false).setOngoing(ongoing).setAutoCancel(!ongoing).setOnlyAlertOnce(turn != null)
        .addAction(Notification.Action.Builder(null, getString(R.string.platform_open), tap).build())
    if (turn == Turn.WORKING) card.setProgress(0, 0, true)
    if (ongoing) card.setTimeoutAfter(600_000)
    manager.notify("ob:$scope:$thread", if (turn == null) 1 else 2, card.build())
}

class OpenBotMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        if (DevicePush.configured) {
            DevicePush.token.value = token
            bot.openbot.nativeapp.data.Push.tokenChanged(token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (!DevicePush.configured || "liveUpdate" in message.data) return
        // Legacy OpenBot payloads carry no sealed OpenBot body; route them to the separate OpenBot path unchanged.
        val wire = message.data["sealed"] ?: run {
            bot.openbot.nativeapp.protocol.PushPayload.from(message.data)
                ?.let { bot.openbot.nativeapp.data.Push.show(applicationContext, it) }
            return
        }
        if (wire.length !in 44..3600) return
        runCatching {
            runBlocking {
                withTimeout(6000) {
                    val vault = Vault(applicationContext)
                    for ((scope, encoded) in vault.read().sessions) {
                        val session = runCatching { restoreSession(scope, encoded) }.getOrNull() ?: continue
                        if (session.needsPushKey) continue
                        val opened = openNotice(wire, session.pushKey(), session.host.id) ?: continue
                        val key = "seen:$scope"
                        val seen = widgets().getString(key, "").orEmpty().split(',').takeLast(32)
                        val digest = targetId(scope, opened.thread + "/" + (opened.messageId ?: wire))
                        if (digest in seen || vault.read().sessions[scope] != encoded) break
                        notice(scope, opened.thread, opened.title, opened.preview(DevicePush.privacyLock),
                            silent = message.data["sound"] == null)
                        widgets().edit().putString(key, (seen + digest).joinToString(",")).apply()
                        if (vault.read().sessions[scope] != encoded) clearNotices(scope)
                        break
                    }
                }
            }
        }
    }
}
