package app.klabs.kinetry.core.human3d

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The push-up family and planks (M3 batch 1): the body a straight line from the heels (or the knees) to the head,
 * turning about the balls of the feet (or the fronts of the knees), the hands planted flat under the shoulders. The
 * hands never move: each arm reaches its fixed wrist by IK, so hand locking is exact by construction.
 *
 * @property knees kneel: the line turns about the knees, the shins point up behind, the feet in the air.
 * @property forearms a forearm plank: elbows on the floor under the shoulders, forearms flat forward.
 * @property handWidth wrist-to-wrist width in shoulder-joint widths.
 * @property handTurn fingers turned out from straight ahead (degrees; negative turns them in, a diamond push-up).
 * @property elbowFlare the elbows' angle out from the body (degrees; 0 tucked along the ribs).
 * @property depth 0 = arms straight (top), 1 = the bottom (elbows at [bottomElbow]).
 */
class PlankClip(
    id: String,
    period: Double,
    val knees: Boolean = false,
    val forearms: Boolean = false,
    val handWidth: Double = 1.25,
    val handTurn: Double = 10.0,
    val elbowFlare: Double = 40.0,
    val bottomElbow: Double = 92.0,
    val depth: Curve,
    keys: DoubleArray,
) : Move3d(id, period) {
    override val keyTimes: DoubleArray = keys.copyOf()

    override fun stillTime(): Double {
        var best = 0.0; var bd = -1e9
        for (i in 0 until 200) { val t = period * i / 200; val d = depth.at(t); if (d > bd) { bd = d; best = t } }
        return best
    }

    override fun contacts(time: Double): Int =
        HAND_L or HAND_R or (if (knees) KNEE_L or KNEE_R else BALL_L or BALL_R)
}

/** Poses a [PlankClip] (allocation-free per frame after its first). */
internal class PlankSolver(private val mo: Motion3d) {
    private val rest = mo.rest
    private val joints = mo.joints
    private val globals = mo.globals
    private var prepared: PlankClip? = null
    /** Pivot: rest point the body turns about (the toe joints' middle, or the knees' middle), and where it sits. */
    private val pivotRest = DoubleArray(3)
    private val pivotAt = DoubleArray(3)
    private var thetaTop = 0.0; private var thetaBottom = 0.0
    /** Fixed wrist targets and flat-hand rotations per side. */
    private val wrist = DoubleArray(6)
    private val handRot = DoubleArray(18)
    private val r = DoubleArray(9)
    private val s = DoubleArray(24)
    private val tmp = DoubleArray(18)
    private val shinRot = DoubleArray(18)
    /** The neck's and the head's lift from the body line (extension about +X), rest-relative. */
    private val neckLift = DoubleArray(18).also {
        H3.rodrigues(1.0, 0.0, 0.0, -NECK_LIFT, it, 0)
        H3.rodrigues(1.0, 0.0, 0.0, -HEAD_LIFT, it, 9)
    }
    private val footRot = DoubleArray(18)

    fun evaluate(c: PlankClip, t: Double, out: Pose3d) {
        if (prepared !== c) prepare(c)
        mo.groundShift = 0.0; mo.footPitch[0] = 0.0; mo.footPitch[1] = 0.0
        // the depth runs in elbow angle (the line angle is solved for it), so the elbows bend evenly; near a straight
        // arm the line angle barely changes while the elbow does most of its turning
        val d = c.depth.at(t).coerceIn(-0.2, 1.0)
        // a forearm plank breathes too: the depth's small swell lifts the line a few mm about the toes
        if (c.forearms) pose(c, thetaTop + d * FOREARM_BREATH)
        else {
            val elbow = TOP_ELBOW + d * (c.bottomElbow - TOP_ELBOW)
            pose(c, solveTheta { th -> overReach(th, elbow) })
        }
        mo.ikMiss = 0.0
        arms(c)
        mo.computeCom(0.0, Prop.NONE, jointFeet = true)
        mo.support = poly
        mo.comMargin = mo.margin(mo.com[0], mo.com[2])
        mo.emit(out)
    }

    /** The straight body at line angle [theta] (radians above the floor): every trunk and leg joint turned as one. */
    private fun pose(c: PlankClip, theta: Double) {
        if (c.knees) kneePivot(theta)
        // standing rest turned forward by 90 - theta about +X: up -> (0, sin, cos), face -> down
        H3.rodrigues(1.0, 0.0, 0.0, PI / 2 - theta, r, 0)
        for (j in BODY) H3.copy9(r, 0, globals, 9 * j)
        // the neck neutral: the head in line with the spine, the gaze a little ahead of the hands (not hanging)
        H3.mul(r, 0, neckLift, 0, globals, 9 * Motion3d.NECK)
        H3.mul(r, 0, neckLift, 9, globals, 9 * Motion3d.HEAD)
        place(Motion3d.PELVIS)
        for (j in UPPER) mo.fk(j)
        for (sd in 0 until 2) {
            val o = if (sd == 0) 0 else 4
            if (c.knees) {
                // thigh in line; the shin straight back from it (knee 90 deg), the foot pointed
                H3.copy9(r, 0, globals, 9 * (Motion3d.HIP_L + o))
                mo.fk(Motion3d.KNEE_L + o)
                H3.mul(r, 0, shinRot, 9 * sd, globals, 9 * (Motion3d.KNEE_L + o))
                mo.fk(Motion3d.ANKLE_L + o)
                H3.mul(r, 0, footRot, 9 * sd, globals, 9 * (Motion3d.ANKLE_L + o))
                H3.copy9(globals, 9 * (Motion3d.ANKLE_L + o), globals, 9 * (Motion3d.TOE_L + o))
                mo.fk(Motion3d.TOE_L + o)
            } else {
                H3.copy9(r, 0, globals, 9 * (Motion3d.HIP_L + o)); H3.copy9(r, 0, globals, 9 * (Motion3d.KNEE_L + o))
                H3.copy9(r, 0, globals, 9 * (Motion3d.ANKLE_L + o))
                mo.fk(Motion3d.KNEE_L + o); mo.fk(Motion3d.ANKLE_L + o)
                // the toes stay flat on the floor (bent up at the ball)
                H3.identity(globals, 9 * (Motion3d.TOE_L + o))
                mo.fk(Motion3d.TOE_L + o)
            }
        }
    }

    /** Joint [j]'s position: the pivot's place plus the turned rest offset from the pivot. */
    private fun place(j: Int) {
        for (k in 0 until 3) s[k] = rest[3 * j + k] - pivotRest[k]
        H3.apply(r, 0, s, 0, s, 3)
        for (k in 0 until 3) joints[3 * j + k] = pivotAt[k] + s[3 + k]
    }

    private fun arms(c: PlankClip) {
        for (sd in 0 until 2) {
            val a = if (sd == 0) 0 else 4
            val sg = if (sd == 0) 1.0 else -1.0
            mo.fk(Motion3d.ARM_L + a)
            if (c.forearms) {
                // elbow straight below the shoulder on the floor, forearm flat ahead
                mo.armTo(sd, wrist[3 * sd], wrist[3 * sd + 1], wrist[3 * sd + 2], sg * 0.05, -1.0, -0.3)
            } else {
                val f = c.elbowFlare * H3.DEG
                mo.armTo(sd, wrist[3 * sd], wrist[3 * sd + 1], wrist[3 * sd + 2], sg * sin(f), 0.25, -cos(f))
            }
            mo.fk(Motion3d.ELBOW_L + a)
            H3.copy9(handRot, 9 * sd, globals, 9 * (Motion3d.WRIST_L + a))
            mo.fk(Motion3d.WRIST_L + a)
        }
    }

    private fun prepare(c: PlankClip) {
        prepared = c
        val f = mo.frame
        val hands = listOf(f.handL, f.handR)
        require(hands.all { it.size >= 8 }) { "plank: body frame without hands" }
        if (c.knees) {
            require(f.kneeProfile.size >= 4) { "plank: body frame without the knee profile" }
            // the shin turned straight back from the thigh (the knee bent 90 deg, as the knee profile was measured), the
            // foot pointed along it (40 deg of plantar flexion)
            // and turned in about the thigh's line (KNEE_SHINS_IN), so the feet come together behind instead of a V
            val yin = DoubleArray(9); val x = DoubleArray(9)
            for (sd in 0 until 2) {
                val sg = if (sd == 0) 1.0 else -1.0
                H3.rodrigues(0.0, 1.0, 0.0, sg * KNEE_SHINS_IN, yin, 0)
                H3.rodrigues(1.0, 0.0, 0.0, PI / 2, x, 0)
                H3.mul(yin, 0, x, 0, shinRot, 9 * sd)
                H3.rodrigues(1.0, 0.0, 0.0, PI / 2 + 40 * H3.DEG, x, 0)
                H3.mul(yin, 0, x, 0, footRot, 9 * sd)
            }
        } else {
            for (k in 0 until 3) pivotRest[k] = (rest[3 * Motion3d.TOE_L + k] + rest[3 * Motion3d.TOE_R + k]) / 2
            pivotAt[0] = pivotRest[0]
            pivotAt[1] = pivotRest[1] - (f.soleYL + f.soleYR) / 2
            pivotAt[2] = 0.0
        }
        // flat hands: the fingers forward (turned out by handTurn; their own direction, not the whole hand's long axis,
        // which the thumb pulls aside), the palm down
        val g = DoubleArray(13)
        for (sd in 0 until 2) {
            val h = hands[sd]
            val sg = if (sd == 0) 1.0 else -1.0
            val turn = sg * c.handTurn * H3.DEG
            BodyDeformer.gripAxes(h, g)
            H3.alignFrames(g[0], g[1], g[2], h[3], h[4], h[5], sin(turn), 0.0, cos(turn), 0.0, -1.0, 0.0, handRot, 9 * sd, tmp)
        }
        val sw = mo.dist(Motion3d.ARM_L, Motion3d.ARM_R)
        // wrists: under the shoulders at the top. The top: the line angle where the arm is straight (elbow 6 deg); the
        // hands' height from the palm's offset; then the bottom: the angle where the elbow has bottomElbow.
        for (sd in 0 until 2) {
            val sg = if (sd == 0) 1.0 else -1.0
            wrist[3 * sd] = sg * c.handWidth * sw / 2
            wrist[3 * sd + 1] = hands[sd][6] + HAND_CLEAR
        }
        if (c.forearms) {
            // elbow 90: shoulder over the elbow, the elbow's underside on the floor, the forearm flat ahead
            thetaTop = solveTheta { th -> shoulderY(th) - (mo.lu[0] + ELBOW_FLOOR) }
            thetaBottom = thetaTop
            pose(c, thetaTop)
            for (sd in 0 until 2) {
                val a = if (sd == 0) 0 else 4
                mo.fk(Motion3d.ARM_L + a)
                wrist[3 * sd + 2] = joints[3 * (Motion3d.ARM_L + a) + 2] + mo.lf[sd]
                // forearms parallel, the hands a little inside the elbows (never a V with the hands wider)
                wrist[3 * sd] = joints[3 * (Motion3d.ARM_L + a)] - (if (sd == 0) FOREARM_IN else -FOREARM_IN)
                wrist[3 * sd + 1] = hands[sd][6] + HAND_CLEAR
            }
            support(c)
            return
        }
        val straight = reach(TOP_ELBOW)
        thetaTop = solveTheta { th -> shoulderToHandY(th) - straight }
        pose(c, thetaTop)
        for (sd in 0 until 2) { mo.fk(Motion3d.ARM_L + (if (sd == 0) 0 else 4)); wrist[3 * sd + 2] = joints[3 * (Motion3d.ARM_L + (if (sd == 0) 0 else 4)) + 2] }
        // the top again with the wrists' real place (width and fore-aft): each arm within its own reach (a body's
        // arms differ a little, most on the female LOD1: an average put her left wrist out of reach at the top, so
        // the arm locked straight and then snapped bent as the body went down, P2 review)
        thetaTop = solveTheta { th -> overReach(th, TOP_ELBOW) }
        thetaBottom = solveTheta { th -> overReach(th, c.bottomElbow) }
        support(c)
    }

    /** The support polygon: both hands (a palm's size around each wrist) and the feet's balls or the knees. */
    private fun support(c: PlankClip) {
        pose(c, thetaTop)
        val pts = ArrayList<DoubleArray>()
        for (sd in 0 until 2) {
            val hx = wrist[3 * sd]; val hz = wrist[3 * sd + 2]
            for (dx in doubleArrayOf(-0.04, 0.04)) for (dz in doubleArrayOf(-0.02, 0.09)) pts += doubleArrayOf(hx + dx, hz + dz)
            val j = if (c.knees) (if (sd == 0) Motion3d.KNEE_L else Motion3d.KNEE_R) else (if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R)
            for (dx in doubleArrayOf(-0.03, 0.03)) pts += doubleArrayOf(joints[3 * j] + dx, joints[3 * j + 2])
        }
        val h = BodyFrame.hull(pts)
        poly = DoubleArray(2 * h.size).also { for ((i, q) in h.withIndex()) { it[2 * i] = q[0]; it[2 * i + 1] = q[1] } }
    }

    private var poly = DoubleArray(0)

    /**
     * Kneeling: the knees roll on their kneecaps without slipping. For line angle [theta] the knee joint sits at the
     * profile's height h(theta) over the floor, and moves back by the integral of h as the line angle grows (the
     * no-slip condition for a convex shape turning about the floor: J' = (h', -h) per radian).
     */
    private fun kneePivot(theta: Double) {
        val prof = mo.frame.kneeProfile
        val step = 5 * H3.DEG
        val h = Profile.value(prof, step, theta)
        for (k in 0 until 3) pivotRest[k] = (rest[3 * Motion3d.KNEE_L + k] + rest[3 * Motion3d.KNEE_R + k]) / 2
        pivotAt[0] = pivotRest[0]; pivotAt[1] = h + KNEE_CLEAR; pivotAt[2] = -Profile.integral(prof, step, theta)
    }

    private fun reach(elbow: Double): Double {
        val l1 = (mo.lu[0] + mo.lu[1]) / 2; val l2 = (mo.lf[0] + mo.lf[1]) / 2
        return sqrt(l1 * l1 + l2 * l2 + 2 * l1 * l2 * cos(elbow * H3.DEG))
    }

    /** Arm [sd]'s shoulder-to-wrist distance with its elbow at [elbow] degrees. */
    private fun reach(elbow: Double, sd: Int): Double {
        val l1 = mo.lu[sd]; val l2 = mo.lf[sd]
        return sqrt(l1 * l1 + l2 * l2 + 2 * l1 * l2 * cos(elbow * H3.DEG))
    }

    private fun shoulderY(th: Double): Double { pose(prepared!!, th); mo.fk(Motion3d.ARM_L); return joints[3 * Motion3d.ARM_L + 1] }
    private fun shoulderToHandY(th: Double): Double = shoulderY(th) - wrist[1]
    /**
     * At line angle [th]: how far the more stretched arm's wrist is past where its elbow would be at [elbow] degrees
     * (m; increasing with the angle). 0: that arm has [elbow], the other one at least as much, so no wrist is ever
     * out of reach.
     */
    private fun overReach(th: Double, elbow: Double): Double {
        pose(prepared!!, th)
        var over = Double.NEGATIVE_INFINITY
        for (sd in 0 until 2) {
            val a = if (sd == 0) 0 else 4
            mo.fk(Motion3d.ARM_L + a)
            val dx = joints[3 * (Motion3d.ARM_L + a)] - wrist[3 * sd]; val dy = joints[3 * (Motion3d.ARM_L + a) + 1] - wrist[3 * sd + 1]
            val dz = joints[3 * (Motion3d.ARM_L + a) + 2] - wrist[3 * sd + 2]
            over = maxOf(over, sqrt(dx * dx + dy * dy + dz * dz) - reach(elbow, sd))
        }
        return over
    }

    /** The line angle in 2..60 deg where [g] (increasing with the angle) crosses 0, by bisection. */
    private inline fun solveTheta(g: (Double) -> Double): Double {
        var lo = 2 * H3.DEG; var hi = 60 * H3.DEG
        repeat(60) { val m = 0.5 * (lo + hi); if (g(m) > 0) hi = m else lo = m }
        return 0.5 * (lo + hi)
    }

    companion object {
        /** Elbow flexion at the top (degrees): never quite locked. */
        private const val TOP_ELBOW = 6.0
        /** Turned with the body line: pelvis, spine, neck, head, clavicles. */
        private val BODY = intArrayOf(Motion3d.PELVIS, Motion3d.SPINE1, Motion3d.SPINE2, Motion3d.SPINE3, Motion3d.NECK, Motion3d.HEAD, Motion3d.CLAV_L, Motion3d.CLAV_R)
        private val UPPER = intArrayOf(Motion3d.SPINE1, Motion3d.SPINE2, Motion3d.SPINE3, Motion3d.NECK, Motion3d.HEAD, Motion3d.CLAV_L, Motion3d.CLAV_R, Motion3d.HIP_L, Motion3d.HIP_R)
        /** The palm sits this much above the floor (m): the relaxed fingers' tips touch first. */
        private const val HAND_CLEAR = 0.0005
        /** The kneecap's clearance over the floor (m). */
        private const val KNEE_CLEAR = 0.0005
        /** The elbow joint's height when it rests on the floor (forearm plank, m). */
        private const val ELBOW_FLOOR = 0.0425
        /** Forearm plank: the wrists this far inside the shoulders (m), and the breath's line-angle dip per unit depth. */
        private const val FOREARM_IN = 0.02
        private const val FOREARM_BREATH = 0.15
        /** Knee push-up: each shin turned in about the thigh's line (radians), ankles together behind. */
        private val KNEE_SHINS_IN = 10 * H3.DEG
        /** Neck and head lifted from the body line (radians, extension): a neutral neck, not a hanging head. */
        private val NECK_LIFT = 6 * H3.DEG
        private val HEAD_LIFT = 14 * H3.DEG
    }
}
