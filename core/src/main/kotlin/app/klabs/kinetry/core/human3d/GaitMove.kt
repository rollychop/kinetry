package app.klabs.kinetry.core.human3d

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Walk and easy jog (M3 batch 5) from the Bath averages ([GaitClip]: Carter et al. 2024, CC BY 4.0; the credit must
 * show wherever these play). Played in place, as on a treadmill: the ground moves back under the body at the
 * clip's belt speed ([Motion3d.groundShift] says how far), so a stance foot moves back with it and never slides on
 * it. Joint angles (pelvis, trunk, arms) come from the data; each foot follows the data's path in the air and rolls
 * heel to ball on the moving ground in stance; the legs reach their feet by IK.
 */
class GaitMove(val gait: GaitClip, val arms: GaitArms = GaitArms()) : Move3d(gait.id, gait.stride) {
    override val keyTimes: DoubleArray = doubleArrayOf(0.0, gait.toeOffR * gait.stride, gait.strikeL * gait.stride, gait.toeOffL * gait.stride)
    /** Mid-stance of the right foot. */
    override fun stillTime(): Double = 0.25 * gait.toeOffR * gait.stride
    override val credit: String get() = gait.credit
    override val staticBalance: Boolean get() = false
    /**
     * The smoothness bound: 3x the largest joint-angle acceleration in the source curves themselves (walk about 8100,
     * jog about 12000 deg/s^2 at the foot), since a segment's global turn adds up the chain above it.
     */
    override val maxAccel: Double by lazy {
        var best = 0.0
        val dt = gait.stride / 100
        for (ch in gait.channels) {
            if (!(ch.contains("flex") || ch.contains("pitch") || ch.contains("abd") || ch.contains("pelvis_") && !ch.endsWith("height") && !ch.endsWith("sway") && !ch.endsWith("fore"))) continue
            for (i in 0 until 100) {
                val t = i * dt
                best = maxOf(best, kotlin.math.abs(gait.at(ch, t + dt) - 2 * gait.at(ch, t) + gait.at(ch, t - dt)) / (dt * dt))
            }
        }
        3 * best
    }

    /** The hands' finger curl ([GaitArms.grip]). */
    override val grip: Double get() = arms.grip

    /** Each shoulder's mean flexion over the stride (the swing is scaled about it). */
    internal val flexMean = DoubleArray(2).also { m ->
        for (sd in 0 until 2) { var sum = 0.0; for (i in 0 until 100) sum += gait.at(if (sd == 0) "shoulder_flex_l" else "shoulder_flex_r", gait.stride * i / 100); m[sd] = sum / 100 }
    }

    override fun contacts(time: Double): Int =
        (if (gait.leftContact(time)) FOOT_L else 0) or (if (gait.rightContact(time)) FOOT_R else 0)

    companion object {
        /**
         * The two clips (the data ships in the app's resources: human3d/gait-<id>.json; [Moves3d.forExercise] hands out
         * a [Move3dRef] that loads one off the main thread). The walk's arms: elbows a little straighter than the
         * averages (a relaxed brisk walk; the markers' elbow reads high), a little more room from the hips, palms
         * toward the thighs, a soft half curl. The jog's: loose fists, palms in, a little more swing.
         */
        val WALK: GaitMove by lazy { GaitMove(GaitClip.load("walk"), GaitArms(elbowScale = 0.7, abdAdd = 5.0, pronation = 25.0, grip = 0.35)) }
        val JOG: GaitMove by lazy { GaitMove(GaitClip.load("jog"), GaitArms(swingScale = 1.35, pronation = 30.0, grip = 0.8)) }
    }
}

/**
 * Poses a [GaitMove] (allocation-free per frame after its first). The first frame solves the whole cycle once
 * ([prepare]): the per-moment solver below (stance feet on the moving ground, swing on the data's leg, the heel-up
 * toe chain) gives the targets, then the pelvis ([fitPelvis], with the feet's plants and the belt speed) and the
 * feet ([fitFeet]) are fitted as smooth loops ([PSpline], C2) over the whole cycle; frames play those loops.
 */
internal class GaitSolver(private val mo: Motion3d) {
    private val rest = mo.rest
    private val joints = mo.joints
    private val globals = mo.globals
    private var prepared: GaitMove? = null
    private var legScale = 0.0
    private var beltSpeed = 0.0 // m/s, ground moving back under the body
    private var pitchFlat = 0.0
    private var pelvisY0 = 0.0
    private val yaw = DoubleArray(18)
    /** Per side, rest: heel point (x, y, z on the sole), toe tip, toe joint, ankle. */
    private val heel = DoubleArray(6); private val tip = DoubleArray(6)
    /** Per side: stance start/end (seconds; end may pass the stride), and the flat moment (heel -> ball pivot). */
    private val ts = DoubleArray(2); private val te = DoubleArray(2); private val tf = DoubleArray(2)
    /** Per side: ground z of the heel at strike, and the side placement while planted. */
    private val zStrike = DoubleArray(2); private val xPlant = DoubleArray(2)
    /** Per side: the ankle at strike (x, z), the pitch then; the ball (toe joint) where the flat foot puts it. */
    private val xA = DoubleArray(2); private val zA = DoubleArray(2); private val pS = DoubleArray(2)
    private val xB = DoubleArray(2); private val yB = DoubleArray(2); private val zB = DoubleArray(2)
    /**
     * Per side, 4 each: the swing's residual at toe-off and at the next strike, and their rates: how far the stance leg's
     * knee (radians, from its hip-to-ankle length) and the hip-to-ankle line's direction (a rotation vector) are off the
     * data's leg. Kept as angles so a near-straight knee never takes a length error as a big bend.
     */
    private val rTo = DoubleArray(8); private val rvTo = DoubleArray(8); private val rHs = DoubleArray(8); private val rvHs = DoubleArray(8)
    private val res = DoubleArray(8)
    /** Per side: the foot's pitch this frame (degrees, toe up +); its residual (stance geometry less data) at toe-off and its rate. */
    private val pNow = DoubleArray(2); private val pTo = DoubleArray(2); private val pvTo = DoubleArray(2)
    /** Per side: the ball under a heel-up foot (where the toes are planted) this frame, and the rest ankle-to-ball length. */
    private val ballNow = DoubleArray(6); private val lf = DoubleArray(2)
    /** Per side: heel-off (the data's foot pitches past [HEEL_OFF] toes down after the flat moment); the foot turns on its ball from here. */
    private val th = DoubleArray(2)
    /** Per side: the toe bone's pitch this frame (degrees from flat, chain), its toe-off value and rate. */
    private val qNow = DoubleArray(2); private val qTo = DoubleArray(2); private val qvTo = DoubleArray(2)
    private val sf = DoubleArray(3)
    /** The data's mean anterior pelvis tilt (degrees; its tilt channel is a deviation from it), fitted in [prepare]. */
    private var tilt0 = 0.0
    /** The pelvis at its data place, and where [placePelvis] puts it. */
    private val nom = DoubleArray(3); private val pel = DoubleArray(3)
    /** Per side: hip from the pelvis joint; the data's knee and ankle from the hip (FK on our leg). */
    private val hip = DoubleArray(6); private val fkK = DoubleArray(6); private val fkA = DoubleArray(6)
    private val ballBuf = DoubleArray(3)
    private val s = DoubleArray(52)
    private val o = DoubleArray(18) // per side foot rotation
    private val tmp = DoubleArray(18)
    private val ank = DoubleArray(6)
    private var lowerBy = 0.0

    fun evaluate(c: GaitMove, t: Double, out: Pose3d) {
        if (prepared !== c) prepare(c)
        val x = ((t % c.period) + c.period) % c.period
        mo.groundShift = beltSpeed * x
        mo.footPitch[0] = 0.0; mo.footPitch[1] = 0.0
        mo.ikMiss = 0.0
        pose(c, x)
        mo.computeCom(0.0, Prop.NONE, jointFeet = true)
        mo.comMargin = 0.0
        mo.emit(out)
    }

    private fun g(c: GaitMove, n: String, t: Double) = c.gait.at(n, t)

    private fun pose(c: GaitMove, t: Double) {
        if (feetFit) { fittedLegs(c, t); arms(c, t); return }
        legs(c, t)
        // swing feet: the data's own leg (FK) from the placed hip, plus the stance join's residual fading out and the
        // next one fading in, lifted where the foot would touch the floor
        for (sd in 0 until 2) if (!phaseIn(t, ts[sd], te[sd])) swingAnkle(c, sd, t)
        for (sd in 0 until 2) {
            val o4 = if (sd == 0) 0 else 4
            // the knee bends where the data's leg bends it: the FK knee (its part across the hip-ankle line) is the pole
            val ax = fkA[3 * sd]; val ay = fkA[3 * sd + 1]; val az = fkA[3 * sd + 2]
            val kx = fkK[3 * sd]; val ky = fkK[3 * sd + 1]; val kz = fkK[3 * sd + 2]
            val f = (kx * ax + ky * ay + kz * az) / (ax * ax + ay * ay + az * az)
            mo.legTo(
                sd, ank[3 * sd], ank[3 * sd + 1], ank[3 * sd + 2],
                kx - f * ax + 1e-3 * yaw[9 * sd + 2], ky - f * ay, kz - f * az + 1e-3 * yaw[9 * sd + 8],
            )
            H3.copy9(o, 9 * sd, globals, 9 * (Motion3d.ANKLE_L + o4))
            toe(c, sd, t)
            mo.fk(Motion3d.TOE_L + o4)
        }
        arms(c, t)
    }

    /**
     * The played legs: the pelvis on its fitted loop, each ankle, foot pitch and toe pitch on theirs ([fitFeet]: the
     * solver's stance and swing, smoothed over the whole cycle), the knee bending as the data's leg bends it.
     */
    private fun fittedLegs(c: GaitMove, t: Double) {
        nominal(c, t)
        pelvisAt(t)
        joints[0] = pel[0]; joints[1] = pel[1]; joints[2] = pel[2]
        for (j in UPPER) mo.fk(j)
        for (sd in 0 until 2) {
            val o4 = if (sd == 0) 0 else 4
            val ax = fkA[3 * sd]; val ay = fkA[3 * sd + 1]; val az = fkA[3 * sd + 2]
            val kx = fkK[3 * sd]; val ky = fkK[3 * sd + 1]; val kz = fkK[3 * sd + 2]
            val f = (kx * ax + ky * ay + kz * az) / (ax * ax + ay * ay + az * az)
            mo.legTo(
                sd, footCurve(sd, 0, t), footCurve(sd, 1, t), footCurve(sd, 2, t),
                kx - f * ax + 1e-3 * yaw[9 * sd + 2], ky - f * ay, kz - f * az + 1e-3 * yaw[9 * sd + 8],
            )
            rotFoot(sd, footCurve(sd, 3, t), o, 9 * sd)
            H3.copy9(o, 9 * sd, globals, 9 * (Motion3d.ANKLE_L + o4))
            rotFoot(sd, footCurve(sd, 4, t), s, 36)
            H3.copy9(s, 36, globals, 9 * (Motion3d.TOE_L + o4))
            mo.fk(Motion3d.TOE_L + o4)
        }
    }

    private fun arms(c: GaitMove, t: Double) {
        for (sd in 0 until 2) {
            val a = if (sd == 0) 0 else 4
            val n = if (sd == 0) 0 else 1
            val arm = c.arms
            mo.flexNow = c.flexMean[n] + arm.swingScale * (g(c, SHF[n], t) - c.flexMean[n])
            mo.abdNow = g(c, SHA[n], t) + arm.abdAdd
            mo.elbowNow = arm.elbowScale * g(c, ELB[n], t)
            mo.supNow = -arm.pronation
            mo.fk(Motion3d.ARM_L + a)
            mo.armAngles(sd)
            mo.fk(Motion3d.ELBOW_L + a)
            mo.hand(sd)
            mo.fk(Motion3d.WRIST_L + a)
        }
    }

    /**
     * The trunk and pelvis from the data, both legs' FK from the data's hip and knee angles ([fkK], [fkA]: knee and
     * ankle from the hip), the stance feet on the moving ground ([ank]) and the pelvis placed ([placePelvis]) so each
     * stance leg keeps the data's hip-to-ankle length: the knee angle then is the data's, and the hip's differs only by
     * how far the planted foot sits off the data's line from the hip.
     */
    private fun legs(c: GaitMove, t: Double, exclude: Int = -1) {
        nominal(c, t)
        for (sd in 0 until 2) foot(c, sd, t)
        // once fitted ([fitPelvis]), the pelvis follows its smooth loop: no jolt from a foot's phase change
        if (pelvisFit && exclude < 0) pelvisAt(t) else placePelvis(c, t, exclude)
        joints[0] = pel[0]; joints[1] = pel[1]; joints[2] = pel[2]
        for (j in UPPER) mo.fk(j)
        for (sd in 0 until 2) if (onBall(sd, t)) ballAnkle(c, sd, t)
    }

    /** The trunk and pelvis turned as the data has them, the pelvis at its data place ([nom]), the hips ([hip], from it) and both legs' FK. */
    private fun nominal(c: GaitMove, t: Double) {
        val L = legScale
        // pelvis: data deviations round our own posture plus the data's mean forward tilt ([tilt0]); tilt about +X
        // (anterior +), obliquity about +Z (left up +), rotation about -Y (left forward +)
        val tilt = g(c, "pelvis_tilt", t) * H3.DEG; val obl = g(c, "pelvis_obliquity", t) * H3.DEG; val rot = g(c, "pelvis_rotation", t) * H3.DEG
        rotYZX(-rot, obl, tilt + tilt0 * H3.DEG, globals, 9 * Motion3d.PELVIS)
        val lean = g(c, "trunk_lean", t) * H3.DEG; val side = g(c, "trunk_side", t) * H3.DEG
        val thr = g(c, "thorax_rotation", t) * H3.DEG
        // the low back takes half the pelvis's mean tilt, so the bend shares two joints
        rotYZX(-(rot + 0.35 * thr), 0.35 * side, 0.4 * lean + 0.5 * tilt0 * H3.DEG, globals, 9 * Motion3d.SPINE1)
        rotYZX(-(rot + 0.7 * thr), 0.7 * side, 0.75 * lean, globals, 9 * Motion3d.SPINE2)
        rotYZX(-(rot + thr), side, lean, globals, 9 * Motion3d.SPINE3)
        // neck and head bring the gaze back level and forward
        rotYZX(-0.4 * (rot + thr), 0.3 * side, 0.3 * lean, globals, 9 * Motion3d.NECK)
        rotYZX(0.0, 0.0, 0.0, globals, 9 * Motion3d.HEAD)
        H3.copy9(globals, 9 * Motion3d.SPINE3, globals, 9 * Motion3d.CLAV_L); H3.copy9(globals, 9 * Motion3d.SPINE3, globals, 9 * Motion3d.CLAV_R)
        mo.pelvisTilt = tilt
        nom[0] = rest[0] + g(c, "pelvis_sway", t) * L
        nom[1] = pelvisY0 + g(c, "pelvis_height", t) * L
        nom[2] = rest[2] + g(c, "pelvis_fore", t) * L
        joints[0] = nom[0]; joints[1] = nom[1]; joints[2] = nom[2]
        mo.fk(Motion3d.HIP_L); mo.fk(Motion3d.HIP_R)
        for (sd in 0 until 2) {
            val hj = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
            for (k in 0 until 3) hip[3 * sd + k] = joints[3 * hj + k] - joints[k]
            legFk(c, sd, t)
        }
    }

    /**
     * The data's leg for side [sd] at [t] in the posed pelvis: the thigh from hip flexion (forward +) and abduction
     * (out +), the shank bent back by the knee flexion, in the pelvis's sagittal plane (the knee points ahead; the feet
     * turn out below the ankle, [TOE_OUT]).
     */
    private fun legFk(c: GaitMove, sd: Int, t: Double) {
        val sg = if (sd == 0) 1.0 else -1.0
        val flex = g(c, HIP_FLEX[sd], t) * H3.DEG; val abd = g(c, HIP_ABD[sd], t) * H3.DEG; val knee = g(c, KNEE_FLEX[sd], t) * H3.DEG
        val ab = sg * abd
        val ca = cos(ab); val sa = sin(ab)
        val p = 9 * Motion3d.PELVIS
        for (seg in 0 until 2) {
            val a = if (seg == 0) flex else flex - knee
            // Rx(-a) (0, -1, 0) = (0, -cos a, sin a); then Rz(ab); then the pelvis
            val y0 = -cos(a); val z2 = sin(a)
            val x2 = -sa * y0; val y1 = ca * y0
            val wx = globals[p] * x2 + globals[p + 1] * y1 + globals[p + 2] * z2
            val wy = globals[p + 3] * x2 + globals[p + 4] * y1 + globals[p + 5] * z2
            val wz = globals[p + 6] * x2 + globals[p + 7] * y1 + globals[p + 8] * z2
            if (seg == 0) {
                fkK[3 * sd] = mo.lt[sd] * wx; fkK[3 * sd + 1] = mo.lt[sd] * wy; fkK[3 * sd + 2] = mo.lt[sd] * wz
            } else {
                fkA[3 * sd] = fkK[3 * sd] + mo.ls[sd] * wx; fkA[3 * sd + 1] = fkK[3 * sd + 1] + mo.ls[sd] * wy; fkA[3 * sd + 2] = fkK[3 * sd + 2] + mo.ls[sd] * wz
            }
        }
    }

    /** How much a stance leg's length counts in the pelvis placement: eased out before toe-off. */
    private fun weight(sd: Int, t: Double): Double =
        if (!phaseIn(t, ts[sd], te[sd])) 0.0 else smoother(phase(te[sd] - t) / (RAMP * prepared!!.period))

    /** Before the strike, over [RAMP]: 0 at its start, 1 at the strike (the arriving leg's length is eased in, [placePelvis]). */
    private fun arriving(sd: Int, t: Double): Double {
        if (phaseIn(t, ts[sd], te[sd])) return 0.0
        val before = phase(ts[sd] - t); val r = RAMP * prepared!!.period
        return if (before < r) smoother(1 - before / r) else 0.0
    }

    /**
     * The pelvis ([pel]) nearest its data place ([nom]) where each stance leg reaches its planted foot at the data's
     * leg: a heel-down foot's ankle at the data's hip-to-ankle length; a heel-up foot's ball one foot-length from the
     * data's ankle (blended in after the flat moment). Least squares, weighted ([weight]), a few Gauss-Newton steps
     * from [nom] (deterministic).
     */
    private fun placePelvis(c: GaitMove, t: Double, exclude: Int = -1) {
        pel[0] = nom[0]; pel[1] = nom[1]; pel[2] = nom[2]
        // terms: target point q (less the hip offset and the pelvis), radius, weight
        var n = 0
        for (sd in 0 until 2) {
            val w = weight(sd, t)
            if (w == 0.0 || sd == exclude) continue
            val fx = fkA[3 * sd]; val fy = fkA[3 * sd + 1]; val fz = fkA[3 * sd + 2]
            val b = if (onBall(sd, t)) ballAt(sd, t) else 0.0
            // heel up, the toe-tip chain takes the ankle to the data's leg: the leg lets go of the pelvis as it does
            if (b < 1.0) term(n++, ank[3 * sd] - hip[3 * sd], ank[3 * sd + 1] - hip[3 * sd + 1], ank[3 * sd + 2] - hip[3 * sd + 2], sqrt(fx * fx + fy * fy + fz * fz), w * (1 - b))
        }
        solve(n)
        // an arriving leg: its ankle where the stance formula will have it (carried back on the moving ground), at
        // a length eased from where the pelvis leaves it now to the data's at the strike, so the landing knee moves at
        // the data's speed and the pelvis takes the change smoothly
        var m = n
        for (sd in 0 until 2) {
            val sg = arriving(sd, t)
            if (sg == 0.0 || sd == exclude) continue
            val fx = fkA[3 * sd]; val fy = fkA[3 * sd + 1]; val fz = fkA[3 * sd + 2]
            stanceAt(sd, t, maxOf(g(c, PITCH[sd], t) - pitchFlat, 0.0), true, sf, 0, extrapolate = true)
            val qx = sf[0] - hip[3 * sd] - pel[0]; val qy = sf[1] - hip[3 * sd + 1] - pel[1]; val qz = sf[2] - hip[3 * sd + 2] - pel[2]
            val fl = sqrt(fx * fx + fy * fy + fz * fz)
            val free = sqrt(qx * qx + qy * qy + qz * qz) - fl
            term(m++, sf[0] - hip[3 * sd], sf[1] - hip[3 * sd + 1], sf[2] - hip[3 * sd + 2], fl + (1 - sg) * free, 1.0)
        }
        if (m > n) solve(m)
    }

    /** Gauss-Newton on the first [n] terms from [pel]: normal equations (sum w u u^T + lam I) d = sum w r u - lam (pel - nom). */
    private fun solve(n: Int) {
        if (n == 0) return
        for (it in 0 until GN_STEPS) {
            var a00 = PULL; var a01 = 0.0; var a02 = 0.0; var a11 = PULL; var a12 = 0.0; var a22 = PULL
            var b0 = -PULL * (pel[0] - nom[0]); var b1 = -PULL * (pel[1] - nom[1]); var b2 = -PULL * (pel[2] - nom[2])
            for (i in 0 until n) {
                val w = tw[i]
                val qx = tq[4 * i] - pel[0]; val qy = tq[4 * i + 1] - pel[1]; val qz = tq[4 * i + 2] - pel[2]
                val dq = sqrt(qx * qx + qy * qy + qz * qz)
                val r = dq - tq[4 * i + 3]
                val ux = qx / dq; val uy = qy / dq; val uz = qz / dq
                a00 += w * ux * ux; a01 += w * ux * uy; a02 += w * ux * uz; a11 += w * uy * uy; a12 += w * uy * uz; a22 += w * uz * uz
                b0 += w * r * ux; b1 += w * r * uy; b2 += w * r * uz
            }
            val c00 = a11 * a22 - a12 * a12; val c01 = a02 * a12 - a01 * a22; val c02 = a01 * a12 - a02 * a11
            val det = a00 * c00 + a01 * c01 + a02 * c02
            val c11 = a00 * a22 - a02 * a02; val c12 = a01 * a02 - a00 * a12; val c22 = a00 * a11 - a01 * a01
            pel[0] += (c00 * b0 + c01 * b1 + c02 * b2) / det
            pel[1] += (c01 * b0 + c11 * b1 + c12 * b2) / det
            pel[2] += (c02 * b0 + c12 * b1 + c22 * b2) / det
        }
    }
    private val tq = DoubleArray(24); private val tw = DoubleArray(6)
    /** Per term: its leg, and the time since that leg's strike (negative before it), for the plant and belt unknowns. */
    private val termSide = IntArray(6); private val termSince = DoubleArray(6)
    /** Per term: the data's hip-to-ankle vector. */
    private val tf3 = DoubleArray(18)
    /** The least belt speed (m/s): the data's own speed on our leg less [SPEED_SLACK]. */
    private var minBelt = 0.0
    /** The pelvis's offset from [nom] as a smooth loop ([PSpline], [MP] coefficients per axis), once [pelvisFit]. */
    private val pc = DoubleArray(3 * MP); private var pelvisFit = false
    /** Per side the ankle (x, y, z), the foot's and the toes' pitch (degrees) as smooth loops ([MF] each), once [feetFit]. */
    private val fc = DoubleArray(2 * 5 * MF); private var feetFit = false
    private val bw = DoubleArray(4)

    private fun pelvisAt(t: Double) { val p = prepared!!.period; for (k in 0 until 3) pel[k] = nom[k] + PSpline.eval(pc, k * MP, MP, p, t, bw) }
    private fun footCurve(sd: Int, ch: Int, t: Double) = PSpline.eval(fc, (5 * sd + ch) * MF, MF, prepared!!.period, t, bw)
    private fun term(i: Int, x: Double, y: Double, z: Double, radius: Double, w: Double) {
        tq[4 * i] = x; tq[4 * i + 1] = y; tq[4 * i + 2] = z; tq[4 * i + 3] = radius; tw[i] = w
    }

    /** out = Ry(y) Rz(z) Rx(x). */
    private fun rotYZX(y: Double, z: Double, x: Double, out: DoubleArray, oo: Int) {
        H3.rodrigues(0.0, 1.0, 0.0, y, s, 0); H3.rodrigues(0.0, 0.0, 1.0, z, s, 9); H3.rodrigues(1.0, 0.0, 0.0, x, s, 18)
        H3.mul(s, 0, s, 9, s, 27); H3.mul(s, 27, s, 18, out, oo)
    }

    /**
     * Foot [sd]'s pitch ([pNow]) and rotation (into [o]) and, in stance, its ankle on the moving ground (into [ank]) at
     * stride time [t]; a heel-up foot is turned again round its ball once the pelvis is placed ([ballAnkle]).
     */
    private fun foot(c: GaitMove, sd: Int, t: Double) {
        val inStance = phaseIn(t, ts[sd], te[sd])
        val p = if (inStance) relPitch(c, sd, t) else relPitch(c, sd, t) + pitchResidual(sd, t)
        pNow[sd] = p
        if (inStance) stanceAnkle(c, sd, t, p, ank, 3 * sd)
        rotFoot(sd, p, o, 9 * sd)
    }

    /** The swing foot's pitch residual (degrees): its toe-off value fading out over the first [DECAY] of the swing. */
    private fun pitchResidual(sd: Int, t: Double): Double {
        val dur = phase(ts[sd] - te[sd]); val tt = phase(t - te[sd]); val d0 = DECAY * dur
        return if (tt < d0) hermite(tt / d0, d0, pTo[sd], pvTo[sd], 0.0, 0.0) else 0.0
    }

    /** True while foot [sd] is planted heel up, turning on its ball (from the flat moment to toe-off). */
    private fun onBall(sd: Int, t: Double) = phaseIn(t, ts[sd], te[sd]) && !phaseIn(t, ts[sd], th[sd])

    /** The ball's place under foot [sd] at [t] (on the belt since the flat moment) into [ballNow]; returns the blend into the ball mode. */
    private fun ballAt(sd: Int, t: Double): Double {
        val sinceFlat = phase(t - ts[sd]) - phase(tf[sd] - ts[sd])
        ballNow[3 * sd] = xB[sd]; ballNow[3 * sd + 1] = yB[sd]; ballNow[3 * sd + 2] = zB[sd] - beltSpeed * sinceFlat
        return smoother((phase(t - ts[sd]) - phase(th[sd] - ts[sd])) / (BALL_BLEND * prepared!!.period))
    }

    /**
     * Heel up: from heel-off the foot is a chain from the planted toe tip (on the belt, where the flat toes put it):
     * toes (tip to ball) then foot (ball to ankle), reaching for the data's ankle from the placed hip, blended in from
     * the stance formula's ankle (the data's pitch round the ball). The ball may rise (the toes bend) but never goes
     * below the floor; the tip never slides. Sets the foot's and the toes' pitch ([pNow], [qNow], [o]) and the ankle.
     * [t] may be toe-off itself ([prepare]).
     */
    private fun ballAnkle(c: GaitMove, sd: Int, t: Double) {
        val b = ballAt(sd, t)
        val hj = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
        stanceAt(sd, t, minOf(g(c, PITCH[sd], t) - pitchFlat, 0.0), false, sf, 0, extrapolate = false)
        val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
        val tj = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
        val y = 9 * sd
        // the tip on the belt: the flat toes' tip from the ball
        for (k in 0 until 3) s[k] = tip[3 * sd + k] - rest[3 * tj + k]
        H3.apply(yaw, y, s, 0, s, 3)
        val tx = ballNow[3 * sd] + s[3]; val ty = ballNow[3 * sd + 1] + s[4]; val tz = ballNow[3 * sd + 2] + s[5]
        // the target, in the foot's own (turned-out) frame from the tip: yaw^T (M - tip), its y and z
        val mx = (1 - b) * sf[0] + b * (joints[3 * hj] + fkA[3 * sd]) - tx
        val my = (1 - b) * sf[1] + b * (joints[3 * hj + 1] + fkA[3 * sd + 1]) - ty
        val mz = (1 - b) * sf[2] + b * (joints[3 * hj + 2] + fkA[3 * sd + 2]) - tz
        var m2y = yaw[y + 1] * mx + yaw[y + 4] * my + yaw[y + 7] * mz
        val m2z = yaw[y + 2] * mx + yaw[y + 5] * my + yaw[y + 8] * mz
        // rest links in that plane: tip -> ball, ball -> ankle
        val v1y = rest[3 * tj + 1] - tip[3 * sd + 1]; val v1z = rest[3 * tj + 2] - tip[3 * sd + 2]
        val v2y = rest[3 * a + 1] - rest[3 * tj + 1]; val v2z = rest[3 * a + 2] - rest[3 * tj + 2]
        val l1 = sqrt(v1y * v1y + v1z * v1z); val l2 = sqrt(v2y * v2y + v2z * v2z)
        val a1f = atan2(v1y, v1z); val a2f = atan2(v2y, v2z)
        // farther from the tip than the flat foot reaches (the toes can't open past flat) the tip lifts straight up:
        // the foot leaves the floor without sliding, eased in
        val fy0 = rest[3 * a + 1] - tip[3 * sd + 1]; val fz0 = rest[3 * a + 2] - tip[3 * sd + 2]
        val dmax = sqrt(fy0 * fy0 + fz0 * fz0) - REACH_MARGIN
        val need = if (abs(m2z) < dmax) m2y - sqrt(dmax * dmax - m2z * m2z) else 0.0
        val lift = if (need <= 0.0) 0.0 else if (need < LIFT_SOFT) need * need / (2 * LIFT_SOFT) else need - LIFT_SOFT / 2
        m2y -= lift
        val ty2 = ty + lift
        val d = sqrt(m2y * m2y + m2z * m2z).coerceIn(abs(l1 - l2) + 1e-6, l1 + l2 - 1e-6)
        if (sqrt(m2y * m2y + m2z * m2z) - d > mo.ikMiss) mo.ikMiss = sqrt(m2y * m2y + m2z * m2z) - d
        // the ball below the tip-to-ankle line (toes bent up at the ball), never below its flat height
        val a1 = atan2(m2y, m2z) + kotlin.math.acos(((l1 * l1 + d * d - l2 * l2) / (2 * l1 * d)).coerceIn(-1.0, 1.0))
        val a1c = a1f - smax(a1f - a1, 0.0, TOE_LIFT_SOFT) + TOE_LIFT_SOFT / 4
        val by = l1 * sin(a1c); val bz = l1 * cos(a1c)
        // and the heel never below the floor: the foot no flatter than flat (a smooth bound, exact at flat)
        val a2 = atan2(m2y - by, m2z - bz)
        val q = (a1c - a1f) / H3.DEG
        val p = -smax(0.0, -(a2 - a2f) / H3.DEG, PITCH_SOFT)
        qNow[sd] = q; pNow[sd] = p
        rotFoot(sd, q, s, 18)
        for (k in 0 until 3) s[k] = rest[3 * tj + k] - tip[3 * sd + k]
        H3.apply(s, 18, s, 0, s, 3)
        val bx3 = tx + s[3]; val by3 = ty2 + s[4]; val bz3 = tz + s[5]
        rotFoot(sd, p, o, y)
        for (k in 0 until 3) s[k] = rest[3 * a + k] - rest[3 * tj + k]
        H3.apply(o, y, s, 0, s, 3)
        ank[3 * sd] = bx3 + s[3]; ank[3 * sd + 1] = by3 + s[4]; ank[3 * sd + 2] = bz3 + s[5]
    }

    /** The swing toes' pitch residual (degrees): their toe-off bend fading out over the first [DECAY] of the swing. */
    private fun toeResidual(sd: Int, t: Double): Double {
        val dur = phase(ts[sd] - te[sd]); val tt = phase(t - te[sd]); val d0 = DECAY * dur
        return if (tt < d0) hermite(tt / d0, d0, qTo[sd], qvTo[sd], 0.0, 0.0) else 0.0
    }

    /** Toe bone: flat on the ground while the foot is planted, easing into line with the foot early in the swing. */
    private fun toe(c: GaitMove, sd: Int, t: Double) {
        val o4 = if (sd == 0) 0 else 4
        rotFoot(sd, toePitch(c, sd, t), s, 36)
        H3.copy9(s, 36, globals, 9 * (Motion3d.TOE_L + o4))
    }

    /** The toe bone's pitch (degrees, as [rotFoot] takes it) at [t]. */
    private fun toePitch(c: GaitMove, sd: Int, t: Double): Double {
        // stance: in line with the foot while it rolls on the heel (toes up), flat once the ball takes over
        // (from heel-off, as the toe-tip chain bends them: [ballAnkle])
        if (phaseIn(t, ts[sd], te[sd])) {
            return if (onBall(sd, t)) qNow[sd] else if (phaseIn(t, ts[sd], tf[sd])) pNow[sd] else 0.0
        }
        val u = (phase(t - te[sd]) / (TOE_BLEND * phase(ts[sd] - te[sd]))).coerceIn(0.0, 1.0)
        val e = u * u * u * (u * (6 * u - 15) + 10)
        // toes from flat (yaw) to in line (foot): the foot's pitch, faded in, but never pointing down into the floor:
        // the toe joint's height over the floor bounds how far the tip may drop (a smooth max, sharp at toe-off)
        val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
        val tjr = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
        var jy = ank[3 * sd + 1]
        for (k in 0 until 3) jy += o[9 * sd + 3 + k] * (rest[3 * tjr + k] - rest[3 * a + k])
        // the joint's height while the toes lie flat in stance (so the bound is exactly flat at toe-off)
        val hJ = yB[sd] - CLEAR
        val dz = tip[3 * sd + 2] - rest[3 * tjr + 2]
        val r = sqrt(hJ * hJ + dz * dz)
        val phi = atan2(dz, hJ)
        val low = -(phi - acos(((jy - CLEAR) / r).coerceIn(-1.0, 1.0))) / H3.DEG
        val q = e * pNow[sd] + toeResidual(sd, t)
        // the floor bound fades in after toe-off, so the toes leave the stance's bend at its own speed
        val w = TOE_SOFT * maxOf(e, 0.05)
        val d = q - low
        val bounded = if (d >= w) q else if (d <= -w) low else (q + low) / 2 + (d * d + w * w) / (4 * w)
        return q + e * (bounded - q)
    }

    /** max(a, b) rounded where they are within [w] of each other (C1; exact outside). */
    private fun smax(a: Double, b: Double, w: Double): Double {
        val d = a - b
        return if (d >= w) a else if (d <= -w) b else (a + b) / 2 + (d * d + w * w) / (4 * w)
    }

    /** 0 below 0, 1 above 1, the quintic smootherstep between (zero slope and curvature at both ends). */
    private fun smoother(x: Double): Double { val u = x.coerceIn(0.0, 1.0); return u * u * u * (u * (6 * u - 15) + 10) }

    /** yaw * Rx(-pitch) (toe up for a positive pitch). */
    private fun rotFoot(sd: Int, pitchDeg: Double, out: DoubleArray, oo: Int) {
        H3.rodrigues(1.0, 0.0, 0.0, -pitchDeg * H3.DEG, tmp, 0)
        H3.mul(yaw, 9 * sd, tmp, 0, out, oo)
    }

    /** The data's foot pitch less its flat-foot value, kept to its side of flat for the pivot in stance. */
    private fun relPitch(c: GaitMove, sd: Int, t: Double): Double {
        val p = g(c, PITCH[sd], t) - pitchFlat
        if (!phaseIn(t, ts[sd], te[sd])) return p
        return if (phaseIn(t, ts[sd], tf[sd])) maxOf(p, 0.0) else minOf(p, 0.0)
    }

    /** Stance: the foot rolls on its heel rocker (before the flat moment), then turns on the ball; the ground moves back. */
    private fun stanceAnkle(c: GaitMove, sd: Int, t: Double, p: Double, out: DoubleArray, oo: Int) =
        stanceAt(sd, t, p, phaseIn(t, ts[sd], tf[sd]), out, oo, extrapolate = false)

    /**
     * The stance formula's ankle at [t] with relative pitch [p]: on the heel rocker (the ankle at the rocker's depth
     * h(p) over the floor; rolling forward by the integral of h as the toes come down: no slip), or on the ball (the
     * toe joint where the flat foot put it). [extrapolate]: past toe-off keep counting from this stance's strike.
     */
    private fun stanceAt(sd: Int, t: Double, p: Double, heelPhase: Boolean, out: DoubleArray, oo: Int, extrapolate: Boolean) {
        var since = phase(t - ts[sd])
        if (extrapolate && since > phase(te[sd] - ts[sd]) + 0.5 * phase(ts[sd] - te[sd])) since -= prepared!!.period
        if (heelPhase) {
            val pp = maxOf(p, 0.0)
            // rolling along the foot's own forward line (it is turned out)
            val roll = depthIntegral(pS[sd]) - depthIntegral(pp)
            out[oo] = xA[sd] + roll * yaw[9 * sd + 2]
            out[oo + 1] = depth(pp) + CLEAR
            out[oo + 2] = zA[sd] + roll * yaw[9 * sd + 8] - beltSpeed * since
        } else {
            val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
            val tj = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
            rotFoot(sd, minOf(p, 0.0), s, 9)
            for (k in 0 until 3) s[k] = rest[3 * a + k] - rest[3 * tj + k]
            H3.apply(s, 9, s, 0, s, 3)
            val sinceFlat = since - phase(tf[sd] - ts[sd])
            out[oo] = xB[sd] + s[3]; out[oo + 1] = yB[sd] + s[4]; out[oo + 2] = zB[sd] - beltSpeed * sinceFlat + s[5]
        }
    }

    /**
     * Swing: the hip (placed) plus the data's leg ([fkA]) plus the residual [res]: the stance's end (where and how fast the
     * foot left the ground, less the data's leg) fading out over the first [DECAY] of the swing, and the next stance's
     * start fading in over the last [ARRIVE]: so the ankle joins both stances in place and speed. Lifted, away from
     * the ends, to keep the foot's lowest point (heel, or the toe tip on toes easing out of flat) off the floor.
     */
    private fun swingAnkle(c: GaitMove, sd: Int, t: Double) {
        val dur = phase(ts[sd] - te[sd])
        val tt = phase(t - te[sd])
        val u = (tt / dur).coerceIn(0.0, 1.0)
        val hj = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
        val d0 = DECAY * dur; val d1 = ARRIVE * dur; val back = dur - tt
        for (k in 0 until 4) {
            var r = 0.0
            if (tt < d0) r += hermite(tt / d0, d0, rTo[4 * sd + k], rvTo[4 * sd + k], 0.0, 0.0)
            if (back < d1) r += hermite(1 - back / d1, d1, 0.0, 0.0, rHs[4 * sd + k], rvHs[4 * sd + k])
            res[k] = r
        }
        // the data's leg, its knee bent by the residual and its line turned by it
        val fx = fkA[3 * sd]; val fy = fkA[3 * sd + 1]; val fz = fkA[3 * sd + 2]
        val fl = sqrt(fx * fx + fy * fy + fz * fz)
        val len = lengthAt(sd, kneeAt(sd, fl) + res[0])
        val wl = sqrt(res[1] * res[1] + res[2] * res[2] + res[3] * res[3])
        var dx = fx / fl; var dy = fy / fl; var dz = fz / fl
        if (wl > 1e-12) {
            H3.rodrigues(res[1] / wl, res[2] / wl, res[3] / wl, wl, s, 9)
            val ex = s[9] * dx + s[10] * dy + s[11] * dz; val ey = s[12] * dx + s[13] * dy + s[14] * dz; val ez = s[15] * dx + s[16] * dy + s[17] * dz
            dx = ex; dy = ey; dz = ez
        }
        ank[3 * sd] = joints[3 * hj] + len * dx; ank[3 * sd + 1] = joints[3 * hj + 1] + len * dy; ank[3 * sd + 2] = joints[3 * hj + 2] + len * dz
        val fade = smoother(u / FLOOR_FADE) * smoother((1 - u) / FLOOR_FADE)
        if (fade > 0.0) {
            val y = ank[3 * sd + 1]
            ank[3 * sd + 1] = y + fade * (smax(y, swingFloor(c, sd, t), KINK_SOFT) - y)
        }
    }

    /** Knee flexion (radians) of leg [sd] at hip-to-ankle length [d]. */
    private fun kneeAt(sd: Int, d: Double): Double {
        val a = mo.lt[sd]; val b = mo.ls[sd]
        return Math.PI - kotlin.math.acos(((a * a + b * b - d * d) / (2 * a * b)).coerceIn(-1.0, 1.0))
    }

    /** Hip-to-ankle length of leg [sd] at knee flexion [k] (radians). */
    private fun lengthAt(sd: Int, k: Double): Double {
        val a = mo.lt[sd]; val b = mo.ls[sd]
        return sqrt(a * a + b * b + 2 * a * b * cos(k))
    }

    /** The residual ([res] layout) of ankle ([ax], [ay], [az]) against the data's leg of side [sd] from the posed hip, into [out] at [o]. */
    private fun residual(sd: Int, ax: Double, ay: Double, az: Double, out: DoubleArray, o: Int) {
        val hj = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
        val vx = ax - joints[3 * hj]; val vy = ay - joints[3 * hj + 1]; val vz = az - joints[3 * hj + 2]
        val fx = fkA[3 * sd]; val fy = fkA[3 * sd + 1]; val fz = fkA[3 * sd + 2]
        val vl = sqrt(vx * vx + vy * vy + vz * vz); val fl = sqrt(fx * fx + fy * fy + fz * fz)
        out[o] = kneeAt(sd, vl) - kneeAt(sd, fl)
        val cx = (fy * vz - fz * vy) / (fl * vl); val cy = (fz * vx - fx * vz) / (fl * vl); val cz = (fx * vy - fy * vx) / (fl * vl)
        val sn = sqrt(cx * cx + cy * cy + cz * cz); val cs = (fx * vx + fy * vy + fz * vz) / (fl * vl)
        val f = if (sn > 1e-12) atan2(sn, cs) / sn else 1.0
        out[o + 1] = cx * f; out[o + 2] = cy * f; out[o + 3] = cz * f
    }

    /** Cubic Hermite at [u] in 0..1 over [d] seconds: from value [p0] with rate [v0] to [p1] with rate [v1]. */
    private fun hermite(u: Double, d: Double, p0: Double, v0: Double, p1: Double, v1: Double): Double {
        val u2 = u * u; val u3 = u2 * u
        return (2 * u3 - 3 * u2 + 1) * p0 + (u3 - 2 * u2 + u) * d * v0 + (-2 * u3 + 3 * u2) * p1 + (u3 - u2) * d * v1
    }

    /**
     * The least ankle height in the swing at [t]: the foot's lowest point (the heel, or the toe tip on toes that ease
     * from flat at toe-off into line with the foot, as [toe] turns them) [CLEAR] over the floor.
     */
    private fun swingFloor(c: GaitMove, sd: Int, t: Double): Double {
        val p = pNow[sd]
        rotFoot(sd, p, s, 9)
        val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
        val tj = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
        for (k in 0 until 3) s[k] = rest[3 * tj + k] - heel[3 * sd + k]
        H3.apply(s, 9, s, 0, s, 3)
        val ue = (phase(t - te[sd]) / (TOE_BLEND * phase(ts[sd] - te[sd]))).coerceIn(0.0, 1.0)
        val e = ue * ue * ue * (ue * (6 * ue - 15) + 10)
        rotFoot(sd, e * p + toeResidual(sd, t), s, 18)
        for (k in 0 until 3) s[27 + k] = tip[3 * sd + k] - rest[3 * tj + k]
        H3.apply(s, 18, s, 27, s, 30)
        val low = -smax(0.0, -(s[4] + s[31]), KINK_SOFT)
        val hy = CLEAR - low
        for (k in 0 until 3) s[k] = rest[3 * a + k] - heel[3 * sd + k]
        H3.apply(s, 9, s, 0, s, 3)
        return smax(hy + s[4], CLEAR + e * depth(p) + (1 - e) * (hy + s[4] - CLEAR), KINK_SOFT)
    }

    private val heelMin = DoubleArray(2); private val toeMin = DoubleArray(2)

    private fun phase(x: Double): Double { val p = prepared!!.period; return ((x % p) + p) % p }
    /** True when [t] lies in [a, b) round the loop. */
    private fun phaseIn(t: Double, a: Double, b: Double): Boolean = phase(t - a) < phase(b - a)

    private fun prepare(c: GaitMove) {
        prepared = c
        pelvisFit = false; feetFit = false
        val gc = c.gait
        val P = c.period
        val f = mo.frame
        legScale = ((rest[3 * Motion3d.HIP_L + 1] - f.soleYL) + (rest[3 * Motion3d.HIP_R + 1] - f.soleYR)) / 2
        ts[1] = 0.0; te[1] = gc.toeOffR * P
        ts[0] = gc.strikeL * P; te[0] = gc.toeOffL * P
        for (sd in 0 until 2) {
            val sg = if (sd == 0) 1.0 else -1.0
            H3.rodrigues(0.0, 1.0, 0.0, sg * TOE_OUT * H3.DEG, yaw, 9 * sd)
            val sole = mo.soles[sd]
            val sy = if (sd == 0) f.soleYL else f.soleYR
            var hz = 1e9; var hx = 0.0; var tz = -1e9; var tx = 0.0
            for (i in 0 until sole.size / 2) {
                if (sole[2 * i + 1] < hz) { hz = sole[2 * i + 1]; hx = sole[2 * i] }
                if (sole[2 * i + 1] > tz) { tz = sole[2 * i + 1]; tx = sole[2 * i] }
            }
            heel[3 * sd] = hx; heel[3 * sd + 1] = sy; heel[3 * sd + 2] = hz
            tip[3 * sd] = tx; tip[3 * sd + 1] = sy; tip[3 * sd + 2] = tz
            mo.fwd[3 * sd] = yaw[9 * sd + 2]; mo.fwd[3 * sd + 1] = 0.0; mo.fwd[3 * sd + 2] = yaw[9 * sd + 8]
            // the data's stance floors: each marker's lowest value
            val sfx = if (sd == 0) "_l" else "_r"
            var hm = 1e9; var tm = 1e9
            for (i in 0 until 200) { val t = P * i / 200; hm = minOf(hm, gc.at("heel_z$sfx", t)); tm = minOf(tm, gc.at("toe_z$sfx", t)) }
            heelMin[sd] = hm; toeMin[sd] = tm
        }
        for (sd in 0 until 2) {
            val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R; val tj = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
            val dx = rest[3 * tj] - rest[3 * a]; val dy = rest[3 * tj + 1] - rest[3 * a + 1]; val dz = rest[3 * tj + 2] - rest[3 * a + 2]
            lf[sd] = sqrt(dx * dx + dy * dy + dz * dz)
        }
        // flat-foot pitch: mean pitch while both markers are near their floors (both feet)
        var sum = 0.0; var n = 0
        for (sd in 0 until 2) {
            val sfx = if (sd == 0) "_l" else "_r"
            for (i in 0 until 200) {
                val t = P * i / 200
                if (gc.at("heel_z$sfx", t) - heelMin[sd] < FLAT_BAND && gc.at("toe_z$sfx", t) - toeMin[sd] < FLAT_BAND) { sum += gc.at("foot_pitch$sfx", t); n++ }
            }
        }
        pitchFlat = if (n > 0) sum / n else 0.0
        // belt speed: the heel's fore-aft rate while the foot is flat
        var vs = 0.0; var vn = 0
        for (sd in 0 until 2) {
            val sfx = if (sd == 0) "_l" else "_r"
            for (i in 0 until 200) {
                val t = P * i / 200
                if (gc.at("heel_z$sfx", t) - heelMin[sd] < FLAT_BAND && gc.at("toe_z$sfx", t) - toeMin[sd] < FLAT_BAND) {
                    val h = 1e-3
                    vs += -(gc.at("heel_fore$sfx", t + h) - gc.at("heel_fore$sfx", t - h)) / (2 * h); vn++
                }
            }
        }
        beltSpeed = vs / maxOf(vn, 1) * legScale
        minBelt = (1 - SPEED_SLACK) * beltSpeed
        // the flat moment: first time after strike the pitch reaches the flat value
        for (sd in 0 until 2) {
            val dur = phase(te[sd] - ts[sd])
            var tFlat = ts[sd] + 0.3 * dur
            for (i in 0 until 400) {
                val t = ts[sd] + dur * i / 400
                if (gc.at(if (sd == 0) "foot_pitch_l" else "foot_pitch_r", t) - pitchFlat <= 0) { tFlat = t; break }
            }
            tf[sd] = tFlat
            var tOff = te[sd]
            for (i in 0 until 400) {
                val t = tFlat + phase(te[sd] - tFlat) * i / 400
                if (gc.at(if (sd == 0) "foot_pitch_l" else "foot_pitch_r", t) - pitchFlat <= -HEEL_OFF) { tOff = t; break }
            }
            th[sd] = tOff
            // planted where the data puts the heel at strike
            val sfx = if (sd == 0) "_l" else "_r"
            val sg = if (sd == 0) 1.0 else -1.0
            zStrike[sd] = rest[2] + gc.at("pelvis_fore", ts[sd]) * legScale + gc.at("heel_fore$sfx", ts[sd]) * legScale
            xPlant[sd] = rest[0] + gc.at("pelvis_sway", ts[sd]) * legScale + sg * gc.at("heel_side$sfx", ts[sd]) * legScale
            // the ankle at strike: over the heel point the data puts there, the foot at its strike pitch
            pS[sd] = maxOf(gc.at(PITCH[sd], ts[sd]) - pitchFlat, 0.0)
            val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
            val tj = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
            rotFoot(sd, pS[sd], s, 9)
            for (k in 0 until 3) s[k] = rest[3 * a + k] - heel[3 * sd + k]
            H3.apply(s, 9, s, 0, s, 3)
            xA[sd] = xPlant[sd] + s[3]; zA[sd] = zStrike[sd] + s[5]
            // the ball where the heel phase leaves the flat foot at tf
            val buf = DoubleArray(3)
            stanceAt(sd, tf[sd], 0.0, true, buf, 0, extrapolate = false)
            for (k in 0 until 3) s[k] = rest[3 * tj + k] - rest[3 * a + k]
            H3.apply(yaw, 9 * sd, s, 0, s, 3)
            xB[sd] = buf[0] + s[3]; yB[sd] = buf[1] + s[4]; zB[sd] = buf[2] + s[5]
        }
        pelvisY0 = rest[1] - LOWER * legScale
        // the data's mean pelvis tilt (its angles are deviations from it): the tilt that puts our leg's FK heel where
        // the data puts the heel from the pelvis, over the whole stride (both sides)
        fun heelCost(tl: Double): Double {
            tilt0 = tl
            var e = 0.0
            for (i in 0 until 100) {
                val t = P * i / 100
                nominal(c, t)
                for (sd in 0 until 2) {
                    val sfx = if (sd == 0) "_l" else "_r"
                    rotFoot(sd, gc.at(PITCH[sd], t) - pitchFlat, s, 9)
                    val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
                    for (k in 0 until 3) s[k] = heel[3 * sd + k] - rest[3 * a + k]
                    H3.apply(s, 9, s, 0, s, 3)
                    val z = hip[3 * sd + 2] + fkA[3 * sd + 2] + s[5]
                    val d = z - gc.at("heel_fore$sfx", t) * legScale
                    e += d * d
                }
            }
            return e
        }
        var best = 0.0; var bestE = Double.MAX_VALUE
        var tl = -10.0
        while (tl <= 30.0) { val e = heelCost(tl); if (e < bestE) { bestE = e; best = tl }; tl += 0.5 }
        tl = best - 0.5
        while (tl <= best + 0.5) { val e = heelCost(tl); if (e < bestE) { bestE = e; best = tl }; tl += 0.02 }
        tilt0 = best
        // the belt: the FK ankle's backward speed under a flat foot (the data's own feet, from the data's pelvis)
        var vs2 = 0.0; var vn2 = 0
        for (sd in 0 until 2) {
            val sfx = if (sd == 0) "_l" else "_r"
            for (i in 0 until 200) {
                val t = P * i / 200
                if (gc.at("heel_z$sfx", t) - heelMin[sd] < FLAT_BAND && gc.at("toe_z$sfx", t) - toeMin[sd] < FLAT_BAND) {
                    val h = 1e-3
                    nominal(c, t + h); val zp = nom[2] + hip[3 * sd + 2] + fkA[3 * sd + 2]
                    nominal(c, t - h); val zm = nom[2] + hip[3 * sd + 2] + fkA[3 * sd + 2]
                    vs2 += -(zp - zm) / (2 * h); vn2++
                }
            }
        }
        if (vn2 > 0) beltSpeed = vs2 / vn2
        // plant each foot where the data's leg puts it at its strike, the pelvis then placed by the other stance leg:
        // on the floor at the data's hip-to-ankle length, in the direction the data's leg points (so the knee lands at
        // the data's angle); and the pelvis's mean height so the data's leg lands its heel on the floor (a fixed point)
        fun settle(iters: Int) {
            for (iter in 0 until iters) {
                var moved = 0.0
                var dyS = 0.0
                for (sd in 0 until 2) {
                    legs(c, ts[sd], exclude = sd)
                    val hj = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
                    val fx = fkA[3 * sd]; val fy = fkA[3 * sd + 1]; val fz = fkA[3 * sd + 2]
                    val dy = depth(pS[sd]) + CLEAR - joints[3 * hj + 1]
                    // (the height against the data's own pelvis place, so the other leg's bounds can't hold it)
                    dyS += 0.5 * (depth(pS[sd]) + CLEAR - nom[1] - hip[3 * sd + 1] - fy)
                    val rh = sqrt(maxOf(fx * fx + fy * fy + fz * fz - dy * dy, 0.0)); val hv = sqrt(fx * fx + fz * fz)
                    val nx = joints[3 * hj] + fx * rh / hv; val nz = joints[3 * hj + 2] + fz * rh / hv
                    moved = maxOf(moved, abs(nx - xA[sd]), abs(nz - zA[sd]))
                    xA[sd] = nx; zA[sd] = nz
                    plantBall(sd)
                }
                // the pelvis's mean height: where the data's leg lands the heel on the floor (both strikes' mean)
                val dy = dyS
                pelvisY0 += dy
                if (moved < 1e-7 && abs(dy) < 1e-7) break
            }
        }
        // the belt speed where the planted feet best follow the data's legs over the stance (heel down): the stance
        // ankle against the data's ankle from the placed hip (golden-section search round the FK estimate)
        fun mismatch(v: Double): Double {
            beltSpeed = v
            settle(BELT_ITERS)
            var e = 0.0
            for (i in 0 until 100) {
                val t = P * i / 100
                legs(c, t)
                for (sd in 0 until 2) {
                    if (!phaseIn(t, ts[sd], te[sd])) continue
                    val hj = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
                    for (k in 0 until 3) { val d = ank[3 * sd + k] - joints[3 * hj + k] - fkA[3 * sd + k]; e += d * d }
                }
            }
            return e
        }
        val v0 = beltSpeed
        var lo = 0.7 * v0; var hi = 1.1 * v0
        val gr = (sqrt(5.0) - 1) / 2
        var x1 = hi - gr * (hi - lo); var x2 = lo + gr * (hi - lo)
        var f1 = mismatch(x1); var f2 = mismatch(x2)
        for (i in 0 until BELT_STEPS) {
            if (f1 < f2) { hi = x2; x2 = x1; f2 = f1; x1 = hi - gr * (hi - lo); f1 = mismatch(x1) }
            else { lo = x1; x1 = x2; f1 = f2; x2 = lo + gr * (hi - lo); f2 = mismatch(x2) }
        }
        beltSpeed = 0.5 * (lo + hi)
        settle(PLANT_ITERS)
        // the pelvis over the whole loop at once: the stance legs' terms at every moment and a bending penalty
        fitPelvis(c)
        // the swing's ends: the stance ankle against the data's leg from the placed hip, and its rate
        val h = 1e-4
        val a = DoubleArray(3)
        for (sd in 0 until 2) for (end in 0 until 2) {
            val t0 = if (end == 0) te[sd] else ts[sd]
            val t1 = if (end == 0) te[sd] - h else ts[sd] + h
            legs(c, t0)
            if (end == 0) { ballAnkle(c, sd, t0); for (k in 0 until 3) a[k] = ank[3 * sd + k]; s[48] = pNow[sd] - (g(c, PITCH[sd], t0) - pitchFlat); s[49] = qNow[sd] }
            else stanceAt(c, sd, t0, a)
            residual(sd, a[0], a[1], a[2], s, 40)
            legs(c, t1)
            if (end == 0) { for (k in 0 until 3) a[k] = ank[3 * sd + k]; val d1 = pNow[sd] - (g(c, PITCH[sd], t1) - pitchFlat); pTo[sd] = s[48]; pvTo[sd] = (s[48] - d1) / h; qTo[sd] = s[49]; qvTo[sd] = (s[49] - qNow[sd]) / h }
            else stanceAt(c, sd, t1, a)
            residual(sd, a[0], a[1], a[2], s, 44)
            for (k in 0 until 4) {
                if (end == 0) { rTo[4 * sd + k] = s[40 + k]; rvTo[4 * sd + k] = (s[40 + k] - s[44 + k]) / h }
                else { rHs[4 * sd + k] = s[40 + k]; rvHs[4 * sd + k] = (s[44 + k] - s[40 + k]) / h }
            }
        }
        fitFeet(c)
    }

    /**
     * The pelvis's loop ([pc]): Gauss-Newton over the whole cycle on every sample's stance terms (as [placePelvis]
     * weighs them), its pull toward the data's place and a bending penalty ([TAU_P]), so the pelvis is C2 and gives
     * each leg's length where it can. Starts from the per-moment placement, fitted.
     */
    private fun fitPelvis(c: GaitMove) {
        val p = c.period; val m = MP; val n = 3 * m
        val smp = DoubleArray(NFIT) { p * it / NFIT }
        val dt = p / NFIT
        pelvisFit = false
        val raw = Array(3) { DoubleArray(NFIT) }
        for (i in 0 until NFIT) { legs(c, smp[i]); for (k in 0 until 3) raw[k][i] = pel[k] - nom[k] }
        PSpline.fit(m, p, smp, raw, DoubleArray(NFIT) { 1.0 }, TAU_P, pc, 0)
        pelvisFit = true
        // unknowns: the pelvis loop's coefficients, then each foot's plant (side, fore) and the belt speed
        val nu = n + 5
        val a = DoubleArray(nu * nu); val b = DoubleArray(nu)
        val ji = IntArray(17); val jv = DoubleArray(17); val jr = DoubleArray(17)
        val lam = PSpline.bend(m, p, TAU_P)
        for (it in 0 until PELVIS_GN) {
            a.fill(0.0); b.fill(0.0)
            for (ax in 0 until 3) PSpline.addBend(a, nu, ax * m, m, lam, pc, b)
            for (i in 0 until NFIT) {
                val t = smp[i]
                nominal(c, t)
                for (sd in 0 until 2) foot(c, sd, t)
                pelvisAt(t)
                val j0 = PSpline.basis(m, p, t, bw)
                for (ax in 0 until 3) {
                    val x = pel[ax] - nom[ax]
                    for (q in 0 until 4) {
                        val iq = ax * m + (j0 + q) % m
                        b[iq] -= PULL * dt * x * bw[q]
                        for (r in 0 until 4) a[iq * nu + ax * m + (j0 + r) % m] += PULL * dt * bw[q] * bw[r]
                    }
                }
                val nt = pelvisTerms(c, t)
                for (k in 0 until nt) {
                    val qx = tq[4 * k] - pel[0]; val qy = tq[4 * k + 1] - pel[1]; val qz = tq[4 * k + 2] - pel[2]
                    val d = sqrt(qx * qx + qy * qy + qz * qz)
                    val res = d - tq[4 * k + 3]
                    val sd = termSide[k]
                    val ux = qx / d; val uy = qy / d; val uz = qz / d
                    var nj = 0
                    for (q in 0 until 4) {
                        ji[nj] = (j0 + q) % m; jv[nj++] = -ux * bw[q]
                        ji[nj] = m + (j0 + q) % m; jv[nj++] = -uy * bw[q]
                        ji[nj] = 2 * m + (j0 + q) % m; jv[nj++] = -uz * bw[q]
                    }
                    ji[nj] = n + 2 * sd; jv[nj++] = ux
                    ji[nj] = n + 2 * sd + 1; jv[nj++] = uz
                    ji[nj] = n + 4; jv[nj++] = -uz * termSince[k]
                    val w = tw[k] * dt
                    // a length error costs the knee more the straighter the data's knee (dk/dL ~ 1 / sin k): below
                    // [KNEE_REF] it weighs up, so a nearly straight landing leg keeps its own bend, not pushed straight
                    val kd = maxOf(kneeAt(sd, sqrt(tf3[3 * k] * tf3[3 * k] + tf3[3 * k + 1] * tf3[3 * k + 1] + tf3[3 * k + 2] * tf3[3 * k + 2])), KNEE_MIN * H3.DEG)
                    val wl = w * maxOf(1.0, (kotlin.math.sin(KNEE_REF * H3.DEG) / kotlin.math.sin(kd)).let { it * it })
                    for (e in 0 until nj) {
                        b[ji[e]] -= wl * res * jv[e]
                        for (f in 0 until nj) a[ji[e] * nu + ji[f]] += wl * jv[e] * jv[f]
                    }
                    // the leg's direction: the ankle across the data's line from the hip (its hip angle), weighed
                    // [DIR_W] against the length (its knee); rows of (I - l l^T) times the position's Jacobian
                    val lx = tf3[3 * k]; val ly = tf3[3 * k + 1]; val lz = tf3[3 * k + 2]
                    val ll = sqrt(lx * lx + ly * ly + lz * lz)
                    val nx = lx / ll; val ny = ly / ll; val nz = lz / ll
                    val ex = qx - lx; val ey = qy - ly; val ez = qz - lz
                    val el = ex * nx + ey * ny + ez * nz
                    val px = ex - el * nx; val py = ey - el * ny; val pz = ez - el * nz
                    val wd = w * DIR_W
                    for (cmp in 0 until 3) {
                        val pr0 = (if (cmp == 0) 1.0 else 0.0) - (if (cmp == 0) nx else if (cmp == 1) ny else nz) * nx
                        val pr1 = (if (cmp == 1) 1.0 else 0.0) - (if (cmp == 0) nx else if (cmp == 1) ny else nz) * ny
                        val pr2 = (if (cmp == 2) 1.0 else 0.0) - (if (cmp == 0) nx else if (cmp == 1) ny else nz) * nz
                        var nr = 0
                        for (q in 0 until 4) {
                            ji[nr] = (j0 + q) % m; jr[nr++] = -pr0 * bw[q]
                            ji[nr] = m + (j0 + q) % m; jr[nr++] = -pr1 * bw[q]
                            ji[nr] = 2 * m + (j0 + q) % m; jr[nr++] = -pr2 * bw[q]
                        }
                        ji[nr] = n + 2 * sd; jr[nr++] = pr0
                        ji[nr] = n + 2 * sd + 1; jr[nr++] = pr2
                        ji[nr] = n + 4; jr[nr++] = -pr2 * termSince[k]
                        val pe = if (cmp == 0) px else if (cmp == 1) py else pz
                        for (e in 0 until nr) {
                            b[ji[e]] -= wd * pe * jr[e]
                            for (f in 0 until nr) a[ji[e] * nu + ji[f]] += wd * jr[e] * jr[f]
                        }
                    }
                }
            }
            // a tiny pull on the plants and belt keeps the system definite
            for (k in n until nu) a[k * nu + k] += 1e-9
            // the plants' side placement stays the data's (a length alone can't tell side from fore)
            for (sd in 0 until 2) a[(n + 2 * sd) * nu + n + 2 * sd] += 1e3
            PSpline.solve(a, nu, b)
            for (k in 0 until n) pc[k] += b[k]
            for (sd in 0 until 2) { xA[sd] += b[n + 2 * sd]; zA[sd] += b[n + 2 * sd + 1] }
            beltSpeed = maxOf(beltSpeed + b[n + 4], minBelt)
            for (sd in 0 until 2) plantBall(sd)
        }
    }

    /**
     * The pelvis terms at [t] (into [tq], [tw]; [nominal] and [foot] done): each stance leg's planted ankle at the
     * data's hip-to-ankle length (eased out before toe-off and as the heel rises), and an arriving leg's next plant
     * eased in before its strike.
     */
    private fun pelvisTerms(c: GaitMove, t: Double): Int {
        var n = 0
        for (sd in 0 until 2) {
            val w = weight(sd, t)
            if (w == 0.0) continue
            val fx = fkA[3 * sd]; val fy = fkA[3 * sd + 1]; val fz = fkA[3 * sd + 2]
            val b = if (onBall(sd, t)) ballAt(sd, t) else 0.0
            if (b < 1.0) { termSide[n] = sd; termSince[n] = phase(t - ts[sd]); tf3[3 * n] = fx; tf3[3 * n + 1] = fy; tf3[3 * n + 2] = fz; term(n++, ank[3 * sd] - hip[3 * sd], ank[3 * sd + 1] - hip[3 * sd + 1], ank[3 * sd + 2] - hip[3 * sd + 2], sqrt(fx * fx + fy * fy + fz * fz), w * (1 - b)) }
        }
        for (sd in 0 until 2) {
            val sg = arriving(sd, t)
            if (sg == 0.0) continue
            val fx = fkA[3 * sd]; val fy = fkA[3 * sd + 1]; val fz = fkA[3 * sd + 2]
            stanceAt(sd, t, maxOf(g(c, PITCH[sd], t) - pitchFlat, 0.0), true, sf, 0, extrapolate = true)
            termSide[n] = sd; termSince[n] = phase(t - ts[sd]) - prepared!!.period; tf3[3 * n] = fx; tf3[3 * n + 1] = fy; tf3[3 * n + 2] = fz
            term(n++, sf[0] - hip[3 * sd], sf[1] - hip[3 * sd + 1], sf[2] - hip[3 * sd + 2], sqrt(fx * fx + fy * fy + fz * fz), ARRIVE_W * sg)
        }
        return n
    }

    /**
     * The feet's loops ([fc]): the solver's ankle, foot pitch and toe pitch per side over the cycle (stance on the
     * moving ground, swing on the data's leg), fitted smooth ([TAU_F]), stance weighted [STANCE_W] so the planted foot
     * keeps its contact while a kink at a phase change comes out round.
     */
    private fun fitFeet(c: GaitMove) {
        val p = c.period
        val smp = DoubleArray(NFIT) { p * it / NFIT }
        feetFit = false
        val ys = Array(10) { DoubleArray(NFIT) }
        val ws = Array(2) { DoubleArray(NFIT) }
        for (i in 0 until NFIT) {
            val t = smp[i]
            legs(c, t)
            for (sd in 0 until 2) {
                if (!phaseIn(t, ts[sd], te[sd])) swingAnkle(c, sd, t)
                for (k in 0 until 3) ys[5 * sd + k][i] = ank[3 * sd + k]
                ys[5 * sd + 3][i] = pNow[sd]
                ys[5 * sd + 4][i] = toePitch(c, sd, t)
                ws[sd][i] = if (phaseIn(t, ts[sd], te[sd])) STANCE_W else 1.0
            }
        }
        for (sd in 0 until 2) {
            PSpline.fit(MF, p, smp, Array(4) { ys[5 * sd + it] }, ws[sd], TAU_F, fc, 5 * sd * MF)
            PSpline.fit(MF, p, smp, arrayOf(ys[5 * sd + 4]), ws[sd], TAU_Q, fc, (5 * sd + 4) * MF)
        }
        feetFit = true
    }

    /** The ball (toe joint) where the heel phase of foot [sd]'s stance, from its plant ([xA], [zA]), leaves it flat. */
    private fun plantBall(sd: Int) {
        val tj = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
        val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
        stanceAt(sd, tf[sd], 0.0, true, ballBuf, 0, extrapolate = false)
        for (k in 0 until 3) s[k] = rest[3 * tj + k] - rest[3 * a + k]
        H3.apply(yaw, 9 * sd, s, 0, s, 3)
        xB[sd] = ballBuf[0] + s[3]; yB[sd] = ballBuf[1] + s[4]; zB[sd] = ballBuf[2] + s[5]
    }

    /** The rigid foot's lowest point below the ankle at pitch [p] (degrees), from [BodyFrame.footProfile]. */
    private fun depth(p: Double) = Profile.value(mo.frame.footProfile, BodyFrame.FOOT_STEP * H3.DEG, (p - BodyFrame.FOOT_FROM) * H3.DEG)
    private fun depthIntegral(p: Double) = Profile.integral(mo.frame.footProfile, BodyFrame.FOOT_STEP * H3.DEG, (p - BodyFrame.FOOT_FROM) * H3.DEG)

    /** The stance formula's ankle at [t] (extrapolated outside stance), for the swing joins. */
    private fun stanceAt(c: GaitMove, sd: Int, t: Double, out: DoubleArray) {
        val p = c.gait.at(PITCH[sd], t) - pitchFlat
        // the strike end rolls on the heel (toes up), the toe-off end turns on the ball
        val atStrikeEnd = abs(phase(t - ts[sd])) < 0.01 || abs(phase(ts[sd] - t)) < 0.01
        stanceAt(sd, t, if (atStrikeEnd) maxOf(p, 0.0) else minOf(p, 0.0), atStrikeEnd, out, 0, extrapolate = true)
    }

    companion object {
        private val UPPER = intArrayOf(Motion3d.SPINE1, Motion3d.SPINE2, Motion3d.SPINE3, Motion3d.NECK, Motion3d.HEAD, Motion3d.CLAV_L, Motion3d.CLAV_R, Motion3d.HIP_L, Motion3d.HIP_R)
        private val SHF = arrayOf("shoulder_flex_l", "shoulder_flex_r")
        private val SHA = arrayOf("shoulder_abd_l", "shoulder_abd_r")
        private val ELB = arrayOf("elbow_flex_l", "elbow_flex_r")
        private val HEEL_SIDE = arrayOf("heel_side_l", "heel_side_r")
        private val HEEL_FORE = arrayOf("heel_fore_l", "heel_fore_r")
        private val HEEL_Z = arrayOf("heel_z_l", "heel_z_r")
        private val TOE_Z = arrayOf("toe_z_l", "toe_z_r")
        private val PITCH = arrayOf("foot_pitch_l", "foot_pitch_r")
        private const val TOE_OUT = 7.0
        /** The toes ease from flat into line with the foot over this share of the swing. */
        private const val TOE_BLEND = 0.5
        /** The swing height leaves the ball pivot over this share of the swing, and meets the heel rocker over the last. */
        private const val LIFT_BLEND = 0.4
        private const val LAND_BLEND = 0.3
        /** The heel rocker's toe-up pitch near flat is rounded over this many degrees. */
        private const val ROCK_SOFT = 8.0
        /** Lowest-point picks (heel or toes) are rounded over this (m), so the swing height has no kinks. */
        private const val KINK_SOFT = 0.006
        /** The toes' floor bound blends in over this many degrees (a C1 max, exact outside it). */
        private const val TOE_SOFT = 6.0
        /** A planted foot's lowest point sits this far above the floor (m). */
        private const val CLEAR = 0.0005
        /** Both markers within this of their floors (leg lengths, about 13 mm): the foot is flat. */
        private const val FLAT_BAND = 0.015
        private val HIP_FLEX = arrayOf("hip_flex_l", "hip_flex_r")
        private val HIP_ABD = arrayOf("hip_abd_l", "hip_abd_r")
        private val KNEE_FLEX = arrayOf("knee_flex_l", "knee_flex_r")
        /** A stance leg's say in the pelvis placement eases in after the strike and out before toe-off over this share of the stride. */
        private const val RAMP = 0.04
        /** Gauss-Newton steps of the pelvis placement, and the pull toward the data's place (per m^2, against 1 per m^2 of leg-length error). */
        private const val GN_STEPS = 10
        private const val PULL = 0.01
        /** The toe-off residual fades over this share of the swing; the strike's fades in over the last [ARRIVE]. */
        private const val DECAY = 0.5
        private const val ARRIVE = 0.3
        /** The swing's floor lift fades in and out over this share of the swing at each end. */
        private const val FLOOR_FADE = 0.12
        private const val PLANT_ITERS = 40
        /** Samples per cycle for the whole-cycle fits; spline coefficients per pelvis axis and per foot channel. */
        private const val NFIT = 300
        private const val MP = 64
        private const val MF = 96
        /** Bending time constants (s): the pelvis's loop, the toes' pitch, the ankles' path and the feet's pitch. */
        private const val TAU_P = 0.014
        private const val TAU_Q = 0.02
        private const val TAU_F = 0.015
        /** Pelvis Gauss-Newton steps over the whole cycle; an arriving leg's weight. */
        private const val PELVIS_GN = 4
        private const val ARRIVE_W = 1.0
        /** A stance leg's direction error counts this much against its length error (per m^2). */
        private const val DIR_W = 0.01
        /** A stance leg's length weighs up as the data's knee straightens below [KNEE_REF] degrees (counted from [KNEE_MIN]). */
        private const val KNEE_REF = 12.0
        private const val KNEE_MIN = 5.0
        /** The belt may run this share below the data's own speed on our leg (the legs' fit decides within it). */
        private const val SPEED_SLACK = 0.025
        /** A planted foot's samples count this many times a swinging one's in the feet's fit. */
        private const val STANCE_W = 100.0
        /** The belt search: settle steps per try, and golden-section steps. */
        private const val BELT_ITERS = 12
        private const val BELT_STEPS = 18
        /** A heel-up foot turns from the data's pitch to the data's leg over this share of the stride after the flat moment. */
        private const val BALL_BLEND = 0.08
        /** Heel-off: the data's foot this many degrees toes down from flat. */
        private const val HEEL_OFF = 3.0
        /** The heel-up foot's pitch stays toes down of flat, rounded over this many degrees. */
        private const val PITCH_SOFT = 1.0
        /** The ball never drops below its flat height: a smooth bound over this many radians of the toes' bend. */
        private const val TOE_LIFT_SOFT = 0.03
        /** The toe-tip chain's reach margin, and the tip's lift eases in over this (m). */
        private const val REACH_MARGIN = 0.0005
        private const val LIFT_SOFT = 0.004
        /** The pelvis's mean drop below standing (leg lengths) before the reach limit. */
        private const val LOWER = 0.02
    }
}

/**
 * How a gait move carries its arms on top of the data's shoulder and elbow angles: the swing scaled about its mean,
 * the elbow scaled, extra abduction (degrees, room from the hips), the forearm's pronation (degrees, palms turned
 * toward the body +) and the fingers' curl ([Move3d.grip]).
 */
class GaitArms(
    val swingScale: Double = 1.0,
    val elbowScale: Double = 1.0,
    val abdAdd: Double = 0.0,
    val pronation: Double = 0.0,
    val grip: Double = 0.0,
)

/**
 * Uniform periodic cubic B-splines over a loop (C2 everywhere, the wrap included) and their smoothing least-squares
 * fit: the curve nearest weighted samples with a penalty on its bending, so a kink in the samples comes out round.
 */
internal object PSpline {
    /** The 4 basis weights at [t] into [w]; returns the first coefficient's index (the next three follow, wrapping). */
    fun basis(m: Int, period: Double, t: Double, w: DoubleArray): Int {
        var x = (t / period * m) % m
        if (x < 0) x += m
        val j = kotlin.math.floor(x).toInt().coerceIn(0, m - 1)
        val s = x - j; val s2 = s * s; val s3 = s2 * s
        val r = 1 - s
        w[0] = r * r * r / 6; w[1] = (3 * s3 - 6 * s2 + 4) / 6; w[2] = (-3 * s3 + 3 * s2 + 3 * s + 1) / 6; w[3] = s3 / 6
        return j
    }

    /** The curve with coefficients c[off until off + m] at [t] (allocation-free; [w] is scratch). */
    fun eval(c: DoubleArray, off: Int, m: Int, period: Double, t: Double, w: DoubleArray): Double {
        val j = basis(m, period, t, w)
        return w[0] * c[off + j] + w[1] * c[off + (j + 1) % m] + w[2] * c[off + (j + 2) % m] + w[3] * c[off + (j + 3) % m]
    }

    /**
     * The bending penalty lam * sum_k (c[k-1] - 2 c[k] + c[k+1])^2 of the block at [o] (m coefficients) into the normal
     * matrix [a] (n x n, row-major); with [c] given, also its gradient at c (less) into [b], for a Gauss-Newton step.
     */
    fun addBend(a: DoubleArray, n: Int, o: Int, m: Int, lam: Double, c: DoubleArray? = null, b: DoubleArray? = null) {
        val d = doubleArrayOf(1.0, -2.0, 1.0)
        for (k in 0 until m) {
            val idx = intArrayOf((k - 1 + m) % m, k, (k + 1) % m)
            var dc = 0.0
            if (c != null) for (p in 0 until 3) dc += d[p] * c[o + idx[p]]
            for (p in 0 until 3) {
                if (b != null) b[o + idx[p]] -= lam * d[p] * dc
                for (q in 0 until 3) a[(o + idx[p]) * n + o + idx[q]] += lam * d[p] * d[q]
            }
        }
    }

    /** Solves a x = b for symmetric positive definite [a] (n x n, row-major; overwritten), [b] becoming x. */
    fun solve(a: DoubleArray, n: Int, b: DoubleArray) {
        for (j in 0 until n) {
            var s = a[j * n + j]
            for (k in 0 until j) s -= a[j * n + k] * a[j * n + k]
            val l = sqrt(s)
            a[j * n + j] = l
            for (i in j + 1 until n) {
                var t = a[i * n + j]
                for (k in 0 until j) t -= a[i * n + k] * a[j * n + k]
                a[i * n + j] = t / l
            }
        }
        for (i in 0 until n) { var s = b[i]; for (k in 0 until i) s -= a[i * n + k] * b[k]; b[i] = s / a[i * n + i] }
        for (i in n - 1 downTo 0) { var s = b[i]; for (k in i + 1 until n) s -= a[k * n + i] * b[k]; b[i] = s / a[i * n + i] }
    }

    /**
     * The smoothing fit of channels [ys] sampled at [ts] with weights [ws] (per sample, shared): minimises
     * sum_i ws_i (f(t_i) - y_i)^2 dt + lam sum_k (second difference of c)^2, with lam from the time constant [tau]
     * (seconds: about the shortest wiggle kept). Coefficients per channel into [out] at [o] + channel * m.
     */
    fun fit(m: Int, period: Double, ts: DoubleArray, ys: Array<DoubleArray>, ws: DoubleArray, tau: Double, out: DoubleArray, o: Int) {
        val dt = period / ts.size
        val a = DoubleArray(m * m)
        val w = DoubleArray(4)
        val rhs = Array(ys.size) { DoubleArray(m) }
        for (i in ts.indices) {
            val j = basis(m, period, ts[i], w)
            for (p in 0 until 4) {
                val ip = (j + p) % m
                for (ch in ys.indices) rhs[ch][ip] += ws[i] * dt * w[p] * ys[ch][i]
                for (q in 0 until 4) a[ip * m + (j + q) % m] += ws[i] * dt * w[p] * w[q]
            }
        }
        addBend(a, m, 0, m, bend(m, period, tau))
        // one factorisation, every channel (the factor is kept in a)
        val l = a.copyOf()
        for (ch in ys.indices) {
            val b = rhs[ch]
            if (ch == 0) solve(l, m, b) else solveFactored(l, m, b)
            System.arraycopy(b, 0, out, o + ch * m, m)
        }
    }

    /** Forward and back substitution with the factor [solve] left in [l]. */
    fun solveFactored(l: DoubleArray, n: Int, b: DoubleArray) {
        for (i in 0 until n) { var s = b[i]; for (k in 0 until i) s -= l[i * n + k] * b[k]; b[i] = s / l[i * n + i] }
        for (i in n - 1 downTo 0) { var s = b[i]; for (k in i + 1 until n) s -= l[k * n + i] * b[k]; b[i] = s / l[i * n + i] }
    }

    /** The bending weight per unit data weight for a time constant [tau] (seconds): tau^4 times (m / period)^3. */
    fun bend(m: Int, period: Double, tau: Double): Double { val r = m / period; return tau * tau * tau * tau * r * r * r }
}
