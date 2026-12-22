package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.HoldPhase
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.Landmark
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import java.io.InputStream

/** Something that happened during the set, after frame [frameIndex] (-1: before the first frame). */
sealed interface ReplayEvent {
    val frameIndex: Int
    val t: Long

    /**
     * An attempt: [index] counts all attempts from 1. [featureMin]/[featureMax] are the rep counter's own
     * values (degrees, or the jumping jack's 0–1 openness); [min]/[max] the key angle's range (NaN when it
     * wasn't seen) and [bottomMs] the frame time of its extreme.
     */
    data class Rep(
        override val frameIndex: Int, override val t: Long, val index: Int, val counted: Boolean, val reason: NoRepReason?,
        val startMs: Long, val endMs: Long, val bottomMs: Long, val featureMin: Float, val featureMax: Float,
        val min: Float, val max: Float, val side: Side?,
    ) : ReplayEvent

    /** The shown cue changed to [key] (empty: none), or ([spoken]) a cue was spoken. */
    data class CueEvent(override val frameIndex: Int, override val t: Long, val spoken: Boolean, val priority: CuePriority?, val key: String) : ReplayEvent

    data class SwitchSides(override val frameIndex: Int, override val t: Long) : ReplayEvent

    data class Truncated(override val frameIndex: Int, override val t: Long, val reason: Int) : ReplayEvent
}

/** The camera from frame [frameIndex] on. */
data class CameraChange(val frameIndex: Int, val width: Int, val height: Int, val front: Boolean)

/**
 * A decoded replay, held compactly (S4: coordinates as shorts, probabilities as bytes): a 30-minute set at
 * 30 fps is about 8 MB. [frame] builds the [PoseFrame] of one frame on demand.
 *
 * @property complete the file ends with its END record (false: the app was killed mid-set, or chunks were lost).
 * @property truncatedReason why recording stopped early (a [ReplayFormat] TRUNC_ code), or 0.
 * @property badChunks chunks skipped because they failed their check.
 */
class Replay internal constructor(
    val header: RecordingHeader,
    val frameCount: Int,
    private val times: LongArray,
    private val bits: ByteArray,
    private val flags: ByteArray,
    private val keys: FloatArray,
    private val holds: IntArray,
    private val xs: ShortArray,
    private val ys: ShortArray,
    private val vis: ByteArray,
    private val pres: ByteArray,
    val cameras: List<CameraChange>,
    val events: List<ReplayEvent>,
    val complete: Boolean,
    val truncatedReason: Int,
    val badChunks: Int,
) {
    private val n = ReplayFormat.N

    fun time(i: Int): Long = times[i]
    fun hasPose(i: Int): Boolean = bits[i].toInt() and ReplayFormat.B_POSE != 0
    fun tracking(i: Int): Boolean = bits[i].toInt() and ReplayFormat.B_TRACKING != 0
    fun ready(i: Int): Boolean = bits[i].toInt() and ReplayFormat.B_READY != 0
    fun framed(i: Int): Boolean = bits[i].toInt() and ReplayFormat.B_FRAMED != 0
    fun side(i: Int): Side? = ReplayEncoder.sideOf((bits[i].toInt() shr 4) and 3)
    fun workingSide(i: Int): Side? = ReplayEncoder.sideOf((bits[i].toInt() shr 6) and 3)
    fun bitsOf(i: Int): Int = bits[i].toInt() and 0xFF

    /** The smoothed key angle as the coach showed it, or null. */
    fun keyAngle(i: Int): Double? = keys[i].takeUnless { it.isNaN() }?.toDouble()

    /** Counted hold seconds (to 0.1 s), or null for a rep exercise. */
    fun holdSeconds(i: Int): Double? = holds[i].takeIf { it >= 0 }?.let { it / 10.0 }

    fun holdPhase(i: Int): HoldPhase? = ((flags[i].toInt() shr 2) and 7).takeIf { it > 0 }?.let { HoldPhase.entries.getOrNull(it - 1) }

    /** Landmark [slot] (of [ReplayFormat.LANDMARKS]) of frame [i]: x, y normalised; NaN without a pose. */
    fun x(i: Int, slot: Int): Float = if (hasPose(i)) xs[i * n + slot] / ReplayFormat.COORD_SCALE.toFloat() else Float.NaN
    fun y(i: Int, slot: Int): Float = if (hasPose(i)) ys[i * n + slot] / ReplayFormat.COORD_SCALE.toFloat() else Float.NaN
    fun visibility(i: Int, slot: Int): Float = if (hasPose(i)) (vis[i * n + slot].toInt() and 0xFF) / ReplayFormat.PROB_SCALE.toFloat() else 0f
    fun presence(i: Int, slot: Int): Float = if (hasPose(i)) (pres[i * n + slot].toInt() and 0xFF) / ReplayFormat.PROB_SCALE.toFloat() else 0f

    /** The camera in use at frame [i]. */
    fun cameraAt(i: Int): CameraChange {
        if (cameras.isEmpty()) return CameraChange(0, header.image.w, header.image.h, header.front)
        var lo = 0
        var hi = cameras.size - 1
        if (cameras[0].frameIndex > i) return cameras[0]
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (cameras[mid].frameIndex <= i) lo = mid else hi = mid - 1
        }
        return cameras[lo]
    }

    /**
     * Frame [i] as the coach got it: 33 landmarks (the 10 face points 1–10 at the nose with visibility and
     * presence 0, z = 0), or none when nobody was seen.
     */
    fun frame(i: Int): PoseFrame {
        val cam = cameraAt(i)
        if (!hasPose(i)) return PoseFrame(times[i], emptyList(), cam.width, cam.height)
        val out = arrayOfNulls<Landmark>(PoseLandmark.COUNT)
        for (s in 0 until n) out[ReplayFormat.LANDMARKS[s]] = Landmark(x(i, s), y(i, s), 0f, visibility(i, s), presence(i, s))
        val nose = out[PoseLandmark.NOSE]!!
        val face = Landmark(nose.x, nose.y, 0f, 0f, 0f)
        for (k in 1..10) out[k] = face
        return PoseFrame(times[i], out.map { it!! }, cam.width, cam.height)
    }

    /** Every frame, in order (for re-running the coach and tests). */
    fun frames(): List<PoseFrame> = List(frameCount) { frame(it) }

    val reps: List<ReplayEvent.Rep> get() = events.filterIsInstance<ReplayEvent.Rep>()
}

/** What [ReplayReader.read] found. */
sealed interface ReplayReadResult {
    data class Ok(val replay: Replay) : ReplayReadResult
    data object Empty : ReplayReadResult
    data object NotAReplay : ReplayReadResult
    data class NewerFormat(val version: Int) : ReplayReadResult
    data object TooLarge : ReplayReadResult
}

/**
 * Reads `.krec` files. A chunk that fails its CRC or doesn't decode is skipped and the rest still read; a
 * cut-off file reads up to its last whole chunk ([Replay.complete] false). A length field that is
 * corrupt ends the read there, since there is no marker to find the next chunk by.
 */
object ReplayReader {
    fun read(input: InputStream, maxBytes: Int = ReplayFormat.MAX_FILE): ReplayReadResult {
        val bytes = readCapped(input, maxBytes) ?: return ReplayReadResult.TooLarge
        return read(bytes)
    }

    fun read(bytes: ByteArray): ReplayReadResult {
        if (bytes.size > ReplayFormat.MAX_FILE) return ReplayReadResult.TooLarge
        if (bytes.isEmpty()) return ReplayReadResult.Empty
        if (bytes.size < 8 || !ReplayFormat.MAGIC.indices.all { bytes[it] == ReplayFormat.MAGIC[it] }) return ReplayReadResult.NotAReplay
        val version = bytes[4].toInt() and 0xFF
        if (version > ReplayFormat.VERSION) return ReplayReadResult.NewerFormat(version)
        if (version != ReplayFormat.VERSION) return ReplayReadResult.NotAReplay
        val src = ByteSource(bytes, 6)
        val headerLen = src.u16()
        if (headerLen > src.remaining) return ReplayReadResult.NotAReplay
        val header = runCatching {
            ReplayFormat.json.decodeFromString(RecordingHeader.serializer(), String(src.bytes(headerLen), Charsets.UTF_8))
        }.getOrNull() ?: return ReplayReadResult.NotAReplay
        val b = Builder(header)
        var bad = 0
        while (src.remaining >= 8) {
            val len = src.u32()
            val crc = src.u32()
            if (len < 0 || len > ReplayFormat.MAX_CHUNK || len > src.remaining) break
            val payload = src.bytes(len)
            if (ChunkCodec.crc32(payload) != crc) { bad++; continue }
            val body = try { ChunkCodec.inflate(payload) } catch (_: ReplayFormatException) { bad++; continue }
            b.mark()
            try {
                b.chunk(body)
            } catch (_: TooManyFrames) {
                // More frames than any set can hold: keep what came before this chunk and stop.
                b.rollback(); bad++
                break
            } catch (_: ReplayFormatException) {
                b.rollback(); bad++
            } catch (_: IllegalArgumentException) {
                b.rollback(); bad++
            }
        }
        return ReplayReadResult.Ok(b.build(bad))
    }

    /** Reads at most [max] bytes; null when the stream holds more. */
    fun readCapped(input: InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            if (out.size() + r > max) return null
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    private class TooManyFrames : RuntimeException()

    private class Builder(val header: RecordingHeader) {
        val n = ReplayFormat.N
        var count = 0
        var times = LongArray(256)
        var bits = ByteArray(256)
        var flags = ByteArray(256)
        var keys = FloatArray(256)
        var holds = IntArray(256)
        var xs = ShortArray(256 * n)
        var ys = ShortArray(256 * n)
        var vis = ByteArray(256 * n)
        var pres = ByteArray(256 * n)
        val cameras = mutableListOf<CameraChange>()
        val events = mutableListOf<ReplayEvent>()
        var complete = false
        var truncated = 0
        private val prev = IntArray(4 * n)
        private val cur = IntArray(4 * n)

        private var mCount = 0
        private var mCameras = 0
        private var mEvents = 0
        private var mComplete = false
        private var mTruncated = 0

        fun mark() {
            mCount = count; mCameras = cameras.size; mEvents = events.size; mComplete = complete; mTruncated = truncated
        }

        fun rollback() {
            count = mCount
            while (cameras.size > mCameras) cameras.removeAt(cameras.size - 1)
            while (events.size > mEvents) events.removeAt(events.size - 1)
            complete = mComplete; truncated = mTruncated
        }

        private fun grow() {
            if (count < times.size) return
            val c = times.size * 2
            times = times.copyOf(c); bits = bits.copyOf(c); flags = flags.copyOf(c); keys = keys.copyOf(c); holds = holds.copyOf(c)
            xs = xs.copyOf(c * n); ys = ys.copyOf(c * n); vis = vis.copyOf(c * n); pres = pres.copyOf(c * n)
        }

        fun chunk(body: ByteArray) {
            val s = ByteSource(body)
            var lastT = Long.MIN_VALUE
            var havePrev = false
            while (s.remaining > 0) {
                val tag = s.u8()
                val len = s.varInt()
                if (len > s.remaining) throw ReplayFormatException("record past the chunk")
                val end = s.pos + len
                val r = ByteSource(body, s.pos, end)
                val at = count - 1
                when (tag) {
                    ReplayFormat.FRAME -> {
                        val dt = r.zz()
                        val t = if (lastT == Long.MIN_VALUE) dt else lastT + dt
                        lastT = t
                        val bt = r.u8()
                        val fl = r.u8()
                        val key = if (fl and ReplayFormat.F_KEY != 0) r.zz() / 10f else Float.NaN
                        val hold = if (fl and ReplayFormat.F_HOLD != 0) r.varInt() else -1
                        val pose = bt and ReplayFormat.B_POSE != 0
                        if (count >= ReplayFormat.MAX_FRAMES) throw TooManyFrames()
                        grow()
                        val i = count
                        if (pose) {
                            val keyframe = fl and ReplayFormat.F_KEYFRAME != 0
                            if (!keyframe && !havePrev) throw ReplayFormatException("delta frame without a keyframe")
                            for (k in cur.indices) cur[k] = if (keyframe) r.zzInt() else prev[k] + r.zzInt()
                            for (j in 0 until n) {
                                val x = cur[j]; val y = cur[n + j]; val v = cur[2 * n + j]; val p = cur[3 * n + j]
                                if (x !in Short.MIN_VALUE..Short.MAX_VALUE || y !in Short.MIN_VALUE..Short.MAX_VALUE || v !in 0..100 || p !in 0..100) {
                                    throw ReplayFormatException("value out of range")
                                }
                                xs[i * n + j] = x.toShort(); ys[i * n + j] = y.toShort()
                                vis[i * n + j] = v.toByte(); pres[i * n + j] = p.toByte()
                            }
                            System.arraycopy(cur, 0, prev, 0, cur.size)
                            havePrev = true
                        }
                        times[i] = t; bits[i] = bt.toByte(); flags[i] = fl.toByte(); keys[i] = key; holds[i] = hold
                        count++
                    }
                    ReplayFormat.REP -> {
                        val t = r.zz(); val idx = r.varInt(); val counted = r.u8() == 1; val why = r.u8()
                        val start = r.zz(); val endMs = r.zz(); val bottom = r.zz()
                        val fmin = r.f32(); val fmax = r.f32(); val min = r.f32(); val max = r.f32()
                        val side = ReplayEncoder.sideOf(r.u8())
                        events += ReplayEvent.Rep(
                            at, t, idx, counted, if (why == 0) null else NoRepReason.entries.getOrNull(why - 1),
                            start, endMs, bottom, fmin, fmax, min, max, side,
                        )
                    }
                    ReplayFormat.CUE -> {
                        val t = r.zz(); val spoken = r.u8() == 1; val pr = r.u8(); val kl = r.u8()
                        val key = String(r.bytes(kl), Charsets.UTF_8)
                        events += ReplayEvent.CueEvent(at, t, spoken, if (pr == 0) null else CuePriority.entries.getOrNull(pr - 1), key)
                    }
                    ReplayFormat.SWITCH_SIDES -> events += ReplayEvent.SwitchSides(at, r.zz())
                    ReplayFormat.CAMERA -> {
                        r.zz() // its time: the next frame's
                        val w = r.varInt(); val h = r.varInt(); val front = r.u8() == 1
                        if (w <= 0 || h <= 0) throw ReplayFormatException("bad image size")
                        val last = cameras.lastOrNull()
                        if (last == null || last.width != w || last.height != h || last.front != front) cameras += CameraChange(count, w, h, front)
                    }
                    ReplayFormat.TRUNCATED -> {
                        val t = r.zz(); val why = r.u8()
                        truncated = why
                        events += ReplayEvent.Truncated(at, t, why)
                    }
                    ReplayFormat.END -> complete = true
                    else -> Unit // A record from a later v1 writer: skipped by its length.
                }
                s.pos = end
            }
        }

        fun build(bad: Int): Replay {
            val c = count
            return Replay(
                header, c, times.copyOf(c), bits.copyOf(c), flags.copyOf(c), keys.copyOf(c), holds.copyOf(c),
                xs.copyOf(c * n), ys.copyOf(c * n), vis.copyOf(c * n), pres.copyOf(c * n),
                cameras.toList(), events.toList(), complete && bad == 0, truncated, bad,
            )
        }
    }
}
