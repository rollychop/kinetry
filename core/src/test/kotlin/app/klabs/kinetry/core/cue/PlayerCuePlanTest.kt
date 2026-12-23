package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.WorkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The player's cues end to end: the state machine, the plan and the scheduler on one fake clock, as the
 * app runs them (the scheduler checked every 10 ms, the player ticked every 100 ms). Three sessions are
 * kept as golden timelines in `cue-golden/`; set KINETRY_UPDATE_GOLDEN=1 to rewrite them.
 */
class PlayerCuePlanTest {
    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Test")

    private class Sim(var state: PlayerState, val t0: Long, val detail: VoiceDetail) {
        val sink = FakeSink()
        val port = FakePort()
        val lines = ArrayList<String>()
        val scheduler = CueScheduler(sink, FocusPolicy(port)).also {
            it.onTrace = { t -> lines += "${t.atMs - t0} ${t.what} ${t.detail}".trimEnd() }
        }
        var now = t0

        // Focus is in the timeline too, so "ducks once per burst, no pumping" is locked by the golden files.
        init { port.onEvent = { e -> lines += "${now - t0} $e" } }
        private val cues = PlayerCues(scheduler)

        init { cues.update(state, now, detail) }

        fun act(f: (PlayerState, Long) -> PlayerState) {
            state = f(state, now)
            cues.update(state, now, detail)
        }

        fun runTo(sec: Double) {
            val end = t0 + (sec * 1000).toLong()
            while (now < end) {
                now += 10
                scheduler.tick(now)
                if ((now - t0) % 100 == 0L) {
                    val old = state
                    state = Player.tick(state, now)
                    if (state != old) cues.update(state, now, detail)
                }
            }
        }

        fun at(sec: Double) { runTo(sec) }
    }

    private fun golden(name: String, sim: Sim) {
        val actual = sim.lines.joinToString("\n", postfix = "\n")
        val dir = File(System.getProperty("kinetry.cueGolden") ?: "src/test/resources/cue-golden")
        val file = File(dir, "$name.txt")
        if (System.getenv("KINETRY_UPDATE_GOLDEN") == "1") {
            dir.mkdirs()
            file.writeText(actual)
        }
        assertTrue("missing golden ${file.path}", file.exists())
        assertEquals("golden timeline $name", file.readText(), actual)
    }

    @Test fun strengthRestTimeline() {
        val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, repsMin = 5, repsMax = 8, restSec = 20, weighted = true, startWeightKg = 60.0)
        val sim = Sim(Player.start(src, listOf(e), t0), t0, VoiceDetail.STANDARD)
        sim.at(1.0); sim.act { s, n -> Player.logSet(s, n) }
        sim.runTo(25.0); sim.act { s, n -> Player.logSet(s, n) }
        sim.runTo(27.0)
        golden("strength-rest", sim)
        // The countdown and the rest end are exactly on time (the rest ends at 21 s).
        assertTrue(sim.lines.containsAll(listOf("18000 sound tick", "19000 sound tick", "20000 sound tick", "21000 sound rest_end")))
        assertEquals(listOf("set_done", "tick", "tick", "tick", "rest_end", "finish"), sim.sink.sounds)
    }

    @Test fun thirtySecondHoldTimeline() {
        val e = PlayerEntry(1, "plank", WorkKind.HOLD, 2, holdSec = 30, restSec = 10)
        val sim = Sim(Player.start(src, listOf(e), t0), t0, VoiceDetail.STANDARD)
        sim.at(1.0); sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(45.0)
        golden("hold-30s", sim)
        assertTrue(sim.lines.containsAll(listOf("1000 sound go", "16000 sound halfway", "31000 sound set_done", "41000 sound rest_end")))
        assertEquals("no breath tones in Standard", 0, sim.sink.sounds.count { it == "inhale" || it == "exhale" })
    }

    @Test fun sixtySecondUnilateralHoldTimeline() {
        val e = PlayerEntry(1, "side_plank", WorkKind.HOLD, 1, holdSec = 60, perSide = true, restSec = 0)
        val sim = Sim(Player.start(src, listOf(e), t0), t0, VoiceDetail.GUIDED)
        sim.at(1.0); sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(130.0)
        golden("hold-60s-unilateral", sim)
        assertTrue(sim.lines.containsAll(listOf("61000 sound side_switch", "66000 sound go", "126000 sound finish")))
        assertTrue(sim.sink.sounds.count { it == "inhale" } >= 8)
        // Each side's first breath tone is an inhale (the cycle starts once go has cleared), not an exhale.
        val breaths = sim.lines.filter { it.endsWith("sound inhale") || it.endsWith("sound exhale") }
        assertTrue(breaths.first().endsWith("inhale"))
        assertTrue(breaths.first { it.substringBefore(' ').toLong() > 66_000 }.endsWith("inhale"))
        assertEquals("${1_000 + PlayerCuePlan.BREATH_START_MS} sound inhale", breaths.first())
        // Music ducks once per burst, never for a breath tone: a 60 s side with tones asks for focus only
        // for its countdown burst (and the go before it).
        assertTrue("focus requests ${sim.port.requests}", sim.port.requests <= 4)
    }

    @Test fun breathTonesKeepClearOfEveryOtherCue() {
        val e = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val s = Player.startTimer(Player.start(src, listOf(e), t0), t0)
        val plan = PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED)
        val breath = plan.filter { it.sound == CueSound.INHALE || it.sound == CueSound.EXHALE }
        val others = plan - breath.toSet()
        for (b in breath) for (o in others) {
            assertTrue("${b.id} vs ${o.id}", b.atMs >= o.endMs + PlayerCuePlan.BREATH_CLEAR_MS || b.atMs + PlayerCuePlan.BREATH_CLEAR_MS <= o.atMs)
        }
        // On the hold's own clock: inhales at BREATH_START_MS, then every 10 s; exhales 4 s after each.
        val start = PlayerCuePlan.BREATH_START_MS
        assertEquals(CueSound.INHALE, breath.first().sound)
        assertEquals(t0 + start, breath.first().atMs)
        assertTrue(breath.any { it.sound == CueSound.INHALE && it.atMs == t0 + start + 10_000 })
        assertTrue(breath.any { it.sound == CueSound.EXHALE && it.atMs == t0 + start + 14_000 })
        assertTrue(breath.none { it.atMs + it.sound!!.durationMs > t0 + 57_000 })
    }

    @Test fun theBreathGuidesDotFollowsTheSameClockAsTheTones() {
        val start = PlayerCuePlan.BREATH_START_MS
        assertEquals(0L, PlayerCuePlan.breathPhaseMs(0))
        assertEquals(0L, PlayerCuePlan.breathPhaseMs(start))
        assertEquals(PlayerCuePlan.INHALE_MS, PlayerCuePlan.breathPhaseMs(start + PlayerCuePlan.INHALE_MS))
        assertEquals(0L, PlayerCuePlan.breathPhaseMs(start + PlayerCuePlan.BREATH_CYCLE_MS))
    }

    @Test fun aNewWorkoutIsNotAChangeFromTheLastOne() {
        // The last workout ended on a paused rest (no due time, so the stale guard can't help).
        val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, restSec = 60)
        val sink = FakeSink()
        val cues = PlayerCues(CueScheduler(sink, FocusPolicy(FakePort())))
        var old = Player.logSet(Player.start(src, listOf(e), t0), t0)
        old = Player.pauseRest(old, t0 + 5_000)
        cues.update(old, t0 + 5_000, VoiceDetail.STANDARD)
        // A new workout opens: Ready, and nothing should ring or buzz.
        val fresh = Player.start(src, listOf(e), t0 + 600_000)
        cues.update(fresh, t0 + 600_000, VoiceDetail.STANDARD)
        assertTrue("no sound or CONFIRM for the new workout: ${sink.events}", sink.events.isEmpty())
        // reset() does the same when the player closes.
        cues.reset()
        cues.update(Player.resumeRest(old, t0 + 700_000), t0 + 700_000, VoiceDetail.STANDARD)
        assertTrue(sink.events.isEmpty())
    }

    @Test fun minimalHasNoHalfwayBellAndShortHoldsHaveNone() {
        val long = PlayerEntry(1, "plank", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val short = PlayerEntry(1, "plank", WorkKind.HOLD, 1, holdSec = 20, restSec = 0)
        fun halfway(e: PlayerEntry, d: VoiceDetail) =
            PlayerCuePlan.plan(Player.startTimer(Player.start(src, listOf(e), t0), t0), t0, d).count { it.sound == CueSound.HALFWAY }
        assertEquals(0, halfway(long, VoiceDetail.MINIMAL))
        assertEquals(1, halfway(long, VoiceDetail.STANDARD))
        assertEquals(0, halfway(short, VoiceDetail.STANDARD))
    }

    @Test fun pausedTimersPlanNothingAndResumeReplansFromTheClock() {
        val e = PlayerEntry(1, "plank", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        var s = Player.startTimer(Player.start(src, listOf(e), t0), t0)
        s = Player.pauseTimer(s, t0 + 10_000)
        assertTrue(PlayerCuePlan.plan(s, t0 + 10_000, VoiceDetail.STANDARD).isEmpty())
        s = Player.startTimer(s, t0 + 50_000)
        val plan = PlayerCuePlan.plan(s, t0 + 50_000, VoiceDetail.STANDARD)
        // 20 s were left at the pause: the countdown is now at 67, 68, 69 s and the finish at 70 s.
        assertEquals(listOf(67_000L, 68_000L, 69_000L, 70_000L), plan.filter { it.level == CueLevel.P0 && it.sound != CueSound.HALFWAY }.map { it.atMs - t0 })
        assertEquals(CueSound.FINISH, plan.last().sound)
    }

    @Test fun plusFifteenMovesTheCountdown() {
        val e = PlayerEntry(1, "plank", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        var s = Player.startTimer(Player.start(src, listOf(e), t0), t0)
        s = Player.extendTimer(s, 15, t0 + 5_000)
        val ticks = PlayerCuePlan.plan(s, t0 + 5_000, VoiceDetail.STANDARD).filter { it.sound == CueSound.TICK }
        assertEquals(listOf(42_000L, 43_000L, 44_000L), ticks.map { it.atMs - t0 })
    }

    @Test fun pausedRestPlansNothingAndSkippingItPlaysTheRestEndAtOnce() {
        val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, restSec = 60)
        var s = Player.logSet(Player.start(src, listOf(e), t0), t0)
        assertTrue(s.phase is Phase.Resting)
        assertTrue(PlayerCuePlan.plan(Player.pauseRest(s, t0 + 1_000), t0 + 1_000, VoiceDetail.STANDARD).isEmpty())
        val skipped = Player.skipRest(s, t0 + 5_000)
        assertEquals(CueSound.REST_END, PlayerCuePlan.transition(s, skipped)?.sound)
        // The same change by the clock has the same id, so it can't sound twice.
        assertEquals(PlayerCuePlan.transition(s, skipped)?.id, PlayerCuePlan.transition(s, Player.tick(s, t0 + 60_000))?.id)
    }

    @Test fun aRestThatRanOutInTheBackgroundIsNotSoundedOnReturn() {
        val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, restSec = 60)
        val sink = FakeSink()
        val scheduler = CueScheduler(sink, FocusPolicy(FakePort()))
        val cues = PlayerCues(scheduler)
        var s = Player.logSet(Player.start(src, listOf(e), t0), t0)
        cues.update(s, t0, VoiceDetail.STANDARD)
        scheduler.stop(t0 + 1_000)
        // Back after 5 minutes: the rest ended long ago.
        s = Player.tick(s, t0 + 300_000)
        cues.update(s, t0 + 300_000, VoiceDetail.STANDARD)
        assertTrue(sink.sounds.isEmpty())
        // A set logged now still sounds.
        s = Player.logSet(s, t0 + 301_000)
        cues.update(s, t0 + 301_000, VoiceDetail.STANDARD)
        assertEquals(listOf("finish"), sink.sounds)
    }

    @Test fun skippingAMoveAndUndoingADeleteAreSilent() {
        val a = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, restSec = 60)
        val b = PlayerEntry(2, "plank", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        val s = Player.start(src, listOf(a, b), t0)
        assertEquals(null, PlayerCuePlan.transition(s, Player.skipExercise(s, t0)))
        val logged = Player.logSet(s, t0)
        val set = logged.sets.single()
        val deleted = Player.deleteSet(logged, set.id)
        assertEquals(null, PlayerCuePlan.transition(deleted, Player.restoreSet(deleted, set)))
        // Finishing early (nothing logged by it) is silent too.
        assertEquals(null, PlayerCuePlan.transition(s, Player.finish(s, t0)))
    }
}
