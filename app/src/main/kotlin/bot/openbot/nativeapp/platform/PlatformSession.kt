package bot.openbot.nativeapp.platform

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import bot.openbot.nativeapp.R
import bot.openbot.nativeapp.data.Vault
import io.github.ichiro786.openbotnative.data.openbot.*
import io.github.ichiro786.openbotnative.protocol.openbot.SyncNames
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update

private const val REFRESH = 9205

internal fun Context.scheduleRefresh(enabled: Boolean) {
    val jobs = getSystemService(JobScheduler::class.java)
    if (!enabled) jobs.cancel(REFRESH)
    else if (jobs.getPendingJob(REFRESH) == null) {
        jobs.schedule(JobInfo.Builder(REFRESH, ComponentName(this, RefreshJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setRequiresBatteryNotLow(true)
            .setPeriodic(30 * 60_000L).build())
    }
}

internal data class PanelState(val scope: String, val view: Projection?, val calendar: Boolean = false, val recentRuns: List<Tile> = emptyList())
internal val panels = MutableStateFlow<PanelState?>(null)

/** Owned by one joined workspace. Only the selected workspace publishes panels. A reconnect invalidates both registration and calendar work. */
internal class PlatformSession(private val context: Context, private val session: StoredSession,
                               private val scope: CoroutineScope, private val live: LiveConnection,
                               private val stops: TurnStops) {
    val id = session.id
    private var tasks: Job? = null
    private var removing = false
    private var turns = TurnUpdates()
    private var calendar: RoutineWindow? = null
    private var current: Projection? = null
    private val selected = MutableStateFlow(false)
    private val shown = mutableSetOf<String>()
    private val alerts = UnreadAlerts(context.widgets().getLong("alerted:$id", 0))

    fun select(value: Boolean) {
        selected.value = value
        if (value) {
            panels.value = PanelState(id, null)
            current?.let { render(it) } ?: context.publishWidgets(id, null, false)
        } else if (panels.value?.scope == id) panels.value = null
    }

    init {
        context.scheduleRefresh(true)
        disconnect()
    }

    fun publish(view: Projection) {
        if (removing) return
        if (tasks == null) {
            val rpc = live.rpc ?: return
            tasks = scope.launch {
                supervisorScope {
                    launch { followRules(rpc) }
                    if (live.sync.canPush) launch { DevicePush.register(context, session, rpc, Registration(), selected) }
                    if (live.sync.canCalendar) launch {
                        while (isActive) {
                            val rows = runCatching { withContext(Dispatchers.Default) { rpc.calendar(includeHistory = true) } }.getOrNull()
                            ensureActive()
                            calendar = rows
                            current?.let { render(it) }
                            delay(30 * 60_000L)
                        }
                    }
                }
            }
        }
        current = view
        render(view)
        alert(view)
    }

    /** New answers while another app is in front. A server that pushes to this phone does it itself. */
    private fun alert(view: Projection) {
        val before = alerts.seen
        val fresh = alerts.next(view.unread, view.turns.keys, DevicePush.away.value)
        if (alerts.seen != before) context.widgets().edit().putLong("alerted:$id", alerts.seen).apply()
        val unread = view.unread.mapTo(HashSet()) { it.thread }
        // An answer read elsewhere leaves this phone's shade too.
        for (thread in shown - unread) context.clearNotice(id, thread)
        shown.retainAll(unread)
        if (DevicePush.registered(id)) return
        for (row in fresh) {
            context.notice(id, row.thread, row.name, row.text)
            shown += row.thread
        }
    }

    /** The account's notification rules on this server, kept so that alerts follow them with no link up. */
    private suspend fun followRules(rpc: OpenBotRpc) {
        if (NOTIFICATION_RULES !in live.sync.offeredFeatures) return DevicePush.keepRules(context, id, null)
        val changes = live.hub.session.value?.noticeRevision ?: return
        changes.collectLatest {
            try {
                val value = rpc.http(Route("POST", "/v1/notification-rules"), emptyBody, capabilities).obj()
                DevicePush.keepRules(context, id, value)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* The rules read last time stay in use. */ }
        }
    }

    private fun render(view: Projection, only: String? = null) {
        val all = view.rows(Panel.RECENT).associateBy { it.thread }
        val rows = calendar?.upcoming.orEmpty().filter { it.thread in all }.sortedBy { it.time }
        val next = view.copy(lists = view.lists + (Panel.ROUTINES to rows))
        val state = PanelState(id, next, calendar != null, calendar?.recent.orEmpty().filter { it.thread in all }.take(10))
        if (selected.value && panels.value != state) {
            panels.value = state
            context.publishWidgets(id, next, state.calendar)
        }
        for (thread in if (only == null) turns.threads + view.turns.keys else setOf(only)) {
            val turn = turns.update(thread, stops.notice(thread, view.turns[thread]), SystemClock.elapsedRealtime()) ?: continue
            val label = when (turn) {
                Turn.NEEDS -> R.string.platform_needs
                Turn.WORKING -> R.string.platform_working
                Turn.DONE -> R.string.platform_done
            }
            context.notice(id, thread, all[thread]?.name ?: context.getString(R.string.app_name), context.getString(label), turn)
        }
    }

    suspend fun unregister() {
        removing = true
        tasks?.cancelAndJoin()
        if (live.sync.canPush && DevicePush.configured) {
            withTimeoutOrNull(2500) { runCatching { live.rpc?.push(session, null, true, "") } }
        }
    }

    /** Re-evaluate only the tapped turn, including a rejected stop. */
    fun refreshTurn(thread: String) {
        current?.let { render(it, thread) }
    }

    fun disconnect() {
        tasks?.cancel()
        tasks = null
        DevicePush.status.update { it - id }
        calendar = null
        current = null
        turns = TurnUpdates()
        context.clearNotices(id, turnsOnly = true)
        if (selected.value) {
            panels.value = PanelState(id, null)
            context.publishWidgets(id, null, false)
        }
    }

    fun close() {
        disconnect()
        if (panels.value?.scope == id) panels.value = null
    }
}

class RefreshJob : JobService() {
    private var task: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        task = CoroutineScope(Dispatchers.Main).launch {
            try {
                withTimeoutOrNull(55_000) { refresh() }
            } catch (_: Exception) {
                // No credentials or remote error strings in logs. Retry on the next scheduled interval.
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }

    private suspend fun refresh() = coroutineScope {
        val vault = Vault(applicationContext)
        val saved = vault.read()
        val id = saved.active ?: return@coroutineScope
        if (!refreshAllowed(id, saved.sessions.keys, panels.value != null)) return@coroutineScope
        val encoded = saved.sessions.getValue(id)
        val record = withContext(Dispatchers.Default) { restoreSession(id, encoded) }
        val live = LiveConnection(record)
        val ready = CompletableDeferred<ServerState>()
        val peer = launch {
            live.run(applicationContext) { state ->
                if (!state.needsResync && state.lastBarrier != null) ready.complete(state)
            }
        }
        try {
            val state = ready.await()
            if (panels.value != null) return@coroutineScope
            val rpc = checkNotNull(live.rpc)
            val calendar = if (live.sync.canCalendar) runCatching { rpc.calendar() }.getOrNull() else null
            val projection = withContext(Dispatchers.Default) { state.projection(state.home(), calendar?.upcoming.orEmpty()) }
            val latest = vault.read()
            if (latest.active == id && latest.sessions[id] == encoded && panels.value == null) {
                publishWidgets(id, projection.takeIf { SyncNames.AGENTS in state.collections }, calendar != null)
            }
        } finally {
            peer.cancel()
        }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return false
    }
}
