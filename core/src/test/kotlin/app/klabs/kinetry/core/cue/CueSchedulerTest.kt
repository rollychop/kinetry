package app.klabs.kinetry.core.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cue scheduler's priority and conflict table (critique R12), on a fake clock. */
class CueSchedulerTest {
    private val sink = FakeSink()
    private val port = FakePort()
    private val trace = ArrayList<CueTrace>()

    /** Lines last 100 ms per character, so lengths are easy to reason about. */
    private val s = CueScheduler(sink, FocusPolicy(port), estimate = { it.length * 100L }).also { it.onTrace = { t -> trace += t } }

    private fun tick(at: Long) = PlannedCue("tick$at", at, sound = CueSound.TICK, haptic = CueHaptic.TICK, focus = CueFocus.BURST, burstStartMs = 7_000, burstEndMs = 10_260)

    private val countdown = listOf(
        tick(7_000), tick(8_000), tick(9_000),
        PlannedCue("go", 10_000, sound = CueSound.GO, haptic = CueHaptic.CONFIRM, focus = CueFocus.BURST, burstStartMs = 7_000, burstEndMs = 10_260),
    )

    private fun run(from: Long, to: Long, step: Long = 10) {
        var t = from
        while (t <= to) { s.tick(t); t += step }
    }

    @Test fun p0CuesPlayOnTime() {
        s.replan(countdown, 0)
        run(0, 11_000)
        assertEquals(listOf("tick", "tick", "tick", "go"), sink.sounds)
        assertEquals(listOf(7_000L, 8_000L, 9_000L, 10_000L), trace.filter { it.what == "sound" }.map { it.atMs })
        assertEquals(listOf("TICK", "TICK", "TICK", "CONFIRM"), sink.haptics)
    }

    @Test fun aLateP0CueIsSkippedNotPlayedLate() {
        s.replan(countdown, 0)
        s.tick(7_400)
        assertTrue(sink.sounds.isEmpty())
        s.tick(8_000)
        assertEquals(listOf("tick"), sink.sounds)
    }

    @Test fun aStructuralLineThatDoesNotFitBecomesItsTone() {
        s.replan(countdown, 0)
        // 14 chars = 1.4 s; it would end at 6.0 s + 1.4 + gap > 7.0 s.
        s.replan(countdown + PlannedCue("sides", 6_000, CueLevel.P1, text = "Switch sides.", fallback = CueSound.SIDE_SWITCH), 0)
        run(0, 6_000)
        assertTrue(sink.spoken.isEmpty())
        assertEquals(listOf("side_switch"), sink.sounds)
    }

    @Test fun infoAndLowLinesThatDoNotFitAreDropped() {
        s.replan(countdown + listOf(
            PlannedCue("left", 6_000, CueLevel.P2, text = "10 seconds left", fallback = CueSound.TICK),
            PlannedCue("half", 6_100, CueLevel.P3, text = "Halfway"),
        ), 0)
        run(0, 6_500)
        assertTrue(sink.spoken.isEmpty())
        assertTrue(sink.sounds.isEmpty())
    }

    @Test fun aLineThatFitsIsSpoken() {
        s.replan(countdown + PlannedCue("half", 2_000, CueLevel.P3, text = "Halfway"), 0)
        run(0, 2_000)
        assertEquals(listOf("Halfway"), sink.spoken)
    }

    @Test fun nothingIsSpokenDuringTheFinalThreeSeconds() {
        s.replan(countdown, 0)
        // "Go" (200 ms + 300 ms gap) would fit between two ticks, but it's inside the countdown burst.
        assertFalse(s.say("Go", CueLevel.P1, 8_100))
        assertTrue(sink.spoken.isEmpty())
        assertEquals("countdown", trace.last { it.what == "drop" }.detail.substringAfter("(").removeSuffix(")"))
    }

    @Test fun aFaultCutsLowAndInfoLinesButNeverAStructuralOne() {
        assertTrue(s.say("Looks good", CueLevel.P3, 0))
        assertTrue("a fault cuts a P3 line", s.say("Chest up", CueLevel.P2, 200))
        assertTrue(s.say("Five", CueLevel.P1, 2_000))
        assertFalse("a fault never cuts a rep count", s.say("Chest up", CueLevel.P2, 2_100))
        assertFalse("nor does info", s.say("Looks good", CueLevel.P3, 2_200))
        assertTrue("a rep count cuts a rep count", s.say("Six", CueLevel.P1, 2_300))
        assertTrue("after the line ends anything may speak", s.say("Looks good", CueLevel.P3, 5_000))
        assertEquals(listOf("Looks good", "Chest up", "Five", "Six", "Looks good"), sink.spoken)
    }

    @Test fun pauseFlushesAndNoStaleLineIsSaidAfterResume() {
        s.replan(listOf(PlannedCue("left", 5_000, CueLevel.P2, text = "10 seconds left")), 0)
        assertTrue(s.say("Hold it", CueLevel.P1, 1_000))
        // Pause: the plan empties and speech is cut off.
        s.replan(emptyList(), 1_200, flush = true)
        assertEquals(1, sink.stops)
        run(1_200, 9_000)
        // Resume at 9 s: the old line's time is long gone; a re-plan with its old time drops it as late.
        s.replan(listOf(PlannedCue("left", 5_000, CueLevel.P2, text = "10 seconds left")), 9_000, flush = true)
        run(9_000, 9_500)
        assertEquals(listOf("Hold it"), sink.spoken)
    }

    @Test fun replanningNeverPlaysACueTwice() {
        s.replan(countdown, 0)
        run(0, 8_500)
        s.replan(countdown, 8_500)
        run(8_500, 11_000)
        assertEquals(4, sink.sounds.size)
    }

    @Test fun theStateChangeAfterAPlannedCueIsSilent() {
        s.replan(countdown, 0)
        run(0, 10_050)
        assertFalse(s.event(countdown.last(), 10_100))
        assertEquals(1, sink.sounds.count { it == "go" })
        // A change nobody planned (a skipped rest) plays at once.
        assertTrue(s.event(PlannedCue("skip", 0, sound = CueSound.REST_END, focus = CueFocus.BURST), 12_000))
        assertEquals("rest_end", sink.sounds.last())
    }

    @Test fun duringACallHapticsStillFireButNothingIsHeard() {
        port.inCall = true
        s.replan(countdown, 0)
        run(0, 11_000)
        assertTrue(sink.sounds.isEmpty())
        assertEquals(4, sink.haptics.size)
        assertFalse(s.say("Chest up", CueLevel.P2, 12_000))
        assertTrue(sink.spoken.isEmpty())
    }

    @Test fun soundsOffKeepsHaptics() {
        s.outputs = CueOutputs(sounds = false)
        s.replan(countdown, 0)
        run(0, 11_000)
        assertTrue(sink.sounds.isEmpty())
        assertEquals(4, sink.haptics.size)
    }

    @Test fun voiceOffTurnsStructuralLinesIntoTones() {
        s.outputs = CueOutputs(voice = false)
        assertFalse(s.say("3", CueLevel.P1, 0, fallback = CueSound.TICK))
        assertFalse(s.say("Chest up", CueLevel.P2, 500, fallback = CueSound.TICK))
        assertEquals(listOf("tick"), sink.sounds)
        assertTrue(sink.spoken.isEmpty())
    }

    @Test fun aVoiceNotReadyYetIsTheSameAsNoVoice() {
        sink.ready = false
        assertFalse(s.say("Go", CueLevel.P1, 0, fallback = CueSound.GO))
        assertEquals(listOf("go"), sink.sounds)
    }

    @Test fun speechTakesFocusAndTheBurstKeepsIt() {
        s.replan(countdown, 0)
        assertTrue(s.say("Ready", CueLevel.P1, 5_000))
        run(5_000, 11_000)
        assertEquals("one request: the line, then the burst while it was still held", 1, port.requests)
        run(11_000, 14_000)
        assertFalse(port.held)
    }

    @Test fun stopClearsEverything() {
        s.replan(countdown, 0)
        s.say("Ready", CueLevel.P1, 100)
        s.stop(200)
        run(200, 11_000)
        assertTrue(sink.sounds.isEmpty())
        assertEquals(null, s.nextDueAt())
        assertFalse(port.held)
    }

    @Test fun estimatesGrowWithTheLineAndDevanagariIsSlower() {
        val en = SpeechEstimate.ms("Switch sides")
        val hi = SpeechEstimate.ms("अब दूसरी तरफ़")
        assertTrue(en in 800..1_400)
        assertTrue(SpeechEstimate.ms("Switch sides", rate = 0.5f) > en)
        assertTrue(hi > SpeechEstimate.LATENCY_MS)
    }

    @Test fun speechStartReAnchorsTheLineSoAFaultStillCannotCutACount() {
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(FakePort()), estimate = { 1_000 })
        assertTrue(s.say("Twelve, nice", CueLevel.P1, 0))
        // A slow engine starts the line 900 ms late; by the first estimate it would be over at 1 s.
        s.speechStarted(900)
        assertFalse("still speaking the count", s.say("Chest up", CueLevel.P2, 1_200))
        s.speechEnded()
        assertTrue(s.say("Chest up", CueLevel.P2, 1_300))
    }

    @Test fun aBlankLineIsNotSpokenAndBlocksNothing() {
        val sink = FakeSink()
        val s = CueScheduler(sink, FocusPolicy(FakePort()), estimate = { 1_000 })
        assertFalse(s.say("  ", CueLevel.P1, 0, fallback = CueSound.TICK))
        assertTrue(sink.events.isEmpty())
        assertTrue(s.say("Chest up", CueLevel.P3, 10))
    }
}
