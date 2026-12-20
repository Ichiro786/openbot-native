package bot.openbot.nativeapp

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class DuskApp : Application() {
    override fun onCreate() {
        super.onCreate()
        bot.openbot.nativeapp.data.Push.start(this)
        bot.openbot.nativeapp.ui.theme.BotTints.load(this)
        bot.openbot.nativeapp.data.NoticeRules.load(this)
        // Disk cache budget: trimmed off the main thread at each start (see CacheTrim).
        Thread({ runCatching { bot.openbot.nativeapp.protocol.CacheTrim.trim(cacheDir) } }, "cache-trim").apply { priority = Thread.MIN_PRIORITY }.start()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannels(listOf(
                NotificationChannel("turns", "Live turns", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setSound(null, null)
                    enableVibration(false)
                },
                NotificationChannel(CHANNEL_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Replies, room mentions, approvals, and requests from your bots"
                },
                // Keep legacy channel registered for users who customized it in system settings.
                NotificationChannel(CHANNEL_BOTS, "Bot activity", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A bot finished, asked you something or needs approval"
                },
            ))
        }
    }

    companion object {
        const val CHANNEL_MESSAGES = "messages"
        const val CHANNEL_BOTS = "bots"
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        bot.openbot.nativeapp.ui.chat.Images.onTrimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        bot.openbot.nativeapp.ui.chat.Images.onLowMemory()
    }
}
