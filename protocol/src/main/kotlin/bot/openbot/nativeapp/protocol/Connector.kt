package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

data class Connected(val client: WorkspaceClient, val snapshot: Snapshot, val route: String)

/** Opens a paired place over the first of its routes that answers, the one that worked last tried first. */
class Connector(
    private val place: Place, private val token: String, private val relay: RelaySecrets?,
    private val pinIdentity: suspend (String) -> Unit = {},
) {
    companion object {
        val BACKOFF_MS = longArrayOf(1_000, 5_000, 15_000, 60_000, 180_000, 600_000, 1_800_000)
        fun backoff(attempt: Int): Long = BACKOFF_MS[attempt.coerceIn(0, BACKOFF_MS.size - 1)]
    }

    fun candidates(extra: List<Route> = emptyList()): List<Route> {
        val all = (place.via + extra).distinctBy { Pairing.routeKey(it) }.filter { it !is Route.Relay }.toMutableList<Route>()
        if (place.origin != null && all.none { Pairing.routeKey(it) == place.origin }) {
            all += if (place.transport == "companion") Route.Local(place.origin, "lan", 0) else Route.Https(place.origin)
        }
        val ordered = all.sortedBy { if (it is Route.Local) 0 else 1 }.toMutableList()
        if (place.relayBase != null && place.relayChannel != null && place.agentPub != null && relay != null) {
            ordered += Route.Relay(place.relayBase, place.relayChannel, relay.token, "")
        }
        return Pairing.order(ordered, place.lastRoute)
    }

    fun transport(route: Route): Transport = when (route) {
        is Route.Https -> DirectTransport(route.url, token, "https", route.spki?.let(Http::pinned) ?: Http.base)
        is Route.Local -> DirectTransport(route.url, token, "companion")
        is Route.Relay -> {
            val keys = relay ?: error("no relay keys")
            val key = Codec.deviceChannelKey(keys.priv, place.agentPub ?: error("no agent key"), route.channel)
            RelayChannel(route.base, route.channel, keys.token, key, bearer = token)
        }
    }

    /** The route whose last refusal carried the edge's power word: the public edge, the one address that can wake the home. */
    @Volatile var edge: Route? = null
        private set

    /** The power word of the last connection's refusal, or null when the last one opened or nothing carried one. */
    @Volatile var lastPower: Power? = null
        private set

    /**
     * Where a wake can land, best first. Only the public edge starts a paused machine: a LAN address, the relay or the
     * home's own tunnel reach nothing while it sleeps, so a wake is never sent there.
     */
    fun wakeRoutes(extra: List<Route> = emptyList()): List<Route> {
        val https = candidates(extra).filterIsInstance<Route.Https>()
        val origin = place.origin?.takeIf { place.transport != "companion" }?.let { o -> https.firstOrNull { it.url == o } ?: Route.Https(o) }
        return (listOfNotNull(edge, origin) + https).distinctBy { Pairing.routeKey(it) }
    }

    /** Asks the edge to wake the home; a refusal that carries the edge's word ends it, any other failure tries the next address. */
    suspend fun wake(extra: List<Route> = emptyList(), intent: String = "click") {
        var last: Throwable = java.io.IOException("no address can wake this workspace")
        for (route in wakeRoutes(extra)) {
            val transport = transport(route)
            try {
                WorkspaceClient(transport).wake(intent)
                return
            } catch (e: CancellationException) {
                if (e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                last = e
            } catch (e: HttpError) {
                if (e.power != null || e.status == 401) throw e
                last = e
            } catch (e: Exception) {
                last = e
            } finally {
                transport.close()
            }
        }
        throw last
    }

    /** Throws [HttpError] 401 when the workspace no longer knows this phone, so the caller can say so instead of retrying. */
    suspend fun connect(extra: List<Route> = emptyList(), messages: Int = 40): Connected {
        var last: Throwable? = null
        var powered: HttpError? = null
        var unauthorized: HttpError? = null
        val routes = candidates(extra)
        val results = Channel<Pair<Route, Result<Connected>>>(routes.size)
        val opened = java.util.concurrent.ConcurrentLinkedQueue<Transport>()
        var winner: Connected? = null
        try {
            val connected = coroutineScope {
                val jobs = routes.map { route ->
                    launch {
                        val result = try {
                            val transport = transport(route).also { opened.add(it) }
                            val client = WorkspaceClient(transport, pinIdentity)
                            val timeout = if (route is Route.Relay) 25_000L else Pairing.timeout(route, routes).coerceAtLeast(6_000)
                            val snapshot = withTimeout(timeout) { client.snapshot(messages) }
                            Result.success(Connected(client, snapshot, Pairing.routeKey(route)))
                        } catch (e: Exception) {
                            if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                            Result.failure(e)
                        }
                        results.send(route to result)
                    }
                }
                repeat(routes.size) {
                    val (route, result) = results.receive()
                    result.getOrNull()?.let { success ->
                        jobs.forEach { it.cancel() }
                        return@coroutineScope success
                    }
                    val error = result.exceptionOrNull()
                    if (error is HttpError) {
                        if (error.status == 401) unauthorized = error
                        if (error.power != null) {
                            powered = error
                            if (route is Route.Https) edge = route
                        }
                    }
                    last = error
                }
                null
            }
            if (connected != null) {
                lastPower = null
                winner = connected
                return connected
            }
        } finally {
            opened.filterNot { it === winner?.client?.transport }.forEach { it.close() }
        }
        lastPower = powered?.power
        throw unauthorized ?: powered ?: last ?: java.io.IOException("no route")
    }
}
