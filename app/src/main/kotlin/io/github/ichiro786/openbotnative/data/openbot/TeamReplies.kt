package io.github.ichiro786.openbotnative.data.openbot

import io.github.ichiro786.openbotnative.protocol.openbot.SyncNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** The Team log is a snapshot, whereas delta-buffer.ts sends incremental text.
 * Keep the two on one revision clock per root conversation. Confined to the workspace owner.
 */
internal class TeamReplies {
    private class Reply(val turn: String?, val message: String?, val text: StringBuilder)
    private val replies = mutableMapOf<String, Reply>()
    private val revisions = mutableMapOf<String, Long>()
    private val stopped = mutableMapOf<String, String>()
    private var previous = ServerState()

    fun append(delta: ConversationDelta): Boolean {
        val thread = delta.threadId
        val chat = ChatKey(TargetKind.AGENT, thread.substringAfter(':'))
        if (SyncNames.AGENTS in previous.unavailable || chat.logName in previous.unavailable ||
            chat.metaName in previous.unavailable) return false
        val meta = previous.metadata(chat)
        val publicId = meta?.text("threadId")
        if (publicId != null && delta.publicThread != null && publicId != delta.publicThread) return false
        if (delta.turnId != null && stopped[thread] == delta.turnId) return false
        val row = previous.chats[chat]?.rows?.get(delta.messageId)?.value as? JsonObject
        if (row != null && row.text("status") != "streaming") return false
        val revision = delta.revision
        if (revision != null) {
            if (revision <= maxOf(meta.revision(), revisions[thread] ?: -1)) return false
            revisions[thread] = revision
        }
        val live = replies[thread]
        if (live == null || live.message != delta.messageId || live.turn != delta.turnId) {
            replies[thread] = Reply(delta.turnId, delta.messageId, StringBuilder(row?.text("text").orEmpty()))
        }
        replies.getValue(thread).text.append(delta.delta)
        return true
    }

    fun reconcile(state: ServerState, working: Set<String>, partial: Map<String, JsonObject>) {
        if (SyncNames.AGENTS in state.unavailable) {
            reset()
            previous = state
            return
        }
        // A replacement public thread has its own revision sequence, even
        // when the previous reply was already finalized.
        for (chat in state.chats.keys) {
            val current = state.metadata(chat)?.text("threadId") ?: continue
            val old = previous.metadata(chat)?.text("threadId") ?: continue
            if (old != current) {
                revisions.remove(chat.thread)
                stopped.remove(chat.thread)
                replies.remove(chat.thread)
            }
        }
        replies.entries.removeAll { (thread, reply) ->
            val chat = ChatKey(TargetKind.AGENT, thread.substringAfter(':'))
            val row = state.chats[chat]?.rows?.get(reply.message)?.value as? JsonObject
            val turn = state.turn(chat.id)
            val finished = row != null && row.text("status") != "streaming"
            val wasActive = reply.turn != null && previous.turn(chat.id) == reply.turn
            val ended = wasActive && turn != reply.turn
            val paused = turn == reply.turn && turn != null && thread !in working
            // A question pauses Working. The same turn can later resume with
            // another message. Only a terminal answer retires the entire turn.
            if (ended || finished && row?.text("itemType") == "final_answer") {
                reply.turn?.let { stopped[thread] = it }
            }
            finished || ended || paused || chat.logName in state.unavailable || chat.metaName in state.unavailable
        }
        for ((thread, row) in partial) {
            val message = row.text("id") ?: continue
            val turn = row.text("turnId") ?: continue
            if (turn == stopped[thread]) continue
            val chat = ChatKey(TargetKind.AGENT, thread.substringAfter(':'))
            if (chat.logName in state.unavailable || chat.metaName in state.unavailable) continue
            val revision = state.metadata(chat).revision()
            val live = replies[thread]
            val text = row.text("text").orEmpty()
            // A lagging persisted prefix must never rewind a more recent live suffix.
            if (live != null && message == live.message && turn == live.turn &&
                live.text.length >= text.length && live.text.startsWith(text)) continue
            if (live == null || revision >= (revisions[thread] ?: -1) ||
                (message == live.message && text.length > live.text.length && text.startsWith(live.text))) {
                replies[thread] = Reply(turn, message, StringBuilder(text))
            }
        }
        previous = state
    }

    fun snapshot() = replies.mapValues { it.value.text.toString() }

    fun stop(thread: String, turn: String?) {
        val removed = replies.remove(thread)
        (turn ?: removed?.turn)?.let { stopped[thread] = it }
    }

    fun reset() {
        replies.clear()
        revisions.clear()
        stopped.clear()
        previous = ServerState()
    }

    private fun JsonObject?.revision() = (this?.get("revision") as? JsonPrimitive)?.longOrNull ?: -1L
}
