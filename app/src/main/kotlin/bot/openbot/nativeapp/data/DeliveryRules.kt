package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.data.openbot.ConnectionError
import bot.openbot.nativeapp.data.openbot.ConnectionFailure
import bot.openbot.nativeapp.protocol.Outgoing
import io.github.ichiro786.openbotnative.data.openbot.RpcFailure
import kotlin.random.Random

internal fun reconnectDelay(base: Long) =
    Random.nextLong(base * 8 / 10, base * 12 / 10 + 1).coerceAtMost(30_000L)

/** What a failed send means for the message. */
internal enum class SendFailure {
    /** Ask again with the same ID, which the host answers with the message it may already hold. */
    LATER,
    /** The link itself is ending. The message goes with the next one. */
    LINK,
    /** The host has answered and would answer the same again. The person decides. */
    FINAL,
}

internal fun sendFailure(e: Exception): SendFailure = when (e) {
    is RpcFailure.Http -> if (e.status in setOf(408, 425, 429) || e.status >= 500) SendFailure.LATER else SendFailure.FINAL
    is ConnectionFailure -> when {
        e.error == ConnectionError.RPC -> if (e.retryable) SendFailure.LATER else SendFailure.FINAL
        e.error == ConnectionError.TIMEOUT -> SendFailure.LATER
        else -> SendFailure.LINK
    }
    else -> SendFailure.FINAL
}

/** Tries of one message with their pauses. After about ten minutes of refusals the person is asked instead. */
internal class Deliveries {
    private class Try(val count: Int, val until: Long)
    private val tries = mutableMapOf<String, Try>()

    /** The first message that may go now. A held one keeps its place: later messages of the same chat wait behind it. */
    fun next(items: Collection<Outgoing>, failed: Set<String>, now: Long): Outgoing? {
        val blocked = mutableSetOf<String>()
        for (item in items) {
            if (item.sendId in failed || item.threadId in blocked) continue
            if ((tries[item.sendId]?.until ?: 0) <= now) return item
            blocked += item.threadId
        }
        return null
    }

    /** False when it has been held often enough. */
    fun hold(id: String, now: Long, busy: Boolean): Boolean {
        val count = (tries[id]?.count ?: 0) + 1
        if (count > MOST) {
            tries.remove(id)
            return false
        }
        val pause = minOf((if (busy) 10_000L else 2_000L) shl minOf(count - 1, 6), 90_000L)
        tries[id] = Try(count, now + pause * Random.nextInt(85, 116) / 100)
        return true
    }

    /** How long until a held message may go again, or null when none is held. */
    fun wait(now: Long): Long? = tries.values.minOfOrNull { it.until }?.let { (it - now).coerceAtLeast(1) }

    fun settle(id: String) { tries.remove(id) }

    /** A new link starts with everything that waited. */
    fun release() { tries.replaceAll { _, it -> Try(it.count, 0) } }

    private companion object { const val MOST = 12 }
}

/** The pause before the next connection, and how the pauses grow. */
internal class Reconnects {
    private var quick = 1_000L
    private var away = 15_000L
    private var limited = 0L

    fun reset() {
        quick = 1_000L
        away = 15_000L
        limited = 0L
    }

    fun next(e: Exception, background: Boolean): Long {
        val error = (e as? ConnectionFailure)?.error
        val pause = when {
            // Nothing is deleted and nothing is given up: someone may add this person again.
            refused(e) -> around(5 * 60_000L)
            error == ConnectionError.RATE_LIMITED -> {
                limited = (60_000L + Random.nextLong((limited * 3).coerceIn(120_000L, 300_000L) - 60_000L))
                limited
            }
            error == ConnectionError.HOST_UNAVAILABLE || error == ConnectionError.HOST_BUSY ->
                around(away).also { away = (away * 2).coerceAtMost(5 * 60_000L) }
            else -> reconnectDelay(quick).also { quick = (quick * 2).coerceAtMost(30_000L) }
        }
        return if (background) maxOf(pause, around(quick * 10)) else pause
    }

    private fun around(ms: Long) = ms * Random.nextInt(80, 121) / 100

    companion object {
        /** The server or its directory has said no. Trying again soon would only repeat the question. */
        fun refused(e: Exception) = e is RpcFailure.Unsupported || e is ConnectionFailure &&
            e.error in setOf(ConnectionError.AUTH, ConnectionError.PERMISSION_DENIED, ConnectionError.ACCESS_REMOVED)
    }
}
