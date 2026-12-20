package bot.openbot.nativeapp.data

enum class Backdrop { None, Scene, Photo, AgentPage }
enum class SwipeAction { Question, Threads, Browser, Off }

/** Device settings schema only. Existing Appearance controls text, theme, haptics and reduced motion. */
data class OpenBotAppearance(
    val avatarPercent: Int = 100,
    val backdrop: Backdrop = Backdrop.None,
    val backdropPercent: Int = 55,
    val messageColor: String? = null,
    val bubbles: Boolean = true,
    val showThinking: Boolean = true,
    val showSubagents: Boolean = true,
    val showMemoryChanges: Boolean = true,
    val collapseRoutines: Boolean = false,
    val fullVisuals: Boolean = true,
    val swipe: SwipeAction = SwipeAction.Question,
    val animateFaces: Boolean = true,
    val animateComposer: Boolean = true,
    val animateText: Boolean = true,
    val animateSearch: Boolean = true,
    val colorOsMotion: Boolean = false,
) {
    init {
        require(avatarPercent in 80..130 && avatarPercent % 5 == 0)
        require(backdropPercent in 10..100)
    }
}

/** Seed compatibility port of OpenBot packages/brand/src/bloub-avatar.ts. See app/src/main/assets/licenses. */
data class AgentAvatar(val seed: String, val hue: Int? = null, val color: String? = null, val photoUrl: String? = null) {
    val flat get() = flatSuffix.containsMatchIn(seed)
    val shape: String get() {
        namedSuffix.find(seed)?.let { return it.groupValues[1] }
        val shape = shapes[index("shape", shapes.size)]
        return if (shape == "goutte") replacements[index("shape:replacement", replacements.size)] else shape
    }

    // Match JavaScript charCodeAt and Math.imul, including UTF-16 surrogate pairs.
    private fun index(key: String, count: Int): Int {
        val hash = "$seed:$key".fold(0x811c9dc5u) { h, c -> (h xor c.code.toUInt()) * 0x01000193u }
        return (hash % count.toUInt()).toInt()
    }

    private companion object {
        val shapes = listOf("cercle", "galet", "squircle", "capsule", "triangle", "hexagone",
            "nuage", "goutte", "carre", "losange", "pentagone")
        val replacements = shapes - "goutte"
        val namedSuffix = Regex(":(fantome|meduse|poulpe):(?:face|flat):[0-9]+$")
        val flatSuffix = Regex(":flat:[0-9]+$")
    }
}
