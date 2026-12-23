package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhoneAppsTest {
    @Test fun registrationMatchesTheWorkspaceSchema() {
        val reg = PhoneApps.registration("android-abc12345", "", "0.4.3", "Asia/Kolkata", mapOf("calendar" to "full", "home" to "full", "messages" to "send"))
        assertEquals("android", reg.str("platform"))
        assertEquals("Android phone", reg.str("name"))
        assertEquals(setOf("calendar", "messages"), reg.obj("capabilities")!!.keys, "Android never offers reminders or home")
        assertTrue(PhoneApps.validInstallId("android-abc12345"))
        assertFalse(PhoneApps.validInstallId("short"))
        assertFalse(PhoneApps.validInstallId("has space in it"))
    }

    @Test fun parsesJobsAndTheRegisteredPhone() {
        val job = PhoneJob.from(Json.parseToJsonElement("""{"id":"j1","tool":"PHONE_GET_LOCATION","arguments":{},"expiresAt":5}""").jsonObject)!!
        assertEquals("PHONE_GET_LOCATION", job.tool); assertEquals(5L, job.expiresAt)
        assertNull(PhoneJob.from(Json.parseToJsonElement("""{"tool":"X"}""").jsonObject))
        val self = PhoneSelf.from(Json.parseToJsonElement("""{"key":"session:1","registration":{"name":"Pixel","capabilities":{"contacts":"full"}},"online":true,"busy":false}""").jsonObject)!!
        assertEquals("Pixel", self.name); assertEquals(mapOf("contacts" to "full"), self.capabilities); assertTrue(self.online)
    }

    @Test fun readsTimesWithOffsetsAndDates() {
        val utc = ZoneId.of("UTC")
        assertEquals(0L, PhoneApps.parseTime("1970-01-01T00:00:00Z", utc))
        assertEquals(-19_800_000L, PhoneApps.parseTime("1970-01-01T00:00:00+05:30", utc))
        assertEquals(86_400_000L, PhoneApps.parseTime("1970-01-02", utc))
        assertNull(PhoneApps.parseTime("tomorrow", utc))
        assertEquals("1970-01-01T05:30:00+05:30", PhoneApps.formatTime(0, ZoneId.of("Asia/Kolkata")))
    }

    @Test fun findsFreeGapsAroundOverlappingEvents() {
        val m = 60_000L
        val busy = listOf(30 * m..60 * m, 45 * m..90 * m, 150 * m..160 * m)
        val free = PhoneApps.freeSlots(busy, 0, 180 * m, 30)
        assertEquals(listOf(0L until 30 * m, 90 * m until 150 * m), free)
        assertEquals(listOf(0L until 180 * m), PhoneApps.freeSlots(emptyList(), 0, 180 * m, 30))
    }

    @Test fun recognisesNumbers() {
        assertTrue(PhoneApps.looksLikeNumber("+91 98765 43210"))
        assertFalse(PhoneApps.looksLikeNumber("Mom"))
        assertEquals("919876543210", PhoneApps.whatsAppNumber("+91 98765-43210"))
        assertNull(PhoneApps.whatsAppNumber("123"))
    }

    @Test fun readsChatAppStatuses() {
        val o = Json.parseToJsonElement(
            """{"botId":"b","platforms":[{"platform":"telegram","state":"online","handle":"@openbot_bot","pairUrl":"https://t.me/x","allowed":[{"id":"7","kind":"person","name":"Ana"}],"knocked":[{"id":"9","kind":"chat","name":"Team","at":1}]}]}""",
        ).jsonObject
        val list = MessengerStatus.list(o)
        assertEquals(Messengers.PLATFORMS, list.map { it.platform })
        val tg = list.first()
        assertTrue(tg.connected); assertEquals("@openbot_bot", tg.handle); assertEquals("Ana", tg.allowed.single().shown); assertEquals("chat", tg.knocked.single().kind)
        assertFalse(list[1].connected)
        assertEquals(JsonPrimitive("Telegram"), JsonPrimitive(tg.label))
    }
}
