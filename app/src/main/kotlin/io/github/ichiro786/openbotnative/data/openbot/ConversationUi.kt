package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

internal const val TEAM_PROMPT = "openbot-prompt"
private val promptId = Regex("[A-Za-z0-9_.:-]{1,128}")
internal fun JsonObject.toolSteps(owner: String, active: Boolean): List<JsonObject> {
    val trace = this["trace"] as? JsonObject ?: return emptyList()
    val steps = trace.objects("steps")
    if (steps.size > 500) return emptyList()
    val toolIds = HashSet<String>()
    return steps.mapNotNull { step ->
        if (step.text("kind") != "tool") return@mapNotNull null
        val id = step.text("id")?.takeIf(promptId::matches) ?: return@mapNotNull null
        val at = step.text("startedAt").millis()
        if (at == 0L || !toolIds.add(id)) return@mapNotNull null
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
                put("name", when {
                    step.text("command") != null -> "Shell command"
                    (step["recipientAgentIds"] as? JsonArray)?.isNotEmpty() == true -> "Agent handoff"
                    else -> "Tool call"
                })
                put("status", status)
                if (status == "completed" || status == "failed") put("ok", status == "completed")
            }
        }
    }
}

internal class TeamPrompt private constructor(
    val requestId: JsonPrimitive,
    val title: String,
    val status: String,
    val fields: List<Field>,
    val canAnswer: Boolean,
    val confirm: Boolean,
) {
    data class Field(
        val id: String, val title: String, val body: String, val detail: String?, val options: List<String>,
        val secret: Boolean, val multiple: Boolean, val newlineChoices: Boolean, val required: Boolean,
        val allowText: Boolean,
    )

    fun answer(input: Map<String, List<String>>): JsonObject? {
        if (!canAnswer || fields.any { it.secret } || input.isEmpty() || input.keys.any { key -> fields.none { it.id == key } }) return null
        if (input.values.flatten().sumOf { it.length.toLong() } > 100_000L) return null
        val answers = buildJsonObject {
            for (field in fields) {
                val values = input[field.id].orEmpty()
                if (values.isEmpty() && !field.required) continue
                if (values.isEmpty() || values.size > (if (field.multiple) 32 else 1) ||
                    values.any { it.isBlank() || !field.allowText && it !in field.options } ||
                    values.distinct().size != values.size) return null
                put(field.id, JsonArray((if (field.newlineChoices) listOf(values.joinToString("\n")) else values).map(::JsonPrimitive)))
            }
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
            return type in setOf("credential", "payment", "apiKey", "vault") ||
                listOf("vault", "apiKey", "location", "health").any { block?.containsKey(it) == true } ||
                questions.any {
                    it["isSecret"] != null && it["isSecret"] != JsonPrimitive(false) ||
                        it.text("id")?.lowercase() in setOf("password", "apikey", "api_key", "securitycode", "cvv", "cardnumber", "secret", "token")
                } ||
                spec.objects("fields").any { it["secret"] == JsonPrimitive(true) || it.text("kind") in setOf("password", "secret") }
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
                (prompt["resolution"] as? JsonObject)?.text("status") == "expired" -> "expired"
                prompt["resolution"] != JsonNull -> "closed"
                else -> (block?.get("state") as? JsonObject)?.text("status")?.takeIf { it in statuses } ?: "pending"
            }
            if (protectedField) return buildJsonObject {
                put("kind", TEAM_PROMPT)
                put("requestId", request)
                val form = vaultForm(block, questions)
                put("title", when {
                    form == VaultForm.CARD || type == "payment" -> "Protected payment card"
                    form == VaultForm.LOGIN || type == "credential" -> "Protected login"
                    else -> "Protected request"
                })
                put("status", status)
                put("canAnswer", false)
                putJsonArray("fields") {
                    addJsonObject {
                        put("id", "protected")
                        put("secret", true)
                        put("body", when {
                            (block?.get("vault") as? JsonObject)?.get("saved") is JsonObject -> "Saved in the host vault"
                            status != "pending" -> ""
                            else -> "Open on the host. No verified private submission route is available."
                        })
                    }
                }
            }
            val supported = !missingConfirm && surface?.text("component") != "Approval" && (block == null ||
                (type in types || type == "a2ui" && surface != null && questions.none { it.text("id") == "action" }) &&
                spec?.containsKey("confirmHold") != true && spec?.get("danger") != JsonPrimitive(true) &&
                spec.objects("actions").none {
                    it.text("id") == "edit_preview" || it.text("style") == "danger" || it["confirm"] == JsonPrimitive(true)
                })
            return buildJsonObject {
                put("kind", TEAM_PROMPT)
                surface?.let { put("surface", it) }
                put("requestId", request)
                put("title", spec?.text("title")?.take(200) ?: questions.first().text("header")?.take(120) ?: "Input requested")
                put("status", status)
                put("canAnswer", active && status == "pending" && supported)
                put("confirm", type == "confirm")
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
                            put("title", question.text("header")?.take(120).orEmpty())
                            put("body", body)
                            put("detail", question.text("detail")?.take(2_000))
                            put("secret", secret)
                            put("multiple", multiple || question["multiSelect"] == JsonPrimitive(true))
                            put("newlineChoices", multiple)
                            put("required", if (type == "form") field?.get("required") == JsonPrimitive(true) else true)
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
                    field["newlineChoices"] == JsonPrimitive(true), field["required"] == JsonPrimitive(true), field["allowText"] == JsonPrimitive(true))
            }
            if (fields.isEmpty()) return null
            return TeamPrompt(request, card.text("title").orEmpty(), card.text("status") ?: "closed", fields,
                card["canAnswer"] == JsonPrimitive(true), card["confirm"] == JsonPrimitive(true))
        }
    }
}
