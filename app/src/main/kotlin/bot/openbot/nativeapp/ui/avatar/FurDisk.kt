package bot.openbot.nativeapp.ui.avatar

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Private, disposable artwork only. All operations run on the single fur worker. */
internal class FurDisk(private val dir: File, private val limit: Long = 24L * 1024 * 1024) {
    private fun file(key: FurKey) = File(dir, "${key.version}_${key.shape}_${key.color}_${key.size}.png")

    fun <T> read(key: FurKey, decode: (InputStream) -> T?): T? {
        val file = file(key)
        if (!file.isFile) return null
        val result = file.inputStream().buffered().use(decode)
        if (result == null) file.delete()
        return result
    }

    fun touch(key: FurKey) = file(key).setLastModified(System.currentTimeMillis())

    fun write(key: FurKey, encode: (OutputStream) -> Unit) {
        dir.mkdirs()
        val temp = File(dir, "pending")
        try {
            temp.outputStream().buffered().use(encode)
            if (temp.renameTo(file(key))) recent()
        } finally {
            temp.delete()
        }
    }

    fun recent(): List<FurKey> {
        var remaining = limit
        var entries = 0
        return dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.mapNotNull { file ->
            val parts = file.nameWithoutExtension.split('_')
            val color = parts.getOrNull(2)?.toIntOrNull()
            val size = parts.getOrNull(3)?.toIntOrNull()
            if (parts.size != 4 || parts[0] != FurVersion.toString() || color == null || size == null ||
                entries >= 128 || file.length() > remaining) {
                file.delete()
                null
            } else {
                entries++
                remaining -= file.length()
                FurKey(parts[1], color, size)
            }
        }
    }
}
