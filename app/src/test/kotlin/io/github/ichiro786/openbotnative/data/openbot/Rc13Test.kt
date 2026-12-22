package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.ui.chat.Emoji
import bot.openbot.nativeapp.ui.chat.baseEmojiKey
import bot.openbot.nativeapp.ui.chat.emojiResults
import bot.openbot.nativeapp.ui.chat.formatReasoningLabel
import bot.openbot.nativeapp.ui.chat.groupEmojiVariants
import bot.openbot.nativeapp.ui.chat.hasSkinTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Rc13Test {
    @Test fun skinToneGroupingCollapsesVariantsWithoutDroppingBaseOrSearch() {
        val sample = listOf(
            Emoji("👋", "People & Body", "waving hand"),
            Emoji("👋🏻", "People & Body", "waving hand: light skin tone"),
            Emoji("👋🏽", "People & Body", "waving hand: medium skin tone"),
            Emoji("👋🏿", "People & Body", "waving hand: dark skin tone"),
            Emoji("🫱🏻‍🫲🏿", "People & Body", "handshake: light skin tone, dark skin tone"),
            Emoji("😀", "Smileys & Emotion", "grinning face"),
        )
        assertTrue(hasSkinTone("👋🏽"))
        assertFalse(hasSkinTone("👋"))
        assertEquals(baseEmojiKey("👋"), baseEmojiKey("👋🏿"))

        val grouped = groupEmojiVariants(sample)
        // Base entries only: waving hand + grinning face (orphan multi-tone handshake excluded from default grid)
        assertEquals(listOf("👋", "😀"), grouped.map { it.emoji.glyph })
        assertEquals(listOf("👋🏻", "👋🏽", "👋🏿"), grouped.first().variants.map { it.glyph })

        // Default browsing excludes skin-tone flooding
        assertEquals(listOf("👋", "😀"), emojiResults(sample, emptyList(), "All", "").map { it.glyph })
        // General search returns base emoji only
        assertEquals(listOf("👋"), emojiResults(sample, emptyList(), "All", "waving").map { it.glyph })
        // Explicit skin-tone search still finds matching variants (including multi-tone orphans)
        assertEquals(listOf("👋🏿", "🫱🏻‍🫲🏿"), emojiResults(sample, emptyList(), "All", "dark skin").map { it.glyph })
        // Recent keeps the exact picked skin-tone glyph
        assertEquals(listOf("👋🏽"), emojiResults(sample, listOf("👋🏽"), "Recent", "").map { it.glyph })
    }

    @Test fun reasoningLabelsFormatCleanly() {
        assertEquals("Low", formatReasoningLabel("low"))
        assertEquals("Medium", formatReasoningLabel("medium"))
        assertEquals("High", formatReasoningLabel("high"))
        assertEquals("XHigh", formatReasoningLabel("xhigh"))
        assertEquals("XHigh", formatReasoningLabel("extra-high"))
        assertEquals("Very high", formatReasoningLabel("very_high"))
        assertEquals("Off", formatReasoningLabel("none"))
        assertEquals("Off", formatReasoningLabel("off"))
    }
}
