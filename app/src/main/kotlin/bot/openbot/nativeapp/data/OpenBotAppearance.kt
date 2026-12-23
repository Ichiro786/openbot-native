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
    val shape get() = namedSuffix.find(seed)?.groupValues?.get(1) ?: seededShape()
    val expression get() = expressions[index("expression", expressions.size)]
    val body get() = "bloub:$seed"
    val hex get() = color ?: hues[hue] ?: automatic[index("color", automatic.size)]

    private fun seededShape(): String {
        val value = seeded[index("shape", seeded.size)]
        return if (value == "goutte") replacements[index("shape:replacement", replacements.size)] else value
    }

    fun withFace(shape: String, expression: String, flat: Boolean = this.flat): AgentAvatar {
        if (this.shape == shape && this.expression == expression && this.flat == flat) return this
        require(shape in shapes && expression in expressions)
        val base = trailingShape.replace(suffix.replace(seed, "").take(100), "")
        val prefix = if (shape in named) "$base:$shape" else base
        val style = if (flat) "flat" else "face"
        for (i in 0 until 10_000) {
            val candidate = copy(seed = "$prefix:$style:$i")
            if (candidate.expression == expression && candidate.seededShape() == (named[shape] ?: shape) &&
                candidate.shape == shape) return candidate
        }
        error("No matching OpenBot avatar seed")
    }

    fun custom(hex: String): AgentAvatar {
        require(validColor.matches(hex))
        val rgb = hex.drop(1).toInt(16)
        val r = rgb shr 16
        val g = rgb shr 8 and 255
        val b = rgb and 255
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = (max - min).toDouble()
        // ipc-agent-identity.ts uses HSL saturation for the fallback hue, including near-white colours.
        if (delta == 0.0 || delta / (255 - kotlin.math.abs(max + min - 255)) < .15)
            return copy(hue = null, color = hex)
        val angle = 60 * when (max) {
            r -> ((g - b) / delta + 6) % 6
            g -> (b - r) / delta + 2
            else -> (r - g) / delta + 4
        }
        return copy(color = hex, hue = hues.keys.minBy { h ->
            val distance = kotlin.math.abs(h - angle)
            minOf(distance, 360 - distance)
        })
    }

    // Match JavaScript charCodeAt and Math.imul, including UTF-16 surrogate pairs.
    private fun index(key: String, count: Int): Int {
        val hash = "$seed:$key".fold(0x811c9dc5u) { h, c -> (h xor c.code.toUInt()) * 0x01000193u }
        return (hash % count.toUInt()).toInt()
    }

    companion object {
        private val seeded = listOf("cercle", "galet", "squircle", "capsule", "triangle", "hexagone",
            "nuage", "goutte", "carre", "losange", "pentagone")
        private val replacements = seeded - "goutte"
        private val named = mapOf("fantome" to "squircle", "meduse" to "galet", "poulpe" to "nuage", "goutte" to "galet")
        val shapes = replacements + named.keys
        val expressions = listOf("neutre", "attentif", "surpris", "excite", "heureux", "hilare", "colere", "triste",
            "effraye", "mefiant", "confus", "curieux", "fier", "timide", "blase", "somnolent")
        val hues = mapOf(0 to "#e8483f", 30 to "#f08a24", 55 to "#f0b429", 100 to "#8ece34",
            150 to "#3ecf8e", 185 to "#2fbfa0", 215 to "#3b93f0", 245 to "#5d67ee", 280 to "#8b5cf6", 320 to "#e152b0")
        private val automatic = hues.filterKeys { it != 100 && it != 245 }.values.toList()
        val swatches = listOf("Red", "Orange", "Yellow", "Lime", "Green", "Cyan", "Sky", "Blue", "Navy",
            "Indigo", "Violet", "Magenta", "Pink", "Wine", "Brown", "Sand", "Grey").zip(
            listOf(hues.getValue(0), hues.getValue(30), hues.getValue(55), hues.getValue(100), hues.getValue(150),
                hues.getValue(185), "#38bdf8", hues.getValue(215), "#34479c", hues.getValue(245), hues.getValue(280),
                hues.getValue(320), "#f27ba5", "#a8324e", "#8b5e3c", "#d6b98c", "#a3a3a3"))
        val validColor = Regex("#[0-9a-f]{6}")
        val validSeed = Regex("[a-z0-9:-]{1,128}")
        fun fromBody(body: String?) = body?.takeIf { it.startsWith("bloub:") }?.drop(6)?.let { AgentAvatar(it) }
        private val suffix = Regex("(?::(?:fantome|meduse|poulpe|goutte))?:(?:face|flat):[0-9]+$")
        private val trailingShape = Regex("(?::(?:fantome|meduse|poulpe|goutte))+$")
        private val namedSuffix = Regex(":(fantome|meduse|poulpe|goutte):(?:face|flat):[0-9]+$")
        private val flatSuffix = Regex(":flat:[0-9]+$")
    }
}
