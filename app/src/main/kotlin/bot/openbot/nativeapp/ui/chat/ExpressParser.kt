package bot.openbot.nativeapp.ui.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive

data class ExpressNode(val kind: String, val text: String = "", val children: List<ExpressNode> = emptyList())

/** Read-only A2UI Express subset. Never execute actions, resolve URLs or partially render an unknown form. */
internal class ExpressParser private constructor(private val source: String) {
    private var index = 0
    private var remaining = 128
    private val names = mutableMapOf<String, ExpressNode>()

    companion object {
        fun parse(source: String): ExpressNode? {
            if (source.length > 16_384) return null
            return runCatching { ExpressParser(source).document() }.getOrNull()
        }
    }

    private fun space() {
        while (index < source.length && source[index].isWhitespace()) index++
    }

    private fun eat(c: Char): Boolean {
        space()
        if (source.getOrNull(index) != c) return false
        index++
        return true
    }

    private fun name(): String {
        space()
        val start = index
        require(source.getOrNull(index)?.let { it.isLetter() || it == '_' } == true)
        while (source.getOrNull(index)?.let { it.isLetterOrDigit() || it == '_' } == true) index++
        return source.substring(start, index)
    }

    private fun parameter(key: String) {
        space()
        val start = index
        if (source.startsWith(key, index)) {
            index += key.length
            if (!eat('=')) index = start
        }
    }

    private fun string(): String {
        require(eat('"'))
        val start = index - 1
        while (index < source.length) {
            when (source[index++]) {
                '\\' -> index++
                '"' -> return Json.parseToJsonElement(source.substring(start, index)).jsonPrimitive.content
            }
        }
        error("Incomplete text")
    }

    private fun node(depth: Int): ExpressNode {
        require(depth <= 12 && --remaining >= 0)
        val type = name()
        if (!eat('(')) return ExpressNode("ref", type)
        val result = when (type) {
            "Text" -> {
                parameter("text")
                ExpressNode(type, string())
            }
            "Divider" -> ExpressNode(type)
            "Card" -> {
                parameter("child")
                ExpressNode(type, children = listOf(node(depth + 1)))
            }
            "Row", "Column" -> {
                parameter("children")
                require(eat('['))
                val children = mutableListOf(node(depth + 1))
                while (eat(',')) children += node(depth + 1)
                require(eat(']'))
                ExpressNode(type, children = children)
            }
            else -> error("Unsupported component")
        }
        require(eat(')'))
        return result
    }

    private fun document(): ExpressNode {
        space()
        while (index < source.length) {
            val id = name()
            require(id !in names && eat('='))
            names[id] = node(0)
            space()
        }
        remaining = 128
        fun expand(n: ExpressNode, depth: Int): ExpressNode {
            require(depth <= 16 && --remaining >= 0)
            return if (n.kind == "ref") expand(names.getValue(n.text), depth + 1)
                else n.copy(children = n.children.map { expand(it, depth + 1) })
        }
        return expand(names.getValue("root"), 0)
    }
}
