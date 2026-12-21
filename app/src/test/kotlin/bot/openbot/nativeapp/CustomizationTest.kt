package bot.openbot.nativeapp

import bot.openbot.nativeapp.data.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*

class CustomizationTest {
    @Test fun codecAndMigration() {
        val prefs = Customization(seed = "mint", hue = 90, tint = "#abcdef", moods = listOf("Happy","Idle"),
            options = mapOf(Option.Glass to "On", Option.Flat to "On"), size = 125)
        assertEquals(prefs, decodeCustomization(prefs.encode()))
        assertEquals(90, decodeCustomization("""{"version":1,"avatarPercent":90}""").size)
        for (bad in listOf("broken", "{}", """{"version":8,"size":90}""", """{"version":2,"size":91}"""))
            assertEquals(Customization(), decodeCustomization(bad))
        for (size in 75..135) assertEquals(size in 80..130 && size % 5 == 0, runCatching { prefs.copy(size=size) }.isSuccess)
        assertThrows(IllegalArgumentException::class.java) { prefs.copy(moods=listOf("Idle","Idle")) }
        assertNotEquals(customKey("issuer-account-host"), customKey("issuer-account-other"))
        assertNotEquals(customKey("issuer-account-host"), customKey("issuer-other-host"))
    }

    @Test fun precedenceAndMotion() {
        val seeded = Customization(seed="mint")
        assertNotNull(seeded.rgb())
        assertNull(Customization().rgb())
        assertEquals(0x00ff00, seeded.copy(hue=120).rgb())
        assertEquals(0x123456, seeded.copy(hue=120,tint="#123456").rgb())
        for (motion in Option.entries.filter { it.motion }) {
            assertFalse(Customization().animate(motion, true))
            assertEquals(motion.default == "On", Customization().animate(motion, false))
            assertFalse(Customization(options=mapOf(motion to "On")).animate(motion,true))
        }
    }

    @Test fun coldStartAndTimeout() {
        assertTrue(LockState().locked(60, 0))
        assertFalse(LockState().locked(null, 0))
        val open = LockState(unlocked=true)
        assertFalse(open.locked(0, 1))
        val away = open.copy(awayAt=10)
        assertTrue(away.locked(0,10))
        assertFalse(away.locked(60,60009))
        assertTrue(away.locked(60,60010))
        assertTrue(away.locked(60,9))
    }

    @Test fun savesPublishOnlyOnSuccess() = runBlocking {
        var value = 1
        assertFalse(saveSetting { throw java.io.IOException() })
        assertTrue(saveSetting { value = 2 })
        assertEquals(2,value)
        try { saveSetting { throw CancellationException() }; fail() } catch (_: CancellationException) {}
    }
}
