package bot.openbot.nativeapp.ui.avatar

import org.junit.Assert.*
import org.junit.Test

class BloubTest {
    @Test fun boundedBucketsAndRepeatableStrands() {
        val key = furKey("galet", 123, 100)
        assertEquals(key, furKey("galet", 123, 101))
        assertNotEquals(key, furKey("galet", 124, 100))
        assertNotEquals(key, furKey("poulpe", 123, 100))
        assertNotEquals(key, furKey("galet", 123, 320))
        assertTrue(furKey("galet", 123, 5000).size <= 512)
        fun sample() = key.random().let { rng -> List(40) { rng.nextFloat() } }
        assertEquals(sample(), sample())
    }

    @Test fun chromaticStrandsEvenForNeutralInk() {
        for (ink in listOf(0xff000000, 0xffffffff, 0xff888888, 0xffff0000, 0xff3478aa)) {
            val palette = furPalette(ink.toInt())
            assertTrue(ink.toInt() in palette)
            assertTrue(palette.distinct().size >= 4)
            assertTrue(palette.count { (it and 255) != (it shr 8 and 255) } >= 2)
        }
    }

    @Test fun legacyAndExplicitLooks() {
        assertEquals("fantome", legacyShape("boo"))
        assertEquals("goutte", legacyShape("drop"))
        assertEquals("hexagone", legacyShape("hex"))
        assertTrue(Avatars.bodies.all { legacyShape(it) in bot.openbot.nativeapp.data.AgentAvatar.shapes })
        val drop = bot.openbot.nativeapp.data.AgentAvatar("a").withFace("goutte", "attentif")
        assertEquals("goutte", drop.shape)
        assertFalse(drop.flat)
    }

    @Test fun eyeWidthBoundaries() {
        assertEquals(listOf(1.34f, 1.22f, 1.22f, 1.15f, 1.15f, 1f),
            listOf(20f, 20.1f, 32f, 32.1f, 70f, 70.1f).map(::eyeWidth))
    }

    @Test fun shakeSurvivesListSampling() {
        assertTrue(BloubState.Waiting.sample(.125f).tilt > 1f)
        assertTrue(BloubState.Waiting.sample(.25f).tilt < -1f)
    }

    @Test fun interruptionAndMorph() {
        val start = BloubState.Play.sample(.25f)
        val end = BloubState.Hexagon.sample(0f)
        assertEquals(start, start.toward(end, 0f))
        assertEquals(end, start.toward(end, 1f))
        val mid = start.toward(end, .5f)
        assertEquals(0f, mid.play, .001f)
        assertEquals(0f, mid.hex, .001f)
    }

    @Test fun presetsRoundTripOnBothKindsOfHost() {
        val base = bot.openbot.nativeapp.data.AgentAvatar("test:flat:7")
        val presets = bot.openbot.nativeapp.ui.editors.characters
        assertEquals(6, presets.size)
        for (preset in presets.values) for (exact in listOf(true, false)) {
            val look = preset.applyTo(base, exact)
            assertFalse(look.flat)
            assertEquals(preset.shape, look.shape)
            assertEquals(preset.eyes, look.expression)
            assertEquals(if (exact) preset.ink else null, look.color)
            assertNotNull(look.hue)
        }
    }

    @Test fun moodsAndMotion() {
        assertEquals(BloubState.Failed, Mood.Error.state)
        assertEquals(BloubState.Sleep, Mood.Sleeping.state)
        assertEquals(8, Mood.entries.map { it.state }.distinct().size)
        assertTrue(BloubState.Sleep.sample(1f).eyeOpen < .2f)
        assertTrue(BloubState.Happy.sample(.25f).dy < 0)
        assertTrue(BloubState.Thinking.sample(.75f).eyeDx != 0f)
        assertTrue((0..150).any { BloubState.Idle.sample(it / 30f).eyeOpen < .3f })
        for (state in BloubState.entries) for (i in 0..120) {
            val pose = state.sample(i / 24f)
            assertTrue(pose.squash in .7f..1.4f && pose.alpha in 0f..1f)
            assertEquals(pose, state.sample(i / 24f))
        }
    }
}
