package bot.openbot.nativeapp.protocol

/**
 * How a system notification reads outside the app: who spoke (the bot), where (the room, when there is one), and a
 * clean one-paragraph preview with markdown, attachment markup and stray whitespace taken out.
 */
data class NoticeLayout(val sender: String, val conversation: String?, val text: String, val mentionsYou: Boolean)

object NoticeText {
    private val FENCE = Regex("```[\\s\\S]*?(```|$)")
    private val IMAGE = Regex("!\\[[^\\]]*]\\([^)]*\\)")
    private val LINK = Regex("\\[([^\\]]+)]\\((https?://|mailto:)[^)]*\\)")
    private val ATTACHMENT = Regex("<(attachment|file|image)[^>]*>[\\s\\S]*?</\\1>|<(attachment|file|image)[^>]*/>")
    private val LINE_MARK = Regex("(?m)^\\s{0,3}(#{1,6}\\s+|>\\s?|[-*+]\\s+(\\[[ xX]]\\s+)?|\\d{1,3}[.)]\\s+)")
    private val EMPHASIS = Regex("(\\*\\*|__|~~|`)")
    private val SPACE = Regex("\\s+")
    private val YOU = Regex("(^|\\s)@you(?=$|[\\s.,!?;:])", RegexOption.IGNORE_CASE)

    /** [text] as a notification preview: plain words, one paragraph, at most [max] characters. */
    fun clean(text: String, max: Int = 240): String {
        var out = ATTACHMENT.replace(text, " ")
        out = FENCE.replace(out, " [code] ")
        out = IMAGE.replace(out, " [photo] ")
        out = LINK.replace(out) { it.groupValues[1] }
        out = LINE_MARK.replace(out, "")
        out = EMPHASIS.replace(out, "")
        out = out.replace(Regex("(?<![\\w*])\\*(?!\\s)([^*\\n]+?)\\*(?![\\w*])"), "$1")
        out = SPACE.replace(out, " ").trim()
        if (out.length > max) out = out.take(max - 1).trimEnd() + "…"
        return out
    }

    /** Who said what, where: [title] is the workspace's ("Rook in Launch"), used only when the names are missing. */
    fun layout(kind: String?, botName: String?, roomName: String?, title: String?, body: String, personNames: List<String> = emptyList()): NoticeLayout {
        val sender = botName?.takeIf { it.isNotBlank() } ?: title?.substringBefore(" in ")?.takeIf { it.isNotBlank() } ?: "dusk bot"
        val conversation = roomName?.takeIf { it.isNotBlank() } ?: title?.takeIf { " in " in it }?.substringAfter(" in ")?.takeIf { it.isNotBlank() }
        val mentionsYou = kind == "mention" || YOU.containsMatchIn(body) || personNames.any { name ->
            name.isNotBlank() && Regex("(^|\\s)@" + Regex.escape(name) + "(?=$|[\\s.,!?;:])", RegexOption.IGNORE_CASE).containsMatchIn(body)
        }
        val text = clean(body).ifBlank { if (mentionsYou) "Mentioned you" else "New message" }
        return NoticeLayout(sender, conversation, text, mentionsYou)
    }
}
