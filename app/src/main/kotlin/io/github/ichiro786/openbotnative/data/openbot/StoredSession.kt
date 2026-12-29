package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.protocol.openbot.*
import kotlinx.serialization.json.*
import java.security.KeyPair

internal class HostKey(val id: String, val name: String, val pem: String)

internal class StoredSession(val account: AccountSession, val host: HostKey, val identity: KeyPair,
    private val phoneSecret: String? = TeamAuth.randomNonce(32)) {
    val needsPushKey get() = phoneSecret == null
    fun withProfile(updated: AccountSession): StoredSession {
        require(updated.user.id == account.user.id && updated.api == account.api &&
            updated.binding == account.binding && updated.sessionToken == account.sessionToken)
        return StoredSession(updated, host, identity, phoneSecret)
    }
    /** The same pairing after the server's signed key change. [host] comes from the directory, which checked the chain. */
    fun withHostKey(host: RemoteHost) =
        StoredSession(account.follow(host), HostKey(host.hostId, this.host.name, host.devicePublicKey), identity, phoneSecret)
    fun withPushKey() = StoredSession(account, host, identity)
    fun pushKey() = hostSecret(TeamAuth.decodeBase64Url(checkNotNull(phoneSecret)).also { require(it.size == 32) }, host.id)

    // Include the issuer. Two self-hosted directories can issue identical account and host IDs.
    val id = "openbot-" + remoteHostFingerprint(buildJsonArray {
        add(account.api)
        add(account.user.id)
        add(host.id)
    }.toString())

    init {
        if (account.user.id.isBlank() || host.id != account.binding.hostId ||
            remoteHostFingerprint(host.pem) != account.binding.fingerprint) throw TransportError.IdentityMismatch()
        TeamAuth.decodePublicKeyPem(host.pem)
    }

    fun encode() = buildJsonObject {
        phoneSecret?.let { put("phoneSecret", it) }
        put("apiUrl", account.api)
        put("sessionToken", account.sessionToken)
        putJsonObject("user") {
            val user = account.user
            put("id", user.id)
            put("email", user.email)
            put("name", user.name)
            put("avatarUrl", user.avatarUrl)
            put("analyticsEnabled", user.analyticsEnabled)
            user.chatColor?.let { put("chatColor", it) }
            user.followUpPreferences?.let { put("followUpPreferences", it) }
        }
        putJsonObject("host") {
            put("hostId", host.id)
            put("fingerprint", account.binding.fingerprint)
        }
        put("name", host.name)
        put("pem", host.pem)
        put("public", TeamAuth.encodePublicKeyPem(identity.public))
        put("private", TeamAuth.base64Url(identity.private.encoded))
    }.toString()
}

internal fun restoreSession(id: String, encoded: String): StoredSession = try {
    val account = decodeStoredSession(encoded)
    val stored = Json.parseToJsonElement(encoded).jsonObject
    fun field(key: String) = stored.getValue(key).jsonPrimitive.content
    val identity = KeyPair(TeamAuth.decodePublicKeyPem(field("public")),
        TeamAuth.importPrivateKey(TeamAuth.decodeBase64Url(field("private"))))
    val host = HostKey(account.binding.hostId, field("name"), field("pem"))
    val record = StoredSession(account, host, identity, stored.text("phoneSecret"))
    require(id == record.id && TeamAuth.verify(TeamAuth.base64Url(TeamAuth.rawPublicKey(identity.public)),
        id, TeamAuth.sign(identity.private, id)))
    record
} catch (_: Exception) {
    throw TransportError.InvalidResponse()
}

internal fun pairOpenBot(redeem: () -> AccountSession, lookup: (AccountSession) -> HostKey): StoredSession {
    val account = redeem()
    return StoredSession(account, lookup(account), TeamAuth.generateKeyPair())
}

internal fun Map<String, String>.revoke(id: String) = this - id
