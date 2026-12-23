package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.WorkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * M-S tester: tries to break the cue scheduler and the player's cue plan (overlaps, pauses, short rests,
 * long holds, sides, intervals, background, settings mid-session, calls, focus loss, rapid reps, an hour
 * of virtual time). Tests marked @Ignore("BUG: …") show a bug; remove the @Ignore once it is fixed.
 */
class CueStressTest {
    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Stress")

    /** The app as it runs: scheduler every [step] ms (optionally jittered), player ticked every 100 ms. */
    private inner class Sim(
        var state: PlayerState,
        var detail: VoiceDetail = VoiceDetail.STANDARD,
        val port: FakePort = FakePort(),
        val jitter: Boolean = false,
    ) {
        val sink = FakeSink()
        val trace = ArrayList<CueTrace>()
        val scheduler = CueScheduler(sink, FocusPolicy(port)).also { it.onTrace = { t -> trace += t } }
        val cues = PlayerCues(scheduler)
        var now = t0
        private var lastPlayerTick = t0
        private var rng = 12345L

        init { cues.update(state, now, detail) }

        fun act(f: (PlayerState, Long) -> PlayerState) {
            state = f(state, now)
            cues.update(state, now, detail)
        }

        private fun step(): Long {
            if (!jitter) return 10
            rng = (rng * 6364136223846793005L + 1442695040888963407L)
            return 7 + ((rng ushr 33) % 17) // 7..23 ms, like frames on a busy phone
        }

        fun runTo(ms: Long) {
            val end = t0 + ms
            while (now < end) {
                now = minOf(end, now + step())
                scheduler.tick(now)
                if (now - lastPlayerTick >= 100) {
                    lastPlayerTick = now
                    val old = state
                    state = Player.tick(state, now)
                    if (state != old) cues.update(state, now, detail)
                }
            }
        }

        fun sounds(what: String) = trace.filter { it.what == "sound" && it.detail == what }.map { it.atMs - t0 }
        fun haptics() = trace.filter { it.what == "haptic" }
    }

    private fun hold(sec: Int, sets: Int = 1, perSide: Boolean = false, rest: Int = 0) =
        PlayerEntry(1, "plank", WorkKind.HOLD, sets, holdSec = sec, perSide = perSide, restSec = rest)

    // ------------------------------------------------------------ overlapping deadlines

    @Test fun overlappingP0CuesAtTheSameMillisecondEachPlayOnce() {
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(FakePort()))
        s.replan(listOf(
            PlannedCue("a", 1_000, sound = CueSound.TICK),
            PlannedCue("b", 1_000, sound = CueSound.HALFWAY),
            PlannedCue("c", 1_000, sound = CueSound.INHALE),
        ), 0)
        for (t in 0L..2_000L step 10) s.tick(t)
        assertEquals(listOf("tick", "halfway", "inhale"), sink.sounds)
        // Re-planning the same cues after they fired never plays them again.
        s.replan(listOf(PlannedCue("a", 1_000, sound = CueSound.TICK), PlannedCue("b", 1_000, sound = CueSound.HALFWAY)), 1_100)
        for (t in 1_100L..2_000L step 10) s.tick(t)
        assertEquals(3, sink.sounds.size)
    }

    @Test fun aCountdownCollidingWithACameraFaultAndARepCountStaysOnTime() {
        val sink = FakeSink()
        val trace = ArrayList<CueTrace>()
        val s = CueScheduler(sink, FocusPolicy(FakePort()), estimate = { 400 }).also { it.onTrace = { t -> trace += t } }
        val burst = listOf(7_000L, 8_000L, 9_000L).map {
            PlannedCue("tick$it", it, sound = CueSound.TICK, haptic = CueHaptic.TICK, focus = CueFocus.BURST, burstStartMs = 7_000, burstEndMs = 10_260)
        } + PlannedCue("go", 10_000, sound = CueSound.GO, haptic = CueHaptic.CONFIRM, focus = CueFocus.BURST, burstStartMs = 7_000, burstEndMs = 10_260)
        s.replan(burst, 0)
        for (t in 0L..11_000L step 10) {
            s.tick(t)
            if (t == 7_500L) assertFalse("rep count inside the 3-2-1", s.say("5", CueLevel.P1, t))
            if (t == 7_510L) assertFalse("fault inside the 3-2-1", s.say("Chest up", CueLevel.P2, t, fallback = CueSound.TICK))
            if (t == 8_990L) assertFalse("info right before a tick", s.say("Looks good", CueLevel.P3, t))
        }
        assertTrue(sink.spoken.isEmpty())
        assertEquals(listOf(7_000L, 8_000L, 9_000L), trace.filter { it.what == "sound" && it.detail == "tick" }.map { it.atMs })
        assertEquals(10_000L, trace.single { it.what == "sound" && it.detail == "go" }.atMs)
        assertEquals("only the four planned sounds", 4, sink.sounds.size)
    }

    @Test fun speechThatWouldRunIntoTheCountdownIsNotStarted() {
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(FakePort()), estimate = { it.length * 100L })
        s.replan(listOf(PlannedCue("t", 7_000, sound = CueSound.TICK, focus = CueFocus.BURST, burstStartMs = 7_000, burstEndMs = 10_000)), 0)
        // 5 chars = 500 ms; at 6.3 s it would end at 6.8 s + 300 ms gap = 7.1 s: into the burst.
        assertFalse(s.say("Hello", CueLevel.P2, 6_300))
        // At 6.1 s it ends at 6.6 + 0.3 = 6.9 s: fits.
        assertTrue(s.say("Hello", CueLevel.P2, 6_100))
    }

    @Ignore("BUG: a line can start on top of a P0 sound that is still playing (halfway bell, breath tone); M-V needs 'nothing overlaps a tick'")
    @Test fun aLineDoesNotStartOverAP0SoundStillPlaying() {
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(FakePort()), estimate = { 500 })
        s.replan(listOf(PlannedCue("half", 1_000, sound = CueSound.HALFWAY)), 0)
        s.tick(1_000)
        assertEquals(listOf("halfway"), sink.sounds)
        // The halfway bell lasts 420 ms; a line at 1.1 s would talk over it.
        assertFalse(s.say("Ten seconds left", CueLevel.P2, 1_100))
    }

    // ------------------------------------------------------------ pause, resume, skip

    @Test fun pauseInsideTheCountdownStopsItAndSkipPlaysTheEndOnce() {
        val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, restSec = 20)
        val sim = Sim(Player.start(src, listOf(e), t0))
        sim.act { s, n -> Player.logSet(s, n) }
        sim.runTo(18_500) // tick at 17 s and 18 s played
        sim.act { s, n -> Player.pauseRest(s, n) }
        sim.runTo(30_000)
        assertEquals(listOf(17_000L, 18_000L), sim.sounds("tick"))
        sim.act { s, n -> Player.skipRest(s, n) }
        sim.runTo(31_000)
        assertEquals(listOf(30_000L), sim.sounds("rest_end"))
        assertEquals(2, sim.sounds("tick").size)
    }

    @Ignore("BUG: pausing within 250 ms after a countdown tick and resuming replays that same tick (new id, kept by KEEP_PAST_MS)")
    @Test fun resumingRightAfterATickDoesNotReplayIt() {
        val sim = Sim(Player.start(src, listOf(hold(30)), t0))
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(27_100) // tick "3" at 27 s
        sim.act { s, n -> Player.pauseTimer(s, n) }
        sim.runTo(40_000)
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(45_000)
        assertEquals("3-2-1 once each", 3, sim.sounds("tick").size)
    }

    @Test fun resumeAfterAPauseRestartsTheCountdownFromTheClock() {
        val sim = Sim(Player.start(src, listOf(hold(30)), t0))
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(10_000)
        sim.act { s, n -> Player.pauseTimer(s, n) }
        sim.runTo(50_000)
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(75_000)
        assertEquals(listOf(67_000L, 68_000L, 69_000L), sim.sounds("tick"))
        assertEquals(listOf(70_000L), sim.sounds("finish"))
        assertEquals("halfway at 15 s of the timer, after the resume", listOf(55_000L), sim.sounds("halfway"))
    }

    @Ignore("BUG: +15 s after the halfway bell plays a second halfway bell (its id includes the target)")
    @Test fun plusFifteenAfterHalfwayDoesNotRingHalfwayAgain() {
        val sim = Sim(Player.start(src, listOf(hold(30)), t0))
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(20_000)
        assertEquals(1, sim.sounds("halfway").size)
        sim.act { s, n -> Player.extendTimer(s, 15, n) }
        sim.runTo(50_000)
        assertEquals("one halfway per hold", 1, sim.sounds("halfway").size)
    }

    @Test fun plusFifteenMidCountdownCancelsTheRestOfIt() {
        val sim = Sim(Player.start(src, listOf(hold(30)), t0))
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(28_500) // ticks at 27, 28
        sim.act { s, n -> Player.extendTimer(s, 15, n) }
        sim.runTo(50_000)
        assertEquals(listOf(27_000L, 28_000L, 42_000L, 43_000L, 44_000L), sim.sounds("tick"))
        assertEquals(listOf(45_000L), sim.sounds("finish"))
    }

    // ------------------------------------------------------------ late frames

    @Ignore("BUG: a state-change cue skipped as late (a janky frame > 250 ms) is lost: the change that follows plays no sound and no haptic")
    @Test fun aLateFrameAtTheRestEndStillGivesTheRestEndHaptic() {
        val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, restSec = 20)
        val sink = FakeSink()
        val scheduler = CueScheduler(sink, FocusPolicy(FakePort()))
        val cues = PlayerCues(scheduler)
        var s = Player.logSet(Player.start(src, listOf(e), t0), t0)
        cues.update(s, t0, VoiceDetail.STANDARD)
        for (t in t0..t0 + 19_990 step 10) scheduler.tick(t)
        // The main thread stalls for 300 ms over the rest end (GC, camera frame); then both run.
        val late = t0 + 20_300
        scheduler.tick(late)
        s = Player.tick(s, late)
        assertTrue(s.phase is Phase.Ready)
        cues.update(s, late, VoiceDetail.STANDARD)
        // Before M-S the screen always confirmed the rest end by haptic.
        assertEquals("CONFIRM", sink.haptics.last())
    }

    // ------------------------------------------------------------ very short rests

    @Test fun veryShortRestsHaveTheirTicksAndRestEndOnTime() {
        for (rest in 1..3) {
            val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, restSec = rest)
            val sim = Sim(Player.start(src, listOf(e), t0))
            sim.runTo(1_000)
            sim.act { s, n -> Player.logSet(s, n) }
            sim.runTo(1_000 + rest * 1000L + 1_000)
            val end = 1_000 + rest * 1000L
            assertEquals("rest $rest s set_done", listOf(1_000L), sim.sounds("set_done"))
            assertEquals("rest $rest s ticks", (rest - 1 downTo 1).map { end - it * 1000L }, sim.sounds("tick"))
            assertEquals("rest $rest s rest_end", listOf(end), sim.sounds("rest_end"))
            // No tick lands on the set-done chime (520 ms).
            assertTrue(sim.sounds("tick").all { it >= 1_000 + CueSound.SET_DONE.durationMs })
        }
    }

    // ------------------------------------------------------------ long holds, sides, intervals

    @Test fun aTenMinuteGuidedHoldKeepsBreathTonesClearAndDucksOnlyForBursts() {
        val sim = Sim(Player.start(src, listOf(hold(600)), t0), VoiceDetail.GUIDED)
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(605_000)
        val inh = sim.sounds("inhale")
        val exh = sim.sounds("exhale")
        assertTrue("inhales ${inh.size}", inh.size >= 55)
        assertTrue("exhales ${exh.size}", exh.size >= 55)
        // On the hold's clock exactly: inhales at 10 s steps, exhales 4 s after.
        assertTrue(inh.all { it % 10_000 == 0L })
        assertTrue(exh.all { it % 10_000 == 4_000L })
        // No two sounds overlap.
        val all = sim.trace.filter { it.what == "sound" }.map { it.atMs to CueSound.entries.first { s -> s.file == it.detail }.durationMs }
        for ((a, b) in all.zipWithNext()) assertTrue("${a.first} overlaps ${b.first}", a.first + a.second <= b.first)
        assertEquals(listOf(597_000L, 598_000L, 599_000L), sim.sounds("tick"))
        assertEquals(listOf(600_000L), sim.sounds("finish"))
        assertEquals("halfway at 5 min", listOf(300_000L), sim.sounds("halfway"))
        assertTrue("focus requests ${sim.port.requests}", sim.port.requests <= 2)
        assertFalse("focus given back at the end", sim.port.held)
    }

    @Test fun oneSidedHoldsSwitchSidesOnTimeAndEachSideHasItsOwnCountdownAndHalfway() {
        val sim = Sim(Player.start(src, listOf(hold(30, perSide = true)), t0))
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(70_000)
        assertEquals(listOf(30_000L), sim.sounds("side_switch"))
        assertEquals("go at the start and after the 5 s switch", listOf(0L, 35_000L), sim.sounds("go"))
        assertEquals(listOf(15_000L, 50_000L), sim.sounds("halfway"))
        assertEquals(listOf(27_000L, 28_000L, 29_000L, 32_000L, 33_000L, 34_000L, 62_000L, 63_000L, 64_000L), sim.sounds("tick"))
        assertEquals(listOf(65_000L), sim.sounds("finish"))
        val switch = sim.haptics().single { it.atMs == t0 + 30_000 }
        assertEquals("SIDE_SWITCH", switch.detail)
    }

    @Test fun logSideOneEarlySwitchesAtOnce() {
        val sim = Sim(Player.start(src, listOf(hold(30, perSide = true)), t0))
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(12_000)
        sim.act { s, n -> Player.logSet(s, n) }
        sim.runTo(20_000)
        assertEquals(listOf(12_000L), sim.sounds("side_switch"))
        assertEquals(listOf(0L, 17_000L), sim.sounds("go"))
    }

    @Test fun intervalBlocksStartAndEndOnTheBeat() {
        val e = PlayerEntry(1, "jumping_jack", WorkKind.INTERVAL, 3, holdSec = 20, restSec = 10)
        val sim = Sim(Player.start(src, listOf(e), t0))
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(95_000)
        // work 0-20, rest 20-30, work 30-50, rest 50-60, work 60-80, done.
        assertEquals(listOf(0L, 30_000L, 60_000L), sim.sounds("go"))
        assertEquals(listOf(20_000L, 50_000L), sim.sounds("set_done"))
        assertEquals(listOf(80_000L), sim.sounds("finish"))
        assertEquals(15, sim.sounds("tick").size)
        assertEquals("no halfway bell on interval blocks", 0, sim.sounds("halfway").size)
    }

    // ------------------------------------------------------------ background and foreground

    @Test fun backInTheMiddleOfACountdownPlaysOnlyWhatIsLeftOnTime() {
        val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, restSec = 20)
        val sink = FakeSink()
        val trace = ArrayList<CueTrace>()
        val scheduler = CueScheduler(sink, FocusPolicy(FakePort())).also { it.onTrace = { t -> trace += t } }
        val cues = PlayerCues(scheduler)
        var s = Player.logSet(Player.start(src, listOf(e), t0), t0)
        cues.update(s, t0, VoiceDetail.STANDARD)
        for (t in t0..t0 + 17_500 step 10) scheduler.tick(t)
        scheduler.stop(t0 + 17_500) // to the background
        val back = t0 + 18_600
        s = Player.tick(s, back)
        cues.update(s, back, VoiceDetail.STANDARD)
        for (t in back..t0 + 22_000 step 10) {
            scheduler.tick(t)
            val n = Player.tick(s, t)
            if (n != s) { s = n; cues.update(s, t, VoiceDetail.STANDARD) }
        }
        assertEquals("the 18 s tick passed while away; 19 s on time", listOf(17_000L, 19_000L), trace.filter { it.detail == "tick" && it.what == "sound" }.map { it.atMs - t0 })
        assertEquals(listOf(20_000L), trace.filter { it.detail == "rest_end" && it.what == "sound" }.map { it.atMs - t0 })
    }

    // ------------------------------------------------------------ settings mid-session

    @Test fun soundsOffMidCountdownMutesTheRestButKeepsHaptics() {
        val sim = Sim(Player.start(src, listOf(hold(30)), t0))
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(27_500)
        sim.scheduler.outputs = CueOutputs(sounds = false)
        sim.runTo(31_000)
        assertEquals(listOf(27_000L), sim.sounds("tick"))
        assertTrue(sim.sounds("finish").isEmpty())
        assertEquals("ticks at 27, 28, 29 + finish confirm", 3, sim.haptics().count { it.detail == "TICK" })
        assertEquals("CONFIRM", sim.haptics().last().detail)
    }

    @Test fun minimalMidHoldDropsTheHalfwayBellAndGuidedAddsBreathFromNowOn() {
        val sim = Sim(Player.start(src, listOf(hold(60)), t0))
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(5_000)
        sim.detail = VoiceDetail.MINIMAL
        sim.act { s, _ -> s }
        sim.runTo(40_000)
        assertTrue(sim.sounds("halfway").isEmpty())
        sim.detail = VoiceDetail.GUIDED
        sim.act { s, _ -> s }
        sim.runTo(65_000)
        val inh = sim.sounds("inhale")
        assertTrue("breath only after Guided was chosen: $inh", inh.isNotEmpty() && inh.all { it >= 40_000 })
    }

    @Test fun voiceOffMidSessionCutsNothingPlannedAndSpeaksNothingMore() {
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(FakePort()), estimate = { 300 })
        assertTrue(s.say("One", CueLevel.P1, 0))
        s.outputs = CueOutputs(voice = false)
        assertFalse(s.say("Two", CueLevel.P1, 1_000))
        assertFalse(s.say("Chest up", CueLevel.P2, 2_000))
        assertEquals(listOf("One"), sink.spoken)
    }

    // ------------------------------------------------------------ calls and focus

    @Test fun aCallDuringTheCountdownSilencesItAndCuesComeBackAfter() {
        val port = FakePort()
        val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 3, restSec = 20)
        val sim = Sim(Player.start(src, listOf(e), t0), port = port)
        sim.act { s, n -> Player.logSet(s, n) }
        sim.runTo(17_500)
        port.inCall = true
        sim.runTo(25_000)
        port.inCall = false
        sim.act { s, n -> Player.logSet(s, n) }
        sim.runTo(50_000)
        assertEquals("tick at 17 s before the call, then the second rest's 3-2-1", listOf(17_000L, 42_000L, 43_000L, 44_000L), sim.sounds("tick"))
        assertEquals(listOf(45_000L), sim.sounds("rest_end"))
        assertEquals("haptics carry the silenced cues (18, 19 s ticks and the rest end)", 3, sim.haptics().count { it.atMs in t0 + 18_000..t0 + 21_000 })
        assertFalse(port.held)
    }

    @Ignore("BUG: after a transient focus loss (a call) the policy forgets its request is still on the system's focus stack and never abandons it, so music can stay ducked after the call")
    @Test fun aTransientFocusLossStillEndsWithTheRequestAbandoned() {
        val port = FakePort()
        val f = FocusPolicy(port)
        assertTrue(f.allow(AudioUse.BURST, 0, 1_000))
        // A call takes the focus for a while (AUDIOFOCUS_LOSS_TRANSIENT): Android keeps our request on its stack.
        f.lost()
        // The screen goes away later: the request must be abandoned, or the system hands focus back to us
        // after the call and the music app stays ducked or paused.
        f.release()
        assertFalse("request still on the stack", port.held)
    }

    @Test fun refusedFocusForAP1LineGivesNoToneEitherButTheNextLineAsksAgain() {
        val port = FakePort(grant = false)
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(port), estimate = { 300 })
        assertFalse(s.say("Go", CueLevel.P1, 0, fallback = CueSound.GO))
        assertTrue(sink.sounds.isEmpty())
        port.grant = true
        assertTrue(s.say("Go", CueLevel.P1, 1_000, fallback = CueSound.GO))
        assertEquals(2, port.requests)
    }

    // ------------------------------------------------------------ rapid reps

    @Test fun manyRapidRepsNeverBuildABacklog() {
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(FakePort()))
        var t = 0L
        val started = System.nanoTime()
        for (rep in 1..500) {
            assertTrue("rep $rep", s.say(rep.toString(), CueLevel.P1, t))
            // A fault between reps never cuts a count.
            assertFalse(s.say("Chest up", CueLevel.P2, t + 50))
            s.tick(t + 100)
            t += 250
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals((1..500).map { it.toString() }, sink.spoken)
        assertEquals("each count flushes the one before; nothing is queued", 500, sink.spoken.size)
        assertTrue("500 reps took $ms ms", ms < 2_000)
        // After the last count's line, the next line may speak.
        assertTrue(s.say("Set done", CueLevel.P1, t + 2_000))
    }

    @Test fun repsWhileACountdownBurstRunsAreDroppedNotQueued() {
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(FakePort()), estimate = { 200 })
        s.replan(listOf(PlannedCue("t", 5_000, sound = CueSound.TICK, focus = CueFocus.BURST, burstStartMs = 5_000, burstEndMs = 8_000)), 0)
        for (k in 0 until 10) s.say("$k", CueLevel.P1, 5_100L + k * 200)
        for (tt in 0L..9_000L step 10) s.tick(tt)
        assertTrue(sink.spoken.isEmpty())
        assertTrue("after the burst, counts speak at once", s.say("10", CueLevel.P1, 8_100))
        assertEquals(listOf("10"), sink.spoken)
    }

    // ------------------------------------------------------------ an hour of virtual time

    @Test fun anHourLongWorkoutHasNoDriftAndNoDuplicates() {
        val entries = (1..12).map { PlayerEntry(it, "move$it", WorkKind.STRENGTH, 3, restSec = 60) }
        val sim = Sim(Player.start(src, entries, t0), jitter = true)
        var t = 0L
        val restEnds = ArrayList<Long>()
        repeat(36) { set ->
            t += 30_000 // a 30 s set
            sim.runTo(t)
            sim.act { s, n -> Player.logSet(s, n) }
            if (set < 35) restEnds += t + 60_000
            t += 60_000
            sim.runTo(t + 50)
        }
        assertTrue("about an hour: ${t / 60_000} min", t >= 54 * 60_000)
        val ticks = sim.sounds("tick")
        val expectedTicks = restEnds.flatMap { e -> listOf(e - 3_000, e - 2_000, e - 1_000) }
        assertEquals(expectedTicks.size, ticks.size)
        // Each tick fires on the first frame at or after its time (frames are 7-23 ms apart).
        for ((want, got) in expectedTicks.zip(ticks)) assertTrue("tick $want played at $got", got - want in 0..23)
        for ((want, got) in restEnds.zip(sim.sounds("rest_end"))) assertTrue("rest end $want at $got", got - want in 0..23)
        assertEquals(35, sim.sounds("set_done").size)
        assertEquals(1, sim.sounds("finish").size)
        assertTrue("no skipped cues", sim.trace.none { it.what == "skip" })
    }

    // ------------------------------------------------------------ Hindi and English

    @Test fun hindiAndEnglishLinesGetSensibleEstimates() {
        val en = SpeechEstimate.ms("Now the other side")
        val hi = SpeechEstimate.ms("अब दूसरी तरफ़ से करें।")
        assertTrue("en $en", en in 1_000..2_500)
        assertTrue("hi $hi", hi in 1_000..3_500)
        // Digits in either script are spoken: "३" takes time like "3".
        assertTrue(SpeechEstimate.ms("३") > SpeechEstimate.LATENCY_MS)
        assertTrue(SpeechEstimate.ms("3") > SpeechEstimate.LATENCY_MS)
        // A slower rate (guided yoga, Hindi 0.9) is longer, a faster one shorter.
        assertTrue(SpeechEstimate.ms("अब दूसरी तरफ़", 0.9f) > SpeechEstimate.ms("अब दूसरी तरफ़", 1.05f))
        // Out-of-range rates are clamped, not divided by zero.
        assertTrue(SpeechEstimate.ms("Go", 0f) < 10_000)
    }

    @Test fun aLongHindiLineIsHeldBackFromTheCountdownWhereAShortEnglishOneFits() {
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(FakePort()))
        s.replan(listOf(PlannedCue("t", 10_000, sound = CueSound.TICK, focus = CueFocus.BURST, burstStartMs = 10_000, burstEndMs = 13_000)), 0)
        val hi = "बहुत बढ़िया। आज का अभ्यास पूरा हुआ।"
        val at = 10_000 - SpeechEstimate.ms("Go") - CueScheduler.GAP_MS - 10
        assertTrue(s.say("Go", CueLevel.P1, at))
        assertFalse(s.say(hi, CueLevel.P1, at + 1))
    }
}
