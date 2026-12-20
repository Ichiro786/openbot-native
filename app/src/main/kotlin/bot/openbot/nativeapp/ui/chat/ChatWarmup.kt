package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.Message
import kotlinx.coroutines.yield

/**
 * What a chat computes from its messages before its first frame, kept across screens and filled ahead of time.
 *
 * Measured (ChatOpenCostTest, JVM): a first open spent ~6.5 ms building the timeline and ~10 ms parsing the visible
 * replies' markdown into generative blocks on the main thread, against 0.05 ms and 0.2 ms once warm. The row's own
 * `remember` lost that work whenever the chat closed. Here it is cached (bounded) and [prewarm] does it on a background
 * thread once the workspace's chats are known, so opening a chat right after launch finds it done.
 */
object ChatWarmup {
    /** Parsed replies by their exact text. A reply is immutable once settled, so the text is the whole key. */
    private val shapes = Lru<String, List<Gen>>(400)

    /** Timelines by the identity of the message list they were built from (lists in the workspace state are never mutated). */
    private val timelines = Lru<IdentityKey, List<Entry>>(16)

    private class IdentityKey(val list: List<Message>) {
        override fun equals(other: Any?) = other is IdentityKey && other.list === list
        override fun hashCode() = System.identityHashCode(list)
    }

    fun shape(text: String): List<Gen> = shapes.get(text) ?: GenUi.shape(Markdown.blocks(text)).also { shapes.put(text, it) }

    fun timeline(messages: List<Message>): List<Entry> {
        val key = IdentityKey(messages)
        return timelines.get(key) ?: timeline(messages, java.time.ZoneId.systemDefault()).also { timelines.put(key, it) }
    }

    /**
     * Builds the timeline and reply shapes of the chats most likely opened next: the first [chats] bots and rooms with
     * messages loaded, newest [perChat] replies each. Call from a background dispatcher; it yields between chats.
     */
    suspend fun prewarm(state: WorkspaceState, chats: Int = 8, perChat: Int = 12) {
        val lists = (state.bots.asSequence().mapNotNull { it.messages } + state.rooms.asSequence().mapNotNull { it.messages })
            .filter { it.isNotEmpty() }.take(chats)
        for (messages in lists) {
            timeline(messages)
            messages.asReversed().asSequence().filter { !it.isUser && it.kind == "text" && it.text.isNotBlank() }.take(perChat).forEach { shape(it.text) }
            yield()
        }
    }

    fun clear() { shapes.clear(); timelines.clear() }

    val cachedReplies get() = shapes.size

    /** A small thread-safe LRU: the prewarm writes from a background thread while composition reads. */
    private class Lru<K, V>(private val max: Int) {
        private val map = object : LinkedHashMap<K, V>(max, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
        }
        @Synchronized fun get(key: K): V? = map[key]
        @Synchronized fun put(key: K, value: V) { map[key] = value }
        @Synchronized fun clear() = map.clear()
        val size: Int @Synchronized get() = map.size
    }
}
