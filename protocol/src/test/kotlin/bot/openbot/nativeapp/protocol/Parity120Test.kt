package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class Parity120Test {
    @Test fun duplicateIsPausedCopyWithoutState() {
        val raw = buildJsonObject {
            put("id", "r1"); put("name", "Morning"); put("prompt", "Brief"); put("botId", "b1")
            put("enabled", true); put("schedule", buildJsonObject { put("type", "daily"); put("time", "09:00") })
            put("nextRunAt", 123); put("failureStreak", 2); put("resultsThreadId", "t1")
        }
        val input = RoutineDuplicate.input(Routine("r1", "Morning", "b1", true, "Brief", raw))
        assertEquals("Morning copy", input.str("name"))
        assertEquals(false, input.bool("enabled"))
        assertNotNull(input.obj("schedule"))
        assertNull(input["id"]); assertNull(input["nextRunAt"]); assertNull(input["failureStreak"])
    }

    @Test fun voiceInputRoundTrip() {
        val value = SyncedVoiceInput("openai", "en-GB", mapOf("openai" to "gpt-4o-transcribe"), false, "", true, "claude", "haiku", 42)
        assertEquals(value, SyncedVoiceInput.from(value.toJson()))
    }

    @Test fun newerPairingLink() {
        fun link(v: Int): String {
            val json = """{"v":$v,"workspace":{"name":"Studio","kind":"server"},"grant":{"id":"g","secret":"s","expiresAt":9999999999999},"via":[{"kind":"https","url":"https://example.com"}]}"""
            val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())
            return "openbot-native://pair?m=$encoded"
        }
        assertTrue(pairingLinkIsNewer(link(MOBILE_LINK_VERSION + 1)))
        assertFalse(pairingLinkIsNewer(link(MOBILE_LINK_VERSION)))
        assertEquals(Scanned.NewerApp, Links.readScanned(link(MOBILE_LINK_VERSION + 1)))
    }

    @Test fun modelSearchProvidersFirst() {
        fun inst(id: String, name: String, vararg models: String) = Instance(
            id, name, id, true, null, models.firstOrNull(),
            models.map { ModelOption(it, it) }, emptyList(),
        )
        val ready = listOf(
            inst("a", "Alpha", "nous-small"),
            inst("nous", "Nous Portal", "hermes-4", "glm"),
        )
        val found = ModelCatalog.search(ready, "nous")
        assertEquals(listOf("nous", "a"), found.map { it.id })
        assertEquals(2, found[0].models.size)
    }

    @Test fun scrollAnchorOnlyFollowsWhenPinned() {
        assertTrue(ScrollAnchor.pinned(0, 0))
        assertFalse(ScrollAnchor.pinned(1, 0))
        assertFalse(ScrollAnchor.pinned(2, 0))
        // User scrolls up one message to reply: unpinned, new/live must not yank down.
        assertFalse(ScrollAnchor.nextPinned(true, true, 1, 0))
        assertFalse(ScrollAnchor.shouldFollow(false))
        // Insertion shifts index without user scrolling while pinned: stay pinned and follow.
        assertTrue(ScrollAnchor.nextPinned(true, false, 1, 0))
        // Returning to latest re-pins.
        assertTrue(ScrollAnchor.nextPinned(false, true, 0, 0))
    }

    @Test fun providerCountUsesOptions() {
        val o = buildJsonObject {
            put("instanceId", "hermes"); put("displayName", "Hermes")
            put("models", buildJsonObject {
                put("options", kotlinx.serialization.json.JsonArray((1..94).map {
                    buildJsonObject { put("id", "m$it") }
                }))
            })
        }
        assertEquals(94, Provider.from(o)?.models)
    }
}
