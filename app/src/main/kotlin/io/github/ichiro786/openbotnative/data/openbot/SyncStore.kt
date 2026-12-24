package io.github.ichiro786.openbotnative.data.openbot

import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class ServerKey(val accountId: String, val serverId: String) {
    init { require(accountId.isNotBlank() && serverId.isNotBlank()) }
    override fun toString() = "ServerKey"
}

enum class TargetKind { AGENT, CHANNEL, DIRECT }

data class ChatKey(val kind: TargetKind, val id: String, val threadId: String? = null) {
    override fun toString() = "ChatKey"
}

data class LogState(
    val rows: Map<String, LogRow> = emptyMap(),
    val references: Map<String, JsonElement> = emptyMap(),
    val tombstones: Set<String> = emptySet(),
    val cursor: String? = null,
    val olderCursor: String? = null,
    val meta: JsonObject? = null,
) {
    override fun toString() = "LogState"
}

data class ServerState(
    val collections: Map<String, Map<String, Upsert>> = emptyMap(),
    val chats: Map<ChatKey, LogState> = emptyMap(),
    val unavailable: Set<String> = emptySet(),
    val runtime: JsonObject? = null,
    val colors: Map<String, String> = emptyMap(),
    val ack: Ack = Ack(0),
    val needsResync: Boolean = false,
    val lastBarrier: String? = null,
) {
    override fun toString() = "ServerState"
}

// Mobile workspace/sync/message-logs.ts scopes message logs to the root chat only.
private fun chat(log: String, includeMeta: Boolean = false): ChatKey? {
    val id = log.substringAfter(':', "")
    if (id.isEmpty()) return null
    return when (log.substringBefore(':')) {
        SyncNames.CONVERSATION_META -> if (includeMeta) ChatKey(TargetKind.AGENT, id) else null
        SyncNames.CHANNEL_META -> if (includeMeta) ChatKey(TargetKind.CHANNEL, id) else null
        SyncNames.AGENT_MESSAGES -> ChatKey(TargetKind.AGENT, id)
        SyncNames.CHANNEL_MESSAGES -> ChatKey(TargetKind.CHANNEL, id)
        else -> null
    }
}

class SyncStore {
    private val slots = mutableMapOf<ServerKey, Slot>()

    internal class Slot {
        val state = MutableStateFlow(ServerState())
        var generation = 0L
    }

    @Synchronized private fun slot(key: ServerKey) = slots.getOrPut(key) { Slot() }
    fun state(key: ServerKey): StateFlow<ServerState> = slot(key).state.asStateFlow()

    /** A new peer starts at sequence one. Retain committed data for version negotiation only. */
    fun connect(key: ServerKey): Session {
        val slot = slot(key)
        return synchronized(slot) {
            slot.state.value = slot.state.value.copy(ack = Ack(0), lastBarrier = null)
            Session(slot, ++slot.generation)
        }
    }

    class Session internal constructor(private val slot: Slot, private val generation: Long) {
        private val batches = mutableMapOf<String, MutableMap<String, Upsert>>()
        private val logs = mutableMapOf<ChatKey, LogState>()
        private val pages = mutableMapOf<ChatKey, Page>()
        private val awaitingReset = mutableSetOf<ChatKey>()
        private var gap = false
        private var recoveryBarrier: String? = null

        private inline fun update(change: (ServerState) -> ServerState) = synchronized(slot) {
            if (slot.generation == generation) slot.state.value = change(slot.state.value)
        }

        fun replace(name: String, entries: List<Upsert>) = update {
            batches.remove(name)
            it.copy(collections = it.collections + (name to entries.associateBy(Upsert::key)),
                unavailable = it.unavailable - name)
        }

        fun replaceChat(key: ChatKey, rows: List<LogRow>) = update {
            logs.remove(key)
            pages.remove(key)
            it.copy(chats = it.chats + (key to LogState(rows.associateBy(LogRow::key))))
        }

        // sync-client.ts sends one empty subscription even when the local collection is empty.
        fun subscribe(name: String): List<Subscribe> = synchronized(slot) {
            if (generation != slot.generation) return emptyList()
            batches.remove(name)
            val state = slot.state.value
            val entries = state.collections[name].orEmpty()
            val overflow = entries.size > SyncCodec.MAX_HAVE
            slot.state.value = state.copy(unavailable = state.unavailable - name,
                collections = if (overflow) state.collections - name else state.collections)
            if (overflow || entries.isEmpty()) return listOf(Subscribe(name, emptyList()))
            val chunks = entries.map { (key, row) -> KeyVersion(key, row.version) }.chunked(1000)
            chunks.mapIndexed { index, have -> Subscribe(name, have, index < chunks.lastIndex) }
        }

        fun subscribe(request: LogSubscribe) = update {
            chat(request.log)?.let { key ->
                pages.remove(key)
                logs.remove(key)
                if (request.after == null) awaitingReset.add(key) else awaitingReset.remove(key)
            }
            it.copy(unavailable = it.unavailable - request.log - listOfNotNull(chat(request.log)?.metaName))
        }

        fun unsubscribe(chat: ChatKey) = update {
            logs.remove(chat)
            pages.remove(chat)
            awaitingReset.remove(chat)
            batches.remove(chat.metaName)
            it
        }

        fun requestPage(request: Older) = update { state ->
            val key = chat(request.log)
            if (key != null && key !in logs && key !in awaitingReset && state.chats[key]?.olderCursor == request.before)
                pages[key] = Page(request.log, request.id, emptyList(), null, false)
            state
        }

        /** Register the fence sent after re-subscribing. Unrelated echoes cannot finish recovery. */
        fun recovering(barrier: Barrier) = update {
            recoveryBarrier = barrier.id
            it.copy(needsResync = true, lastBarrier = null)
        }

        fun unavailable(name: String) = update {
            it.copy(unavailable = it.unavailable + name, collections = it.collections - name)
        }

        fun colors(colors: Map<String, String>) = update { it.copy(colors = colors) }

        private fun clearPending() {
            batches.clear()
            logs.clear()
            pages.clear()
            awaitingReset.clear()
            recoveryBarrier = null
        }

        fun apply(frame: SyncFrame) = update { state ->
            when (frame) {
                is Reset -> {
                    clearPending()
                    gap = false
                    ServerState(ack = Ack(frame.nextSequence - 1), needsResync = true)
                }
                is Event -> when {
                    gap || frame.sequence <= state.ack.throughSequence -> state
                    frame.sequence != state.ack.throughSequence + 1 -> fail(state)
                    else -> reduce(state, frame.message)?.copy(ack = Ack(frame.sequence)) ?: fail(state)
                }
                is Ack, is Control -> state
            }
        }

        private fun fail(state: ServerState): ServerState {
            gap = true
            clearPending()
            return state.copy(needsResync = true, lastBarrier = null)
        }

        private fun reduce(state: ServerState, message: ServerMessage): ServerState? = when (message) {
            is Changes -> if (message.collection in state.unavailable) state else {
                val name = message.collection
                val rows = batches.getOrPut(name) { state.collections[name].orEmpty().toMutableMap() }
                message.deletes.forEach(rows::remove)
                message.upserts.associateByTo(rows, Upsert::key)
                when {
                    rows.size > SyncCodec.MAX_HAVE -> null
                    !message.synced -> state
                    else -> {
                        batches.remove(name)
                        state.copy(collections = state.collections + (name to rows), unavailable = state.unavailable - name)
                    }
                }
            }
            is LogChanges -> changeLog(state, message)
            is Page -> page(state, message)
            is Unavailable -> {
                batches.remove(message.collection)
                val key = chat(message.collection, includeMeta = true)
                if (key != null) {
                    logs.remove(key)
                    pages.remove(key)
                    awaitingReset.remove(key)
                }
                state.copy(unavailable = state.unavailable + message.collection,
                    collections = state.collections - message.collection,
                    chats = if (key == null) state.chats else state.chats - key)
            }
            is RuntimeSnapshot -> state.copy(runtime = message.snapshot)
            // The host queues this echo after the subscription batches. Never ACK a torn snapshot.
            is Barrier -> if (recoveryBarrier == message.id && batches.isNotEmpty()) null else {
                val recovered = recoveryBarrier == message.id && logs.isEmpty() && awaitingReset.isEmpty()
                if (recovered) recoveryBarrier = null
                state.copy(lastBarrier = message.id, needsResync = state.needsResync && !recovered)
            }
            is Other -> {
                val payload = message.payload as? JsonObject
                if (payload?.text("type") == "agent-colors-changed") state.copy(colors = payload.agentColors())
                else state
            }
        }

        // packages/team-client/src/sync-client.ts commits only the final chunk of a batch.
        private fun changeLog(state: ServerState, m: LogChanges): ServerState? {
            val key = chat(m.log) ?: return state
            if (m.reset && key in logs) return null
            if (m.log in state.unavailable || key.metaName in state.unavailable) return state
            if (m.reset) {
                pages.remove(key)
                awaitingReset.remove(key)
            } else if (key !in logs && (key in awaitingReset || state.chats[key]?.cursor == null)) return state
            val base = if (m.reset) LogState(olderCursor = m.olderCursor)
                else logs[key] ?: state.chats[key] ?: LogState(olderCursor = m.olderCursor)
            val rows = base.rows.toMutableMap()
            val refs = base.references.toMutableMap()
            val deleted = base.tombstones.toMutableSet()
            for (id in m.deletes) {
                rows.remove(id)
                refs.remove(id)
                deleted.add(id)
            }
            for (row in m.rows) {
                rows[row.key] = row
                deleted.remove(row.key)
                if (row.key in refs) refs[row.key] = row.value
            }
            for (ref in m.references.orEmpty()) refs[ref.key] = ref.value
            if (rows.size + refs.size + deleted.size > SyncCodec.MAX_HAVE) return null
            val next = base.copy(rows = rows, references = refs, tombstones = deleted,
                cursor = m.cursor, meta = m.meta ?: base.meta)
            if (!m.synced) {
                logs[key] = next
                return state
            }
            logs.remove(key)
            return state.copy(chats = state.chats + (key to next), unavailable = state.unavailable - m.log)
        }

        private fun page(state: ServerState, m: Page): ServerState? {
            val key = chat(m.log) ?: return state
            val pending = pages[key]?.takeIf { it.id == m.id } ?: return state
            val rows = pending.rows + m.rows
            val refs = pending.references.orEmpty() + m.references.orEmpty()
            if (rows.size + refs.size > SyncCodec.MAX_HAVE) return null
            if (!m.done) {
                pages[key] = m.copy(rows = rows, references = refs)
                return state
            }
            pages.remove(key)
            fun merge(base: LogState): LogState = base.copy(
                rows = (rows.associateBy(LogRow::key) - base.tombstones) + base.rows,
                references = (refs.associate { it.key to it.value } - base.tombstones) + base.references,
                olderCursor = m.olderCursor,
            )
            val next = merge(state.chats.getValue(key))
            if (next.rows.size + next.references.size + next.tombstones.size > SyncCodec.MAX_HAVE) return null
            logs[key]?.let { logs[key] = merge(it) }
            return state.copy(chats = state.chats + (key to next))
        }
    }
}
