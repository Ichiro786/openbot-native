package bot.openbot.nativeapp.data

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class OfficeTextTest {
    private fun archive(vararg parts: Pair<String, String>) = File.createTempFile("office", ".zip").apply {
        deleteOnExit()
        ZipOutputStream(outputStream()).use { zip -> parts.forEach { (name, text) -> zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() } }
    }

    @Test fun readsAWordDocument() {
        val file = archive("word/document.xml" to """<w:document xmlns:w="w"><w:body>
            <w:p><w:r><w:t>First </w:t></w:r><w:r><w:t>line</w:t></w:r></w:p><w:p/>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Name</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Cost</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            <w:p><w:r><w:t>Last &amp; done</w:t></w:r></w:p></w:body></w:document>""")
        assertEquals(listOf("First line", "Name  | Cost", "Last & done"), OfficeText.read(file, "docx").single().paragraphs)
    }

    @Test fun readsSheetsByNameAndPlace() {
        val file = archive(
            "xl/workbook.xml" to """<workbook xmlns:r="r"><sheets><sheet name="Budget" r:id="rId2"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId2" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to """<sst><si><t>Item</t></si><si><r><t>Two </t></r><r><t>parts</t></r></si></sst>""",
            "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row>
                <row><c r="A2"><f>1+1</f><v>2</v></c><c r="B2" t="b"><v>1</v></c><c r="C2" t="inlineStr"><is><t>typed</t></is></c></row></sheetData></worksheet>""")
        val page = OfficeText.read(file, "xlsx").single()
        assertEquals("Budget", page.title)
        assertEquals(listOf(listOf("Item", "", "Two parts"), listOf("2", "TRUE", "typed")), page.rows)
    }

    @Test fun readsSlidesInOrder() {
        fun slide(text: String) = """<p:sld xmlns:p="p" xmlns:a="a"><a:p><a:r><a:t>$text</a:t></a:r></a:p></p:sld>"""
        val file = archive("ppt/slides/slide10.xml" to slide("ten"), "ppt/slides/slide2.xml" to slide("two"), "ppt/slides/slide1.xml" to slide("one"))
        assertEquals(listOf("one", "two", "ten"), OfficeText.read(file, "pptx").map { it.paragraphs.single() })
    }

    @Test fun refusesAnArchiveThatUnpacksTooFar() {
        val file = archive("word/document.xml" to "<d>" + " ".repeat(17 * 1024 * 1024) + "</d>")
        failsWith<java.io.IOException> { OfficeText.read(file, "docx") }
        failsWith<java.io.IOException> { OfficeText.read(archive("other.txt" to "x"), "docx") }
    }
}

private inline fun <reified E : Throwable> failsWith(block: () -> Unit) {
    try { block() } catch (e: Throwable) { if (e is E) return else throw e }
    throw AssertionError("Expected ${E::class.java.simpleName}")
}
