package bot.openbot.nativeapp.ui.settings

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
