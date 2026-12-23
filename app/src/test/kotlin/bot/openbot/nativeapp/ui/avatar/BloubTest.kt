package bot.openbot.nativeapp.ui.avatar

import org.junit.Assert.*
import org.junit.Test

class BloubTest {
    /** A disc of even mid-grey felt with a lighter top, the size of the shipped art. */
    private fun disc(): Felt {
        val m = FeltSide
        fun far(i: Int) = kotlin.math.hypot(i % m - m / 2f, i / m - m / 2f)
        return Felt(m, FloatArray(m * m) { (64.5f - far(it)).coerceIn(0f, 1f) },
            FloatArray(m * m) { 170f - 60f * (it / m) / m })
    }

    @Test fun pileIsVisibleSoftAndKeepsTheSilhouette() {
        for (pixels in listOf(62, 142, 232, 400)) {
            val key = furKey("cercle", 123, pixels, procedural = true)
            val strands = furStrands(key, disc())
            assertTrue("${key.size}", strands.size > if (pixels < 100) 1_500 else 5_000)
            assertTrue(strands.size < 20_000)
            val radius = 64.5f / FeltSide
            for (s in strands) {
                val length = kotlin.math.hypot(s.dx, s.dy)
                // rc17 reached .046 and looked spiky. rc18 stopped at .014 and looked flat.
                assertTrue(length <= PileLength + 1e-4f)
                val tip = kotlin.math.hypot(s.x + s.dx - .5f, s.y + s.dy - .5f)
                assertTrue("$tip", tip <= radius + RimLength + .003f)
            }
            val inside = strands.filter { it.rim < .3f }.map { kotlin.math.hypot(it.dx, it.dy) }.average()
            val rim = strands.filter { it.rim > .8f }.map { kotlin.math.hypot(it.dx, it.dy) }.average()
            assertTrue(inside > .018 && rim > .009 && rim < inside)
        }
    }

    @Test fun strandsKeepTheFeltsColourAndLight() {
        val strands = furStrands(furKey("cercle", 123, 232, procedural = true), disc())
        assertEquals(strands.map { 170.0 - 60 * it.y }.average(), strands.map { it.level.toDouble() }.average(), 1.5)
        val (top, bottom) = strands.partition { it.y < .5f }
        assertTrue(top.map { it.level }.average() > bottom.map { it.level }.average() + 8)
    }

    @Test fun vividMidtones() {
        for (ink in listOf(0xff286ef9, 0xfff12b93, 0xff10a760, 0xfffb7c01)) {
            val palette = furPalette(ink.toInt())
            assertEquals(ink.toInt(), palette[1])
            fun channels(rgb: Int) = listOf(0, 8, 16).map { rgb ushr it and 255 }
            fun chroma(rgb: Int) = channels(rgb).let { it.max() - it.min() }
            for (shade in palette) {
                assertTrue(chroma(shade) >= .75f * chroma(ink.toInt()))
                assertTrue(channels(shade).max() >= .78f * channels(ink.toInt()).max())
            }
        }
    }

    @Test fun classicIsTheDefaultCoatAndKeysNeverMix() {
        val classic = furKey("poulpe", 123, 232, procedural = false)
        assertTrue(classic.classic)
        assertEquals(classic, furKey("poulpe", 123, 60, procedural = false))
        val procedural = furKey("poulpe", 123, 232, procedural = true)
        assertFalse(procedural.classic)
        assertNotEquals(classic, procedural)
        // rc18 wrote version 2. Its coats must never be shown again.
        assertTrue(FurVersion > 2)
        assertEquals(FurVersion, classic.version)
        assertEquals(FurVersion, procedural.version)
    }

    @Test fun diskRoundTripVersionAndEviction() {
        val dir = java.nio.file.Files.createTempDirectory("fur").toFile()
        try {
            val disk = FurDisk(dir, 6)
            val a = furKey("galet", -123, 100, procedural = true)
            val b = a.copy(color = -124)
            val bytes = byteArrayOf(1, 2, 3, 4)
            disk.write(a) { it.write(bytes) }
            assertArrayEquals(bytes, disk.read(a) { it.readBytes() })
            assertNull(disk.read(a.copy(version = a.version + 1)) { it.readBytes() })
            dir.listFiles()!!.single().setLastModified(1000)
            disk.write(b) { it.write(bytes) }
            assertEquals(listOf(b), disk.recent())
            assertNull(disk.read(a) { it.readBytes() })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun staleIncompleteAndUnreadableCoatsAreDiscarded() {
        val dir = java.nio.file.Files.createTempDirectory("fur").toFile()
        try {
            val disk = FurDisk(dir)
            val key = furKey("cercle", 123, 100, procedural = true)
            disk.write(key.copy(version = FurVersion - 1)) { it.write(42) }
            assertTrue(dir.listFiles()!!.isEmpty())
            disk.write(key) { it.write(42) }
            val failed = runCatching { disk.write(key) { it.write(7); throw java.io.IOException() } }
            assertTrue(failed.isFailure)
            assertEquals(42, disk.read(key) { it.read() })
            assertNull(disk.read<ByteArray>(key) { null })
            assertTrue(disk.recent().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun boundedBucketsAndRepeatableStrands() {
        val key = furKey("galet", 123, 100, procedural = true)
        assertEquals(key, furKey("galet", 123, 101, procedural = true))
        assertNotEquals(key, furKey("galet", 124, 100, procedural = true))
        assertNotEquals(key, furKey("poulpe", 123, 100, procedural = true))
        assertNotEquals(key, furKey("galet", 123, 320, procedural = true))
        assertTrue(furKey("galet", 123, 5000, procedural = true).size <= 512)
        fun sample() = key.random().let { rng -> List(40) { rng.nextFloat() } }
        assertEquals(sample(), sample())
    }

    @Test fun shadingStaysVisibleForNeutralInk() {
        for (ink in listOf(0xff000000, 0xffffffff, 0xff888888, 0xffff0000, 0xff3478aa)) {
            val palette = furPalette(ink.toInt())
            assertEquals(ink.toInt(), palette[1])
            assertEquals(3, palette.distinct().size)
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

    @Test fun leaningSurvivesListSampling() {
        val tilts = (0..10).map { BloubState.Waiting.sample(it * .125f).tilt }
        assertTrue(tilts.max() > 2f && tilts.min() < -2f)
    }

    @Test fun blinksVaryAndAreNeverMissedByTheListClock() {
        val shut = (0 until 8 * 240).filter { eyelids(it / 8f) < .2f }.map { it / 8f }
        val blinks = shut.filterIndexed { i, t -> i == 0 || t - shut[i - 1] > .6f }
        assertTrue("${blinks.size}", blinks.size in 50..61)
        val gaps = blinks.zipWithNext { a, b -> b - a }
        assertTrue(gaps.max() - gaps.min() > 2f)
        assertTrue(shut.size < .08f * 8 * 240)
    }

    @Test fun workspaceMoodsKeepTheRestingSize() {
        for (mood in Mood.entries - Mood.Happy) for (i in 0..80) {
            assertEquals(mood.name, 0f, mood.state.sample(i / 8f).inset, 0f)
        }
    }

    @Test fun springsOvershootThenSettleAtEitherClock() {
        for (dt in listOf(1 / 30f, 1 / 8f)) {
            val spring = Spring(0f, 14f, .42f)
            val path = List((3 / dt).toInt()) { spring.step(1f, dt) }
            assertTrue(path.max() in 1.02f..1.35f)
            assertEquals(1f, path.last(), .001f)
        }
        // The same curve at both clocks.
        val fine = Spring(0f, 14f, .42f)
        val coarse = Spring(0f, 14f, .42f)
        repeat(4) { fine.step(1f, 1 / 32f) }
        assertEquals(coarse.step(1f, 1 / 8f), fine.value, .001f)
    }

    @Test fun aTapSquashesThenRecovers() {
        val rest = Pose()
        val motion = PlushMotion(rest)
        assertEquals(rest, motion.step(rest, 1 / 30f))
        motion.poke()
        val path = List(90) { motion.step(rest, 1 / 30f) }
        assertTrue(path.minOf { it.squash } in .82f..0.95f)
        assertTrue(path.maxOf { it.squash } > 1.01f)
        // The coat moves with the press and settles after it.
        assertTrue(path.any { kotlin.math.abs(it.swayY) > .05f })
        assertEquals(1f, path.last().squash, .005f)
        assertEquals(0f, path.last().swayY, .02f)
    }

    @Test fun everyInterruptionStaysContinuousAndBounded() {
        for (from in BloubState.entries) for (to in BloubState.entries) {
            val motion = PlushMotion(from.sample(.3f))
            var pose = from.sample(.3f)
            repeat(60) { i ->
                val next = motion.step(to.sample(i / 30f), 1 / 30f)
                assertTrue(kotlin.math.abs(next.dy - pose.dy) < .8f && kotlin.math.abs(next.squash - pose.squash) < .12f)
                assertTrue(next.alpha in 0f..1f && next.squash in .8f..1.25f)
                assertTrue("one polygon at a time", next.hex == 0f || next.play == 0f)
                pose = next
            }
        }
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
