package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.FrameTime
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tester pass: odd clocks (duplicate, late, backwards and restarted timestamps, long pauses, big uptime
 * values) and very long sets (the 30-minute cap, size and the decoded replay's memory).
 */
class ReplayClockAndLengthTest {
    private val squatSpec = ReplayKit.spec("squat")

    private fun rerunSame(frames: List<PoseFrame>, what: String): Pair<ReplayKit.Recorded, Replay> {
        val rec = ReplayKit.record("squat", frames)
        val replay = ReplayKit.read(rec.bytes)
        assertTrue(replay.complete, what)
        val again = ReplayKit.rerun(replay)
        assertEquals(rec.summary.reps, again.reps, "$what reps")
        assertEquals(rec.summary.noReps, again.noReps, "$what no-reps")
        assertEquals(rec.summary.traces.map { it.counted to it.reason }, again.traces.map { it.counted to it.reason }, "$what traces")
        assertEquals(rec.summary.totalSeconds, again.totalSeconds, 0.05, "$what active time")
        assertEquals(rec.summary.mostFrequentCue?.key, again.mostFrequentCue?.key, "$what top cue")
        return rec to replay
    }

    /** The frames the coach itself used (not stale), in order. */
    private fun used(frames: List<PoseFrame>): List<Long> {
        var last = Long.MIN_VALUE
        return frames.mapNotNull { f ->
            if (last != Long.MIN_VALUE && FrameTime.isStale(f.timestampMs, last)) null else f.timestampMs.also { last = it }
        }
    }

    @Test fun duplicateAndLateFramesAreSkippedExactlyAsTheCoachSkipsThem() {
        val base = ReplayKit.squats(n = 5)
        val rnd = Random(3)
        val messy = buildList {
            for (f in base) {
                add(f)
                when (rnd.nextInt(10)) {
                    0 -> add(f) // the same frame again
                    1 -> add(f.copy(timestampMs = f.timestampMs - 1 - rnd.nextLong(500))) // a late one
                    2 -> add(f.copy(timestampMs = f.timestampMs - FrameTime.CLOCK_RESET_MS)) // exactly the stale limit
                    else -> Unit
                }
            }
        }
        val (_, replay) = rerunSame(messy, "messy")
        assertEquals(used(messy), (0 until replay.frameCount).map { replay.time(it) })
        assertEquals(used(base), (0 until replay.frameCount).map { replay.time(it) }, "only the clean frames are kept")
        val tl = ReplayTimeline(replay)
        assertTrue((1 until tl.play.size).all { tl.play[it] >= tl.play[it - 1] }, "play time never goes back")
    }

    @Test fun aClockRestartMidSetIsKeptAndReRunsTheSame() {
        val a = ReplayKit.squats(n = 3).map { it.copy(timestampMs = it.timestampMs + 60_000) }
        val lastA = a.last().timestampMs
        // The camera clock restarts (more than 10 s back), and again later, mid-chunk.
        val b = ReplayKit.squats(n = 3, seed = 9).map { it.copy(timestampMs = it.timestampMs + 30_017) }
        val c = ReplayKit.squats(n = 2, seed = 4).map { it.copy(timestampMs = it.timestampMs + 5) }
        assertTrue(FrameTime.isClockReset(c.first().timestampMs, b.last().timestampMs))
        val frames = a + b + c
        assertTrue(FrameTime.isClockReset(b.first().timestampMs, lastA))
        val (rec, replay) = rerunSame(frames, "restart")
        assertEquals(frames.size, replay.frameCount)
        assertEquals(frames.map { it.timestampMs }, (0 until replay.frameCount).map { replay.time(it) })
        val tl = ReplayTimeline(replay)
        assertTrue((1 until tl.play.size).all { tl.play[it] >= tl.play[it - 1] })
        // Play time counts the restarts as no time: about the three parts' lengths.
        val expect = (a.last().timestampMs - a.first().timestampMs) + (b.last().timestampMs - b.first().timestampMs) + (c.last().timestampMs - c.first().timestampMs)
        assertEquals(expect.toDouble(), tl.durationMs.toDouble(), 100.0)
        // Every attempt sits inside the replay, in order, start ≤ bottom ≤ end.
        assertEquals(rec.summary.reps + rec.summary.noReps, tl.attempts.size)
        for (at in tl.attempts) {
            assertTrue(at.startMs in 0..tl.durationMs && at.endMs in 0..tl.durationMs, "$at")
            assertTrue(at.startMs <= at.bottomMs && at.bottomMs <= at.endMs, "$at")
        }
        assertTrue(tl.attempts.zipWithNext().all { (x, y) -> x.endMs <= y.endMs }, "attempts in order")
    }

    @Test fun theStaleLimitIsExactlyTenSeconds() {
        val f = ReplayKit.squats(n = 1)
        val t = f.last().timestampMs + 20_000
        val tail = listOf(
            f.last().copy(timestampMs = t),
            f.last().copy(timestampMs = t - FrameTime.CLOCK_RESET_MS), // stale: skipped
            f.last().copy(timestampMs = t - FrameTime.CLOCK_RESET_MS - 1), // a restart: kept
            f.last().copy(timestampMs = t - FrameTime.CLOCK_RESET_MS + 33),
        )
        val (_, replay) = rerunSame(f + tail, "limit")
        val times = (0 until replay.frameCount).map { replay.time(it) }
        assertEquals(listOf(t, t - FrameTime.CLOCK_RESET_MS - 1, t - FrameTime.CLOCK_RESET_MS + 33), times.takeLast(3))
    }

    @Test fun aRepThatSpansAClockRestartStaysInsideTheTimeline() {
        // The restart lands at the bottom of a squat.
        val (top, bottom) = archetypePoses("squat")
        val gen = SyntheticPose(GlyphView.SIDE, seed = 1, jitterPx = 1.0)
        val frames = mutableListOf<PoseFrame>()
        var t = 50_000L
        var phase = 0L
        while (phase < 9_000) {
            if (phase == 4_000L + 750) t -= 30_000 // restart at the bottom of the third rep
            val l = phase - 1000
            frames += gen.frame(t, if (l < 0) top else GlyphPose.lerp(top, bottom, 0.95 * cycle(l, 1500)))
            t += 33; phase += 33
        }
        val (_, replay) = rerunSame(frames, "rep over restart")
        val tl = ReplayTimeline(replay)
        for (at in tl.attempts) {
            assertTrue(at.startMs in 0..tl.durationMs && at.endMs in 0..tl.durationMs && at.bottomMs in 0..tl.durationMs, "$at in 0..${tl.durationMs}")
            assertTrue(at.startMs <= at.endMs, "$at")
        }
        tl.markers()
        for (x in 0..tl.durationMs step 97) { tl.frameAt(x); tl.repCountAt(x); tl.cueAt(x); tl.nextAttempt(x); tl.prevAttempt(x) }
    }

    @Test fun bigUptimeAndEpochTimestampsSurviveExactly() {
        for (offset in listOf(0L, 864_000_000L, 1_766_400_000_000L, -5_000L)) {
            val frames = ReplayKit.squats(n = 2).map { it.copy(timestampMs = it.timestampMs + offset) }
            val (_, replay) = rerunSame(frames, "offset $offset")
            assertEquals(frames.map { it.timestampMs }, (0 until replay.frameCount).map { replay.time(it) }, "offset $offset")
            val tl = ReplayTimeline(replay)
            assertEquals(frames.last().timestampMs - frames.first().timestampMs, tl.durationMs)
        }
    }

    @Test fun aLongPauseCountsTwoSecondsAndNeverTriggersTheCap() {
        // 20 s of squats, the app away for 45 minutes, 20 s more: not truncated, play time ~42 s.
        val a = ReplayKit.squatMinute(seconds = 20)
        val b = ReplayKit.squatMinute(seconds = 20).map { it.copy(timestampMs = it.timestampMs + a.last().timestampMs + 45 * 60_000L) }
        val (rec, replay) = rerunSame(a + b, "pause")
        assertEquals(0, replay.truncatedReason)
        val tl = ReplayTimeline(replay)
        assertEquals(a.last().timestampMs + 2_000 + b.last().timestampMs - b.first().timestampMs, tl.durationMs)
        assertEquals(rec.summary.totalSeconds * 1000, tl.durationMs.toDouble(), 50.0)
    }

    // ---- very long sets ----

    /** Streams [minutes] of squats at [fps] into an encoder (frames made a minute at a time, never all held). */
    private fun longSet(minutes: Int, fps: Int = 30): Pair<ByteArray, ReplayEncoder> {
        val enc = ReplayEncoder(ReplayKit.header("squat"))
        val session = Coaches.session(squatSpec)
        val codec = ChunkCodec()
        val out = ByteArrayOutputStream()
        out.write(enc.preamble())
        for (m in 0 until minutes) {
            for (f in ReplayKit.squatMinute(seconds = 60, fps = fps)) {
                val g = f.copy(timestampMs = f.timestampMs + m * 60_000L)
                enc.frame(g, session.update(g))
                while (true) out.write(codec.deflate(enc.takeChunk() ?: break))
            }
        }
        enc.finish().forEach { out.write(codec.deflate(it)) }
        codec.end()
        return out.toByteArray() to enc
    }

    @Test fun aThirtyFiveMinuteSetStopsAtThirtyMinutesUnderTheSizeAndMemoryBudgets() {
        val (bytes, enc) = longSet(35)
        assertEquals(ReplayFormat.TRUNC_CAP, enc.truncated)
        assertTrue(enc.durationMs <= ReplayFormat.MAX_SET_MS)
        assertTrue(enc.durationMs >= ReplayFormat.MAX_SET_MS - 100, "${enc.durationMs}")
        // ≤ 200 KB a minute (critique M1): 30 min ≤ 6 MB, and well under the reader's 16 MB limit.
        assertTrue(bytes.size <= 30 * 200 * 1024, "${bytes.size / 1024} KB")
        assertTrue(bytes.size < ReplayFormat.MAX_FILE)
        val replay = ReplayKit.read(bytes)
        assertTrue(replay.complete)
        assertEquals(ReplayFormat.TRUNC_CAP, replay.truncatedReason)
        assertEquals(enc.frames, replay.frameCount)
        assertTrue(replay.frameCount in 30 * 60 * 30 - 30..30 * 60 * 30 + 1, "${replay.frameCount} frames")
        // Held compactly (S4): ~156 bytes a frame, so 30 min at 30 fps is under 9 MB.
        val perFrame = 8 + 1 + 1 + 4 + 4 + ReplayFormat.N * (2 + 2 + 1 + 1)
        assertTrue(replay.frameCount.toLong() * perFrame < 9L * 1024 * 1024)
        val rt = Runtime.getRuntime()
        System.gc()
        val before = rt.totalMemory() - rt.freeMemory()
        val again = ReplayKit.read(bytes)
        System.gc()
        val after = rt.totalMemory() - rt.freeMemory()
        // Loose: decoding a second copy shouldn't hold more than ~3× the compact size.
        assertTrue(after - before < 3L * replay.frameCount * perFrame + 16L * 1024 * 1024, "${(after - before) / 1024 / 1024} MB for ${again.frameCount} frames")
        // The timeline over 54 000 frames: seeks land, the last rep is counted at the end.
        val tl = ReplayTimeline(replay)
        assertTrue(tl.durationMs in ReplayFormat.MAX_SET_MS - 100..ReplayFormat.MAX_SET_MS)
        assertEquals(replay.frameCount - 1, tl.indexAt(tl.durationMs))
        assertEquals(replay.reps.count { it.counted }, tl.repCountAt(tl.durationMs))
        assertTrue(replay.reps.count { it.counted } >= 600, "${replay.reps.count { it.counted }} reps in 30 min")
        // Re-run of the whole half hour gives the live counts up to the cap.
        val live = replay.reps.count { it.counted }
        assertEquals(live, ReplayKit.rerun(replay).reps)
    }

    @Test fun aLongHoldWithNoAttemptsKeepsItsWindowBounded() {
        // 3 minutes of plank: no REP ever ends the encoder's key-angle window; it must stay bounded and the replay intact.
        val plank = ReplayKit.plank()
        val frames = (0 until 22).flatMap { k -> plank.map { it.copy(timestampMs = it.timestampMs + k * 8_000L) } }
        val rec = ReplayKit.record("plank", frames)
        val replay = ReplayKit.read(rec.bytes)
        assertEquals(frames.size, replay.frameCount)
        assertEquals(rec.summary.holdSeconds, ReplayKit.rerun(replay).holdSeconds, 0.1)
    }
}
