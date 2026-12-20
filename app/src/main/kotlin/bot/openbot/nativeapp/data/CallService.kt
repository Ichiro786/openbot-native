package bot.openbot.nativeapp.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import bot.openbot.nativeapp.MainActivity
import bot.openbot.nativeapp.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow

interface ServiceCall {
    val ui: StateFlow<CallUi>
    fun start()
    fun end(reason: String? = null)
    fun setMuted(muted: Boolean)
}

/** Started from the visible call screen after microphone permission. No call data goes into intents. */
class CallService : Service() {
    private val scope = MainScope()
    private var active: ServiceCall? = null
    private var observer: Job? = null
    private var generation = 0
    private var latestStartId = 0

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Notification controls also advance the service start id.
        latestStartId = startId
        if (intent?.action == START) {
            val requested = intent.getIntExtra(ID, -1)
            try {
                getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(CHANNEL, "Voice calls", NotificationManager.IMPORTANCE_LOW)
                )
                // Even a superseded or already ended start owes Android a foreground promotion.
                startForeground(NOTICE, notification(false, requested))
                if (requested != sequence) return idle(startId)
                val call = pending ?: return idle(startId)
                pending = null
                observer?.cancel()
                active?.end()
                active = null
                if (call.ui.value.phase == CallUi.Phase.Ended) return idle(startId)
                active = call
                generation = requested
                call.start()
                observer = scope.launch {
                    var muted = false
                    call.ui.collect { state ->
                        if (state.phase == CallUi.Phase.Ended) {
                            if (active === call) {
                                active = null
                                idle(latestStartId)
                            }
                            cancel()
                        } else if (state.muted != muted) {
                            muted = state.muted
                            try { startForeground(NOTICE, notification(muted)) }
                            catch (_: RuntimeException) { call.end("Microphone service stopped") }
                        }
                    }
                }
            } catch (_: RuntimeException) {
                if (requested == sequence) {
                    val reason = "Couldn’t start microphone service. Check microphone access and retry."
                    pending?.end(reason)
                    pending = null
                    active?.end(reason)
                    active = null
                }
                return idle(startId)
            }
        } else {
            val call = active ?: return idle(startId)
            val state = call.ui.value
            if (state.acceptsControl(generation, intent?.getIntExtra(ID, -1) ?: -1)) {
                when (intent?.action) {
                    END -> call.end()
                    MUTE -> call.setMuted(!state.muted)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun idle(startId: Int): Int {
        if (active == null && pending == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun notification(muted: Boolean, generation: Int = this.generation): Notification {
        fun control(action: String) = PendingIntent.getService(this, generation,
            Intent(this, CallService::class.java).setAction(action).putExtra(ID, generation), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Voice call")
            .setContentText(if (muted) "Muted" else "Microphone active")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(0, if (muted) "Unmute" else "Mute", control(MUTE))
            .addAction(0, "End call", control(END))
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        active?.end()
        super.onDestroy()
    }

    companion object {
        private const val START = "start"
        private const val MUTE = "mute"
        private const val END = "end"
        private const val ID = "call"
        private const val CHANNEL = "voice_calls"
        private const val NOTICE = 5802
        private var pending: ServiceCall? = null
        private var sequence = 0

        fun begin(context: Context, call: ServiceCall) {
            pending?.end()
            pending = call
            try {
                context.startForegroundService(Intent(context, CallService::class.java).setAction(START).putExtra(ID, ++sequence))
            } catch (_: RuntimeException) {
                pending = null
                call.end("Couldn’t start the call. Return to the app and retry.")
            }
        }
    }
}
