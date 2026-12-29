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
    private val record: StoredSession,
    private val state: MutableStateFlow<WorkspaceState>,
    private val hub: IntegrationHub,
    private val local: (Outgoing) -> Message,
    private val log: ConnectionLog,
    private val error: (String) -> Unit,
    private val revoked: () -> Unit,
    private val rekeyed: (StoredSession) -> Unit = {},
    private val streaming: MutableStateFlow<Map<String, String>> = MutableStateFlow(emptyMap()),
    private val thinking: MutableStateFlow<Map<String, String>> = MutableStateFlow(emptyMap()),
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val live = LiveConnection(record, hub = hub)
    private val replies = TeamReplies()
    private val stops = TurnStops()
    private var publishStream: Job? = null
    private var thoughtOf: String? = null
    private val pending = mutableMapOf<String, Pair<Outgoing, Message>>()
    /** Accepted by the host but not in its log yet. Dropping these at once made the bubble vanish and the chat jump. */
    private val delivered = mutableMapOf<String, Delivered>()
    private val failed = mutableSetOf<String>()
    /** Threads shown Working optimistically from send until the host turn/reply lands. */
    private val optimisticWorking = mutableMapOf<String, Long>()
    private var connection: Job? = null
    private var active: ChatKey? = null
    private var base = WorkspaceState()

    private val store = SealedPlaceStore(context, record.id, record.identity.public.encoded)
    private var saving: Job? = null
    private var restart: Job? = null
    private var delivery: Job? = null
    private val peerLock = Mutex()
    private val archiveLock = Mutex()
    private var archive = emptyMap<String, Boolean>()
    private val syncedArchive = mutableMapOf<String, Boolean>()
    private val unsupportedArchive = mutableSetOf<String>()
    private var archiveSync: Job? = null
    private val restoring = scope.launch {
        archive = store.archiveOverrides()
        val restore = AsyncTrace("openbot.cache.read").apply { begin() }
        val cached = try { store.snapshot() } finally { restore.end() }
        if (cached != null && !base.loaded && state.value.link !is Link.Removed) {
            base = withContext(Dispatchers.Default) { cached.cachedHome() }
            render()
        }
        val restored = store.outbox()
        for (item in restored.items) {
            pending.putIfAbsent(item.sendId, item to local(item))
            if (item.failed) failed.add(item.sendId)
        }
        render()
    }

    private val platform = bot.openbot.nativeapp.platform.PlatformSession(context, record, scope, live, stops)
    private var sidebar: Sidebar? = null

    init {
        hub.useCache(ScreenReads(store), record.account.api)
        scope.launch {
            while (isActive) {
                delay(120_000)
                if (state.value.link is Link.Online &&
                    (base.working.isNotEmpty() || hub.session.value?.browserRequests?.value?.isNotEmpty() == true))
                    live.sync.reconcileTurns()
            }
        }
        scope.launch {
            live.hostWaiting.collect { waiting ->
                val link = state.value.link
                if (waiting && link !is Link.Online) render(Link.Offline("Your server is offline.", HOST_RETURNS))
                else if (!waiting && link is Link.Offline && link.retryAt == HOST_RETURNS && !suspended) render(Link.Connecting)
            }
        }
        scope.launch {
            hub.session.collectLatest { peer ->
                sidebar = null
                syncedArchive.clear()
                unsupportedArchive.clear()
                if (peer != null) syncArchive()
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

    fun select(selected: Boolean) = platform.select(selected)

    suspend fun unregister() = platform.unregister()

    fun close() {
        publishStream?.cancel()
        streaming.value = emptyMap()
        hub.detach()
        scope.cancel()
        platform.close()
    }

    private val deliveries = Deliveries()
    private val reconnects = Reconnects()
    /** Set while the app is in the background, where every attempt costs battery and nobody is waiting for it. */
    private var away = false
    private var suspending: Job? = null
    private var suspended = false
    private var holdOff = 0L

    /** Only the server in use stays connected behind other apps, so its alerts still arrive. */
    fun background(selected: Boolean) {
        away = true
        suspending?.cancel()
        if (!selected) suspending = scope.launch {
            delay(BACKGROUND_GRACE)
            // Work in progress keeps its notice until it is done.
            while (base.working.isNotEmpty() || pending.keys.any { it !in failed }) delay(30_000)
            suspended = true
            connection?.cancelAndJoin()
            platform.disconnect()
            base = base.revalidated(WorkspaceState(link = Link.Syncing))
            render(Link.Offline("Paused while the app is in the background.", HOST_RETURNS))
        }
    }

    fun foreground(awayMs: Long) {
        away = false
        suspending?.cancel()
        if (suspended) return connect()
        live.resumed(awayMs)
    }

    fun nudge(networkChanged: Boolean) {
        if (suspended || networkChanged && live.networkChanged()) return
        // A server that asked for a pause gets it, and one that is offline calls us.
        if (System.currentTimeMillis() < holdOff || live.hostWaiting.value && !networkChanged) return
        if (restart?.isActive == true) return
        val existing = connection
        restart = scope.launch {
            if (networkChanged) delay(350)
            if (connection === existing && (state.value.link is Link.Offline ||
                networkChanged && state.value.link is Link.Online)) connect()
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
        suspended = false
        connection = scope.launch {
            previous?.cancelAndJoin()
            peerLock.withLock { reconnect() }
        }
    }

    private suspend fun reconnect(): Unit = coroutineScope {
        platform.disconnect()
        var lastFailure: String? = null
        while (isActive) {
            val started = System.nanoTime()
            fun elapsedMs() = (System.nanoTime() - started) / 1_000_000
            state.value = state.value.copy(link = Link.Connecting)
            var excluded = emptySet<String>()
            try {
                live.run(
                    context,
                    progress = { stage ->
                        log.add("+${elapsedMs()} ms · $stage")
                        val detail = listOfNotNull(stage, lastFailure).joinToString("\n")
                        state.value = state.value.copy(connectionDetail = detail)
                    },
                    onDelta = { delta ->
                        if (active?.thread == delta.threadId && replies.append(delta)) {
                            if (publishStream?.isActive != true) publishStream = scope.launch {
                                delay(24)
                                streaming.value = replies.snapshot(stops)
                            }
                        }
                    },
                    onThought = { thought: ConversationDelta ->
                        if (active?.thread == thought.threadId) {
                            val before = thinking.value[thought.threadId].orEmpty()
                            // Each thought has its own message. A new one starts a new paragraph.
                            val gap = if (before.isEmpty() || thoughtOf == thought.messageId) "" else "\n\n"
                            thinking.value = mapOf(thought.threadId to (before + gap + thought.delta).takeLast(8_000))
                        }
                        thoughtOf = thought.messageId
                    },
                    onStreamReset = {
                        thinking.value = emptyMap()
                        publishStream?.cancel()
                        replies.reset()
                        stops.reset()
                        streaming.value = emptyMap()
                    },
                ) { snapshot ->
                    val unavailable = SyncNames.AGENTS in snapshot.unavailable
                    val status = when {
                        unavailable -> Link.Offline("OpenBot chat unavailable", 0)
                        snapshot.awaitingHome -> Link.Syncing
                        else -> Link.Online("OpenBot")
                    }
                    if (status is Link.Online) {
                        reconnects.reset()
                        holdOff = 0
                        lastFailure = null
                        if (state.value.link !is Link.Online) deliveries.release()
                        if (state.value.link !is Link.Online) log.add("+${elapsedMs()} ms · Bots and rooms synced")
                    } else if (status is Link.Syncing && state.value.link !is Link.Syncing) {
                        log.add("Waiting for bot and room collections and sync barrier")
                    }
                    val approvals = live.sync.canApprove
                    val partial = mutableMapOf<String, JsonObject>()
                    val (workspace, projection) = withContext(Dispatchers.Default) {
                        val home = traced("openbot.home.project") { snapshot.home(approvals, partial) }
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
                            steerQueue = bots.mapNotNull { bot ->
                                val queue = queuedDeliveries(bot.messages.orEmpty(), snapshot.turn(bot.id))
                                if (queue.isEmpty()) null else bot.threadId to queue
                            }.toMap(),
                            working = bots.filter { snapshot.working(it.id) }.map { it.threadId }.toSet() +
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
                    if (unavailable || denied.isNotEmpty() && status !is Link.Online) {
                        publishStream?.cancel()
                        replies.reconcile(snapshot, emptySet(), emptyMap())
                        streaming.value = replies.snapshot(stops)
                    }
                    if (status is Link.Online) {
                        val now = System.currentTimeMillis()
                        optimisticWorking.entries.removeAll { (thread, sentAt) ->
                            thread in workspace.working || now - sentAt > 120_000 ||
                                workspace.bots.firstOrNull { it.threadId == thread }?.messages
                                    ?.any { !it.isUser && it.at > sentAt } == true
                        }
                        stops.reconcile(snapshot)
                        replies.reconcile(snapshot, workspace.working, partial)
                        thinking.value.keys.filterNot { it in workspace.working }.let { ended -> if (ended.isNotEmpty()) thinking.value -= ended.toSet() }
                        val nextLive = replies.snapshot(stops)
                        if (streaming.value != nextLive) streaming.value = nextLive
                    }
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
                        syncArchive()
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
                    // Signing out ends what the phone may show of the server. What the person wrote is still theirs.
                    restoring.join()
                    persist()
                    saving?.cancelAndJoin()
                    hub.forgetCache()
                    try { store.clearChats() } catch (_: java.io.IOException) { error("Could not remove the saved chats from this phone.") }
                    base = WorkspaceState(link = Link.SignedOut(pending.values.map { (item, _) -> item.text }))
                    delivered.clear()
                    state.value = base
                    revoked()
                    return@coroutineScope
                }
                val reason = connectionProblem(e)
                lastFailure = reason
                log.add(reason)
                if (e is ConnectionFailure && e.error == ConnectionError.AUTH) {
                    val next = newHostKey()
                    if (next != null) {
                        log.add("The server's signed key change was followed")
                        rekeyed(next)
                        return@coroutineScope
                    }
                }
                // Saved chats and unsent messages stay, whatever the reason.
                val pause = reconnects.next(e, away)
                if (e is ConnectionFailure && e.error == ConnectionError.RATE_LIMITED) holdOff = System.currentTimeMillis() + pause
                base = base.revalidated(WorkspaceState(link = Link.Syncing))
                render(Link.Offline(reason, System.currentTimeMillis() + pause))
                delay(pause)
            }
        }
    }

    /** The pairing with the server's new key, when its old key signed for it. */
    private suspend fun newHostKey(): StoredSession? = withContext(Dispatchers.IO) {
        try {
            val host = bot.openbot.nativeapp.protocol.openbot.RemoteDirectory(record.account).listHosts()
                .singleOrNull { it.hostId == record.host.id } ?: return@withContext null
            if (host.devicePublicKey == record.host.pem) null else record.withHostKey(host)
        } catch (_: java.io.IOException) { null }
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

    fun setArchived(id: String, archived: Boolean) {
        scope.launch {
            restoring.join()
            archiveLock.withLock {
                val next = archive + (id to archived)
                try { store.saveArchiveOverrides(next) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { error("Could not save the archive on this phone."); return@withLock }
                archive = next
                unsupportedArchive.remove(id)
                render()
            }
            syncArchive()
        }
    }

    private fun syncArchive() {
        val peer = hub.session.value ?: return
        if (base.link !is Link.Online || "agent-hidden-v1" in peer.absent || archive.isEmpty() || archiveSync?.isActive == true) return
        archiveSync = scope.launch {
            restoring.join()
            archiveLock.withLock {
                var next = archive
                for ((id, hidden) in archive) {
                    val bot = base.bots.firstOrNull { it.id == id } ?: continue
                    when (archiveStep(bot.hidden, hidden, syncedArchive[id])) {
                        ArchiveStep.Settled -> {
                            next = next - id
                            syncedArchive.remove(id)
                        }
                        ArchiveStep.Wait -> Unit
                        ArchiveStep.Send -> if (id !in unsupportedArchive) {
                            try {
                                peer.hideAgent(id, hidden)
                                syncedArchive[id] = hidden
                            } catch (e: CancellationException) { throw e }
                            catch (_: RpcFailure.Unsupported) { unsupportedArchive.add(id) }
                            catch (e: RpcFailure.Http) {
                                if (e.status in setOf(400, 403, 404, 405)) unsupportedArchive.add(id)
                            } catch (_: Exception) { break }
                        }
                    }
                }
                if (next != archive) {
                    try { store.saveArchiveOverrides(next) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { return@withLock }
                    archive = next
                    render()
                }
            }
        }
    }

    private fun render(link: Link = state.value.link) {
        val visible = if (archive.isEmpty()) base else base.copy(bots = base.bots.map { bot ->
            archive[bot.id]?.let { hidden -> if (hidden == bot.hidden) bot else bot.copy(hidden = hidden) } ?: bot
        })
        if (delivered.isNotEmpty()) {
            val now = System.currentTimeMillis()
            delivered.values.removeAll { sent -> sent.settled(base.rowsOf(sent.thread), now) }
        }
        if (pending.isEmpty() && delivered.isEmpty()) {
            state.value = visible.copy(link = link, working = stops.visible(visible.working) + optimisticWorking.keys)
            return
        }
        val changed = pending.values.mapTo(HashSet()) { it.first.threadId }
        delivered.values.mapTo(changed) { it.thread }
        fun transcript(thread: String, rows: List<Message>?): List<Message>? {
            if (thread !in changed) return rows
            val local = delivered.values.filter { it.thread == thread }.map { it.message } +
                pending.values.filter { it.first.threadId == thread }.map { it.second }
            return if (local.isEmpty()) rows else rows.orEmpty() + local.filterNot { message ->
                rows?.any { it.sendId == message.sendId } == true
            }
        }
        state.value = visible.copy(link = link, working = stops.visible(visible.working) + optimisticWorking.keys, failedSends = failed.toSet(),
            bots = visible.bots.map { bot ->
                val rows = transcript(bot.threadId, bot.messages)
                if (rows === bot.messages) bot else bot.copy(messages = rows)
            },
            rooms = visible.rooms.map { room ->
                val rows = transcript(room.threadId, room.messages)
                if (rows === room.messages) room else room.copy(messages = rows)
            })
    }

    private fun remote() = live.rpc?.takeIf { state.value.link is Link.Online } ?: throw RpcFailure.Unsupported()

    suspend fun upload(name: String, mime: String, bytes: bot.openbot.nativeapp.data.openbot.UploadSource, progress: (Float) -> Unit): bot.openbot.nativeapp.protocol.Uploaded {
        val peer = remote()
        val draft = peer.upload(name, mime, bytes, progress)
        if (live.rpc !== peer) throw RpcFailure.Unsupported()
        return bot.openbot.nativeapp.protocol.Uploaded(
            segment(draft.string("id")), draft.string("name"), draft.count("size"),
            draft.string("mimeType"), draft.text("kind") == "image",
        )
    }

    fun discardAttachment(id: String) {
        scope.launch {
            try { remote().http(Route("DELETE", "/v1/attachments/${segment(id)}"), JsonNull, capabilities) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Unused drafts expire on the host. */ }
        }
    }

    fun send(item: Outgoing, local: Message) {
        val chat = item.botId?.let { ChatKey(TargetKind.AGENT, it) }
            ?: item.roomId?.let { ChatKey(TargetKind.CHANNEL, it) } ?: return
        if (chat.thread != item.threadId || item.sendId in pending && item.sendId !in failed) return
        pending[item.sendId] = item to local
        failed.remove(item.sendId)
        deliveries.settle(item.sendId)
        val started = System.currentTimeMillis()
        optimisticWorking[item.threadId] = started
        traced("openbot.send.optimistic") { render() }
        // Dispatch immediately: disk persistence and restore must not delay first send.
        flush()
        scope.launch {
            restoring.join()
            persist()
            flush()
            delay(120_000)
            if (optimisticWorking.remove(item.threadId, started)) render()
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
                val now = System.nanoTime() / 1_000_000
                val item = deliveries.next(pending.values.map { it.first }, failed, now)
                if (item == null) {
                    if (pending.keys.all { it in failed }) break
                    delay(deliveries.wait(now) ?: break)
                    continue
                }
                val rpc = live.rpc ?: break
                val chat = item.botId?.let { ChatKey(TargetKind.AGENT, it) }
                    ?: ChatKey(TargetKind.CHANNEL, item.roomId.orEmpty())
                try {
                    val unavailable = live.sync.state.unavailable
                    check(item.deliverable(base) && chat.logName !in unavailable && chat.metaName !in unavailable)
                    val known = base.rowsOf(item.threadId).mapTo(HashSet()) { it.id }
                    val recipient = if (chat.kind == TargetKind.CHANNEL && item.text.trimStart().startsWith('@')) {
                        val members = base.rooms.find { it.id == chat.id }?.memberIds.orEmpty()
                        channelRecipient(item.text, base.bots.filter { it.id in members }.associate { it.id to it.name })
                            ?.takeIf { it in item.mentions }
                    } else null
                    live.sends.send(rpc, chat, item.text, item.sendId, item.replyToId, item.attachments.map { it.path }, recipient)
                    deliveries.settle(item.sendId)
                    pending.remove(item.sendId)?.let { (_, message) ->
                        delivered[item.sendId] = Delivered(item.threadId, message.accepted(), known, System.currentTimeMillis())
                        scope.launch {
                            delay(Delivered.PATIENCE)
                            if (delivered.remove(item.sendId) != null) render()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (live.rpc !== rpc) continue
                    val failure = sendFailure(e)
                    if (failure == SendFailure.LINK) break
                    if (failure == SendFailure.LATER) {
                        if (e is ConnectionFailure) live.resumed(0)
                        if (deliveries.hold(item.sendId, System.nanoTime() / 1_000_000, (e as? RpcFailure.Http)?.status == 429)) continue
                    }
                    failed.add(item.sendId)
                    optimisticWorking.remove(item.threadId)
                    error("OpenBot could not confirm delivery. Retry this message.")
                }
                render()
                persist()
            }
        }
    }

    fun removedBot(id: String) {
        base = base.copy(bots = base.bots.filterNot { it.id == id })
        render()
        saveHome()
    }

    fun discard(id: String) {
        if (failed.remove(id)) {
            pending.remove(id)
            render()
            scope.launch { persist() }
        }
    }

    private val queueActions = mutableSetOf<Pair<String, String>>()

    fun queueAction(bot: String, thread: String, delivery: String, steer: Boolean) {
        val chat = ChatKey(TargetKind.AGENT, bot)
        if (chat != active || thread != chat.thread) return
        val entry = base.steerQueue[thread]?.singleOrNull { it.queueId == delivery } ?: return
        val key = thread to delivery
        if (!queueActions.add(key)) return
        scope.launch {
            try {
                if (steer && (entry.expectedTurn == null || entry.expectedTurn != live.sync.state.turn(bot))) {
                    error("The active turn changed. Review the queue.")
                    return@launch
                }
                remote().queueCommand(bot, delivery, steer, entry.expectedTurn)
                // Only the synced delivery can remove the item.
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error("The server could not update this queued message.")
            } finally {
                queueActions.remove(key)
            }
        }
    }

    fun interrupt(bot: String?, room: String?) {
        val thread = bot?.let { "AGENT:$it" } ?: room?.let { "CHANNEL:$it" } ?: return
        val snapshot = live.sync.state
        val id = if (bot != null) snapshot.turn(bot) else snapshot.runningChannelTask(checkNotNull(room))
        val peer = live.rpc
        if (peer == null || state.value.link !is Link.Online || id == null) {
            error("Could not stop the active OpenBot turn.")
            return
        }
        val target = stops.begin(thread, id) ?: return
        optimisticWorking.remove(thread)
        streaming.value = replies.snapshot(stops)
        render()
        platform.refreshTurn(thread)
        scope.launch {
            try {
                peer.stopTurn(ChatKey(if (bot != null) TargetKind.AGENT else TargetKind.CHANNEL, thread.substringAfter(':')), id)
                if (live.rpc === peer && stops.hides(thread, id)) replies.stop(thread, id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (stops.reject(target)) {
                    streaming.value = replies.snapshot(stops)
                    render()
                    platform.refreshTurn(thread)
                    error("Could not stop the active OpenBot turn.")
                }
            }
        }
    }

    private fun currentApproval(bot: String?, message: Message): JsonObject {
        val current = live.sync.state.home(live.sync.canApprove).bots.single { it.text("id") == bot }
            .objects("messages").single { it.text("id") == message.id }
        check(current == message.raw && current["card"] == message.card)
        return current.record("card")
    }

    suspend fun fullApproval(bot: String, message: Message): JsonObject {
        val card = currentApproval(bot, message)
        require(card["partial"] == JsonPrimitive(true) && "pending-approval-v1" !in live.sync.absentCapabilities)
        val result = remote().http(Route("POST", "/v1/agent-approvals/read"), buildJsonObject {
            put("agentId", segment(bot))
            put("requestId", card.getValue("requestId"))
        }, capabilities).obj().record("approval")
        check(result.text("agentId") == bot && listOf("requestId", "turnId", "threadId").all {
            result.getValue(it) == card.getValue(it)
        })
        currentApproval(bot, message)
        return checkNotNull(approvalCard(JsonObject(result + ("truncated" to JsonPrimitive(false))),
            live.sync.canApprove)).record("card")
    }

    fun answer(bot: String?, message: Message, reply: CardReply, done: (Boolean) -> Unit, reviewed: JsonObject? = null) {
        scope.launch {
            val accepted = try {
                val card = if (reviewed == null) currentApproval(bot, message)
                    else fullApproval(checkNotNull(bot), message).also { check(it == reviewed) }
                val option = (reply as CardReply.Choose).option
                remote().http(Routes.APPROVAL, approvalAnswer(card, option), capabilities)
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

    /** Answers with what [body] makes of the prompt as it stands now. Null means that it no longer fits. */
    fun answerPrompt(bot: String, message: Message, done: (Boolean) -> Unit, body: (TeamPrompt) -> JsonObject?) {
        scope.launch {
            val accepted = try {
                val peer = remote()
                // A prompt inside a thread is not part of the main chat's copy. The host still refuses one that is no longer open.
                val current = if (message.raw["taskId"] != null) message.raw else live.sync.state.home().bots.single { it.text("id") == bot }
                    .objects("messages").single { it.text("id") == message.id }
                check(current == message.raw)
                val prompt = checkNotNull(TeamPrompt.from(current["card"] as? JsonObject))
                peer.http(Routes.PROMPT, checkNotNull(body(prompt)), capabilities)
                live.sync.reconcileTurns()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { false }
            done(accepted)
        }
    }
}


private const val BACKGROUND_GRACE = 120_000L

internal enum class ArchiveStep { Send, Wait, Settled }

internal fun archiveStep(live: Boolean, desired: Boolean, acknowledged: Boolean?) = when {
    acknowledged != null && acknowledged != desired -> ArchiveStep.Send
    live == desired -> ArchiveStep.Settled
    acknowledged == desired -> ArchiveStep.Wait
    else -> ArchiveStep.Send
}

/** A send the host has accepted, kept on screen until the host's own copy of it arrives. */
internal class Delivered(val thread: String, val message: Message, private val known: Set<String>, private val at: Long) {
    // Rooms do not echo the client's ID, so a new message from the person with the same text also counts.
    fun settled(rows: List<Message>, now: Long): Boolean = now - at >= PATIENCE || rows.any { row ->
        row.sendId != null && row.sendId == message.sendId ||
            row.isUser && row.sendId == null && row.id !in known && row.text.trim() == message.text.trim()
    }

    companion object { const val PATIENCE = 20_000L }
}

/** The local copy without its waiting clock: the host has it. */
internal fun Message.accepted(): Message = copy(raw = JsonObject(raw - "pending"))

private fun WorkspaceState.rowsOf(thread: String): List<Message> =
    (bots.firstOrNull { it.threadId == thread }?.messages ?: rooms.firstOrNull { it.threadId == thread }?.messages).orEmpty()
