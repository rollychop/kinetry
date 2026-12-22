package app.klabs.kinetry.core.replay

import kotlin.random.Random
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Tester pass: damaged `.krec` files. Whatever the bytes, [ReplayReader] answers (never throws), and what
 * it reads is a part of the original replay: never a frame that wasn't recorded.
 */
class ReplayFuzzTest {
    private val rec by lazy { ReplayKit.record("squat", ReplayKit.squats(n = 8)) }
    private val good: ByteArray by lazy { rec.bytes }
    private val full: Replay by lazy { ReplayKit.read(good) }

    private val headerEnd: Int get() = 8 + ((good[6].toInt() and 0xFF) or ((good[7].toInt() and 0xFF) shl 8))

    private fun chunkStarts(b: ByteArray): List<Int> {
        var pos = 8 + ((b[6].toInt() and 0xFF) or ((b[7].toInt() and 0xFF) shl 8))
        val out = mutableListOf<Int>()
        while (pos < b.size) { out += pos; pos += 8 + ByteSource(b, pos).u32() }
        return out
    }

    /** Reads [b]; any exception is a test failure with [what] in it. */
    private fun safeRead(b: ByteArray, what: String): ReplayReadResult = try {
        ReplayReader.read(b)
    } catch (t: Throwable) {
        fail("$what: reader threw $t")
    }

    /** Every frame of [r] is a frame of the original, in order, with the same time and points. */
    private fun assertSubsequence(r: Replay, what: String) {
        var j = 0
        for (i in 0 until r.frameCount) {
            while (j < full.frameCount && (full.time(j) != r.time(i) || full.bitsOf(j) != r.bitsOf(i))) j++
            assertTrue(j < full.frameCount, "$what: frame $i (t=${r.time(i)}) isn't in the original")
            if (r.hasPose(i)) {
                for (s in 0 until ReplayFormat.N) {
                    assertEquals(full.x(j, s), r.x(i, s), "$what: frame $i x$s")
                    assertEquals(full.y(j, s), r.y(i, s), "$what: frame $i y$s")
                }
            }
            j++
        }
    }

    @Test fun cutAtEveryChunkBoundaryReadsExactlyTheWholeChunksBefore() {
        val starts = chunkStarts(good)
        assertTrue(starts.size >= 5, "${starts.size} chunks")
        var lastFrames = -1
        for ((k, s) in starts.withIndex()) {
            for (cut in listOf(s, s + 1, s + 4, s + 7, s + 8, s + 9)) {
                if (cut > good.size) continue
                val r = safeRead(good.copyOf(cut), "cut at $cut")
                assertIs<ReplayReadResult.Ok>(r, "cut at $cut")
                val replay = r.replay
                assertFalse(replay.complete, "cut at $cut is not complete")
                assertSubsequence(replay, "cut at $cut")
                // A cut chunk is never half-read: the frames are those of the k whole chunks before it.
                if (cut == s) {
                    assertTrue(replay.frameCount >= lastFrames)
                    lastFrames = replay.frameCount
                } else {
                    assertEquals(lastFrames, replay.frameCount, "cut at $cut (chunk $k)")
                }
                assertEquals(0, replay.badChunks, "a cut is not a bad chunk")
            }
        }
        // Cut just after the last byte: the whole file.
        assertTrue(ReplayKit.read(good).complete)
    }

    @Test fun cutAtEveryByteNeverThrowsAndNeverInventsFrames() {
        val step = maxOf(1, good.size / 1500)
        var prevFrames = 0
        for (cut in 0 until good.size step step) {
            val r = safeRead(good.copyOf(cut), "cut at $cut")
            when {
                cut == 0 -> assertIs<ReplayReadResult.Empty>(r)
                cut < headerEnd -> assertIs<ReplayReadResult.NotAReplay>(r, "cut at $cut, inside the header")
                else -> {
                    val replay = (r as ReplayReadResult.Ok).replay
                    assertFalse(replay.complete)
                    assertTrue(replay.frameCount >= prevFrames, "cut at $cut lost frames a shorter cut had")
                    prevFrames = replay.frameCount
                    assertEquals(full.time(0), if (replay.frameCount > 0) replay.time(0) else full.time(0))
                }
            }
        }
    }

    @Test fun randomBitFlipsNeverThrowAndNeverInventFrames() {
        val rnd = Random(20261222)
        repeat(1500) { n ->
            val bad = good.copyOf()
            val flips = 1 + rnd.nextInt(4)
            val at = IntArray(flips) { headerEnd + rnd.nextInt(good.size - headerEnd) }
            for (p in at) bad[p] = (bad[p].toInt() xor (1 shl rnd.nextInt(8))).toByte()
            val what = "flip #$n at ${at.toList()}"
            val r = safeRead(bad, what)
            val replay = (r as? ReplayReadResult.Ok)?.replay ?: fail("$what: $r")
            // CRC-32 catches every flip of up to 3 bits in a payload: a damaged chunk is dropped, not misread.
            assertSubsequence(replay, what)
            assertTrue(replay.frameCount <= full.frameCount)
            if (replay.complete) assertEquals(full.frameCount, replay.frameCount, "$what: complete means nothing lost")
            // Whatever was read can be played and exported.
            val tl = ReplayTimeline(replay)
            tl.markers(); tl.autoFrame(); tl.frameAt(tl.durationMs / 2)
            for (i in 0 until replay.frameCount step 17) replay.frame(i)
        }
    }

    @Test fun randomBytesAnywhereIncludingTheHeaderNeverThrow() {
        val rnd = Random(7)
        repeat(1500) { n ->
            val bad = good.copyOf()
            repeat(1 + rnd.nextInt(6)) { bad[rnd.nextInt(bad.size)] = rnd.nextInt(256).toByte() }
            when (val r = safeRead(bad, "random bytes #$n")) {
                is ReplayReadResult.Ok -> { ReplayTimeline(r.replay).markers(); TuningExport.csv(r.replay) }
                else -> Unit
            }
        }
        repeat(300) { n ->
            val junk = Random(n).nextBytes(Random(n).nextInt(1, 4000))
            safeRead(junk, "junk #$n")
            // Junk behind a real preamble.
            safeRead(good.copyOf(headerEnd) + junk, "preamble + junk #$n")
        }
    }

    @Test fun absurdChunkLengthsEndTheReadThere() {
        val starts = chunkStarts(good)
        val two = ReplayKit.read(good.copyOf(starts[2])).frameCount
        for (len in listOf(-1, Int.MIN_VALUE, Int.MAX_VALUE, ReplayFormat.MAX_CHUNK + 1, good.size, 0)) {
            val bad = good.copyOf()
            val s = ByteSink(); s.u32(len)
            s.toByteArray().copyInto(bad, starts[2])
            val r = (safeRead(bad, "len $len") as ReplayReadResult.Ok).replay
            assertFalse(r.complete, "len $len")
            if (len != 0) assertEquals(two, r.frameCount, "len $len: chunks 1 and 2 only")
        }
    }

    @Test fun aZeroLengthChunkIsBadNotFatal() {
        // len 0 with the CRC of nothing: an empty payload doesn't inflate; the read goes on behind it.
        val starts = chunkStarts(good)
        val empty = ByteSink().apply { u32(0); u32(ChunkCodec.crc32(ByteArray(0))) }.toByteArray()
        val bytes = good.copyOfRange(0, starts[1]) + empty + good.copyOfRange(starts[1], good.size)
        val r = (safeRead(bytes, "empty chunk") as ReplayReadResult.Ok).replay
        assertEquals(full.frameCount, r.frameCount)
        assertEquals(1, r.badChunks)
        assertFalse(r.complete, "a skipped chunk makes the replay partial")
    }

    @Test fun everyVersionByteButOneIsRefused() {
        for (v in 0..255) {
            val b = good.copyOf().also { it[4] = v.toByte() }
            val r = safeRead(b, "version $v")
            when {
                v == ReplayFormat.VERSION -> assertIs<ReplayReadResult.Ok>(r)
                v > ReplayFormat.VERSION -> assertEquals(ReplayReadResult.NewerFormat(v), r)
                else -> assertIs<ReplayReadResult.NotAReplay>(r)
            }
        }
    }

    @Test fun tinyAndEmptyFiles() {
        assertIs<ReplayReadResult.Empty>(safeRead(ByteArray(0), "empty"))
        for (n in 1..8) assertIs<ReplayReadResult.NotAReplay>(safeRead(good.copyOf(n), "first $n bytes"), "first $n bytes")
        // Magic, version and a zero-length header: not a replay (no JSON).
        val noHeader = ReplayFormat.MAGIC + byteArrayOf(1, 0, 0, 0)
        assertIs<ReplayReadResult.NotAReplay>(safeRead(noHeader, "no header"))
        // A preamble with no chunks: an empty, partial replay.
        val r = (safeRead(good.copyOf(headerEnd), "preamble only") as ReplayReadResult.Ok).replay
        assertEquals(0, r.frameCount)
        assertFalse(r.complete)
        val tl = ReplayTimeline(r)
        assertEquals(0, tl.durationMs)
        assertEquals(-1, tl.indexAt(0))
        assertEquals(null, tl.frameAt(0))
        assertEquals(NormRect.FULL, tl.autoFrame())
        assertTrue(tl.markers().isEmpty())
        assertEquals(3, TuningExport.csv(r).trimEnd('\n').split('\n').size, "two comment lines and the column names")
    }

    @Test fun aHeaderMissingRequiredFieldsOrWithWrongTypesIsNotAReplay() {
        for (json in listOf("{}", """{"id":"x"}""", """{"id":1,"exerciseId":"squat","coachId":"squat","kind":"REPS","view":"SIDE"}""", "null", "\"\"", "[1,2]")) {
            val h = json.toByteArray()
            val b = ReplayFormat.MAGIC + byteArrayOf(1, 0, h.size.toByte(), 0) + h
            assertIs<ReplayReadResult.NotAReplay>(safeRead(b, json), json)
        }
        // Unknown header keys from a later writer are fine.
        val h = """{"id":"a","exerciseId":"squat","coachId":"squat","kind":"REPS","view":"SIDE","future":{"x":1}}""".toByteArray()
        assertIs<ReplayReadResult.Ok>(safeRead(ReplayFormat.MAGIC + byteArrayOf(1, 0, h.size.toByte(), 0) + h, "future key"))
    }

    // ---- chunks with a valid CRC but bad records inside (a buggy writer) ----

    private fun chunkOf(body: ByteArray) = ChunkCodec().deflate(body)

    private fun bodies(): List<ByteArray> {
        val starts = chunkStarts(good)
        return starts.map { s ->
            val len = ByteSource(good, s).u32()
            ChunkCodec.inflate(good.copyOfRange(s + 8, s + 8 + len))
        }
    }

    @Test fun aChunkWithAValidCrcButBrokenRecordsIsRolledBackWhole() {
        val b = bodies()
        val pre = good.copyOf(headerEnd)
        val rnd = Random(11)
        val second = ReplayKit.read(pre + chunkOf(b[1]))
        val secondTimes = (0 until second.frameCount).map { second.time(it) }.toSet()
        val keep = (0 until full.frameCount).map { full.time(it) }.filter { it !in secondTimes }
        repeat(400) { n ->
            val victim = b[1].copyOf()
            // Damage one byte inside the second chunk's body, then frame it properly.
            val p = rnd.nextInt(victim.size)
            victim[p] = (victim[p].toInt() xor (1 + rnd.nextInt(255))).toByte()
            val bytes = pre + chunkOf(b[0]) + chunkOf(victim) + b.drop(2).fold(ByteArray(0)) { acc, c -> acc + chunkOf(c) }
            val r = (safeRead(bytes, "body flip #$n at $p") as ReplayReadResult.Ok).replay
            // The damaged chunk may read as other numbers (its CRC is valid) or be dropped, never more:
            // every frame of chunk 1 and of chunks 3… is there, at its time.
            val times = (0 until r.frameCount).map { r.time(it) }.toSet()
            assertTrue(keep.all { it in times }, "body flip #$n at $p lost frames of other chunks")
            assertTrue(r.frameCount <= full.frameCount + second.frameCount, "body flip #$n at $p: ${r.frameCount} frames")
        }
    }

    @Test fun aRecordLongerThanItsChunkOrAHugeVarintIsABadChunk() {
        val pre = good.copyOf(headerEnd)
        val b = bodies()
        val cases = listOf(
            byteArrayOf(ReplayFormat.FRAME.toByte(), 0x7F), // record length past the chunk
            byteArrayOf(ReplayFormat.FRAME.toByte(), -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, 1), // varint too long
            byteArrayOf(ReplayFormat.FRAME.toByte(), -1, -1, -1, -1, 0x0F), // length > Int range
            byteArrayOf(ReplayFormat.FRAME.toByte(), 3, 0, ReplayFormat.B_POSE.toByte(), 0), // delta frame without keyframe
            byteArrayOf(ReplayFormat.CAMERA.toByte(), 4, 0, 0, 0, 0), // zero image size
            byteArrayOf(ReplayFormat.CUE.toByte(), 4, 0, 0, 0, 9), // cue key past its record
            byteArrayOf(ReplayFormat.REP.toByte(), 2, 0, 0), // short REP
        )
        for ((k, junk) in cases.withIndex()) {
            val bytes = pre + chunkOf(b[0]) + chunkOf(junk + b[1]) + b.drop(2).fold(ByteArray(0)) { acc, c -> acc + chunkOf(c) }
            val r = (safeRead(bytes, "case $k") as ReplayReadResult.Ok).replay
            assertEquals(1, r.badChunks, "case $k")
            assertSubsequence(r, "case $k")
            assertEquals(full.frameCount - ReplayKit.read(pre + chunkOf(b[1])).frameCount, r.frameCount, "case $k: only that chunk is lost")
        }
    }

    @Test fun outOfRangePointsInAValidChunkAreRefused() {
        // A keyframe whose x is outside the short range, or visibility over 100: the chunk is bad.
        val pre = good.copyOf(headerEnd)
        for ((plane, v) in listOf(0 to 40_000, 1 to -40_000, 2 to 101, 3 to -1)) {
            val rec = ByteSink()
            rec.zz(0L); rec.u8(ReplayFormat.B_POSE); rec.u8(ReplayFormat.F_KEYFRAME)
            for (p in 0 until 4) for (j in 0 until ReplayFormat.N) rec.zz(if (p == plane && j == 3) v else 50)
            val body = ByteSink().apply { u8(ReplayFormat.FRAME); varint(rec.size); write(rec.toByteArray()) }.toByteArray()
            val r = (safeRead(pre + chunkOf(body), "plane $plane = $v") as ReplayReadResult.Ok).replay
            assertEquals(0, r.frameCount, "plane $plane = $v")
            assertEquals(1, r.badChunks)
        }
    }

    /**
     * A small file can hold far more frames than any real set: a chunk of empty FRAME records (5 bytes each)
     * deflates about 1000:1, and the reader has no cap on frames, so a few hundred KB of damaged or hostile
     * data decodes to millions of frames (~150 bytes each) and runs the phone out of memory on open.
     */
    @Ignore("BUG: ReplayReader has no frame cap; a ~100 KB file inflates to 200k+ frames (OOM on a big one)")
    @Test fun aTinyFileCannotDecodeToMoreFramesThanTheSetCapAllows() {
        val rec = ByteSink().apply { zz(0L); u8(0); u8(0) }.toByteArray()
        val one = ByteSink().apply { u8(ReplayFormat.FRAME); varint(rec.size); write(rec) }.toByteArray()
        val body = ByteSink(ReplayFormat.MAX_BODY)
        while (body.size + one.size <= ReplayFormat.MAX_BODY) body.write(one)
        val chunk = chunkOf(body.toByteArray())
        val bytes = good.copyOf(headerEnd) + chunk + chunk + chunk
        assertTrue(bytes.size < 100_000, "${bytes.size} bytes")
        val r = (safeRead(bytes, "bomb") as ReplayReadResult.Ok).replay
        // 30 minutes at 60 fps is the most a real set can hold.
        val most = (ReplayFormat.MAX_SET_MS / 1000 * 60).toInt()
        assertTrue(r.frameCount <= most, "${r.frameCount} frames from ${bytes.size} bytes")
    }
}
