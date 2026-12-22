package bot.openbot.nativeapp.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import bot.openbot.nativeapp.ui.theme.LocalDusk

@Composable
internal fun searchHeader(list: LazyListState, query: String, content: @Composable () -> Unit): Modifier {
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val state = remember(list, density, query) { SearchScroll(density.density, false) }
    var hidden by remember(state) { mutableStateOf(false) }
    val visible by remember(list, state) { derivedStateOf { !hidden || !list.canScrollBackward } }
    if (LocalDusk.current.reducedMotion) {
        if (visible) content()
    } else AnimatedVisibility(visible) { content() }
    val scroll = remember(state, focus) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y < 0) focus.clearFocus()
                state.scroll(consumed.y, source == NestedScrollSource.UserInput, false, query, !list.canScrollBackward)
                hidden = state.hidden
                return Offset.Zero
            }
        }
    }
    return Modifier.nestedScroll(scroll)
}

internal class SearchScroll(private val density: Float, hidden: Boolean) {
    var hidden = hidden
        private set
    private var travel = 0f

    fun reset() {
        hidden = false
        travel = 0f
    }

    /** Returns whether the empty search field should release focus. */
    fun scroll(dy: Float, userInput: Boolean, focused: Boolean, query: String, atTop: Boolean): Boolean {
        if (dy == 0f) return false
        val clearFocus = userInput && dy < 0f && focused && query.isEmpty()
        if (focused || query.isNotEmpty() || atTop) {
            reset()
            if (!clearFocus || atTop) return clearFocus
        }
        if (travel * dy < 0f) travel = 0f
        travel += dy
        if (travel >= 48f * density) reset()
        if (travel <= -32f * density) {
            hidden = true
            travel = 0f
        }
        return clearFocus
    }
}
