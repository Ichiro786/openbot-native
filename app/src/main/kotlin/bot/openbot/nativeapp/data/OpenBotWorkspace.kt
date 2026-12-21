package bot.openbot.nativeapp.data

import android.content.Context
import bot.openbot.nativeapp.data.openbot.ConnectionError
import bot.openbot.nativeapp.data.openbot.ConnectionFailure
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.CardReply
import bot.openbot.nativeapp.protocol.ConnectionLog
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.Outgoing
import bot.openbot.nativeapp.protocol.Outbox
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import bot.openbot.nativeapp.protocol.Room
import io.github.ichiro786.openbotnative.data.openbot.*
import io.github.ichiro786.openbotnative.protocol.openbot.SyncNames
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.json.*
import java.util.UUID

/** Main-scope owner. Replacing a workspace cancels its peer, retries and pending UI callbacks together. */
internal class OpenBotWorkspace(
    parent: CoroutineScope,
    private val context: Context,
    record: StoredSession,
    private val state: MutableStateFlow<WorkspaceState>,
    private val hub: IntegrationHub,
    private val local: (Outgoing) -> Message,
    private val log: ConnectionLog,
    private val error: (String) -> Unit,
    private val revoked: () -> Unit,
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val live = LiveConnection(record, hub = hub)
    private val pending = mutableMapOf<String, Pair<Outgoing, Message>>()
    private val failed = mutableSetOf<String>()
    private var connection: Job? = null
    private var active: ChatKey? = null
    private var base = WorkspaceState()

    private val store = SealedPlaceStore(context, record.id, record.identity.public.encoded)
    private var saving: Job? = null
    private var restart: Job? = null
    private var delivery: Job? = null
    private val peerLock = Mutex()
    private val restoring = scope.launch {
        val cached = store.snapshot()
        if (cached != null && !base.loaded && state.value.link !is Link.Removed) {
            base = cached.cachedHome()
            render()
        }
        val restored = store.outbox()
        for (item in restored.items) {
            pending.putIfAbsent(item.sendId, item to local(item))
            if (item.failed) failed.add(item.sendId)
        }
        render()
    }

    private val platform = bot.openbot.nativeapp.platform.PlatformSession(context, record, scope, live)
    private var sidebar: Sidebar? = null

    init {
        scope.launch {
            hub.session.collectLatest { peer ->
                sidebar = null
                if (peer != null && "sidebar-folders-v1" !in peer.absent) {
                    peer.sidebarRevision.collectLatest {
                        try {
                            val next = peer.sidebar()
                            if (hub.session.value === peer) applySidebar(next)
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error("Could not refresh OpenBot folders.") }
                    }
                }
            }
        }
    }

    fun applySidebar(next: Sidebar) {
        if (next.revision < (sidebar?.revision ?: 0)) return
        sidebar = next
        base = base.withSidebar()
        render()
        if (base.link is Link.Online) saveHome()
    }

    private fun WorkspaceState.withSidebar(): WorkspaceState {
        val layout = sidebar ?: return this
        return copy(sections = layout.sections.values.toList(), bots = bots.map { bot ->
            val name = layout.assignments[bot.id]
            if (name == bot.section) return@map bot
            bot.copy(section = name, raw = buildJsonObject {
                bot.raw.forEach { (key, value) -> if (key != "section") put(key, value) }
                if (name != null) put("section", name)
            })
        })
    }

    suspend fun unregister() = platform.unregister()

    fun close() {
        hub.detach()
        scope.cancel()
        platform.close()
    }

    fun nudge(networkChanged: Boolean) {
        if (restart?.isActive == true) return
        restart = scope.launch {
            delay(350)
            if (state.value.link is Link.Offline || networkChanged && state.value.link is Link.Online) connect()
        }
    }

    fun refresh(): Boolean {
        if (live.sync.refresh()) {
            hub.invalidate()
            return true
        }
        if (state.value.link is Link.Offline) connect()
        return false
    }

    fun connect() {
        val previous = connection
        connection = scope.launch {
            previous?.cancelAndJoin()
            peerLock.withLock { reconnect() }
        }
    }

    private suspend fun reconnect(): Unit = coroutineScope {
        platform.disconnect()
        var wait = 1000L
        var lastFailure: String? = null
        while (isActive) {
            state.value = state.value.copy(link = Link.Connecting)
            var excluded = emptySet<String>()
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
                    restoring.join()
                    val denied = snapshot.unavailable.mapNotNull { name ->
                        when (name.substringBefore(':')) {
                            SyncNames.AGENT_MESSAGES, SyncNames.CONVERSATION_META -> "AGENT:" + name.substringAfter(':')
                            SyncNames.CHANNEL_MESSAGES, SyncNames.CHANNEL_META -> "CHANNEL:" + name.substringAfter(':')
                            else -> null
                        }
                    }.toSet()
                    val noRooms = SyncNames.CHANNELS in snapshot.unavailable
                    val exclusions = denied + listOfNotNull(SyncNames.AGENTS.takeIf { unavailable }, SyncNames.CHANNELS.takeIf { noRooms })
                    base = if (unavailable) WorkspaceState(link = status) else base.revalidated(workspace, denied)
                        .let { if (noRooms) it.copy(rooms = emptyList()) else it }.withSidebar()
                    render(status)
                    if ((exclusions - excluded).isNotEmpty()) {
                        // A disconnect before the barrier must not restore denied history on the next launch.
                        withContext(NonCancellable) {
                            saving?.cancelAndJoin()
                            try {
                                store.clearSnapshot()
                                if (base.loaded) store.saveSnapshot(withContext(Dispatchers.Default) { base.cacheSnapshot() })
                            } catch (_: Exception) { error("Could not update the offline copy of your chats.") }
                        }
                    }
                    excluded = exclusions
                    if (status is Link.Online) {
                        saveHome()
                        flush()
                    }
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
                    return@coroutineScope
                }
                val reason = connectionProblem(e)
                lastFailure = reason
                log.add(reason)
                if (e is RpcFailure.Unsupported || e is ConnectionFailure &&
                    e.error in setOf(ConnectionError.AUTH, ConnectionError.PERMISSION_DENIED)) {
                    restoring.join()
                    base = WorkspaceState(link = Link.Offline(reason, 0))
                    state.value = base
                    if (e is ConnectionFailure) {
                        saving?.cancelAndJoin()
                        store.clear()
                    }
                    return@coroutineScope
                }
                val pause = reconnectDelay(wait)
                base = base.revalidated(WorkspaceState(link = Link.Syncing))
                render(Link.Offline(reason, System.currentTimeMillis() + pause))
                delay(pause)
                wait = (wait * 2).coerceAtMost(30_000)
            }
        }
    }

    private fun saveHome() {
        if (saving?.isActive == true) return
        saving = scope.launch {
            do {
                delay(400)
                val value = base
                if (value.link !is Link.Online) break
                try {
                    store.saveSnapshot(withContext(Dispatchers.Default) { value.cacheSnapshot() })
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    error("Could not save the offline copy of your chats.")
                }
            } while (base !== value)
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
            return if (local.isEmpty()) rows else rows.orEmpty() + local.filterNot { message ->
                rows?.any { it.sendId == message.sendId } == true
            }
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
            restoring.join()
            persist()
            flush()
        }
    }

    private suspend fun persist() {
        try {
            store.saveOutbox(Outbox(pending.values.map { (item, _) -> item.copy(failed = item.sendId in failed) }))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error("Could not save outgoing messages. Keep OpenBot open until delivery.")
        }
    }

    private fun flush() {
        if (delivery?.isActive == true || pending.isEmpty() || state.value.link !is Link.Online) return
        delivery = scope.launch {
            while (state.value.link is Link.Online) {
                val item = pending.values.firstOrNull { it.first.sendId !in failed }?.first ?: break
                val rpc = live.rpc ?: break
                val chat = item.botId?.let { ChatKey(TargetKind.AGENT, it) }
                    ?: ChatKey(TargetKind.CHANNEL, item.roomId.orEmpty())
                try {
                    val unavailable = live.sync.state.unavailable
                    check(item.deliverable(base) && chat.logName !in unavailable && chat.metaName !in unavailable)
                    live.sends.send(rpc, chat, item.text, item.sendId, item.replyToId)
                    pending.remove(item.sendId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (live.rpc !== rpc) continue
                    if (e is ConnectionFailure && e.error != ConnectionError.RPC) {
                        connect()
                        break
                    }
                    failed.add(item.sendId)
                    error("OpenBot could not confirm delivery. Retry this message.")
                }
                render()
                persist()
            }
        }
    }

    fun discard(id: String) {
        if (failed.remove(id)) {
            pending.remove(id)
            render()
            scope.launch { persist() }
        }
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
