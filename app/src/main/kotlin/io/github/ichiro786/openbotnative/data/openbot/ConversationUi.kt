package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

internal const val TEAM_PROMPT = "openbot-prompt"
private val promptId = Regex("[A-Za-z0-9_.:-]{1,128}")
/** What an agent did on the way to its answer: thoughts, notes and tools, in order. The screen decides what of it to show. */
internal fun JsonObject.toolSteps(owner: String, active: Boolean): List<JsonObject> {
    val trace = this["trace"] as? JsonObject ?: return emptyList()
    val steps = trace.objects("steps")
    if (steps.size > 500) return emptyList()
    val ids = HashSet<String>()
    return steps.mapNotNull { step ->
        val kind = step.text("kind")?.takeIf { it in setOf("tool", "reasoning", "message") } ?: return@mapNotNull null
        val id = step.text("id")?.takeIf(promptId::matches) ?: return@mapNotNull null
        val said = step.text("text")?.trim()?.take(500).orEmpty()
        if (kind != "tool" && said.isEmpty()) return@mapNotNull null
        val at = step.text("startedAt").millis()
        if (at == 0L || !ids.add(id)) return@mapNotNull null
        val status = when {
            step["failed"] == JsonPrimitive(true) -> "failed"
            step.text("endedAt") != null -> "completed"
            active && trace["endedAt"] == JsonNull -> "running"
            else -> "stopped"
        }
        buildJsonObject {
            put("id", "trace:$owner:$id")
            put("role", "bot")
            put("kind", "activity")
            put("at", at)
            put("turnId", text("turnId"))
            putJsonObject("tool") {
                if (kind != "tool") {
                    put("kind", kind)
                    put("name", if (kind == "reasoning") "Thought" else "Note")
                    put("detail", said)
                } else {
                    put("name", when {
                        step.text("command") != null -> "Shell command"
                        (step["recipientAgentIds"] as? JsonArray)?.isNotEmpty() == true -> "Agent handoff"
                        else -> step.text("toolName")?.toolLabel() ?: "Tool call"
                    })
                    listOfNotNull(step.text("command"), said.ifEmpty { null }, step.text("error")?.let { "Error: $it" })
                        .joinToString("\n") { it.take(500) }.takeIf { it.isNotBlank() }?.let { put("detail", it) }
                }
                put("status", status)
                val end = step.text("endedAt").millis()
                if (end >= at) {
                    val duration = end - at
                    put("endedAt", end)
                    if (kind == "tool") put("elapsed", if (duration < 1000) "$duration ms" else "${duration / 1000}.${duration % 1000 / 100} s")
                }
                if (status == "completed" || status == "failed") put("ok", status == "completed")
            }
        }
    }
}

/** `mcp__github__create_issue` reads as "Create issue · github". */
internal fun String.toolLabel(): String? {
    val parts = removePrefix("mcp__").split("__")
    val words = parts.last().replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("[_-]+"), " ").trim().take(60)
    if (words.isEmpty()) return null
    val name = words.lowercase().replaceFirstChar { it.uppercase() }
    return if (startsWith("mcp__") && parts.size > 1) "$name · ${parts.first().take(40)}" else name
}

/** A plan or a group of subagents, drawn as a card where the agent made it. */
internal fun JsonObject.workCard(): JsonObject? {
    if (text("author") !in setOf("agent", "assistant", "system")) return null
    val plan = get("plan") as? JsonObject
    val helpers = objects("subagents").take(24)
    return when {
        text("itemType") == "plan" && plan != null -> {
            val steps = plan.objects("steps").take(100).mapNotNull { step ->
                val text = step.text("text")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                buildJsonObject {
                    val state = step.text("status")
                    put("text", (if (state == "inProgress") step.text("activeText")?.takeIf { it.isNotBlank() } else null) ?: text)
                    put("status", if (state in setOf("inProgress", "completed")) state else "pending")
                }
            }
            if (steps.isEmpty()) null else buildJsonObject {
                put("kind", "plan")
                put("title", "Plan · ${steps.count { it.text("status") == "completed" }} of ${steps.size}")
                plan.text("explanation")?.takeIf { it.isNotBlank() }?.let { put("subtitle", it) }
                put("steps", JsonArray(steps))
            }
        }
        text("itemType") == "subagents" && helpers.isNotEmpty() -> buildJsonObject {
            put("kind", "subagents")
            val running = helpers.count { it.text("status") == "running" }
            put("title", (if (helpers.size == 1) "1 subagent" else "${helpers.size} subagents") + if (running > 0) " · $running working" else "")
            putJsonArray("items") {
                helpers.forEach { helper ->
                    addJsonObject {
                        put("id", helper.text("id"))
                        put("title", helper.text("title")?.takeIf { it.isNotBlank() } ?: "Subagent")
                        put("type", helper.text("agentType"))
                        put("status", helper.text("status"))
                        put("prompt", helper.text("prompt")?.take(2_000))
                        put("error", helper.text("error")?.take(500))
                        putJsonArray("steps") { helper.objects("steps").takeLast(40).forEach { step -> step.text("text")?.takeIf { it.isNotBlank() }?.let { add(it.take(500)) } } }
                    }
                }
            }
        }
        else -> null
    }
}

internal class TeamPrompt private constructor(
    val requestId: JsonPrimitive,
    val title: String,
    val status: String,
    val fields: List<Field>,
    val canAnswer: Boolean,
    val confirm: Boolean,
    val preview: String? = null,
    val editLabel: String? = null,
    val dangerLabels: Set<String> = emptySet(),
    val confirmLabels: Set<String> = emptySet(),
    val holdMs: Long = 0,
    val vaultKind: String? = null,
    /** "location" waits for this phone's place. "other" is a request that only another device can fill in. */
    val device: String? = null,
    val note: String? = null,
    val autoAt: Long? = null,
    val autoLabel: String? = null,
) {
    data class Field(
        val id: String, val title: String, val body: String, val detail: String?, val options: List<String>,
        val secret: Boolean, val multiple: Boolean, val newlineChoices: Boolean, val required: Boolean,
        val allowText: Boolean, val kind: String = "text", val min: Int? = null, val max: Int? = null, val value: String? = null,
    ) {
        fun valid(value: String) = when (kind) {
            "date" -> runCatching { java.time.LocalDate.parse(value) }.isSuccess
            "toggle", "checkbox", "boolean" -> value == "true" || value == "false"
            "slider" -> if (min != null && max != null) value.toIntOrNull()?.let { it in min..max } == true else value.toDoubleOrNull()?.isFinite() == true
            "number" -> value.toDoubleOrNull()?.isFinite() == true
            else -> true
        }
    }

    /** An empty answer declines, and the agent goes on without it. */
    val canSkip get() = status == "pending" && (vaultKind != null && canAnswer || device != null)
    fun skip(): JsonObject? = if (!canSkip) null else buildJsonObject {
        put("requestId", requestId)
        put("answers", emptyBody)
    }

    /**
     * A filled in vault form. The host takes it out of the answer, saves it in the vault and tells the agent only that it is there
     * (attention-registry.ts saveVaultAnswer), so it never becomes part of the chat.
     */
    fun vaultAnswer(values: Map<String, String>): JsonObject? {
        val form = VaultForm.entries.find { it.name.lowercase() == vaultKind } ?: return null
        if (!canAnswer || values.keys.any { key -> fields.none { it.id == key } } || form.error(values, asked = true) != null) return null
        return buildJsonObject {
            put("requestId", requestId)
            putJsonObject("answers") {
                for ((key, value) in values) if (value.isNotBlank())
                    putJsonArray(key) { add(if (key == form.secret) value else if (key == "country") value.trim().uppercase() else value.trim()) }
            }
        }
    }

    fun locationAnswer(latitude: Double, longitude: Double, accuracy: Double?, at: String): JsonObject? =
        if (device != "location" || status != "pending" || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) null else buildJsonObject {
            put("requestId", requestId)
            putJsonObject("answers") {
                putJsonArray("location") {
                    add(buildJsonObject {
                        put("latitude", latitude)
                        put("longitude", longitude)
                        put("accuracyMeters", accuracy?.coerceIn(0.0, 100_000.0))
                        put("capturedAt", at)
                    }.toString())
                }
            }
        }

    fun answer(input: Map<String, List<String>>): JsonObject? {
        if (!canAnswer || vaultKind != null || fields.any { it.secret } || input.isEmpty() ||
            input.keys.any { key -> key != "_preview" && fields.none { it.id == key } }) return null
        val edited = input["_preview"]
        if (edited != null && (preview == null || editLabel == null || edited.size != 1 ||
            edited.single().isBlank() || edited.single().length > 8_000)) return null
        if (input.values.flatten().sumOf { it.length.toLong() } > 100_000L) return null
        val answers = buildJsonObject {
            for (field in fields) {
                val values = input[field.id].orEmpty()
                if (values.isEmpty() && !field.required) continue
                if (values.isEmpty() || values.size > (if (field.multiple) 32 else 1) ||
                    values.any { it.isBlank() || !field.valid(it) || !field.allowText && it !in field.options } ||
                    values.distinct().size != values.size) return null
                put(field.id, JsonArray((if (field.newlineChoices) listOf(values.joinToString("\n")) else values).map(::JsonPrimitive)))
            }
            if (edited != null && edited.single() != preview) put("_preview", JsonArray(listOf(JsonPrimitive(edited.single()))))
        }
        return buildJsonObject { put("requestId", requestId); put("answers", answers) }
    }

    companion object {
        private val statuses = setOf("pending", "answered", "expired", "closed")
        private val types = setOf("confirm", "quick_replies", "choice", "form")

        private fun JsonObject?.labels() = (this?.get("options") as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
        }

        fun isProtected(prompt: JsonObject?, block: JsonObject?): Boolean {
            val spec = block?.get("spec") as? JsonObject
            val type = spec?.text("type")
            val questions = prompt.objects("questions")
            // Contact questions are all nonsecret on the wire, even if the vault marker was stripped.
            return questions.map { it.text("id") }.containsAll(VaultForm.CONTACT.fields) ||
                type in setOf("credential", "payment", "apiKey", "vault") ||
                listOf("vault", "apiKey", "location", "health").any { block?.containsKey(it) == true } ||
                questions.any {
                    it["isSecret"] != null && it["isSecret"] != JsonPrimitive(false) ||
                        it.text("id")?.lowercase() in setOf("otp", "pin", "aadhaar", "password", "apikey", "api_key", "securitycode", "cvv", "cardnumber", "secret", "token")
                } ||
                spec.objects("fields").any { it["secret"] == JsonPrimitive(true) || it.text("kind") in setOf("password", "secret", "otp", "credential", "apiKey", "payment", "aadhaar", "identity") }
        }

        fun project(prompt: JsonObject, block: JsonObject?, active: Boolean, surface: JsonObject? = null): JsonObject? {
            val request = (prompt["requestId"] as? JsonPrimitive)?.takeUnless { it == JsonNull }
                ?.takeIf {
                    if (it.isString) it.content.length in 1..128
                    else it.longOrNull?.let { value -> value in -9007199254740991L..9007199254740991L } == true
                }
                ?: return null
            val questions = prompt.objects("questions")
            if (questions.size !in 1..32 || questions.mapNotNull { it.text("id")?.takeIf(promptId::matches) }.distinct().size != questions.size)
                return null
            val spec = (block?.get("spec") as? JsonObject).takeIf { block?.get("version") == JsonPrimitive(1) }
            val type = spec?.text("type")
            val protectedField = isProtected(prompt, block) || surface?.text("component") in setOf("Credential", "Payment")
            val missingConfirm = block == null && questions.any { it.text("id") == "action" }
            val status = when {
                (prompt["resolution"] as? JsonObject)?.text("status") == "answered" -> "answered"
                // A prompt the host still lists as pending (active) is live even if the
                // persisted block state lags behind as expired/closed.
                active && prompt["resolution"] == JsonNull -> "pending"
                (prompt["resolution"] as? JsonObject)?.text("status") == "expired" -> "expired"
                prompt["resolution"] != JsonNull -> "closed"
                else -> (block?.get("state") as? JsonObject)?.text("status")?.takeIf { it in statuses } ?: "pending"
            }
            val location = block?.get("location") == JsonPrimitive(true) && block["version"] == JsonPrimitive(1) && questions.singleOrNull()?.text("id") == "location"
            if (location) return buildJsonObject {
                put("kind", TEAM_PROMPT)
                put("requestId", request)
                put("title", spec?.text("title")?.take(200) ?: "Share your location?")
                put("status", status)
                put("canAnswer", false)
                put("device", if (active) "location" else null)
                putJsonArray("fields") { addJsonObject { put("id", "protected"); put("body", "") } }
            }
            if (protectedField) return buildJsonObject {
                put("kind", TEAM_PROMPT)
                put("requestId", request)
                val form = vaultForm(block, questions)
                val saved = ((block?.get("vault") as? JsonObject)?.get("saved") as? JsonObject)
                put("title", (if (form != null || saved != null) spec?.text("title")?.take(200) else null) ?: when {
                    form == VaultForm.CARD || type == "payment" -> "Payment card"
                    form == VaultForm.LOGIN || type == "credential" -> "Login"
                    else -> "Protected request"
                })
                put("status", if (saved != null) "answered" else status)
                put("canAnswer", form != null && active && status == "pending" && saved == null)
                form?.let { put("vaultKind", it.name.lowercase()) }
                // Health data and forms this version doesn't know. The person can still decline, so the agent isn't left waiting.
                if (form == null && active && status == "pending" && saved == null) put("device", "other")
                putJsonArray("fields") {
                    if (form != null && saved == null) {
                        val labels = mapOf("fullName" to "Full name", "address2" to "Address line 2",
                            "postalCode" to "Postal code", "country" to "Country code", "key" to "API key", "securityCode" to "Security code (optional)",
                            "website" to "Website", "username" to "Username", "password" to "Password",
                            "label" to "Label", "nameOnCard" to "Name on card", "number" to "Card number", "expiry" to "Expiry (MM/YY)", "scope" to "Save for")
                        for (question in questions) addJsonObject {
                            val id = question.string("id")
                            val field = spec.objects("fields").first { it.text("id") == id }
                            val choices = field.labels()
                            put("id", id); put("title", (if (id == "key") field.text("label")?.take(64) else null) ?: labels[id] ?: id.replaceFirstChar { it.uppercase() }); put("body", "")
                            put("secret", id == form.secret || id == "securityCode"); put("multiple", false)
                            put("newlineChoices", false); put("required", id == form.secret || id == "website" || id == "expiry" || id == "scope")
                            put("allowText", choices.isEmpty()); put("options", JsonArray(choices.map(::JsonPrimitive)))
                            if (id != form.secret && id != "securityCode") field.text("value")?.take(512)?.let { put("value", it) }
                        }
                    } else addJsonObject {
                        put("id", "protected")
                        put("secret", true)
                        put("body", when {
                            saved != null -> listOfNotNull(saved.text("name")?.take(120), saved.text("last4")?.take(4)?.let { "ending in $it" }).joinToString(" · ").ifEmpty { "Saved in the vault" }
                            status != "pending" -> ""
                            block?.containsKey("health") == true -> "The agent asks for health data. This app has no access to it, so you can answer on an iPhone or decline."
                            else -> "This app can’t fill in this request. Answer it on the host, or decline."
                        })
                    }
                }
            }
            val supported = !missingConfirm && surface?.text("component") != "Approval" && (block == null ||
                (type in types || type == "a2ui" && surface != null && questions.none { it.text("id") == "action" }))
            return buildJsonObject {
                put("kind", TEAM_PROMPT)
                surface?.let { put("surface", it) }
                put("requestId", request)
                put("title", spec?.text("title")?.take(200) ?: questions.first().text("header")?.take(120) ?: "Input requested")
                put("status", status)
                put("canAnswer", active && status == "pending" && supported)
                put("confirm", type == "confirm")
                val state = block?.get("state") as? JsonObject
                (state?.get("autoAnswer") as? JsonObject)?.takeIf { status == "pending" && it["done"] != JsonPrimitive(true) }?.let { auto ->
                    val label = (spec.objects("actions") + spec.objects("options")).firstOrNull { it.text("id") == auto.text("actionId") }?.text("label")
                    if (label != null) { put("autoAt", auto.text("at").millis()); put("autoLabel", label.take(120)) }
                }
                val admins = (block?.get("adminActionIds") as? JsonArray).orEmpty().mapNotNull { id -> spec.objects("actions").firstOrNull { it.text("id") == (id as? JsonPrimitive)?.contentOrNull }?.text("label") }
                val threads = block.objects("archiveThreads")
                val resolution = prompt["resolution"] as? JsonObject
                listOfNotNull(
                    threads.takeIf { it.isNotEmpty() }?.let { rows -> rows.take(20).joinToString("\n") { "• " + it.text("title").orEmpty().take(120) } + if (rows.size > 20) "\nand ${rows.size - 20} more" else "" },
                    admins.takeIf { it.isNotEmpty() && status == "pending" }?.let { "Only an administrator can choose ${it.joinToString()}." },
                    resolution?.text("answeredBy")?.take(80)?.let { "Answered by $it" } ?: (state?.get("respondedBy") as? JsonObject)?.text("name")?.take(80)?.let { "Answered by $it" },
                    state?.text("outcome")?.take(300)?.takeIf { status == "answered" },
                    "Closed because of a newer message".takeIf { resolution?.text("closedBy") == "message" },
                ).joinToString("\n").takeIf(String::isNotEmpty)?.let { put("note", it) }
                if (type == "confirm") {
                    spec?.text("preview")?.take(8_000)?.let { put("preview", it) }
                    spec.objects("actions").firstOrNull { it.text("id") == "edit_preview" }
                        ?.text("label")?.let { put("editLabel", it) }
                    put("dangerLabels", JsonArray(spec.objects("actions")
                        .filter { it.text("style") == "danger" }.mapNotNull { it.text("label") }.map(::JsonPrimitive)))
                    put("confirmLabels", JsonArray(spec.objects("actions")
                        .filter { it["confirm"] == JsonPrimitive(true) }.mapNotNull { it.text("label") }.map(::JsonPrimitive)))
                    (spec?.get("confirmHold") as? JsonPrimitive)?.longOrNull?.takeIf { it in 400..3_000 }
                        ?.let { put("holdMs", it) }
                    if (spec?.get("danger") == JsonPrimitive(true)) put("specDanger", true)
                }
                putJsonArray("fields") {
                    for (question in questions) {
                        val id = question.text("id").orEmpty()
                        val field = spec.objects("fields").firstOrNull { it.text("id") == id }
                        val menu = spec.objects("fields").firstOrNull { it.text("select") == id }
                        val choice = type == "choice" && id == "choice"
                        val quickReply = type == "quick_replies" && id == "reply"
                        val confirmAction = type == "confirm" && id == "action"
                        val multiple = choice && spec?.get("multiple") == JsonPrimitive(true)
                        val stockOptions = question.objects("options").mapNotNull { it.text("label") }
                        val options = when {
                            choice || quickReply -> spec.objects("options").mapNotNull { it.text("label") }
                            confirmAction -> spec.objects("actions").mapNotNull { it.text("label") }
                            menu != null -> menu.labels()
                            field?.text("kind") in setOf("select", "segmented") -> field.labels()
                            else -> stockOptions
                        }.filter { it.length in 1..120 }.distinct().take(50)
                        val body = if (confirmAction) {
                            val descriptions = spec.objects("fields").mapNotNull { detail ->
                                val label = detail.text("label") ?: return@mapNotNull null
                                detail.text("value")?.let { "$label: ${it.take(8_000)}" }
                            }
                            (descriptions + listOfNotNull(spec?.text("preview")?.take(8_000))).joinToString("\n\n")
                        } else question.text("question")?.take(2_000).orEmpty()
                        val secret = question["isSecret"] == JsonPrimitive(true) || field?.get("secret") == JsonPrimitive(true)
                        addJsonObject {
                            put("id", id)
                            put("title", (field?.text("label") ?: question.text("header") ?: id).take(120))
                            put("fieldKind", field?.text("kind") ?: "text")
                            for (bound in listOf("min", "max")) {
                                (field?.get(bound) as? JsonPrimitive)?.intOrNull?.let { put(bound, it) }
                            }
                            put("body", body)
                            put("detail", question.text("detail")?.take(2_000))
                            put("secret", secret)
                            put("multiple", multiple || question["multiSelect"] == JsonPrimitive(true))
                            put("newlineChoices", multiple)
                            put("required", when { type == "form" -> field?.get("required") == JsonPrimitive(true); menu != null -> false; else -> true })
                            put("allowText", when {
                                quickReply -> spec?.get("allowText") == JsonPrimitive(true)
                                type == "a2ui" && stockOptions.isNotEmpty() -> false
                                choice || confirmAction || menu != null || field?.text("kind") in setOf("select", "segmented") -> false
                                else -> true
                            })
                            put("options", JsonArray(options.map(::JsonPrimitive)))
                        }
                    }
                }
            }
        }

        fun from(card: JsonObject?): TeamPrompt? {
            if (card?.text("kind") != TEAM_PROMPT) return null
            val request = card["requestId"] as? JsonPrimitive ?: return null
            val fields = card.objects("fields").mapNotNull { field ->
                Field(field.text("id") ?: return@mapNotNull null, field.text("title").orEmpty(), field.text("body").orEmpty(),
                    field.text("detail"), (field["options"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                    field["secret"] == JsonPrimitive(true), field["multiple"] == JsonPrimitive(true),
                    field["newlineChoices"] == JsonPrimitive(true), field["required"] == JsonPrimitive(true), field["allowText"] == JsonPrimitive(true), field.text("fieldKind") ?: "text",
                    (field["min"] as? JsonPrimitive)?.intOrNull, (field["max"] as? JsonPrimitive)?.intOrNull, field.text("value"))
            }
            if (fields.isEmpty()) return null
            fun labels(key: String) = (card[key] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
            return TeamPrompt(request, card.text("title").orEmpty(), card.text("status") ?: "closed", fields,
                card["canAnswer"] == JsonPrimitive(true), card["confirm"] == JsonPrimitive(true),
                preview = card.text("preview"), editLabel = card.text("editLabel"),
                dangerLabels = labels("dangerLabels") + if (card["specDanger"] == JsonPrimitive(true))
                    fields.firstOrNull { it.id == "action" }?.options?.firstOrNull()?.let(::setOf).orEmpty() else emptySet(),
                confirmLabels = labels("confirmLabels"),
                holdMs = (card["holdMs"] as? JsonPrimitive)?.longOrNull ?: 0, vaultKind = card.text("vaultKind"),
                device = card.text("device"), note = card.text("note"), autoAt = (card["autoAt"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }, autoLabel = card.text("autoLabel"))
        }
    }
}

// ipc-conversation-memory-changes.ts. Keep the contents, previous text and IDs
// out of Home, notifications and the offline chat copy.
internal fun JsonObject.memoryReceipt(): JsonObject? {
    if (text("author") != "system" || text("source") != "system" ||
        text("status") != "completed" || text("itemType") != "memory-changes") return null
    val changes = this["memoryChanges"] as? JsonArray ?: return null
    if (changes.size !in 1..50) return null
    val counts = linkedMapOf("saved" to 0, "updated" to 0, "forgotten" to 0)
    val told = mutableListOf<JsonObject>()
    for (item in changes) {
        val change = item as? JsonObject ?: return null
        if (change.text("memoryId")?.matches(identifier) != true ||
            change.text("text")?.length !in 0..500) return null
        val action = change.text("action") ?: return null
        if (action == "notChanged") continue
        counts[action] = (counts[action] ?: return null) + 1
        told += buildJsonObject {
            put("action", action)
            put("text", change.text("text"))
            change.text("previousText")?.take(500)?.let { put("before", it) }
        }
    }
    val detail = counts.filterValues { it > 0 }.entries.joinToString(" · ") { (name, count) -> "$count $name" }
    if (detail.isEmpty()) return null
    return buildJsonObject { put("kind", "memory-receipt"); put("detail", detail); put("changes", JsonArray(told)) }
}
