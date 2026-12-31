package app.klabs.kinetry.core.human3d

import org.junit.Test
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * R12 motion metrics, the definition of "smooth correct", on both bodies and every squat-family clip. Runs on the
 * body-frame fixtures, so no packs are needed.
 */
class MotionTest {
    private val bodies = listOf("f", "m").associateWith { BodyFrameTest.load(it) }
    /** The same bodies made mirror-symmetric: the solver's own left/right symmetry (R12, <= 1 deg). */
    private val symmetric = bodies.mapKeys { "${it.key}-sym" }.mapValues { it.value.symmetrized() }

    private class Run(val frame: BodyFrame) {
        val motion = Motion3d(frame)
        val skel = frame.skeleton()
        val pose = Pose3d()
        val m = DoubleArray(12 * skel.boneCount)
        val j = DoubleArray(3 * Pose3d.N)
        fun at(c: Clip3d, t: Double) { motion.evaluate(c, t, pose); skel.pose(pose, m, j) }
    }

    /** Sole points of foot [sd] in the world after [Run.at] (the foot bone's matrix on the rest sole). */
    private fun solePoints(r: Run, sd: Int): List<DoubleArray> {
        val sole = if (sd == 0) r.frame.soleL else r.frame.soleR
        val y = if (sd == 0) r.frame.soleYL else r.frame.soleYR
        val b = r.skel.logicalBone[if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R]
        return sole.chunked(2).map { (x, z) ->
            val o = 12 * b
            doubleArrayOf(
                r.m[o] * x + r.m[o + 1] * y + r.m[o + 2] * z + r.m[o + 3],
                r.m[o + 4] * x + r.m[o + 5] * y + r.m[o + 6] * z + r.m[o + 7],
                r.m[o + 8] * x + r.m[o + 9] * y + r.m[o + 10] * z + r.m[o + 11],
            )
        }
    }

    @Test
    fun formAndContactHoldEveryFrame() {
        val fails = ArrayList<String>()
        fun check(ok: Boolean, msg: String) { if (!ok) fails += msg }
        for ((sx, frame) in bodies + symmetric) for (clip in SquatClips.ALL) {
            val r = Run(frame)
            val n = 600
            var minMargin = 1e9; var slide = 0.0; var minY = 1e9; var maxY0 = -1e9
            var maxKnee = 0.0; var maxDorsi = 0.0; var maxHip = 0.0; var maxOffPlane = 0.0; var maxFront = 0.0; var minFront = 1e9; var asym = 0.0
            var bottomT = 0.0; var bottomKnee = -1.0; var roll = 0.0
            r.at(clip, 0.0)
            val start = (0..1).flatMap { solePoints(r, it) }
            for (i in 0 until n) {
                val t = clip.period * i / n
                r.at(clip, t)
                val mo = r.motion
                minMargin = min(minMargin, mo.comMargin)
                roll = max(roll, abs(mo.pelvisRoll))
                val pts = (0..1).flatMap { solePoints(r, it) }
                for ((p, q) in pts.zip(start)) {
                    slide = max(slide, sqrt((p[0] - q[0]) * (p[0] - q[0]) + (p[1] - q[1]) * (p[1] - q[1]) + (p[2] - q[2]) * (p[2] - q[2])))
                    minY = min(minY, p[1])
                }
                maxY0 = max(maxY0, pts.minOf { it[1] })
                for (sd in 0..1) {
                    maxKnee = max(maxKnee, mo.kneeAngle(sd)); maxDorsi = max(maxDorsi, mo.dorsiflexion(sd))
                    maxHip = max(maxHip, mo.hipFlexion(sd)); maxOffPlane = max(maxOffPlane, mo.kneeOffPlane(sd))
                    maxFront = max(maxFront, mo.kneeFrontOffset(sd))
                    // valgus is judged in flexion; a straight leg in a wide stance sits inside the hip-toe line
                    if (mo.kneeAngle(sd) >= 45) minFront = min(minFront, mo.kneeFrontOffset(sd))
                }
                asym = max(asym, abs(mo.kneeAngle(0) - mo.kneeAngle(1)))
                asym = max(asym, abs(mo.dorsiflexion(0) - mo.dorsiflexion(1)))
                asym = max(asym, abs(mo.hipFlexion(0) - mo.hipFlexion(1)))
                asym = max(asym, abs(mo.thighBelowParallel(0) - mo.thighBelowParallel(1)))
                if (mo.kneeAngle(0) > bottomKnee) { bottomKnee = mo.kneeAngle(0); bottomT = t }
            }
            r.at(clip, bottomT)
            val mo = r.motion
            val thigh = (mo.thighBelowParallel(0) + mo.thighBelowParallel(1)) / 2
            val lean = mo.trunkLean()
            val lim = clip.limits
            println(
                "motion $sx ${clip.id}: CoM margin ${"%.1f".format(minMargin * 100)} cm, slide ${"%.3f".format(slide * 1e3)} mm, " +
                    "sole min y ${"%.2f".format(minY * 1e3)} / max ${"%.2f".format(maxY0 * 1e3)} mm, knee ${"%.1f".format(maxKnee)}, " +
                    "dorsi ${"%.1f".format(maxDorsi)}, hip ${"%.1f".format(maxHip)}, knee off leg plane ${"%.1f".format(maxOffPlane * 1e3)} mm " +
                    "(front view ${"%.1f".format(minFront * 1e3)}..${"%.1f".format(maxFront * 1e3)} mm, + = outside), L/R ${"%.3f".format(asym)} deg (pelvis roll ${"%.2f".format(roll)}), bottom: thigh ${"%.1f".format(thigh)} " +
                    "below parallel, lean ${"%.1f".format(lean)}",
            )
            val id = "$sx ${clip.id}"
            check(minMargin >= 0.02, "$id: CoM only ${minMargin * 100} cm inside the support")
            check(slide < 0.002, "$id: foot slide ${slide * 1e3} mm")
            check(minY > -0.002, "$id: sole ${minY * 1e3} mm under the floor")
            check(maxY0 < 0.002, "$id: heel/sole lifted ${maxY0 * 1e3} mm")
            check(maxKnee <= lim.maxKnee, "$id: knee $maxKnee")
            check(maxDorsi <= lim.maxDorsiflexion, "$id: dorsiflexion $maxDorsi")
            check(maxHip <= lim.maxHipFlexion, "$id: hip flexion $maxHip")
            check(maxOffPlane <= 0.02, "$id: knee ${maxOffPlane * 1e3} mm off the hip-ankle-2nd-toe plane")
            check(minFront >= -0.02, "$id: knee ${-minFront * 1e3} mm inside the hip-2nd-toe line (valgus)")
            // R12 symmetry on the mirror-symmetric bodies; the real bodies' legs differ by up to ~1 cm (female: left
            // leg shorter, its sole 9.5 mm up at rest), which the pelvis roll takes up
            if (sx.endsWith("-sym")) check(asym <= 1.0 && roll < 0.01, "$id: left/right differ by $asym deg, roll $roll")
            else check(asym <= 2.0 && roll <= 4.5, "$id: left/right differ by $asym deg, pelvis roll $roll deg")
            check(thigh in lim.thighBelowParallel, "$id: thigh $thigh below parallel at the bottom")
            check(lean in lim.leanAtBottom, "$id: trunk lean $lean at the bottom")
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /** Spatial angular velocity (deg/s, world vector) of every joint's global rotation from t0 to t1. */
    private fun omega(r: Run, c: Clip3d, t0: Double, t1: Double): DoubleArray {
        val g0 = DoubleArray(9 * Pose3d.N); val out = DoubleArray(3 * Pose3d.N)
        r.at(c, t0); System.arraycopy(r.motion.globals, 0, g0, 0, g0.size)
        r.at(c, t1)
        val rel = DoubleArray(9); val rv = DoubleArray(3)
        for (j in 0 until Pose3d.N) {
            H3.mulBT(r.motion.globals, 9 * j, g0, 9 * j, rel, 0)
            H3.rotvec(rel, 0, rv, 0)
            for (k in 0 until 3) out[3 * j + k] = Math.toDegrees(rv[k]) / (t1 - t0)
        }
        return out
    }

    @Test
    fun angularVelocityIsContinuousAtKeysAndTheLoopWrapAndAccelerationIsBounded() {
        val h = 1e-4
        for ((sx, frame) in bodies) for (clip in SquatClips.ALL) {
            val r = Run(frame)
            var jump = 0.0
            for (tk in clip.keyTimes + doubleArrayOf(0.0, clip.period)) {
                val wm = omega(r, clip, tk - h, tk)
                val wp = omega(r, clip, tk, tk + h)
                for (j in 0 until Pose3d.N) {
                    val dx = wp[3 * j] - wm[3 * j]; val dy = wp[3 * j + 1] - wm[3 * j + 1]; val dz = wp[3 * j + 2] - wm[3 * j + 2]
                    jump = max(jump, sqrt(dx * dx + dy * dy + dz * dz))
                }
            }
            // acceleration over the loop at 240 Hz
            val dt = 1.0 / 240
            var acc = 0.0; var vmax = 0.0
            var prev = omega(r, clip, -dt, 0.0)
            var t = 0.0
            while (t < clip.period) {
                val w = omega(r, clip, t, t + dt)
                for (j in 0 until Pose3d.N) {
                    val dx = w[3 * j] - prev[3 * j]; val dy = w[3 * j + 1] - prev[3 * j + 1]; val dz = w[3 * j + 2] - prev[3 * j + 2]
                    acc = max(acc, sqrt(dx * dx + dy * dy + dz * dz) / dt)
                    vmax = max(vmax, sqrt(w[3 * j] * w[3 * j] + w[3 * j + 1] * w[3 * j + 1] + w[3 * j + 2] * w[3 * j + 2]))
                }
                prev = w
                t += dt
            }
            println("smooth $sx ${clip.id}: velocity jump at keys/wrap ${"%.3f".format(jump)} deg/s, max speed ${"%.0f".format(vmax)} deg/s, max accel ${"%.0f".format(acc)} deg/s^2")
            assertTrue(jump < 2.0, "$sx ${clip.id}: angular velocity jumps $jump deg/s at a key or the wrap")
            assertTrue(acc < MAX_ACCEL, "$sx ${clip.id}: angular acceleration $acc deg/s^2")
        }
    }

    @Test
    fun loopHasNoPopAndPosesAreDeterministic() {
        for ((sx, frame) in bodies) for (clip in SquatClips.ALL) {
            val r = Run(frame)
            r.at(clip, clip.period - 1e-6)
            val end = r.j.copyOf()
            r.at(clip, 0.0)
            var pop = 0.0
            for (i in end.indices) pop = max(pop, abs(end[i] - r.j[i]))
            assertTrue(pop < 1e-5, "$sx ${clip.id}: loop pop ${pop * 1e3} mm")
            // the same time gives the same pose after visiting others
            r.at(clip, 1.234); val a = r.m.copyOf()
            r.at(clip, 3.0); r.at(clip, 0.2); r.at(clip, 1.234)
            for (i in a.indices) assertEquals(a[i], r.m[i], 0.0)
            // the skeleton's FK agrees with the motion layer's own joints
            var gap = 0.0
            for (i in r.j.indices) gap = max(gap, abs(r.j[i] - r.motion.joints[i]))
            assertTrue(gap < 1e-9, "$sx ${clip.id}: skeleton vs motion joints $gap")
        }
    }

    @Test
    fun perFramePathAllocatesNothing() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val r = Run(bodies.getValue("f"))
        val clip = SquatClips.GOBLET
        for (i in 0 until 2000) r.at(clip, i * 0.01) // warm up (JIT)
        val tid = Thread.currentThread().id
        val before = bean.getThreadAllocatedBytes(tid)
        for (i in 0 until 1000) r.at(clip, i * 0.0137)
        val used = bean.getThreadAllocatedBytes(tid) - before
        println("allocation: $used bytes over 1000 frames (motion + skeleton)")
        assertTrue(used < 4096, "per-frame path allocated $used bytes over 1000 frames")
    }

    companion object {
        /** deg/s^2 for any joint's global rotation (the clips measure 250-510). */
        const val MAX_ACCEL = 800.0
    }
}
