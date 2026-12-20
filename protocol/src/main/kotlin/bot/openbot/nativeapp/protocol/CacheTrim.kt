package bot.openbot.nativeapp.protocol

import java.io.File

/**
 * Keeps the app's disk cache inside a budget. Files the app writes there (camera shots, shared exports, voice notes, TTS
 * previews, update APKs, WebView's own cache) are only needed briefly, so the oldest go first: anything past [maxAgeMs],
 * then least recently modified until the total fits [maxBytes]. Files touched within [graceMs] are left alone so a
 * download or an open share isn't pulled from under its reader.
 */
object CacheTrim {
    const val MAX_BYTES: Long = 64L * 1024 * 1024
    const val MAX_AGE_MS: Long = 3L * 24 * 60 * 60 * 1000
    const val GRACE_MS: Long = 10L * 60 * 1000

    data class Result(val before: Long, val after: Long, val removed: Int)

    fun trim(root: File, now: Long = System.currentTimeMillis(), maxBytes: Long = MAX_BYTES, maxAgeMs: Long = MAX_AGE_MS, graceMs: Long = GRACE_MS): Result {
        val files = root.walkBottomUp().filter { it.isFile }.toMutableList()
        val before = files.sumOf { it.length() }
        var total = before
        var removed = 0
        fun drop(f: File) { val size = f.length(); if (f.delete()) { total -= size; removed++ } }
        files.filter { now - it.lastModified() > maxAgeMs }.forEach { drop(it); files.remove(it) }
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            if (now - f.lastModified() < graceMs) continue
            drop(f)
        }
        root.walkBottomUp().filter { it.isDirectory && it != root && it.list()?.isEmpty() == true }.forEach { it.delete() }
        return Result(before, total, removed)
    }
}
