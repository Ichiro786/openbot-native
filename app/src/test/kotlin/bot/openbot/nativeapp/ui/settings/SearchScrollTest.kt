package bot.openbot.nativeapp.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchScrollTest {
    private val state = SearchScroll(2f, false)
    private fun move(dy: Float, user: Boolean = true, focused: Boolean = false, query: String = "", top: Boolean = false) =
        state.scroll(dy, user, focused, query, top)

    @Test fun thresholdsScaleWithDensity() {
        move(-63f)
        assertFalse(state.hidden)
        move(-1f)
        assertTrue(state.hidden)
        move(95f)
        assertTrue(state.hidden)
        move(1f)
        assertFalse(state.hidden)
    }

    @Test fun reversalRestartsTravel() {
        move(-64f)
        move(90f)
        move(-1f)
        move(6f)
        assertTrue(state.hidden)
    }

    @Test fun overscrollPreservesTravelAndFocus() {
        move(-60f)
        assertFalse(move(0f, focused = true))
        move(-4f)
        assertTrue(state.hidden)
    }

    @Test fun reachingTopRevealsAndResets() {
        move(-64f)
        move(-63f)
        move(1f, top = true)
        move(-1f)
        assertFalse(state.hidden)
    }

    @Test fun emptyFocusOnlyClearsOnDownwardUserDrag() {
        assertFalse(move(-80f, user = false, focused = true))
        assertFalse(move(10f, focused = true))
        assertFalse(state.hidden)
        assertTrue(move(-60f, focused = true))
        move(-4f)
        assertTrue(state.hidden)
    }

    @Test fun queryLocksSearchAndClearsTravel() {
        move(-63f)
        assertFalse(move(-80f, focused = true, query = "a"))
        assertFalse(move(-80f, query = "a"))
        move(-1f)
        assertFalse(state.hidden)
    }
}
