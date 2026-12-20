package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * What a widget press sends (shared/widget.ts resolveWidgetAction): only the fields in the pressed node's scope (its
 * nearest Form, else the whole widget), each typed as the server checks it, a Checkbox or Switch as true or false and
 * every other field as text. A field the person never touched is left out, so the server uses what it was drawn with.
 */
object WidgetPress {
    private val TOGGLES = setOf("Checkbox", "Switch")
    private val FIELDS = setOf("Input", "Textarea", "Select", "RadioGroup", "ListView", "DatePicker", "TimePicker", "DayPicker") + TOGGLES

    /** The node with [id], with its ancestors outermost first; null when the widget has no such node. */
    fun path(root: JsonObject, id: String): List<JsonObject>? {
        if (root.str("id") == id) return listOf(root)
        for (child in children(root)) path(child, id)?.let { return listOf(root) + it }
        return null
    }

    /** Where a press on [ref] collects its values: "confirm" and "cancel" collect from the whole widget. */
    fun scope(root: JsonObject, ref: String): JsonObject {
        val path = path(root, ref) ?: return root
        return path.dropLast(1).lastOrNull { it.str("type") == "Form" } ?: root
    }

    /** Field name → its type, for every field inside [scope]. */
    fun fields(scope: JsonObject): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        fun walk(node: JsonObject, depth: Int) {
            if (depth > 16) return
            val type = node.str("type")
            val name = node.str("name")
            if (type in FIELDS && !name.isNullOrBlank()) out[name] = type!!
            children(node).forEach { walk(it, depth + 1) }
        }
        walk(scope, 0)
        return out
    }

    /** The `values` of a press on [ref], from the person's edits ([edited]: name → text, "true"/"false" for toggles). */
    fun values(root: JsonObject, ref: String, edited: Map<String, String>): JsonObject? {
        if (ref == "cancel") return null
        val fields = fields(scope(root, ref))
        val picked = edited.filterKeys { it in fields }
        if (picked.isEmpty()) return null
        return buildJsonObject {
            picked.forEach { (name, value) ->
                put(name, if (fields[name] in TOGGLES) JsonPrimitive(value == "true") else JsonPrimitive(value))
            }
        }
    }

    fun other(root: JsonObject, ref: String, edits: Map<String, String>, answers: Map<String, String>): JsonObject? {
        if (ref == "cancel" || answers.isEmpty()) return null
        val scoped = fields(scope(root, ref))
        return buildJsonObject {
            answers.forEach { (name, answer) ->
                if (scoped[name] in setOf("Select", "RadioGroup") && edits[name] == "" && answer.isNotBlank())
                    put(name, JsonPrimitive(answer.trim()))
            }
        }.takeIf { it.isNotEmpty() }
    }

    /** The words a list item is pressed as: its first text. */
    fun firstText(node: JsonObject): String {
        node.str("value")?.takeIf { it.isNotBlank() }?.let { return it }
        node.str("label")?.takeIf { it.isNotBlank() }?.let { return it }
        for (child in children(node)) firstText(child).takeIf { it.isNotBlank() }?.let { return it }
        return ""
    }

    private fun children(node: JsonObject): List<JsonObject> =
        listOf("children", "items", "rows", "cells").flatMap { key -> node.arr(key)?.mapNotNull { it as? JsonObject }.orEmpty() }
}
