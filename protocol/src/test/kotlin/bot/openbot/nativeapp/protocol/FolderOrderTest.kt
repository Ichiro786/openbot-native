package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FolderOrderTest {
    @Test fun savedOrderWinsAndNewFoldersSitBesideTheirNaturalNeighbour() {
        val present = listOf("Coding", "Research", "Inbox", "Music")
        // Music is new: naturally after Inbox, so it follows Inbox wherever Inbox went
        assertEquals(listOf("Inbox", "Music", "Coding", "Research"), FolderOrder.ordered(present, listOf("Inbox", "Coding", "Research")))
        assertEquals(present, FolderOrder.ordered(present, emptyList()))
        // folders saved but gone are dropped
        assertEquals(listOf("Research", "Coding"), FolderOrder.ordered(listOf("Coding", "Research"), listOf("Gone", "Research", "Coding")))
    }

    @Test fun readsTheDesktopsSyncedValue() {
        val value = """["builtin:pinned","section:Coding","section:Research and Social","builtin:bots"]"""
        assertEquals(listOf("Coding", "Research and Social"), FolderOrder.names(value))
        assertEquals(emptyList(), FolderOrder.names("not json"))
        assertEquals(emptyList(), FolderOrder.names(null))
    }

    @Test fun writingKeepsBuiltInGroupsWhereTheyWere() {
        val before = """["builtin:pinned","section:A","builtin:channels","section:B","builtin:bots"]"""
        assertEquals(
            """["builtin:pinned","section:B","builtin:channels","section:A","builtin:bots"]""",
            FolderOrder.synced(before, listOf("B", "A")),
        )
        // a folder the value lacked goes after the last named one
        assertEquals(
            """["builtin:pinned","section:B","builtin:channels","section:A","section:C","builtin:bots"]""",
            FolderOrder.synced(before, listOf("B", "A", "C")),
        )
        assertEquals("""["section:X","section:Y"]""", FolderOrder.synced(null, listOf("X", "Y")))
        // round trip
        assertEquals(listOf("B", "A", "C"), FolderOrder.names(FolderOrder.synced(before, listOf("B", "A", "C"))))
    }

    @Test fun readsThePrefFromTheSyncedListing() {
        val prefs = buildJsonObject {
            put(FolderOrder.PREF, buildJsonObject { put("value", """["section:A"]"""); put("at", 42) })
        }
        assertEquals("""["section:A"]""" to 42L, FolderOrder.fromPrefs(prefs))
        assertNull(FolderOrder.fromPrefs(buildJsonObject { }))
    }
}

class FolderMovesTest {
    private val flat = listOf("folder:", "bot1", "folder:Coding", "bot2", "room-r1", "folder:Life", "bot3")

    @Test fun eachChatTakesTheFolderAboveIt() {
        assertEquals(mapOf("bot1" to null, "bot2" to "Coding", "room-r1" to "Coding", "bot3" to "Life"), FolderMoves.folders(flat))
    }

    @Test fun changedListsOnlyMovedChats() {
        val after = listOf("folder:", "folder:Coding", "bot2", "bot1", "room-r1", "folder:Life", "bot3")
        assertEquals(mapOf("bot1" to "Coding"), FolderMoves.changed(flat, after))
        val out = listOf("folder:", "bot1", "bot2", "folder:Coding", "room-r1", "folder:Life", "bot3")
        assertEquals(mapOf("bot2" to null), FolderMoves.changed(flat, out))
    }

    @Test fun aRoomStaysInItsFolderAndNothingGoesAboveTheFirstHeader() {
        // room-r1 at index 4 may move up to index 3 (bot2's slot) but not past the Coding header
        assertEquals(-1, FolderMoves.clamp(flat, "room-r1", -3, fixed = true))
        // nor down past the Life header
        assertEquals(0, FolderMoves.clamp(flat, "room-r1", 2, fixed = true))
        // a bot crosses headers freely, to the end of the list at most, but never above the first header
        assertEquals(3, FolderMoves.clamp(flat, "bot2", 4, fixed = false))
        assertEquals(0, FolderMoves.clamp(flat, "bot1", -1, fixed = false))
        assertEquals(2, FolderMoves.clamp(flat, "bot1", 2, fixed = false))
    }
}
