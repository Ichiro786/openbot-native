package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Who answers a message in a room that names nobody; the wire's `defaultResponder`. */
sealed interface Responder {
    /** Every member answers, side by side. */
    data object Everyone : Responder
    /** Only the members a message @mentions answer. */
    data object Mentions : Responder
    /** OpenBot picks the member best placed to answer each message. */
    data object Auto : Responder
    /** One member answers; as [leader] it may hand parts to the others. */
    data class Member(val botId: String, val leader: Boolean = false) : Responder

    fun toJson(): JsonObject = buildJsonObject {
        when (this@Responder) {
            Everyone -> put("kind", "everyone")
            Mentions -> put("kind", "mentions")
            Auto -> { put("kind", "auto"); put("by", "OpenBot") }
            is Member -> {
                put("kind", "member")
                put("botId", botId)
                if (leader) put("leader", true)
            }
        }
    }

    companion object {
        fun from(o: JsonObject?): Responder? = when (o?.str("kind")) {
            "everyone" -> Everyone
            "mentions" -> Mentions
            "auto" -> Auto
            "member" -> o.str("botId")?.let { Member(it, o.bool("leader") == true) }
            else -> null
        }
    }
}

val Room.responder: Responder? get() = Responder.from(raw.obj("defaultResponder"))

/** A one-to-one channel the workspace keeps for a bot, not a room people made. */
val Room.direct: Boolean get() = raw.bool("dm") == true

/** Moves [botIds] into this order where they stand in [all]; every other id keeps its place. */
fun reordered(all: List<String>, botIds: List<String>): List<String> {
    val moving = botIds.filter { it in all }.distinct()
    val slots = all.withIndex().filter { it.value in moving }.map { it.index }
    val next = all.toMutableList()
    slots.forEachIndexed { i, slot -> next[slot] = moving[i] }
    return next
}

/** The @names in [text] that are members, as their ids, in the order written; a longer name wins over one it contains. */
fun mentioned(text: String, members: List<Bot>): List<String> {
    val found = mutableListOf<Pair<Int, String>>()
    var rest = text
    members.filter { it.name.isNotBlank() }.sortedByDescending { it.name.length }.forEach { bot ->
        val pattern = Regex("(^|\\s)@" + Regex.escape(bot.name) + "(?=$|[\\s.,!?;:])", RegexOption.IGNORE_CASE)
        val match = pattern.find(rest) ?: return@forEach
        found += match.range.first to bot.id
        rest = rest.replaceRange(match.range, " ".repeat(match.value.length))
    }
    if (found.isEmpty() && !text.contains("@")) {
        val start = text.trimStart()
        val addressed = members.filter { bot ->
            bot.name.isNotBlank() && start.startsWith(bot.name, ignoreCase = true) &&
                start.drop(bot.name.length).let { suffix ->
                    suffix.startsWith(",") || suffix.startsWith(":") ||
                        listOf(" can you ", " please ", " could you ", " what ", " how ").any { suffix.startsWith(it, true) }
                }
        }
        addressed.singleOrNull()?.let { return listOf(it.id) }
    }
    return found.sortedBy { it.first }.map { it.second }
}

/** Every member answering in the active conversation now, earliest first (WireGroup.speakers, else busyBotIds). */
val Room.speakers: List<String> get() =
    raw.arr("speakers")?.mapNotNull { (it as? JsonObject)?.str("botId") }?.takeIf { it.isNotEmpty() }
        ?: raw.arr("busyBotIds")?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull }?.takeIf { it.isNotEmpty() }
        ?: listOfNotNull(raw.str("busyBotId")?.takeIf { it.isNotEmpty() })

/** A member waiting its turn in this room's active conversation, and on whom (WireGroup.queue). */
data class RoomWait(val botId: String, val running: Boolean, val position: Int?, val waitingFor: String?)

val Room.waits: List<RoomWait> get() = raw.arr("queue")?.mapNotNull { item ->
    val o = item as? JsonObject ?: return@mapNotNull null
    if (o.str("threadId")?.let { it != threadId } == true) return@mapNotNull null
    RoomWait(o.str("botId") ?: return@mapNotNull null, o.str("state") == "running", o.int("position"), o.str("waitingForBotId"))
}.orEmpty()

/** Members the person stopped in this room ("stop @Bot"), by bot id. */
val Room.held: Set<String> get() = raw.obj("holds")?.keys.orEmpty()

/** Composer sugar: a leading "/everyone" becomes the "@everyone" mention the workspace routes to every member. */
fun everyoneCommand(text: String): String {
    val trimmed = text.trimStart()
    if (!trimmed.startsWith("/everyone", ignoreCase = true)) return text
    val rest = trimmed.substring("/everyone".length)
    if (rest.isNotEmpty() && !rest.first().isWhitespace()) return text
    return "@everyone" + rest
}

/** Whether [text] addresses every member with @everyone (shared/person-mention.ts reserves the name). */
fun mentionsEveryone(text: String): Boolean = Regex("(^|\\s)@everyone(?=$|[\\s.,!?;:])", RegexOption.IGNORE_CASE).containsMatchIn(text)
