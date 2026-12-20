package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.protocol.Message
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineTest {
    private val zone = ZoneOffset.UTC
    private val nine = 1_767_258_000_000L

    private fun message(id: String, at: Long, kind: String = "text", role: String = "bot", hidden: Boolean = false) = Message.from(buildJsonObject {
        put("id", id); put("at", at); put("kind", kind); put("role", role); put("text", id)
        if (hidden) put("quietRun", JsonPrimitive(true))
        if (kind == "activity") put("tool", buildJsonObject { put("name", "Read") })
    })!!

    @Test
    fun consecutiveStepsFoldIntoOne() {
        val entries = timeline(listOf(
            message("q", nine, role = "user"),
            message("t1", nine + 1_000, "activity"),
            message("t2", nine + 2_000, "activity"),
            message("a", nine + 3_000),
            message("t3", nine + 4_000, "activity"),
        ), zone)
        assertEquals(listOf("q", "steps-t1", "a", "steps-t3"), entries.map { it.key })
        assertEquals(listOf("t1", "t2"), (entries[1] as Entry.Steps).steps.map { it.id })
    }

    @Test
    fun sessionsOpenAfterAnHourOrOnANewDay() {
        val entries = timeline(listOf(
            message("a", nine),
            message("b", nine + 59 * 60_000),
            message("c", nine + 2 * 3_600_000),
            message("d", nine + 15 * 3_600_000),
        ), zone)
        assertEquals(listOf(nine, null, nine + 2 * 3_600_000, nine + 15 * 3_600_000), entries.map { it.opensAt })
    }

    @Test
    fun hiddenMessagesAreLeftOut() {
        val entries = timeline(listOf(message("a", nine), message("quiet", nine + 1, hidden = true), message("b", nine + 2)), zone)
        assertEquals(listOf("a", "b"), entries.map { it.key })
    }

    @Test
    fun latestReplySkipsStepsButNotTheUser() {
        val replied = timeline(listOf(message("q", nine, role = "user"), message("a", nine + 1), message("t", nine + 2, "activity")), zone).asReversed()
        assertEquals("a", latestReply(replied)?.id)
        val asked = timeline(listOf(message("a", nine), message("q", nine + 1, role = "user")), zone).asReversed()
        assertEquals(null, latestReply(asked))
    }

    @Test
    fun cutsNeverSplitEmoji() {
        val crying = "so \uD83D\uDE2D!"
        assertEquals(5, safeCut(crying, 4))
        val family = "a\uD83D\uDC69\u200D\uD83D\uDC67b"
        assertEquals(6, safeCut(family, 2))
        assertEquals(6, safeCut(family, 3))
        assertEquals(1, safeCut(family, 1))
        assertEquals(family.length, safeCut(family, 99))
    }

    @Test
    fun revealCatchesUpFasterWhenBehind() {
        assertEquals(55f, revealSpeed(3))
        assertEquals(1800f, revealSpeed(5_000))
        assertEquals(true, revealSpeed(200) > revealSpeed(40))
    }

    private fun compaction(id: String, at: Long, by: String, fresh: String? = null, firstKeptId: String? = null, awayHours: Double? = null) = Message.from(buildJsonObject {
        put("id", id); put("at", at); put("kind", "compaction"); put("role", "bot"); put("text", "")
        put("compaction", buildJsonObject {
            put("by", by)
            fresh?.let { put("fresh", it) }
            firstKeptId?.let { put("firstKeptId", it) }
            awayHours?.let { put("awayHours", it) }
        })
    })!!

    @Test
    fun compactionHidesSilentRowsOrdersFreshBeforeKeptAndSkipsLatestReply() {
        val a = message("a", nine, role = "user")
        val silent = compaction("silent", nine + 1_000, by = "harness")
        val reply = message("reply", nine + 2_000)
        val b = message("b", nine + 3_000, role = "user")
        val fresh = compaction("fresh", nine + 4_000, by = "harness", fresh = "idle", firstKeptId = "b")
        val person = compaction("person", nine + 5_000, by = "person")

        val entries = timeline(listOf(a, silent, reply, b, fresh, person), zone)
        assertEquals(listOf("a", "reply", "fresh", "b", "person"), entries.map { it.key })
        assertEquals("reply", latestReply(listOf(entries.first(), entries[1], entries[2], entries[4]).asReversed())?.id)
        val onlyAfterReply = timeline(listOf(a, reply, person), zone).asReversed()
        assertEquals("reply", latestReply(onlyAfterReply)?.id)

        // When firstKeptId is absent (on an unloaded older page) or already after the marker, order stays unchanged.
        val unloadedTarget = compaction("fresh-missing", nine + 6_000, by = "harness", fresh = "idle", firstKeptId = "missing")
        val alreadyOrdered = compaction("fresh-ordered", nine + 7_000, by = "harness", fresh = "idle", firstKeptId = "after")
        val after = message("after", nine + 8_000)
        assertEquals(listOf(a, unloadedTarget, alreadyOrdered, after).map { it.id }, freshStartsFirst(listOf(a, unloadedTarget, alreadyOrdered, after)).map { it.id })
    }
}
