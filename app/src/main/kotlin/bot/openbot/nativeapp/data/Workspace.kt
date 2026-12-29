package bot.openbot.nativeapp.data

import io.github.ichiro786.openbotnative.data.openbot.savePrivateItem

import androidx.compose.ui.graphics.ImageBitmap
import bot.openbot.nativeapp.protocol.handBackComputer

import bot.openbot.nativeapp.ui.theme.tint
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.CardReply
import bot.openbot.nativeapp.protocol.CardSeal
import bot.openbot.nativeapp.protocol.CardSealKey
import bot.openbot.nativeapp.protocol.Connected
import bot.openbot.nativeapp.protocol.Connector
import bot.openbot.nativeapp.protocol.Frame
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.ModelVariant
import bot.openbot.nativeapp.protocol.CloudWake
import bot.openbot.nativeapp.protocol.ConnectionLog
import bot.openbot.nativeapp.protocol.InstaBoxClient
import bot.openbot.nativeapp.protocol.InstaBoxError
import bot.openbot.nativeapp.protocol.InstaBoxLink
import bot.openbot.nativeapp.protocol.InstaBoxProblem
import bot.openbot.nativeapp.protocol.MachineState
import bot.openbot.nativeapp.protocol.MachineWake
import bot.openbot.nativeapp.protocol.Woke
import bot.openbot.nativeapp.protocol.Flushed
import bot.openbot.nativeapp.protocol.Outbox
import bot.openbot.nativeapp.protocol.Outgoing
import bot.openbot.nativeapp.protocol.QueuedItem
import bot.openbot.nativeapp.protocol.cancelQueued
import bot.openbot.nativeapp.protocol.steerQueued
import bot.openbot.nativeapp.protocol.Power
import bot.openbot.nativeapp.protocol.Snapshot
import bot.openbot.nativeapp.protocol.WakeOutcome
import bot.openbot.nativeapp.protocol.WakeStage
import bot.openbot.nativeapp.protocol.power
import bot.openbot.nativeapp.protocol.RelayGoneException
import bot.openbot.nativeapp.protocol.Room
import bot.openbot.nativeapp.protocol.Responder
import bot.openbot.nativeapp.protocol.reordered
import bot.openbot.nativeapp.protocol.moveBotsToSection
import bot.openbot.nativeapp.protocol.deleteSection
import bot.openbot.nativeapp.protocol.renameSection
import bot.openbot.nativeapp.protocol.presence
import bot.openbot.nativeapp.protocol.mobilePresence
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap
import bot.openbot.nativeapp.protocol.Route
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.protocol.int
import bot.openbot.nativeapp.protocol.arr
import bot.openbot.nativeapp.protocol.obj
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.bool
import bot.openbot.nativeapp.protocol.steerRoomQueued
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import io.github.ichiro786.openbotnative.data.openbot.IntegrationSession
import io.github.ichiro786.openbotnative.data.openbot.integrationError
import io.github.ichiro786.openbotnative.data.openbot.setPinned
import io.github.ichiro786.openbotnative.data.openbot.mark
import io.github.ichiro786.openbotnative.data.openbot.markChannelRead
import io.github.ichiro786.openbotnative.data.openbot.hideAgent
import io.github.ichiro786.openbotnative.data.openbot.unreadFrom
import io.github.ichiro786.openbotnative.data.openbot.moveAgents
import io.github.ichiro786.openbotnative.data.openbot.RpcFailure
import io.github.ichiro786.openbotnative.data.openbot.editSidebarFolder
import io.github.ichiro786.openbotnative.data.openbot.deleteMessage
import io.github.ichiro786.openbotnative.data.openbot.setMessagePin
import io.github.ichiro786.openbotnative.data.openbot.react

sealed interface Link {
    data object Connecting : Link
    /** A sleeping Cloud starting up: the machine first, then the workspace's own services. */
    data class Waking(val stage: WakeStage) : Link
    /** Connected, catching up on what changed: not live until the event stream says hello. */
    data object Syncing : Link
    data class Online(val route: String) : Link
    /** A Cloud asleep to save its owner money: the person's next message, or opening the app when they allow it, wakes it. */
    data object Asleep : Link
    /** The Cloud was woken too often this hour and won't start again before [until]. */
    data class Limited(val until: Long) : Link
    data class Offline(val reason: String, val retryAt: Long) : Link
    data object Removed : Link
    /** The account session ended. The place and the [waiting] messages stay on this phone until the person signs in again. */
    data class SignedOut(val waiting: List<String> = emptyList()) : Link
    /** The Cloud was deleted. */
    data object Gone : Link
}

/** A message written now still reaches the workspace: everywhere but a removed phone or a deleted Cloud. */
val Link.takesMessages: Boolean get() = this !is Link.Removed && this !is Link.Gone && this !is Link.SignedOut

/** [Link.Offline.retryAt] when nothing is timed: the server's own return connects us. */
const val HOST_RETURNS = Long.MAX_VALUE

data class Upload(
    val id: String,
    val name: String,
    val mime: String,
    val size: Long,
    val path: String? = null,
    val image: Boolean = false,
    val failed: String? = null,
    val preview: ImageBitmap? = null,
    val sourceUri: String? = null,
    val progress: Float? = null,
)

data class SessionModelVariants(
    val instanceId: String,
    val model: String,
    val variants: List<ModelVariant>,
)

data class WorkspaceState(
    val link: Link = Link.Connecting,
    val loaded: Boolean = false,
    val bots: List<Bot> = emptyList(),
    val rooms: List<Room> = emptyList(),
    val sections: List<String> = emptyList(),
    val working: Set<String> = emptySet(),
    val failedSends: Set<String> = emptySet(),
    val olderLoading: Set<String> = emptySet(),
    val noOlder: Set<String> = emptySet(),
    /** Messages waiting for a bot's running turn, by thread (the server's steer queue). */
    val steerQueue: Map<String, List<QueuedItem>> = emptyMap(),
    /** Each bot computer's control and the bot's plea for help, by bot id (computer-control frames). */
    val control: Map<String, bot.openbot.nativeapp.protocol.ComputerControlState> = emptyMap(),
    val syncWarning: String? = null,
    val connectionDetail: String? = null,
)

/**
 * The part of the workspace one chat draws: its bot (or room and members), bots asking for help in its thread, and the
 * per-thread sets for that thread only. A chat collects this instead of the whole state, so a change to another bot,
 * room or folder (frequent while the workspace connects or other bots work) doesn't recompose the open conversation.
 */
fun WorkspaceState.forChat(botId: String?, roomId: String?): WorkspaceState {
    val room = roomId?.let { id -> rooms.firstOrNull { it.id == id } }
    val bot = botId?.let { id -> bots.firstOrNull { it.id == id } }
    val threadId = bot?.threadId ?: room?.threadId ?: return copy(bots = emptyList(), rooms = emptyList(), sections = emptyList(), control = emptyMap(), steerQueue = emptyMap())
    val helpers = control.filterValues { it.help?.threadId == threadId }.keys
    val keep = buildSet { botId?.let(::add); room?.memberIds?.let(::addAll); addAll(helpers) }
    fun Set<String>.only() = if (threadId in this) setOf(threadId) else emptySet()
    return copy(
        bots = bots.filter { it.id in keep },
        rooms = listOfNotNull(room),
        sections = emptyList(),
        working = working.only(),
        olderLoading = olderLoading.only(),
        noOlder = noOlder.only(),
        steerQueue = steerQueue[threadId]?.let { mapOf(threadId to it) }.orEmpty(),
        control = control.filterKeys { it in keep },
    )
}

/**
 * A fresh copy of a transcript, sharing every message that didn't change with [old]: the whole list when nothing changed.
 * Keeps `remember(messages)` keys and row parameters identical across a reconnect, so the open chat doesn't rebuild its
 * timeline or recompose rows that look the same.
 */
fun reuseMessages(old: List<Message>?, fresh: List<Message>?): List<Message>? {
    if (old == null || fresh == null || old === fresh) return fresh
    if (old.size == fresh.size && old == fresh) return old
    val byId = old.associateBy { it.id }
    return fresh.map { f -> byId[f.id]?.takeIf { it == f } ?: f }
}

data class Notice(
    val title: String,
    val body: String,
    val botId: String?,
    val roomId: String? = null,
    val threadId: String? = null,
    val kind: String? = null,
    val botColor: String? = null,
    val botBody: String? = null,
    val avatarUrl: String? = null,
    val botName: String? = null,
    val roomName: String? = null,
    val lineId: String? = null,
)

/**
 * One paired place, live: its bots and rooms from the snapshot, kept current by `/api/events`, reconnecting with backoff.
 * Its last conversations and unsent messages are kept in [store], so a sleeping Cloud still shows them. A Cloud found
 * asleep is woken only for the person: when they send, tap to wake, or open the app with [wakeOnOpen]; otherwise it
 * stays asleep and nothing asks it anything until one of those happens.
 */
data class ReconciledTranscript(val messages: List<Message>?, val hasMore: Boolean)

internal fun mergeTranscriptMessage(current: List<Message>?, message: Message, patch: Boolean): List<Message>? {
    val list = current ?: return null
    val at = list.indexOfFirst { it.id == message.id || (message.sendId != null && it.sendId == message.sendId) }
    return if (at >= 0) list.toMutableList().also { it[at] = message } else if (patch) list else list + message
}

/**
 * Reconciles an incoming transcript slice with locally held history so previously loaded older pages,
 * messages streamed while an async fetch was in flight ([heldAtStartIds]), and unconfirmed local sends
 * survive snapshots and partial frames without resurrecting remotely deleted tail messages.
 */
fun reconcileTranscript(
    previous: List<Message>?,
    previousHasMore: Boolean,
    incoming: List<Message>?,
    incomingHasMore: Boolean,
    heldAtStartIds: Set<String>? = null,
): ReconciledTranscript {
    if (incoming == null) return ReconciledTranscript(previous, previousHasMore)
    if (incoming === previous) return ReconciledTranscript(previous, incomingHasMore)
    if (previous == null) return ReconciledTranscript(incoming, incomingHasMore)
    val previousIndex = HashMap<String, Int>(previous.size)
    previous.forEachIndexed { index, message -> previousIndex.putIfAbsent(message.id, index) }
    val incomingIds = incoming.mapTo(HashSet(incoming.size)) { it.id }
    val incomingSendIds = incoming.mapNotNullTo(HashSet()) { it.sendId }
    fun notInIncoming(message: Message) =
        message.id !in incomingIds && (message.sendId == null || message.sendId !in incomingSendIds)

    val firstSharedIndex = incoming.firstNotNullOfOrNull { previousIndex[it.id] }
    val keptOlder = if (firstSharedIndex != null) {
        previous.subList(0, firstSharedIndex).filter { !it.id.startsWith(Workspace.LOCAL) && notInIncoming(it) }
    } else {
        emptyList()
    }

    val lastIncoming = incoming.lastOrNull()
    val tailAnchor = lastIncoming?.let { previousIndex[it.id] }
    val streamedTail = if (heldAtStartIds != null) {
        val candidates = if (tailAnchor != null && tailAnchor < previous.lastIndex) {
            previous.subList(tailAnchor + 1, previous.size)
        } else if (firstSharedIndex == null) {
            previous
        } else {
            emptyList()
        }
        candidates.filter { !it.id.startsWith(Workspace.LOCAL) && it.id !in heldAtStartIds && notInIncoming(it) }
    } else {
        emptyList()
    }

    val streamedTailIds = streamedTail.mapTo(HashSet(streamedTail.size)) { it.id }
    val localTail = previous.filter { it.id.startsWith(Workspace.LOCAL) && notInIncoming(it) && it.id !in streamedTailIds }

    val merged = if (firstSharedIndex != null) {
        keptOlder + incoming + streamedTail + localTail
    } else {
        incoming + streamedTail + localTail
    }
    return ReconciledTranscript(
        messages = reuseMessages(previous, merged),
        hasMore = if (keptOlder.isNotEmpty()) previousHasMore else incomingHasMore,
    )
}

/** The signed-in OpenBot account, when it owns this place's Cloud: it can start the machine from the control plane. */
interface CloudAccount {
    /** Whether this place is a Cloud the account owns; cheap, from what the account last said. */
    fun owns(): Boolean

    /** Whether the account last said this Cloud sleeps. */
    fun sleeping(): Boolean

    /** Asks the account service to wake it; `paused`: the provider's own pause page answered. False when it could not ask. */
    suspend fun wake(paused: Boolean): Boolean
}

class Workspace(
    private val scope: CoroutineScope,
    initial: SavedPlace,
    private val store: PlaceStore? = null,
    private val wakeOnOpen: () -> Boolean = { true },
    private val foreground: () -> Boolean = { true },
    private val account: CloudAccount? = null,
    private val instabox: InstaBoxClient = InstaBoxClient(),
    private val pinIdentity: suspend (String) -> Unit = {},
    private val remember: suspend (SavedPlace) -> Unit,
) {
    var saved: SavedPlace = initial
        private set
    private val _state = MutableStateFlow(WorkspaceState())
    val state: StateFlow<WorkspaceState> = _state
    private val _streaming = MutableStateFlow<Map<String, String>>(emptyMap())
    val streaming: StateFlow<Map<String, String>> = _streaming
    private val _thinking = MutableStateFlow<Map<String, String>>(emptyMap())
    /** The running turn's reasoning as the engine streams it (`reasoning_text`), by thread; the last 8,000 characters. */
    val thinking: StateFlow<Map<String, String>> = _thinking
    private val _modelVariants = MutableStateFlow<Map<String, SessionModelVariants>>(emptyMap())
    val modelVariants: StateFlow<Map<String, SessionModelVariants>> = _modelVariants
    private val _liveArtifacts = MutableStateFlow<Map<String, bot.openbot.nativeapp.protocol.ArtifactDraft>>(emptyMap())
    /** Live artifact write progress (`turn.progress.artifact`), keyed by threadId. */
    val liveArtifacts: StateFlow<Map<String, bot.openbot.nativeapp.protocol.ArtifactDraft>> = _liveArtifacts
    private val _quotedMessages = MutableStateFlow<Map<String, Message>>(emptyMap())
    /** Older quoted target messages resolved on demand via `/api/threads/:id/messages?around=...&limit=1`, keyed by `threadId\u0000messageId`. */
    val quotedMessages: StateFlow<Map<String, Message>> = _quotedMessages
    private val quotedRequested = ConcurrentHashMap.newKeySet<String>()
    private val streamGuard = StreamGuard()
    private var publishStream: Job? = null
    data class TurnUpdate(val status: String, val detail: String? = null, val percent: Int? = null) {
        internal fun merge(previous: TurnUpdate?, newTurn: Boolean = false): TurnUpdate {
            if (newTurn || previous == null || status == "Done" || status == "Stopped") return this
            return copy(detail = detail ?: previous.detail, percent = percent ?: previous.percent)
        }
    }

    private val _turnUpdates = MutableStateFlow<Map<String, TurnUpdate>>(emptyMap())
    val turnUpdates: StateFlow<Map<String, TurnUpdate>> = _turnUpdates
    private fun progress(thread: String, status: String, detail: String? = null, percent: Int? = null, newTurn: Boolean = false) {
        val update = TurnUpdate(status, detail, percent)
        _turnUpdates.update { current ->
            val previous = current[thread]
            val merged = update.merge(previous, newTurn)
            if (previous == merged) current else current + (thread to merged)
        }
    }

    private val _notices = MutableSharedFlow<Notice>(extraBufferCapacity = 16)
    val notices: SharedFlow<Notice> = _notices
    private val _notificationsRead = MutableSharedFlow<Pair<String, List<String>>>(extraBufferCapacity = 16)
    val notificationsRead: SharedFlow<Pair<String, List<String>>> = _notificationsRead
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val errors: SharedFlow<String> = _errors

    @Volatile var client: WorkspaceClient? = null
        private set
    private var loop: Job? = null
    private val retryNow = Channel<Unit>(Channel.CONFLATED)
    private val restart = Channel<Unit>(Channel.CONFLATED)
    private var cursor: String? = null
    private val clearing = mutableMapOf<String, Job>()
    private val outbox = Outbox()
    private val sending = Mutex()
    private val writing = Mutex()
    @Volatile private var queued: List<Outgoing> = emptyList()
    @Volatile private var wantWake = false
    @Volatile private var heard = false
    @Volatile private var poweredOff = false
    private var route = ""
    private var keeping: Job? = null
    /** What this phone did to reach the workspace, for the person to read and share. */
    val log = ConnectionLog()
    /** InstaBox turned the key down for a reason only its owner can fix: nothing asks InstaBox again until it is replaced. */
    @Volatile private var machineRefused: InstaBoxProblem? = null
    /** A wake through InstaBox that failed holds the next automatic one off until then; the person asking wakes it at once. */
    @Volatile private var wakeHeldUntil = 0L

    val isOpenBot get() = saved.place.transport == "openbot"
    private var mobile: OpenBotWorkspace? = null
    private val integrationHub = io.github.ichiro786.openbotnative.data.openbot.IntegrationHub()
    internal val integrations = integrationHub.session
    internal val cachedIntegrations = integrationHub.cached
    internal val integrationRevision = integrationHub.revision

    internal fun selectMobile(selected: Boolean) = mobile?.select(selected)

    internal suspend fun unregisterMobile() = mobile?.unregister()

    internal fun unreadable() { _state.value = WorkspaceState(link = Link.Removed) }

    internal fun startOpenBot(context: android.content.Context,
        record: io.github.ichiro786.openbotnative.data.openbot.StoredSession, revoked: () -> Unit,
        rekeyed: (io.github.ichiro786.openbotnative.data.openbot.StoredSession) -> Unit = {}) {
        check(isOpenBot && saved.place.id == record.id)
        mobile = OpenBotWorkspace(scope, context, record, _state, integrationHub, ::local, log, { _errors.tryEmit(it) }, revoked, rekeyed, _streaming, _thinking)
        mobile?.connect()
    }

    fun start() {
        if (isOpenBot) return
        if (loop?.isActive == true) return
        wantWake = foreground() && wakeOnOpen()
        loop = scope.launch {
            restore()
            log.add(if (wantWake) "Opened; wakes the workspace if it sleeps" else "Opened")
            run()
        }
        keeping = scope.launch {
            launch {
                state.map { it.link is Link.Online }.distinctUntilChanged().collectLatest { online ->
                    if (online) while (true) {
                        if (foreground()) reportPresence(false)
                        delay(25_000)
                    }
                }
            }
            launch { keepLog() }
            keepConversations()
        }
    }

    /** The person linked, replaced or removed the InstaBox machine this workspace runs on: tried again at once. */
    fun relink(link: InstaBoxLink?) {
        saved = saved.copy(instabox = link)
        machineRefused = null
        wakeHeldUntil = 0
        log.add(if (link == null) "InstaBox wake removed" else "InstaBox wake set up for machine ${link.machineName.ifBlank { "(unnamed)" }}")
        wantWake = true
        retryNow.trySend(Unit)
    }

    fun retry() { if (isOpenBot) mobile?.connect() else retryNow.trySend(Unit) }

    /** Workspace capabilities and hosting flags (`GET /api/config`), cached per connection. */
    suspend fun config(): bot.openbot.nativeapp.protocol.WorkspaceConfig {
        val c = client ?: return bot.openbot.nativeapp.protocol.WorkspaceConfig()
        configOf?.takeIf { it.first === c }?.let { return it.second }
        val answer = runCatching { c.config() }.getOrNull() ?: return bot.openbot.nativeapp.protocol.WorkspaceConfig()
        configOf = c to answer
        return answer
    }
    @Volatile private var configOf: Pair<WorkspaceClient, bot.openbot.nativeapp.protocol.WorkspaceConfig>? = null

    /** Whether this place is a OpenBot Cloud home: asked once per connection, not on every chat open. */
    suspend fun cloudHome(): Boolean = config().cloudHome

    /** The workspace's AI instances, shared by chats opened within [maxAgeMs] on the same connection. */
    suspend fun instances(maxAgeMs: Long = 60_000): List<bot.openbot.nativeapp.protocol.Instance>? {
        val c = client ?: return null
        instancesOf?.takeIf { it.first === c && System.currentTimeMillis() - it.second < maxAgeMs }?.let { return it.third }
        val answer = runCatching { c.instances() }.getOrNull() ?: return null
        instancesOf = Triple(c, System.currentTimeMillis(), answer)
        return answer
    }
    @Volatile private var instancesOf: Triple<WorkspaceClient, Long, List<bot.openbot.nativeapp.protocol.Instance>>? = null

    /** What the person calls it on this phone; nothing is sent to the workspace. */
    fun renamed(name: String?) { saved = saved.copy(name = name) }

    /** The person asked for the workspace: a sleeping Cloud starts now. */
    fun wake() {
        if (isOpenBot) return retry()
        if (!wantWake) log.add("Wake asked for (a tap or a message)")
        wantWake = true
        wakeHeldUntil = 0
        retryNow.trySend(Unit)
    }

    /**
     * The app came to the front, or the phone's network came back or changed: try at once, drop a live stream that may be
     * bound to the old network, and wake a sleeping Cloud only when the person lets opening OpenBot wake it. Nothing here
     * keeps a Cloud awake: a Cloud that falls asleep while the app stays open sleeps until the next of these.
     */
    fun nudge(networkChanged: Boolean) {
        val link = _state.value.link
        if (isOpenBot) {
            if (networkChanged || link is Link.Offline) mobile?.nudge(networkChanged)
            return
        }
        if (link !is Link.Online && link !is Link.Syncing) log.add(if (networkChanged) "Network changed" else "Back in the app")
        when (link) {
            is Link.Offline -> {
                if (foreground() && wakeOnOpen()) wantWake = true
                retryNow.trySend(Unit)
            }
            is Link.Limited -> retryNow.trySend(Unit)
            Link.Asleep -> if (foreground() && wakeOnOpen()) wake()
            is Link.Online, Link.Syncing -> if (networkChanged) {
                retryNow.trySend(Unit)
                restart.trySend(Unit)
            }
            Link.Connecting -> if (foreground() && wakeOnOpen()) wantWake = true
            is Link.Waking, Link.Removed, Link.Gone, is Link.SignedOut -> Unit
        }
    }

    internal fun background(selected: Boolean) = mobile?.background(selected)
    internal fun foreground(awayMs: Long) = mobile?.foreground(awayMs)

    fun stop() {
        mobile?.close()
        loop?.cancel()
        keeping?.cancel()
        mobileReport?.cancel()
        client?.transport?.close()
        client = null
    }

    private fun wanted() = wantWake || queued.any { !it.failed }

    private fun queue(change: Outbox.() -> Unit) {
        outbox.change()
        queued = outbox.items
    }

    /** Shows the conversations kept from last time and queues again what was never sent, before the first connection. */
    private suspend fun restore() {
        val store = store ?: return
        val span = AsyncTrace("theme.restore").apply { begin() }
        try { writing.withLock { restoreFrom(store) } } finally { span.end() }
    }

    private suspend fun restoreFrom(store: PlaceStore) {
        runCatching { store.connectionLog() }.getOrNull()?.let { log.restore(ConnectionLog.decode(it)) }
        val kept = runCatching { store.snapshot() }.getOrNull()
        val waiting = runCatching { store.outbox() }.getOrNull()
        if (waiting != null) queue { waiting.items.forEach { add(it) } }
        _state.update { s ->
            var next = if (kept != null && !s.loaded) s.copy(loaded = true, bots = kept.bots, rooms = kept.rooms, sections = kept.sections) else s
            next.withQueued()
        }
    }

    private suspend fun keepLog() {
        val store = store ?: return
        log.entries.drop(1).collectLatest {
            delay(2_000)
            runCatching { store.saveConnectionLog(log.encode()) }
        }
    }

    /** Writes the conversations down a few seconds after they last changed, once the workspace itself has sent them. */
    private suspend fun keepConversations() {
        val store = store ?: return
        _state.map { Snapshot(it.bots, it.rooms, it.sections, null) }.distinctUntilChanged().collectLatest { snapshot ->
            delay(3_000)
            if (heard) runCatching { store.saveSnapshot(snapshot) }
        }
    }

    private suspend fun run() {
        var attempt = 0
        var extra: List<Route> = emptyList()
        while (true) {
            _state.update { it.copy(link = Link.Connecting) }
            try {
                val connected = open(extra) ?: continue
                log.add("Connected over ${connected.route.substringBefore(':')}")
                attempt = 0
                wantWake = false
                adopt(connected)
                runCatching { connected.client.routes() }.getOrNull()?.let { answer ->
                    extra = answer.direct
                    val relay = answer.relay
                    val place = saved.place
                    val next = place.copy(
                        via = (place.via.filter { it is Route.Relay } + answer.direct).distinct(),
                        relayBase = relay?.base ?: place.relayBase,
                        relayChannel = relay?.channel ?: place.relayChannel,
                        agentPub = relay?.agentPub ?: place.agentPub,
                        lastRoute = connected.route,
                    )
                    if (next != place) { saved = saved.copy(place = next); remember(saved) }
                }
                listenUntilRestart(connected.client)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Stopped) {
                return
            } catch (e: HttpError) {
                if (e.status == 401) { _state.update { it.copy(link = Link.Removed) }; return }
                offline(describe(e), attempt++)
            } catch (e: RelayGoneException) {
                offline("The relay no longer knows this phone", attempt++)
            } catch (e: Exception) {
                offline(describe(e), attempt++)
            }
        }
    }

    private class Stopped : Exception()

    /**
     * Connects; a Cloud that answers asleep is woken when [wanted], else left asleep until someone wants it (null: try
     * again). A deleted Cloud stops the loop.
     */
    private suspend fun open(extra: List<Route>): Connected? {
        val connector = Connector(saved.place, saved.token, saved.relay, pinIdentity)
        val first = try { return connector.connect(extra) } catch (e: CancellationException) { throw e } catch (e: Exception) { e }
        val link = saved.instabox
        val instaboxPage = (first.power as? Power.Waking)?.providerPaused == true
        if (link != null && (first.power == null || instaboxPage) && !(first is HttpError && first.status in 400..499)) return viaInstaBox(link, connector, extra, first)
        val owned = account?.owns() == true
        when (val power = first.power) {
            null -> when {
                !owned || (first is HttpError && first.status < 500) -> throw first
                !wanted() -> if (account?.sleeping() == true) { asleep(); return null } else throw first
            }
            Power.Gone -> gone()
            is Power.Limited -> { limited(power.retryAfterMs); return null }
            Power.Asleep -> if (!wanted()) { asleep(); return null }
            is Power.Waking -> Unit
        }
        val outcome = CloudWake.untilReady(
            open = { connector.connect(extra) },
            wake = { wakeEverywhere(connector, extra, owned) },
            stage = { stage -> _state.update { it.copy(link = Link.Waking(stage)) } },
        )
        return when (outcome) {
            is WakeOutcome.Ready -> outcome.connected
            is WakeOutcome.Limited -> { limited(outcome.retryAfterMs); null }
            WakeOutcome.Gone -> gone()
            is WakeOutcome.Failed -> throw outcome.reason
        }
    }

    /**
     * The workspace runs on its owner's own InstaBox machine, which InstaBox pauses when idle; nothing reaches OpenBot on a
     * paused machine, and its address does not wake it. InstaBox says whether it sleeps; a sleeping one is shown asleep until
     * someone wants it, then resumed through InstaBox's API with the owner's key and opened once OpenBot answers again.
     */
    private suspend fun viaInstaBox(link: InstaBoxLink, connector: Connector, extra: List<Route>, first: Exception): Connected? {
        machineRefused?.let { throw InstaBoxError(0, "not_asked", it) }
        val machine = try {
            instabox.machine(link.key, link.machineId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: InstaBoxError) {
            log.add("Can't reach the workspace (${MachineWake.brief(first)}); InstaBox answered ${e.status} ${e.code}")
            if (e.problem.needsOwner) { machineRefused = e.problem; throw e }
            throw first
        } catch (e: Exception) {
            log.add("Can't reach the workspace (${MachineWake.brief(first)}) or InstaBox (${e.javaClass.simpleName})")
            throw first
        }
        log.add("Can't reach the workspace (${MachineWake.brief(first)}); InstaBox says the machine is ${machine.word}${if (machine.word == "running" && !machine.ready) ", not ready" else ""}")
        val held = System.currentTimeMillis() < wakeHeldUntil && queued.none { !it.failed }
        when (machine.state) {
            MachineState.Running -> throw first
            MachineState.Failed -> throw InstaBoxError(200, "machine_${machine.word}", InstaBoxProblem.NotFound)
            MachineState.Asleep, MachineState.Stopping -> if (!wanted() || held) { asleep(); return null }
            MachineState.Starting -> Unit
        }
        val woke = MachineWake.untilReady(
            read = { instabox.machine(link.key, link.machineId) },
            start = { m, key -> instabox.start(link.key, m, key) },
            open = { connector.connect(extra) },
            stage = { stage -> _state.update { it.copy(link = Link.Waking(stage)) } },
            notes = { log.add(it) },
        )
        return when (woke) {
            is Woke.Ready -> woke.value
            is Woke.Failed -> {
                val problem = (woke.reason as? InstaBoxError)?.problem
                if (problem?.needsOwner == true) machineRefused = problem
                wakeHeldUntil = System.currentTimeMillis() + WAKE_HOLD_MS
                wantWake = false
                throw woke.reason
            }
        }
    }

    /**
     * The edge wakes a home for a credentialed request; the account service wakes the account's own Cloud from its control
     * plane, whichever route the phone can reach. A Cloud the account owns is asked both ways, so a route that cannot reach
     * the edge (only the relay, a dead tunnel) still wakes it; either one alone is enough.
     */
    private suspend fun wakeEverywhere(connector: Connector, extra: List<Route>, owned: Boolean) {
        val paused = (connector.lastPower as? Power.Waking)?.providerPaused == true
        val viaAccount = owned && account?.wake(paused) == true
        try {
            connector.wake(extra)
        } catch (e: CancellationException) {
            if (!viaAccount || e !is kotlinx.coroutines.TimeoutCancellationException) throw e
        } catch (e: Exception) {
            if (!viaAccount || e.power != null) throw e
        }
    }

    private suspend fun asleep() {
        client?.transport?.close()
        client = null
        _state.update { it.copy(link = Link.Asleep) }
        retryNow.receive()
    }

    private suspend fun limited(waitMs: Long) {
        _state.update { it.copy(link = Link.Limited(System.currentTimeMillis() + waitMs)) }
        select<Unit> {
            retryNow.onReceive { }
            onTimeout(waitMs) { }
        }
    }

    private suspend fun gone(): Nothing {
        _state.update { it.copy(link = Link.Gone) }
        throw Stopped()
    }

    private fun describe(e: Throwable): String = when (e) {
        is InstaBoxError -> if (e.problem.needsOwner) "${e.problem.says}. Check InstaBox wake in Settings, Workspaces." else e.problem.says
        is HttpError -> "The workspace answered ${e.status}"
        is java.net.UnknownHostException, is java.net.ConnectException -> "Can't reach ${saved.shown}"
        is java.net.SocketTimeoutException, is kotlinx.coroutines.TimeoutCancellationException -> "${saved.shown} isn't answering"
        else -> e.message?.takeIf { it.length < 80 } ?: "Connection lost"
    }

    private suspend fun offline(reason: String, attempt: Int) {
        client?.transport?.close()
        client = null
        if (poweredOff) {
            poweredOff = false
            return
        }
        val wait = Connector.backoff(attempt)
        log.add("Offline: $reason. Next try in ${wait / 1_000} s")
        _state.update { it.copy(link = Link.Offline(reason, System.currentTimeMillis() + wait)) }
        select<Unit> {
            retryNow.onReceive { }
            onTimeout(wait) { }
        }
    }

    private fun resetLiveFromSnapshot(bots: List<Bot>, rooms: List<Room>) {
        _turnUpdates.value = buildMap {
            rooms.filter { it.working }.forEach { put(it.threadId, TurnUpdate("Working")) }
            bots.filterNot { it.hidden }.forEach { bot ->
                bot.tasks.filterNot { it.hidden }.forEach {
                    if (it.activity == "waiting-on-you") put(it.threadId, TurnUpdate("Needs you"))
                    else if (it.busy || it.activity == "working") put(it.threadId, TurnUpdate("Working"))
                }
            }
        }
        clearing.values.forEach { it.cancel() }
        clearing.clear()
        val threads = buildMap<String, List<Message>> {
            bots.forEach { b -> b.messages?.let { put(b.threadId, it) } }
            rooms.forEach { r -> r.messages?.let { put(r.threadId, it) } }
        }
        streamGuard.onSnapshot(threads)
        _streaming.value = emptyMap()
        _liveArtifacts.value = emptyMap()
    }

    private fun adopt(connected: Connected) = traced("theme.adopt") { adoptNow(connected) }

    private fun adoptNow(connected: Connected) {
        client?.transport?.close()
        client = connected.client
        cursor = connected.snapshot.cursor
        route = connected.route
        poweredOff = false
        val previous = _state.value.bots.associateBy { it.id }
        val previousRooms = _state.value.rooms.associateBy { it.id }
        val nextBots = connected.snapshot.bots.map { bot -> keepTranscript(bot, previous[bot.id]) }
        val nextRooms = connected.snapshot.rooms.map { room -> keepRoomTranscript(room, previousRooms[room.id]) }
        heard = true
        _state.update {
            it.copy(
                link = Link.Syncing,
                loaded = true,
                bots = nextBots,
                rooms = nextRooms,
                sections = connected.snapshot.sections,
                steerQueue = connected.snapshot.queued,
                control = connected.snapshot.control,
                working = emptySet(),
            ).withQueued()
        }
        resetLiveFromSnapshot(nextBots, nextRooms)
    }

    /** A fresh snapshot knows nothing of messages still waiting to go: show them again at the end of their threads. */
    private fun WorkspaceState.withQueued(): WorkspaceState = queued.fold(this) { s, item ->
        val messages = s.bots.firstOrNull { it.threadId == item.threadId }?.messages
            ?: s.rooms.firstOrNull { it.threadId == item.threadId }?.messages
        if (messages?.any { it.sendId == item.sendId && !it.id.startsWith(LOCAL) } == true) {
            return@fold s.copy(failedSends = s.failedSends - item.sendId)
        }
        val next = s.withMessage(item.threadId, local(item))
        if (item.failed) next.copy(failedSends = next.failedSends + item.sendId) else next
    }

    /** Applies a parsed `bot` frame; [parsed] was built against [seen], and is built again if the bot changed since. */
    private fun applyBot(frame: Frame.BotChanged, id: String, seen: Bot?, parsed: Bot) = _state.update { s ->
        val previous = s.bots.firstOrNull { it.id == id }
        val next = (if (previous === seen) parsed else Bot.from(frame.bot, previous)) ?: return@update s
        val fixed = when {
            previous != null && previous.threadId != next.threadId && frame.bot["messages"] == null -> next.copy(messages = null, hasMore = false)
            previous != null && previous.threadId == next.threadId -> keepTranscript(next, previous)
            else -> next
        }
        val updated = s.copy(bots = if (previous == null) s.bots + fixed else s.bots.map { if (it.id == id) fixed else it })
        if (frame.bot["messages"] != null) updated.withQueued() else updated
    }

    private fun keepTranscript(bot: Bot, previous: Bot?, heldAtStartIds: Set<String>? = null): Bot {
        if (previous == null || previous.threadId != bot.threadId) return bot
        val reconciled = reconcileTranscript(previous.messages, previous.hasMore, bot.messages, bot.hasMore, heldAtStartIds)
        return bot.copy(messages = reconciled.messages, hasMore = reconciled.hasMore)
    }

    private fun keepRoomTranscript(room: Room, previous: Room?, heldAtStartIds: Set<String>? = null): Room {
        if (previous == null || previous.threadId != room.threadId) return room
        val reconciled = reconcileTranscript(previous.messages, previous.hasMore, room.messages, room.hasMore, heldAtStartIds)
        return room.copy(messages = reconciled.messages, hasMore = reconciled.hasMore)
    }

    private suspend fun listenUntilRestart(client: WorkspaceClient) {
        while (restart.tryReceive().isSuccess) Unit
        coroutineScope {
            val listening = async { listen(client) }
            select<Unit> {
                listening.onAwait { }
                restart.onReceive {
                    listening.cancel()
                    throw java.io.IOException("The network changed")
                }
            }
        }
    }

    private suspend fun listen(client: WorkspaceClient) {
        client.events(cursor).collect { (id, frame) ->
            if (id != null) cursor = id
            apply(frame, client)
        }
        throw java.io.IOException("The event stream ended")
    }

    private suspend fun apply(frame: Frame, client: WorkspaceClient) {
        when (frame) {
            is Frame.Hello -> {
                if (!frame.resumed && frame.cursor != null) cursor = frame.cursor
                if (!frame.resumed && _state.value.loaded) {
                    val snapshot = client.snapshot()
                    val previous = _state.value.bots.associateBy { it.id }
                    val previousRooms = _state.value.rooms.associateBy { it.id }
                    val nextBots = snapshot.bots.map { b -> keepTranscript(b, previous[b.id]) }
                    val nextRooms = snapshot.rooms.map { r -> keepRoomTranscript(r, previousRooms[r.id]) }
                    _state.update { it.copy(bots = nextBots, rooms = nextRooms, sections = snapshot.sections, steerQueue = snapshot.queued, control = snapshot.control, working = emptySet()).withQueued() }
                    resetLiveFromSnapshot(nextBots, nextRooms)
                }
                _state.update { it.copy(link = Link.Online(route)) }
                scope.launch { flush() }
            }
            // A bot with its messages parses in ~2 ms the first time on a desktop JVM (ChatOpenCostTest), far more on a
            // phone that hasn't compiled the app yet, and these arrive right after launch: parse off the main thread.
            // Frames still apply in order (each waits for the one before); a bot changed meanwhile parses again here.
            is Frame.BotChanged -> {
                val id = frame.bot.str("id") ?: return
                val seen = _state.value.bots.firstOrNull { it.id == id }
                val parsed = withContext(Dispatchers.Default) { Bot.from(frame.bot, seen) } ?: return
                applyBot(frame, id, seen, parsed)
                for (task in parsed.tasks) {
                    val previous = _turnUpdates.value[task.threadId]?.status
                    when {
                        parsed.hidden || task.hidden -> _turnUpdates.update { it - task.threadId }
                        task.activity == "waiting-on-you" -> progress(task.threadId, "Needs you")
                        task.busy && previous in listOf(null, "Needs you", "Done", "Stopped") -> progress(task.threadId, "Working")
                        !task.busy && previous != null && previous != "Stopped" -> progress(task.threadId, "Done")
                    }
                }
            }

            is Frame.BotDeleted -> _state.update { s -> s.copy(bots = s.bots.filterNot { it.id == frame.botId }) }
            is Frame.Order -> _state.update { s ->
                val rank = frame.botIds.withIndex().associate { it.value to it.index }
                s.copy(bots = s.bots.sortedBy { rank[it.id] ?: Int.MAX_VALUE })
            }
            is Frame.RoomChanged -> {
                val id = frame.room.str("id") ?: return
                val seen = _state.value.rooms.firstOrNull { it.id == id }
                val parsed = withContext(Dispatchers.Default) { Room.from(frame.room, seen) }
                _state.update { s ->
                    val previous = s.rooms.firstOrNull { it.id == id }
                    val next = (if (previous === seen) parsed else Room.from(frame.room, previous)) ?: return@update s
                    val fixed = when {
                        previous != null && previous.threadId != next.threadId && frame.room["messages"] == null -> next.copy(messages = null, hasMore = false)
                        previous != null && previous.threadId == next.threadId -> keepRoomTranscript(next, previous)
                        else -> next
                    }
                    val updated = s.copy(rooms = if (previous == null) s.rooms + fixed else s.rooms.map { if (it.id == id) fixed else it })
                    if (frame.room["messages"] != null) updated.withQueued() else updated
                }
                val room = _state.value.rooms.find { it.id == id } ?: return
                if (seen != null && seen.threadId != room.threadId) _turnUpdates.update { it - seen.threadId }
                if (room.working && (seen?.working != true || seen.threadId != room.threadId)) progress(room.threadId, "Working")
                if (!room.working && seen?.working == true && _turnUpdates.value[room.threadId]?.status != "Stopped") {
                    progress(room.threadId, "Done")
                }
            }
            is Frame.RoomDeleted -> _state.update { s -> s.copy(rooms = s.rooms.filterNot { it.id == frame.roomId }) }
            is Frame.Sections -> _state.update { it.copy(sections = frame.sections) }
            is Frame.MessageAdded -> {
                _state.update { s -> s.withMessage(frame.threadId, frame.message, patch = frame.patch) }
                if (frame.patch) {
                    val qKey = "${frame.threadId}\u0000${frame.message.id}"
                    if (qKey in _quotedMessages.value) _quotedMessages.update { it + (qKey to frame.message) }
                }
                if (!frame.patch && frame.message.artifact != null) {
                    _liveArtifacts.update { it - frame.threadId }
                }
                val cleared = streamGuard.onMessageAdded(frame.threadId, frame.message, frame.patch)
                if (cleared || (!frame.patch && !frame.message.isUser && frame.message.kind != "activity")) {
                    clearing.remove(frame.threadId)?.cancel()
                    _streaming.value = streamGuard.liveSnapshot()
                }
            }
            is Frame.Runtime -> runtime(frame)
            is Frame.NotificationsRead -> _notificationsRead.tryEmit(frame.threadId to frame.ids)
            is Frame.Notify -> {
                val n = frame.notification
                n.str("threadId")?.let { thread ->
                    if (n.str("kind") in setOf("approval", "question", "sign-in", "secret", "ask"))
                        progress(thread, "Needs you")
                }
                val botId = n.str("botId")
                val roomId = n.str("groupId")
                val bot = botId?.let { id -> _state.value.bots.firstOrNull { it.id == id } }
                _notices.tryEmit(Notice(
                    lineId = n.str("id"),
                    title = n.str("title") ?: saved.shown,
                    body = n.str("body") ?: n.str("text").orEmpty(),
                    botId = botId,
                    roomId = roomId,
                    threadId = n.str("threadId"),
                    kind = n.str("kind"),
                    botColor = bot?.tint,
                    botBody = bot?.body,
                    avatarUrl = n.str("avatarUrl") ?: bot?.avatarUrl,
                    botName = n.str("botName") ?: bot?.name,
                    roomName = roomId?.let { id -> _state.value.rooms.firstOrNull { it.id == id }?.name },
                ))
            }
            is Frame.PowerOff -> poweredOff = true
            is Frame.Queued -> _state.update { it.copy(steerQueue = frame.queues) }
            is Frame.ComputerControl -> _state.update { it.copy(control = it.control + (frame.botId to frame.state)) }
            is Frame.Other -> Unit
        }
    }

    private fun runtime(frame: Frame.Runtime) {
        val thread = frame.threadId.ifEmpty { return }
        when (frame.type) {
            "session.model-variants" -> {
                val inst = frame.instanceId ?: return
                val model = frame.model ?: return
                val variants = frame.variants()
                _modelVariants.update { it + (thread to SessionModelVariants(inst, model, variants)) }
            }
            "turn.started" -> {
                if (!streamGuard.onTurnStarted(thread, frame.turnId)) return
                progress(thread, "Working", newTurn = true)
                clearing.remove(thread)?.cancel()
                _streaming.value = streamGuard.liveSnapshot()
                _liveArtifacts.update { it - thread }
                _thinking.update { it - thread }
                _state.update { it.copy(working = it.working + thread) }
            }
            "item.started" -> if (thread in _state.value.working) {
                progress(thread, if (frame.event.str("itemType") == "reasoning") "Thinking" else "Using a tool")
            }
            "turn.progress" -> {
                val draft = frame.artifactDraft
                val counts = frame.event.obj("progress") ?: frame.event
                val percent = turnPercent(counts.int("completed"), counts.int("total"))
                val detail = listOfNotNull(draft?.title ?: frame.label?.takeIf { frame.toolName == "set_status" },
                    draft?.lines?.let { "$it lines" }).joinToString(" · ").take(100).ifBlank { null }
                if (thread in _state.value.working) progress(thread, when (frame.activity) {
                    "write" -> "Writing a file"
                    "edit" -> "Editing a file"
                    "read" -> "Reading a file"
                    "command" -> "Running a command"
                    "web" -> "Searching the web"
                    "fetch" -> "Reading a page"
                    "search" -> "Searching files"
                    "tool" -> if (frame.toolName == "set_status") "Working" else "Using a tool"
                    else -> "Working"
                }, detail, percent)
                if (draft != null && thread in _state.value.working) {
                    _liveArtifacts.update { it + (thread to draft) }
                }
            }
            "content.delta" -> if (frame.streamKind == "reasoning_text") {
                val delta = frame.delta ?: return
                if (thread !in _state.value.working) return
                progress(thread, "Thinking")
                _thinking.update { it + (thread to ((it[thread] ?: "") + delta).takeLast(8_000)) }
            } else if (frame.streamKind == null || frame.streamKind == "assistant_text") {
                val delta = frame.delta ?: return
                val working = thread in _state.value.working
                if (!streamGuard.onContentDelta(thread, frame.turnId, frame.messageId, delta, isWorking = working)) return
                if (working) progress(thread, "Writing")
                // Coalesce token bursts (~24ms frame-aligned cadence). Read the current buffers so a landed reply cannot reappear.
                if (publishStream?.isActive != true) publishStream = scope.launch {
                    delay(24)
                    _streaming.value = streamGuard.liveSnapshot()
                }
            }
            "turn.completed", "turn.failed", "turn.interrupted", "turn.aborted" -> {
                progress(thread, if (frame.type == "turn.completed") "Done" else "Stopped")
                streamGuard.onTurnEnded(thread, frame.turnId)
                _liveArtifacts.update { it - thread }
                _state.update { it.copy(working = it.working - thread) }
                clearing.remove(thread)?.cancel()
                clearing[thread] = scope.launch {
                    delay(1_500)
                    streamGuard.clearLive(thread)
                    _streaming.value = streamGuard.liveSnapshot()
                    _thinking.update { it - thread }
                }
            }
        }
    }

    private fun WorkspaceState.withMessage(thread: String, message: Message, patch: Boolean = false): WorkspaceState {
        val failed = message.sendId?.let { failedSends - it } ?: failedSends
        return copy(
            bots = bots.map { if (it.threadId == thread) it.copy(messages = mergeTranscriptMessage(it.messages, message, patch)) else it },
            rooms = rooms.map { if (it.threadId == thread) it.copy(messages = mergeTranscriptMessage(it.messages, message, patch)) else it },
            failedSends = failed,
        )
    }

    private fun need(): WorkspaceClient = client ?: throw IllegalStateException("${saved.shown} isn't connected")

    private fun report(e: Throwable) {
        if (e is CancellationException) throw e
        val text = when (e) {
            is HttpError -> (e.answer as? JsonObject)?.str("error") ?: "The workspace refused (${e.status})"
            else -> e.message ?: "Something went wrong"
        }
        _errors.tryEmit(text)
    }

    /**
     * Sends [text] to [botId]'s current conversation as the person, and waits for the bot's turn to end: its reply as
     * text (a card it is waiting on is described), for a voice call to speak. Throws when the send is refused or the
     * bot takes longer than [timeoutMs].
     */
    suspend fun askAndWait(botId: String, text: String, timeoutMs: Long = 180_000): String {
        val start = _state.value.bots.firstOrNull { it.id == botId } ?: throw IllegalStateException("That bot is gone")
        val threadId = start.threadId
        if (isOpenBot || start.messages == null) loadThread(botId, threadId)
        val sendId = UUID.randomUUID().toString()
        send(botId, null, threadId, text, sendId = sendId)
        val settled = kotlinx.coroutines.withTimeout(timeoutMs) {
            _state.first { s ->
                if (sendId in s.failedSends) throw IllegalStateException("${start.name} didn't get that: the send was refused")
                val bot = s.bots.firstOrNull { it.id == botId } ?: return@first false
                val messages = bot.messages ?: return@first false
                val at = messages.indexOfLast { it.sendId == sendId && !it.id.startsWith(LOCAL) }
                at >= 0 && threadId !in s.working && (!bot.busy || bot.waitingOnYou) &&
                    (bot.waitingOnYou || messages.drop(at + 1).any { !it.isUser && !it.hidden && it.text.isNotBlank() })
            }
        }
        val bot = settled.bots.first { it.id == botId }
        val messages = bot.messages.orEmpty()
        val at = messages.indexOfLast { it.sendId == sendId }
        val reply = messages.drop(at + 1).filter { !it.isUser && !it.hidden && it.text.isNotBlank() }.joinToString("\n\n") { it.text }
        return when {
            bot.waitingOnYou && reply.isBlank() -> "${bot.name} needs the person to answer something in the chat before it can go on."
            bot.waitingOnYou -> "$reply\n\n(${bot.name} is waiting for the person to answer in the chat.)"
            else -> reply
        }.take(6_000)
    }

    private var viewedThread: String? = null
    internal suspend fun editors() = integrations.value?.editors()
        ?: throw io.github.ichiro786.openbotnative.data.openbot.RpcFailure.Unsupported()
    private var mobileReport: Job? = null

    private fun reportPresence(away: Boolean) {
        val linked = client ?: return
        mobileReport?.cancel()
        mobileReport = scope.launch { runCatching { linked.mobilePresence(away, viewedThread) } }
    }

    // During navigation the outgoing chat and the incoming call can own the same subscription.
    private val viewers = mutableMapOf<String, Int>()
    fun viewChat(threadId: String): () -> Unit {
        viewers[threadId] = (viewers[threadId] ?: 0) + 1
        present(threadId)
        return {
            val remaining = viewers.getValue(threadId) - 1
            if (remaining > 0) viewers[threadId] = remaining else {
                viewers.remove(threadId)
                if (viewedThread == threadId) present()
            }
        }
    }

    fun away() = reportPresence(true)
    fun resumePresence() {
        reportPresence(false)
        present(viewedThread)
    }

    private val presenceGate = bot.openbot.nativeapp.protocol.PresenceGate()

    /**
     * Tells the workspace the person is here (app in front, [threadId] open), throttled by [presenceGate]. Best effort:
     * an older workspace without the route, or a dropped link, is not worth an error on screen.
     */
    fun present(threadId: String? = null) {
        mobile?.present(threadId)
        if (viewedThread != threadId) {
            viewedThread = threadId
            if (foreground()) reportPresence(false)
        }
        val linked = client ?: return
        if (!presenceGate.due(threadId, System.currentTimeMillis())) return
        scope.launch {
            runCatching {
                linked.presence(java.util.TimeZone.getDefault().id, java.util.Locale.getDefault().toLanguageTag(), threadId)
            }
        }
    }

    fun act(block: suspend (WorkspaceClient) -> Unit) = actThen({}, block)

    fun actThen(done: (Boolean) -> Unit, block: suspend (WorkspaceClient) -> Unit) {
        if (isOpenBot) {
            _errors.tryEmit("This action is unavailable on OpenBot.")
            done(false)
            return
        }
        scope.launch {
            var accepted = false
            try {
                block(need())
                accepted = true
            } catch (e: Exception) { report(e) }
            finally { done(accepted) }
        }
    }

    private fun local(item: Outgoing) = Message(
        id = "$LOCAL${item.sendId}", role = "user", kind = "text", at = item.at, text = item.text,
        parentId = null, sendId = item.sendId, from = null, tool = null, card = null, attachments = item.attachments,
        raw = buildJsonObject {
            put("pending", true)
            item.replyToId?.let { put("replyToId", it) }
            if (item.mentions.isNotEmpty()) put("mentions", JsonArray(item.mentions.map(::JsonPrimitive)))
            if (item.refs.isNotEmpty()) put("refs", JsonArray(item.refs.map { ref ->
                buildJsonObject {
                    put("kind", ref.kind)
                    ref.threadId?.let { put("threadId", it) }
                    ref.id?.let { put("id", it) }
                    ref.botId?.let { put("botId", it) }
                    ref.path?.let { put("path", it) }
                    put("label", ref.label)
                }
            }))
        },
    )

    /**
     * Shows the message at once and queues it; it goes as soon as the workspace is live, waking a sleeping Cloud for it,
     * and goes once however many times the connection drops on the way.
     */
    internal suspend fun uploadAttachment(name: String, mime: String, bytes: ByteArray, progress: (Float) -> Unit) =
        if (isOpenBot) checkNotNull(mobile).upload(name, mime, bot.openbot.nativeapp.data.openbot.UploadSource(bytes), progress) else need().upload(name, mime, bytes)

    /** A file too large to hold in memory. Only OpenBot hosts take these. */
    internal suspend fun uploadAttachment(name: String, mime: String, file: java.io.File, progress: (Float) -> Unit) =
        checkNotNull(mobile).upload(name, mime, bot.openbot.nativeapp.data.openbot.UploadSource(file), progress)

    internal fun discardAttachment(id: String) { mobile?.discardAttachment(id) }

    fun send(
        botId: String?,
        roomId: String?,
        threadId: String,
        text: String,
        replyToId: String? = null,
        sendId: String = UUID.randomUUID().toString(),
        mentions: List<String> = emptyList(),
        refs: List<bot.openbot.nativeapp.protocol.MessageRef> = emptyList(),
        followUp: String? = null,
        attachments: List<bot.openbot.nativeapp.protocol.Attachment> = emptyList(),
    ) {
        val item = Outgoing(botId, roomId, threadId, text, replyToId, sendId, System.currentTimeMillis(), mentions, refs, followUp, attachments = attachments)
        if (isOpenBot) {
            mobile?.send(item,local(item))
            return
        }
        _state.update { it.withMessage(threadId, local(item)).copy(failedSends = it.failedSends - sendId) }
        scope.launch {
            persist {
                if (items.any { it.sendId == sendId && it.failed }) remove(sendId)
                add(item)
            }
            when (_state.value.link) {
                is Link.Online -> flush()
                Link.Asleep, is Link.Limited, is Link.Offline -> wake()
                else -> Unit
            }
        }
    }

    private suspend fun persist(change: Outbox.() -> Unit) = writing.withLock {
        queue(change)
        try { store?.saveOutbox(outbox) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { _errors.tryEmit("Couldn’t save the outgoing queue. Keep the app open until delivery.") }
    }

    private suspend fun flush() {
        val done = sending.withLock {
            val client = client ?: return
            // Snapshot only persisted sends. Never hold the disk lock while waiting for the network.
            val batch = writing.withLock { Outbox(queued.filterNot { it.failed }) }
            batch.flush(
                send = {
                    val receipt = client.send(it.botId, it.roomId, it.threadId, it.text, it.replyToId, mentions = it.mentions, refs = it.refs, sendId = it.sendId, followUp = it.followUp)
                    val room = it.roomId
                    val queuedId = receipt.str("queueId")
                    if (room != null && receipt.bool("queued") == true && queuedId != null &&
                        it.mentions.isEmpty() && it.followUp != "queue"
                    ) {
                        try {
                            client.steerRoomQueued(room, it.threadId, queuedId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Delivery succeeded. Retrying the send would duplicate it.
                            _errors.tryEmit("Couldn’t steer this message into the current reply. It was queued for the next turn.")
                        }
                    }
                },
                report = { result ->
                    persist {
                        remove(result.item.sendId)
                        if (result is Flushed.Refused) add(result.item.copy(failed = true))
                    }
                    if (result is Flushed.Refused) {
                        _state.update { it.copy(failedSends = it.failedSends + result.item.sendId) }
                        report(result.reason)
                    }
                },
            )
        }
        if (!done && _state.value.link is Link.Online) scope.launch {
            delay(5_000)
            if (_state.value.link is Link.Online) flush()
        }
    }

    fun discardFailed(threadId: String, sendId: String) {
        mobile?.let { return it.discard(sendId) }
        scope.launch { persist { remove(sendId) } }
        _state.update { s ->
            fun drop(list: List<Message>?) = list?.filterNot { it.sendId == sendId && it.id.startsWith(LOCAL) }
            s.copy(
                bots = s.bots.map { if (it.threadId == threadId) it.copy(messages = drop(it.messages)) else it },
                rooms = s.rooms.map { if (it.threadId == threadId) it.copy(messages = drop(it.messages)) else it },
                failedSends = s.failedSends - sendId,
            )
        }
    }

    internal suspend fun fullApproval(bot: String, message: Message) = checkNotNull(mobile).fullApproval(bot, message)

    internal fun answerReviewed(bot: String, message: Message, option: CardReply.Choose,
        reviewed: kotlinx.serialization.json.JsonObject, done: (Boolean) -> Unit) {
        mobile?.answer(bot, message, option, done, reviewed) ?: done(false)
    }

    fun answer(botId: String?, threadId: String, message: Message, reply: CardReply, done: (Boolean) -> Unit) {
        mobile?.let { return it.answer(botId,message,reply,done) }
        actThen(done) { it.answerCard(botId, threadId, message, reply) }
    }

    fun interrupt(botId: String?, roomId: String?, threadId: String) {
        mobile?.let { return it.interrupt(botId,roomId) }
        act { it.interrupt(botId,roomId,threadId) }
    }

    fun loadThread(botId: String, threadId: String) = if (isOpenBot) present(threadId) else act { client ->
        val heldIds = _state.value.bots.firstOrNull { it.id == botId && it.threadId == threadId }
            ?.messages?.mapTo(HashSet()) { it.id } ?: emptySet()
        val bot = client.switchTask(botId, threadId) ?: return@act
        bot.messages?.let { msgs ->
            streamGuard.onThreadLoaded(bot.threadId, msgs, isWorking = bot.busy || bot.threadId in _state.value.working)
            _streaming.value = streamGuard.liveSnapshot()
        }
        _state.update { s -> s.copy(bots = s.bots.map { if (it.id == botId) keepTranscript(bot, it, heldIds) else it }).withQueued() }
    }

    fun loadRoom(roomId: String, threadId: String) = if (isOpenBot) present(threadId) else act { client ->
        val heldIds = _state.value.rooms.firstOrNull { it.id == roomId && it.threadId == threadId }
            ?.messages?.mapTo(HashSet()) { it.id } ?: emptySet()
        val page = client.older(threadId, null)
        streamGuard.onThreadLoaded(threadId, page.messages, isWorking = threadId in _state.value.working)
        _streaming.value = streamGuard.liveSnapshot()
        _state.update { s ->
            val updated = s.rooms.map { r ->
                if (r.id != roomId || r.threadId != threadId) r
                else {
                    val reconciled = reconcileTranscript(r.messages, r.hasMore, page.messages, page.hasMore, heldIds)
                    r.copy(messages = reconciled.messages, hasMore = reconciled.hasMore)
                }
            }
            val exhausted = updated.firstOrNull { it.id == roomId && it.threadId == threadId }?.let { !it.hasMore } == true
            s.copy(
                rooms = updated,
                noOlder = if (exhausted) s.noOlder + threadId else s.noOlder - threadId,
            ).withQueued()
        }
    }

    /** Fetches the target of a reply when it sits before the loaded page, caching misses so scroll stays quiet. */
    fun requestQuotedMessage(threadId: String, messageId: String) {
        val linked = client ?: return
        val key = "$threadId\u0000$messageId"
        if (key in _quotedMessages.value || !quotedRequested.add(key)) return
        scope.launch {
            try {
                val msg = linked.messageAround(threadId, messageId)
                if (msg != null) _quotedMessages.update { it + (key to msg) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpError) {
                if (e.status != 404) quotedRequested.remove(key)
            } catch (_: Exception) {
                quotedRequested.remove(key)
            }
        }
    }

    /** Branches into a fresh conversation with [botId]; answers its thread, or null when the workspace refused. */
    suspend fun branch(botId: String): String? {
        val client = client ?: return null
        val bot = runCatching { client.newTask(botId) }.getOrNull() ?: return null
        _state.update { s -> s.copy(bots = s.bots.map { if (it.id == botId) bot else it }) }
        return bot.threadId
    }

    /** Gives the bot its computer back after the person helped (sign-in, 2FA, a check). */
    fun handBackComputer(botId: String) = act { client -> client.handBackComputer(botId) }

    fun newTask(botId: String) = act { client ->
        val bot = client.newTask(botId) ?: return@act
        _state.update { s -> s.copy(bots = s.bots.map { if (it.id == botId) bot else it }) }
    }

    fun loadOlder(threadId: String) {
        mobile?.let { return it.older(threadId) }
        val s = _state.value
        if (threadId in s.olderLoading || threadId in s.noOlder) return
        val list = s.bots.firstOrNull { it.threadId == threadId }?.messages ?: s.rooms.firstOrNull { it.threadId == threadId }?.messages ?: return
        val before = list.firstOrNull { !it.id.startsWith(LOCAL) }?.id ?: return
        _state.update { it.copy(olderLoading = it.olderLoading + threadId) }
        scope.launch {
            try {
                val page = need().older(threadId, before)
                _state.update { st ->
                    fun prepend(current: List<Message>?) = current?.let { c -> page.messages.filter { m -> c.none { it.id == m.id } } + c }
                    st.copy(
                        bots = st.bots.map { if (it.threadId == threadId) it.copy(messages = prepend(it.messages), hasMore = page.hasMore) else it },
                        rooms = st.rooms.map { if (it.threadId == threadId) it.copy(messages = prepend(it.messages), hasMore = page.hasMore) else it },
                        noOlder = if (page.hasMore) st.noOlder else st.noOlder + threadId,
                    )
                }
            } catch (e: Exception) {
                report(e)
            } finally {
                _state.update { it.copy(olderLoading = it.olderLoading - threadId) }
            }
        }
    }

    suspend fun createBot(name: String, color: String?, body: String?): Bot? {
        val bot = need().createBot(name, color, body) ?: return null
        _state.update { s -> if (s.bots.any { it.id == bot.id }) s else s.copy(bots = s.bots + bot) }
        return bot
    }

    /** Adds newly created ready bots or imported team bots/rooms immediately into workspace state. */
    fun adoptImported(bots: List<Bot>, rooms: List<Room> = emptyList()) {
        if (bots.isEmpty() && rooms.isEmpty()) return
        _state.update { s ->
            val nextBots = s.bots.toMutableList()
            bots.forEach { b -> if (nextBots.none { it.id == b.id }) nextBots += b }
            val nextRooms = s.rooms.toMutableList()
            rooms.forEach { r -> if (nextRooms.none { it.id == r.id }) nextRooms += r }
            s.copy(bots = nextBots, rooms = nextRooms)
        }
    }

    /** Shows [botIds] in this order at once and saves it for every client; a refusal puts the old order back. */
    fun reorder(botIds: List<String>) {
        if (isOpenBot) return // Home already persists the local layout.
        val before = _state.value.bots
        val order = reordered(before.map { it.id }, botIds)
        if (order == before.map { it.id }) return
        val byId = before.associateBy { it.id }
        _state.update { s -> s.copy(bots = order.mapNotNull { byId[it] } + s.bots.filter { it.id !in byId }) }
        scope.launch {
            try { need().orderBots(botIds) } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { s -> s.copy(bots = before.mapNotNull { b -> s.bots.firstOrNull { it.id == b.id } } + s.bots.filter { b -> before.none { it.id == b.id } }) }
                report(e)
            }
        }
    }

    /**
     * Pull to refresh: reads the workspace's bots, rooms and folders again and keeps the transcripts already here. When
     * it isn't reachable, tries to connect now instead of waiting for the next backoff. Returns false when nothing was read.
     */
    suspend fun refresh(): Boolean {
        if (isOpenBot) return mobile?.refresh() == true
        val c = client
        if (c == null || _state.value.link !is Link.Online) { retry(); return false }
        return try {
            val heldState = _state.value
            val heldBotIds = heldState.bots.associate { it.id to it.messages?.mapTo(HashSet()) { m -> m.id }.orEmpty() }
            val heldRoomIds = heldState.rooms.associate { it.id to it.messages?.mapTo(HashSet()) { m -> m.id }.orEmpty() }
            val snapshot = c.snapshot()
            _state.update { s ->
                val previous = s.bots.associateBy { it.id }
                val previousRooms = s.rooms.associateBy { it.id }
                val nextBots = snapshot.bots.map { b -> keepTranscript(b, previous[b.id], heldBotIds[b.id]) }
                val nextRooms = snapshot.rooms.map { r -> keepRoomTranscript(r, previousRooms[r.id], heldRoomIds[r.id]) }
                s.copy(bots = nextBots, rooms = nextRooms, sections = snapshot.sections, steerQueue = snapshot.queued, control = snapshot.control).withQueued()
            }
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            report(e)
            false
        }
    }

    /**
     * Puts [botIds] in [folder] (null: in no folder) at once and tells the workspace (`POST /api/sidebar-sections`), which
     * answers with the bots it moved; a refusal puts every bot back where it was.
     */
    fun moveToFolder(botIds: List<String>, folder: String?) {
        if (botIds.isEmpty()) return
        if (isOpenBot) return team {
            pins.withLock { mobile?.applySidebar(moveAgents(botIds, folder)) }
        }
        val before = _state.value.bots.filter { it.id in botIds }.associate { it.id to it.section }
        val target = folder?.trim()?.takeIf { it.isNotEmpty() }
        _state.update { s ->
            s.copy(
                bots = s.bots.map { if (it.id in botIds) it.copy(section = target) else it },
                sections = if (target != null && target !in s.sections) s.sections + target else s.sections,
            )
        }
        scope.launch {
            try {
                val sections = need().moveBotsToSection(target.orEmpty(), botIds)
                if (sections.isNotEmpty()) _state.update { it.copy(sections = sections) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { s -> s.copy(bots = s.bots.map { b -> if (b.id in before) b.copy(section = before[b.id]) else b }) }
                report(e)
            }
        }
    }

    suspend fun createRoom(name: String, memberIds: List<String>, responder: Responder): Room? {
        val room = need().createRoom(name, memberIds, responder) ?: return null
        _state.update { s -> if (s.rooms.any { it.id == room.id }) s else s.copy(rooms = s.rooms + room) }
        return room
    }

    fun patchRoom(roomId: String, name: String? = null, memberIds: List<String>? = null, responder: Responder? = null,
        done: (Boolean, Boolean) -> Unit = { _, _ -> },
    ) {
        var queuedChange = false
        actThen({ accepted -> done(accepted, queuedChange) }) { client ->
            val room = client.patchRoom(roomId, name, memberIds, responder) {
                queuedChange = true
                _errors.tryEmit("Room changes will apply after this turn")
            } ?: error("Room change was not confirmed")
            _state.update { s -> s.copy(rooms = s.rooms.map { if (it.id == roomId) Room.from(room.raw, it) ?: it else it }) }
        }
    }

    private val pins = Mutex()

    internal suspend fun editFolder(name: String, replacement: String?) {
        if (!isOpenBot) {
            if (replacement == null) need().deleteSection(name) else need().renameSection(name, replacement)
            return
        }
        val session = integrations.value ?: throw RpcFailure.Unsupported()
        pins.withLock { mobile?.applySidebar(session.editSidebarFolder(name, replacement)) }
    }

    private fun team(block: suspend IntegrationSession.() -> Unit) {
        val session = integrations.value
        if (session == null) {
            _errors.tryEmit("Wait for OpenBot to reconnect and try again.")
            return
        }
        scope.launch {
            try { session.block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (integrations.value === session) _errors.tryEmit(integrationError(e)) }
        }
    }

    internal fun pinChat(kind: String, id: String, pinned: Boolean) = team {
        pins.withLock { setPinned(kind, id, pinned) }
    }

    fun markRead(botId: String?, roomId: String?, thread: String, message: String? = null, sequence: Long? = null) {
        if (!isOpenBot) return act { it.markRead(botId, roomId, thread) }
        if (botId != null) team { mark(botId, false, message) }
        else if (roomId != null && (message == null || sequence != null)) team { markChannelRead(roomId, sequence) }
    }

    internal fun answerOpenBotPrompt(bot: String, message: Message, input: Map<String, List<String>>, done: (Boolean) -> Unit) {
        mobile?.answerPrompt(bot, message, input, done) ?: done(false)
    }

    internal fun saveVaultItem(bot: String, message: Message, kind: String, values: Map<String, String>, done: (Boolean) -> Unit) {
        val session = integrations.value
        val form = io.github.ichiro786.openbotnative.data.openbot.VaultForm.entries
            .singleOrNull { it.name.lowercase() == kind }
        if (session == null || form == null || session.offline ||
            state.value.bots.singleOrNull { it.id == bot }?.messages?.singleOrNull { it.id == message.id }?.raw != message.raw)
            return done(false)
        scope.launch {
            val ok = try {
                session.savePrivateItem(form, values)
                true
            } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            done(ok)
        }
    }

    internal fun skipVaultRequest(bot: String, message: Message, done: (Boolean) -> Unit) {
        mobile?.answerPrompt(bot, message, emptyMap(), done, skipVault = true) ?: done(false)
    }

    internal fun setAgentHidden(botId: String, hidden: Boolean) { mobile?.setArchived(botId, hidden) }

    internal fun markUnreadFrom(botId: String, message: String) = team { unreadFrom(botId, message) }

    internal fun pinMessage(botId: String, message: String, pinned: Boolean) = team {
        setMessagePin(botId, message, pinned)
    }

    internal fun removeMessage(botId: String?, roomId: String?, message: String) = team {
        deleteMessage(botId, roomId, message)
    }

    fun patchBot(botId: String, patch: JsonObject) {
        if (isOpenBot) {
            patch.bool("pinned")?.let { return pinChat("agent", botId, it) }
            patch.bool("unread")?.let { return team { mark(botId, it) } }
        }
        act { client ->
            val bot = client.patchBot(botId, patch) ?: return@act
            _state.update { s -> s.copy(bots = s.bots.map { if (it.id == botId) Bot.from(bot.raw, it) ?: it else it }) }
        }
    }

    private fun mapThread(thread: String, change: (List<Message>) -> List<Message>) = _state.update { s ->
        s.copy(
            bots = s.bots.map { if (it.threadId == thread && it.messages != null) it.copy(messages = change(it.messages!!)) else it },
            rooms = s.rooms.map { if (it.threadId == thread && it.messages != null) it.copy(messages = change(it.messages!!)) else it },
        )
    }

    /** Shows the person's reaction at once; the workspace's `message.patch` then settles it, and a refusal puts it back. */
    fun react(threadId: String, message: Message, emoji: String) {
        val on = emoji !in message.mine
        fun toggled(m: Message): Message {
            val kept = m.raw.arr("reactions")?.filterNot { (it as? JsonObject)?.let { r -> r.str("by") == "user" && r.str("emoji") == emoji } == true }.orEmpty()
            val next = if (on) kept + buildJsonObject { put("emoji", emoji); put("by", "user"); put("at", System.currentTimeMillis()) } else kept
            return Message.from(JsonObject(m.raw + ("reactions" to JsonArray(next)))) ?: m
        }
        mapThread(threadId) { list -> list.map { if (it.id == message.id) toggled(it) else it } }
        if (isOpenBot) {
            if (!threadId.startsWith("AGENT:")) {
                mapThread(threadId) { list -> list.map { if (it.id == message.id) message else it } }
                return
            }
            val agentId = threadId.substringAfter(':')
            val peer = integrations.value
            if (peer == null || peer.offline) {
                mapThread(threadId) { list -> list.map { if (it.id == message.id) message else it } }
                _errors.tryEmit("Reconnect to react to messages.")
                return
            }
            scope.launch {
                try { peer.react(agentId, message.id, emoji.takeIf { on }) } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    mapThread(threadId) { list -> list.map { if (it.id == message.id) message else it } }
                    report(e)
                }
            }
            return
        }
        scope.launch {
            try { need().react(threadId, message.id, emoji, on) } catch (e: Exception) {
                mapThread(threadId) { list -> list.map { if (it.id == message.id) message else it } }
                report(e)
            }
        }
    }

    // Serialize optimistic mutations so a second refusal cannot restore another refused edit.
    private val messageChanges = Mutex()

    fun pin(botId: String?, roomId: String?, threadId: String, messageId: String?) = act { client ->
        messageChanges.withLock {
            val field = "pinnedMessageId"
            val next = JsonPrimitive(messageId.orEmpty())
            val snapshot = _state.value
            val previous = if (roomId != null) snapshot.rooms.find { it.id == roomId }?.raw?.get(field)
                else snapshot.bots.find { it.id == botId && it.threadId == threadId }?.raw?.get(field)
            fun applyPin(rollback: Boolean) {
                fun change(raw: JsonObject): JsonObject = when {
                    !rollback -> JsonObject(raw + (field to next))
                    raw[field] != next -> raw
                    previous == null -> JsonObject(raw - field)
                    else -> JsonObject(raw + (field to previous))
                }
                _state.update { s ->
                    s.copy(
                        bots = s.bots.map { if (roomId == null && it.id == botId && it.threadId == threadId) it.copy(raw = change(it.raw)) else it },
                        rooms = s.rooms.map { if (it.id == roomId) it.copy(raw = change(it.raw)) else it },
                    )
                }
            }
            applyPin(false)
            try { client.pinMessage(botId, roomId, threadId, messageId) }
            catch (e: Exception) { applyPin(true); throw e }
        }
    }

    fun truncate(botId: String, threadId: String, message: Message) = act { client ->
        messageChanges.withLock {
            val messages = _state.value.bots.find { it.id == botId && it.threadId == threadId }?.messages ?: return@withLock
            val at = messages.indexOfFirst { it.id == message.id }
            if (at < 0) return@withLock
            val removed = messages.drop(at)
            val anchor = messages.getOrNull(at - 1)?.id
            mapThread(threadId) { if (it === messages) it.take(at) else it }
            try { client.truncate(botId, threadId, message.id) }
            catch (e: Exception) {
                mapThread(threadId) { current ->
                    val ids = current.mapTo(hashSetOf()) { it.id }
                    val insert = current.indexOfLast { it.id == anchor } + 1
                    current.take(insert) + removed.filterNot { it.id in ids } + current.drop(insert)
                }
                throw e
            }
        }
    }

    /** Asks for the bot's last reply again: the person's last message, resent unchanged as an edit (src/components/ChatView.tsx). */
    fun regenerate(botId: String, threadId: String, lastUser: Message) = act { it.edit(botId, threadId, lastUser.id, lastUser.text) }

    /** Re-queues a failed optimistic send while preserving its original `replyToId`, `mentions`, `refs`, and `sendId`. */
    fun retryFailed(botId: String?, roomId: String?, threadId: String, message: Message) {
        val sendId = message.sendId ?: UUID.randomUUID().toString()
        val prior = queued.firstOrNull { it.sendId == sendId }
        val replyToId = prior?.replyToId ?: message.replyToId
        val mentions = prior?.mentions?.takeIf { it.isNotEmpty() } ?: message.mentions
        val refs = prior?.refs?.takeIf { it.isNotEmpty() } ?: message.refs
        send(botId, roomId, threadId, message.text, replyToId = replyToId, sendId = sendId, mentions = mentions, refs = refs, followUp = prior?.followUp, attachments = if (isOpenBot) message.attachments else emptyList())
    }

    suspend fun deleteBot(botId: String) {
        if (isOpenBot) {
            val peer = integrations.value ?: throw RpcFailure.Unsupported()
            peer.editors().deleteAgent(botId)
            if (integrations.value === peer) mobile?.removedBot(botId)
            return
        }
        need().deleteBot(botId)
        _state.update { s -> s.copy(bots = s.bots.filterNot { it.id == botId }) }
    }

    suspend fun duplicateBot(source: Bot): Bot? {
        val copy = need().duplicateBot(source) ?: return null
        _state.update { s -> if (s.bots.any { it.id == copy.id }) s else s.copy(bots = s.bots + copy) }
        return copy
    }

    suspend fun setChiefOfStaff(botId: String, on: Boolean) {
        val updated = need().setChiefOfStaff(botId, on) ?: return
        _state.update { s ->
            s.copy(bots = s.bots.map { b ->
                when {
                    b.id == botId -> Bot.from(updated.raw, b) ?: updated
                    on && b.chiefOfStaff -> Bot.from(JsonObject(b.raw + ("chiefOfStaff" to JsonPrimitive(false))), b) ?: b
                    else -> b
                }
            })
        }
    }

    suspend fun deleteAllConversations(botId: String, threadIds: List<String>) {
        val updated = need().deleteAllTasks(botId, threadIds) ?: return
        _state.update { s -> s.copy(bots = s.bots.map { if (it.id == botId) Bot.from(updated.raw, it) ?: updated else it }) }
    }

    fun answerSignIn(botId: String, messageId: String, threadId: String, outcome: String) =
        act { it.answerSignInCard(botId, messageId, threadId, outcome) }

    suspend fun saveSecret(
        botId: String,
        messageId: String,
        threadId: String,
        requestKey: String,
        value: String,
        remember: Boolean,
        username: String? = null,
        address: String? = null,
    ) {
        val client = need()
        val key = client.prepareSecretCard(botId, messageId, threadId)
            ?: throw IllegalStateException("The workspace did not return a sealing key")
        suspend fun sendSealed(sealKey: CardSealKey) {
            val sealed = CardSeal.sealCardSecret(value, sealKey, botId, threadId, messageId, requestKey, remember)
            client.pinIdentity(checkNotNull(sealKey.identity))
            client.saveSecretCard(botId, messageId, threadId, sealed, remember, username = username, address = address)
        }
        try {
            sendSealed(key)
        } catch (e: HttpError) {
            if (e.status != 409) throw e
            val fresh = (e.answer as? JsonObject)?.obj("sealKey")?.let(CardSealKey::from)
            if (fresh != null && fresh.keyId != key.keyId) sendSealed(fresh) else throw e
        }
    }

    fun dismissSecret(botId: String, messageId: String, threadId: String) =
        act { it.dismissSecretCard(botId, messageId, threadId) }

    fun resumeSecret(botId: String, messageId: String, threadId: String) =
        act { it.resumeSecretCard(botId, messageId, threadId) }

    suspend fun authorizeConnector(botId: String, messageId: String, threadId: String, alias: String? = null): String? =
        need().authorizeConnectorCard(botId, messageId, threadId, alias)

    fun resumeConnector(botId: String, messageId: String, threadId: String) =
        act { it.resumeConnectorCard(botId, messageId, threadId) }

    fun dismissConnector(botId: String, messageId: String, threadId: String) =
        act { it.dismissConnectorCard(botId, messageId, threadId) }

    /** Takes a waiting message back; it drops from the queue as soon as the server says so. */
    fun cancelQueued(botId: String, threadId: String, queueId: String) {
        if (isOpenBot) {
            mobile?.queueAction(botId, threadId, queueId, steer = false)
            return
        }
        _state.update { s -> s.copy(steerQueue = s.steerQueue.mapValues { (_, l) -> l.filterNot { it.queueId == queueId } }.filterValues { it.isNotEmpty() }) }
        act { it.cancelQueued(botId, threadId, queueId) }
    }

    /** Steers the waiting messages into the running turn now, without stopping it. */
    fun steerQueued(botId: String, threadId: String, queueId: String) {
        if (isOpenBot) mobile?.queueAction(botId, threadId, queueId, steer = true)
        else act { it.steerQueued(botId, threadId, queueId) }
    }

    fun sendWidgetAction(botId: String, threadId: String, messageId: String, ref: String, rev: Int, values: JsonObject? = null) =
        act { it.sendWidgetAction(botId, threadId, messageId, ref, rev, values) }

    companion object {
        const val LOCAL = "local-"
        const val WAKE_HOLD_MS = 5 * 60_000L
    }
}

internal fun turnPercent(completed: Int?, total: Int?): Int? {
    if (total == null || total <= 0 || completed == null || completed !in 0..total) return null
    return (completed * 100L / total).toInt()
}
