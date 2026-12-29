package bot.openbot.nativeapp.data

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

/** One part of an Office file as words only. Layout, pictures and formulas stay behind. */
internal data class OfficePage(val title: String, val paragraphs: List<String> = emptyList(), val rows: List<List<String>> = emptyList())

internal object OfficeText {
    val extensions = setOf("docx", "xlsx", "pptx")
    private const val PART_BYTES = 16L * 1024 * 1024
    private const val ROWS = 500
    private const val COLUMNS = 40

    fun read(file: File, extension: String): List<OfficePage> = ZipFile(file).use { zip ->
        when (extension.lowercase()) {
            "docx" -> listOf(OfficePage("Document", zip.paragraphs("word/document.xml")))
            "pptx" -> zip.numbered("ppt/slides/slide").mapIndexed { index, name -> OfficePage("Slide ${index + 1}", zip.paragraphs(name)) }
            "xlsx" -> zip.sheets()
            else -> throw IOException("Unsupported document")
        }
    }

    private fun ZipFile.numbered(prefix: String) = entries().asSequence().map { it.name }
        .filter { it.startsWith(prefix) && it.endsWith(".xml") && it.removePrefix(prefix).removeSuffix(".xml").toIntOrNull() != null }
        .sortedBy { it.removePrefix(prefix).removeSuffix(".xml").toInt() }.take(500).toList()

    /** A small archive can unpack to gigabytes, so each part has a limit. */
    private class Limited(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it) }
        private fun count(read: Int) { left -= read; if (left < 0) throw IOException("This document is too large to show") }
    }

    private fun ZipFile.parse(name: String, handler: DefaultHandler): Boolean {
        val entry = getEntry(name) ?: return false
        Limited(getInputStream(entry), PART_BYTES).use { SAXParserFactory.newInstance().apply { isNamespaceAware = false }.newSAXParser().parse(it, handler) }
        return true
    }

    private open class Reader : DefaultHandler() {
        // Office files never need a document type, and one could point at other files.
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
        fun local(name: String) = name.substringAfter(':')
    }

    private fun ZipFile.paragraphs(name: String): List<String> {
        val result = mutableListOf<String>()
        val line = StringBuilder()
        var reading = false
        val found = parse(name, object : Reader() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
                when (local(qName)) {
                    "t" -> reading = true
                    "tbl" -> depth++
                    "tab" -> line.append('\t')
                    "br", "cr" -> line.append('\n')
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (local(qName)) {
                    "t" -> reading = false
                    "tc" -> line.append(" | ")
                    // Inside a table the row is the line.
                    "p" -> if (depth == 0) flush() else line.append(' ')
                    "tr" -> flush()
                    "tbl" -> depth--
                }
            }

            private var depth = 0
            override fun characters(ch: CharArray, start: Int, length: Int) { if (reading) line.append(ch, start, length) }
            private fun flush() {
                line.toString().trim().trimEnd('|').trim().takeIf { it.isNotEmpty() && result.size < 20_000 }?.let(result::add)
                line.setLength(0)
            }
        })
        if (!found) throw IOException("This document has no text part")
        return result
    }

    private fun ZipFile.sheets(): List<OfficePage> {
        val strings = mutableListOf<String>()
        parse("xl/sharedStrings.xml", object : Reader() {
            private val text = StringBuilder()
            private var reading = false
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
                if (local(qName) == "si") text.setLength(0) else if (local(qName) == "t") reading = true
            }
            override fun endElement(uri: String?, localName: String?, qName: String) {
                if (local(qName) == "si") strings += text.toString() else if (local(qName) == "t") reading = false
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { if (reading) text.append(ch, start, length) }
        })
        val targets = mutableMapOf<String, String>()
        parse("xl/_rels/workbook.xml.rels", object : Reader() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
                if (local(qName) == "Relationship") targets[attributes?.getValue("Id").orEmpty()] = attributes?.getValue("Target").orEmpty()
            }
        })
        val names = mutableListOf<Pair<String, String>>()
        parse("xl/workbook.xml", object : Reader() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
                if (local(qName) == "sheet") names += attributes?.getValue("name").orEmpty() to targets[attributes?.getValue("r:id")].orEmpty()
            }
        })
        return names.take(50).mapNotNull { (name, target) ->
            val path = if (target.startsWith("/")) target.drop(1) else "xl/$target"
            rows(path, strings)?.let { OfficePage(name.ifBlank { "Sheet" }, rows = it) }
        }
    }

    private fun ZipFile.rows(path: String, strings: List<String>): List<List<String>>? {
        val rows = mutableListOf<List<String>>()
        val found = parse(path, object : Reader() {
            private var row = mutableListOf<String>()
            private val value = StringBuilder()
            private var type: String? = null
            private var column = 0
            private var reading = false
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
                when (local(qName)) {
                    "row" -> row = mutableListOf()
                    "c" -> {
                        type = attributes?.getValue("t")
                        column = attributes?.getValue("r")?.takeWhile { it.isLetter() }?.fold(0) { sum, c -> sum * 26 + (c.uppercaseChar() - 'A' + 1) }?.minus(1) ?: row.size
                        value.setLength(0)
                    }
                    "v", "t" -> reading = true
                }
            }
            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (local(qName)) {
                    "v", "t" -> reading = false
                    "c" -> if (column in row.size until COLUMNS || column in 0 until row.size) {
                        while (row.size <= column) row += ""
                        row[column] = when (type) {
                            "s" -> strings.getOrNull(value.toString().trim().toIntOrNull() ?: -1).orEmpty()
                            "b" -> if (value.toString().trim() == "1") "TRUE" else "FALSE"
                            else -> value.toString()
                        }
                    }
                    "row" -> if (rows.size < ROWS && row.any { it.isNotBlank() }) rows += row
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { if (reading) value.append(ch, start, length) }
        })
        return rows.takeIf { found }
    }
}
