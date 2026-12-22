package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.pose.PoseFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The tuning promise: a replay re-run through a coach rebuilt from its header makes the same decisions as
 * the coach made live (reps, no-reps and their reasons, hold time), at the native frame rate.
 */
class ReplayRerunTest {
    private fun check(exerciseId: String, frames: List<PoseFrame>, header: RecordingHeader = ReplayKit.header(exerciseId)): SessionSummary {
        val rec = ReplayKit.record(exerciseId, frames, header)
        val replay = ReplayKit.read(rec.bytes)
        assertTrue(replay.complete)
        assertEquals(frames.size, replay.frameCount, "$exerciseId: every frame recorded")
        val again = ReplayKit.rerun(replay)
        val live = rec.summary
        assertEquals(live.reps, again.reps, "$exerciseId reps")
        assertEquals(live.noReps, again.noReps, "$exerciseId no-reps")
        assertEquals(live.noRepsByReason, again.noRepsByReason, "$exerciseId reasons")
        assertEquals(live.repsBySide, again.repsBySide, "$exerciseId by side")
        assertEquals(live.traces.map { it.counted to it.reason }, again.traces.map { it.counted to it.reason }, "$exerciseId traces")
        assertEquals(live.holdSeconds, again.holdSeconds, 0.1, "$exerciseId hold")
        assertEquals(live.mostFrequentCue?.key, again.mostFrequentCue?.key, "$exerciseId top cue")
        // What the replay itself says matches too.
        assertEquals(live.reps, replay.reps.count { it.counted })
        assertEquals(live.noReps, replay.reps.count { !it.counted })
        return live
    }

    @Test fun squat() {
        for (fps in listOf(30, 15)) {
            val s = check("squat", ReplayKit.squats(n = 5, fps = fps) + ReplayKit.squats(n = 2, fps = fps, depth = 0.5).map { it.copy(timestampMs = it.timestampMs + 10_000) })
            assertEquals(5, s.reps)
            assertTrue(s.noReps >= 1)
        }
    }

    @Test fun pushUp() {
        assertEquals(5, check("push_up", ReplayKit.pushUps()).reps)
    }

    @Test fun jumpingJack() {
        assertEquals(8, check("jumping_jack", ReplayKit.jacks()).reps)
    }

    @Test fun splitSquat() {
        val s = check("split_squat", ReplayKit.splitSquats())
        assertTrue(s.reps >= 3, "${s.reps} reps")
    }

    @Test fun plankHold() {
        val s = check("plank", ReplayKit.plank())
        assertTrue(s.holdSeconds > 4.0, "held ${s.holdSeconds}")
    }

    @Test fun aRerunWithOtherThresholdsChangesTheOutcome() {
        // What tuning looks like: the same recording judged with a deeper squat target.
        val rec = ReplayKit.record("squat", ReplayKit.squats(n = 5, depth = 0.8))
        val replay = ReplayKit.read(rec.bytes)
        val strict = replay.header.thresholds.let { it.copy(squat = it.squat.copy(peak = 60.0)) }
        val again = ReplayKit.rerun(replay, ReplayKit.sessionFor(replay.header.copy(thresholds = strict)))
        assertTrue(again.reps < rec.summary.reps, "${again.reps} vs ${rec.summary.reps}")
    }
}
