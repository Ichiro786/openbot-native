package bot.openbot.nativeapp.data

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import bot.openbot.nativeapp.protocol.NoticeLayout
import bot.openbot.nativeapp.protocol.NoticeText
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import bot.openbot.nativeapp.BuildConfig
import bot.openbot.nativeapp.OpenBotApp
import bot.openbot.nativeapp.MainActivity
import bot.openbot.nativeapp.R
import bot.openbot.nativeapp.protocol.Codec
import bot.openbot.nativeapp.protocol.Connector
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.protocol.previewPublicKey
import bot.openbot.nativeapp.protocol.registerPush
import bot.openbot.nativeapp.protocol.unregisterPush
import bot.openbot.nativeapp.protocol.NotificationRoute
import bot.openbot.nativeapp.protocol.PushPayload
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Pushes through FCM, opt-in per build: a build made with its Firebase app's public identifiers (BuildConfig.FCM_*)
 * gets a token and registers it with the workspace (PUT /api/mobile/push, drawing its own notifications); a build
 * without them never starts Firebase, and notices keep coming from the live event stream while the app runs.
 */
object Push {
    val configured: Boolean
        get() = BuildConfig.FCM_APP_ID.isNotBlank() && BuildConfig.FCM_API_KEY.isNotBlank() &&
            BuildConfig.FCM_PROJECT_ID.isNotBlank() && BuildConfig.FCM_SENDER_ID.isNotBlank()

    private val _token = MutableStateFlow<String?>(null)
    /** The current token once asked for; a refreshed one replaces it, and the workspace is told again. */
    val token: StateFlow<String?> = _token

    // FCM can rotate the token before an activity (or its model) exists.
    @Volatile var activeId: String? = null
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val registered = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun start(context: Context) {
        if (app(context) == null) return
        val vault = Vault(context)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            token.filterNotNull().collectLatest { current ->
                val places = runCatching { vault.read().places.filterNot { it.place.transport == "openbot" } }.getOrNull() ?: return@collectLatest
                registerInactive(places, activeId) { saved ->
                    register(vault, saved, current, null)
                }
            }
        }
    }

    suspend fun register(vault: Vault, saved: SavedPlace, current: String, client: WorkspaceClient?): Boolean? {
        val id = saved.place.id
        return locks.getOrPut(id) { Mutex() }.withLock {
            val contents = vault.read()
            if (contents.places.none { it.place.id == id && it.token == saved.token }) return@withLock null
            val privateKey = contents.pushPrivateKey ?: vault.update {
                if (it.pushPrivateKey != null) it else it.copy(pushPrivateKey = Codec.randomToken())
            }.pushPrivateKey ?: return@withLock null
            val publicKey = previewPublicKey(privateKey)
            val fingerprint = Codec.sha256hex("${saved.token}:$current:$publicKey")
            val check = registered[id] == fingerprint
            val result = if (client != null) client.registerPush(current, publicKey, check)
                else if (id != activeId) saved.withPushClient { it.registerPush(current, publicKey, check) }
                else null
            if (result != null) registered[id] = fingerprint
            result
        }
    }

    suspend fun unregister(saved: SavedPlace, client: WorkspaceClient?) {
        val id = saved.place.id
        locks.getOrPut(id) { Mutex() }.withLock {
            registered.remove(id)
            if (client != null) client.unregisterPush() else saved.withPushClient { it.unregisterPush() }
        }
    }

    @Synchronized
    private fun app(context: Context): FirebaseApp? {
        if (!configured) return null
        return FirebaseApp.getApps(context).firstOrNull() ?: runCatching {
            FirebaseApp.initializeApp(
                context.applicationContext,
                FirebaseOptions.Builder()
                    .setApplicationId(BuildConfig.FCM_APP_ID)
                    .setApiKey(BuildConfig.FCM_API_KEY)
                    .setProjectId(BuildConfig.FCM_PROJECT_ID)
                    .setGcmSenderId(BuildConfig.FCM_SENDER_ID)
                    .build(),
            )
        }.getOrNull()
    }

    /** Asks Firebase for this phone's token; null when push isn't built in or Play services can't give one. */
    suspend fun fetchToken(context: Context): String? {
        app(context) ?: return null
        val before = _token.value
        val fetched = runCatching {
            suspendCancellableCoroutine { done ->
                FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                    done.resume(if (task.isSuccessful) task.result else null)
                }
            }
        }.getOrNull()
        if (fetched != null) _token.compareAndSet(before, fetched)
        return fetched
    }

    internal fun tokenChanged(token: String) { _token.value = token }

    private const val ID = 1
    const val LINE_ID = "bot.openbot.nativeapp.lineId"

    /** Draws a push the way the in-app notices are drawn, one per conversation, so either replaces the other. */
    @androidx.annotation.WorkerThread
    fun show(context: Context, push: PushPayload) {
        val prefix = push.environmentId?.let { "$it:" }.orEmpty()
        val tag = prefix + push.threadId
        if (push.isRead) {
            synchronized(this) {
                runCatching {
                    val manager = context.getSystemService(android.app.NotificationManager::class.java)
                    if (manager.activeNotifications.any { it.id == ID && it.tag == tag && push.clears(it.notification.extras.getString(LINE_ID)) }) {
                        manager.cancel(tag, ID)
                    }
                }
            }
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        // Firebase invokes this on its worker thread. A forgotten place may still have a push in flight.
        val contents = runCatching { runBlocking { withTimeoutOrNull(2_000) { Vault(context).read() } } }.getOrNull()
        val saved = contents?.places?.find { it.place.transport != "openbot" && it.place.environmentId == push.environmentId }
        if (contents != null && (contents.places.isEmpty() || push.environmentId != null && saved == null)) return
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            (saved == null || saved.place.id == activeId)) return
        val target = Uri.parse(NotificationRoute.buildOpenUri(push.botId.ifBlank { null }, push.groupId, push.threadId, push.environmentId))
        val open = PendingIntent.getActivity(
            context, push.threadId.hashCode(),
            Intent(Intent.ACTION_VIEW, target, context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val roomName = NoticeRules.roomName(push.groupId)
        val preview = contents?.pushPrivateKey?.let(push::preview)?.takeIf { it.isNotBlank() }
        val layout = NoticeText.layout(push.kind, push.botName, roomName, null, preview.orEmpty())
        if (!NoticeRules.allows(push.botId.ifBlank { null }, push.kind, layout.mentionsYou)) return
        val line = if (preview != null || layout.mentionsYou) layout.text else push.line
        val built = messaging(context, layout.copy(text = line), null)
            .apply { extras.putString(LINE_ID, push.id) }
            .setGroup(prefix + NotificationRoute.stackKey(push.botId.ifBlank { null }, push.groupId))
            .apply { push.badge?.let { setNumber(it) } }
            .setContentIntent(open)
            .build()
        notify(context, tag, ID, built)
    }

    /**
     * A notification in Android's conversation style: the bot as the sender (with its avatar), the room as the
     * conversation title in a group, and the clean preview as the message, so names never run into the text.
     */
    fun messaging(context: Context, layout: NoticeLayout, avatar: android.graphics.Bitmap?): NotificationCompat.Builder {
        val me = androidx.core.app.Person.Builder().setName("You").build()
        val sender = androidx.core.app.Person.Builder().setName(layout.sender)
            .apply { if (avatar != null) setIcon(androidx.core.graphics.drawable.IconCompat.createWithBitmap(avatar)) }.build()
        val style = NotificationCompat.MessagingStyle(me)
        style.setGroupConversation(layout.conversation != null)
        if (layout.conversation != null) style.setConversationTitle(layout.conversation)
        style.addMessage(NotificationCompat.MessagingStyle.Message(layout.text, System.currentTimeMillis(), sender))
        return NotificationCompat.Builder(context, OpenBotApp.CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(layout.conversation?.let { "${layout.sender} · $it" } ?: layout.sender)
            .setContentText(layout.text)
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .apply { if (avatar != null) setLargeIcon(avatar) }
            .setAutoCancel(true)
    }

    /** The in-app notice's slot for a conversation, shared with pushes. */
    @Synchronized
    fun notify(context: Context, threadId: String?, fallbackId: Int, notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = NotificationManagerCompat.from(context)
        runCatching { if (threadId != null) manager.notify(threadId, ID, notification) else manager.notify(fallbackId, notification) }
    }

    /** Cancels posted notifications for [threadId] when a `notifications.read` frame says it was read elsewhere. */
    fun cancelRead(context: Context, environmentId: String?, threadId: String, ids: List<String>) {
        val prefix = environmentId?.let { "$it:" }.orEmpty()
        val tag = prefix + threadId
        synchronized(this) {
            runCatching {
                val manager = context.getSystemService(android.app.NotificationManager::class.java) ?: return@runCatching
                val active = manager.activeNotifications.filter { it.id == ID && it.tag == tag }
                if (active.isEmpty()) return@runCatching
                val idSet = ids.toSet()
                if (idSet.isEmpty() || active.any { it.notification.extras.getString(LINE_ID) in idSet }) {
                    manager.cancel(tag, ID)
                }
            }
        }
    }
}

/** Receives the workspace's data-only pushes; only drawn while the app isn't on screen. */
class OpenBotPushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = Push.tokenChanged(token)

    override fun onMessageReceived(message: RemoteMessage) {
        PushPayload.from(message.data)?.let { Push.show(applicationContext, it) }
    }
}

internal suspend fun registerInactive(places: List<SavedPlace>, activeId: String?, send: suspend (SavedPlace) -> Unit) = coroutineScope {
    for (saved in places) if (saved.place.id != activeId) launch {
        runCatching { send(saved) }
        currentCoroutineContext().ensureActive()
    }
}

// No workspace activation, snapshot download or wake request for a background registration.
private suspend fun <T : Any> SavedPlace.withPushClient(send: suspend (WorkspaceClient) -> T): T? {
    val connector = Connector(place, token, relay)
    for (route in connector.candidates()) {
        try {
            val result = withTimeoutOrNull(8_000) {
                connector.transport(route).use { send(WorkspaceClient(it)) }
            }
            if (result != null) return result
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is bot.openbot.nativeapp.protocol.HttpError && e.status == 401) return null
        }
    }
    return null
}
