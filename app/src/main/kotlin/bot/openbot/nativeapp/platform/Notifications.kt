package bot.openbot.nativeapp.platform

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import bot.openbot.nativeapp.BuildConfig
import bot.openbot.nativeapp.R
import bot.openbot.nativeapp.data.NoticeRules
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
import kotlinx.serialization.json.*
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
    /** "all" or "needs-me". Servers with their own notification rules go by those instead. */
    fun level(context: Context, id: String) = context.widgets().getString("level:$id", "all") ?: "all"
    fun sound(context: Context, id: String) = context.widgets().getBoolean("sound:$id", true)
    fun setLevel(context: Context, id: String, level: String) {
        context.widgets().edit().putString("level:$id", level).apply()
        revision.update { it + 1 }
    }

    private val rules = java.util.concurrent.ConcurrentHashMap<String, NoticeRulesSnapshot>()
    /** The server's rules as last read, so an alert that arrives while the app is closed follows them too. */
    fun rules(context: Context, id: String): NoticeRulesSnapshot? = rules[id] ?: context.widgets().getString("rules:$id", null)?.let { saved ->
        runCatching { NoticeRulesSnapshot.from(Json.parseToJsonElement(saved).jsonObject) }.getOrNull()?.also { rules[id] = it }
    }
    fun keepRules(context: Context, id: String, value: JsonObject?) {
        if (value == null) rules.remove(id) else rules[id] = NoticeRulesSnapshot.from(value)
        context.widgets().edit().apply { if (value == null) remove("rules:$id") else putString("rules:$id", value.toString()) }.apply()
        revision.update { it + 1 }
    }
    private val delivering = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun registered(id: String) = id in delivering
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
                    val level = level(context, session.id)
                    val sound = sound(context, session.id)
                    val quiet = NoticeRules.quietUntil(session.id)
                    if (state.start(value, before.second, preview, Triple(level, sound, quiet))) {
                        rpc.push(session, value, before.second, Locale.getDefault().toLanguageTag(), preview, level, quiet, sound)
                        state.complete(true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.complete(false)
            }
            if (state.phase == Phase.REGISTERED && !removed) delivering += session.id else delivering -= session.id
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

/** The kinds of the server's own rules that fit what is being shown. */
private fun ruleKind(kind: String) = if (kind in noticeKinds) kind else when (kind) {
    "ask" -> "input"
    "follow-up" -> "reply"
    else -> "reply"
}

/** Whether this phone shows a notice of [kind] about [thread]: its own choice for the bot or channel, then the server's rules. */
internal fun Context.wants(scope: String, thread: String, kind: String): Boolean {
    val id = thread.substringAfter(':')
    if (!NoticeRules.allows(id, kind, false) || !NoticeRules.allows(scope, kind, false)) return false
    val wire = ruleKind(kind)
    val rules = DevicePush.rules(this, scope)
        ?: return DevicePush.level(this, scope) != "needs-me" || wire in needsYouKinds
    val channel = thread.startsWith("CHANNEL:")
    return rules.allows(if (channel && wire == "reply") "channel" else wire, id.takeUnless { channel }, id.takeIf { channel }, System.currentTimeMillis())
}

internal fun Context.clearNotice(scope: String, thread: String) =
    getSystemService(NotificationManager::class.java).cancel("ob:$scope:$thread", 1)

@SuppressLint("MissingPermission") // allowed() checks runtime permission before posting.
internal fun Context.notice(scope: String, thread: String, title: String, text: String?, turn: Turn? = null,
                            silent: Boolean = false, kind: String = if (turn == Turn.NEEDS) "ask" else if (turn != null) "turn" else "reply",
                            task: String? = null) {
    val manager = getSystemService(NotificationManager::class.java)
    if (turn == Turn.DONE || turn != null && !wants(scope, thread, kind)) {
        manager.cancel("ob:$scope:$thread", 2)
        return
    }
    if (!allowed() || !DevicePush.enabled(this, scope) || !wants(scope, thread, kind)) return
    val quiet = silent || turn == null && !DevicePush.sound(this, scope)
    val channel = when {
        turn != null -> "openbot.turn"
        quiet -> "openbot.silent"
        else -> "openbot.messages"
    }
    val label = getString(if (turn != null) R.string.platform_working else R.string.platform_notifications)
    manager.createNotificationChannel(NotificationChannel(channel, label,
        if (turn != null || quiet) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT))
    val tap = tap(scope, targetId(scope, thread), task?.let { targetId(scope, it) })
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
    if (!redact && turn == null && text != null) card.setStyle(Notification.BigTextStyle().bigText(text))
    // An answer in a thread is replied to in that thread, which only the app can open.
    if (turn == Turn.WORKING) card.addAction(NoticeAction.stop(this, scope, thread))
    if (turn == null && task == null && !DevicePush.privacyLock) card.addAction(NoticeAction.reply(this, scope, thread, title))
    if (turn == Turn.WORKING) card.setProgress(0, 0, true)
    if (ongoing) card.setTimeoutAfter(600_000)
    manager.notify("ob:$scope:$thread", if (turn == null) 1 else 2, card.build())
}

/** Answering or stopping from the notice itself. Whoever holds the live link to the server does the work. */
class NoticeAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val scope = intent.getStringExtra("scope") ?: return
        val thread = intent.getStringExtra("thread")?.takeIf { route(scope, scope, it) != null } ?: return
        val title = intent.getStringExtra("title").orEmpty()
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TEXT)?.toString()?.trim()?.take(20_000)
        if (intent.action == REPLY && text.isNullOrEmpty()) return
        val done = handler?.invoke(scope, thread, text) == true
        val manager = context.getSystemService(NotificationManager::class.java)
        when {
            done && text != null -> manager.cancel("ob:$scope:$thread", 1)
            done -> manager.cancel("ob:$scope:$thread", 2)
            // Android keeps showing a spinner until the notice changes. Give the words back instead of losing them.
            text != null -> manager.notify("ob:$scope:$thread", 1, Notification.Builder(context, "openbot.messages")
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("Not sent")
                .setContentText("OpenBot isn’t connected. Tap to open it and send again.")
                .setStyle(Notification.BigTextStyle().bigText("OpenBot isn’t connected. Tap to open it and send again:\n$text"))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
                .setContentIntent(context.tap(scope, targetId(scope, thread)))
                .addAction(reply(context, scope, thread, title)).build())
        }
    }

    companion object {
        /** Scope, thread, and the answer, or null to stop the running turn. False when no link is up. */
        @Volatile internal var handler: ((String, String, String?) -> Boolean)? = null
        private const val TEXT = "text"
        private const val REPLY = ACTION + "REPLY"

        private fun intent(context: Context, action: String, scope: String, thread: String) =
            Intent(context, NoticeAction::class.java).setAction(action).putExtra("scope", scope).putExtra("thread", thread)
                .setData(android.net.Uri.Builder().scheme("openbot-panel").authority("local")
                    .appendPath(scope).appendPath(targetId(scope, thread)).build())

        fun stop(context: Context, scope: String, thread: String): Notification.Action = Notification.Action.Builder(null,
            context.getString(R.string.platform_stop), PendingIntent.getBroadcast(context, 0, intent(context, ACTION + "STOP", scope, thread),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()

        fun reply(context: Context, scope: String, thread: String, title: String): Notification.Action {
            // Only the system fills in the typed text, and the intent can reach nothing but this receiver.
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(context, 0, intent(context, REPLY, scope, thread).putExtra("title", title),
                mutable or PendingIntent.FLAG_UPDATE_CURRENT)
            return Notification.Action.Builder(null, context.getString(R.string.platform_reply), pending)
                .addRemoteInput(RemoteInput.Builder(TEXT).setLabel(context.getString(R.string.platform_reply)).build())
                .apply { if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(true) }.build()
        }
    }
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
                            silent = message.data["sound"] == null, kind = opened.kind, task = opened.task)
                        widgets().edit().putString(key, (seen + digest).joinToString(",")).apply()
                        if (vault.read().sessions[scope] != encoded) clearNotices(scope)
                        break
                    }
                }
            }
        }
    }
}
