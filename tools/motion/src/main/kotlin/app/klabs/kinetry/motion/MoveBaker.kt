package app.klabs.kinetry.motion

import app.klabs.kinetry.core.human3d.BakedMove
import app.klabs.kinetry.core.human3d.BodyFrame
import app.klabs.kinetry.core.human3d.H3
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.KMove
import app.klabs.kinetry.core.human3d.Motion3d
import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.human3d.Pose3d
import app.klabs.kinetry.core.human3d.Prop
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Bakes a generator move into a .kmove ([KMove], format 1) for one body: samples the solver densely, fits each joint's
 * global rotation (as a rotation vector about a mean base), the pelvis offset and a held bell as periodic uniform
 * cubic B-splines with the fewest control points that keep the decoded file within [ROT_TOL_DEG] / [POS_TOL_M] of the
 * generator at every check time, and records the contact changes. Deterministic: the same move, body and rig give the
 * same bytes.
 */
object MoveBaker {
    /** Parity targets of the decoded file against the generator (the plan's pre-publish gate: 0.05 deg, 0.1 mm). */
    const val ROT_TOL_DEG = 0.05
    const val POS_TOL_M = 0.0001
    /** Fit samples per loop. */
    const val SAMPLES = 4096
    /** A joint turning with more than this many times the move's acceleration bound is a solver glitch. */
    private const val GLITCH_FACTOR = 10.0
    private const val GLITCH_PAD = 4
    /** A bridge turns within this share of the move's acceleration bound. */
    private const val GLITCH_BRIDGE_ACCEL = 0.8
    private const val GLITCH_MARGIN_S = 0.03
    /** What the fit aims for per channel (the rest is left for the int16 steps and the rotation vector's bend). */
    private const val CH_ROT = 0.012 * Math.PI / 180
    private const val CH_POS = 0.00003
    private val KS = intArrayOf(1, 4, 6, 8, 10, 12, 16, 20, 24, 32, 40, 48, 64, 80, 96, 128, 160, 192, 256, 320, 384, 448, 512)

    class Result(val bytes: ByteArray, val maxRotDeg: Double, val maxPosM: Double, val controlPoints: Int)

    private class Samples(val n: Int) {
        val rot = Array(Pose3d.N) { DoubleArray(9 * n) }
        val root = DoubleArray(3 * n)
        val bell = DoubleArray(12 * n)
    }

    /**
     * The solver glitches a bake may bridge, as "move/variant/joint" (variant: f, f_lod1, m, m_lod1; joint: a logical
     * name). Empty: the generator has none (the female LOD1 push-up family's left arm, P2, was fixed at its source:
     * PlankClip keeps each wrist within its own arm's reach). A glitch not listed fails the bake, so a wrong IK branch
     * in a new move is never smoothed over silently; list one only after looking at it, with the reason here.
     */
    val ALLOWED_BRIDGES: Set<String> = emptySet()

    /** Every glitch of [found] (joint, window) that [allowed] doesn't list for [moveId] on [variant], as "move/variant/joint". */
    internal fun unlisted(moveId: String, variant: String, found: List<Pair<Int, IntRange>>, allowed: Set<String> = ALLOWED_BRIDGES): List<String> =
        found.map { (j, _) -> "$moveId/$variant/${KMesh.LOGICAL[j]}" }.distinct().filter { it !in allowed }

    fun bake(move: Move3d, frame: BodyFrame, rig: String, variant: String, allowed: Set<String> = ALLOWED_BRIDGES): Result {
        require(rig.matches(Regex("[0-9a-f]{64}"))) { "rig hash" }
        val mo = Motion3d(frame)
        val pose = Pose3d()
        val n = SAMPLES
        val s = Samples(n)
        val goblet = move.prop == Prop.GOBLET
        for (i in 0 until n) {
            mo.evaluate(move, move.period * i / n, pose)
            for (j in 0 until Pose3d.N) {
                check(pose.named[j]) { "${move.id}: joint $j turns with its parent (the baked format names every joint)" }
                System.arraycopy(pose.rot, 9 * j, s.rot[j], 9 * i, 9)
            }
            System.arraycopy(pose.root, 0, s.root, 3 * i, 3)
            if (goblet) System.arraycopy(mo.bell, 0, s.bell, 12 * i, 12)
        }
        // a solver's singular instant (a joint spinning far faster than anywhere else in the move, e.g. an arm IK
        // passing through straight on one LOD) is bridged by the shortest turn between its edges: the bake plays it
        // smoothly, and the parity check leaves that window out ([glitches])
        val bridged = repair(move, s.rot, n)
        val bad = unlisted(move.id, variant, bridged, allowed)
        check(bad.isEmpty()) { "${move.id} $variant: solver glitch not on the allow-list (fix the solver, or look at it and list it): ${bad.joinToString()}" }
        // the tracks: every joint, the pelvis, and a held bell (its axes as a rotation, its middle)
        val rotTracks = ArrayList<Pair<Int, DoubleArray>>() // target -> 9n rotation samples
        for (j in 0 until Pose3d.N) rotTracks += j to s.rot[j]
        if (goblet) {
            val br = DoubleArray(9 * n)
            for (i in 0 until n) for (r in 0 until 3) {
                br[9 * i + 3 * r] = s.bell[12 * i + r]; br[9 * i + 3 * r + 1] = s.bell[12 * i + 3 + r]; br[9 * i + 3 * r + 2] = s.bell[12 * i + 6 + r]
            }
            orthonormalCheck(br, n, move.id)
            rotTracks += BakedMove.T_BELL_ROT to br
        }
        val posTracks = ArrayList<Pair<Int, DoubleArray>>()
        posTracks += BakedMove.T_ROOT to s.root
        if (goblet) posTracks += BakedMove.T_BELL_POS to DoubleArray(3 * n) { s.bell[12 * (it / 3) + 9 + it % 3] }

        var rotTol = DoubleArray(BakedMove.T_BELL_POS + 1) { CH_ROT }
        var posTol = DoubleArray(BakedMove.T_BELL_POS + 1) { CH_POS }
        repeat(6) {
            val enc = encode(move, frame, rig, n, rotTracks, posTracks, rotTol, posTol)
            val baked = KMove.read(enc.first, move.id)
            val err = parity(move, frame, baked)
            if (err.worstRot.all { it <= ROT_TOL_DEG } && err.worstPos.all { it <= POS_TOL_M }) {
                return Result(enc.first, err.worstRot.max(), err.worstPos.max(), enc.second)
            }
            rotTol = rotTol.copyOf().also { t -> for (k in t.indices) if (err.worstRot[k] > ROT_TOL_DEG) t[k] /= 2 }
            posTol = posTol.copyOf().also { t -> for (k in t.indices) if (err.worstPos[k] > POS_TOL_M) t[k] /= 2 }
        }
        val enc = encode(move, frame, rig, n, rotTracks, posTracks, rotTol, posTol)
        val err = parity(move, frame, KMove.read(enc.first, move.id))
        error("${move.id}: no fit within the parity targets: rot ${err.worstRot.withIndex().filter { it.value > ROT_TOL_DEG }.map { it.index to it.value }}, pos ${err.worstPos.withIndex().filter { it.value > POS_TOL_M }.map { it.index to it.value }}")
    }

    class Parity(val worstRot: DoubleArray, val worstPos: DoubleArray)

    /**
     * Sample windows (joint, sample range) where the solver's joint turns with an angular acceleration far past the
     * move's own bound (a singular instant, e.g. an arm's IK passing through straight on one LOD: a twitch of a few
     * milliseconds). Real motion stays under [Move3d.maxAccel]; [GLITCH_FACTOR] times it is a solver glitch.
     */
    private fun glitches(move: Move3d, rot: Array<DoubleArray>, n: Int): List<Pair<Int, IntRange>> = glitches(move.id, move.period, move.maxAccel, rot, n)

    internal fun glitches(id: String, period: Double, maxAccel: Double, rot: Array<DoubleArray>, n: Int): List<Pair<Int, IntRange>> {
        val out = ArrayList<Pair<Int, IntRange>>()
        val m = DoubleArray(9); val v = DoubleArray(3)
        val dt = period / n
        val cap = GLITCH_FACTOR * maxAccel
        for (j in 0 until Pose3d.N) {
            // world angular velocity of each step (deg/s), then its change per second
            val w = DoubleArray(3 * n)
            for (i in 0 until n) {
                H3.mulBT(rot[j], 9 * ((i + 1) % n), rot[j], 9 * i, m, 0)
                H3.rotvec(m, 0, v, 0)
                for (k in 0 until 3) w[3 * i + k] = Math.toDegrees(v[k]) / dt
            }
            val flag = BooleanArray(n) { i ->
                val p = 3 * ((i + n - 1) % n)
                val dx = w[3 * i] - w[p]; val dy = w[3 * i + 1] - w[p + 1]; val dz = w[3 * i + 2] - w[p + 2]
                sqrt(dx * dx + dy * dy + dz * dz) / dt > cap
            }
            var i = 0
            while (i < n) {
                if (!flag[i]) { i++; continue }
                var e = i
                while (e + 1 < n && flag[e + 1]) e++
                val lo = i - 1 - GLITCH_PAD; val hi = e + GLITCH_PAD
                check(lo >= 1 && hi <= n - 2) { "$id: a glitch at the loop's wrap" }
                out += j to lo..hi
                i = e + 1
            }
        }
        return out
    }

    /**
     * Bridges every solver glitch of [rot] in place ([glitches], [bridge]): each window grows, about its middle,
     * until the bridge itself turns within [GLITCH_BRIDGE_ACCEL] of the move's acceleration bound (a glitch that is
     * a jump between two IK branches needs room to turn smoothly), at most a quarter of the loop. Returns the final
     * (joint, sample window) list.
     */
    private fun repair(move: Move3d, rot: Array<DoubleArray>, n: Int): List<Pair<Int, IntRange>> {
        val out = ArrayList<Pair<Int, IntRange>>()
        for ((j, w0) in glitches(move, rot, n)) {
            val orig = rot[j].copyOf()
            var lo = w0.first; var hi = w0.last
            while (true) {
                System.arraycopy(orig, 0, rot[j], 0, orig.size)
                bridge(rot[j], n, lo, hi)
                if (peakAccel(rot[j], n, move.period, lo - 2, hi + 2) <= GLITCH_BRIDGE_ACCEL * move.maxAccel) break
                val grow = maxOf(2, (hi - lo) / 4)
                check(hi - lo + 2 * grow < n / 4 && lo - grow >= 2 && hi + grow <= n - 3) { "${move.id}: no smooth bridge for a glitch of ${KMesh.LOGICAL[j]}" }
                lo -= grow; hi += grow
            }
            out += j to lo..hi
        }
        return out
    }

    /** The largest angular acceleration (deg/s^2) of a rotation track over samples [a, b]. */
    private fun peakAccel(r: DoubleArray, n: Int, period: Double, a: Int, b: Int): Double {
        val dt = period / n
        val m = DoubleArray(9); val v0 = DoubleArray(3); val v1 = DoubleArray(3)
        var best = 0.0
        for (i in a..b) {
            val i0 = Math.floorMod(i - 1, n); val i1 = Math.floorMod(i, n); val i2 = Math.floorMod(i + 1, n)
            H3.mulBT(r, 9 * i1, r, 9 * i0, m, 0); H3.rotvec(m, 0, v0, 0)
            H3.mulBT(r, 9 * i2, r, 9 * i1, m, 0); H3.rotvec(m, 0, v1, 0)
            val dx = v1[0] - v0[0]; val dy = v1[1] - v0[1]; val dz = v1[2] - v0[2]
            best = max(best, Math.toDegrees(sqrt(dx * dx + dy * dy + dz * dz)) / (dt * dt))
        }
        return best
    }

    private fun samples(move: Move3d, frame: BodyFrame): Array<DoubleArray> {
        val mo = Motion3d(frame); val pose = Pose3d(); val n = SAMPLES
        val rot = Array(Pose3d.N) { DoubleArray(9 * n) }
        for (i in 0 until n) { mo.evaluate(move, move.period * i / n, pose); for (j in 0 until Pose3d.N) System.arraycopy(pose.rot, 9 * j, rot[j], 9 * i, 9) }
        return rot
    }

    /**
     * Time windows (seconds) where [bake] bridged a solver glitch on this body, widened by [GLITCH_MARGIN_S] (the
     * spline's own reach), for the checks against the generator to leave out: there the bake plays the bridge.
     */
    fun glitchTimes(move: Move3d, frame: BodyFrame): List<ClosedFloatingPointRange<Double>> {
        val dt = move.period / SAMPLES
        return repair(move, samples(move, frame), SAMPLES).map { (_, w) -> w.first * dt - GLITCH_MARGIN_S..w.last * dt + GLITCH_MARGIN_S }
    }

    /** What [bake] bridged, for the report: "joint start-end ms" per window. */
    fun glitchReport(move: Move3d, frame: BodyFrame): List<String> {
        val dt = move.period / SAMPLES
        return repair(move, samples(move, frame), SAMPLES).map { (j, w) -> "%s %.0f-%.0f ms".format(KMesh.LOGICAL[j], w.first * dt * 1000, w.last * dt * 1000) }
    }

    /**
     * Samples a+1 .. b-1 of a rotation track replaced by a cubic (Hermite, in the rotation vector about sample a)
     * that leaves sample a and arrives at sample b with the track's own angular velocities there.
     */
    private fun bridge(r: DoubleArray, n: Int, a: Int, b: Int) {
        val ra = r.copyOfRange(9 * a, 9 * a + 9)
        val rel = DoubleArray(9); val vb = DoubleArray(3); val w0 = DoubleArray(3); val w1 = DoubleArray(3); val st = DoubleArray(9)
        H3.mulTA(ra, 0, r, 9 * b, rel, 0); H3.rotvec(rel, 0, vb, 0)
        // per-sample body-frame steps just outside the window
        H3.mulTA(r, 9 * (a - 1), ra, 0, rel, 0); H3.rotvec(rel, 0, w0, 0)
        H3.mulTA(r, 9 * b, r, 9 * (b + 1), rel, 0); H3.rotvec(rel, 0, w1, 0)
        val span = (b - a).toDouble()
        val v = DoubleArray(3)
        for (i in a + 1 until b) {
            val f = (i - a) / span
            val h10 = f * f * f - 2 * f * f + f; val h01 = -2 * f * f * f + 3 * f * f; val h11 = f * f * f - f * f
            for (k in 0 until 3) v[k] = h10 * span * w0[k] + h01 * vb[k] + h11 * span * w1[k]
            val ang = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            H3.rodrigues(v[0], v[1], v[2], ang, st, 0)
            H3.mul(ra, 0, st, 0, r, 9 * i)
        }
    }

    /**
     * The decoded move against the generator at check times that are none of the fit's samples: [extra] evenly
     * spaced (offset from the fit grid), every key and its neighbours, minus any bridged solver glitch
     * ([glitchTimes]). Per track: the largest joint angle error (degrees) and position error (metres).
     */
    fun parity(move: Move3d, frame: BodyFrame, baked: BakedMove, extra: Int = 1000): Parity {
        val mo = Motion3d(frame)
        val a = Pose3d(); val b = Pose3d()
        val bell = DoubleArray(12)
        val wr = DoubleArray(BakedMove.T_BELL_POS + 1); val wp = DoubleArray(BakedMove.T_BELL_POS + 1)
        val times = ArrayList<Double>()
        for (i in 0 until extra) times += move.period * (i + 0.37) / extra
        for (k in move.keyTimes) for (d in doubleArrayOf(-1e-3, 0.0, 1e-3)) times += ((k + d) % move.period + move.period) % move.period
        val skip = glitchTimes(move, frame)
        times.removeAll { t -> skip.any { t in it } }
        val m = DoubleArray(9)
        for (t in times) {
            mo.evaluate(move, t, a)
            baked.evaluate(t, b, bell)
            for (j in 0 until Pose3d.N) {
                H3.mulTA(a.rot, 9 * j, b.rot, 9 * j, m, 0)
                wr[j] = max(wr[j], angleDeg(m))
            }
            var e = 0.0
            for (k in 0 until 3) e = max(e, abs(a.root[k] - b.root[k]))
            wp[BakedMove.T_ROOT] = max(wp[BakedMove.T_ROOT], e)
            if (move.prop == Prop.GOBLET) {
                val g = mo.bell
                // R_gen^T R_baked with columns = axes: (R^T S)[r][c] = axis_r(gen) . axis_c(baked)
                for (r in 0 until 3) for (c in 0 until 3) m[3 * r + c] = g[3 * r] * bell[3 * c] + g[3 * r + 1] * bell[3 * c + 1] + g[3 * r + 2] * bell[3 * c + 2]
                wr[BakedMove.T_BELL_ROT] = max(wr[BakedMove.T_BELL_ROT], angleDeg(m))
                var ep = 0.0
                for (k in 0 until 3) ep = max(ep, abs(g[9 + k] - bell[9 + k]))
                wp[BakedMove.T_BELL_POS] = max(wp[BakedMove.T_BELL_POS], ep)
            }
        }
        return Parity(wr, wp)
    }

    private fun angleDeg(m: DoubleArray): Double {
        // from the antisymmetric part (accurate for small angles) and the trace
        val sx = m[7] - m[5]; val sy = m[2] - m[6]; val sz = m[3] - m[1]
        val sn = sqrt(sx * sx + sy * sy + sz * sz) / 2
        val c = (m[0] + m[4] + m[8] - 1) / 2
        return Math.toDegrees(kotlin.math.atan2(sn, c))
    }

    private fun orthonormalCheck(r: DoubleArray, n: Int, id: String) {
        val t = DoubleArray(9)
        for (i in 0 until n) {
            H3.mulTA(r, 9 * i, r, 9 * i, t, 0)
            for (a in 0 until 3) for (b in 0 until 3) check(abs(t[3 * a + b] - (if (a == b) 1.0 else 0.0)) < 1e-6) { "$id: the bell's axes are not orthonormal" }
        }
    }

    private class Channel(val k: Int, val lo: Float, val step: Float, val cp: ShortArray)

    /** The file bytes and the total control point count. */
    private fun encode(
        move: Move3d, frame: BodyFrame, rig: String, n: Int,
        rotTracks: List<Pair<Int, DoubleArray>>, posTracks: List<Pair<Int, DoubleArray>>,
        rotTol: DoubleArray, posTol: DoubleArray,
    ): Pair<ByteArray, Int> {
        val out = ByteArrayOutputStream()
        val bb = ByteBuffer.allocate(KMove.MAX_RAW).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 32) bb.put(rig.substring(2 * i, 2 * i + 2).toInt(16).toByte())
        bb.putDouble(move.period); bb.putDouble(move.stillTime())
        bb.put((if (move.staticBalance) 1 else 0).toByte()); bb.put(move.prop.ordinal.toByte())
        bb.putFloat(move.grip.toFloat()); bb.putFloat(move.maxAccel.toFloat())
        val keys = move.keyTimes
        bb.putShort(keys.size.toShort()); for (k in keys) bb.putFloat(k.toFloat())
        val hl = frame.handL; val hr = frame.handR
        val nh = if (hl.size >= 8 && hl.size == hr.size) hl.size else 0
        bb.put(nh.toByte()); for (i in 0 until nh) bb.putDouble(hl[i]); for (i in 0 until nh) bb.putDouble(hr[i])
        val ev = contactEvents(move)
        bb.putShort(ev.size.toShort()); for ((t, bits) in ev) { bb.putFloat(t.toFloat()); bb.putShort(bits.toShort()) }
        bb.put((rotTracks.size + posTracks.size).toByte())
        var total = 0
        val base = DoubleArray(9); val rel = DoubleArray(9); val v = DoubleArray(3)
        for ((target, rs) in rotTracks) {
            meanRotation(rs, n, base)
            val q = quatOf(base)
            // the base as stored (float), so the vectors are fitted about exactly what the app rebuilds
            KMove.quat(q[0].toFloat().toDouble(), q[1].toFloat().toDouble(), q[2].toFloat().toDouble(), q[3].toFloat().toDouble(), base)
            renorm(base)
            val ys = Array(3) { DoubleArray(n) }
            for (i in 0 until n) {
                H3.mulTA(base, 0, rs, 9 * i, rel, 0)
                H3.rotvec(rel, 0, v, 0)
                for (k in 0 until 3) ys[k][i] = v[k]
            }
            bb.put(target.toByte())
            for (k in 0 until 4) bb.putFloat(q[k].toFloat())
            for (k in 0 until 3) { val c = fitOr(ys[k], rotTol[target], "${move.id} track $target axis $k"); total += c.k; put(bb, c) }
        }
        for ((target, ps) in posTracks) {
            bb.put(target.toByte())
            for (k in 0 until 3) { val c = fitOr(DoubleArray(n) { ps[3 * it + k] }, posTol[target], "${move.id} track $target axis $k"); total += c.k; put(bb, c) }
        }
        bb.put("KEND".toByteArray(Charsets.ISO_8859_1))
        val raw = ByteArray(bb.position()).also { bb.flip(); bb.get(it) }
        out.write("KMOV".toByteArray(Charsets.ISO_8859_1))
        val h = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN).putShort(KMove.FORMAT.toShort()).putInt(raw.size)
        out.write(h.array())
        out.write(raw)
        val bytes = out.toByteArray()
        check(bytes.size <= KMove.MAX_FILE) { "${move.id}: ${bytes.size} B over the cap" }
        return bytes to total
    }

    private fun put(bb: ByteBuffer, c: Channel) {
        bb.putShort(c.k.toShort()); bb.putFloat(c.lo); bb.putFloat(c.step)
        for (x in c.cp) bb.putShort(x)
    }

    private fun fitOr(y: DoubleArray, tol: Double, what: String): Channel =
        try { fit(y, tol) } catch (e: IllegalStateException) { throw IllegalStateException("$what: ${e.message}", e) }

    /**
     * The fewest control points ([KS]) whose quantized periodic spline stays within [tol] of every sample; if none
     * does (a corner in the solver's output, e.g. a clamp), the closest one, and the move's parity check decides.
     */
    private fun fit(y: DoubleArray, tol: Double): Channel {
        val n = y.size
        var mn = Double.MAX_VALUE; var mx = -Double.MAX_VALUE
        for (x in y) { if (x < mn) mn = x; if (x > mx) mx = x }
        var best: Channel? = null; var bestErr = Double.MAX_VALUE
        for (k in KS) {
            if (k > n / 4) break
            val c = if (k == 1) doubleArrayOf((mn + mx) / 2) else lsq(y, k)
            val ch = quantize(c)
            val e = maxErr(y, ch)
            if (e <= tol) return ch
            if (e < bestErr) { bestErr = e; best = ch }
        }
        return best!!
    }

    private fun quantize(c: DoubleArray): Channel {
        var mn = Double.MAX_VALUE; var mx = -Double.MAX_VALUE
        for (x in c) { if (x < mn) mn = x; if (x > mx) mx = x }
        val lo = ((mn + mx) / 2).toFloat()
        val step = if (mx > mn) ((mx - mn) / 65000.0).toFloat() else 0f
        val cp = ShortArray(c.size) { i -> if (step == 0f) 0 else ((c[i] - lo) / step).roundToInt().coerceIn(-32767, 32767).toShort() }
        return Channel(c.size, lo, step, cp)
    }

    private fun value(ch: Channel, u: Double): Double {
        val k = ch.k
        if (k == 1) return ch.lo + ch.step.toDouble() * ch.cp[0]
        val x = u * k
        val fi = floor(x); val f = x - fi; val i = fi.toInt()
        val f2 = f * f; val f3 = f2 * f
        val w = doubleArrayOf((1 - f) * (1 - f) * (1 - f) / 6, (3 * f3 - 6 * f2 + 4) / 6, (-3 * f3 + 3 * f2 + 3 * f + 1) / 6, f3 / 6)
        var s = 0.0
        for (j in 0 until 4) s += w[j] * (ch.lo + ch.step.toDouble() * ch.cp[Math.floorMod(i - 1 + j, k)])
        return s
    }

    private fun maxErr(y: DoubleArray, ch: Channel): Double {
        var e = 0.0
        for (i in y.indices) e = max(e, abs(value(ch, i.toDouble() / y.size) - y[i]))
        return e
    }

    /** Least-squares periodic cubic B-spline with [k] control points through samples at u = i / n. */
    private fun lsq(y: DoubleArray, k: Int): DoubleArray {
        val n = y.size
        val a = Array(k) { DoubleArray(k) }
        val rhs = DoubleArray(k)
        val w = DoubleArray(4); val idx = IntArray(4)
        for (s in 0 until n) {
            val x = s.toDouble() / n * k
            val fi = floor(x); val f = x - fi; val i = fi.toInt()
            val f2 = f * f; val f3 = f2 * f
            w[0] = (1 - f) * (1 - f) * (1 - f) / 6; w[1] = (3 * f3 - 6 * f2 + 4) / 6; w[2] = (-3 * f3 + 3 * f2 + 3 * f + 1) / 6; w[3] = f3 / 6
            for (j in 0 until 4) idx[j] = Math.floorMod(i - 1 + j, k)
            for (p in 0 until 4) {
                rhs[idx[p]] += w[p] * y[s]
                for (q in 0 until 4) a[idx[p]][idx[q]] += w[p] * w[q]
            }
        }
        for (i in 0 until k) a[i][i] += 1e-12
        // Cholesky
        val l = Array(k) { DoubleArray(k) }
        for (i in 0 until k) {
            for (j in 0..i) {
                var sum = a[i][j]
                for (p in 0 until j) sum -= l[i][p] * l[j][p]
                if (i == j) l[i][i] = sqrt(max(sum, 1e-300)) else l[i][j] = sum / l[j][j]
            }
        }
        val z = DoubleArray(k)
        for (i in 0 until k) { var sum = rhs[i]; for (p in 0 until i) sum -= l[i][p] * z[p]; z[i] = sum / l[i][i] }
        val c = DoubleArray(k)
        for (i in k - 1 downTo 0) { var sum = z[i]; for (p in i + 1 until k) sum -= l[p][i] * c[p]; c[i] = sum / l[i][i] }
        return c
    }

    /** The contact changes over one loop: (time, bits) at every change, found to 1e-6 s; one event when none change. */
    fun contactEvents(move: Move3d): List<Pair<Double, Int>> {
        val n = 20000
        val p = move.period
        val out = ArrayList<Pair<Double, Int>>()
        var prev = move.contacts(0.0)
        for (i in 1..n) {
            val t = p * i / n
            val c = move.contacts(if (i == n) 0.0 else t)
            if (c != prev) {
                var lo = p * (i - 1) / n; var hi = t
                repeat(40) { val mid = (lo + hi) / 2; if (move.contacts(mid) == prev) lo = mid else hi = mid }
                if (hi < p) out += hi to c
                prev = c
            }
        }
        if (out.isEmpty()) return listOf(0.0 to move.contacts(0.0))
        // the state at time 0 is the last change's (the loop wraps); add a start event if the first change is later
        val sorted = out.sortedBy { it.first }
        if (sorted.first().first > 0.0 && sorted.last().second != move.contacts(0.0)) return listOf(0.0 to move.contacts(0.0)) + sorted
        return sorted
    }

    /** The chordal mean of the rotations (projected back onto SO(3)), as a start that keeps every vector short. */
    private fun meanRotation(rs: DoubleArray, n: Int, out: DoubleArray) {
        val acc = DoubleArray(9)
        for (i in 0 until n) for (k in 0 until 9) acc[k] += rs[9 * i + k]
        // nearest rotation: polar decomposition by Newton iterations (acc is well conditioned for a smooth loop)
        var x = acc.copyOf()
        val nrm = sqrt(x.sumOf { it * it } / 3)
        for (k in 0 until 9) x[k] /= nrm
        val inv = DoubleArray(9)
        repeat(30) {
            invT(x, inv)
            x = DoubleArray(9) { (x[it] + inv[it]) / 2 }
        }
        System.arraycopy(x, 0, out, 0, 9)
        renorm(out)
    }

    private fun invT(m: DoubleArray, out: DoubleArray) {
        // inverse transpose = cofactor / det
        val c = DoubleArray(9)
        c[0] = m[4] * m[8] - m[5] * m[7]; c[1] = m[5] * m[6] - m[3] * m[8]; c[2] = m[3] * m[7] - m[4] * m[6]
        c[3] = m[2] * m[7] - m[1] * m[8]; c[4] = m[0] * m[8] - m[2] * m[6]; c[5] = m[1] * m[6] - m[0] * m[7]
        c[6] = m[1] * m[5] - m[2] * m[4]; c[7] = m[2] * m[3] - m[0] * m[5]; c[8] = m[0] * m[4] - m[1] * m[3]
        val det = m[0] * c[0] + m[1] * c[1] + m[2] * c[2]
        for (k in 0 until 9) out[k] = c[k] / det
    }

    private fun renorm(m: DoubleArray) {
        val q = quatOf(m)
        KMove.quat(q[0], q[1], q[2], q[3], m)
    }

    /** Unit quaternion (w, x, y, z) of a rotation, w >= 0. */
    fun quatOf(m: DoubleArray): DoubleArray {
        val tr = m[0] + m[4] + m[8]
        val q = DoubleArray(4)
        if (tr > 0) {
            val s = sqrt(tr + 1.0) * 2
            q[0] = 0.25 * s; q[1] = (m[7] - m[5]) / s; q[2] = (m[2] - m[6]) / s; q[3] = (m[3] - m[1]) / s
        } else if (m[0] > m[4] && m[0] > m[8]) {
            val s = sqrt(1.0 + m[0] - m[4] - m[8]) * 2
            q[0] = (m[7] - m[5]) / s; q[1] = 0.25 * s; q[2] = (m[1] + m[3]) / s; q[3] = (m[2] + m[6]) / s
        } else if (m[4] > m[8]) {
            val s = sqrt(1.0 + m[4] - m[0] - m[8]) * 2
            q[0] = (m[2] - m[6]) / s; q[1] = (m[1] + m[3]) / s; q[2] = 0.25 * s; q[3] = (m[5] + m[7]) / s
        } else {
            val s = sqrt(1.0 + m[8] - m[0] - m[4]) * 2
            q[0] = (m[3] - m[1]) / s; q[1] = (m[2] + m[6]) / s; q[2] = (m[5] + m[7]) / s; q[3] = 0.25 * s
        }
        val l = sqrt(q.sumOf { it * it })
        for (k in 0 until 4) q[k] /= l
        if (q[0] < 0) for (k in 0 until 4) q[k] = -q[k]
        return q
    }
}
