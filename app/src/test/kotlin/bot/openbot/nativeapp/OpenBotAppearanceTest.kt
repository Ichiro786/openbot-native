package bot.openbot.nativeapp

import bot.openbot.nativeapp.data.OpenBotAppearance
import bot.openbot.nativeapp.data.AgentAvatar
import org.junit.Assert.*
import org.junit.Test

class OpenBotAppearanceTest {
    @Test fun seedCompatibility() {
        assertEquals("capsule", AgentAvatar("pip").shape)
        assertEquals("squircle", AgentAvatar("🚀").shape)
        assertEquals("galet", AgentAvatar("a").shape) // legacy goutte replacement
        val named = AgentAvatar("pip:meduse:flat:13")
        assertTrue(named.flat)
        assertEquals("meduse", named.shape)
        assertFalse(AgentAvatar("pip:flat:13:face:0").flat)
    }

    @Test fun preserveDefaultMotionAndRejectInvalidSizes() {
        val defaults = OpenBotAppearance()
        assertFalse(defaults.colorOsMotion)
        assertEquals(100, defaults.avatarPercent)
        assertEquals(55, defaults.backdropPercent)
        for (size in listOf(75, 82, 135)) {
            assertThrows(IllegalArgumentException::class.java) { defaults.copy(avatarPercent = size) }
        }
        assertThrows(IllegalArgumentException::class.java) { defaults.copy(backdropPercent = 9) }
    }

    @Test fun everyOfficialFaceRoundTripsThroughMobileSeeds() {
        val shapes = "cercle galet squircle capsule triangle hexagone nuage carre losange pentagone fantome meduse poulpe goutte".split(" ")
        val eyes = "neutre attentif surpris excite heureux hilare colere triste effraye mefiant confus curieux fier timide blase somnolent".split(" ")
        assertEquals(shapes, AgentAvatar.shapes)
        assertEquals(eyes, AgentAvatar.expressions)
        val base = AgentAvatar("mobile:abc")
        for (shape in shapes) for (eye in eyes) {
            val avatar = base.withFace(shape, eye)
            assertEquals(shape, avatar.shape)
            assertEquals(eye, avatar.expression)
            assertEquals(avatar, AgentAvatar.fromBody(avatar.body))
            assertEquals(avatar, avatar.withFace(shape, eye))
        }
        assertTrue(AgentAvatar("pip:flat:13").withFace("meduse", "heureux").flat)
        assertNull(AgentAvatar.fromBody("pip"))
    }

    @Test fun colourFallbackUsesHslNeutralThresholdAndCircularHue() {
        assertEquals(17, AgentAvatar.swatches.size)
        for ((hex, hue) in mapOf("#ff0001" to 0, "#00ff00" to 100, "#0000ff" to 245,
            "#cccccc" to null, "#000000" to null, "#ffffff" to null, "#ffdddd" to 0)) {
            val avatar = AgentAvatar("pip").custom(hex)
            assertEquals(hue, avatar.hue)
            assertEquals(hex, avatar.hex)
        }
        assertThrows(IllegalArgumentException::class.java) { AgentAvatar("pip").custom("#zzzzzz") }
    }

    @Test fun reservedSuffixInExistingSeedDoesNotLockShape() {
        assertEquals("galet", AgentAvatar("pip:fantome").withFace("galet", "timide").shape)
    }

    @Test fun packagedArtCoversEveryCombination() {
        val root = listOf("src", "app/src").map { java.io.File(it, "main/assets/bloub") }.first { it.exists() }
        val expected = AgentAvatar.shapes.flatMap { shape -> AgentAvatar.expressions.map { shape to it } }
        for (name in listOf("poses.csv", "flat.csv")) {
            val rows = root.resolve(name).readLines().map { it.split(',') }
            assertEquals(expected, rows.map { it[0] to it[1] })
            assertTrue(rows.all { it.size == 18 && it.drop(2).all { n -> n.toFloat().isFinite() } })
        }
        assertEquals(AgentAvatar.shapes, root.resolve("paths.txt").readLines().map { it.substringBefore(' ') })
        val textures = (AgentAvatar.shapes - "goutte").map { "forme-$it" } + listOf("fred-oeil0-x", "fred-oeil0-y")
        assertEquals(textures.size, textures.map { root.resolve("$it.webp").readBytes().contentHashCode() }.distinct().size)
    }
}
