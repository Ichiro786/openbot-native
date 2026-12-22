package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.jce.ECNamedCurveTable
import java.math.BigInteger

// --- 1. Sealed Fields (HPKE P-256 / HKDF-SHA256 / AES-256-GCM matching server/sealed-fields.ts) ---

object SealedFields {
    private const val SEALED_VALUE_INFO = "dusk bot sealed value v1"
    private const val SEALED_VALUE_LABEL = "openmausbot-sealed-value-v1"
    private val curveSpec = ECNamedCurveTable.getParameterSpec("secp256r1")
    private val domain = ECDomainParameters(curveSpec.curve, curveSpec.g, curveSpec.n, curveSpec.h)

    /** Exact JSON array AAD matching `sealedValueAAD(keyId, purpose, target)` in `shared/saved-secrets.ts`. */
    fun aad(keyId: String, purpose: String, target: List<String> = emptyList()): ByteArray =
        buildJsonArray {
            add(JsonPrimitive(SEALED_VALUE_LABEL))
            add(JsonPrimitive(keyId))
            add(JsonPrimitive(purpose))
            add(buildJsonArray { target.forEach { add(JsonPrimitive(it)) } })
        }.toString().toByteArray()

    /** Seals a map of field values for `server/sealed-fields.ts` `unsealFields`. */
    fun sealValues(
        values: Map<String, String>,
        key: CardSealKey,
        purpose: String,
        target: List<String> = emptyList(),
    ): SealedCardSecret {
        CardSeal.verifySealKey(key)
        val payload = buildJsonObject {
            put("values", buildJsonObject { values.forEach { (k, v) -> put(k, v) } })
        }.toString().toByteArray()
        return try {
            require(payload.size <= 4096) { "Sealed fields exceed the workspace limit." }
            val x = BigInteger(1, Codec.unbase64(key.x))
            val y = BigInteger(1, Codec.unbase64(key.y))
            val point = curveSpec.curve.createPoint(x, y)
            val pubParams = ECPublicKeyParameters(point, domain)
            val hpke = HPKE(HPKE.mode_base, HPKE.kem_P256_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM256)
            val sender = hpke.setupBaseS(pubParams, SEALED_VALUE_INFO.toByteArray())
            val ciphertext = sender.seal(aad(key.keyId, purpose, target), payload)
            SealedCardSecret(
                keyId = key.keyId,
                encapsulatedKey = Codec.base64url(sender.encapsulation),
                ciphertext = Codec.base64url(ciphertext),
            )
        } finally {
            payload.fill(0)
        }
    }
}

/** Fetches the server's ephemeral HPKE public key (`GET /api/seal-key`). */
suspend fun WorkspaceClient.sealKey(): CardSealKey? =
    (request("GET", "/api/seal-key") as? JsonObject)?.obj("sealKey")?.let(CardSealKey::from)

private suspend fun WorkspaceClient.postSealed(
    path: String, purpose: String, values: Map<String, String>, provider: String? = null,
    fields: Map<String, String> = emptyMap(), timeoutMs: Long = 20_000,
): JsonObject {
    val key = sealKey() ?: error("The workspace did not return a sealing key.")
    suspend fun postWith(k: CardSealKey): JsonObject {
        val sealed = SealedFields.sealValues(values, k, purpose, listOfNotNull(provider))
        pinIdentity(checkNotNull(k.identity))
        return request("POST", path, buildJsonObject {
            if (provider != null) put("provider", provider)
            if (fields.isNotEmpty()) put("fields", JsonObject(fields.mapValues { JsonPrimitive(it.value) }))
            put("sealed", sealed.toJson())
        }, timeoutMs = timeoutMs) as? JsonObject ?: error("Missing workspace response")
    }
    return try {
        postWith(key)
    } catch (e: HttpError) {
        if (e.status != 409) throw e
        val fresh = (e.answer as? JsonObject)?.obj("sealKey")?.let(CardSealKey::from)
        if (fresh != null && fresh.keyId != key.keyId) postWith(fresh) else throw e
    }
}

/** Opt-in only. Never retry using the legacy plaintext schema. */
suspend fun WorkspaceClient.connectEmail(
    status: EmailStatus, address: String, password: String, server: Map<String, String> = emptyMap(),
): EmailConnectResult {
    require(status.sealedConnect && status.state != "unavailable")
    require(address.trim().length in 3..320 && password.length in 1..1024)
    require(server.keys.all { it in setOf("imapHost", "imapPort", "smtpHost", "smtpPort", "username") })
    val values = mapOf("address" to address.trim(), "password" to password) + server.filterValues { it.isNotBlank() }
    val answer = postSealed("/api/email/accounts", "email.connect", values, timeoutMs = 90_000)
    return EmailConnectResult(
        ok = answer["ok"] == JsonPrimitive(true),
        error = answer.str("error"),
        needsServer = answer.bool("needsServer") == true,
        sending = answer.obj("sending")?.bool("ok"),
    )
}

suspend fun WorkspaceClient.connectOnePassword(token: String): OnePasswordStatus {
    val clean = token.trim()
    require(clean.startsWith("ops_") && clean.length > 4)
    val op = postSealed("/api/logins/1password", "onepassword.connect", mapOf("token" to clean)).obj("onePassword")
    return OnePasswordStatus(op?.bool("connected") == true, op?.arr("vaults")?.size ?: 0, op?.str("error"))
}

private val publicFields = mapOf("resource" to 64, "region" to 64, "project" to 64, "location" to 64, "baseUrl" to 512, "model" to 200)

data class ProviderField(val id: String, val label: String, val optional: Boolean)
data class KeyProvider(val id: String, val label: String, val fields: List<ProviderField> = emptyList())

suspend fun WorkspaceClient.keyProviders(): List<KeyProvider> {
    val providers = (request("GET", "/api/model-providers") as? JsonObject)?.arr("providers") ?: error("Missing provider catalog")
    return providers.mapNotNull { entry ->
        val p = entry as? JsonObject ?: return@mapNotNull null
        if (p.bool("offered") != true || p.bool("keyless") == true) return@mapNotNull null
        val fields = mutableListOf<ProviderField>()
        for (raw in p.arr("fields").orEmpty()) {
            val field = raw as? JsonObject ?: return@mapNotNull null
            val id = field.str("id") ?: return@mapNotNull null
            val optional = field.bool("optional") == true
            if (id in publicFields) fields += ProviderField(id, field.str("label") ?: id, optional)
            else if (!optional) return@mapNotNull null
        }
        KeyProvider(p.str("id") ?: return@mapNotNull null, p.str("label") ?: return@mapNotNull null, fields)
    }
}

suspend fun WorkspaceClient.addProviderKey(provider: String, key: String, fields: Map<String, String> = emptyMap()): String {
    require(provider.isNotBlank() && key.trim().length in 1..4096 && key.trim().none(Char::isWhitespace))
    val details = fields.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
    require(details.all { (id, value) -> value.length <= (publicFields[id] ?: 0) && !value.contains(key.trim()) })
    details["baseUrl"]?.let {
        val url = java.net.URI(it)
        require(url.host != null && url.userInfo == null && url.query == null && url.fragment == null)
        require(url.scheme == "https" || (url.scheme == "http" && url.host in setOf("localhost", "127.0.0.1", "[::1]")))
    }
    val result = postSealed("/api/model-providers/connect", "model-provider", mapOf("key" to key.trim()), provider, details)
    return result.str("instanceId")?.takeIf { Provider.valid(it) } ?: error("Missing provider instance")
}

// --- 2. Live Voice Call State Machine ---

sealed interface LiveCallState {
    data object Idle : LiveCallState
    data object Connecting : LiveCallState
    data class Active(val call: LiveCallInfo, val muted: Boolean = false, val speaker: Boolean = true) : LiveCallState
    data class Reconnecting(val call: LiveCallInfo) : LiveCallState
    data class Ended(val call: LiveCallInfo?) : LiveCallState
    data class Failed(val message: String, val needsKey: Boolean = false) : LiveCallState
}

sealed interface LiveCallEvent {
    data object StartRequested : LiveCallEvent
    data class CallObserved(val call: LiveCallInfo?) : LiveCallEvent
    data object ToggleMute : LiveCallEvent
    data object ToggleSpeaker : LiveCallEvent
    data object ConnectionLost : LiveCallEvent
    data class EndedByUser(val call: LiveCallInfo?) : LiveCallEvent
    data class ErrorOccurred(val message: String, val needsKey: Boolean = false) : LiveCallEvent
}

object LiveCallReducer {
    fun reduce(state: LiveCallState, event: LiveCallEvent): LiveCallState = when (event) {
        LiveCallEvent.StartRequested -> LiveCallState.Connecting
        is LiveCallEvent.CallObserved -> when {
            event.call != null -> {
                val muted = (state as? LiveCallState.Active)?.muted ?: false
                val speaker = (state as? LiveCallState.Active)?.speaker ?: true
                LiveCallState.Active(event.call, muted = muted, speaker = speaker)
            }
            state is LiveCallState.Active || state is LiveCallState.Reconnecting -> LiveCallState.Ended((state as? LiveCallState.Active)?.call ?: (state as? LiveCallState.Reconnecting)?.call)
            else -> LiveCallState.Idle
        }
        LiveCallEvent.ToggleMute -> if (state is LiveCallState.Active) state.copy(muted = !state.muted) else state
        LiveCallEvent.ToggleSpeaker -> if (state is LiveCallState.Active) state.copy(speaker = !state.speaker) else state
        LiveCallEvent.ConnectionLost -> if (state is LiveCallState.Active) LiveCallState.Reconnecting(state.call) else state
        is LiveCallEvent.EndedByUser -> LiveCallState.Ended(event.call)
        is LiveCallEvent.ErrorOccurred -> LiveCallState.Failed(event.message, event.needsKey)
    }
}

// --- 3. In-Chat Find, Unread Divider & Folder Helpers ---

object ChatSearch {
    /** Returns message IDs matching [query] case-insensitively in transcript order. */
    fun findMatches(messages: List<Message>, query: String): List<String> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return messages.filter { !it.hidden && it.text.lowercase().contains(needle) }.map { it.id }.asReversed()
    }

    /** Returns the first message ID after [lastReadMessageId] to anchor an "Unread messages" divider, or null. */
    fun unreadDividerId(messages: List<Message>, lastReadMessageId: String?): String? {
        if (lastReadMessageId.isNullOrBlank() || messages.isEmpty()) return null
        val idx = messages.indexOfFirst { it.id == lastReadMessageId }
        if (idx < 0 || idx >= messages.lastIndex) return null
        return messages.subList(idx + 1, messages.size).firstOrNull { !it.hidden && !it.isUser }?.id
    }

    /** Formats a conversation transcript as clean Markdown for Copy chat Markdown. */
    fun toMarkdown(messages: List<Message>, botName: String?): String = buildString {
        messages.filter { !it.hidden && it.text.isNotBlank() && it.kind != "activity" }.forEach { msg ->
            val who = if (msg.isUser) "You" else (botName ?: "Assistant")
            appendLine("### $who")
            appendLine(msg.text.trim())
            appendLine()
        }
    }.trim()
}

object FolderState {
    /** Counts unread bots inside a folder (used for collapsed folder unread badges). */
    fun unreadCount(bots: List<Bot>, section: String): Int =
        bots.count { !it.hidden && it.section == section && it.unread }

    /** Reorders a list of section names by moving [fromIndex] to [toIndex]. */
    fun reorder(sections: List<String>, fromIndex: Int, toIndex: Int): List<String> {
        if (fromIndex !in sections.indices || toIndex !in sections.indices || fromIndex == toIndex) return sections
        val list = sections.toMutableList()
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        return list
    }
}
