package bot.openbot.nativeapp

import bot.openbot.nativeapp.ui.home.*
import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.ui.avatar.Avatars
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun shareId(place: String, bot: String) = "share:$place:$bot"
internal fun shareLimit(capacity: Int, pins: Int): Int =
    (capacity - pins.coerceAtMost(4)).coerceAtLeast(1).coerceAtMost(capacity)

private data class Target(val id: String, val name: String, val body: String?, val color: String)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun AppModel.watchShareTargets(context: Context) {
    viewModelScope.launch {
        workspace.collectLatest { ws ->
            if (ws == null && places.value == null) return@collectLatest
            val place = ws?.saved?.place?.id
            val capacity = (ShortcutManagerCompat.getMaxShortcutCountPerActivity(context) - 3).coerceAtLeast(0)
            val targets = if (ws == null || place == null) flowOf(emptyList<Pair<String, String>>() to emptyList<Target>()) else
                combine(ws.state.filter { it.loaded }, settings.shareBots(place), homeLayout(place)) { state, selected, layout ->
                    val pinned = homeLists(state, layout).pinned.mapNotNull { (it as? ChatEntry.OfBot)?.bot }
                        .filter { it.name.isNotBlank() }.take(4)
                    val shares = state.bots.filter { !it.hidden && (selected == null || it.id in selected) }
                    val home = pinned.take(if (ws.isOpenBot || shares.isEmpty()) capacity else capacity - shareLimit(capacity, pinned.size))
                        .map { it.id to it.name }
                    home to shares.take(capacity - home.size).map {
                        Target(shareId(place, it.id), it.name, it.body, it.color)
                    }
                }
            targets.distinctUntilChanged().collect { (home, list) ->
                withContext(Dispatchers.IO) {
                    try {
                        val shortcuts = list
                            .mapIndexed { rank, bot ->
                                ShortcutInfoCompat.Builder(context, bot.id)
                                    .setShortLabel(bot.name.ifBlank { "Bot" }.take(25))
                                    .setLongLived(true)
                                    .setCategories(setOf("bot.openbot.nativeapp.SHARE"))
                                    .setRank(rank)
                                    .setIntent(Intent(context, MainActivity::class.java)
                                        .setAction(Intent.ACTION_VIEW).putExtra(Intent.EXTRA_SHORTCUT_ID, bot.id))
                                    .setIcon(IconCompat.createWithBitmap(Avatars.renderBitmap(context.resources, bot.body, bot.color)))
                                    .build()
                            }
                        val obsolete = ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }
                            .filter { id -> id.startsWith("share:") && shortcuts.none { it.id == id } }
                        if (obsolete.isNotEmpty()) ShortcutManagerCompat.removeLongLivedShortcuts(context, obsolete)
                        ShortcutManagerCompat.setDynamicShortcuts(context, launcherShortcuts(context, home, place?.takeIf { ws?.isOpenBot == true }) + shortcuts)
                    } catch (_: RuntimeException) {
                        // Android may still have the launcher locked during startup.
                    }
                }
            }
        }
    }
}
