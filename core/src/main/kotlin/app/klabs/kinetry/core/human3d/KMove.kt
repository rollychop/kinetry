package app.klabs.kinetry.core.human3d

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * A baked 3D move (packs P2, reviews/3d-packs-plan.md §5): the generator in tools/motion (the solvers that used to
 * ship in the app) is sampled in CI and fitted as smooth loops, so the app only plays numbers. Each joint's global
 * rotation is a base rotation times the rotation vector of a periodic uniform cubic B-spline (C2, closes on itself at
 * the period), the pelvis offset and a held bell's place likewise. Evaluating allocates nothing; the same time
 * always gives the same pose. Read by [KMove.read], which checks every value before anything plays.
 */
class BakedMove internal constructor(
    id: String,
    period: Double,
    private val still: Double,
    private val keys: DoubleArray,
    override val prop: Prop,
    override val grip: Double,
    override val maxAccel: Double,
    override val staticBalance: Boolean,
    /** Each hand's profile at rest (the body's, baked with the move): where a held handle sits ([BodyDeformer.prepareGrip]). */
    val handL: List<Double>,
    val handR: List<Double>,
    /** SHA-256 of the body LOD's .kmesh the move was baked for (one file per body per LOD); it plays on that mesh only. */
    val rig: String,
    private val eventTimes: DoubleArray,
    private val eventBits: IntArray,
    private val tracks: Array<Track>,
) : Move3d(id, period) {
    override val keyTimes: DoubleArray get() = keys.copyOf()
    override fun stillTime(): Double = still

    override fun contacts(time: Double): Int {
        if (eventBits.isEmpty()) return 0
        val t = wrap(time)
        var bits = eventBits[eventBits.size - 1]
        for (i in eventTimes.indices) { if (eventTimes[i] <= t) bits = eventBits[i] else break }
        return bits
    }

    private val v = DoubleArray(3)
    private val r = DoubleArray(18)

    /** The pose at [time] (looping) into [out], and a held bell's axes and middle (x, y, z axes then the middle, 3 each) into [bell]. */
    fun evaluate(time: Double, out: Pose3d, bell: DoubleArray) {
        out.clear()
        val u = wrap(time) / period
        for (tr in tracks) {
            for (k in 0 until 3) v[k] = tr.ch[k].at(u)
            when {
                tr.target < Pose3d.N -> { rot(tr, r); out.set(tr.target, r, 0) }
                tr.target == T_ROOT -> { out.root[0] = v[0]; out.root[1] = v[1]; out.root[2] = v[2] }
                tr.target == T_BELL_ROT -> { rot(tr, r); for (k in 0 until 3) { bell[k] = r[3 * k]; bell[3 + k] = r[3 * k + 1]; bell[6 + k] = r[3 * k + 2] } }
                tr.target == T_BELL_POS -> { bell[9] = v[0]; bell[10] = v[1]; bell[11] = v[2] }
            }
        }
    }

    /** base * exp(v) into out[0..8]. */
    private fun rot(tr: Track, out: DoubleArray) {
        val a = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        H3.rodrigues(v[0], v[1], v[2], a, r, 9)
        H3.mul(tr.base, 0, r, 9, out, 0)
    }

    private fun wrap(t: Double): Double { val x = t % period; return if (x < 0) x + period else x }

    internal class Track(val target: Int, val base: DoubleArray, val ch: Array<Channel>)

    /** A periodic uniform cubic B-spline over u in [0, 1): [n] control points, value = lo + step * cp. */
    internal class Channel(val cp: DoubleArray) {
        val n = cp.size
        fun at(u: Double): Double {
            if (n == 1) return cp[0]
            val x = u * n
            val fi = floor(x)
            val f = x - fi
            val i = fi.toInt()
            val f2 = f * f; val f3 = f2 * f
            val b0 = (1 - f) * (1 - f) * (1 - f) / 6
            val b1 = (3 * f3 - 6 * f2 + 4) / 6
            val b2 = (-3 * f3 + 3 * f2 + 3 * f + 1) / 6
            val b3 = f3 / 6
            return b0 * cp[Math.floorMod(i - 1, n)] + b1 * cp[Math.floorMod(i, n)] + b2 * cp[Math.floorMod(i + 1, n)] + b3 * cp[Math.floorMod(i + 2, n)]
        }
    }

    companion object {
        /** Track targets: 0 until [Pose3d.N] a joint's global rotation, then the pelvis offset and a held bell. */
        const val T_ROOT = 32
        const val T_BELL_ROT = 33
        const val T_BELL_POS = 34
    }
}

class KMoveFormatException(msg: String) : Exception(msg)

/**
 * The .kmove file (format 1), little-endian: 'KMOV', u16 format, u32 length of the rest, then (stored as is, so the
 * same bake always gives the same bytes): rig SHA-256 (32 B); f64 period, f64 still time; u8 flags (1 = static balance); u8 prop ([Prop] ordinal);
 * f32 grip, f32 maxAccel; u16 key count, f32 key times; u8 hand profile length (0 or 8..16), f64 left and right
 * profiles; u16 contact event count, (f32 time, u16 contact bits) each, times rising; u8 track count, each: u8 target
 * ([BakedMove.T_ROOT] ...), for a rotation target f32 base quaternion (w, x, y, z), then 3 channels: u16 control
 * point count K, f32 lo, f32 step, i16 control points (value = lo + step * cp); 'KEND'. Everything is checked
 * against the caps here before a move plays; a file that fails is refused (the exercise keeps its drawing).
 */
object KMove {
    const val FORMAT = 1
    const val MAX_FILE = 64 * 1024
    const val MAX_RAW = MAX_FILE - 10
    const val MAX_K = 512
    const val MAX_CHANNELS = 96
    const val MAX_KEYS = 64
    const val MAX_EVENTS = 64
    private const val MAX_TRACKS = 32
    /** The largest pelvis offset or bell position a file may hold (m): every move plays in place, about the body. */
    const val MAX_OFFSET_M = 5.0

    fun read(bytes: ByteArray, id: String): BakedMove {
        if (bytes.size < 10 || bytes.size > MAX_FILE) fail("size ${bytes.size}")
        val h = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (String(ByteArray(4).also { h.get(it) }, Charsets.ISO_8859_1) != "KMOV") fail("not a .kmove")
        val format = h.short.toInt() and 0xffff
        if (format != FORMAT) fail("format $format")
        val rawLen = h.int
        if (rawLen !in 64..MAX_RAW || rawLen != bytes.size - 10) fail("raw length $rawLen")
        return parse(ByteBuffer.wrap(bytes, 10, rawLen).slice().order(ByteOrder.LITTLE_ENDIAN), id)
    }

    private fun parse(b: ByteBuffer, id: String): BakedMove {
        try {
            val rig = ByteArray(32).also { b.get(it) }.joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val period = b.double; val still = b.double
            if (!period.isFinite() || period < 0.5 || period > 60.0) fail("period $period")
            if (!still.isFinite() || still < 0 || still > period) fail("still time")
            val flags = b.get().toInt() and 0xff
            if (flags and 1.inv() != 0) fail("flags")
            val propIx = b.get().toInt() and 0xff
            val prop = Prop.entries.getOrNull(propIx) ?: fail("prop $propIx")
            val grip = b.float.toDouble(); val maxAccel = b.float.toDouble()
            if (!grip.isFinite() || grip < 0 || grip > 1) fail("grip")
            if (!maxAccel.isFinite() || maxAccel <= 0 || maxAccel > 1e6) fail("maxAccel")
            val nk = b.short.toInt() and 0xffff
            if (nk > MAX_KEYS) fail("keys $nk")
            val keys = DoubleArray(nk) { b.float.toDouble().also { k -> if (!k.isFinite() || k < 0 || k > period) fail("key time") } }
            val nh = b.get().toInt() and 0xff
            if (nh != 0 && nh !in 8..16) fail("hand profile $nh")
            fun hand() = List(nh) { b.double.also { x -> if (!x.isFinite() || abs(x) > 10) fail("hand profile value") } }
            val hl = hand(); val hr = hand()
            val ne = b.short.toInt() and 0xffff
            if (ne > MAX_EVENTS) fail("events $ne")
            val et = DoubleArray(ne); val eb = IntArray(ne)
            for (i in 0 until ne) {
                et[i] = b.float.toDouble(); eb[i] = b.short.toInt() and 0xffff
                if (!et[i].isFinite() || et[i] < 0 || et[i] >= period || (i > 0 && et[i] <= et[i - 1])) fail("event times")
            }
            val nt = b.get().toInt() and 0xff
            if (nt > MAX_TRACKS) fail("tracks $nt")
            val seen = HashSet<Int>()
            var channels = 0
            val tracks = Array(nt) {
                val target = b.get().toInt() and 0xff
                if (target >= Pose3d.N && target !in BakedMove.T_ROOT..BakedMove.T_BELL_POS) fail("track target $target")
                if (!seen.add(target)) fail("track $target twice")
                val base = DoubleArray(9)
                if (target < Pose3d.N || target == BakedMove.T_BELL_ROT) {
                    val w = b.float.toDouble(); val x = b.float.toDouble(); val y = b.float.toDouble(); val z = b.float.toDouble()
                    val n = sqrt(w * w + x * x + y * y + z * z)
                    if (!n.isFinite() || abs(n - 1) > 1e-4) fail("base rotation of track $target")
                    quat(w / n, x / n, y / n, z / n, base)
                }
                BakedMove.Track(target, base, Array(3) {
                    val k = b.short.toInt() and 0xffff
                    if (k !in 1..MAX_K) fail("control points $k")
                    if (++channels > MAX_CHANNELS) fail("channels")
                    val lo = b.float.toDouble(); val step = b.float.toDouble()
                    if (!lo.isFinite() || !step.isFinite() || abs(lo) > 100 || step < 0 || step > 1) fail("channel range")
                    val cp = DoubleArray(k) { lo + step * b.short }
                    if (target < Pose3d.N || target == BakedMove.T_BELL_ROT) for (c in cp) if (abs(c) > 3.0) fail("rotation too large")
                    // the pelvis offset and a held bell stay near the body (P2 review: the int16 steps reach 33 km)
                    else for (c in cp) if (abs(c) > MAX_OFFSET_M) fail("offset too large")
                    BakedMove.Channel(cp)
                })
            }
            for (j in 0 until Pose3d.N) if (j !in seen) fail("joint $j missing")
            if (BakedMove.T_ROOT !in seen) fail("pelvis track missing")
            val bell = BakedMove.T_BELL_ROT in seen
            if (bell != (BakedMove.T_BELL_POS in seen) || bell != (prop == Prop.GOBLET)) fail("bell tracks")
            if (prop != Prop.NONE && nh < 8) fail("a held prop needs the hand profiles")
            if (String(ByteArray(4).also { b.get(it) }, Charsets.ISO_8859_1) != "KEND" || b.hasRemaining()) fail("no end marker")
            return BakedMove(id, period, still, keys, prop, grip, maxAccel, flags and 1 != 0, hl, hr, rig, et, eb, tracks)
        } catch (e: java.nio.BufferUnderflowException) {
            fail("truncated")
        }
    }

    /** Unit quaternion (w, x, y, z) to a row-major rotation matrix. */
    fun quat(w: Double, x: Double, y: Double, z: Double, out: DoubleArray, o: Int = 0) {
        out[o] = 1 - 2 * (y * y + z * z); out[o + 1] = 2 * (x * y - w * z); out[o + 2] = 2 * (x * z + w * y)
        out[o + 3] = 2 * (x * y + w * z); out[o + 4] = 1 - 2 * (x * x + z * z); out[o + 5] = 2 * (y * z - w * x)
        out[o + 6] = 2 * (x * z - w * y); out[o + 7] = 2 * (y * z + w * x); out[o + 8] = 1 - 2 * (x * x + y * y)
    }

    private fun fail(msg: String): Nothing = throw KMoveFormatException("kmove: $msg")
}
