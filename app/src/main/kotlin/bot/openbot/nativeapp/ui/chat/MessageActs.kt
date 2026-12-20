package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Message

/** What a held message offers, in the order the phone app's menu lists them (src/components/message-menu.tsx). */
enum class Act(val label: String) {
    Reply("Reply to message"),
    Copy("Copy message"),
    Select("Select text"),
    Share("Share"),
    ReadAloud("Read this aloud"),
    Regenerate("Regenerate response"),
    Edit("Edit message"),
    DeleteDown("Delete from here down"),
    Pin("Pin message"),
    Unpin("Unpin message"),
    Branch("Branch into new chat"),
    Report("Report this reply"),
}

/**
 * [botChat]: a conversation with one bot, where edit, regenerate and truncate exist; a room has none of them.
 * [lastBotText]: the newest bot text in the conversation, the only reply that can be asked for again.
 */
fun actsFor(message: Message, text: String, botChat: Boolean, lastBotText: String?, busy: Boolean, pinnedId: String?, online: Boolean): List<Act> {
    val local = message.id.startsWith(Workspace.LOCAL)
    val hasText = text.isNotBlank()
    if (local) return listOfNotNull(if (hasText) Act.Copy else null, if (hasText) Act.Select else null)
    val acts = mutableListOf<Act>()
    if (online) acts += Act.Reply
    if (hasText) acts += listOf(Act.Copy, Act.Select, Act.Share)
    if (!message.isUser && hasText) acts += Act.ReadAloud
    if (online && botChat) {
        if (!message.isUser && message.id == lastBotText && !busy) acts += Act.Regenerate
        if (message.isUser && hasText) acts += Act.Edit
        acts += Act.DeleteDown
    }
    if (online) acts += if (pinnedId == message.id) Act.Unpin else Act.Pin
    if (online && hasText && (botChat || !message.isUser && message.from != null)) acts += Act.Branch
    if (!message.isUser && hasText) acts += Act.Report
    return acts
}

/** The person's message a regenerate resends: the newest one before [reply]. */
fun lastUserBefore(messages: List<Message>, reply: Message): Message? {
    val at = messages.indexOfFirst { it.id == reply.id }
    if (at < 0) return null
    return messages.subList(0, at).lastOrNull { it.isUser && it.kind == "text" && !it.id.startsWith(Workspace.LOCAL) }
}

private val LINK = Regex("""https?://[^\s<>()"'\]]+""")

/** Links a message holds, as written, without trailing punctuation; each once. */
fun linksIn(text: String): List<String> =
    LINK.findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')') }.distinct().toList()

private val FENCE = Regex("""```[^\n]*\n([\s\S]*?)```""")

/** The code of every fenced block, in order. */
fun codeIn(text: String): List<String> = FENCE.findAll(text).map { it.groupValues[1].trimEnd('\n') }.filter { it.isNotBlank() }.toList()

/** The mail the phone app opens to report a reply (src/mobile/MobileApp.tsx). */
fun reportMail(message: Message, text: String): Triple<String, String, String> = Triple(
    "hello@dusk.bot",
    "Report a bot reply",
    "This reply from one of my bots seemed harmful or wrong:\n\n${text.take(1_500)}\n\n(Message ${message.id})\n\nWhat was wrong with it:\n",
)

/** The quote a branched conversation starts with: the message as a markdown quote, cut to [max] characters. */
fun branchQuote(text: String, max: Int = 600): String {
    val cut = if (text.length > max) text.take(max).trimEnd() + "…" else text
    return cut.lines().joinToString("\n") { "> $it" } + "\n\n"
}
