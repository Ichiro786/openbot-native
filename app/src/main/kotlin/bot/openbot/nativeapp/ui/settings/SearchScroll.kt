package bot.openbot.nativeapp.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.motion

/** Collapsible header bound to a [LazyListState], sharing the rc12 [SearchScroll] mechanism and physics. */
@Composable
internal fun searchHeader(
    list: LazyListState,
    query: String,
    pinned: Boolean = false,
    content: @Composable () -> Unit,
): Modifier = searchHeaderCore(
    key = list,
    atTop = { !list.canScrollBackward },
    query = query,
    pinned = pinned,
    content = content,
)

/** Collapsible header bound to a [LazyGridState], sharing the rc12 [SearchScroll] mechanism and physics. */
@Composable
internal fun searchHeader(
    grid: LazyGridState,
    query: String,
    pinned: Boolean = false,
    content: @Composable () -> Unit,
): Modifier = searchHeaderCore(
    key = grid,
    atTop = { !grid.canScrollBackward },
    query = query,
    pinned = pinned,
    content = content,
)

@Composable
private fun searchHeaderCore(
    key: Any,
    atTop: () -> Boolean,
    query: String,
    pinned: Boolean,
    content: @Composable () -> Unit,
): Modifier {
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val currentQuery by rememberUpdatedState(query)
    val currentAtTop by rememberUpdatedState(atTop)
    val state = remember(key, density) { SearchScroll(density.density, false) }
    var hidden by remember(state) { mutableStateOf(false) }

    LaunchedEffect(state, key) {
        snapshotFlow { currentAtTop() }.collect { top ->
            if (top) {
                state.reset()
                hidden = false
            }
        }
    }
    LaunchedEffect(state, query.isNotEmpty(), pinned) {
        if (query.isNotEmpty() || pinned) {
            state.reset()
            hidden = false
        }
    }

    val visible by remember(state, key) {
        derivedStateOf { pinned || currentQuery.isNotEmpty() || !hidden || currentAtTop() }
    }
    val m = motion
    if (LocalOpenBot.current.reducedMotion) {
        if (visible) content()
    } else {
        AnimatedVisibility(
            visible = visible,
            enter = expandVertically(m.size, expandFrom = Alignment.Top) + fadeIn(m.effectsFast()),
            exit = shrinkVertically(m.sizeFast, shrinkTowards = Alignment.Top) + fadeOut(m.effectsFast()),
        ) { content() }
    }

    val scroll = remember(state, focus) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y < 0) focus.clearFocus()
                state.scroll(
                    dy = consumed.y,
                    userInput = source == NestedScrollSource.UserInput,
                    focused = false,
                    query = currentQuery,
                    atTop = currentAtTop(),
                )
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
