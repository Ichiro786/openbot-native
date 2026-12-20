package bot.openbot.nativeapp.protocol.openbot

import kotlinx.coroutines.flow.Flow

/** Domain contracts for one server. Wire validation and persistence belong to the future adapter. */
data class HostBinding(val hostId: String, val fingerprint: String)
class Pairing(val api: String, val ticket: String, val binding: HostBinding? = null)
data class AuthSession(val accountId: String, val serverId: String)
data class Agent(val id: String, val name: String)
data class Session(val id: String, val agentId: String)
data class Attachment(val id: String, val sessionId: String, val name: String, val mime: String, val size: Long)
data class Message(
    val id: String,
    val sessionId: String,
    val senderId: String,
    val text: String,
    val attachmentIds: List<String> = emptyList(),
    val complete: Boolean = true,
)
data class MessageEvent(val sequence: Long, val message: Message)
data class Approval(val id: String, val sessionId: String, val details: String)
enum class Decision { AllowOnce, Deny }

interface Authentication {
    suspend fun pair(request: Pairing): AuthSession
}
interface Agents {
    suspend fun agents(): List<Agent>
}
interface Sessions {
    suspend fun sessions(agentId: String): List<Session>
}
interface Messages {
    suspend fun messages(sessionId: String): List<Message>
    suspend fun send(sessionId: String, text: String, attachmentIds: List<String> = emptyList()): Message
}
interface Streaming {
    /** Resume strictly after this sequence. Replace partial messages by ID. */
    fun events(after: Long): Flow<MessageEvent>
}
interface Approvals {
    suspend fun pending(): List<Approval>
    suspend fun respond(id: String, decision: Decision)
}
interface Attachments {
    suspend fun upload(sessionId: String, name: String, mime: String, bytes: ByteArray): Attachment
    suspend fun download(id: String): ByteArray
    suspend fun discard(id: String)
}
interface OpenBotClient : Authentication, Agents, Sessions, Messages, Streaming, Approvals, Attachments
