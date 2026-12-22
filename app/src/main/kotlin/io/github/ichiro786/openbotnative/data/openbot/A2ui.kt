package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

private val surfaceIdPattern = Regex("[A-Za-z0-9_.:-]{1,128}")
private val catalog = setOf("Card", "Column", "Row", "Text", "Badge", "Button", "Form", "Credential", "Payment", "Approval", "Choice", "Progress", "Chart")
private val operations = setOf("createSurface", "updateComponents", "updateDataModel")

internal fun JsonObject.surfaceEvents(): JsonElement? {
    val spec = (get("uiBlock") as? JsonObject)?.get("spec") as? JsonObject
    val custom = (get("customEvent") as? JsonObject) ?: (get("event") as? JsonObject)
        ?.takeIf { it.text("type") == "CUSTOM" }
    val payload = spec?.get("a2ui") ?: spec?.takeIf { it.text("type") == "a2ui" }
        ?: custom?.takeIf { it.text("name") == "a2ui" }?.get("value") ?: return null
    return (payload as? JsonObject)?.get("messages") ?: payload
}

// Project a single self-contained surface. Never pass raw data, catalog URLs or action context to Compose.
internal fun a2ui(payload: JsonElement): JsonObject? = try {
    val events = payload as? JsonArray ?: JsonArray(listOf(payload))
    require(events.size in 1..64 && events.toString().length <= 65536)
    var surface: String? = null
    var model = JsonObject(emptyMap())
    val nodes = mutableMapOf<String, JsonObject>()
    for (event in events) {
        val envelope = event.jsonObject
        require("version" !in envelope || envelope.text("version") == "1.0")
        val op = envelope.keys.single { it in operations }
        val body = envelope.getValue(op).jsonObject
        val id = body.string("surfaceId")
        if (op == "createSurface") {
            require(surface == null && surfaceIdPattern.matches(id))
            surface = id
            body["dataModel"]?.let { model = it.jsonObject }
        } else require(surface == id)
        if (op == "updateDataModel") {
            val path = body.text("path").orEmpty()
            val value = body.getValue("value")
            model = if (path.isEmpty() || path == "/") value.jsonObject else {
                val keys = path.removePrefix("/").split('/')
                require(path.startsWith("/") && keys.size <= 12 && keys.all(surfaceIdPattern::matches))
                fun update(parent: JsonObject, index: Int): JsonObject {
                    val key = keys[index]
                    val child = if (index == keys.lastIndex) value
                        else update(parent[key]?.jsonObject ?: JsonObject(emptyMap()), index + 1)
                    return JsonObject(parent + (key to child))
                }
                update(model, 0)
            }
        } else if (op == "updateComponents" || "components" in body) {
            val seen = mutableSetOf<String>()
            for (node in body.rows("components")) {
                val key = node.string("id")
                require(surfaceIdPattern.matches(key) && seen.add(key) && node.string("component") in catalog)
                nodes[key] = node
                require(nodes.size <= 64)
            }
        }
    }
    fun resolve(raw: JsonElement): JsonElement {
        if (raw !is JsonObject) return raw
        val path = raw.text("@path") ?: raw.string("path")
        require(raw.size == 1 && path.startsWith("/"))
        return path.drop(1).split('/').fold(model as JsonElement) { obj, key -> obj.jsonObject.getValue(key) }
    }
    val visited = mutableSetOf<String>()
    fun render(id: String, depth: Int): JsonObject {
        require(depth <= 10 && visited.add(id))
        val node = nodes.getValue(id)
        val kind = node.string("component")
        fun label(value: JsonElement) = resolve(value).jsonPrimitive.content.also { require(it.length <= 2000) }
        fun fraction(value: JsonElement) = resolve(value).jsonPrimitive.float.also { require(it in 0f..1f) }
        return buildJsonObject {
            put("component", kind)
            when (kind) {
                "Credential", "Payment", "Approval", "Choice" -> {
                    require(id == "root")
                    // Untrusted templates may describe an intent, never supply fields, callbacks or payment data.
                    put("text", when (kind) {
                        "Credential" -> "Credential request · Review on the host"
                        "Payment" -> "Payment request · Review on the host"
                        "Approval" -> "Approval · Use the verified server request"
                        else -> "Choice · Use the server options"
                    })
                }
                "Text", "Badge" -> put("text", label(node.getValue("text")))
                "Progress" -> put("value", fraction(node.getValue("value")))
                "Chart" -> {
                    val values = resolve(node.getValue("values")).jsonArray
                    require(values.size in 1..20)
                    putJsonArray("values") { values.forEach { add(fraction(it)) } }
                }
                "Button" -> {
                    val action = node.getValue("action").jsonObject
                    require(action.keys == setOf("event") && action.record("event").string("name") == "submit")
                    val text = node["label"] ?: nodes.getValue(node.string("child"))
                        .also { require(it.string("component") == "Text") }.getValue("text")
                    put("text", label(text))
                }
                else -> {
                    val children = node["children"]?.jsonArray ?: JsonArray(listOf(node.getValue("child")))
                    require(kind != "Row" || children.size <= 4)
                    putJsonArray("children") {
                        children.forEach { add(render(it.jsonPrimitive.content, depth + 1)) }
                    }
                }
            }
        }
    }
    render("root", 0)
} catch (_: IllegalArgumentException) { null }
  catch (_: NoSuchElementException) { null }
  catch (_: IllegalStateException) { null }
  catch (_: RpcFailure.Malformed) { null }

// Rebuilt in log order per chat. Keep incomplete creates until their components arrive.
internal class SurfaceStream {
    private val histories = linkedMapOf<String, List<JsonElement>>()

    var changed: String? = null
        private set

    fun apply(payload: JsonElement): JsonObject? {
        changed = null
        val events = payload as? JsonArray ?: listOf(payload)
        if (events.size !in 1..64 || payload.toString().length > 65536) return null
        var surface: String? = null
        var history = emptyList<JsonElement>()
        for (event in events) {
            val envelope = event as? JsonObject ?: return null
            val op = envelope.keys.singleOrNull { it in operations || it == "deleteSurface" } ?: return null
            val id = (envelope[op] as? JsonObject)?.text("surfaceId")?.takeIf(surfaceIdPattern::matches) ?: return null
            if (surface == null) {
                surface = id
                history = histories[id].orEmpty()
            }
            if (surface != id) return null
            history = when (op) {
                "deleteSurface" -> emptyList()
                "createSurface" -> listOf(event)
                else -> if (history.isEmpty()) return null else history + event
            }
        }
        val id = surface ?: return null
        changed = id
        histories.remove(id)
        if (history.isEmpty() || history.size > 64 || JsonArray(history).toString().length > 65536) return null
        if (histories.size >= 16) histories.remove(histories.keys.first())
        val rendered = a2ui(JsonArray(history))
        if (rendered?.text("component") !in setOf("Credential", "Payment")) histories[id] = history
        return rendered
    }
}
