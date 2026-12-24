package app.klabs.kinetry.core.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/** The Air breath sound (critique R10–R12): fixed, click-free, quiet, every pace in range. */
class BreathSynthTest {
    private fun hash(pcm: ShortArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val b = ByteArray(pcm.size * 2)
        for (i in pcm.indices) { b[2 * i] = pcm[i].toInt().toByte(); b[2 * i + 1] = (pcm[i].toInt() shr 8).toByte() }
        return md.digest(b).joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun rms(x: DoubleArray, from: Int, to: Int): Double = sqrt((from until to).sumOf { x[it] * x[it] } / (to - from))

    @Test fun aFixedRenderIsAlwaysTheSame() {
        val a = BreathSynth.render(BreathPace.DEFAULT, BreathStyle.AIR, 48_000)
        val b = BreathSynth.render(BreathPace.DEFAULT, BreathStyle.AIR, 48_000)
        assertEquals(hash(a), hash(b))
        // The pinned hash guards against silent DSP changes; update it on purpose only.
        assertEquals(PINNED_AIR_48K, hash(a))
    }

    @Test fun lengthIsOneCycle() {
        for (rate in listOf(44_100, 48_000)) for (p in BreathPace.PRESETS) {
            val pcm = BreathSynth.render(p, BreathStyle.AIR_TONE, rate)
            assertEquals(BreathSynth.samples(p.cycleMs, rate).toDouble(), pcm.size.toDouble(), 1.0)
        }
    }

    @Test fun noClickAtTheTurnsOrTheLoopPoint() {
        for (style in listOf(BreathStyle.AIR, BreathStyle.AIR_TONE)) {
            val pace = BreathPace.DEFAULT
            val x = BreathSynth.toDouble(BreathSynth.render(pace, style, 48_000))
            val turn = BreathSynth.samples(pace.inMs, 48_000)
            // Under −60 dB right at each turn and around the loop point.
            for (i in listOf(turn - 1, turn, turn + 1, 0, 1, x.size - 1)) assertTrue("$style at $i: ${x[i]}", abs(x[i]) < 0.001)
            // The largest sample-to-sample step near the turns is tiny next to the body's.
            val bodyStep = (1 until x.size).maxOf { abs(x[it] - x[it - 1]) }
            val turnStep = (turn - 48 until turn + 48).maxOf { abs(x[it] - x[it - 1]) }
            assertTrue("turn step $turnStep vs $bodyStep", turnStep < bodyStep / 10)
            val loopStep = abs(x[0] - x[x.size - 1])
            assertTrue(loopStep < 0.001)
        }
    }

    @Test fun theInhaleSwellsAndTheExhaleFades() {
        val pace = BreathPace.DEFAULT
        val x = BreathSynth.toDouble(BreathSynth.render(pace, BreathStyle.AIR, 48_000))
        val nIn = BreathSynth.samples(pace.inMs, 48_000)
        val nOut = x.size - nIn
        assertTrue(rms(x, nIn / 10, nIn / 5) < rms(x, nIn * 3 / 5, nIn * 4 / 5))
        assertTrue(rms(x, nIn + nOut / 6, nIn + nOut / 3) > rms(x, nIn + nOut * 3 / 4, nIn + nOut * 9 / 10))
    }

    @Test fun halfASecondIntoEachPhaseIsWithin12DbOfThePeakAtEveryPace() {
        // UI recheck N3: the swell is a fixed time, so a slow inhale is heard as soon as a fast one.
        val paces = BreathPace.PRESETS + listOf(BreathPace.of(8_000, 8_000), BreathPace.of(3_000, 3_000), BreathPace.of(6_000, 4_000))
        for (style in listOf(BreathStyle.AIR, BreathStyle.AIR_TONE)) for (p in paces) {
            val x = BreathSynth.toDouble(BreathSynth.render(p, style, 48_000))
            val nIn = BreathSynth.samples(p.inMs, 48_000)
            val w = 48_000 / 10
            val peak = BreathSynth.loudestRms(x, 48_000)
            fun at(start: Int) = 20 * log10(rms(x, start + 24_000 - w / 2, start + 24_000 + w / 2) / peak)
            assertTrue("$style $p inhale 0.5 s in: ${at(0)} dB", at(0) >= -12.0)
            assertTrue("$style $p exhale 0.5 s in: ${at(nIn)} dB", at(nIn) >= -12.0)
            val e = BreathSynth.envelope(true, 500.0 / p.inMs, BreathSynth.swellOf(p.inMs))
            assertTrue("$p envelope 0.5 s in: $e", 20 * log10(e) >= -12.0)
        }
    }

    @Test fun quietBedAndPeakUnderMinusOneDb() {
        for (style in listOf(BreathStyle.AIR, BreathStyle.AIR_TONE)) {
            val x = BreathSynth.toDouble(BreathSynth.render(BreathPace.of(5_000, 5_000), style, 48_000))
            val peakDb = 20 * log10(x.maxOf { abs(it) })
            assertTrue("$style peak $peakDb", peakDb <= -1.0)
            val loudDb = 20 * log10(BreathSynth.loudestRms(x, 48_000))
            assertEquals("$style loudest 400 ms", -26.0, loudDb, 1.0)
        }
    }

    @Test fun everyPaceInRangeRendersAndTheCycleIsCapped() {
        var n = 0
        for (i in 3_000L..8_000L step 500) for (o in 3_000L..10_000L step 500) {
            val p = BreathPace.of(i, o)
            assertTrue(p.cycleMs <= BreathPace.MAX_CYCLE_MS)
            if (n++ % 7 == 0) assertTrue(BreathSynth.render(p, BreathStyle.AIR, 16_000).isNotEmpty())
        }
        assertEquals(BreathPace(8_000, 8_000), BreathPace.of(8_000, 10_000))
        assertEquals(BreathPace.DEFAULT, BreathPace.decode("garbage"))
        assertEquals(BreathPace(4_500, 7_000), BreathPace.decode(BreathPace(4_500, 7_000).encode()))
        assertEquals("4.5 · 7", BreathPace(4_500, 7_000).label())
    }

    @Test fun theBedFollowsTheHoldClockAndStopsBeforeTheCountdown() {
        val bed = BreathBed(BreathPace.DEFAULT, BreathStyle.AIR, zeroMs = 1_000, startMs = 5_000, stopMs = 58_000)
        assertNull(bed.phaseAt(5_999))
        assertEquals(0L, bed.phaseAt(6_000))
        assertEquals(4_000L, bed.phaseAt(20_000))
        assertNull(bed.phaseAt(58_000))
        // Auto stays the route's Air until Rohit's D-B2 yes (fix round 1, code S2 / UI M2).
        assertEquals(BreathStyle.AIR, BreathStyle.AUTO.resolve(AudioRoute.HEADPHONES))
        assertEquals(BreathStyle.AIR_TONE, BreathStyle.AUTO.resolve(AudioRoute.SPEAKER))
        assertEquals(BreathStyle.REAL, BreathStyle.REAL.resolve(AudioRoute.SPEAKER))
    }

    @Test fun renderIsFastEnough() {
        BreathSynth.render(BreathPace.DEFAULT, BreathStyle.AIR, 48_000)
        val t = System.nanoTime()
        BreathSynth.render(BreathPace.of(8_000, 8_000), BreathStyle.AIR_TONE, 48_000)
        val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("render took $ms ms", ms < 500)
    }

    companion object {
        private const val PINNED_AIR_48K = "203bb0510e2a0e67"
    }
}
