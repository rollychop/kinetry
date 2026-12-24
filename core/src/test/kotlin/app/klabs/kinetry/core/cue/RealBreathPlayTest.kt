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
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Real breath in play (critique B3, B6): fallback, duck depth, loop phase, first minute, rep exhales and their timing. */
class RealBreathPlayTest {
    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Morning")
    private val strengthVoice = HoldVoice(HoldLines.English, name = { "Squats" }, guide = GuideLines.English)

    private fun squats(sets: Int = 3, reps: Int = 10, weighted: Boolean = false) = PlayerEntry(
        1, if (weighted) "back_squat" else "squat", WorkKind.STRENGTH, sets = sets, repsMin = reps, repsMax = reps,
        restSec = 60, weighted = weighted, startWeightKg = if (weighted) 40.0 else null, startReps = reps,
    )

    private fun pose(sec: Int = 60) = PlayerEntry(1, "tree_pose", WorkKind.HOLD, sets = 1, holdSec = sec, restSec = 0, breathe = true)

    private fun plank() = PlayerEntry(2, "plank", WorkKind.HOLD, sets = 1, holdSec = 30, restSec = 0)

    private fun run(s0: PlayerState, until: Long): PlayerState {
        var s = s0
        var now = s.startedAt
        while (now < until && s.phase != Phase.Done) { now += 100; s = Player.tick(s, now) }
        return s
    }

    // ---- B3: which bed plays ----

    private val bed = BreathBed(BreathPace.DEFAULT, BreathStyle.REAL, zeroMs = 10_000, startMs = 5_000, stopMs = 60_000)

    @Test fun realBreathPlaysWhenReadyAndAirStandsInOtherwiseNeverSilence() {
        val c = BedChoice()
        assertEquals(BreathStyle.REAL, c.choose(bed, AudioRoute.SPEAKER, realReady = true, realFailed = false, now = 15_000))
        // Takes that can't be decoded: Air for the output, every hold.
        assertEquals(BreathStyle.AIR_TONE, BedChoice().choose(bed, AudioRoute.SPEAKER, realReady = false, realFailed = true, now = 10_000))
        assertEquals(BreathStyle.AIR, BedChoice().choose(bed, AudioRoute.HEADPHONES, realReady = false, realFailed = true, now = 10_000))
    }

    @Test fun notReadyByTheFirstBreathMeansAirForTheWholeHold() {
        val c = BedChoice()
        // Still rendering, first breath not due: wait (nothing breathes yet anyway).
        assertNull(c.choose(bed, AudioRoute.SPEAKER, realReady = false, realFailed = false, now = 12_000))
        // First breath due and still not ready: Air.
        assertEquals(BreathStyle.AIR_TONE, c.choose(bed, AudioRoute.SPEAKER, realReady = false, realFailed = false, now = 14_900))
        // Ready a moment later: this hold stays on Air (no switch mid-hold) ...
        assertEquals(BreathStyle.AIR_TONE, c.choose(bed, AudioRoute.SPEAKER, realReady = true, realFailed = false, now = 16_000))
        // ... and the next hold plays Real breath.
        val next = bed.copy(zeroMs = 80_000)
        assertEquals(BreathStyle.REAL, c.choose(next, AudioRoute.SPEAKER, realReady = true, realFailed = false, now = 85_000))
    }

    @Test fun chosenAirAndBellAreNotTouched() {
        val c = BedChoice()
        assertEquals(BreathStyle.AIR, c.choose(bed.copy(style = BreathStyle.AIR), AudioRoute.SPEAKER, false, true, 15_000))
        assertEquals(BreathStyle.AIR_TONE, c.choose(bed.copy(style = BreathStyle.AIR_TONE), AudioRoute.HEADPHONES, true, false, 15_000))
    }

    @Test fun autoIsAirUntilRohitSaysYesAndRealBreathIsABed() {
        assertEquals(BreathStyle.AIR_TONE, BreathStyle.AUTO.resolve(AudioRoute.SPEAKER))
        assertEquals(BreathStyle.AIR, BreathStyle.AUTO.resolve(AudioRoute.HEADPHONES))
        assertFalse(BreathStyle.AUTO_IS_REAL)
        assertTrue(BreathStyle.REAL.isBed && BreathStyle.AUTO.isBed && BreathStyle.AIR.isBed)
        assertTrue(!BreathStyle.BELL.isBed && !BreathStyle.OFF.isBed)
    }

    // ---- B3: duck depth, loop phase ----

    private var pos = 0L

    private fun steadyDb(mixer: BedMixer, cycle: ShortArray, ducked: Boolean, duckDb: Double): Double {
        val buf = ShortArray(960)
        var last = 0.0
        repeat(30) {
            // The clock moves on with the audio (no jump, so no re-fade).
            mixer.mix(buf, cycle, "k", pos % cycle.size, ducked = ducked, volume = 1.0, duckDb = duckDb)
            pos += buf.size
            last = sqrt(buf.sumOf { it.toDouble() * it } / buf.size)
        }
        return 20 * log10(max(last, 1e-9))
    }

    @Test fun speechDucksRealBreathTwelveDecibelsAndAirEight() {
        val cycle = ShortArray(48_000) { 8_000 }
        for ((depth, want) in listOf(RealBreath.DUCK_DB to 12.0, BedMixer.DUCK_DB to 8.0)) {
            pos = 0
            val full = steadyDb(BedMixer(48_000), cycle, ducked = false, duckDb = depth)
            pos = 0
            val m = BedMixer(48_000)
            steadyDb(m, cycle, ducked = false, duckDb = depth)
            val ducked = steadyDb(m, cycle, ducked = true, duckDb = depth)
            assertEquals(want, full - ducked, 0.05)
        }
    }

    @Test fun theLoopRunsFourCyclesWhileTheDotRunsOne() {
        val b = BreathBed(BreathPace.DEFAULT, BreathStyle.REAL, zeroMs = 0, startMs = 5_000, stopMs = 100_000)
        val at = 5_000 + 3 * 10_000L + 2_500
        assertEquals(2_500L, b.phaseAt(at))
        assertEquals(32_500L, b.loopPhaseAt(at, 4))
        assertEquals(2_500L, b.loopPhaseAt(5_000 + 4 * 10_000L + 2_500, 4))
        assertNull(b.loopPhaseAt(4_999, 4))
        assertNull(b.loopPhaseAt(100_000, 4))
    }

    @Test fun firstMinuteOnlyStopsTheBedAfterSixCyclesAtATurn() {
        val s0 = Player.start(src, listOf(pose(sec = 180)), t0, advance = SetAdvance.AUTO)
        val s = run(s0, s0.readyAt!! + 100)
        assertTrue(s.phase is Phase.Timing)
        val whole = PlayerCuePlan.bed(s, BreathStyle.AUTO, BreathPace.DEFAULT, spoken = true)!!
        val first = PlayerCuePlan.bed(s, BreathStyle.AUTO, BreathPace.DEFAULT, spoken = true, firstMinute = true)!!
        assertEquals(whole.zeroMs + whole.startMs + 6 * 10_000L, first.stopMs)
        assertTrue(whole.stopMs > first.stopMs)
        // Off by default, and a hold shorter than six cycles keeps its own end.
        val short = run(Player.start(src, listOf(pose(sec = 30)), t0, advance = SetAdvance.AUTO), t0 + Player.FIRST_LEAD_IN_MS + 100)
        assertEquals(
            PlayerCuePlan.bed(short, BreathStyle.AUTO, BreathPace.DEFAULT, true)!!.stopMs,
            PlayerCuePlan.bed(short, BreathStyle.AUTO, BreathPace.DEFAULT, true, firstMinute = true)!!.stopMs,
        )
    }

    // ---- B6: rep exhales from the tempo count ----

    private val on = GuideOptions(setOf(DoneSignal.SCREEN), repBreath = true)

    @Test fun repExhalesLandOnTheFirstThreeLiftsOfTheFirstSetOnly() {
        val s = Player.start(src, listOf(squats()), t0, advance = SetAdvance.AUTO)
        val cues = PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED, voice = strengthVoice, guide = on)
        val lifts = cues.filter { it.id.startsWith("g:n:") }.map { it.atMs }
        val breaths = GuidePlan.repBreaths(s, VoiceDetail.GUIDED, strengthVoice, on)
        // The count's first three numbers ("1", "2", "3", the start of each lift), each REP_BREATH_DELAY_MS later, so
        // the word is heard first (fix round 1, UI S3).
        assertEquals(lifts.take(3).map { it + GuidePlan.REP_BREATH_DELAY_MS }, breaths)
        // Off by default.
        assertEquals(emptyList<Long>(), GuidePlan.repBreaths(s, VoiceDetail.GUIDED, strengthVoice, GuideOptions(setOf(DoneSignal.SCREEN))))
        // Set 2: none.
        var s2 = Player.done(s, s.readyAt!! + 40_000)
        s2 = Player.tick(s2, (s2.phase as Phase.Resting).endsAt + 50)
        assertEquals(Phase.Ready, s2.phase)
        assertEquals(emptyList<Long>(), GuidePlan.repBreaths(s2, VoiceDetail.GUIDED, strengthVoice, on))
    }

    @Test fun repExhalesSkipShortSetsWeightedSetsPlanksAndLowerGuideLevels() {
        val five = Player.start(src, listOf(squats(reps = 5)), t0, advance = SetAdvance.AUTO)
        assertEquals(emptyList<Long>(), GuidePlan.repBreaths(five, VoiceDetail.GUIDED, strengthVoice, on))
        val six = Player.start(src, listOf(squats(reps = 6)), t0, advance = SetAdvance.AUTO)
        assertEquals(3, GuidePlan.repBreaths(six, VoiceDetail.GUIDED, strengthVoice, on).size)
        val weighted = Player.start(src, listOf(squats(weighted = true)), t0, advance = SetAdvance.AUTO)
        assertEquals(emptyList<Long>(), GuidePlan.repBreaths(weighted, VoiceDetail.GUIDED, strengthVoice, on))
        val plank = Player.start(src, listOf(plank()), t0, advance = SetAdvance.AUTO)
        assertEquals(emptyList<Long>(), GuidePlan.repBreaths(plank, VoiceDetail.GUIDED, strengthVoice, on))
        // No tempo count below Full (Guided with the voice), so no rep exhale either.
        val s = Player.start(src, listOf(squats()), t0, advance = SetAdvance.AUTO)
        assertEquals(emptyList<Long>(), GuidePlan.repBreaths(s, VoiceDetail.STANDARD, strengthVoice, on))
        assertEquals(emptyList<Long>(), GuidePlan.repBreaths(s, VoiceDetail.GUIDED, null, on))
    }

    @Test fun theLiftIsLongEnoughForAnExhaleAtBothTempos() {
        for (tempo in Tempo.entries) {
            val down = tempo.repMs - 1_000
            assertTrue(tempo.repMs - down >= GuidePlan.REP_BREATH_MIN_PHASE_MS)
            val s = Player.start(src, listOf(squats()), t0, advance = SetAdvance.AUTO)
            val b = GuidePlan.repBreaths(s, VoiceDetail.GUIDED, strengthVoice, on.copy(tempo = tempo))
            assertEquals(listOf(tempo.repMs, tempo.repMs), b.zipWithNext { a, c -> c - a })
        }
    }

    // ---- B6: the exhale is heard on time, whatever the output latency ----

    /** A simulated phone: 20 ms chunks, the clock read with ±[jitter] ms error, [latency] ms from write to ear. */
    private fun heardStartError(latency: Long, jitter: Long, shotAt: Long): Long {
        val rate = 48_000
        val mixer = ShotMixer(rate)
        mixer.plan(listOf(shotAt))
        val pcm = ShortArray(rate / 2) { 10_000 }
        val chunk = rate / 50
        var written = 0L
        val rng = RealBreath.Rng(3L)
        val start = shotAt - 2_000
        while (true) {
            val trueHeardAt = start + written * 1000 / rate + latency // when this chunk really reaches the ear
            val measured = trueHeardAt + (rng.range(-jitter.toDouble(), jitter.toDouble())).toLong()
            val buf = ShortArray(chunk)
            mixer.mix(buf, measured, 1.0) { pcm }
            val first = buf.indexOfFirst { it.toInt() != 0 }
            if (first >= 0) return trueHeardAt + first * 1000L / rate - shotAt
            written += chunk
            if (written > rate * 5L) error("never played")
        }
    }

    @Test fun theExhaleStartsWithinFortyMillisecondsOfItsTurnOnAnyOutput() {
        // Speaker (~40 ms), wired (~60), a slow phone's 180 ms buffer, Bluetooth (~250 ms).
        for (latency in listOf(40L, 60L, 180L, 250L)) for (jitter in listOf(0L, 15L)) {
            val err = heardStartError(latency, jitter, shotAt = 50_000)
            assertTrue("latency $latency, jitter $jitter: $err ms", abs(err) <= 40)
        }
    }

    @Test fun aShotSeenTooLateIsSkippedNotPlayedOffTheBeat() {
        val m = ShotMixer(48_000)
        m.plan(listOf(1_000L))
        val buf = ShortArray(960)
        m.mix(buf, 1_000 + ShotMixer.LATE_MS + 20, 1.0) { ShortArray(4_800) { 1_000 } }
        assertTrue(buf.all { it.toInt() == 0 })
        // Planned again, it isn't replayed either.
        m.mix(buf, 1_100, 1.0) { ShortArray(4_800) { 1_000 } }
        assertTrue(buf.all { it.toInt() == 0 })
    }
}
