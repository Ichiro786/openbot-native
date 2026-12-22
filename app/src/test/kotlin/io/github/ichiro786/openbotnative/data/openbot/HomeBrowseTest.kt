package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.ui.home.*
import org.junit.Assert.*
import org.junit.Test

class HomeBrowseTest {
    @Test fun continuedDragAndReverse() {
        assertEquals(1, homeTarget(0, .7f))
        assertEquals(2, homeTarget(0, 1.7f))
        assertEquals(1, homeTarget(2, 1.3f))
        assertEquals(0, homeTarget(0, .1f))
    }

    @Test fun filterMatchesBothCategoryAndText() {
        val app = BrowseItem("Apps", "notes", "Notes", "Capture ideas")
        assertTrue(app.matches("All", " IDEA "))
        assertFalse(app.matches("Skills", "Notes"))
        assertFalse(app.matches("Apps", "calendar"))
    }

    @Test fun railsKeepCatalogOrderAndViewAllKeepsEveryMatch() {
        val apps = (1..60).map { BrowseItem("Apps", "$it", "App $it", "Capture ideas") }
        val skill = BrowseItem("Skills", "1", "Ideas", "Write")
        val sections = mapOf("Apps" to apps, "Skills" to listOf(skill))
        val rails = marketRails(sections, "All", " IDEAS ")
        assertEquals(listOf("Skills", "Apps"), rails.keys.toList())
        assertEquals(apps, rails["Apps"])
        assertEquals(mapOf("Apps" to apps), marketRails(sections, "Apps", "ideas"))
        assertTrue(marketRails(sections, "Skills", "Capture").isEmpty())
    }
}
