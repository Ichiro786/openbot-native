package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.protocol.Message

/**
 * Pure state machine guarding live assistant streaming against SSE replay, duplicate frames,
 * and already-completed turns or landed messages re-entering live streaming.
 */
class StreamGuard(private val maxIdsPerThread: Int = 128) {
    private val activeTurns = mutableMapOf<String, String?>()
    private val completedTurns = mutableMapOf<String, ArrayDeque<String>>()
    private val settledMessages = mutableMapOf<String, ArrayDeque<String>>()
    private val settledTexts = mutableMapOf<String, String>()
    private val liveBuffers = mutableMapOf<String, StringBuilder>()

    /** Current live text per thread, read-only snapshot. */
    fun liveSnapshot(): Map<String, String> = liveBuffers.mapValues { it.value.toString() }

    /** Clears all live buffers (matching upstream `forgetLiveReplies()`) and records all settled assistant messages from a snapshot. */
    fun onSnapshot(threads: Map<String, List<Message>>) {
        activeTurns.clear()
        liveBuffers.clear()
        for ((threadId, messages) in threads) {
            recordSettledMessages(threadId, messages)
        }
    }

    /** Records settled assistant messages for a single loaded thread and clears live text if the thread is not actively working. */
    fun onThreadLoaded(threadId: String, messages: List<Message>, isWorking: Boolean) {
        recordSettledMessages(threadId, messages)
        if (!isWorking) {
            activeTurns.remove(threadId)
            liveBuffers.remove(threadId)
        }
    }

    /**
     * Handles `turn.started`. Returns true if this is a fresh turn that should enter working state,
     * or false if [turnId] already completed (e.g., SSE replay).
     */
    fun onTurnStarted(threadId: String, turnId: String?): Boolean {
        if (turnId != null && isTurnCompleted(threadId, turnId)) return false
        activeTurns[threadId] = turnId
        liveBuffers.remove(threadId)
        return true
    }

    /**
     * Handles `content.delta` for assistant text.
     * Returns true if accepted, or false if the delta belongs to an already-completed
     * turn, an already-settled message, a mismatched turn, or a replayed prefix of an already-settled reply.
     */
    fun onContentDelta(
        threadId: String,
        turnId: String?,
        messageId: String?,
        delta: String,
        isWorking: Boolean,
    ): Boolean {
        if (delta.isEmpty()) return false
        if (turnId != null && isTurnCompleted(threadId, turnId)) return false
        if (messageId != null && isMessageSettled(threadId, messageId)) return false
        val currentTurn = activeTurns[threadId]
        if (currentTurn != null && turnId != null && currentTurn != turnId) return false
        if (currentTurn == null && turnId != null) {
            activeTurns[threadId] = turnId
        }
        // Guard against legacy frames (no turnId/messageId) replaying text of an already-settled assistant reply when idle.
        if (!isWorking && turnId == null && messageId == null) {
            val settled = settledTexts[threadId]
            if (!settled.isNullOrEmpty() && settled.startsWith(liveBuffers[threadId]?.toString().orEmpty() + delta)) {
                return false
            }
        }
        val buf = liveBuffers.getOrPut(threadId) { StringBuilder() }
        buf.append(delta)
        return true
    }

    /** Handles `turn.completed`, `turn.failed`, `turn.interrupted`, or `turn.aborted`. */
    fun onTurnEnded(threadId: String, turnId: String?) {
        val endedId = turnId ?: activeTurns[threadId]
        if (endedId != null) markTurnCompleted(threadId, endedId)
        if (turnId == null || activeTurns[threadId] == turnId) {
            activeTurns.remove(threadId)
        }
    }

    /** Clears the live buffer for [threadId] (called after settle grace delay or immediate settlement). */
    fun clearLive(threadId: String) {
        liveBuffers.remove(threadId)
    }

    /**
     * Handles `Frame.MessageAdded`. When a non-patch, non-activity assistant message lands,
     * marks it settled, marks any active turn on this thread completed, and clears live text.
     * Returns true if live streaming was cleared for this thread.
     */
    fun onMessageAdded(threadId: String, message: Message, patch: Boolean): Boolean {
        if (message.isUser || message.kind == "activity") return false
        markMessageSettled(threadId, message.id)
        if (message.text.isNotBlank()) {
            settledTexts[threadId] = message.text
        }
        if (!patch) {
            activeTurns.remove(threadId)?.let { markTurnCompleted(threadId, it) }
            return liveBuffers.remove(threadId) != null
        }
        return false
    }

    fun isMessageSettled(threadId: String, messageId: String): Boolean =
        settledMessages[threadId]?.contains(messageId) == true

    fun isTurnCompleted(threadId: String, turnId: String): Boolean =
        completedTurns[threadId]?.contains(turnId) == true

    private fun recordSettledMessages(threadId: String, messages: List<Message>) {
        var lastAssistantText: String? = null
        for (m in messages) {
            if (!m.isUser && m.kind != "activity") {
                markMessageSettled(threadId, m.id)
                if (m.text.isNotBlank()) lastAssistantText = m.text
            }
        }
        if (lastAssistantText != null) {
            settledTexts[threadId] = lastAssistantText
        }
    }

    private fun markTurnCompleted(threadId: String, turnId: String) {
        val q = completedTurns.getOrPut(threadId) { ArrayDeque() }
        if (turnId !in q) {
            q.addLast(turnId)
            while (q.size > maxIdsPerThread) q.removeFirst()
        }
    }

    private fun markMessageSettled(threadId: String, messageId: String) {
        val q = settledMessages.getOrPut(threadId) { ArrayDeque() }
        if (messageId !in q) {
            q.addLast(messageId)
            while (q.size > maxIdsPerThread) q.removeFirst()
        }
    }
}
