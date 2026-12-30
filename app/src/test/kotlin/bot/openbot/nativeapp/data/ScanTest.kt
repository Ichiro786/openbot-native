package bot.openbot.nativeapp.data

import org.junit.Assert.*
import org.junit.Test

class ScanTest {
    /** A bright sheet with corners at these pixels on a dark table, with lines of writing on it. */
    private fun photo(width: Int, height: Int, sheet: List<Pair<Int, Int>>) = IntArray(width * height) { at ->
        val x = at % width; val y = at / width
        val inside = sheet.indices.all { i -> val (x1, y1) = sheet[i]; val (x2, y2) = sheet[(i + 1) % 4]; (x2 - x1) * (y - y1) - (y2 - y1) * (x - x1) >= 0 }
        if (!inside) 40 + (x * 7 + y * 3) % 20 else if (y % 9 == 0 && x % 11 in 2..8) 60 else 225
    }

    @Test fun `a tilted sheet is found by its corners`() {
        val sheet = listOf(30 to 20, 130 to 35, 120 to 180, 22 to 170)
        val found = findPage(photo(160, 210, sheet), 160, 210)!!
        found.zip(sheet).forEach { (corner, real) ->
            assertEquals(real.first / 159f, corner.x, 0.03f)
            assertEquals(real.second / 209f, corner.y, 0.03f)
        }
    }

    @Test fun `a photo without a sheet leaves the corners to the person`() {
        assertNull(findPage(IntArray(100 * 100) { 120 }, 100, 100))
        assertNull(findPage(IntArray(100 * 100) { if (it % 100 < 6) 240 else 20 }, 100, 100))
        assertNull(findPage(IntArray(4), 2, 2))
    }

    @Test fun `the page keeps its own shape and has a largest size`() {
        val whole = listOf(Corner(0f, 0f), Corner(1f, 0f), Corner(1f, 1f), Corner(0f, 1f))
        assertEquals(1000 to 500, pageSize(whole, 1000, 500))
        assertEquals(2000 to 1000, pageSize(whole, 8000, 4000))
        assertEquals(500 to 500, pageSize(listOf(Corner(0f, 0f), Corner(.5f, 0f), Corner(.5f, 1f), Corner(0f, 1f)), 1000, 500))
    }

    @Test fun `the PDF points at every part and holds the pictures unchanged`() {
        val jpegs = listOf(ByteArray(300) { it.toByte() }, ByteArray(77) { (it * 3).toByte() })
        val pdf = scanPdf(listOf(ScanPage(600, 800, jpegs[0]), ScanPage(800, 600, jpegs[1])))
        val text = String(pdf, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4") && text.endsWith("%%EOF\n"))
        assertTrue("/Count 2/Kids[3 0 R 6 0 R]" in text)
        val table = text.substringAfter("startxref\n").substringBefore("\n").toInt()
        assertTrue(text.startsWith("xref\n0 9\n", table))
        text.substring(table).lines().drop(3).take(8).forEachIndexed { index, line -> assertTrue(text.startsWith("${index + 1} 0 obj\n", line.take(10).toInt())) }
        jpegs.forEach { assertTrue(String(it, Charsets.ISO_8859_1) in text) }
    }
}
