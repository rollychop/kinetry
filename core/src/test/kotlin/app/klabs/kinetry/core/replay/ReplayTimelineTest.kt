package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.pose.PoseFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Playback maths: seeking, counts and cues at the playhead, rep jumps, speed, interpolation, framing. */
class ReplayTimelineTest {
    private val rec by lazy { ReplayKit.record("squat", ReplayKit.squats(n = 4) + ReplayKit.squats(n = 2, depth = 0.5).map { it.copy(timestampMs = it.timestampMs + 8_000) }) }
    private val tl by lazy { ReplayTimeline(ReplayKit.read(rec.bytes)) }

    @Test fun indexAtFindsTheFrameAtOrBefore() {
        assertEquals(0, tl.indexAt(-5))
        assertEquals(0, tl.indexAt(0))
        for (i in listOf(1, 10, 100, tl.play.size - 1)) {
            assertEquals(i, tl.indexAt(tl.play[i]))
            assertEquals(i - 1, tl.indexAt(tl.play[i] - 1))
        }
        assertEquals(tl.play.size - 1, tl.indexAt(tl.durationMs + 10_000))
    }

    @Test fun repCountFollowsTheEndOfEachRep() {
        val counted = tl.attempts.filter { it.counted }
        assertEquals(rec.summary.reps, counted.size)
        val third = counted[2]
        assertEquals(2, tl.repCountAt(third.endMs - 1))
        assertEquals(3, tl.repCountAt(third.endMs))
        assertEquals(3, tl.repCountAt(third.endMs + 1))
        assertEquals(0, tl.repCountAt(0))
        assertEquals(rec.summary.reps, tl.repCountAt(tl.durationMs))
        assertEquals(rec.summary.noReps, tl.noRepCountAt(tl.durationMs))
        // The bottom sits inside the attempt, and its key angle is the attempt's lowest.
        for (a in tl.attempts) {
            assertTrue(a.bottomMs in a.startMs..a.endMs, "$a")
            assertEquals(a.min, a.bottomAngle, 0.11f)
        }
    }

    @Test fun cueAtIsTheLastShownCue() {
        val goLower = tl.cues.first { it.key == CueKey.GO_LOWER.key }
        assertEquals(CueKey.GO_LOWER.key, tl.cueAt(goLower.atMs)?.key)
        assertTrue(tl.cueAt(goLower.atMs - 1)?.key != CueKey.GO_LOWER.key)
        assertNull(tl.cueAt(-1))
        assertTrue(tl.markers().any { it is ReplayTimeline.Marker.Fault && it.key == CueKey.GO_LOWER.key })
        assertEquals(tl.attempts.size, tl.markers().count { it is ReplayTimeline.Marker.Rep })
    }

    @Test fun nextAndPreviousRepStopAtTheEnds() {
        val a = tl.attempts
        assertEquals(a.first(), tl.nextAttempt(0))
        assertNull(tl.prevAttempt(0))
        assertEquals(a[1], tl.nextAttempt(a[0].startMs))
        // In the middle of the second attempt, back goes to its start; at its start, to the one before.
        assertEquals(a[1], tl.prevAttempt(a[1].startMs + 600))
        assertEquals(a[0], tl.prevAttempt(a[1].startMs))
        assertNull(tl.nextAttempt(a.last().startMs))
    }

    @Test fun speedMapsWallTimeToPlayTime() {
        assertEquals(500, ReplayTimeline.advance(0, 1000, 0.5f, 10_000))
        assertEquals(1000, ReplayTimeline.advance(0, 1000, 1f, 10_000))
        assertEquals(2000, ReplayTimeline.advance(0, 1000, 2f, 10_000))
        assertEquals(10_000, ReplayTimeline.advance(9_500, 1000, 2f, 10_000))
    }

    @Test fun interpolationOnlyBetweenCloseFrames() {
        val frames = ReplayKit.squats(n = 1).filterIndexed { i, _ -> i < 10 || i > 20 }
        val t = ReplayTimeline(ReplayKit.read(ReplayKit.record("squat", frames).bytes))
        // Between frames 0 and 1 (33 ms apart): halfway.
        val mid = t.frameAt((t.play[0] + t.play[1]) / 2)!!
        val a = t.replay.frame(0)[25].x
        val b = t.replay.frame(1)[25].x
        assertEquals((a + b) / 2, mid[25].x, 2e-4f)
        // Across the 363 ms gap: the earlier frame is held.
        val held = t.frameAt(t.play[9] + 100)!!
        assertEquals(t.replay.frame(9)[25].x, held[25].x)
        assertEquals(t.replay.frame(9)[25].x, t.frameAt(t.play[9] + 10, interpolate = false)!![25].x)
    }

    @Test fun autoFrameCoversEveryVisiblePointWithPadding() {
        val r = tl.autoFrame()
        val replay = tl.replay
        for (i in 0 until replay.frameCount) for (s in 0 until ReplayFormat.N) {
            if (replay.visibility(i, s) < 0.5f) continue
            assertTrue(replay.x(i, s) in r.left..r.right && replay.y(i, s) in r.top..r.bottom)
        }
        assertTrue(r.height >= 0.4f)
        // Padded: no visible point touches the edge.
        var minY = 1f
        for (i in 0 until replay.frameCount) for (s in 0 until ReplayFormat.N) if (replay.visibility(i, s) >= 0.5f) minY = minOf(minY, replay.y(i, s))
        assertTrue(minY - r.top > 0.01f)
        val empty = ReplayTimeline(ReplayKit.read(ReplayKit.record("squat", listOf(PoseFrame(0, emptyList(), 640, 480))).bytes))
        assertEquals(NormRect.FULL, empty.autoFrame())
    }

    @Test fun holdReplaysShowLostFormSpans() {
        val t = ReplayTimeline(ReplayKit.read(ReplayKit.record("plank", ReplayKit.plank()).bytes))
        assertTrue(t.lostForm.isNotEmpty(), "the sag is marked")
        val sag = t.lostForm.first()
        assertTrue(sag.first in 2_500..4_500, "$sag")
        assertNotNull(t.replay.holdSeconds(t.replay.frameCount - 1))
        assertTrue(t.attempts.isEmpty())
    }

    @Test fun playbackFromFrameNanosDoesNotDrift() {
        // 10 s of 60 Hz and 120 Hz frames: within a millisecond of real time at every speed.
        for (hz in listOf(60, 90, 120)) for (speed in listOf(0.5f, 1f, 2f)) {
            val frameNanos = 1_000_000_000L / hz
            var p = 0L
            for (k in 1..hz * 10) p = ReplayTimeline.advanceNanos(0, k * frameNanos, speed, 60_000)
            assertEquals((10_000 * speed).toDouble(), p.toDouble(), 1.0, "$hz Hz at $speed×")
        }
    }
}
