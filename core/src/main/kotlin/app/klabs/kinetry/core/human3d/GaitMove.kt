package app.klabs.kinetry.core.human3d

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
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

/** Poses a [GaitMove] (allocation-free per frame after its first). */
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
    /** Per side: swing correction (Hermite ends: offset and its rate at toe-off and at the next strike), 3 each. */
    /** Per side: the stance formula's ankle and its velocity at toe-off and at the next strike (the swing's ends). */
    private val pTo = DoubleArray(6); private val vTo = DoubleArray(6); private val pHs = DoubleArray(6); private val vHs = DoubleArray(6)
    private val s = DoubleArray(48)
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
        val L = legScale
        // pelvis: data deviations round our own posture; tilt about +X (anterior +), obliquity about +Z (left up +),
        // rotation about -Y (left forward +)
        val tilt = g(c, "pelvis_tilt", t) * H3.DEG; val obl = g(c, "pelvis_obliquity", t) * H3.DEG; val rot = g(c, "pelvis_rotation", t) * H3.DEG
        rotYZX(-rot, obl, tilt, globals, 9 * Motion3d.PELVIS)
        val lean = g(c, "trunk_lean", t) * H3.DEG; val side = g(c, "trunk_side", t) * H3.DEG
        val thr = g(c, "thorax_rotation", t) * H3.DEG
        rotYZX(-(rot + 0.35 * thr), 0.35 * side, 0.4 * lean, globals, 9 * Motion3d.SPINE1)
        rotYZX(-(rot + 0.7 * thr), 0.7 * side, 0.75 * lean, globals, 9 * Motion3d.SPINE2)
        rotYZX(-(rot + thr), side, lean, globals, 9 * Motion3d.SPINE3)
        // neck and head bring the gaze back level and forward
        rotYZX(-0.4 * (rot + thr), 0.3 * side, 0.3 * lean, globals, 9 * Motion3d.NECK)
        rotYZX(0.0, 0.0, 0.0, globals, 9 * Motion3d.HEAD)
        H3.copy9(globals, 9 * Motion3d.SPINE3, globals, 9 * Motion3d.CLAV_L); H3.copy9(globals, 9 * Motion3d.SPINE3, globals, 9 * Motion3d.CLAV_R)
        mo.pelvisTilt = tilt
        joints[0] = rest[0] + g(c, "pelvis_sway", t) * L
        joints[2] = rest[2] + g(c, "pelvis_fore", t) * L
        joints[1] = pelvisY0 + g(c, "pelvis_height", t) * L
        // feet first (independent of the pelvis height), then the height limit that keeps both legs in reach
        for (sd in 0 until 2) foot(c, sd, t)
        for (j in UPPER) mo.fk(j)
        var py = joints[1]
        for (sd in 0 until 2) {
            val hj = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
            val dx = ank[3 * sd] - joints[3 * hj]; val dz = ank[3 * sd + 2] - joints[3 * hj + 2]
            val d = (mo.lt[sd] + mo.ls[sd]) * cos(REACH_KNEE * H3.DEG / 2) * REACH_FRAC
            val hm = ank[3 * sd + 1] + sqrt(maxOf(d * d - dx * dx - dz * dz, 0.0)) - (joints[3 * hj + 1] - py)
            val dd = py - hm
            py = 0.5 * (py + hm - sqrt(dd * dd + REACH_SOFT * REACH_SOFT))
        }
        joints[1] = py
        for (j in UPPER) mo.fk(j)
        for (sd in 0 until 2) {
            val o4 = if (sd == 0) 0 else 4
            mo.legTo(sd, ank[3 * sd], ank[3 * sd + 1], ank[3 * sd + 2], yaw[9 * sd + 2], 0.0, yaw[9 * sd + 8])
            H3.copy9(o, 9 * sd, globals, 9 * (Motion3d.ANKLE_L + o4))
            toe(c, sd, t)
            mo.fk(Motion3d.TOE_L + o4)
        }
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

    /** out = Ry(y) Rz(z) Rx(x). */
    private fun rotYZX(y: Double, z: Double, x: Double, out: DoubleArray, oo: Int) {
        H3.rodrigues(0.0, 1.0, 0.0, y, s, 0); H3.rodrigues(0.0, 0.0, 1.0, z, s, 9); H3.rodrigues(1.0, 0.0, 0.0, x, s, 18)
        H3.mul(s, 0, s, 9, s, 27); H3.mul(s, 27, s, 18, out, oo)
    }

    /** Foot [sd]'s rotation (into [o]) and ankle (into [ank]) at stride time [t]. */
    private fun foot(c: GaitMove, sd: Int, t: Double) {
        val p = relPitch(c, sd, t)
        val inStance = phaseIn(t, ts[sd], te[sd])
        if (inStance) stanceAnkle(c, sd, t, p, ank, 3 * sd)
        else {
            // the air: fore-aft and side on a cubic from where stance let the foot go (its position and speed) to where
            // and how the next stance takes it
            swingAnkle(c, sd, t, p, ank, 3 * sd)
            val tt = phase(t - te[sd])
            val dur = phase(ts[sd] - te[sd])
            val u = (tt / dur).coerceIn(0.0, 1.0)
            val h00 = 2 * u * u * u - 3 * u * u + 1; val h10 = u * u * u - 2 * u * u + u
            val h01 = -2 * u * u * u + 3 * u * u; val h11 = u * u * u - u * u
            for (k in 0..2 step 2) ank[3 * sd + k] = h00 * pTo[3 * sd + k] + h10 * dur * vTo[3 * sd + k] + h01 * pHs[3 * sd + k] + h11 * dur * vHs[3 * sd + k]
            // height: from the ball pivot (stance carried on) into the data's swing height, then into the heel rocker
            // (the next stance carried back). All three hold the foot at the same pitch, so a blend of them keeps its
            // lowest point at or over the lowest of theirs: on or above the floor
            val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
            val tj = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
            rotFoot(sd, minOf(p, 0.0), s, 9)
            for (k in 0 until 3) s[k] = rest[3 * a + k] - rest[3 * tj + k]
            H3.apply(s, 9, s, 0, s, 3)
            val y0 = yB[sd] + s[4]
            // (the rocker's pitch is kept toe-up; a C1 max, exact by the strike, so no kink where the pitch crosses flat)
            val wr = minOf(ROCK_SOFT, 0.5 * pS[sd])
            val y1 = depth(if (p >= wr) p else if (p <= -wr) 0.0 else (p + wr) * (p + wr) / (4 * wr)) + CLEAR
            val w0 = smoother(u / LIFT_BLEND); val w1 = smoother((u - 1 + LAND_BLEND) / LAND_BLEND)
            ank[3 * sd + 1] = (1 - w0) * y0 + w0 * ((1 - w1) * ank[3 * sd + 1] + w1 * y1)
        }
        rotFoot(sd, p, o, 9 * sd)
    }

    /** Toe bone: flat on the ground while the foot is planted, easing into line with the foot early in the swing. */
    private fun toe(c: GaitMove, sd: Int, t: Double) {
        val o4 = if (sd == 0) 0 else 4
        val tj = 9 * (Motion3d.TOE_L + o4)
        // stance: in line with the foot while it rolls on the heel (toes up), flat once the ball takes over
        if (phaseIn(t, ts[sd], te[sd])) { H3.copy9(if (phaseIn(t, ts[sd], tf[sd])) o else yaw, 9 * sd, globals, tj); return }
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
        val q = e * relPitch(c, sd, t)
        val w = TOE_SOFT * e
        val d = q - low
        rotFoot(sd, if (d >= w) q else if (d <= -w) low else (q + low) / 2 + (d * d + w * w) / (4 * w), s, 36)
        H3.copy9(s, 36, globals, tj)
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

    /** Swing: the data's heel path (fore-aft from the pelvis, height as the lowest point's clearance). */
    private fun swingAnkle(c: GaitMove, sd: Int, t: Double, p: Double, out: DoubleArray, oo: Int) {
        val L = legScale
        rotFoot(sd, p, s, 9)
        val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
        // the lowest point of the foot relative to the heel: the heel, or the toe tip on toes that ease from flat (at
        // toe-off) into line with the foot (as [toe] turns them)
        val tj = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
        for (k in 0 until 3) s[k] = rest[3 * tj + k] - heel[3 * sd + k]
        H3.apply(s, 9, s, 0, s, 3)
        val ue = (phase(t - te[sd]) / (TOE_BLEND * phase(ts[sd] - te[sd]))).coerceIn(0.0, 1.0)
        val e = ue * ue * ue * (ue * (6 * ue - 15) + 10)
        rotFoot(sd, e * p, s, 18)
        for (k in 0 until 3) s[27 + k] = tip[3 * sd + k] - rest[3 * tj + k]
        H3.apply(s, 18, s, 27, s, 30)
        val low = -smax(0.0, -(s[4] + s[31]), KINK_SOFT)
        val clear = clearance(c, sd, t)
        val sg = if (sd == 0) 1.0 else -1.0
        val hx = rest[0] + g(c, "pelvis_sway", t) * L + sg * g(c, HEEL_SIDE[sd], t) * L
        val hz = rest[2] + g(c, "pelvis_fore", t) * L + g(c, HEEL_FORE[sd], t) * L
        val hy = clear - low
        for (k in 0 until 3) s[k] = rest[3 * a + k] - heel[3 * sd + k]
        H3.apply(s, 9, s, 0, s, 3)
        out[oo] = hx + s[3]; out[oo + 2] = hz + s[5]
        // height: the lowest point at the clearance; with the toes in line (rigid foot) the measured depth, while they
        // ease out of flat the heel/toe-tip estimate, whichever puts the ankle higher
        out[oo + 1] = smax(hy + s[4], clear + e * depth(p) + (1 - e) * (hy + s[4] - clear), KINK_SOFT)
    }

    private val lowMin = DoubleArray(2); private val heelMin = DoubleArray(2); private val toeMin = DoubleArray(2)

    /** The data's lowest marker over its own stance floor (m, >= 0). */
    private fun clearance(c: GaitMove, sd: Int, t: Double): Double {
        val h = g(c, HEEL_Z[sd], t) - heelMin[sd]; val tz = g(c, TOE_Z[sd], t) - toeMin[sd]
        return maxOf(0.0, -smax(-h * legScale, -tz * legScale, KINK_SOFT))
    }

    private fun phase(x: Double): Double { val p = prepared!!.period; return ((x % p) + p) % p }
    /** True when [t] lies in [a, b) round the loop. */
    private fun phaseIn(t: Double, a: Double, b: Double): Boolean = phase(t - a) < phase(b - a)

    private fun prepare(c: GaitMove) {
        prepared = c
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
        // the flat moment: first time after strike the pitch reaches the flat value
        for (sd in 0 until 2) {
            val dur = phase(te[sd] - ts[sd])
            var tFlat = ts[sd] + 0.3 * dur
            for (i in 0 until 400) {
                val t = ts[sd] + dur * i / 400
                if (gc.at(if (sd == 0) "foot_pitch_l" else "foot_pitch_r", t) - pitchFlat <= 0) { tFlat = t; break }
            }
            tf[sd] = tFlat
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
        // the pelvis's mean height: the standing height, then the reach limit takes the rest
        pelvisY0 = rest[1] - LOWER * legScale
        // the swing's fore-aft and side ends: where and how fast stance lets the foot go, and takes it again
        for (sd in 0 until 2) {
            val h = 1e-4
            val a = DoubleArray(3); val a2 = DoubleArray(3)
            stanceAt(c, sd, te[sd], a); stanceAt(c, sd, te[sd] - h, a2)
            for (k in 0 until 3) { pTo[3 * sd + k] = a[k]; vTo[3 * sd + k] = (a[k] - a2[k]) / h }
            stanceAt(c, sd, ts[sd], a); stanceAt(c, sd, ts[sd] + h, a2)
            for (k in 0 until 3) { pHs[3 * sd + k] = a[k]; vHs[3 * sd + k] = (a2[k] - a[k]) / h }
        }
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
        private const val REACH_KNEE = 6.0
        private const val REACH_FRAC = 1.0
        private const val REACH_SOFT = 0.02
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
