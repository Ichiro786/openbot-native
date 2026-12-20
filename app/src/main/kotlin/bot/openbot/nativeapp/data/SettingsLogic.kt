package bot.openbot.nativeapp.data

private val whitespace = Regex("\\s+")

internal fun matchesSetting(query: String, vararg terms: String): Boolean =
    query.trim().split(whitespace).all { word -> terms.any { it.contains(word, ignoreCase = true) } }

internal fun emailError(input: String): String? =
    if (input.trim().matches(Regex("""[^\s@]+@[^\s@.]+(?:\.[^\s@.]+)+"""))) null else "Enter a complete email address."

internal fun keyError(input: String): String? = when {
    input.isBlank() -> "Enter an API key."
    input.trim().length > 4096 -> "API keys can contain up to 4096 characters."
    input.trim().any(Char::isWhitespace) -> "Check the key for spaces or line breaks."
    else -> null
}

internal fun draftKey(place: String, bot: String?, room: String?, thread: String): String =
    listOf(place, bot, room, thread).joinToString("|") { if (it == null) "-" else "${it.length}:$it" }
