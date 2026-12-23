package bot.openbot.nativeapp.data

import android.os.Build
import android.os.Trace

/**
 * Named sections in system traces (Perfetto, Macrobenchmark's TraceSectionMetric): `theme.*`. Free when no trace is
 * being recorded. [traced] is for work on one thread; [AsyncTrace] for spans that cross threads or frames.
 */
inline fun <T> traced(name: String, block: () -> T): T {
    Trace.beginSection(name)
    try { return block() } finally { Trace.endSection() }
}

class AsyncTrace(private val name: String) {
    private val cookie = next++
    private var open = false

    fun begin() { if (Build.VERSION.SDK_INT >= 29 && !open) { Trace.beginAsyncSection(name, cookie); open = true } }
    fun end() { if (Build.VERSION.SDK_INT >= 29 && open) { Trace.endAsyncSection(name, cookie); open = false } }

    private companion object { var next = 1 }
}
