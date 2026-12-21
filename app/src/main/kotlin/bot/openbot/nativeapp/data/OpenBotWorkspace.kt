package bot.openbot.nativeapp.data

import android.content.Context
import bot.openbot.nativeapp.data.openbot.ConnectionError
import bot.openbot.nativeapp.data.openbot.ConnectionFailure
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.CardReply
import bot.openbot.nativeapp.protocol.ConnectionLog
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.Outgoing
import bot.openbot.nativeapp.protocol.Room
import io.github.ichiro786.openbotnative.data.openbot.*
import io.github.ichiro786.openbotnative.protocol.openbot.SyncNames
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import java.util.UUID

/** Main-scope owner. Replacing a workspace cancels its peer, retries and pending UI callbacks together. */
internal class OpenBotWorkspace(
    parent: CoroutineScope,
    private val context: Context,
    record: StoredSession,
    private val state: MutableStateFlow<WorkspaceState>,
    private val log: ConnectionLog,
    private val error: (String) -> Unit,
    private val revoked: () -> Unit,
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val live = LiveConnection(record)
    private val pending = mutableMapOf<String, Pair<Outgoing, Message>>()
    private val failed = mutableSetOf<String>()
    private var connection: Job? = null
    private var active: ChatKey? = null
    private var base = WorkspaceState()

    private val platform = bot.openbot.nativeapp.platform.PlatformSession(context, record, scope, live)
    suspend fun unregister() = platform.unregister()

    suspend fun editors(): Editors {
        val peer = remote()
        return live.sync.editors(peer) { scope.isActive && live.rpc === peer && state.value.link is Link.Online }
    }

    fun close() {
        scope.cancel()
        platform.close()
    }

    fun connect() {
        val previous = connection
        connection = scope.launch {
            previous?.cancelAndJoin()
            platform.disconnect()
            var wait = 1000L
            var lastFailure: String? = null
            while (isActive) {
                state.value = state.value.copy(link = Link.Connecting)
                try {
                    live.run(context, progress = { stage ->
                        log.add(stage)
                        val detail = listOfNotNull(stage, lastFailure).joinToString("\n")
                        state.value = state.value.copy(connectionDetail = detail)
                    }) { snapshot ->
                        val unavailable = SyncNames.AGENTS in snapshot.unavailable
                        val status = when {
                            unavailable -> Link.Offline("OpenBot chat unavailable", 0)
                            snapshot.awaitingHome -> Link.Syncing
                            else -> Link.Online("OpenBot")
                        }
                        if (status is Link.Online) {
                            wait = 1000L
                            lastFailure = null
                            if (state.value.link !is Link.Online) log.add("Bots and rooms synced")
                        } else if (status is Link.Syncing && state.value.link !is Link.Syncing) {
                            log.add("Waiting for bot and room collections and sync barrier")
                        }
                        val approvals = live.sync.canApprove
                        val (workspace, projection) = withContext(Dispatchers.Default) {
                            val home = snapshot.home(approvals)
                            val bots = home.bots.mapNotNull { Bot.from(it) }
                            val rooms = home.rooms.mapNotNull { Room.from(it) }
                            WorkspaceState(link = status,
                                loaded = status is Link.Online || bots.isNotEmpty(),
                                bots = bots, rooms = rooms,
                                syncWarning = when {
                                    home.invalidRows > 0 -> "Some chats have invalid data and could not be displayed."
                                    SyncNames.CHANNELS in snapshot.unavailable -> "Rooms are unavailable on this server."
                                    else -> null
                                },
                                working = bots.filter { snapshot.turn(it.id) != null }.map { it.threadId }.toSet() +
                                    rooms.filter { it.working }.map { it.threadId }) to snapshot.projection(home, emptyList())
                        }
                        base = workspace
                        render(status)
                        if (status is Link.Online && snapshot.lastBarrier != null) platform.publish(projection)
                        else platform.disconnect()
                        val chat = active
                        if (chat != null && (chat.logName in snapshot.unavailable || chat.metaName in snapshot.unavailable)) {
                            error("This OpenBot conversation is unavailable.")
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    platform.disconnect()
                    if (e is ConnectionFailure && e.error == ConnectionError.SESSION_REVOKED) {
                        base = WorkspaceState(link = Link.Removed)
                        state.value = base
                        pending.clear()
                        failed.clear()
                        revoked()
                        return@launch
                    }
                    val reason = connectionProblem(e)
                    lastFailure = reason
                    log.add(reason)
                    if (e is RpcFailure.Unsupported || e is ConnectionFailure &&
                        e.error in setOf(ConnectionError.AUTH, ConnectionError.PERMISSION_DENIED)) {
                        state.value = WorkspaceState(link = Link.Offline(reason, 0))
                        return@launch
                    }
                    state.value = state.value.copy(link = Link.Offline(reason, System.currentTimeMillis() + wait))
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(30_000)
                }
            }
        }
    }

    fun present(thread: String?) {
        val chat = when {
            thread == null -> null
            thread.startsWith("AGENT:") -> ChatKey(TargetKind.AGENT, thread.substringAfter(':'))
            thread.startsWith("CHANNEL:") -> ChatKey(TargetKind.CHANNEL, thread.substringAfter(':'))
            else -> return
        }
        active = chat
        live.sync.open(chat)
    }

    fun older(thread: String) {
        if (thread == active?.thread && live.rpc != null) live.sync.older()
    }

    private fun render(link: Link = state.value.link) {
        if (pending.isEmpty()) {
            state.value = base.copy(link = link)
            return
        }
        fun transcript(thread: String, rows: List<Message>?): List<Message>? {
            val local = pending.values.filter { it.first.threadId == thread }.map { it.second }
            return if (local.isEmpty()) rows else rows.orEmpty() + local
        }
        state.value = base.copy(link = link, failedSends = failed.toSet(),
            bots = base.bots.map { it.copy(messages = transcript(it.threadId, it.messages)) },
            rooms = base.rooms.map { it.copy(messages = transcript(it.threadId, it.messages)) })
    }

    private fun remote() = live.rpc?.takeIf { state.value.link is Link.Online } ?: throw RpcFailure.Unsupported()

    fun send(item: Outgoing, local: Message) {
        val chat = item.botId?.let { ChatKey(TargetKind.AGENT, it) }
            ?: item.roomId?.let { ChatKey(TargetKind.CHANNEL, it) } ?: return
        if (chat.thread != item.threadId || item.sendId in pending && item.sendId !in failed) return
        pending[item.sendId] = item to local
        failed.remove(item.sendId)
        render()
        scope.launch {
            try {
                val unavailable = live.sync.state.unavailable
                check(chat.logName !in unavailable && chat.metaName !in unavailable)
                live.sends.send(remote(), chat, item.text, item.sendId, item.replyToId)
                pending.remove(item.sendId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.add(item.sendId)
                error("OpenBot could not confirm delivery. Retry this message.")
            }
            render()
        }
    }

    fun discard(id: String) {
        if (failed.remove(id)) pending.remove(id)
        render()
    }

    fun interrupt(bot: String?, room: String?) {
        scope.launch {
            try {
                val snapshot = live.sync.state
                if (bot != null) {
                    remote().http(Routes.stop(bot), buildJsonObject {
                        put("turnId", checkNotNull(snapshot.turn(bot)))
                    }, capabilities)
                } else {
                    val chat = ChatKey(TargetKind.CHANNEL, checkNotNull(room))
                    val task = snapshot.metadata(chat).objects("tasks").single { it.text("state") == "running" }
                    remote().http(channelCommand, buildJsonObject {
                        put("type", "stop")
                        put("channelId", room)
                        put("taskId", checkNotNull(task.text("id")))
                        put("operationId", UUID.randomUUID().toString())
                        put("recipientAgentId", JsonNull)
                    }, capabilities)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { error("Could not stop the active OpenBot turn.") }
        }
    }

    fun answer(bot: String?, message: Message, reply: CardReply, done: (Boolean) -> Unit) {
        scope.launch {
            val accepted = try {
                val card = checkNotNull(message.card)
                val option = (reply as? CardReply.Choose)?.option
                check(state.value.bots.single { it.id == bot }.messages.orEmpty().contains(message))
                check(option == "Deny" || option == "Allow once" && live.sync.canApprove && JsonPrimitive(option) in card.getValue("options").jsonArray)
                remote().http(Routes.APPROVAL, buildJsonObject {
                    put("requestId", card.getValue("requestId"))
                    if (live.sync.canApprove) put("scope", "request")
                    put("decision", if (option == "Allow once") "accept" else "decline")
                }, capabilities)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error("OpenBot approval unchanged.")
                false
            }
            done(accepted)
        }
    }
}
