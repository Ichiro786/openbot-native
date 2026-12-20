package bot.openbot.nativeapp.ui.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.graphics.drawable.IconCompat
import bot.openbot.nativeapp.R

/** The pinned bots of the workspace in front, as the launcher's long-press shortcuts, each opening its chat. */
internal fun launcherShortcuts(context: Context, bots: List<Pair<String, String>>) =
    bots.mapIndexed { rank, (id, name) ->
        ShortcutInfoCompat.Builder(context, "bot-$id")
            .setShortLabel(name.take(25))
            .setLongLabel("Chat with $name".take(45))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse("openbot-native://open?bot=${Uri.encode(id)}")).setPackage(context.packageName))
            .setRank(rank)
            .build()
    }
