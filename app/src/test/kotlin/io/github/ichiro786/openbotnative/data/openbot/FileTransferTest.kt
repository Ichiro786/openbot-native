package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.*

class FileTransferTest {
    private val folder: File = Files.createTempDirectory("transfer").toFile()
    private val size = RANGE_BYTES * 2 + 5
    private val source = ByteArray(size.toInt()) { (it % 251).toByte() }

    @AfterTest fun clean() { folder.deleteRecursively() }

    @Test fun aBrokenLinkContinuesAtTheLastCheckedPiece() = runBlocking {
        val target = File(folder, "a/movie.mp4")
        val asked = mutableListOf<String>()
        var fail = true
        suspend fun pull() = pullFile("/v1/attachments/f", size, true, target, {}) { path, out, _ ->
            asked += path
            val offset = path.substringAfter("offset=").substringBefore('&').toInt()
            val length = path.substringAfter("length=").toInt()
            if (offset > 0 && fail) { out.write(source, offset, 1000); fail = false; throw IOException("gone") }
            out.write(source, offset, length)
            length
        }
        assertFailsWith<IOException> { pull() }
        assertFalse(target.exists())
        assertEquals(RANGE_BYTES, File(target.path + ".part").length())
        pull()
        assertContentEquals(source, target.readBytes())
        assertEquals(listOf(0L, RANGE_BYTES, RANGE_BYTES, RANGE_BYTES * 2), asked.map { it.substringAfter("offset=").substringBefore('&').toLong() })
        assertFalse(File(target.path + ".part").exists())
    }

    @Test fun anOlderHostSendsTheWholeFile() = runBlocking {
        val target = File(folder, "b.txt")
        File(target.path + ".part").writeText("left over")
        pullFile("/v1/attachments/f", 3, false, target, {}) { path, out, _ -> assertEquals("/v1/attachments/f", path); out.write("abc".toByteArray()); 3 }
        assertEquals("abc", target.readText())
    }

    @Test fun aFileThatChangedIsNotKept() = runBlocking {
        val target = File(folder, "c.bin")
        assertFailsWith<RpcFailure.Malformed> { pullFile("/v1/attachments/f", size, true, target, {}) { _, _, _ -> 0 } }
        assertFalse(target.exists() || File(target.path + ".part").exists())
    }
}
