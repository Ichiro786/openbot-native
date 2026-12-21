package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** A message the person sent that the workspace has not taken yet. Its [sendId] is the server's idempotency key. */
@Serializable
data class Outgoing(
    val botId: String?,
    val roomId: String?,
    val threadId: String,
    val text: String,
    val replyToId: String?,
    val sendId: String,
    val at: Long,
    val mentions: List<String> = emptyList(),
    /** `@` references carried with the message (`shared/references.ts`). */
    val refs: List<MessageRef> = emptyList(),
    /** How a message sent while the bot works meets the running turn: steer, queue or restart (shared/follow-up.ts). */
    val followUp: String? = null,
    val failed: Boolean = false,
    val attachments: List<Attachment> = emptyList(),
)

sealed interface Flushed {
    val item: Outgoing
    data class Sent(override val item: Outgoing) : Flushed
    /** The workspace refused it for good (it will refuse a retry too): [reason] says why. */
    data class Refused(override val item: Outgoing, val reason: Throwable) : Flushed
}

/**
 * Messages waiting for their workspace, sent in the order they were written. A send whose answer never arrived stays here
 * and goes again with the same `sendId`, which the workspace answers with the message it already took, so each is sent
 * once however often it is tried.
 */
class Outbox(items: List<Outgoing> = emptyList()) {
    private val queue = ArrayDeque(items.distinctBy { it.sendId })

    val items: List<Outgoing> get() = queue.toList()
    val isEmpty get() = queue.isEmpty()

    fun add(item: Outgoing): Boolean {
        if (queue.any { it.sendId == item.sendId }) return false
        queue.addLast(item)
        return true
    }

    fun remove(sendId: String) = queue.removeAll { it.sendId == sendId }

    /**
     * Sends from the front until one doesn't go through: refusals remain visible but are skipped until explicit retry; one
     * that may not have arrived (no answer, the workspace asleep or failing) stays at the front and the flush stops.
     */
    suspend fun flush(send: suspend (Outgoing) -> Unit, report: suspend (Flushed) -> Unit): Boolean {
        while (true) {
            val next = queue.firstOrNull { !it.failed } ?: return true
            try {
                send(next)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!refusedForGood(e)) return false
                queue[queue.indexOf(next)] = next.copy(failed = true)
                report(Flushed.Refused(next, e))
                continue
            }
            queue.remove(next)
            report(Flushed.Sent(next))
        }
    }

    fun encode(): String = WireJson.encodeToString(ListSerializer(Outgoing.serializer()), items)

    companion object {
        fun decode(text: String?): Outbox =
            Outbox(text?.let { runCatching { WireJson.decodeFromString(ListSerializer(Outgoing.serializer()), it) }.getOrNull() }.orEmpty())

        /** A 4xx that a retry would get again; a timeout, a throttle, the edge's sleep words and 401 (handled by reconnecting) are not. */
        fun refusedForGood(e: Throwable): Boolean =
            e is HttpError && e.power == null && e.status in 400..499 && e.status !in setOf(401, 408, 425, 429)
    }
}
