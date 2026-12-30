package bot.openbot.nativeapp.data

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.hypot

/** A point in a photo, from 0 to 1 on both sides, so it holds at any size. */
data class Corner(val x: Float, val y: Float)

/**
 * Finds the sheet of paper in a photo: the largest bright patch that fills its own four corners. [light] holds one
 * brightness (0..255) per pixel. Null when nothing looks like a page, and then the person sets the corners.
 */
internal fun findPage(light: IntArray, width: Int, height: Int): List<Corner>? {
    if (width < 8 || height < 8 || light.size != width * height) return null
    val cut = brightCut(light)
    val seen = BooleanArray(light.size)
    val queue = IntArray(light.size)
    var best: IntArray? = null
    var most = 0
    for (start in light.indices) {
        if (seen[start] || light[start] <= cut) continue
        var head = 0; var tail = 0
        queue[tail++] = start; seen[start] = true
        // The extremes along the two diagonals are the corners of anything close to a rectangle.
        val far = intArrayOf(start, start, start, start)
        while (head < tail) {
            val at = queue[head++]; val x = at % width; val y = at / width
            fun sum(i: Int) = i % width + i / width
            fun gap(i: Int) = i % width - i / width
            if (x + y < sum(far[0])) far[0] = at
            if (x - y > gap(far[1])) far[1] = at
            if (x + y > sum(far[2])) far[2] = at
            if (x - y < gap(far[3])) far[3] = at
            if (x > 0) (at - 1).let { if (!seen[it] && light[it] > cut) { seen[it] = true; queue[tail++] = it } }
            if (x < width - 1) (at + 1).let { if (!seen[it] && light[it] > cut) { seen[it] = true; queue[tail++] = it } }
            if (y > 0) (at - width).let { if (!seen[it] && light[it] > cut) { seen[it] = true; queue[tail++] = it } }
            if (y < height - 1) (at + width).let { if (!seen[it] && light[it] > cut) { seen[it] = true; queue[tail++] = it } }
        }
        if (tail > most) { most = tail; best = far }
    }
    val corners = best?.map { it % width to it / width } ?: return null
    val area = abs(corners.indices.sumOf { i -> val (x1, y1) = corners[i]; val (x2, y2) = corners[(i + 1) % 4]; (x1 * y2 - x2 * y1).toDouble() }) / 2
    // Writing leaves holes in a page, so it need not be full. A patch much larger than its corners is no page.
    if (area < light.size * 0.15 || most < area * 0.6 || most > area * 1.25) return null
    return corners.map { (x, y) -> Corner((x / (width - 1f)).coerceIn(0f, 1f), (y / (height - 1f)).coerceIn(0f, 1f)) }
}

/** The brightness that best splits a photo into two groups (Otsu). */
private fun brightCut(light: IntArray): Int {
    val count = IntArray(256)
    light.forEach { count[it.coerceIn(0, 255)]++ }
    val total = light.size.toDouble()
    val sum = count.indices.sumOf { it.toDouble() * count[it] }
    var below = 0.0; var belowSum = 0.0; var best = 127; var widest = -1.0
    for (level in 0..254) {
        below += count[level]; belowSum += level.toDouble() * count[level]
        if (below == 0.0 || below == total) continue
        val gap = belowSum / below - (sum - belowSum) / (total - below)
        val spread = below * (total - below) * gap * gap
        if (spread > widest) { widest = spread; best = level }
    }
    return best
}

/** The size of the flattened page for these corners in a photo of [width] by [height], its longer side at most [most]. */
internal fun pageSize(corners: List<Corner>, width: Int, height: Int, most: Int = 2_000): Pair<Int, Int> {
    fun side(a: Int, b: Int) = hypot((corners[a].x - corners[b].x) * width, (corners[a].y - corners[b].y) * height)
    val wide = maxOf(side(0, 1), side(3, 2), 1f); val tall = maxOf(side(0, 3), side(1, 2), 1f)
    val scale = minOf(1f, most / maxOf(wide, tall))
    return (wide * scale).toInt().coerceAtLeast(1) to (tall * scale).toInt().coerceAtLeast(1)
}

internal class ScanPage(val width: Int, val height: Int, val jpeg: ByteArray)

/** A PDF with one JPEG on each page. The pictures go in as they are, so nothing is lost and the file stays small. */
internal fun scanPdf(pages: List<ScanPage>): ByteArray {
    val out = ByteArrayOutputStream()
    val starts = mutableListOf<Int>()
    fun text(value: String) = out.write(value.toByteArray(Charsets.ISO_8859_1))
    fun part(body: () -> Unit) { starts += out.size(); text("${starts.size} 0 obj\n"); body(); text("\nendobj\n") }
    text("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n")
    part { text("<</Type/Catalog/Pages 2 0 R>>") }
    part { text("<</Type/Pages/Count ${pages.size}/Kids[${pages.indices.joinToString(" ") { "${3 + it * 3} 0 R" }}]>>") }
    pages.forEachIndexed { index, page ->
        val at = 3 + index * 3
        // A4 on its longer side, in points.
        val scale = 842.0 / maxOf(page.width, page.height)
        val wide = "%.2f".format(java.util.Locale.ROOT, page.width * scale); val tall = "%.2f".format(java.util.Locale.ROOT, page.height * scale)
        val draw = "q $wide 0 0 $tall 0 0 cm /P Do Q"
        part { text("<</Type/Page/Parent 2 0 R/MediaBox[0 0 $wide $tall]/Resources<</XObject<</P ${at + 2} 0 R>>>>/Contents ${at + 1} 0 R>>") }
        part { text("<</Length ${draw.length}>>stream\n$draw\nendstream") }
        part {
            text("<</Type/XObject/Subtype/Image/Width ${page.width}/Height ${page.height}/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length ${page.jpeg.size}>>stream\n")
            out.write(page.jpeg); text("\nendstream")
        }
    }
    val table = out.size()
    text("xref\n0 ${starts.size + 1}\n0000000000 65535 f \n")
    starts.forEach { text("%010d 00000 n \n".format(java.util.Locale.ROOT, it)) }
    text("trailer\n<</Size ${starts.size + 1}/Root 1 0 R>>\nstartxref\n$table\n%%EOF\n")
    return out.toByteArray()
}
