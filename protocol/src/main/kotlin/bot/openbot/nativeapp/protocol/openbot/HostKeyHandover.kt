package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*

/** One signed step from a server's old identity key to its next. Both keys sign the same statement. */
class HostKeyHandover internal constructor(
    private val hostId: String,
    private val issuedAt: Long,
    private val previous: String,
    private val next: String,
    private val previousSignature: String,
    private val signature: String,
) {
    // host-key-handover.ts hostKeyHandoverStatement: a compact JSON array.
    private val statement = buildJsonArray {
        add("openbot-host-key-handover-v1")
        add(hostId)
        add(issuedAt)
        add(previous)
        add(next)
    }.toString()

    private fun signed(pem: String, by: String) = try {
        TeamAuth.verify(TeamAuth.base64Url(TeamAuth.rawPublicKey(TeamAuth.decodePublicKeyPem(pem))), statement, by)
    } catch (_: Exception) { false }

    companion object {
        private const val LIMIT = 32

        /** A list that is too long or holds anything malformed proves nothing, so it counts as empty. */
        internal fun list(value: JsonElement?): List<HostKeyHandover> {
            val rows = (value as? JsonArray)?.takeIf { it.size <= LIMIT } ?: return emptyList()
            return try {
                rows.map { row ->
                    val step = row as? JsonObject ?: invalid()
                    fun text(key: String, most: Int) = step.required(key).takeIf { it.isNotEmpty() && it.length <= most } ?: invalid()
                    val at = (step["issuedAt"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
                        ?.takeIf { it in 0..9_007_199_254_740_991L } ?: invalid()
                    HostKeyHandover(text("hostId", 128), at, text("previousPublicKey", 512), text("publicKey", 512),
                        text("previousSignature", 86), text("signature", 86))
                }
            } catch (_: TransportError.InvalidResponse) { emptyList() }
        }

        /** Whether an unbroken chain of signed steps leads from the key this phone trusts to the one on offer. */
        internal fun follow(hostId: String, trusted: String, advertised: String, steps: List<HostKeyHandover>): Boolean {
            val target = remoteHostFingerprint(advertised)
            var current = trusted
            for (step in steps) {
                if (current == target) break
                if (step.hostId != hostId || remoteHostFingerprint(step.previous) != current) continue
                if (!step.signed(step.previous, step.previousSignature) || !step.signed(step.next, step.signature)) return false
                current = remoteHostFingerprint(step.next)
            }
            return current == target
        }
    }
}

/** This account's session bound to the key in [host]. Take [host] only from [RemoteDirectory.listHosts], which checks the chain. */
fun AccountSession.follow(host: RemoteHost): AccountSession {
    if (host.hostId != binding.hostId) throw TransportError.IdentityMismatch()
    return AccountSession(api, sessionToken, user, HostBinding(host.hostId, remoteHostFingerprint(host.devicePublicKey)))
}
