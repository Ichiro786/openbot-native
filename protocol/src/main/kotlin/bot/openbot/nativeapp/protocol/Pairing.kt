package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

enum class PairFailure { Expired, Unknown, StoreQr, Used, SignIn, Limited, Unreachable, Mismatch, Refused, Invalid, Unsupported, NewerApp }

class PairException(val failure: PairFailure, cause: Throwable? = null) : Exception(failure.name, cause)

/** What a phone keeps of a place it paired with; the session token and relay keys are kept apart, in the secret store. */
@Serializable
data class Place(
    val id: String,
    val environmentId: String,
    val label: String,
    val kind: String,
    val transport: String,
    val origin: String? = null,
    val relayBase: String? = null,
    val relayChannel: String? = null,
    val agentPub: String? = null,
    val via: List<Route> = emptyList(),
    val deviceId: String? = null,
    val admin: Boolean = false,
    val addedAt: Long,
    val lastRoute: String? = null,
)

data class Paired(val place: Place, val token: String, val relay: RelaySecrets?) {
    override fun toString() = "Paired(redacted)"
}

data class DeviceInfo(val name: String, val app: String, val install: String)

/** src/mobile/connection/pair.ts, for a native client: a companion on plain http is reachable, so direct routes go first. */
object Pairing {
    const val LINK_DEADLINE_MS = 30_000L

    fun failureOf(status: Int, answer: JsonObject?): PairFailure {
        val said = "${answer?.str("code").orEmpty()} ${answer?.str("error").orEmpty()}"
        return when {
            status == 410 || (status == 400 || status == 401) && said.contains("expired", true) -> PairFailure.Expired
            status == 403 && said.contains("sign_in_instead") -> PairFailure.SignIn
            status == 409 -> PairFailure.Used
            status == 429 -> PairFailure.Limited
            status == 401 || status == 403 -> PairFailure.Refused
            status >= 500 -> PairFailure.Unreachable
            else -> PairFailure.Invalid
        }
    }

    fun order(routes: List<Route>, last: String? = null): List<Route> {
        val direct = routes.filterIsInstance<Route.Local>()
        val rest = routes.filter { it !is Route.Local }
        val ordered = if (routes.any { it is Route.Relay }) direct + rest else routes
        val known = last?.let { key -> ordered.firstOrNull { routeKey(it) == key } } ?: return ordered
        return listOf(known) + ordered.filter { it != known }
    }

    fun routeKey(route: Route): String = when (route) {
        is Route.Relay -> "relay"
        is Route.Https -> route.url
        is Route.Local -> route.url
    }

    fun headStart(route: Route): Long = when (route) {
        is Route.Local -> 300
        is Route.Https -> 1_000
        is Route.Relay -> 3_000
    }

    fun timeout(route: Route, routes: List<Route>): Long {
        val relayed = routes.any { it is Route.Relay }
        return when {
            route is Route.Https && relayed -> 5_000
            route is Route.Local && relayed -> 2_500
            else -> 15_000
        }
    }

    /** A typed code is looked up on the link service by a hash of it and unsealed with a key derived from it, so the
     * service never learns the code or the grant. */
    suspend fun resolveTypedCode(code: String, relayBase: String = DEFAULT_MOBILE_RELAY): LinkPayload = withContext(Dispatchers.IO) {
        val normalized = code.replace(Regex("[-\\s]"), "").uppercase()
        if (!Regex("^[A-Z0-9]{12}$").matches(normalized)) throw PairException(PairFailure.Invalid)
        val id = Links.lookupId(normalized)
        val request = Request.Builder().url("${relayBase.trimEnd('/')}/v1/lookups/$id").get().build()
        val response = try {
            Http.base.newCall(request).apply { timeout().timeout(15, java.util.concurrent.TimeUnit.SECONDS) }.await()
        } catch (e: IOException) { throw PairException(PairFailure.Unreachable, e) }
        response.use {
            if (it.code == 404) throw PairException(PairFailure.Unknown)
            val text = it.body.string()
            val answer = runCatching { WireJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
            if (!it.isSuccessful) throw PairException(failureOf(it.code, answer))
            val sealed = answer?.str("sealed") ?: throw PairException(PairFailure.Invalid)
            val payload = Links.openLookup(normalized, sealed) ?: throw PairException(PairFailure.Invalid)
            if (payload.grant.issuedAt == null && payload.grant.expiresAt < System.currentTimeMillis()) throw PairException(PairFailure.Expired)
            payload
        }
    }

    private sealed interface Outcome {
        data class Ok(val paired: Paired) : Outcome
        data class Failed(val failure: PairFailure) : Outcome
        data class Final(val failure: PairFailure) : Outcome
    }

    /** Redeems the grant over its routes, raced with head starts; every route redeems the same attempt, which the
     * workspace answers with one device. */
    suspend fun redeem(payload: LinkPayload, attemptId: String, device: DeviceInfo, keys: RelaySecrets?, now: Long = System.currentTimeMillis()): Paired {
        val routes = order(payload.via)
        if (routes.isEmpty()) throw PairException(PairFailure.Invalid)
        val body = buildJsonObject {
            put("secret", payload.grant.secret)
            put("attemptId", attemptId)
            put("device", buildJsonObject { put("name", device.name); put("platform", "android"); put("app", device.app); put("install", device.install) })
            if (keys != null) put("relay", buildJsonObject { put("pub", keys.pub); put("verifier", Codec.sha256hex(keys.token)) })
        }.toString().toByteArray()

        suspend fun attempt(route: Route): Outcome {
            if (route is Route.Relay && keys == null) return Outcome.Failed(PairFailure.Unsupported)
            val headers = mapOf("Content-Type" to "application/json")
            val transport: Transport = when (route) {
                is Route.Relay -> RelayChannel(route.base, route.channel, route.token, Codec.unbase64(route.key))
                is Route.Https -> DirectTransport(route.url, null, "https", route.spki?.let(Http::pinned) ?: Http.base)
                is Route.Local -> DirectTransport(route.url, null, "companion")
            }
            var status: Int
            var answer: JsonObject?
            try {
                transport.use {
                    suspend fun ask(): Pair<Int, JsonObject?> = withTimeout(if (route is Route.Relay) 12_000 else timeout(route, routes)) {
                        transport.call("POST", "/api/mobile/redeem", headers, body).use { r -> r.status to (r.json() as? JsonObject) }
                    }
                    val first = ask()
                    status = first.first; answer = first.second
                    if (route is Route.Relay && status in 200..299 && answer?.obj("relay") == null) {
                        val again = runCatching { ask() }.getOrNull()
                        if (again != null && again.first in 200..299 && again.second?.obj("relay") != null) { status = again.first; answer = again.second }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                return Outcome.Failed(PairFailure.Unreachable)
            } catch (e: IOException) {
                return Outcome.Failed(PairFailure.Unreachable)
            }
            if (status !in 200..299) {
                val failure = failureOf(status, answer)
                return if (status >= 500) Outcome.Failed(failure) else Outcome.Final(failure)
            }
            val paired = answer ?: return Outcome.Final(PairFailure.Invalid)
            val token = paired.str("token")?.takeIf { it.isNotEmpty() } ?: return Outcome.Final(PairFailure.Invalid)
            val deviceId = paired.obj("device")?.str("id") ?: return Outcome.Final(PairFailure.Invalid)
            val workspace = paired.obj("workspace") ?: return Outcome.Final(PairFailure.Invalid)
            val name = workspace.str("name") ?: return Outcome.Final(PairFailure.Invalid)
            val scopes = paired.arr("scopes")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: return Outcome.Final(PairFailure.Invalid)
            val env = workspace.str("environmentId")
            if (payload.workspace.environmentId != null && env != null && payload.workspace.environmentId != env) return Outcome.Final(PairFailure.Mismatch)
            val relay = paired.obj("relay")
            val relayBase = relay?.str("base") ?: (route as? Route.Relay)?.base
            val relayChannel = relay?.str("channel") ?: (route as? Route.Relay)?.channel
            val origin = when (route) { is Route.Https -> route.url; is Route.Local -> route.url; is Route.Relay -> null }
            val place = Place(
                id = attemptId,
                environmentId = env ?: origin ?: relayChannel.orEmpty(),
                label = name,
                kind = workspace.str("kind") ?: payload.workspace.kind,
                transport = when (route) { is Route.Https -> "https"; is Route.Local -> "companion"; is Route.Relay -> "relay" },
                origin = origin,
                relayBase = relayBase,
                relayChannel = relayChannel,
                agentPub = relay?.str("agentPub"),
                via = payload.via,
                deviceId = deviceId,
                admin = "admin" in scopes,
                addedAt = now,
                lastRoute = routeKey(route),
            )
            return Outcome.Ok(Paired(place, token, keys))
        }

        return withTimeout(LINK_DEADLINE_MS) { race(routes) { attempt(it) } }
    }

    private suspend fun race(routes: List<Route>, attempt: suspend (Route) -> Outcome): Paired = coroutineScope {
        val outcomes = arrayOfNulls<Outcome>(routes.size)
        val results = Channel<Pair<Int, Outcome>>(Channel.UNLIMITED)
        val jobs = mutableListOf<Job>()
        fun start(index: Int) {
            jobs += launch {
                val outcome = try { attempt(routes[index]) } catch (e: CancellationException) { throw e } catch (e: Exception) { Outcome.Failed(PairFailure.Unreachable) }
                results.send(index to outcome)
            }
        }
        start(0)
        var next = 1
        var pending = 1
        while (pending > 0) {
            val got = if (next < routes.size) withTimeoutOrNull(headStart(routes[next - 1])) { results.receive() } else results.receive()
            if (got == null) { start(next++); pending++; continue }
            pending--
            val (index, outcome) = got
            outcomes[index] = outcome
            if (outcome is Outcome.Ok) { jobs.forEach { it.cancel() }; return@coroutineScope outcome.paired }
            if (outcome is Outcome.Final) { jobs.forEach { it.cancel() }; throw PairException(outcome.failure) }
            if (pending == 0 && next < routes.size) { start(next++); pending++ }
        }
        val failures = outcomes.filterIsInstance<Outcome.Failed>().map { it.failure }
        throw PairException(failures.firstOrNull { it != PairFailure.Unreachable } ?: PairFailure.Unreachable)
    }

    /** `POST /api/pair` for a server's own QR or a typed `host CODE`: the code is redeemed at that origin over https. */
    suspend fun redeemCode(origin: String, code: String, attemptId: String, deviceName: String, now: Long = System.currentTimeMillis()): Paired = withContext(Dispatchers.IO) {
        if (Links.serverOrigin(origin) != origin) throw PairException(PairFailure.Invalid)
        val json = "application/json".toMediaType()
        suspend fun post(path: String, body: JsonObject, token: String? = null): Pair<Int, JsonObject?> {
            val builder = Request.Builder().url(origin + path)
            if (token != null) builder.header("Authorization", "Bearer $token").get() else builder.post(body.toString().toRequestBody(json))
            val call = Http.base.newCall(builder.build()).apply { timeout().timeout(LINK_DEADLINE_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }
            return try {
                call.await().use { r -> r.code to runCatching { WireJson.parseToJsonElement(r.body.string()) as? JsonObject }.getOrNull() }
            } catch (e: IOException) { throw PairException(PairFailure.Unreachable, e) }
        }
        val (status, paired) = post("/api/pair", buildJsonObject { put("code", code); put("deviceName", deviceName); put("pairRequestId", attemptId) })
        if (status != 200 && status != 201) throw PairException(failureOf(status, paired))
        val token = paired?.str("token")?.takeIf { it.isNotEmpty() } ?: throw PairException(PairFailure.Invalid)
        val (sessionStatus, session) = post("/api/auth/session", JsonObject(emptyMap()), token)
        if (sessionStatus !in 200..299) throw PairException(failureOf(sessionStatus, session))
        val scopes = session?.arr("scopes")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val place = Place(
            id = attemptId,
            environmentId = session?.str("environmentId") ?: origin,
            label = paired.str("serverName") ?: java.net.URI(origin).host,
            kind = "server",
            transport = "https",
            origin = origin,
            via = listOf(Route.Https(origin)),
            deviceId = session?.str("id") ?: paired.obj("device")?.str("id"),
            admin = "admin" in scopes,
            addedAt = now,
            lastRoute = origin,
        )
        Paired(place, token, null)
    }
}
