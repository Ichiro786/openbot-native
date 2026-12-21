package bot.openbot.nativeapp

import androidx.compose.ui.graphics.toArgb
import bot.openbot.nativeapp.ui.avatar.Avatars
import bot.openbot.nativeapp.ui.theme.BotColors
import kotlinx.coroutines.flow.combine
import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.data.NoticeRules
import bot.openbot.nativeapp.protocol.speakers
import bot.openbot.nativeapp.protocol.waits
import bot.openbot.nativeapp.protocol.NotificationRoute
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private data class TurnCard(val title: String, val text: String, val percent: Int?)

internal fun AppModel.watchTurns(app: Application) {
    val manager = app.getSystemService(NotificationManager::class.java)
    viewModelScope.launch {
        workspace.collectLatest { ws ->
            if (ws == null || ws.isOpenBot) return@collectLatest
            val env = ws.saved.place.environmentId
            val shown = mutableMapOf<String, TurnCard>()
            fun cancel(thread: String) = manager.cancel("turn:$env:$thread", 1)
            try {
                combine(ws.turnUpdates, ws.state) { updates, state -> updates to state }.collect { (updates, state) ->
                    for (thread in shown.keys - updates.keys) {
                        cancel(thread)
                        shown.remove(thread)
                    }
                    for ((thread, update) in updates) {
                        val status = update.status
                        val agent = state.bots.find { it.threadId == thread || it.tasks.any { t -> t.threadId == thread } }
                        val room = state.rooms.find { it.threadId == thread }
                        val title = agent?.name ?: room?.name
                        if (title == null) {
                            if (shown.remove(thread) != null) cancel(thread)
                            continue
                        }
                        val done = status == "Done" || status == "Stopped"
                        if (done && thread !in shown) continue
                        val ask = status == "Needs you"
                        if (!NoticeRules.allows(agent?.id, if (ask) "ask" else "turn", false) ||
                            (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) {
                            if (shown.remove(thread) != null) cancel(thread)
                            continue
                        }
                        val count = when {
                            done -> null
                            room != null -> (room.speakers + room.waits.filter { it.running }.map { it.botId }).distinct().size.takeIf { it > 0 }
                            !ask -> 1
                            else -> null
                        }
                        val task = agent?.tasks?.find { it.threadId == thread }?.title?.takeIf { it.isNotBlank() && it != title }
                        val text = listOfNotNull(status, count?.let { if (it == 1) "1 agent" else "$it agents" },
                            update.percent?.let { "$it%" }, update.detail, task).joinToString(" · ")
                        val card = TurnCard(title, text, update.percent)
                        if (shown[thread] == card) continue
                        val uri = Uri.parse(NotificationRoute.buildOpenUri(agent?.id, room?.id, thread, env))
                        val intent = PendingIntent.getActivity(app, "$env:$thread".hashCode(), Intent(Intent.ACTION_VIEW, uri, app, MainActivity::class.java),
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                        val builder = NotificationCompat.Builder(app, "turns")
                            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
                            .setContentIntent(intent).setOnlyAlertOnce(true).setOngoing(!done)
                            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(done)
                            .setTimeoutAfter(if (done) 6_000L else 1_800_000L)
                        if (agent != null) builder.setLargeIcon(Avatars.renderBitmap(app.resources, agent.body, agent.color))
                            .setColor(BotColors.of(agent.color).toArgb())
                        if (!done && Build.VERSION.SDK_INT >= 36) {
                            builder.setRequestPromotedOngoing(true).setShortCriticalText(if (ask || update.percent == null) turnChip(status) else "${update.percent}%")
                            if (!ask) {
                                val style = NotificationCompat.ProgressStyle()
                                if (update.percent == null) style.setProgressIndeterminate(true) else style.setProgress(update.percent)
                                builder.setStyle(style)
                            }
                        } else if (!done && !ask) builder.setProgress(100, update.percent ?: 0, update.percent == null)
                        manager.notify("turn:$env:$thread", 1, builder.build())
                        shown[thread] = card
                    }
                }
            } finally {
                shown.keys.forEach(::cancel)
            }
        }
    }
}

internal fun turnChip(status: String) = when (status.substringBefore(' ')) {
    "Needs" -> "Reply"
    "Thinking" -> "Think"
    "Using" -> "Tool"
    "Searching" -> "Search"
    "Running" -> "Run"
    "Writing" -> "Write"
    "Editing" -> "Edit"
    "Reading" -> "Read"
    "Done" -> "Done"
    "Stopped" -> "Stopped"
    else -> "Working"
}
