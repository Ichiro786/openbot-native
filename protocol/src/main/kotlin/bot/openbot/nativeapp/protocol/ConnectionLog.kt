package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * What the phone did to reach one workspace, newest last, for the person to read or share when it does not connect.
 * Security: lines hold stages, states, HTTP statuses, error codes and timings. [add] drops anything that looks like a key,
 * a token or an address, so a line built carelessly still cannot leak one.
 */
class ConnectionLog(private val capacity: Int = 120, private val clock: () -> Long = System::currentTimeMillis) {
    data class Entry(val at: Long, val text: String)

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries

    fun add(text: String) {
        val line = clean(text)
        _entries.update { (it + Entry(clock(), line)).takeLast(capacity) }
    }

    fun restore(kept: List<Entry>) { _entries.update { (kept + it).takeLast(capacity) } }

    fun clear() { _entries.value = emptyList() }

    fun encode(): String = _entries.value.joinToString("\n") { "${it.at}\t${it.text}" }

    fun report(title: String): String = buildString {
        appendLine(title)
        _entries.value.forEach { appendLine("${TIME.format(Instant.ofEpochMilli(it.at))}  ${it.text}") }
    }

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)
        private val SECRET = Regex("""\b(ibk|omc|sk|pk|ghp|xox[a-z]?)[_-][A-Za-z0-9_-]{6,}""")
        private val URL = Regex("""[a-z][a-z0-9+.-]*://\S+""", RegexOption.IGNORE_CASE)
        private val LONG = Regex("""[A-Za-z0-9_\-+/=]{32,}""")

        fun clean(text: String): String = text.replace('\n', ' ').replace('\t', ' ')
            .replace(SECRET, "[key]").replace(URL, "[address]").replace(LONG, "[redacted]").take(240)

        fun decode(text: String?): List<Entry> = text.orEmpty().lineSequence().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else line.substring(0, tab).toLongOrNull()?.let { Entry(it, clean(line.substring(tab + 1))) }
        }.toList()
    }
}
