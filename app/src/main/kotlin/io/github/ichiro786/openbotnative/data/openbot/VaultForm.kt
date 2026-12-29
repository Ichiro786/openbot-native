package io.github.ichiro786.openbotnative.data.openbot

import java.time.YearMonth
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Team UI vault requests save an item on the host. No purchases, security codes or arbitrary form keys.
internal enum class VaultForm(val fields: List<String>, val secret: String) {
    LOGIN(listOf("website", "username", "password"), "password"),
    CONTACT(listOf("label", "fullName", "address", "address2", "city", "region", "postalCode", "country", "phone", "email"), ""),
    APIKEY(listOf("name", "key"), "key"),
    CARD(listOf("label", "nameOnCard", "number", "expiry"), "number");

    /** With [asked], [values] answer an agent's request, where the host already knows the name of the key. */
    fun error(values: Map<String, String>, asked: Boolean = false): String? {
        val known = fields + (if (this == CARD) listOf("securityCode") else emptyList()) + (if (asked && this == APIKEY) listOf("scope") else emptyList())
        if (values.any { it.key !in known || it.value.length > (if (it.key == secret && this == APIKEY) 8192 else if (it.key == secret) 1024 else 512) || it.value.any(Char::isISOControl) })
            return "Check the fields and their lengths."
        if (this == CONTACT) {
            if (listOf("fullName", "address", "phone", "email").all { values[it].isNullOrBlank() })
                return "Enter a name, address, phone number or email."
            if (!values["country"].isNullOrBlank() && !values.getValue("country").matches(Regex("[a-zA-Z]{2}")))
                return "Use a two-letter country code."
            if (!values["email"].isNullOrBlank() && !values.getValue("email").matches(Regex("[^ @]+@[^ @]+")))
                return "Check the email address."
        } else if (this == APIKEY) {
            if (!asked && !values["name"].orEmpty().matches(Regex("[A-Z][A-Z0-9_]{0,63}"))) return "Use an uppercase key name, such as SERVICE_KEY."
            if (values["key"].isNullOrBlank()) return "Enter the API key."
        } else if (this == LOGIN) {
            val url = values["website"]?.trim()?.let { if ("://" in it) it else "https://$it" }?.toHttpUrlOrNull()
            if (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.query != null || url.fragment != null || url.encodedPath != "/") return "Enter the website, such as example.com."
            if (values[secret].isNullOrBlank()) return "Enter a password."
        } else {
            val number = values[secret].orEmpty()
            if (!number.matches(Regex("[0-9]{12,19}")) || number.reversed().mapIndexed { i, c ->
                val n = c.digitToInt() * if (i % 2 == 1) 2 else 1
                if (n > 9) n - 9 else n
            }.sum() % 10 != 0 || number.all { it == '0' }) return "Check the card number."
            val date = values["expiry"].orEmpty()
            if (!date.matches(Regex("(0[1-9]|1[0-2])/[0-9]{2}"))) return "Use MM/YY."
            if (YearMonth.of(2000 + date.takeLast(2).toInt(), date.take(2).toInt()) < YearMonth.now())
                return "This card has expired."
            if (!values["securityCode"].isNullOrEmpty() && !values.getValue("securityCode").matches(Regex("[0-9]{3,4}"))) return "Check the security code."
        }
        return null
    }
}

internal fun vaultForm(block: JsonObject?, questions: List<JsonObject>): VaultForm? {
    if (block == null || block["version"] != JsonPrimitive(1) || block.text("blockId").isNullOrBlank() ||
        (block["state"] as? JsonObject)?.text("status") != "pending" ||
        listOf("location", "health", "confirmed").any { it in block }) return null
    val spec = block["spec"] as? JsonObject ?: return null
    if (spec.text("type") != "form" || "actions" in spec || "danger" in spec || "confirmHold" in spec) return null
    val fields = spec.objects("fields")
    if ("apiKey" in block) {
        val ids = fields.map { it.text("id") }
        if (block["apiKey"] != JsonPrimitive(true) || "vault" in block ||
            ids != listOf("key") && ids != listOf("key", "scope") || ids != questions.map { it.text("id") } ||
            fields.first()["secret"] != JsonPrimitive(true) || fields.first().text("kind") != "text" ||
            "value" in fields.first() || questions.first()["isSecret"] != JsonPrimitive(true)) return null
        return VaultForm.APIKEY
    }
    val vault = block["vault"] as? JsonObject ?: return null
    if (vault.keys != setOf("kind")) return null
    val form = VaultForm.entries.singleOrNull { it != VaultForm.APIKEY && it.name.lowercase() == vault.text("kind") } ?: return null
    val keys = if (form == VaultForm.CARD) form.fields + "securityCode" else form.fields
    if (fields.map { it.text("id") } != keys || questions.map { it.text("id") } != keys) return null
    for ((i, field) in fields.withIndex()) {
        val secret = keys[i] == form.secret || keys[i] == "securityCode"
        if (field.text("kind") != "text" || (field["secret"] == JsonPrimitive(true)) != secret ||
            questions[i]["isSecret"] != JsonPrimitive(secret) || secret && "value" in field) return null
    }
    return form
}

// This dedicated admin operation cannot fall through to the generic prompt responder.
internal suspend fun IntegrationSession.savePrivateItem(form: VaultForm, values: Map<String, String>) {
    val apiKey = form == VaultForm.APIKEY
    require((if (apiKey) "vault-v2" else "vault-v1") !in absent && form.error(values) == null)
    val body = buildJsonObject {
        put("id", JsonNull)
        put("kind", if (apiKey) "apiKey" else form.name.lowercase())
        for ((key, value) in values) if (key != "expiry" && key != "securityCode") put(key, value)
        if (form == VaultForm.CONTACT) {
            for (key in form.fields) put(key, values[key].orEmpty().trim())
        } else if (apiKey) {
            put("notes", "")
        } else if (form == VaultForm.LOGIN) {
            put("username", values["username"].orEmpty())
            put("notes", "")
        } else {
            val date = values.getValue("expiry")
            put("label", values["label"].orEmpty())
            put("nameOnCard", values["nameOnCard"].orEmpty())
            put("expMonth", date.take(2).toInt())
            put("expYear", 2000 + date.takeLast(2).toInt())
            put("billingContactId", JsonNull)
            put("securityCode", values["securityCode"]?.ifEmpty { null })
            putJsonArray("fillSites") {}
        }
    }
    val path = if (apiKey) "/v1/admin/vault/v2/save" else "/v1/admin/vault/save"
    val result = call(Route("POST", path), body, write = true, admin = true).obj()
    if (result.text("status") != "ready" || result.rows("items").none { item ->
            when (form) {
                VaultForm.CONTACT -> item.text("kind") == "contact" && form.fields.all { key ->
                    item.text(key) == body.text(key)?.let { if (key == "country") it.uppercase() else it }
                }
                VaultForm.APIKEY -> item.text("kind") == "apiKey" && item.text("name") == values["name"] && item["hasKey"] == JsonPrimitive(true)
                VaultForm.LOGIN -> item.text("kind") == "login" && item["hasPassword"] == JsonPrimitive(true) &&
                    item.text("username") == values["username"].orEmpty() &&
                    item.text("website")?.toHttpUrlOrNull() == values["website"]?.toHttpUrlOrNull()
                VaultForm.CARD -> item.text("kind") == "card" && item.text("last4") == values["number"]?.takeLast(4) &&
                    item["expMonth"] == body["expMonth"] && item["expYear"] == body["expYear"]
            }
        }) malformed()
}
