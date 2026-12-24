package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.log.WorkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Ignore
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Tester pass on Real breath (wip/breath 663cb3a): paces and custom extremes, stretch bounds, bed changes and fades,
 * the Air fallback, short holds, rep exhales, first minute only, ducking, the Sound lab staying out of release and
 * the memory budget. Bugs are @Ignore("BUG: …") and were seen failing once.
 */
class RealBreathBreakTest {
    private val rate = 48_000

    /** Takes with the shipped lengths (assets/breath, BreathPins) and a breath-like envelope. */
    private val shippedIns = listOf(1_480L, 1_540L, 1_560L, 1_515L, 1_590L, 1_440L)
        .mapIndexed { i, ms -> RealBreathTest.breathTake(ms, BreathTake.Kind.IN, 40L + i) }
    private val shippedOuts = listOf(2_810L, 2_760L, 2_770L, 2_750L, 2_750L, 2_730L)
        .mapIndexed { i, ms -> RealBreathTest.breathTake(ms, BreathTake.Kind.OUT, 50L + i) }

    private val paces = listOf(
        BreathPace.DEFAULT, BreathPace.of(4_000, 4_000), BreathPace.of(5_000, 5_000),
        BreathPace.of(3_000, 3_000), BreathPace.of(8_000, 8_000), BreathPace.of(3_000, 10_000),
        BreathPace.of(8_000, 3_000), BreathPace.of(6_000, 10_000), BreathPace.of(7_500, 8_500),
    )

    private fun db(v: Double) = 20 * log10(max(v, 1e-12))
    private fun rmsDb(x: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += x[i].toDouble() * x[i]
        return db(sqrt(s / max(1, to - from)))
    }

    // ---------------------------------------------------------------- paces and custom extremes

    @Test fun everyPaceRendersAWholeQuietEdgedLevelledLoop() {
        for (pace in paces) {
            val k = RealBreath.cyclesFor(pace, rate)
            val pcm = RealBreath.render(pace, shippedIns, shippedOuts, rate)
            val cycle = BreathSynth.samples(pace.cycleMs, rate)
            val nIn = BreathSynth.samples(pace.inMs, rate)
            assertEquals(pace.label(), k * cycle, pcm.size)
            val x = RealBreath.toFloat(pcm)
            assertTrue(pace.label(), x.none { it.isNaN() })
            // Exact silence at every turn and at the loop point.
            for (c in 0 until k) {
                assertEquals("${pace.label()} c$c in", 0f, x[c * cycle], 0f)
                assertEquals("${pace.label()} c$c out", 0f, x[c * cycle + nIn], 1e-4f)
            }
            assertEquals(0f, x.last(), 1e-4f)
            // Levelled on cycle 0's A-weighted Leq (fix round 1, UI S2); the loop is within the cycles' ±1 dB of it.
            assertEquals(pace.label(), RealBreath.TARGET_LEQ_A_DB, RealBreath.leqADb(x, 0, x.size, rate), 1.0)
            val peak = x.maxOf { abs(it) }
            assertTrue("${pace.label()} peak $peak", db(peak.toDouble()) <= RealBreath.PEAK_DB + 0.05)
        }
    }

    @Test fun everyPhaseOfEveryPaceIsAudibleToNearItsEnd() {
        for (pace in paces) {
            val x = RealBreath.toFloat(RealBreath.render(pace, shippedIns, shippedOuts, rate))
            val cycle = BreathSynth.samples(pace.cycleMs, rate)
            val nIn = BreathSynth.samples(pace.inMs, rate)
            for (c in 0 until RealBreath.cyclesFor(pace, rate)) {
                for ((from, len) in listOf(c * cycle to nIn, c * cycle + nIn to cycle - nIn)) {
                    val w = rate / 20; val h = rate / 100
                    val env = ArrayList<Pair<Double, Double>>()
                    var s = 0
                    while (s + w <= len) { env += ((s + w / 2.0) / len) to rmsDb(x, from + s, from + s + w); s += h }
                    val peak = env.maxOf { it.second }
                    val onset = env.first { it.second >= peak - 10 }.first * len * 1000 / rate
                    val last = env.last { it.second >= peak - 20 }.first
                    assertTrue("${pace.label()} c$c onset $onset ms", onset <= 350)
                    assertTrue("${pace.label()} c$c sustain $last", last >= 0.85)
                }
            }
        }
    }

    /** A take like the shipped cuts: ~250 ms at −15 dB, then a breath that keeps growing (UI/sound critique S1). */
    private fun slowStart(ms: Long, kind: BreathTake.Kind, seed: Long): TakePcm {
        val t = RealBreathTest.flatTake(ms, kind, seed)
        for (i in t.pcm.indices) {
            val at = i * 1000.0 / RealBreathTest.SRC
            val g = when {
                at < 250 -> 0.18
                at < 600 -> 0.18 + 0.82 * (at - 250) / 350
                at > ms - 300 -> Math.pow(10.0, (-24.0 * (at - (ms - 300)) / 300) / 20)
                else -> 1.0
            }
            t.pcm[i] = (t.pcm[i] * g).toFloat()
        }
        return t
    }

    // Fix round 1: was @Ignore (tester bug); fixed.
    @Test fun aTakeWithTheShippedLeadInStillTurnsWithin350Ms() {
        val ins = (0 until 3).map { slowStart(1_550, BreathTake.Kind.IN, 60L + it) }
        val outs = (0 until 3).map { slowStart(2_780, BreathTake.Kind.OUT, 70L + it) }
        for (pace in listOf(BreathPace.DEFAULT, BreathPace.of(5_000, 5_000), BreathPace.of(8_000, 8_000))) {
            val x = RealBreath.toFloat(RealBreath.render(pace, ins, outs, rate))
            val cycle = BreathSynth.samples(pace.cycleMs, rate)
            val nIn = BreathSynth.samples(pace.inMs, rate)
            for ((from, len) in listOf(0 to nIn, nIn to cycle - nIn)) {
                val w = rate / 20; val h = rate / 100
                val env = ArrayList<Pair<Int, Double>>()
                var s = 0
                while (s + w <= len) { env += (s + w / 2) to rmsDb(x, from + s, from + s + w); s += h }
                val peak = env.maxOf { it.second }
                val onset = env.first { it.second >= peak - 10 }.first * 1000 / rate
                assertTrue("${pace.label()} onset $onset ms", onset <= 350)
            }
        }
    }

    // Fix round 1: was @Ignore (tester bug); fixed.
    @Test fun theDefaultPaceRotatesSeveralShippedTakes() {
        for (pace in listOf(BreathPace.DEFAULT, BreathPace.of(5_000, 5_000), BreathPace.of(3_000, 3_000))) {
            assertTrue("${pace.label()} inhales ${RealBreath.fitting(shippedIns, pace.inMs).size}", RealBreath.fitting(shippedIns, pace.inMs).size >= 3)
            assertTrue("${pace.label()} exhales ${RealBreath.fitting(shippedOuts, pace.outMs).size}", RealBreath.fitting(shippedOuts, pace.outMs).size >= 3)
        }
    }

    @Test fun takePickingIsTotalAndStable() {
        assertEquals(emptyList<TakePcm>(), RealBreath.fitting(emptyList(), 4_000))
        // Ties outside the range keep every tied take (same length twice).
        val a = RealBreathTest.flatTake(1_500, seed = 81); val b = RealBreathTest.flatTake(1_500, seed = 82)
        assertEquals(2, RealBreath.fitting(listOf(a, b), 6_000).size)
        // Too long a take for a short phase: still picked (shrunk), never nothing.
        assertEquals(1, RealBreath.fitting(listOf(RealBreathTest.flatTake(6_000, seed = 83)), 3_000).size)
    }

    @Test fun renderWithoutTakesThrowsSoTheCallerFallsBackToAir() {
        try {
            RealBreath.render(BreathPace.DEFAULT, emptyList(), shippedOuts, rate)
            fail("rendered without inhales")
        } catch (_: IllegalArgumentException) {
        }
        try {
            RealBreath.render(BreathPace.DEFAULT, shippedIns, emptyList(), rate)
            fail("rendered without exhales")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun customPacesAreClampedBeforeTheyReachTheRenderer() {
        assertEquals(BreathPace(3_000, 10_000), BreathPace.of(500, 60_000))
        assertEquals(BreathPace(8_000, 8_000), BreathPace.of(9_000, 10_000))
        assertEquals(BreathPace(3_500, 4_500), BreathPace.of(3_400, 4_400))
        assertEquals(BreathPace.DEFAULT, BreathPace.decode("x/y"))
        assertEquals(BreathPace(3_000, 3_000), BreathPace.decode("-5/0"))
    }

    // ---------------------------------------------------------------- stretch bounds

    @Test fun phaseHandlesTinyHugeAndOddLengths() {
        val take = shippedIns[5] // 1.44 s
        for (n in listOf(0, 1, 2, 7, 480, 4_800, rate * 3 / 10, rate * 10, rate * 10 + 13)) {
            val y = RealBreath.phase(take, n, rate)
            assertEquals(n, y.size)
            assertTrue("n=$n NaN", y.none { it.isNaN() || it.isInfinite() })
            if (n > 0) assertEquals("n=$n first", 0f, y[0], 0f)
            if (n >= 2 * rate / 100) assertEquals("n=$n last", 0f, y[n - 1], 1e-6f)
            val srcPeak = take.pcm.maxOf { abs(it) }
            assertTrue("n=$n peak ${y.maxOfOrNull { abs(it) }} vs source $srcPeak", (y.maxOfOrNull { abs(it) } ?: 0f) <= srcPeak * 1.6f)
        }
    }

    @Test fun stretchAtTheShippedFactorsKeepsTheLevelSteady() {
        // ×2.5 (4·6 inhale), ×3.6 (6·10 exhale), ×6.9 (10 s from the shortest inhale): level in the middle within ±1 dB of the source.
        val take = RealBreathTest.flatTake(1_440, seed = 91)
        val src = rmsDb(take.pcm, RealBreathTest.SRC * 3 / 10, take.pcm.size - RealBreathTest.SRC * 4 / 10)
        for (factor in listOf(2.5, 3.6, 6.9)) {
            val n = (1.44 * factor * rate).toInt()
            val y = RealBreath.phase(take, n, rate)
            assertEquals("×$factor", src, rmsDb(y, (0.4 * rate).toInt(), n - (0.5 * rate).toInt()), 1.0)
        }
    }

    @Test fun anyOutputRateRendersTheRightLength() {
        for (r in listOf(8_000, 22_050, 44_100, 96_000)) {
            val pace = BreathPace.of(3_000, 3_000)
            val pcm = RealBreath.render(pace, shippedIns.take(2), shippedOuts.take(2), r, cycles = 2)
            assertEquals("$r", 2 * BreathSynth.samples(pace.cycleMs, r), pcm.size)
        }
    }

    @Test fun theSameSeedIsTheSameLoopAtEveryRate() {
        for (r in listOf(44_100, 48_000)) {
            val a = RealBreath.render(BreathPace.of(4_000, 4_000), shippedIns, shippedOuts, r, seed = 7L)
            val b = RealBreath.render(BreathPace.of(4_000, 4_000), shippedIns, shippedOuts, r, seed = 7L)
            assertTrue(a.contentEquals(b))
        }
    }

    // ---------------------------------------------------------------- bed changes, fades, ducking (BedMixer)

    private val level = 8_000

    /** Runs [chunks] 20 ms chunks; returns every sample. [plan] gives (cycle, key, ducked, duckDb, closing) per chunk. */
    private fun play(mixer: BedMixer, chunks: Int, plan: (Int) -> Step): ShortArray {
        val out = ShortArray(chunks * 960)
        var pos = 0L
        for (c in 0 until chunks) {
            val st = plan(c)
            val buf = ShortArray(960)
            mixer.mix(buf, st.cycle, st.key, st.want ?: pos, st.ducked, 1.0, st.closing, st.duckDb)
            buf.copyInto(out, c * 960)
            pos += 960
        }
        return out
    }

    private class Step(val cycle: ShortArray?, val key: String?, val ducked: Boolean = false, val duckDb: Double = BedMixer.DUCK_DB, val closing: Boolean = false, val want: Long? = null)

    private fun maxStep(x: ShortArray, from: Int = 1): Int = (max(1, from) until x.size).maxOf { abs(x[it] - x[it - 1]) }

    /** The largest per-sample change a 30 ms fade or an 80 ms duck ramp may make on a constant bed. */
    private val fadeStep = level / (rate * BedMixer.FADE_MS / 1000.0) * 1.05 + 2

    @Test fun aPaceChangeMidHoldFadesOutThenInWithNoClick() {
        val a = ShortArray(rate * 10) { level.toShort() }
        val b = ShortArray(rate * 8) { (level / 2).toShort() }
        val x = play(BedMixer(rate), 60) { c -> if (c < 30) Step(a, "4000/6000|REAL") else Step(b, "4000/4000|REAL") }
        assertTrue("step ${maxStep(x)}", maxStep(x) <= fadeStep)
        // The old bed reaches silence before the new one starts.
        assertTrue(x.copyOfRange(30 * 960, 36 * 960).any { it.toInt() == 0 })
        assertEquals((level / 2).toDouble(), x.last().toDouble(), 1.0)
    }

    @Test fun aStyleFallbackMidDuckChangesDepthWithoutAStep() {
        // Real breath (12 dB) ducked, then the hold's Air stand-in (8 dB) while the line still plays.
        val a = ShortArray(rate * 10) { level.toShort() }
        val x = play(BedMixer(rate), 60) { c ->
            if (c < 30) Step(a, "real", ducked = c >= 10, duckDb = RealBreath.DUCK_DB) else Step(a, "air", ducked = true, duckDb = BedMixer.DUCK_DB)
        }
        assertTrue("step ${maxStep(x)}", maxStep(x) <= fadeStep)
        val ducked8 = 20 * log10(x.last().toDouble() / level)
        assertEquals(-8.0, ducked8, 0.1)
    }

    @Test fun duckDepthChangedWhileDuckedOnTheSameBedRampsInsteadOfJumping() {
        val a = ShortArray(rate * 10) { level.toShort() }
        val x = play(BedMixer(rate), 40) { c -> Step(a, "k", ducked = c >= 5, duckDb = if (c < 20) RealBreath.DUCK_DB else BedMixer.DUCK_DB) }
        assertTrue("step ${maxStep(x, 2 * 960)}", maxStep(x, 2 * 960) <= fadeStep)
    }

    @Test fun pauseSkipAndCloseFadeToExactSilence() {
        val a = ShortArray(rate * 10) { level.toShort() }
        for (how in listOf("pause", "close", "jump")) {
            val m = BedMixer(rate)
            val x = play(m, 40) { c ->
                when {
                    c < 20 -> Step(a, "k")
                    how == "pause" -> Step(null, null)
                    how == "close" -> Step(a, "k", closing = true)
                    else -> Step(a, "k", want = 20 * 960L + rate * 3L) // +3 s: a skip forward in the hold
                }
            }
            assertTrue("$how step ${maxStep(x)}", maxStep(x) <= fadeStep)
            // Silent within the fade and one chunk.
            val silentBy = 20 * 960 + (rate * BedMixer.FADE_MS / 1000).toInt() + 960
            if (how != "jump") {
                assertTrue("$how", x.copyOfRange(silentBy, x.size).all { it.toInt() == 0 })
                assertFalse("$how audible", m.audible)
            } else {
                assertTrue("jump never dips to silence", x.copyOfRange(20 * 960, silentBy).any { it.toInt() == 0 })
            }
        }
    }

    @Test fun aBedThatStartsDuckedRampsFromSilenceToTheDuck() {
        val a = ShortArray(rate * 10) { level.toShort() }
        val x = play(BedMixer(rate), 20) { Step(a, "k", ducked = true, duckDb = RealBreath.DUCK_DB) }
        assertTrue(maxStep(x) <= fadeStep)
        assertEquals(-12.0, 20 * log10(x.last().toDouble() / level), 0.1)
    }

    // ---------------------------------------------------------------- the Air fallback and short holds

    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Evening")
    private fun pose(sec: Int) = PlayerEntry(1, "tree_pose", WorkKind.HOLD, sets = 1, holdSec = sec, restSec = 0, breathe = true)
    private fun run(s0: PlayerState, until: Long): PlayerState {
        var s = s0
        var now = s.startedAt
        while (now < until && s.phase != Phase.Done) { now += 100; s = Player.tick(s, now) }
        return s
    }

    @Test fun takesThatFailToDecodeGiveAirEvenIfALoopIsCached() {
        val bed = BreathBed(BreathPace.DEFAULT, BreathStyle.REAL, zeroMs = 0, startMs = 5_000, stopMs = 60_000)
        for (route in AudioRoute.entries) {
            assertEquals(BreathStyle.airFor(route), BedChoice().choose(bed, route, realReady = true, realFailed = true, now = 0))
            assertEquals(BreathStyle.airFor(route), BedChoice().choose(bed.copy(style = BreathStyle.AUTO), route, realReady = false, realFailed = true, now = 0))
        }
        // Bell and Off never become a bed.
        assertEquals(BreathStyle.BELL, BedChoice().choose(bed.copy(style = BreathStyle.BELL), AudioRoute.SPEAKER, false, true, 0))
        assertEquals(BreathStyle.OFF, BedChoice().choose(bed.copy(style = BreathStyle.OFF), AudioRoute.SPEAKER, false, true, 0))
    }

    @Test fun theFallbackDecisionIsMadeAtTheGraceEdge() {
        val bed = BreathBed(BreathPace.DEFAULT, BreathStyle.REAL, zeroMs = 10_000, startMs = 5_000, stopMs = 60_000)
        val edge = bed.zeroMs + bed.startMs - BedChoice.GRACE_MS
        assertNull(BedChoice().choose(bed, AudioRoute.HEADPHONES, false, false, edge - 1))
        assertEquals(BreathStyle.AIR, BedChoice().choose(bed, AudioRoute.HEADPHONES, false, false, edge))
        // Resumed mid-hold with nothing ready: Air at once (the first breath is long past).
        assertEquals(BreathStyle.AIR_TONE, BedChoice().choose(bed, AudioRoute.SPEAKER, false, false, 40_000))
    }

    // Fix round 1: was @Ignore (tester bug); fixed.
    @Test fun aHoldOnAirStaysOnAirAfterAPause() {
        val s0 = Player.start(src, listOf(pose(sec = 120)), t0, advance = SetAdvance.AUTO)
        var s = run(s0, s0.readyAt!! + 100)
        assertTrue(s.phase is Phase.Timing)
        val c = BedChoice()
        val b1 = PlayerCuePlan.bed(s, BreathStyle.REAL, BreathPace.DEFAULT, spoken = true)!!
        val firstBreath = b1.zeroMs + b1.startMs
        assertEquals(BreathStyle.AIR, c.choose(b1, AudioRoute.HEADPHONES, realReady = false, realFailed = false, now = firstBreath))
        s = Player.togglePause(s, firstBreath + 20_000)
        s = Player.togglePause(s, firstBreath + 30_000)
        val b2 = PlayerCuePlan.bed(s, BreathStyle.REAL, BreathPace.DEFAULT, spoken = true)!!
        assertEquals(BreathStyle.AIR, c.choose(b2, AudioRoute.HEADPHONES, realReady = true, realFailed = false, now = firstBreath + 30_100))
    }

    @Test fun aHoldTooShortForItsFirstBreathPlaysNoBed() {
        for (sec in 3..8) {
            val s0 = Player.start(src, listOf(pose(sec)), t0, advance = SetAdvance.AUTO)
            val s = run(s0, s0.readyAt!! + 100)
            if (s.phase !is Phase.Timing) continue
            for (first in listOf(false, true)) {
                val b = PlayerCuePlan.bed(s, BreathStyle.AUTO, BreathPace.DEFAULT, spoken = true, firstMinute = first) ?: continue
                val end = b.zeroMs + sec * 1000L
                var at = b.zeroMs
                while (at <= end) {
                    if (b.zeroMs + b.startMs >= b.stopMs) {
                        assertNull("$sec s at $at", b.loopPhaseAt(at, 4))
                        assertNull("$sec s at $at", b.phaseAt(at))
                    }
                    at += 50
                }
                // Never sounds into the last 3 s countdown.
                assertTrue("$sec s", b.loopPhaseAt(end - 2_999, 4) == null)
            }
        }
    }

    // ---------------------------------------------------------------- first minute only

    @Test fun firstMinuteStopsAtATurnForEveryPace() {
        for (pace in paces) {
            val s0 = Player.start(src, listOf(pose(sec = 300)), t0, advance = SetAdvance.AUTO)
            val s = run(s0, s0.readyAt!! + 100)
            val b = PlayerCuePlan.bed(s, BreathStyle.AUTO, pace, spoken = true, firstMinute = true)!!
            assertEquals(pace.label(), 6 * pace.cycleMs, b.stopMs - b.zeroMs - b.startMs)
            // The last sample before the stop is the end of an exhale; nothing after it.
            assertEquals(pace.cycleMs - 1, b.phaseAt(b.stopMs - 1))
            assertNull(b.loopPhaseAt(b.stopMs, RealBreath.cyclesFor(pace, rate)))
        }
    }

    // ---------------------------------------------------------------- rep exhales

    private val strengthVoice = HoldVoice(HoldLines.English, name = { "Squats" }, guide = GuideLines.English)
    private val on = GuideOptions(setOf(DoneSignal.SCREEN), repBreath = true)
    private fun squats(key: Int = 1, reps: Int = 10, sets: Int = 3) = PlayerEntry(
        key, "squat", WorkKind.STRENGTH, sets = sets, repsMin = reps, repsMax = reps, restSec = 60, startReps = reps,
    )

    @Test fun repExhalesFollowTheTempoAndStopAtThree() {
        for (reps in listOf(6, 7, 12, 30)) for (tempo in Tempo.entries) {
            val s = Player.start(src, listOf(squats(reps = reps)), t0, advance = SetAdvance.AUTO)
            val b = GuidePlan.repBreaths(s, VoiceDetail.GUIDED, strengthVoice, on.copy(tempo = tempo))
            assertEquals("$reps $tempo", 3, b.size)
            assertEquals("$reps $tempo", listOf(tempo.repMs, tempo.repMs), b.zipWithNext { a, c -> c - a })
        }
        for (reps in 1..5) {
            val s = Player.start(src, listOf(squats(reps = reps)), t0, advance = SetAdvance.AUTO)
            assertEquals("$reps", emptyList<Long>(), GuidePlan.repBreaths(s, VoiceDetail.GUIDED, strengthVoice, on))
        }
    }

    @Test fun aOneSetMoveAndTheSecondMoveStillGetTheirFirstSet() {
        val s = Player.start(src, listOf(squats(key = 1, sets = 1), squats(key = 2)), t0, advance = SetAdvance.AUTO)
        assertEquals(3, GuidePlan.repBreaths(s, VoiceDetail.GUIDED, strengthVoice, on).size)
        var s2 = Player.done(s, s.readyAt!! + 40_000)
        s2 = run(s2, s2.startedAt + 200_000)
        if (s2.current?.key == 2 && s2.phase == Phase.Ready) {
            assertEquals(3, GuidePlan.repBreaths(s2, VoiceDetail.GUIDED, strengthVoice, on).size)
        }
    }

    @Test fun repExhalesAreReplannedWhenTheTempoChangesMidSet() {
        val s = Player.start(src, listOf(squats()), t0, advance = SetAdvance.AUTO)
        val normal = GuidePlan.repBreaths(s, VoiceDetail.GUIDED, strengthVoice, on.copy(tempo = Tempo.NORMAL))
        val slow = GuidePlan.repBreaths(s, VoiceDetail.GUIDED, strengthVoice, on.copy(tempo = Tempo.SLOW))
        assertEquals(normal.first() - Tempo.NORMAL.repMs + Tempo.SLOW.repMs, slow.first())
        // A shot already started keeps playing when the plan changes under it.
        val m = ShotMixer(rate)
        m.plan(normal)
        val buf = ShortArray(960)
        m.mix(buf, normal.first() - 5, 1.0) { ShortArray(rate) { 1_000 } }
        assertTrue(buf.any { it.toInt() != 0 })
        m.plan(slow)
        assertTrue(m.audible)
        val next = ShortArray(960)
        m.mix(next, normal.first() + 15, 1.0) { ShortArray(rate) { 1_000 } }
        assertTrue(next.all { it.toInt() == 1_000 })
    }

    // Fix round 1: was @Ignore (tester bug); fixed.
    @Test fun aShotIsNeverStartedTwiceAcrossReplans() {
        val m = ShotMixer(rate)
        val times = listOf(10_000L, 13_000L)
        m.plan(times)
        val buf = ShortArray(960)
        m.mix(buf, 9_995, 1.0) { ShortArray(rate) { 1_000 } }
        m.plan(emptyList()) // SessionAudio.shots(emptyList()) while sounds are briefly off
        m.plan(times)
        val again = ShortArray(960)
        m.mix(again, 10_015, 1.0) { ShortArray(rate) { 1_000 } }
        assertTrue("doubled: ${again.maxOf { it }}", again.all { it.toInt() == 1_000 })
    }

    // Fix round 1: was @Ignore (tester bug); fixed.
    @Test fun theRepExhaleDoesNotSitOnTheSpokenNumber() {
        val s = Player.start(src, listOf(squats()), t0, advance = SetAdvance.AUTO)
        val cues = PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED, voice = strengthVoice, guide = on)
        val spoken = cues.filter { it.text != null }.map { it.atMs }
        for (b in GuidePlan.repBreaths(s, VoiceDetail.GUIDED, strengthVoice, on)) {
            assertTrue("exhale at $b sits on a line", spoken.none { abs(it - b) < 150 })
        }
    }

    @Test fun closingWithAShotSoundingFadesItAndLetsTheTrackClose() {
        // Code review M1: the track closes within 0.9 s of a lift: the exhale fades over 30 ms (no cut, no click),
        // nothing new starts, and the mixer goes quiet so the worker can release the track.
        val m = ShotMixer(rate)
        m.plan(listOf(1_000L, 1_100L))
        val shot = ShortArray(rate) { 10_000 }
        val first = ShortArray(960); m.mix(first, 1_000, 1.0) { shot }
        assertTrue(m.audible)
        var last = first.last().toInt()
        var chunks = 0
        while (m.audible) {
            val buf = ShortArray(960)
            m.mix(buf, 1_020L + chunks * 20, 1.0, stopping = true) { shot }
            for (v in buf) { assertTrue("step ${v - last}", abs(v - last) <= 330); last = v.toInt() }
            chunks++
            assertTrue("still audible after $chunks chunks", chunks <= 3)
        }
        assertEquals(0, last)
    }

    @Test fun speechDucksARepExhale12Db() {
        val m = ShotMixer(rate)
        m.plan(listOf(0L))
        val shot = ShortArray(rate) { 10_000 }
        val buf = ShortArray(960)
        m.mix(buf, 0, 1.0, ducked = true) { shot }
        // Ducked from the first sample when the line was already playing.
        assertEquals(10_000 * Math.pow(10.0, -RealBreath.DUCK_DB / 20), buf[10].toDouble(), 2.0)
        // Ramps back up (no step) when the line ends.
        var last = buf.last().toInt()
        repeat(6) {
            val b = ShortArray(960); m.mix(b, 20L * (it + 1), 1.0) { shot }
            for (v in b) { assertTrue(abs(v - last) <= 20); last = v.toInt() }
        }
        assertEquals(10_000, last)
    }

    @Test fun shotsAtChunkEdgesPlayWholeAndOverlapsClipSafely() {
        val m = ShotMixer(rate)
        val shot = ShortArray(2_000) { (it + 1).toShort() }
        // Planned exactly at the next chunk's first sample.
        m.plan(listOf(1_020L))
        val a = ShortArray(960); m.mix(a, 1_000, 1.0) { shot }
        val b = ShortArray(960); m.mix(b, 1_020, 1.0) { shot }
        val c = ShortArray(960); m.mix(c, 1_040, 1.0) { shot }
        val d = ShortArray(960); m.mix(d, 1_060, 1.0) { shot }
        assertTrue(a.all { it.toInt() == 0 })
        val got = (b + c + d).filter { it.toInt() != 0 }
        assertEquals(shot.toList(), got)
        assertFalse(m.audible)
        // Two loud shots on one sample clip, never wrap.
        val m2 = ShotMixer(rate)
        m2.plan(listOf(0L, 1L))
        val buf = ShortArray(960)
        m2.mix(buf, 0, 1.0) { ShortArray(960) { 30_000 } }
        assertTrue(buf.all { it >= 0 })
        assertEquals(32_767, buf[100].toInt())
    }

    @Test fun aShotExactlyLateMsLatePlaysAndClearStopsEverything() {
        val m = ShotMixer(rate)
        m.plan(listOf(1_000L))
        val buf = ShortArray(960)
        m.mix(buf, 1_000 + ShotMixer.LATE_MS, 1.0) { ShortArray(4_800) { 500 } }
        assertEquals(500, buf[0].toInt())
        m.clear()
        assertFalse(m.audible)
        val next = ShortArray(960)
        m.mix(next, 1_060, 1.0) { ShortArray(4_800) { 500 } }
        assertTrue(next.all { it.toInt() == 0 })
        // Volume 0 adds nothing.
        val q = ShotMixer(rate); q.plan(listOf(0L))
        val z = ShortArray(960); q.mix(z, 0, 0.0) { ShortArray(960) { 9_000 } }
        assertTrue(z.all { it.toInt() == 0 })
    }

    // ---------------------------------------------------------------- memory budget

    @Test fun loopsStayUnderSixMegabytesAtTheUsualOutputRates() {
        for (r in listOf(44_100, 48_000)) for (pace in paces + BreathPace.of(8_000, 8_000)) {
            val bytes = 2L * RealBreath.cyclesFor(pace, r) * BreathSynth.samples(pace.cycleMs, r)
            assertTrue("$r ${pace.label()} $bytes", bytes <= RealBreath.MAX_LOOP_BYTES)
        }
    }

    // Fix round 1: was @Ignore (tester bug); fixed.
    @Test fun loopsStayUnderSixMegabytesAtHighOutputRates() {
        // Fix round 1: the session track (and so the render) runs at most at 48 kHz (RealBreath.rateFor), and a loop
        // may hold a single cycle when two don't fit.
        for (device in listOf(44_100, 48_000, 96_000, 192_000)) {
            val r = RealBreath.rateFor(device)
            assertTrue(r <= 48_000)
            for (pace in listOf(BreathPace.of(8_000, 8_000), BreathPace.of(8_000, 10_000), BreathPace.of(3_000, 10_000))) {
                val bytes = 2L * RealBreath.cyclesFor(pace, r) * BreathSynth.samples(pace.cycleMs, r)
                assertTrue("$device ${pace.label()} $bytes", bytes <= RealBreath.MAX_LOOP_BYTES)
            }
        }
        for (r in listOf(96_000, 192_000)) {
            val pace = BreathPace.of(8_000, 8_000)
            val bytes = 2L * RealBreath.cyclesFor(pace, RealBreath.rateFor(r)) * BreathSynth.samples(pace.cycleMs, RealBreath.rateFor(r))
            assertTrue("$r ${pace.label()} $bytes", bytes <= RealBreath.MAX_LOOP_BYTES)
        }
    }

    @Test fun decodedShippedTakesFitInThreeMegabytes() {
        // Decoded once as FloatArray at 24 kHz (BreathTakes): the whole Deeper set.
        val bytes = BreathPins.TAKES.sumOf { it.lengthMs * 24L * 4L }
        assertTrue("$bytes", bytes <= 3_000_000)
    }

    // ---------------------------------------------------------------- the Sound lab stays out of release

    private val repo: File = File(System.getProperty("kinetry.breath") ?: "../app/src/main/assets/breath").absoluteFile
        .parentFile!!.parentFile!!.parentFile!!.parentFile!!.parentFile!!

    @Test fun theSoundLabIsDebugOnlyEverywhereItIsReached() {
        val app = File(repo, "app/src/main/java/app/klabs/kinetry/ui/KinetryApp.kt").readText()
        val route = app.lines().filter { "DEV_SOUND_LAB" in it || "onSoundLab" in it }
        assertTrue(route.toString(), route.isNotEmpty())
        assertTrue("Sound lab reached without BuildConfig.DEBUG: $route", route.filter { "onSoundLab =" in it }.all { "BuildConfig.DEBUG" in it })
        val strip = File(repo, "tools/release/check_release_strip.py").readText()
        assertTrue("app.klabs.kinetry.audio.SoundLab\"" in strip && "app.klabs.kinetry.audio.SoundLabKt" in strip)
        assertTrue("assets/breath-candidates/" in strip)
        // No candidate leaks into src/main, under any name.
        val mainAssets = File(repo, "app/src/main/assets")
        val leaked = mainAssets.walkTopDown().filter { it.isFile && it.name.endsWith(".ogg") && it.parentFile.name != "breath" && "breath" in it.path }.toList()
        assertEquals(emptyList<File>(), leaked)
        val shipped = File(mainAssets, "breath").list()!!.filter { it.endsWith(".ogg") }.map { it.removeSuffix(".ogg") }.toSet()
        assertEquals(BreathPins.TAKES.map { it.id }.toSet(), shipped)
    }
}
