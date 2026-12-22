package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CoachState
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.HoldPhase
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.coach.RepEvent
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.JointAngleExtractor
import app.klabs.kinetry.core.pose.JointId
import app.klabs.kinetry.core.pose.Landmark
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The `.krec` format: precision, what is kept per frame, chunking, size and damaged files. */
class ReplayCodecTest {
    private val header = ReplayKit.header("squat")

    private fun state(t: Long, key: Double? = 92.4, tracking: Boolean = true, ready: Boolean = true, framed: Boolean = true,
                      side: Side? = Side.LEFT, working: Side? = null, hold: HoldPhase? = null, holdS: Double = 0.0, event: RepEvent? = null) =
        CoachState(
            t, if (framed) FramingStatus.OK else FramingStatus.STEP_BACK, 0, 0, emptyMap(), holdS, hold, null, null, "KNEE", key, side, event,
            tracking, ready, working,
        )

    private fun randomFrame(r: Random, t: Long, w: Int = 640, h: Int = 480): PoseFrame =
        PoseFrame(t, List(PoseLandmark.COUNT) { Landmark(r.nextFloat() * 1.2f - 0.1f, r.nextFloat() * 1.2f - 0.1f, r.nextFloat(), r.nextFloat(), r.nextFloat()) }, w, h)

    private fun encode(frames: List<Pair<PoseFrame, CoachState>>, h: RecordingHeader = header, extra: (ReplayEncoder) -> Unit = {}): Pair<ByteArray, ReplayEncoder> {
        val enc = ReplayEncoder(h)
        val codec = ChunkCodec()
        val out = java.io.ByteArrayOutputStream()
        out.write(enc.preamble())
        for ((f, s) in frames) {
            enc.frame(f, s)
            while (true) out.write(codec.deflate(enc.takeChunk() ?: break))
        }
        extra(enc)
        enc.finish().forEach { out.write(codec.deflate(it)) }
        return out.toByteArray() to enc
    }

    @Test fun roundTripKeepsPositionsProbabilitiesAndBits() {
        val r = Random(1)
        val frames = (0 until 200).map { i -> randomFrame(r, 1000L + i * 33) }
        val states = frames.mapIndexed { i, f ->
            state(f.timestampMs, key = if (i % 7 == 0) null else 40.0 + i, tracking = i % 3 != 0, ready = i % 4 != 0, framed = i % 5 != 0,
                side = Side.entries.getOrNull(i % 3), working = Side.entries.getOrNull((i + 1) % 3))
        }
        val replay = ReplayKit.read(encode(frames.zip(states)).first)
        assertEquals(200, replay.frameCount)
        assertTrue(replay.complete)
        for (i in frames.indices) {
            val a = frames[i]
            val b = replay.frame(i)
            assertEquals(a.timestampMs, b.timestampMs)
            assertEquals(640 to 480, b.width to b.height)
            for (lm in ReplayFormat.LANDMARKS) {
                val x = a[lm].x.coerceIn(-1f, 2f)
                assertTrue(abs(x - b[lm].x) <= 5.1e-5f, "x $lm frame $i: ${a[lm].x} vs ${b[lm].x}")
                assertTrue(abs(a[lm].y - b[lm].y) <= 5.1e-5f, "y $lm")
                assertTrue(a[lm].visibility - b[lm].visibility in 0f..0.0100001f, "vis $lm ${a[lm].visibility} ${b[lm].visibility}")
                assertTrue(a[lm].presence - b[lm].presence in 0f..0.0100001f)
                assertEquals(0f, b[lm].z)
            }
            // Face points sit at the nose, unseen.
            for (k in 1..10) {
                assertEquals(b[0].x, b[k].x); assertEquals(0f, b[k].visibility); assertEquals(0f, b[k].presence)
            }
            val s = states[i]
            assertEquals(s.tracking, replay.tracking(i)); assertEquals(s.ready, replay.ready(i))
            assertEquals(s.framing == FramingStatus.OK, replay.framed(i))
            assertEquals(s.side, replay.side(i)); assertEquals(s.workingSide, replay.workingSide(i))
            val k = s.keyAngle
            if (k == null) assertNull(replay.keyAngle(i)) else assertEquals(k, replay.keyAngle(i)!!, 0.05)
        }
    }

    @Test fun probabilitiesKeepEveryHundredthGate() {
        // A visibility just under a gate stays under it, one at or over stays at or over.
        for (gate in listOf(0.15f, 0.2f, 0.25f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.9f)) {
            for (v in listOf(gate, Math.nextDown(gate), Math.nextUp(gate), gate - 0.004f, gate + 0.004f)) {
                val back = ReplayEncoder.prob(v) / 100f
                assertEquals(v >= gate, back >= gate, "v=$v gate=$gate back=$back")
            }
        }
        assertEquals(0, ReplayEncoder.prob(Float.NaN)); assertEquals(100, ReplayEncoder.prob(1.5f)); assertEquals(0, ReplayEncoder.prob(-1f))
    }

    @Test fun outOfRangeAndNanCoordinatesClamp() {
        val lms = List(PoseLandmark.COUNT) { i -> Landmark(if (i == 11) 5f else if (i == 12) -3f else Float.NaN, 0.5f, 0f, 1f, 1f) }
        val replay = ReplayKit.read(encode(listOf(PoseFrame(0, lms, 100, 100) to state(0))).first)
        val f = replay.frame(0)
        assertEquals(2f, f[11].x); assertEquals(-1f, f[12].x); assertEquals(-1f, f[13].x)
    }

    @Test fun anglesSurviveTheRoundTrip() {
        // At 1280×720 a coordinate step is 0.13 px: a 70 px forearm's angle moves by at most ~0.13°.
        val frames = ReplayKit.squats(fps = 30)
        val replay = ReplayKit.read(ReplayKit.record("squat", frames).bytes)
        val ea = JointAngleExtractor()
        val eb = JointAngleExtractor()
        var compared = 0
        for (i in frames.indices) {
            val a = ea.extract(frames[i])
            val b = eb.extract(replay.frame(i))
            for (j in JointId.entries) {
                val x = a[j] ?: continue
                val y = b[j] ?: error("$j lost at frame $i")
                assertEquals(x, y, 0.15, "$j frame $i")
                compared++
            }
        }
        assertTrue(compared > 1000)
    }

    @Test fun holdTimeAndPhaseArePerFrame() {
        val frames = (0 until 30).map { i -> PoseFrame(i * 33L, emptyList(), 640, 480) to state(i * 33L, hold = HoldPhase.entries[i % 4], holdS = i * 0.11) }
        val replay = ReplayKit.read(encode(frames, ReplayKit.header("plank")).first)
        for (i in 0 until 30) {
            assertEquals(HoldPhase.entries[i % 4], replay.holdPhase(i))
            assertEquals(i * 0.11, replay.holdSeconds(i)!!, 0.051)
            assertFalse(replay.hasPose(i))
        }
    }

    @Test fun everyNonStaleFrameIsWrittenInOrderAndAClockResetSurvives() {
        val r = Random(2)
        val times = listOf(0L, 33, 33, 20, 66, 100, 50_000, 50_033, 30_000, 30_033, 30_066) // a duplicate, a late frame, a jump, a reset
        val frames = times.map { randomFrame(r, it) to state(it) }
        val (bytes, enc) = encode(frames)
        val replay = ReplayKit.read(bytes)
        val written = (0 until replay.frameCount).map { replay.time(it) }
        assertEquals(listOf(0L, 33, 66, 100, 50_000, 50_033, 30_000, 30_033, 30_066), written)
        assertEquals(9, enc.frames)
        // Play time never goes backwards: the jump counts 2 s, the reset none.
        val tl = ReplayTimeline(replay)
        assertTrue((1 until replay.frameCount).all { tl.play[it] >= tl.play[it - 1] })
        assertEquals(100 + 2000 + 33 + 0 + 33 + 33L, tl.durationMs)
    }

    @Test fun chunksCoverTwoSecondsAndEachDecodesAlone() {
        val rec = ReplayKit.record("squat", ReplayKit.squatMinute(60))
        assertTrue(rec.chunks in 29..31, "${rec.chunks} chunks for 60 s")
        // Each chunk on its own after the preamble reads as a replay of its own frames.
        val bytes = rec.bytes
        val pre = 8 + ((bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8))
        var pos = pre
        var total = 0
        while (pos < bytes.size) {
            val src = ByteSource(bytes, pos)
            val len = src.u32()
            val one = bytes.copyOfRange(0, pre) + bytes.copyOfRange(pos, pos + 8 + len)
            val r = ReplayKit.read(one)
            assertEquals(0, r.badChunks)
            total += r.frameCount
            pos += 8 + len
        }
        assertEquals(ReplayKit.read(bytes).frameCount, total)
    }

    @Test fun aMinuteOfSquatsAtThirtyFpsStaysUnderTheBudget() {
        for ((noise, cap) in listOf(0.002 to 200, 0.003 to 200, 0.006 to 230)) {
            val rec = ReplayKit.record("squat", ReplayKit.squatMinute(60, fps = 30, noise = noise))
            val kb = rec.bytes.size / 1024.0
            println("motion replay size: 60 s of squats at 30 fps, noise $noise: ${"%.1f".format(kb)} KB")
            assertTrue(kb <= cap, "60 s at noise $noise: $kb KB")
        }
        val fifteen = ReplayKit.record("squat", ReplayKit.squatMinute(60, fps = 15)).bytes.size / 1024.0
        println("motion replay size: 60 s of squats at 15 fps, noise 0.003: ${"%.1f".format(fifteen)} KB")
    }

    @Test fun tenSecondsWithNobodyInFrameIsTiny() {
        val frames = (0 until 300).map { i -> PoseFrame(i * 33L, emptyList(), 640, 480) to state(i * 33L, key = null, tracking = false, side = null) }
        val bytes = encode(frames).first
        // The header (with every threshold, ~2.5 KB with the new coaches) is fixed; the frames themselves take well under 1 KB.
        val frameBytes = bytes.size - ReplayEncoder(header).preamble().size
        assertTrue(frameBytes <= 1024, "$frameBytes B of frames")
        assertTrue(bytes.size <= 4096, "${bytes.size} B")
    }

    @Test fun repsKeepTheirFeatureValuesAsFloats() {
        // The jumping jack counts on a 0–1 openness: tenths of a degree would turn 0.85 into 0.9.
        val frames = (0 until 40).map { i -> randomFrame(Random(i), i * 33L) }
        val event = RepEvent.Rep(1, 100, 1000, 0.21, 0.873)
        val states = frames.mapIndexed { i, f -> state(f.timestampMs, key = 30.0 + i, event = if (i == 31) event else null) }
        val replay = ReplayKit.read(encode(frames.zip(states), ReplayKit.header("jumping_jack")).first)
        val rep = replay.reps.single()
        assertEquals(0.21f, rep.featureMin); assertEquals(0.873f, rep.featureMax)
        assertEquals(31, rep.frameIndex); assertTrue(rep.counted); assertNull(rep.reason)
        assertEquals(100L to 1000L, rep.startMs to rep.endMs)
        // The key angle's range over the attempt's frames (frames 4–30, at 132–990 ms, carry 34°…60°).
        assertEquals(34f, rep.min); assertEquals(60f, rep.max)
    }

    @Test fun cuesAreRecordedOnChangeAndWhenSpoken() {
        val rec = ReplayKit.record("squat", ReplayKit.squats(n = 3, depth = 0.5))
        val replay = ReplayKit.read(rec.bytes)
        fun List<String>.changes() = fold(mutableListOf<String>()) { acc, k -> if (acc.lastOrNull() != k) acc += k; acc }
        val all = replay.events.filterIsInstance<ReplayEvent.CueEvent>().filter { !it.spoken }
        val shown = all.map { it.key }.changes()
        val live = rec.states.map { it.cue?.key.orEmpty() }.changes()
        assertEquals(live, shown)
        // Each chunk restates the shown cue (so a lost chunk can't leave a stale one); the timeline drops the repeats.
        assertTrue(all.size >= rec.chunks, "${all.size} cue records for ${rec.chunks} chunks")
        assertEquals(live, ReplayTimeline(replay).cues.map { it.key })
        val spoken = replay.events.filterIsInstance<ReplayEvent.CueEvent>().filter { it.spoken }.map { it.key }
        assertEquals(rec.states.mapNotNull { it.spoken?.key }, spoken)
        assertTrue(CueKey.GO_LOWER.key in shown)
        assertEquals(3, replay.reps.count { !it.counted && it.reason == NoRepReason.DEPTH })
    }

    @Test fun thresholdsAndHeaderRoundTrip() {
        val h = ReplayKit.header("tree_pose", oneSided = true, holdTargetSec = 30).copy(
            holdSide = "LEFT", thresholds = app.klabs.kinetry.core.coach.CoachThresholds().let { it.copy(squat = it.squat.copy(peak = 95.0)) },
        )
        val replay = ReplayKit.read(encode(emptyList(), h).first)
        assertEquals(h, replay.header)
        assertTrue(replay.complete)
        assertEquals(0, replay.frameCount)
    }

    // ---- damaged files ----

    private val good: ByteArray by lazy { ReplayKit.record("squat", ReplayKit.squats(n = 4)).bytes }

    /** Offsets of each chunk (its length field) in [b]. */
    private fun chunkStarts(b: ByteArray): List<Int> {
        var pos = 8 + ((b[6].toInt() and 0xFF) or ((b[7].toInt() and 0xFF) shl 8))
        val out = mutableListOf<Int>()
        while (pos < b.size) { out += pos; pos += 8 + ByteSource(b, pos).u32() }
        return out
    }

    @Test fun aFileCutMidChunkReadsItsWholeChunks() {
        val starts = chunkStarts(good)
        val cut = good.copyOf(starts[2] + 20)
        val r = ReplayKit.read(cut)
        assertFalse(r.complete)
        val full = ReplayKit.read(good)
        assertTrue(r.frameCount in 1 until full.frameCount)
        assertContentEquals((0 until r.frameCount).map { full.time(it) }, (0 until r.frameCount).map { r.time(it) })
    }

    @Test fun aFlippedByteInsideAChunkLosesOnlyThatChunk() {
        val starts = chunkStarts(good)
        val bad = good.copyOf()
        bad[starts[2] + 8 + 5] = (bad[starts[2] + 8 + 5].toInt() xor 0x5A).toByte()
        val r = ReplayKit.read(bad)
        val full = ReplayKit.read(good)
        assertEquals(1, r.badChunks)
        assertFalse(r.complete)
        // Chunks 1, 2, 4… are all there.
        val lost = ReplayKit.read(good.copyOfRange(0, starts[0]) + good.copyOfRange(starts[2], starts[3])).frameCount
        assertEquals(full.frameCount - lost, r.frameCount)
        assertTrue(r.reps.isNotEmpty())
    }

    @Test fun aCorruptLengthEndsTheReadThere() {
        val starts = chunkStarts(good)
        val bad = good.copyOf()
        bad[starts[2] + 3] = 0x7F
        val r = ReplayKit.read(bad)
        assertFalse(r.complete)
        val two = ReplayKit.read(good.copyOf(starts[2]))
        assertEquals(two.frameCount, r.frameCount)
    }

    @Test fun notAReplayNewerEmptyAndTooLarge() {
        assertIs<ReplayReadResult.Empty>(ReplayReader.read(ByteArray(0)))
        assertIs<ReplayReadResult.NotAReplay>(ReplayReader.read("PK\u0003\u0004 not a replay".toByteArray()))
        val newer = good.copyOf().also { it[4] = 2 }
        assertEquals(ReplayReadResult.NewerFormat(2), ReplayReader.read(newer))
        val longHeader = good.copyOf(40).also { it[6] = 0xFF.toByte(); it[7] = 0x7F }
        assertIs<ReplayReadResult.NotAReplay>(ReplayReader.read(longHeader))
        assertIs<ReplayReadResult.TooLarge>(ReplayReader.read(java.io.ByteArrayInputStream(ByteArray(ReplayFormat.MAX_FILE + 1))))
        val badJson = good.copyOf().also { it[8] = '['.code.toByte() }
        assertIs<ReplayReadResult.NotAReplay>(ReplayReader.read(badJson))
    }

    @Test fun anUnknownRecordIsSkippedByItsLength() {
        val enc = ReplayEncoder(header)
        val body = ByteSink()
        body.u8(0x42); body.varint(3); body.u8(1); body.u8(2); body.u8(3) // a record from a later v1 writer
        val r = Random(5)
        enc.frame(randomFrame(r, 0), state(0))
        val chunk = enc.finish().single()
        val codec = ChunkCodec()
        val bytes = enc.preamble() + codec.deflate(body.toByteArray() + chunk)
        val replay = ReplayKit.read(bytes)
        assertEquals(1, replay.frameCount)
        assertTrue(replay.complete)
    }

    @Test fun aChunkThatInflatesTooFarIsRefused() {
        val zeros = ByteArray(ReplayFormat.MAX_BODY + 10)
        val bytes = ReplayEncoder(header).preamble() + ChunkCodec().deflate(zeros)
        val r = ReplayKit.read(bytes)
        assertEquals(1, r.badChunks)
        assertEquals(0, r.frameCount)
    }

    @Test fun recordingStopsAtTheCapWithATruncatedRecord() {
        val r = Random(3)
        val (bytes, enc) = encode(emptyList()) { e ->
            var t = 0L
            while (e.recording) { e.frame(randomFrame(r, t), state(t)); t += 1000 }
        }
        val replay = ReplayKit.read(bytes)
        assertEquals(ReplayFormat.TRUNC_CAP, replay.truncatedReason)
        assertTrue(replay.complete)
        assertTrue(enc.durationMs <= ReplayFormat.MAX_SET_MS)
        assertTrue(replay.events.last() is ReplayEvent.Truncated)
    }

    @Test fun theEncoderNeverSeesAPicture() {
        // Its only inputs are landmarks and the coach's numbers (privacy by construction).
        val inputs = ReplayEncoder::class.java.declaredMethods.filter { java.lang.reflect.Modifier.isPublic(it.modifiers) }
            .flatMap { it.parameterTypes.toList() }.map { it.name }.toSet()
        assertTrue(inputs.all { it in setOf(PoseFrame::class.java.name, CoachState::class.java.name, "long", "int", "boolean") }, "$inputs")
    }
}
