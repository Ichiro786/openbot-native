package bot.openbot.nativeapp.protocol.openbot

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow

/** Single-threaded, in-memory fixture for small scripted conversations. No network or real credentials. */
class FixtureClient : OpenBotClient {
    private val auth = AuthSession("user", "fixture")
    private val agent = Agent("agent", "Pip")
    private val chat = Session("chat", agent.id)
    private val request = Approval("approval", chat.id, "Read the sample document?")
    private val files = mutableMapOf<String, ByteArray>()
    private val history = mutableListOf<Message>()
    private val log = MutableStateFlow<List<MessageEvent>>(emptyList())
    private var paired = false
    private var nextFile = 1
    var decision: Decision? = null
        private set

    override suspend fun pair(request: Pairing): AuthSession {
        require(request.api == "https://fixture.invalid" && request.ticket == "test-ticket" && request.binding == null)
        paired = true
        return auth
    }

    private fun requireChat(id: String) {
        check(paired)
        require(id == chat.id)
    }

    override suspend fun agents(): List<Agent> {
        check(paired)
        return listOf(agent)
    }

    override suspend fun sessions(agentId: String): List<Session> {
        check(paired)
        require(agentId == agent.id)
        return listOf(chat)
    }

    override suspend fun messages(sessionId: String): List<Message> {
        requireChat(sessionId)
        return history.toList()
    }

    override suspend fun send(sessionId: String, text: String, attachmentIds: List<String>): Message {
        requireChat(sessionId)
        require(text.isNotBlank() || attachmentIds.isNotEmpty())
        require(attachmentIds.all(files::containsKey))
        val sent = Message("m${history.size}", sessionId, auth.accountId, text, attachmentIds.toList())
        history += sent
        val reply = Message("m${history.size}", sessionId, agent.id, "Received: $text")
        history += reply
        val frames = listOf(sent, reply.copy(text = "Received", complete = false), reply)
        val prior = log.value
        log.value = prior + frames.mapIndexed { i, message -> MessageEvent(prior.size + i + 1L, message) }
        return sent
    }

    override fun events(after: Long) = flow {
        check(paired)
        require(after in 0L..log.value.size.toLong())
        var index = after.toInt()
        log.collect { frames ->
            while (index < frames.size) emit(frames[index++])
        }
    }

    override suspend fun pending(): List<Approval> {
        check(paired)
        return if (decision == null) listOf(request) else emptyList()
    }

    override suspend fun respond(id: String, decision: Decision) {
        check(paired && this.decision == null)
        require(id == request.id)
        this.decision = decision
    }

    override suspend fun upload(sessionId: String, name: String, mime: String, bytes: ByteArray): Attachment {
        requireChat(sessionId)
        val id = "file${nextFile++}"
        files[id] = bytes.copyOf()
        return Attachment(id, sessionId, name, mime, bytes.size.toLong())
    }

    override suspend fun download(id: String): ByteArray {
        check(paired)
        return files.getValue(id).copyOf()
    }

    override suspend fun discard(id: String) {
        check(paired)
        require(history.none { id in it.attachmentIds })
        require(files.remove(id) != null)
    }
}
