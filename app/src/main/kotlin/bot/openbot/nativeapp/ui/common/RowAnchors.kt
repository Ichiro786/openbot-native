package bot.openbot.nativeapp.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize

internal val LocalRowAnchors = staticCompositionLocalOf<RowAnchors?> { null }

internal class RowAnchors {
    data class Target(val row: BackMotion.Row, val color: Color)
    data class Measurement(val target: Target, val visibleArea: Float)

    class Page { var coordinates: LayoutCoordinates? = null }
    var page: Page? = null
    private val rows = mutableMapOf<String, MutableList<() -> Measurement?>>()
    private val cache = mutableMapOf<String, Target>()
    private var order = emptyMap<String, Int>()
    private var known: List<String>? = null

    fun updateKeys(keys: List<String>) {
        if (known === keys) return
        known = keys
        order = keys.withIndex().associate { it.value to it.index }
        cache.keys.retainAll(order.keys)
    }

    fun register(key: String, measure: () -> Measurement?): () -> Unit {
        val entries = rows.getOrPut(key) { mutableListOf() }
        entries.add(measure)
        return {
            entries.remove(measure)
            if (entries.isEmpty()) rows.remove(key)
        }
    }

    fun target(key: String): Target? {
        var best: Measurement? = null
        for (measure in rows[key].orEmpty()) {
            val candidate = measure() ?: continue
            if (candidate.visibleArea >= (best?.visibleArea ?: 0f)) best = candidate
        }
        return best?.target?.also { cache[key] = it } ?: cache[key]
    }

    // An uncomposed lazy item has no coordinates yet. Aim toward its end of the list.
    fun edge(key: String, width: Float, height: Float, rowHeight: Float, color: Color): Target? {
        val index = order[key] ?: return null
        val above = rows.keys.mapNotNull { order[it] }.minOrNull()?.let { index < it } ?: (index == 0)
        return Target(BackMotion.Row(0f, if (above) 0f else height - rowHeight, width, rowHeight, 0f), color)
    }
}

@Composable
internal fun Modifier.rowAnchor(key: String, corner: Dp, color: Color): Modifier {
    val anchors = LocalRowAnchors.current ?: return this
    val radius = with(LocalDensity.current) { corner.toPx() }
    class Anchor {
        var coordinates: LayoutCoordinates? = null

        fun measure(): RowAnchors.Measurement? {
            val page = anchors.page?.coordinates?.takeIf { it.isAttached } ?: return null
            val item = coordinates?.takeIf { it.isAttached } ?: return null
            val bounds = page.localBoundingBoxOf(item, clipBounds = false)
            if (bounds.isEmpty) return null
            val row = BackMotion.Row(bounds.left, bounds.top, bounds.width, bounds.height, radius)
            val visible = page.localBoundingBoxOf(item).intersect(page.size.toSize().toRect())
            val area = if (row.isVisible(visible.width, visible.height)) visible.width * visible.height else 0f
            return RowAnchors.Measurement(RowAnchors.Target(row, color), area)
        }
    }
    val anchor = remember(anchors, key, radius, color) { Anchor() }
    DisposableEffect(anchor) {
        val unregister = anchors.register(key, anchor::measure)
        onDispose { unregister() }
    }
    return onGloballyPositioned {
        anchor.coordinates = it
        anchors.target(key)
    }
}

fun chatBoundsKey(botId: String?, roomId: String?): String = if (roomId != null) "chat/room/$roomId" else "chat/bot/$botId"
