package bot.openbot.nativeapp

import android.app.Application
import bot.openbot.nativeapp.data.traced
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import bot.openbot.nativeapp.data.Settings
import bot.openbot.nativeapp.ui.avatar.Avatars
import bot.openbot.nativeapp.ui.avatar.Bloub
import bot.openbot.nativeapp.ui.avatar.FurDisk
import bot.openbot.nativeapp.ui.avatar.furWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class OpenBotApp : Application() {
    override fun onCreate() {
        super.onCreate()
        traced("openbot.application") { initialize() }
    }

    private fun initialize() {
        CoroutineScope(furWorker).launch {
            val store = FurDisk(filesDir.resolve("fur"))
            Bloub.prepare(resources)
            Settings(this@OpenBotApp).appearance.map { it.proceduralFur }.distinctUntilChanged()
                .catch { emit(false) }.collect { procedural ->
                    Avatars.proceduralIcons = procedural
                    Bloub.warm(resources, store, procedural)
                }
        }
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
