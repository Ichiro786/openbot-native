// Waking an InstaBox machine through InstaBox's own API with its owner's key follows Codync's approach
// (https://github.com/leepokai/codync, cloud/machines/src/instabox.ts and cloud/src/cloud-machines.ts),
// Copyright 2026 Po Kai Lee, Apache License 2.0. No Codync code is included.

package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * The owner's own InstaBox machine that runs a workspace, and the key that can start it.
 * Security: [key] is the owner's InstaBox API key. It is kept only in the sealed vault and sent only to [InstaBoxClient.API].
 */
@Serializable
data class InstaBoxLink(val key: String, val machineId: String, val machineName: String = "")

enum class MachineState { Running, Starting, Stopping, Asleep, Failed }

/** [word]: InstaBox's own state; [paused]: suspended with its memory kept, which a resume brings back as it was. */
data class InstaBoxMachine(val id: String, val name: String, val state: MachineState, val word: String, val ready: Boolean) {
    val paused: Boolean get() = word == "suspended"
    val up: Boolean get() = state == MachineState.Running && ready
}

/** Why InstaBox turned a request down, in words the owner can act on. [needsOwner]: retrying cannot help. */
enum class InstaBoxProblem(val needsOwner: Boolean, val says: String) {
    KeyRejected(true, "InstaBox turned the key down"),
    KeyExpired(true, "The InstaBox key expired"),
    KeyMissingScope(true, "The InstaBox key can't start machines"),
    FreeHoursUsed(true, "This month's free InstaBox hours are used up"),
    PlanRequired(true, "InstaBox's plan doesn't allow this"),
    AccountPaused(true, "The InstaBox account is paused"),
    NotFound(true, "InstaBox has no such machine any more"),
    Busy(false, "InstaBox is busy with this machine"),
    Unavailable(false, "InstaBox is unavailable"),
    Refused(false, "InstaBox refused"),
}

/** [code]: InstaBox's error word, or `http<status>`; never anything the key could be read from. */
class InstaBoxError(val status: Int, val code: String, val problem: InstaBoxProblem, val retryAfterMs: Long? = null) :
    IOException("InstaBox $status $code")

/**
 * InstaBox's public API (https://api.instabox.sh/v1/openapi.json): who a key belongs to, its workspace's machines, and the
 * resume and start of one. A resume keeps a paused machine's memory; a start boots a stopped one, or resumes a paused one
 * when it can.
 */
class InstaBoxClient(
    private val base: String = API,
    private val http: OkHttpClient = Http.base,
) {
    companion object {
        const val API = "https://api.instabox.sh"
        const val KEYS_PAGE = "https://dashboard.instabox.sh/dashboard/api-keys"
        private const val MAX_ANSWER = 1_048_576
        private val KEY = Regex("^ibk_[A-Za-z0-9_-]{16,200}$")
        private val MACHINE_ID = Regex("^m_[a-z0-9]{6,64}$")
        private val CODE = Regex("^[A-Za-z][A-Za-z0-9_]{0,63}$")

        private val STATES = mapOf(
            "creating" to MachineState.Starting, "starting" to MachineState.Starting, "resuming" to MachineState.Starting,
            "running" to MachineState.Running,
            "stopping" to MachineState.Stopping, "suspending" to MachineState.Stopping,
            "stopped" to MachineState.Asleep, "suspended" to MachineState.Asleep,
            "error" to MachineState.Failed, "deleting" to MachineState.Failed, "deleted" to MachineState.Failed,
        )

        private val BY_CODE = mapOf(
            "expired_key" to InstaBoxProblem.KeyExpired, "api_key_expired" to InstaBoxProblem.KeyExpired,
            "missing_scope" to InstaBoxProblem.KeyMissingScope, "insufficient_scope" to InstaBoxProblem.KeyMissingScope,
            "permission_denied" to InstaBoxProblem.KeyMissingScope,
            "template_not_allowed" to InstaBoxProblem.PlanRequired, "spec_not_allowed" to InstaBoxProblem.PlanRequired,
            "credit_exhausted" to InstaBoxProblem.FreeHoursUsed,
            "payment_failed" to InstaBoxProblem.AccountPaused, "payment_required" to InstaBoxProblem.AccountPaused,
            "billing_suspended" to InstaBoxProblem.AccountPaused, "account_suspended" to InstaBoxProblem.AccountPaused,
            "workspace_suspended" to InstaBoxProblem.AccountPaused, "workspace_paused" to InstaBoxProblem.AccountPaused,
            "operation_conflict" to InstaBoxProblem.Busy, "idempotency_conflict" to InstaBoxProblem.Busy,
            "machine_cooldown" to InstaBoxProblem.Busy, "rate_limited" to InstaBoxProblem.Busy,
            "no_capacity" to InstaBoxProblem.Unavailable, "host_unavailable" to InstaBoxProblem.Unavailable,
            "not_found" to InstaBoxProblem.NotFound,
        )

        /** A pasted key, trimmed; null when it is not an InstaBox key. */
        fun key(pasted: String): String? = pasted.trim().takeIf(KEY::matches)

        /** What the app shows of a key: its kind and last four characters. */
        fun hint(key: String): String = "ibk_…" + key.takeLast(4)

        fun machine(o: JsonObject?): InstaBoxMachine? {
            val id = o?.str("id")?.takeIf(MACHINE_ID::matches) ?: return null
            val word = o.str("state") ?: return null
            val ready = o.obj("runtime")?.bool("ready") == true
            val state = STATES[word] ?: MachineState.Starting
            return InstaBoxMachine(id, o.str("name")?.take(80).orEmpty(), if (state == MachineState.Running && !ready) MachineState.Starting else state, word, ready)
        }

        /** InstaBox's refusal in this app's words; [retryAfter]: the `Retry-After` header. */
        fun failure(status: Int, body: JsonObject?, retryAfter: String?): InstaBoxError {
            val error = body?.obj("error")
            val code = (error?.str("code") ?: body?.str("code"))?.takeIf(CODE::matches) ?: "http$status"
            val seconds = error?.long("retryAfterSeconds") ?: retryAfter?.trim()?.toLongOrNull()
            val retryMs = seconds?.takeIf { it > 0 }?.coerceAtMost(3_600)?.times(1_000)
            val limited = code == "concurrency_limit" || code == "quota_exceeded"
            val problem = when {
                limited -> if (error?.bool("retryable") == false) InstaBoxProblem.PlanRequired else InstaBoxProblem.Busy
                BY_CODE.containsKey(code) -> BY_CODE.getValue(code)
                status == 401 -> InstaBoxProblem.KeyRejected
                status == 403 -> InstaBoxProblem.KeyMissingScope
                status == 402 -> InstaBoxProblem.PlanRequired
                status == 404 -> InstaBoxProblem.NotFound
                status == 409 || status == 429 -> InstaBoxProblem.Busy
                status >= 500 -> InstaBoxProblem.Unavailable
                else -> InstaBoxProblem.Refused
            }
            return InstaBoxError(status, code, problem, retryMs)
        }
    }

    /** Any working key may read who it belongs to. */
    suspend fun check(key: String) { call(key, "GET", "/v1/me") }

    /** The machines the key's workspace has, up to a few hundred. */
    suspend fun machines(key: String): List<InstaBoxMachine> {
        val found = mutableListOf<InstaBoxMachine>()
        var cursor: String? = null
        repeat(5) {
            val page = call(key, "GET", "/v1/machines?limit=100" + (cursor?.let { "&cursor=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""))
            page?.arr("machines")?.forEach { machine(it as? JsonObject)?.let(found::add) }
            cursor = page?.str("nextCursor")?.takeIf { it.isNotBlank() }
            if (cursor == null) return found
        }
        return found
    }

    suspend fun machine(key: String, id: String): InstaBoxMachine {
        require(MACHINE_ID.matches(id))
        return machine(call(key, "GET", "/v1/machines/$id")) ?: throw InstaBoxError(200, "bad_answer", InstaBoxProblem.Unavailable)
    }

    /** The public addresses its ports are published at (`https://…`). */
    suspend fun addresses(key: String, id: String): List<String> {
        require(MACHINE_ID.matches(id))
        return call(key, "GET", "/v1/machines/$id/ports")?.arr("ports").orEmpty()
            .mapNotNull { (it as? JsonObject)?.str("url")?.takeIf { url -> url.startsWith("https://") } }
    }

    /**
     * Starts [machine]: a paused one is resumed with its memory, a stopped one booted. A resume InstaBox turns down or does
     * not know is sent again as a start, which also resumes a paused machine. [idempotency] makes a repeat of the same wake one start.
     */
    suspend fun start(key: String, machine: InstaBoxMachine, idempotency: String): String {
        require(MACHINE_ID.matches(machine.id))
        if (!machine.paused) { call(key, "POST", "/v1/machines/${machine.id}/start", idempotency); return "start" }
        return try {
            call(key, "POST", "/v1/machines/${machine.id}/resume", idempotency); "resume"
        } catch (e: InstaBoxError) {
            if (e.problem != InstaBoxProblem.Refused && e.problem != InstaBoxProblem.NotFound) throw e
            call(key, "POST", "/v1/machines/${machine.id}/start", "$idempotency-start"); "start"
        }
    }

    private suspend fun call(key: String, method: String, path: String, idempotency: String? = null): JsonObject? = withContext(Dispatchers.IO) {
        require(KEY.matches(key))
        val builder = Request.Builder().url(base.trimEnd('/') + path)
            .header("Authorization", "Bearer $key")
            .header("accept", "application/json")
        if (idempotency != null) builder.header("Idempotency-Key", idempotency)
        builder.method(method, if (method == "GET") null else "{}".toRequestBody("application/json".toMediaType()))
        val client = http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(30, TimeUnit.SECONDS).build()
        client.newCall(builder.build()).execute().use { response ->
            val bytes = response.body?.byteStream()?.use { it.readNBytes(MAX_ANSWER + 1) } ?: ByteArray(0)
            val json = if (bytes.size > MAX_ANSWER) null else runCatching { WireJson.parseToJsonElement(String(bytes)) as? JsonObject }.getOrNull()
            if (!response.isSuccessful) throw failure(response.code, json, response.header("Retry-After"))
            json
        }
    }
}

/** How a wake of the owner's InstaBox machine is going, for the connection log. Never a key or an address. */
fun interface WakeNotes { fun note(text: String) }

/** What a wake through InstaBox came to: the workspace opened, or why it did not. */
sealed interface Woke<out T> {
    data class Ready<T>(val value: T) : Woke<T>
    data class Failed(val reason: Throwable) : Woke<Nothing>
}

object MachineWake {
    /** InstaBox resumes a paused machine in seconds and boots a stopped one in about half a minute. */
    const val MACHINE_MS = 180_000L
    /** After the machine runs, its tunnel or relay link comes back and dusk bot answers again. */
    const val SERVICE_MS = 180_000L
    const val POLL_MS = 2_000L
    /** Starts asked for in one wake: a start InstaBox took but that did not hold is asked again, twice at most. */
    const val STARTS = 3
    val SERVICE_RETRY_MS = longArrayOf(1_000, 2_000, 3_000, 5_000, 8_000, 10_000)

    /**
     * Starts the machine when it sleeps, waits until InstaBox reports it running and ready, then until the workspace answers.
     * Only this one coroutine asks InstaBox for this place, and one wake asks for at most [STARTS] starts, each with the
     * wake's own idempotency key, so a repeated tap or a retried request is never a second start.
     */
    suspend fun <T> untilReady(
        read: suspend () -> InstaBoxMachine,
        start: suspend (InstaBoxMachine, String) -> String,
        open: suspend () -> T,
        stage: (WakeStage) -> Unit,
        notes: WakeNotes,
        clock: () -> Long = System::currentTimeMillis,
        pause: suspend (Long) -> Unit = { delay(it) },
    ): Woke<T> {
        val began = clock()
        val wake = "dusk-" + UUID.randomUUID()
        var starts = 0
        var seen: String? = null
        var failures = 0
        stage(WakeStage.Waking)
        while (true) {
            if (clock() - began > MACHINE_MS) {
                notes.note("InstaBox did not report the machine ready within ${MACHINE_MS / 1_000} s (last: ${seen ?: "unknown"})")
                return Woke.Failed(IOException("The machine didn't start in time"))
            }
            val machine = try {
                read().also { failures = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: InstaBoxError) {
                notes.note("InstaBox answered ${e.status} ${e.code} reading the machine")
                if (e.problem.needsOwner) return Woke.Failed(e)
                pause(e.retryAfterMs ?: backoff(failures++)); continue
            } catch (e: Exception) {
                notes.note("InstaBox unreachable reading the machine (${e.javaClass.simpleName})")
                pause(backoff(failures++)); continue
            }
            if (machine.word != seen) { notes.note("Machine is ${machine.word}${if (machine.word == "running" && !machine.ready) ", not ready yet" else ""}"); seen = machine.word }
            when (machine.state) {
                MachineState.Running -> break
                MachineState.Failed -> return Woke.Failed(InstaBoxError(200, "machine_${machine.word}", InstaBoxProblem.NotFound))
                MachineState.Asleep -> {
                    if (starts >= STARTS) {
                        notes.note("Machine went back to ${machine.word} after $starts starts")
                        return Woke.Failed(IOException("The machine keeps going back to sleep"))
                    }
                    try {
                        val how = start(machine, wake)
                        starts++
                        notes.note("Asked InstaBox to $how it")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: InstaBoxError) {
                        notes.note("InstaBox answered ${e.status} ${e.code} to the start")
                        if (e.problem.needsOwner) return Woke.Failed(e)
                        pause(e.retryAfterMs ?: backoff(failures++)); continue
                    } catch (e: Exception) {
                        notes.note("InstaBox unreachable for the start (${e.javaClass.simpleName})")
                        pause(backoff(failures++)); continue
                    }
                }
                MachineState.Starting, MachineState.Stopping -> Unit
            }
            pause(POLL_MS)
        }
        notes.note("Machine ready after ${seconds(clock() - began)}")
        stage(WakeStage.Starting)
        val service = clock()
        var tries = 0
        while (true) {
            try {
                val connected = open()
                notes.note("dusk bot answered after ${seconds(clock() - began)} (${tries + 1} tries)")
                return Woke.Ready(connected)
            } catch (e: CancellationException) {
                if (e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                if (clock() - service > SERVICE_MS) return Woke.Failed(e)
            } catch (e: Exception) {
                if (e is HttpError && e.status == 401) return Woke.Failed(e)
                if (tries == 0 || tries % 5 == 0) notes.note("dusk bot not answering yet: ${brief(e)}")
                if (clock() - service > SERVICE_MS) {
                    notes.note("dusk bot did not answer within ${SERVICE_MS / 1_000} s of the machine running")
                    return Woke.Failed(e)
                }
            }
            pause(SERVICE_RETRY_MS[tries.coerceAtMost(SERVICE_RETRY_MS.lastIndex)])
            tries++
        }
    }

    private fun backoff(failures: Int): Long = longArrayOf(2_000, 4_000, 8_000, 15_000)[failures.coerceAtMost(3)]

    private fun seconds(ms: Long) = "%.1f s".format(java.util.Locale.ROOT, ms / 1_000.0)

    /** A failure's kind and status only: an exception's message can carry an address. */
    fun brief(e: Throwable): String = when (e) {
        is HttpError -> "HTTP ${e.status}"
        is InstaBoxError -> "InstaBox ${e.status} ${e.code}"
        else -> e.javaClass.simpleName.ifBlank { "error" }
    }
}
