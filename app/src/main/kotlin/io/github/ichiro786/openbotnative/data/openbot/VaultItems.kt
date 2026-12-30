package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// ipc-vault.ts and vault-v1..v5.ts. Secrets are sent to the host or shown once on request, and never kept here.
internal enum class VaultKind(val wire: String, val label: String) { LOGIN("login", "Login"), CARD("card", "Card"), CONTACT("contact", "Contact"), API_KEY("apiKey", "API key") }

internal data class CardLimit(val payment: Long, val day: Long) {
    val valid get() = payment in 1..99_999_999 && day in payment..99_999_999
}

internal data class VaultItem(val id: String, val kind: VaultKind, val fields: Map<String, String>, val addedBy: String?,
    /** The agents that may use it. Null means every agent. */
    val agents: List<String>?, val hasSecret: Boolean, val twoStep: Boolean = false, val sites: List<String> = emptyList(),
    val limit: CardLimit? = null, val spentToday: Long = 0) {
    val title get() = when (kind) {
        VaultKind.LOGIN -> fields["website"].orEmpty().removePrefix("https://").removePrefix("www.").trimEnd('/')
        VaultKind.CARD -> fields["label"]?.ifBlank { null } ?: fields["nameOnCard"]?.ifBlank { null } ?: "Card"
        VaultKind.CONTACT -> listOf("label", "fullName", "email", "phone").firstNotNullOfOrNull { fields[it]?.ifBlank { null } } ?: "Contact"
        VaultKind.API_KEY -> fields["name"].orEmpty()
    }.ifBlank { kind.label }
    val detail get() = when (kind) {
        VaultKind.LOGIN -> fields["username"].orEmpty()
        VaultKind.CARD -> "Ends in ${fields["last4"]} · ${fields["expiry"]}" + (limit?.let { " · ${dollars(spentToday)} of ${dollars(it.day)} spent today" } ?: "")
        VaultKind.CONTACT -> listOf("address", "city", "country").mapNotNull { fields[it]?.ifBlank { null } }.joinToString()
        VaultKind.API_KEY -> fields["notes"].orEmpty()
    }
}

/** A payment that waits for an approval in chat. */
internal data class CardPayment(val request: String, val card: String, val amount: Long?, val site: String, val what: String, val frames: List<String>)
internal data class VaultList(val status: String, val items: List<VaultItem>, val payments: List<CardPayment>)
internal data class VaultCode(val code: String, val until: Long, val period: Long)

internal fun dollars(cents: Long): String = java.text.NumberFormat.getCurrencyInstance(java.util.Locale.US).format(cents / 100.0)

/** What a person typed as an amount, in cents. */
internal fun cents(text: String): Long? = Regex("""(\d{1,6})(?:[.,](\d{1,2}))?""").matchEntire(text.trim())?.let {
    it.groupValues[1].toLong() * 100 + it.groupValues[2].padEnd(2, '0').toLong()
}?.takeIf { it > 0 }

private val contactFields = VaultForm.CONTACT.fields
private fun version(has: (String) -> Boolean) = (5 downTo 1).firstOrNull { has("vault-v$it") } ?: throw RpcFailure.Unsupported()
private fun vaultPath(version: Int, action: String) = "admin/vault/" + (if (version == 1) "" else "v$version/") + action
internal val Editors.vaultVersion get() = version(::has)

internal fun JsonElement.vaultList(): VaultList {
    val state = obj()
    return VaultList(state.string("status"), state.rows("items").mapNotNull { row ->
        val kind = VaultKind.entries.find { it.wire == row.text("kind") } ?: return@mapNotNull null
        val fields = when (kind) {
            VaultKind.LOGIN -> listOf("website", "username", "notes")
            VaultKind.CARD -> listOf("label", "nameOnCard", "brand", "last4", "billingContactId")
            VaultKind.CONTACT -> contactFields
            VaultKind.API_KEY -> listOf("name", "notes")
        }.associateWith { row.text(it).orEmpty() } + if (kind == VaultKind.CARD) mapOf("expiry" to "%02d/%02d".format(java.util.Locale.ROOT, row.count("expMonth"), row.count("expYear") % 100)) else emptyMap()
        VaultItem(row.checked().string("id"), kind, fields, row.text("addedBy")?.ifBlank { null },
            (row["agents"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            row["hasPassword"] == JsonPrimitive(true) || row["hasKey"] == JsonPrimitive(true) || kind == VaultKind.CARD, row["hasTwoStep"] == JsonPrimitive(true),
            (row["fillSites"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            (row["limit"] as? JsonObject)?.let { CardLimit(it.count("paymentCents"), it.count("dayCents")) }, (row["spentTodayCents"] as? JsonPrimitive)?.longOrNull ?: 0)
    }.sortedBy { it.title.lowercase() }, state.objects("cardPayments").map { row ->
        CardPayment(row.string("requestId"), row.string("cardId"), (row["amountCents"] as? JsonPrimitive)?.longOrNull, row.string("site"), row.string("item"),
            (row["frames"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
    })
}

internal suspend fun Editors.vaultItems() = vaultVersion.let { post("vault-v$it", vaultPath(it, "list")).vaultList() }

/** The payment behind an approval in chat, for an administrator on a host that knows card limits. */
internal suspend fun Editors.cardPayment(request: String): Pair<CardPayment, VaultItem>? {
    if (!has("vault-v5")) return null
    val list = vaultItems()
    val payment = list.payments.find { it.request == request } ?: return null
    return payment to (list.items.find { it.id == payment.card } ?: return null)
}

/** [values] holds the plain fields and, where it was typed, the secret. An empty secret keeps the saved one. */
internal fun vaultBody(version: Int, kind: VaultKind, before: VaultItem?, values: Map<String, String>, agents: List<String>?, sites: List<String>? = null, limit: CardLimit? = null) = buildJsonObject {
    fun value(key: String) = values[key]?.trim().orEmpty()
    fun secret(key: String) = values[key]?.ifEmpty { null }
    put("kind", kind.wire)
    put("id", before?.id)
    when (kind) {
        VaultKind.LOGIN -> {
            require(value("website").isNotEmpty() && (before != null || secret("password") != null))
            put("website", value("website")); put("username", value("username")); put("notes", value("notes")); put("password", secret("password"))
            if (version >= 3) secret("twoStepKey")?.let { put("twoStepKey", it.trim()) }
        }
        VaultKind.CARD -> {
            val expiry = value("expiry")
            require(expiry.matches(Regex("(0[1-9]|1[0-2])/[0-9]{2}")) && (before != null || VaultForm.CARD.error(mapOf("number" to value("number"), "expiry" to expiry)) == null))
            put("label", value("label")); put("nameOnCard", value("nameOnCard"))
            put("expMonth", expiry.take(2).toInt()); put("expYear", 2000 + expiry.takeLast(2).toInt())
            put("billingContactId", value("billingContactId").ifEmpty { null })
            put("number", secret("number")); put("securityCode", secret("securityCode"))
            put("fillSites", JsonArray((sites ?: before?.sites.orEmpty()).map(::JsonPrimitive)))
            if (version >= 5) put("limit", limit?.let { require(it.valid); buildJsonObject { put("paymentCents", it.payment); put("dayCents", it.day) } } ?: JsonNull)
        }
        VaultKind.CONTACT -> {
            require(contactFields.any { value(it).isNotEmpty() })
            for (key in contactFields) put(key, if (key == "country") value(key).uppercase() else value(key))
        }
        VaultKind.API_KEY -> {
            require(value("name").matches(Regex("[A-Z][A-Z0-9_]{0,63}")) && (before != null || secret("key") != null))
            put("name", value("name")); put("notes", value("notes")); put("key", secret("key"))
        }
    }
    if (version >= 4) put("agents", agents?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull)
}

internal suspend fun Editors.saveVault(kind: VaultKind, before: VaultItem?, values: Map<String, String>, agents: List<String>?, sites: List<String>? = null, limit: CardLimit? = null): VaultList {
    val version = vaultVersion
    if (kind == VaultKind.API_KEY && version < 2) throw RpcFailure.Unsupported()
    return post("vault-v$version", vaultPath(version, "save"), vaultBody(version, kind, before, values, agents, sites, limit), true).vaultList()
}

internal suspend fun Editors.deleteVault(id: String) = vaultVersion.let { post("vault-v$it", vaultPath(it, "delete"), buildJsonObject { put("id", id) }, true).vaultList() }

internal suspend fun Editors.revealVault(id: String, field: String): String =
    vaultVersion.let { post("vault-v$it", vaultPath(it, "reveal"), buildJsonObject { put("id", id); put("field", field) }).obj().string("value") }

/** Clears a vault that the host can't read any more. */
internal suspend fun Editors.resetVault() = vaultVersion.let { post("vault-v$it", vaultPath(it, "reset"), emptyBody, true).vaultList() }

internal suspend fun Editors.vaultCodes(now: Long): Map<String, VaultCode> {
    val version = vaultVersion
    if (version < 3) return emptyMap()
    return post("vault-v$version", vaultPath(version, "codes")).obj().rows("codes").associate { it.string("id") to VaultCode(it.string("code"), now + it.count("remainingMs"), it.count("period")) }
}

internal const val VAULT_IMPORT_BYTES = 256 * 1024

/** Reads logins out of a browser's or password manager's CSV export. Returns how many were added and skipped. */
internal suspend fun Editors.importVault(csv: String): Pair<Long, Long> {
    require(csv.isNotBlank() && csv.toByteArray().size <= VAULT_IMPORT_BYTES)
    return post("vault-import-v1", "admin/vault/import", buildJsonObject { put("csv", csv) }, true).obj().let { it.count("imported") to it.count("skipped") }
}
