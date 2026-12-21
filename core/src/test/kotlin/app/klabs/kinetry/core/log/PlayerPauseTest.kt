package app.klabs.kinetry.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rest pause/resume and +15 s on a running block (design B9.9). */
class PlayerPauseTest {
    private val t0 = 1_766_000_000_000L
    private fun sec(n: Int) = t0 + n * 1000L
    private val src = PlayerSource("Test", null, null)

    private fun strength() = PlayerEntry(
        1, "back_squat", WorkKind.STRENGTH, 3, repsMin = 5, repsMax = 8, restSec = 90,
        weighted = true, startWeightKg = 60.0, startReps = 5,
    )

    private fun interval(sets: Int = 2) = PlayerEntry(1, "jumping_jack", WorkKind.INTERVAL, sets, holdSec = 30, restSec = 30)

    @Test fun pausedRestKeepsItsTimeAndResumesFromIt() {
        var s = Player.start(src, listOf(strength()), t0)
        s = Player.logSet(s, t0)
        s = Player.pauseRest(s, sec(30))
        assertEquals(60_000L, Player.restRemaining(s, sec(30)))
        s = Player.tick(s, sec(1000))
        assertTrue(s.phase is Phase.Resting)
        assertEquals(60_000L, Player.restRemaining(s, sec(1000)))
        s = Player.adjustRest(s, 15, sec(1000))
        assertEquals(75_000L, Player.restRemaining(s, sec(1000)))
        s = Player.resumeRest(s, sec(1000))
        assertEquals(75_000L, Player.restRemaining(s, sec(1000)))
        val p = s.phase as Phase.Resting
        assertEquals(105_000L, p.endsAt - p.startedAt)
        s = Player.tick(s, sec(1075))
        assertEquals(Phase.Ready, s.phase)
    }

    @Test fun pauseWhilePausedAndResumeWhileRunningChangeNothing() {
        var s = Player.start(src, listOf(strength()), t0)
        s = Player.logSet(s, t0)
        assertEquals(s, Player.resumeRest(s, sec(5)))
        val paused = Player.pauseRest(s, sec(5))
        assertEquals(paused, Player.pauseRest(paused, sec(9)))
    }

    @Test fun extendingABlockRunsItLongerAndLogsTheLongerTime() {
        var s = Player.start(src, listOf(interval()), t0)
        s = Player.startTimer(s, t0)
        s = Player.extendTimer(s, 15, sec(10))
        assertEquals(45_000L, Player.timerTarget(s))
        s = Player.tick(s, sec(40))
        assertTrue(s.sets.isEmpty())
        s = Player.tick(s, sec(45))
        assertEquals(45, s.sets.single().durationSec)
        // The next block starts at its own 30 s.
        s = Player.tick(s, sec(75))
        assertEquals(30_000L, Player.timerTarget(s))
    }

    @Test fun pausedStateSurvivesJson() {
        var s = Player.start(src, listOf(strength()), t0)
        s = Player.logSet(s, t0)
        s = Player.pauseRest(s, sec(10))
        assertEquals(s, Player.fromJson(s.toJson()))
    }
}
