package bot.openbot.nativeapp.protocol

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CacheTrimTest {
    private val hour = 60L * 60 * 1000

    private fun file(dir: File, name: String, bytes: Int, modified: Long) =
        File(dir, name).apply { parentFile.mkdirs(); writeBytes(ByteArray(bytes)); setLastModified(modified) }

    @Test fun dropsOldFilesThenOldestUntilWithinBudget() {
        val root = Files.createTempDirectory("cache").toFile()
        val now = 1_000_000_000_000L
        val stale = file(root, "voice/a.m4a", 10, now - 100 * hour)
        val oldest = file(root, "camera/b.jpg", 600, now - 5 * hour)
        val middle = file(root, "shared/c.png", 300, now - 3 * hour)
        val fresh = file(root, "updates/d.apk", 900, now - 60_000)
        val result = CacheTrim.trim(root, now, maxBytes = 1_300, maxAgeMs = 72 * hour, graceMs = 10 * 60_000)
        assertFalse(stale.exists()); assertFalse(oldest.exists())
        assertTrue(middle.exists()); assertTrue(fresh.exists(), "a file still being written is kept")
        assertEquals(1_810, result.before); assertEquals(1_200, result.after); assertEquals(2, result.removed)
        assertFalse(File(root, "voice").exists(), "emptied folders go too")
    }

    @Test fun keepsRecentFilesEvenOverBudget() {
        val root = Files.createTempDirectory("cache").toFile()
        val now = 1_000_000_000_000L
        val a = file(root, "a", 500, now - 1_000)
        val result = CacheTrim.trim(root, now, maxBytes = 100)
        assertTrue(a.exists()); assertEquals(0, result.removed)
    }
}
