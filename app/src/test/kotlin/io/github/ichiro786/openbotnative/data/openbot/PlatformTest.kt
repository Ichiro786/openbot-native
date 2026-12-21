package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PlatformTest {
    @Test fun authenticatesBeforeRoutingAndRedacts() {
        val wire = "AAAAAAAAAAAAAAAAAAAAAGUrYhZAg6bYNr5qQPebZOLyqimJC5_XN_xmmr1YmyAbKvWK7Cg6DlDaoiwUL1_GAhqteGsOtTkuzNgRbbEDBnZe2FLdItmcVwf-inZfvKrVVS8CKAIv-weH9jWZWdiK7w"
        val key = hostSecret(ByteArray(32), "host")
        val item = openNotice(wire, key, "host")!!
        assertEquals("AGENT:a", item.thread)
        assertEquals("private", item.preview(false))
        assertNull(item.preview(true))
        assertFalse(item.toString().contains("private"))
        assertNull(openNotice(wire, key, "other"))
        assertNull(openNotice("x" + wire.drop(1), key, "host"))
        assertNull(openNotice(wire, ByteArray(32), "host"))
        assertNull(openNotice("a".repeat(3601), key, "host"))
        assertNull(openNotice("?", key, "host"))
    }

    @Test fun registrationAndRotation() {
        val reg = Registration()
        val token = "a".repeat(32)
        assertEquals(Phase.UNCONFIGURED, reg.phase)
        reg.prepare(true)
        assertEquals(Phase.AWAITING_FIREBASE, reg.phase)
        assertTrue(reg.start(token, false))
        assertEquals(Phase.REGISTERING, reg.phase)
        reg.complete(true)
        assertEquals(Phase.REGISTERED, reg.phase)
        assertFalse(reg.start(token, false))
        assertTrue(reg.start(token, true))
        reg.complete(true)
        assertTrue(reg.start(token+"2", true))
        assertEquals(Phase.ROTATING, reg.phase)
        reg.complete(false)
        assertEquals(Phase.FAILED_RETRY, reg.phase)
        assertTrue(reg.start(token+"2", true))
        reg.prepare(false)
        assertEquals(Phase.UNCONFIGURED, reg.phase)
    }

    @Test fun projectionAndScopedRoutes() {
        fun agent(id: String, at: Long) = buildJsonObject {
            put("id", id); put("threadId", "AGENT:$id"); put("createdAt", at)
            put("name", id); put("pinned", true); put("description", "private")
        }
        val home = Home(listOf(agent("a", 1), agent("b", 3)), emptyList())
        val view = project(home, setOf("b"), listOf("a","b"), listOf(
            Tile("AGENT:b","late",10),Tile("AGENT:a","soon",5)))
        assertEquals(listOf("b"), view.rows(Panel.NEEDS).map { it.name })
        assertEquals(listOf("a","b"), view.rows(Panel.FAVORITES).map { it.name })
        assertEquals(listOf("b","a"), view.rows(Panel.RECENT).map { it.name })
        assertEquals(listOf("soon","late"), view.rows(Panel.ROUTINES).map { it.name })
        assertFalse(view.toString().contains("private"))
        assertEquals(Availability.SIGNED_OUT, availability(null, false))
        assertEquals(Availability.OFFLINE, availability("one", false))
        assertEquals("AGENT:a", route("one","one","AGENT:a"))
        assertNull(route("two","one","AGENT:a"))
        assertNull(route("one","one","AGENT:../a"))
        assertNull(route(null,null,"AGENT:a"))
    }

    @Test fun throttleAndRefresh() {
        val turns = TurnUpdates()
        assertEquals(Turn.WORKING, turns.update("a", Turn.WORKING, 0))
        assertNull(turns.update("a", Turn.WORKING, 4999))
        assertEquals(Turn.WORKING, turns.update("a", Turn.WORKING, 5000))
        assertEquals(Turn.NEEDS, turns.update("a", Turn.NEEDS, 5001))
        assertEquals(Turn.DONE, turns.update("a", Turn.DONE, 5002))
        assertNull(turns.update("a", Turn.DONE, 5003))
        assertFalse(refreshAllowed(null, emptySet(), false))
        assertFalse(refreshAllowed("old", setOf("new"), false))
        assertFalse(refreshAllowed("new", setOf("new"), true))
        assertTrue(refreshAllowed("new", setOf("new"), false))
    }
}
