package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * What a Cloud home's public edge answers in the home's place. A read never wakes a sleeping home; a credentialed POST
 * does, and the edge holds it until the home answers.
 */
sealed interface Power {
    /** Asleep, and nobody is waking it. */
    data object Asleep : Power

    /** The edge is starting the machine. [providerPaused]: the provider's own pause page answered, which only the
     *  account service can resume while it still reads the home as running. */
    data class Waking(val retryAfterMs: Long, val providerPaused: Boolean = false) : Power

    /** Woken too often this hour: the edge starts no machine for it until [retryAfterMs] has passed. */
    data class Limited(val retryAfterMs: Long) : Power

    /** Deleted: nothing answers at this address again. */
    data object Gone : Power

    companion object {
        const val HEADER = "x-OpenBot-cloud-power"
        const val LEGACY_HEADER = "x-omb-cloud-power"
        private val PROVIDER_PAUSE = Regex("sandbox offline|only a sandbox that paused itself", RegexOption.IGNORE_CASE)

        /** The edge's word in an answer, or null for an answer from the home itself. `headers` are lower-cased. */
        fun of(status: Int, headers: Map<String, String>, body: String?): Power? {
            val word = (headers[HEADER] ?: headers[LEGACY_HEADER])?.trim()?.lowercase()
            val retry = headers["retry-after"]?.trim()?.toLongOrNull()?.coerceIn(1, 3_600)?.times(1_000)
            val json = headers["content-type"].orEmpty().contains("json")
            return when {
                status == 410 && word == "gone" -> Gone
                status == 429 && !json && body.orEmpty().contains("woken too often", ignoreCase = true) -> Limited(retry ?: 300_000)
                status == 503 && word == "asleep" -> Asleep
                status == 503 && (word == "waking" || (word == null && retry != null && !json)) -> Waking(retry ?: 5_000)
                status >= 500 && word == null && !json && PROVIDER_PAUSE.containsMatchIn(body.orEmpty().take(2_000)) -> Waking(5_000, providerPaused = true)
                else -> null
            }
        }
    }
}

val Throwable.power: Power? get() = (this as? HttpError)?.power

enum class WakeStage { Waking, Starting }

sealed interface WakeOutcome {
    data class Ready(val connected: Connected) : WakeOutcome
    data class Limited(val retryAfterMs: Long) : WakeOutcome
    data object Gone : WakeOutcome
    data class Failed(val reason: Throwable) : WakeOutcome
}

object CloudWake {
    /** Waits between tries while the machine starts; each wake is also held by the edge for up to 25 s. */
    val RETRY_MS = longArrayOf(2_000, 4_000, 8_000, 15_000, 30_000)
    /** How long the edge holds a wake, and a little more for the answer to travel. */
    const val HOLD_MS = 40_000L

    /**
     * Wakes a home and opens it once it truly answers: one wake request first; while the machine is still starting, the
     * next tries only read (and wake again only if the home turns out asleep, as a wake that never took leaves it), so one
     * person's action costs the provider one start. A wake that never reached the edge (no answer at all) is sent again on
     * the next try. A refusal to wake (too many wakes, a deleted home) ends it at once.
     */
    suspend fun untilReady(
        open: suspend () -> Connected,
        wake: suspend () -> Unit,
        stage: (WakeStage) -> Unit,
        pause: suspend (Long) -> Unit = { delay(it) },
    ): WakeOutcome {
        var needsWake = true
        var last: Throwable = IOException("The workspace didn't wake")
        for (attempt in 0..RETRY_MS.size) {
            if (attempt > 0) pause(RETRY_MS[attempt - 1])
            if (needsWake) {
                stage(WakeStage.Waking)
                val refused = attempt(wake)
                when (val power = refused?.power) {
                    Power.Gone -> return WakeOutcome.Gone
                    is Power.Limited -> return WakeOutcome.Limited(power.retryAfterMs)
                    else -> Unit
                }
                if (refused != null) { last = refused; needsWake = refused.power == Power.Asleep || refused !is HttpError; continue }
                needsWake = false
            }
            stage(WakeStage.Starting)
            var opened: Connected? = null
            val failed = attempt { opened = open() }
            opened?.let { return WakeOutcome.Ready(it) }
            when (val power = failed?.power) {
                Power.Gone -> return WakeOutcome.Gone
                is Power.Limited -> return WakeOutcome.Limited(power.retryAfterMs)
                Power.Asleep -> needsWake = true
                else -> Unit
            }
            if (failed is HttpError && failed.status == 401) return WakeOutcome.Failed(failed)
            last = failed ?: last
        }
        return WakeOutcome.Failed(last)
    }

    private suspend fun attempt(block: suspend () -> Unit): Throwable? = try {
        block(); null
    } catch (e: CancellationException) {
        if (e is kotlinx.coroutines.TimeoutCancellationException) e else throw e
    } catch (e: Exception) {
        e
    }
}
