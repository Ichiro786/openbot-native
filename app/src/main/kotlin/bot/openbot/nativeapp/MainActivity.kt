package bot.openbot.nativeapp

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.protocol.NotificationRoute
import bot.openbot.nativeapp.ui.AppRoot
import bot.openbot.nativeapp.ui.avatar.Avatars
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Null rejects the entire batch. An empty list is a text share. */
@Suppress("DEPRECATION") // API 26+. Check each parcelable before treating it as a URI.
internal fun Intent.sharedStreams(readable: (Uri) -> Boolean): List<Uri>? {
    val files = linkedSetOf<Uri>()
    if (hasExtra(Intent.EXTRA_STREAM)) {
        if (action == Intent.ACTION_SEND_MULTIPLE) {
            val extras: List<*> = getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) ?: return null
            if (extras.size !in 1..10) return null
            for (item in extras) files.add(item as? Uri ?: return null)
        } else files.add(getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri ?: return null)
    }
    clipData?.let { clip ->
        for (index in 0 until clip.itemCount) {
            clip.getItemAt(index).uri?.let(files::add)
            if (files.size > 10) return null
        }
    }
    return files.toList().takeIf { batch -> batch.all { it.scheme == "content" && readable(it) } }
}

class MainActivity : ComponentActivity() {
    private val privacy = Privacy(this)

    override fun onStart() {
        privacy.foreground()
        super.onStart()
    }

    override fun onStop() {
        privacy.background()
        super.onStop()
    }
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        val lan = "android.permission.ACCESS_LOCAL_NETWORK"
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 36 &&
            runCatching { packageManager.getPermissionInfo(lan, 0) }.isSuccess &&
            checkSelfPermission(lan) != PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("lanAsked", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("lanAsked", true).apply()
            requestPermissions(arrayOf(lan), 9001)
        }
        privacy.load()
        setContent { privacy.Gate { AppRoot(model) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        if (model.platformAction(intent)) return
        when (intent.action) {
            Intent.ACTION_ASSIST -> model.assist()
            Intent.ACTION_VIEW -> {
                // Keep the legacy parser and QR payloads internal to the copied shell.
                if (intent.dataString?.let {
                        bot.openbot.nativeapp.ui.settings.receiveMessagingReturn(it) ||
                            bot.openbot.nativeapp.ui.settings.receiveMcpSignInReturn(it)
                    } == true) {
                    intent.data = null
                    return
                }
                val link = intent.dataString?.replaceFirst(Regex("^openbot-native:"), "openbot:")
                if (link != null) { model.handleLink(link, external = true); intent.data = null }
                else runCatching { intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID) }.getOrNull()?.let {
                    model.share(SharedDraft("", emptyList()), it)
                }
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val shortcut = runCatching { intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID) }.getOrNull()
                val incoming = try {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
                    intent.sharedStreams { uri ->
                        uri.authority?.substringAfterLast('@') != "$packageName.files" &&
                            checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
                    }?.let { SharedDraft(text, it) }
                } catch (_: android.os.BadParcelableException) { null }
                if (incoming == null) {
                    android.widget.Toast.makeText(this, "Share up to 10 readable files at once", android.widget.Toast.LENGTH_LONG).show()
                } else if (shortcut != null || incoming.files.isNotEmpty() || (incoming.text.isNotEmpty() && !model.handleLink(incoming.text, external = true))) {
                    model.share(incoming, shortcut)
                }
            }
        }
    }
}

// MainActivity is singleTask. Its retained model owns one collector through all recreations.
@OptIn(ExperimentalCoroutinesApi::class)
internal fun AppModel.watchNotices(context: android.app.Application) {
    val process = ProcessLifecycleOwner.get()
    viewModelScope.launch {
        launch {
            workspace.flatMapLatest { it?.notices ?: emptyFlow() }.collect { notice ->
                if (process.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@collect
                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return@collect
                val env = workspace.value?.saved?.place?.environmentId ?: return@collect
                val target = Uri.parse(NotificationRoute.buildOpenUri(notice.botId, notice.roomId, notice.threadId, env))
                val open = PendingIntent.getActivity(
                    context, notice.hashCode(),
                    Intent(Intent.ACTION_VIEW, target, context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val avatar = if (notice.botBody != null || notice.botColor != null) {
                    try {
                        Avatars.icon(context.resources, notice.botBody, notice.botColor)
                    } catch (failure: kotlinx.coroutines.CancellationException) {
                        throw failure
                    } catch (_: Exception) { null }
                } else null
                val layout = bot.openbot.nativeapp.protocol.NoticeText.layout(notice.kind, notice.botName, notice.roomName, notice.title, notice.body)
                if (!bot.openbot.nativeapp.data.NoticeRules.allows(notice.botId, notice.kind, layout.mentionsYou)) return@collect
                val built = bot.openbot.nativeapp.data.Push.messaging(context, layout, avatar)
                    .apply { extras.putString(bot.openbot.nativeapp.data.Push.LINE_ID, notice.lineId) }
                    .setGroup(env + ":" + NotificationRoute.stackKey(notice.botId, notice.roomId))
                    .setContentIntent(open)
                    .build()
                bot.openbot.nativeapp.data.Push.notify(context, notice.threadId?.let { "$env:$it" }, notice.hashCode(), built)
            }
        }
        launch {
            workspace.flatMapLatest { ws ->
                val env = ws?.saved?.place?.environmentId
                ws?.notificationsRead?.map { (threadId, ids) -> env to (threadId to ids) } ?: emptyFlow()
            }.collect { (env, payload) ->
                bot.openbot.nativeapp.data.Push.cancelRead(context, env, payload.first, payload.second)
            }
        }
    }
}
