package bot.openbot.nativeapp.ui

import org.junit.Assert.*
import org.junit.Test

class NavigationTest {
    @Test fun chatBack() {
        assertEquals(ChatBack.Home, chatBack(front = true, hasPrevious = false))
        assertEquals(ChatBack.Pop, chatBack(front = true, hasPrevious = true))
        assertEquals(ChatBack.Ignore, chatBack(front = false, hasPrevious = true))
        assertEquals(ChatBack.Ignore, chatBack(front = false, hasPrevious = false))
    }

    @Test fun onlyChatsReturningToHomeSelectTheirOwnRow() {
        assertEquals("chat/bot/a", backRowKey(Routes.CHAT, Routes.HOME, "a", "b"))
        assertEquals("chat/room/b", backRowKey(Routes.ROOM, Routes.HOME, "a", "b"))
        assertNull(backRowKey(Routes.PROFILE, Routes.CHAT, "a", null))
        assertNull(backRowKey(Routes.CHAT, Routes.SEARCH, "a", null))
        assertNull(backRowKey(Routes.ROOM, Routes.HOME, "a", null))
    }

    @Test fun onlyInterruptedChatTransitionsNeedRecovery() {
        assertTrue(interruptedChat(listOf(Routes.HOME, Routes.CHAT)))
        assertTrue(interruptedChat(listOf(Routes.ROOM, Routes.HOME)))
        assertFalse(interruptedChat(listOf(Routes.HOME)))
        assertFalse(interruptedChat(listOf(Routes.CHAT)))
        assertFalse(interruptedChat(listOf(Routes.HOME, Routes.SETTINGS)))
        assertFalse(interruptedChat(listOf(Routes.CHAT, Routes.LIVE_CALL)))
    }

    @Test fun argumentsStayInTheirOwnSegment() {
        assertEquals("chat/a%2Fb?thread=a%26b&message=%23%20%2B", Routes.chat("a/b", "a&b", "# +"))
        assertEquals("room/a%3Fb", Routes.room("a?b"))
        assertEquals("settings/templates?url=https%3A%2F%2Fgithub.com%2Fa%2Fb", Routes.templates("https://github.com/a/b"))
        assertEquals("artifact?url=https%3A%2F%2Fartifacts.openbot.run%2Fa1&title=Plan%20v2", Routes.artifact("https://artifacts.openbot.run/a1", "Plan v2"))
    }
}
