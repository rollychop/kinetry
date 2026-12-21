package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.coach.RepTrace
import app.klabs.kinetry.core.geom.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import app.klabs.kinetry.core.coach.SessionSummary as CoachSummary

class CameraLogTest {
    private val t0 = 1_766_000_000_000L

    private fun summary(
        reps: Int = 0, noReps: Int = 0, hold: Double = 0.0, bySide: Map<Side, Double> = emptyMap(),
        traces: List<RepTrace> = emptyList(), cue: Cue? = null, total: Double = 40.0,
    ) = CoachSummary(
        coachId = "x", reps = reps, noReps = noReps, noRepsByReason = emptyMap(), repsBySide = emptyMap(),
        traces = traces, mostFrequentCue = cue, holdSeconds = hold, totalSeconds = total, holdSecondsBySide = bySide,
    )

    @Test fun repsSummaryKeepsCountsCueAndTrace() {
        val traces = listOf(
            RepTrace(1, true, null, 0, 1500, 92.04, 171.26),
            RepTrace(2, false, NoRepReason.DEPTH, 2000, 3500, 121.55, 170.0, Side.LEFT),
        )
        val set = CameraLog.fromSummary(summary(reps = 1, noReps = 1, traces = traces, cue = CueKey.GO_LOWER.cue), isHold = false)
        assertEquals(1, set.reps)
        assertEquals(1, set.flaggedReps)
        assertNull(set.holdSec)
        assertEquals(40, set.activeSec)
        assertEquals("cue.go_lower", set.topCue)
        val back = CameraLog.parseTrace(set.angleTraceJson)
        assertEquals(2, back.size)
        assertEquals(AngleTracePoint(1, true, null, 92.0, 171.3), back[0])
        assertEquals(AngleTracePoint(2, false, "DEPTH", 121.6, 170.0, "LEFT"), back[1])
    }

    @Test fun holdLogsTheShorterSideWhenBothWereDone() {
        val both = CameraLog.fromSummary(summary(hold = 52.0, bySide = mapOf(Side.LEFT to 24.6, Side.RIGHT to 27.4)), isHold = true)
        assertEquals(24, both.holdSec)
        val one = CameraLog.fromSummary(summary(hold = 31.9, bySide = mapOf(Side.RIGHT to 31.9)), isHold = true)
        assertEquals(31, one.holdSec)
        val plank = CameraLog.fromSummary(summary(hold = 45.2), isHold = true)
        assertEquals(45, plank.holdSec)
    }

    @Test fun nothingDoneIsNotWork() {
        assertFalse(CameraLog.hasWork(CameraLog.fromSummary(summary(), isHold = false)))
        assertFalse(CameraLog.hasWork(CameraLog.fromSummary(summary(hold = 0.4), isHold = true)))
        assertTrue(CameraLog.hasWork(CameraSet(reps = 0, flaggedReps = 2)))
    }

    @Test fun badTraceReadsAsEmpty() {
        assertEquals(emptyList<AngleTracePoint>(), CameraLog.parseTrace("not json"))
        assertEquals(emptyList<AngleTracePoint>(), CameraLog.parseTrace(null))
    }

    @Test fun standaloneSessionIsOneCameraSet() {
        val set = CameraSet(reps = 8, flaggedReps = 2, topCue = "cue.chest_up", angleTraceJson = "[]")
        val (session, result) = CameraLog.standaloneSession("u", "Squat", "squat", set, t0, t0 + 60_000)
        assertEquals(1, session.sets.size)
        val s = session.sets[0]
        assertEquals(SetSource.CAMERA, s.source)
        assertEquals(8, s.reps)
        assertNull(s.holdSec)
        assertEquals(t0 + 60_000, s.completedAt)
        assertEquals(CameraResultData("u", 0, 0, "squat", 8, 2, "cue.chest_up", "[]"), result)
        val hold = CameraLog.standaloneSession("u2", "Plank", "plank", CameraSet(0, 0, holdSec = 40), t0, t0 + 50_000).first.sets[0]
        assertNull(hold.reps)
        assertEquals(40, hold.holdSec)
    }

    // ---- the player

    private val src = PlayerSource("Mixed")
    private fun strength(key: Int = 1, sets: Int = 2) = PlayerEntry(
        key, "goblet_squat", WorkKind.STRENGTH, sets, repsMin = 8, repsMax = 10, restSec = 60,
        weighted = true, startWeightKg = 16.0, startReps = 8,
    )
    private fun hold(key: Int) = PlayerEntry(key, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, perSide = true, restSec = 0)
    private fun interval(key: Int) = PlayerEntry(key, "jumping_jack", WorkKind.INTERVAL, 2, holdSec = 30, restSec = 15)

    @Test fun cameraSetLogsRepsWithTheChosenWeight() {
        var s = Player.start(src, listOf(strength(), hold(2)), t0)
        val set = CameraSet(reps = 9, flaggedReps = 1, topCue = "cue.go_lower")
        s = Player.logCameraSet(s, t0 + 30_000, set)
        assertEquals(1, s.sets.size)
        val d = s.sets[0]
        assertEquals(9, d.reps)
        assertEquals(16.0, d.weightKg!!, 0.0)
        assertEquals(SetSource.CAMERA, d.source)
        assertSame(set, d.camera)
        assertTrue(s.phase is Phase.Resting)
        // It survives the draft round trip.
        assertEquals(set, Player.fromJson(s.toJson())!!.sets[0].camera)
    }

    @Test fun cameraHoldIsLoggedWholeEvenForOneSidedPoses() {
        var s = Player.start(src, listOf(hold(1)), t0)
        s = Player.startTimer(s, t0)
        s = Player.logCameraSet(s, t0 + 70_000, CameraSet(0, 0, holdSec = 28, activeSec = 66))
        assertEquals(28, s.sets.single().holdSec)
        assertNull(s.firstSideSec)
        assertEquals(Phase.Done, s.phase)
    }

    @Test fun cameraIntervalKeepsRepsAndTime() {
        var s = Player.start(src, listOf(interval(1)), t0)
        s = Player.logCameraSet(s, t0 + 40_000, CameraSet(24, 3, activeSec = 31))
        assertEquals(24, s.sets.single().reps)
        assertEquals(31, s.sets.single().durationSec)
    }

    @Test fun emptyCameraSetOrFinishedWorkoutChangesNothing() {
        val s = Player.start(src, listOf(strength(sets = 1)), t0)
        assertSame(s, Player.logCameraSet(s, t0 + 1000, CameraSet(0, 0)))
        val done = Player.logSet(s, t0 + 2000)
        assertEquals(Phase.Done, done.phase)
        assertSame(done, Player.logCameraSet(done, t0 + 3000, CameraSet(5, 0)))
    }

    @Test fun cameraResultsFollowTheSessionsSetOrder() {
        var s = Player.start(src, listOf(strength(1), hold(2)), t0)
        s = Player.logSet(s, t0 + 10_000)
        s = Player.skipRest(s, t0 + 11_000)
        s = Player.logCameraSet(s, t0 + 40_000, CameraSet(10, 0, topCue = null, angleTraceJson = "[]"))
        s = Player.skipRest(s, t0 + 41_000)
        s = Player.logCameraSet(s, t0 + 80_000, CameraSet(0, 0, holdSec = 25))
        val session = Player.toSession(s, "u", now = t0 + 90_000)
        val results = Player.cameraResults(s, "u")
        assertEquals(2, results.size)
        for (r in results) {
            val set = session.sets.single { it.order == r.order && it.setIndex == r.setIndex }
            assertEquals(set.exerciseId, r.exerciseId)
            assertEquals(SetSource.CAMERA, set.source)
        }
        assertEquals(listOf(0 to 1, 1 to 0), results.map { it.order to it.setIndex })
        // The hand-logged set has none.
        assertEquals(SetSource.MANUAL, session.sets.single { it.order == 0 && it.setIndex == 0 }.source)
    }
}
