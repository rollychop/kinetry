package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CoachState
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.coach.RepEvent
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.Landmark
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester pass: the playback maths at their edges (seek, speeds, rep jumps at the ends and between close
 * attempts, gaps, counts exactly at a rep's end) and the tuning CSV's format and escaping.
 */
class ReplayTimelineEdgeTest {
    private val header = ReplayKit.header("squat")

    private fun pose(t: Long, x: Float = 0.5f) =
        PoseFrame(t, List(PoseLandmark.COUNT) { Landmark(x, 0.2f + it * 0.02f, 0f, 0.9f, 0.9f) }, 640, 480)

    private fun state(t: Long, event: RepEvent? = null, cue: Cue? = null, spoken: Cue? = null, reps: Int = 0, side: Side? = Side.LEFT, key: Double? = 120.0) = CoachState(
        t, FramingStatus.OK, reps, 0, emptyMap(), 0.0, null, cue, spoken, "KNEE", key, side, event, true, true, null,
    )

    /** One frame per entry of [times]; [at] gives each frame's state. */
    private fun replay(times: List<Long>, at: (Int, Long) -> CoachState = { _, t -> state(t) }, frame: (Long) -> PoseFrame = { pose(it) }): Replay {
        val enc = ReplayEncoder(header)
        val codec = ChunkCodec()
        val out = java.io.ByteArrayOutputStream().apply { write(enc.preamble()) }
        times.forEachIndexed { i, t ->
            enc.frame(frame(t), at(i, t))
            while (true) out.write(codec.deflate(enc.takeChunk() ?: break))
        }
        enc.finish().forEach { out.write(codec.deflate(it)) }
        return ReplayKit.read(out.toByteArray())
    }

    private val every100 = (0..100).map { it * 100L } // 0 … 10 000 ms

    /** Attempts ending at the given frame indices, each starting [len] ms before. */
    private fun withAttempts(ends: Map<Int, Boolean>, len: Long = 800): Replay {
        var reps = 0
        return replay(every100, { i, t ->
            when (ends[i]) {
                true -> { reps++; state(t, RepEvent.Rep(reps, t - len, t, 90.0, 170.0), reps = reps) }
                false -> state(t, RepEvent.NoRep(NoRepReason.DEPTH, t - len, t, 120.0, 170.0), reps = reps)
                null -> state(t, reps = reps)
            }
        })
    }

    @Test fun seekingLandsOnTheFrameAtOrBeforeEverywhere() {
        val tl = ReplayTimeline(replay(every100))
        assertEquals(10_000, tl.durationMs)
        for (t in -500L..10_500L step 7) {
            val i = tl.indexAt(t)
            val expect = (t / 100).toInt().coerceIn(0, 100).let { if (t < 0) 0 else it }
            assertEquals(expect, i, "t=$t")
        }
        // Interpolation is exact at the frames and between them.
        val r = replay(every100, frame = { pose(it, x = 0.1f + it / 20_000f) })
        val tl2 = ReplayTimeline(r)
        assertEquals(r.x(5, 3), tl2.frameAt(500)!![ReplayFormat.landmarkAt(3)].x)
        val mid = tl2.frameAt(550)!![ReplayFormat.landmarkAt(3)].x
        assertEquals((r.x(5, 3) + r.x(6, 3)) / 2, mid, 1e-4f)
        // After the end, the last frame is held (no interpolation past it).
        assertEquals(r.x(100, 3), tl2.frameAt(99_999)!![ReplayFormat.landmarkAt(3)].x)
    }

    @Test fun speedsAdvanceThePlayheadAndClampAtBothEnds() {
        for ((speed, expect) in listOf(0.5f to 500L, 1f to 1000L, 2f to 2000L)) {
            assertEquals(expect, ReplayTimeline.advance(0, 1000, speed, 60_000))
            // 60 Hz frames add up to the same (within a frame's rounding per tick).
            var p = 0L
            repeat(60) { p = ReplayTimeline.advance(p, 16, speed, 60_000) }
            assertTrue(p in (expect * 0.96).toLong()..expect, "speed $speed: 60 ticks → $p")
        }
        assertEquals(60_000, ReplayTimeline.advance(59_900, 1000, 2f, 60_000))
        assertEquals(0, ReplayTimeline.advance(0, -50, 1f, 60_000))
        assertEquals(0, ReplayTimeline.advance(0, 1000, 1f, 0), "an empty replay stays at 0")
    }

    @Test fun repCountIsExactAtARepsEndAndNoRepsAreCountedApart() {
        val r = withAttempts(mapOf(20 to true, 40 to false, 60 to true, 100 to true))
        val tl = ReplayTimeline(r)
        assertEquals(0, tl.repCountAt(1_999))
        assertEquals(1, tl.repCountAt(2_000))
        assertEquals(1, tl.repCountAt(5_999))
        assertEquals(1, tl.noRepCountAt(4_000))
        assertEquals(0, tl.noRepCountAt(3_999))
        assertEquals(2, tl.repCountAt(6_000))
        // A rep that ends on the very last frame is counted at the end of the scrubber.
        assertEquals(3, tl.repCountAt(tl.durationMs))
        assertEquals(2, tl.repCountAt(tl.durationMs - 1))
        // Marker positions are inside the scrubber.
        assertTrue(tl.markers().all { it.atMs in 0..tl.durationMs })
    }

    @Test fun repJumpsAtTheEnds() {
        // Attempts from 1.2–2.0 s and 9.2–10.0 s (the last ends on the last frame).
        val tl = ReplayTimeline(withAttempts(mapOf(20 to true, 100 to true)))
        val (a, b) = tl.attempts
        assertNull(tl.prevAttempt(0), "nothing before the start")
        assertNull(tl.prevAttempt(a.startMs), "at the first attempt's start: nothing before it")
        assertEquals(a, tl.prevAttempt(a.startMs + 500), "inside the first: back to its start")
        assertEquals(a, tl.nextAttempt(0))
        assertEquals(b, tl.nextAttempt(a.startMs))
        assertNull(tl.nextAttempt(b.startMs), "at the last attempt: nothing after it")
        assertNull(tl.nextAttempt(tl.durationMs))
        assertEquals(b, tl.prevAttempt(tl.durationMs), "from the end: back to the last attempt")
        assertEquals(a, tl.prevAttempt(b.startMs), "at the last one's start: the one before")
        // Jumping repeatedly walks every attempt and stops.
        var t = 0L
        val seen = mutableListOf<Int>()
        while (true) { val n = tl.nextAttempt(t) ?: break; seen += n.index; t = n.startMs }
        assertEquals(listOf(1, 2), seen)
        seen.clear()
        t = tl.durationMs
        while (true) { val p = tl.prevAttempt(t) ?: break; seen += p.index; t = p.startMs }
        assertEquals(listOf(2, 1), seen)
    }

    @Test fun anAttemptThatStartsAtZeroCanBeJumpedBackTo() {
        val tl = ReplayTimeline(withAttempts(mapOf(8 to true, 30 to true), len = 800))
        val first = tl.attempts.first()
        assertEquals(0, first.startMs)
        assertEquals(first, tl.prevAttempt(first.endMs))
        assertEquals(first, tl.attemptAt(0))
        assertEquals(tl.openingMs(), first.bottomMs)
    }

    /**
     * Next rep skips an attempt that starts within 0.3 s after the playhead (the jump slack), though it
     * hasn't started yet: tapping Next a moment before rep 2 begins lands on rep 3.
     */
    @Test fun nextRepNeverSkipsAnAttemptThatHasNotStarted() {
        val tl = ReplayTimeline(withAttempts(mapOf(20 to true, 40 to true, 60 to true)))
        val second = tl.attempts[1]
        assertEquals(second, tl.nextAttempt(second.startMs - 200))
    }

    @Test fun cueAtFollowsShownCuesNotSpokenOnesAndAnEmptyCueHidesTheCard() {
        val go = Cue("cue.go_lower", "Go lower", CuePriority.DEPTH)
        val info = Cue("cue.looks_good", "Looks good", CuePriority.INFO)
        val r = replay(every100, { i, t ->
            when {
                i in 10..19 -> state(t, cue = go)
                i in 30..39 -> state(t, cue = info, spoken = if (i == 30) go else null)
                else -> state(t)
            }
        })
        val tl = ReplayTimeline(r)
        assertNull(tl.cueAt(999))
        assertEquals("cue.go_lower", tl.cueAt(1_000)?.key)
        assertEquals("cue.go_lower", tl.cueAt(1_999)?.key)
        assertNull(tl.cueAt(2_000), "the card hides when the cue clears")
        assertEquals("cue.looks_good", tl.cueAt(3_500)?.key, "a spoken cue doesn't change the card")
        // Only the fault cue is a scrubber marker, at its start.
        val faults = tl.markers().filterIsInstance<ReplayTimeline.Marker.Fault>()
        assertEquals(listOf(1_000L), faults.map { it.atMs })
    }

    @Test fun gapsAreCappedAndNotInterpolatedAcross() {
        val times = (0..10).map { it * 100L } + (0..10).map { 60_000L + it * 100L }
        val r = replay(times, frame = { pose(it, x = if (it < 60_000) 0.2f else 0.8f) })
        val tl = ReplayTimeline(r)
        assertEquals(1_000 + 2_000 + 1_000, tl.durationMs)
        // In the gap the earlier pose is held.
        assertEquals(0.2f, tl.frameAt(2_000)!![11].x, 1e-4f)
        assertEquals(0.8f, tl.frameAt(3_000)!![11].x, 1e-4f)
        // A frame 151 ms after the last isn't interpolated toward; 150 ms is.
        val near = replay(listOf(0L, 150L), frame = { pose(it, x = if (it == 0L) 0.2f else 0.4f) })
        assertEquals(0.3f, ReplayTimeline(near).frameAt(75)!![11].x, 1e-4f)
        val far = replay(listOf(0L, 151L), frame = { pose(it, x = if (it == 0L) 0.2f else 0.4f) })
        assertEquals(0.2f, ReplayTimeline(far).frameAt(75)!![11].x, 1e-4f)
    }

    @Test fun aReplayOfOneFrameOrWithNobodyInItStillPlays() {
        val one = ReplayTimeline(replay(listOf(5_000L)))
        assertEquals(0, one.durationMs)
        assertEquals(0, one.indexAt(0)); assertEquals(0, one.indexAt(100))
        val nobody = ReplayTimeline(replay(every100, frame = { PoseFrame(it, emptyList(), 640, 480) }))
        assertEquals(NormRect.FULL, nobody.autoFrame())
        assertTrue(nobody.frameAt(500)!!.isEmpty)
    }

    // ---- tuning CSV ----

    /** CSV records (a line break inside quotes stays in its record), without the `#` lines. */
    private fun rows(csv: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quoted = false
        for (c in csv.trimEnd('\n')) {
            if (c == '"') quoted = !quoted
            if (c == '\n' && !quoted) { out += cur.toString(); cur.setLength(0) } else cur.append(c)
        }
        out += cur.toString()
        return out.filterNot { it.startsWith("#") }
    }

    /** RFC 4180 fields of one line (quotes honoured). */
    private fun fields(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += cur.toString(); cur.setLength(0) }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    @Test fun csvColumnsAreExactAndEveryRowHasThemAll() {
        assertEquals(
            "t_ms,has_pose,tracking,ready,framing_ok,side,key_angle,left_knee,right_knee,left_hip,right_hip,left_elbow,right_elbow," +
                "left_shoulder,right_shoulder,torso_lean,hold_s,rep_event,cue",
            TuningExport.COLUMNS.joinToString(","),
        )
        val rec = ReplayKit.record("squat", ReplayKit.squats(n = 3) + ReplayKit.squats(n = 2, depth = 0.5).map { it.copy(timestampMs = it.timestampMs + 7_000) })
        val replay = ReplayKit.read(rec.bytes)
        val data = rows(TuningExport.csv(replay)).drop(1)
        assertEquals(replay.frameCount, data.size)
        val cols = TuningExport.COLUMNS
        for (line in data) assertEquals(cols.size, fields(line).size, line)
        // No-reps show their reason, the t column is play time from 0, and rep events match the replay.
        assertEquals(rec.summary.noReps, data.count { "norep:" in it })
        assertEquals("0", fields(data.first())[0])
        assertEquals(ReplayTimeline(replay).durationMs.toString(), fields(data.last())[0])
        assertTrue(data.all { fields(it)[cols.indexOf("hold_s")].isEmpty() }, "no hold time for reps")
    }

    @Test fun csvNumbersUseAPointWhateverTheLocale() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val replay = ReplayKit.read(ReplayKit.record("squat", ReplayKit.squats(n = 1)).bytes)
            val data = rows(TuningExport.csv(replay)).drop(1)
            val key = fields(data[data.size / 2])[TuningExport.COLUMNS.indexOf("key_angle")]
            assertTrue(Regex("-?\\d+\\.\\d").matches(key), key)
            for (line in data) assertEquals(TuningExport.COLUMNS.size, fields(line).size)
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test fun csvOfAHoldHasHoldSecondsAndAPlankHasNoRepEvents() {
        val rec = ReplayKit.record("plank", ReplayKit.plank())
        val replay = ReplayKit.read(rec.bytes)
        val data = rows(TuningExport.csv(replay)).drop(1)
        val hold = data.map { fields(it)[TuningExport.COLUMNS.indexOf("hold_s")] }
        assertTrue(hold.all { it.isNotEmpty() })
        assertEquals(rec.summary.holdSeconds, hold.last().toDouble(), 0.11)
        assertTrue(data.none { "rep:" in it })
    }

    @Test fun csvPutsTwoEventsOnOneFrameInOneCell() {
        val r = replay(every100, { i, t ->
            if (i == 50) state(t, RepEvent.Rep(1, t - 800, t, 90.0, 170.0), reps = 1) else state(t)
        })
        val row = fields(rows(TuningExport.csv(r)).drop(1)[50])
        assertEquals("rep:1", row[TuningExport.COLUMNS.indexOf("rep_event")])
    }

    /**
     * A cue key goes into the CSV as is. Content cue keys are plain today, but the replay format allows any
     * UTF-8 (255 bytes), so a key with a comma, quote or line break shifts or splits the row.
     */
    @Test fun csvEscapesACueKeyWithACommaQuoteOrNewline() {
        val odd = Cue("pose.x,\"y\"\nz", "Odd", CuePriority.ALIGNMENT)
        val r = replay(every100, { i, t -> if (i == 10) state(t, cue = odd) else state(t) })
        val lines = rows(TuningExport.csv(r)).drop(1)
        assertEquals(r.frameCount, lines.size, "one line per frame")
        for (line in lines) assertEquals(TuningExport.COLUMNS.size, fields(line).size, line)
        assertEquals(odd.key, fields(lines[10]).last())
    }

    @Test fun aLongCueKeyIsCutTo255BytesNotLost() {
        val long = Cue("pose." + "a".repeat(400), "Long", CuePriority.ALIGNMENT)
        val r = replay(every100, { i, t -> if (i in 10..20) state(t, cue = long) else state(t) })
        val tl = ReplayTimeline(r)
        assertEquals(255, tl.cueAt(1_500)!!.key.toByteArray().size)
        assertTrue(long.key.startsWith(tl.cueAt(1_500)!!.key))
    }
}
