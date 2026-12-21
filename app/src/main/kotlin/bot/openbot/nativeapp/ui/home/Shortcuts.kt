package bot.openbot.nativeapp.ui.home

import bot.openbot.nativeapp.platform.platformIntent
import io.github.ichiro786.openbotnative.data.openbot.targetId
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.graphics.drawable.IconCompat
import bot.openbot.nativeapp.R

/** The pinned bots of the workspace in front, as the launcher's long-press shortcuts, each opening its chat. */
internal fun launcherShortcuts(context: Context, bots: List<Pair<String, String>>, scope: String? = null) =
    bots.mapIndexed { rank, (id, name) ->
        val target = scope?.let { targetId(it, "AGENT:$id") }
        ShortcutInfoCompat.Builder(context, "bot-${target ?: id}")
            .setShortLabel(name.take(25))
            .setLongLabel(if (target != null) name.take(45) else "Chat with $name".take(45))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(if (target != null) context.platformIntent(scope, target) else Intent(Intent.ACTION_VIEW, Uri.parse("openbot-native://open?bot=${Uri.encode(id)}")).setPackage(context.packageName))
            .setRank(rank)
            .build()
    }
