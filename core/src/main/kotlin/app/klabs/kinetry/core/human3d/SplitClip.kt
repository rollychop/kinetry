package app.klabs.kinetry.core.human3d

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The lunge family (M3 batch 2): one leg in front, flat, the other behind on the ball of its foot, both on hip-width
 * "rails". The front knee's curve sets the pelvis height; the back foot's heel rises about its ball (the toes stay
 * flat on the floor) until the back knee has its curve's angle; the pelvis's fore-aft and side position put the
 * centre of mass where [share] says (0 = over the stance foot alone, 1 = over the moving foot alone).
 *
 * With a [step], one foot leaves home (feet side by side), swings to its place in the split stance, and comes back:
 * a forward lunge (the front foot steps) or a reverse lunge (the back foot steps). Before it lifts, the weight moves
 * over the other foot ([share] reaches 0), so the centre of mass stays inside the foot that carries it.
 *
 * Angles in degrees, times in seconds, lengths in leg lengths (hip-to-ankle) unless named.
 * @property front side of the front leg (0 = left, 1 = right).
 * @property length front ankle to back ball, fore-aft, in leg lengths.
 * @property width ankle-to-ankle width in hip-joint widths (split stance and home).
 * @property kneeFront / kneeBack anatomical knee flexion of each leg.
 * @property share the moving foot's share of the weight (no step: the front foot's).
 * @property drive which knee curve sets the pelvis height while both feet are down: 0 the front leg's, 1 the back
 *   leg's (a forward lunge hands over to the back leg before the front foot lifts, and back after it lands).
 */
class SplitClip(
    id: String,
    period: Double,
    val front: Int,
    val length: Double,
    val width: Double,
    val toeOut: Double,
    val kneeFront: Curve,
    val kneeBack: Curve,
    val lean: Curve,
    val share: Curve,
    val drive: Curve,
    val armFlex: Curve,
    val armAbd: Curve,
    val elbow: Curve,
    val step: Step? = null,
    keys: DoubleArray,
) : Move3d(id, period) {
    /** The moving foot (front or back) and its two swings: home -> split [out0, out1], split -> home [back0, back1]. */
    class Step(
        val moving: Int, val out0: Double, val out1: Double, val back0: Double, val back1: Double, val lift: Double,
        /**
         * A quick step whose centre of mass travels toward the landing foot while the foot is in the air (a forward
         * lunge falls into its step): the support is then the stance foot plus the footprint it steps to. Otherwise
         * the weight stays over the stance foot until the moving foot is down (a reverse lunge).
         */
        val dynamic: Boolean = false,
    )

    override val keyTimes: DoubleArray = keys.copyOf()

    /**
     * A step swings a leg like a walking stride; walking knees and feet reach several thousand deg/s^2 (Winter's
     * gait data), so the smoothness bound for a stepping clip is 5000 (a fixed split squat keeps 800).
     */
    override val maxAccel: Double get() = if (step != null) 5000.0 else 800.0

    override fun stillTime(): Double {
        var best = 0.0; var bk = -1e9
        for (i in 0 until 200) {
            val t = period * i / 200
            val k = kneeFront.at(t)
            if (k > bk) { bk = k; best = t }
        }
        return best
    }

    /** Where foot [side] is at [time]: 0 home (flat), 1 swinging, 2 in the split stance. */
    fun footState(side: Int, time: Double): Int {
        val st = step ?: return 2
        val movingSide = if (st.moving == FRONT) front else 1 - front
        val x = ((time % period) + period) % period
        if (side != movingSide) return if (x > st.out1 && x < st.back0) 2 else 0
        return when {
            x < st.out0 || x >= st.back1 -> 0
            x <= st.out1 || x >= st.back0 -> 1
            else -> 2
        }
    }

    override fun contacts(time: Double): Int {
        var c = 0
        for (sd in 0 until 2) {
            val st = footState(sd, time)
            if (st == 0 || (st == 2 && sd == front)) c = c or (if (sd == 0) FOOT_L else FOOT_R)
            else if (st == 2) c = c or (if (sd == 0) BALL_L else BALL_R)
        }
        return c
    }

    companion object {
        const val FRONT = 0
        const val BACK = 1
    }
}

/** Poses a [SplitClip] (allocation-free per frame after its first frame). */
internal class SplitSolver(private val mo: Motion3d) {
    private val rest = mo.rest
    private val joints = mo.joints
    private val globals = mo.globals
    private var prepared: SplitClip? = null
    private val yaw = DoubleArray(18)
    /** Per side: home ball (toe joint) x, y, z and the split-stance ball. */
    private val homeBall = DoubleArray(6)
    private val splitBall = DoubleArray(6)
    /** Rest ankle minus rest toe joint, per side (rest frame), and turned to the clip's toe-out. */
    private val footRest = DoubleArray(6)
    private val footVec = DoubleArray(6)
    /** The back foot's heel lift at the moment it lands from a reverse step (degrees). */
    private var landPitch = 0.0
    /** ... and the moment it lifts to step home. */
    private var liftPitch = 0.0
    // support polygons: home (both flat), stance foot alone (each side), split (front flat + back toes)
    private var polyHome = DoubleArray(0)
    private val polyOne = arrayOf(DoubleArray(0), DoubleArray(0))
    private var polySplit = DoubleArray(0)
    /** A dynamic step's support while the foot is in the air: the stance foot and the footprint it steps to. */
    private var polyStep = DoubleArray(0)
    /** Balance points: home mid-foot, split mid-foot (front) or ball (back), per side (x, z). */
    private val homeMid = DoubleArray(4)
    private val splitMid = DoubleArray(4)
    private val legLen = DoubleArray(2)

    // per frame
    private var clip: SplitClip? = null
    private var time = 0.0
    private val ball = DoubleArray(6)
    private val pitch = DoubleArray(2)
    private val state = IntArray(2)
    private var shareNow = 0.0
    private val s = DoubleArray(48)
    private val r = DoubleArray(27)
    private var targetX = 0.0; private var targetZ = 0.0
    private var kF = 0.0; private var kB = 0.0; private var leanNow = 0.0; private var driveNow = 0.0

    fun evaluate(c: SplitClip, t: Double, out: Pose3d) {
        if (prepared !== c) prepare(c)
        mo.groundShift = 0.0
        frameAt(c, t)
        balance()
        // the IK misses of the final pose only (Newton's trial poses may reach further)
        mo.ikMiss = 0.0
        solveAt(lastX, lastZ)
        mo.comMargin = mo.margin(mo.com[0], mo.com[2])
        mo.footPitch[0] = pitch[0]; mo.footPitch[1] = pitch[1]
        mo.emit(out)
    }

    /** Sets everything that does not depend on the pelvis position. */
    private fun frameAt(c: SplitClip, t: Double) {
        clip = c; time = t
        kF = c.kneeFront.at(t).coerceAtLeast(Motion3d.MIN_KNEE)
        kB = c.kneeBack.at(t).coerceAtLeast(Motion3d.MIN_KNEE)
        leanNow = c.lean.at(t)
        driveNow = c.drive.at(t).coerceIn(0.0, 1.0)
        mo.flexNow = c.armFlex.at(t); mo.abdNow = c.armAbd.at(t); mo.elbowNow = c.elbow.at(t); mo.supNow = 0.0
        shareNow = c.share.at(t).coerceIn(0.0, 1.0)
        val back = 1 - c.front
        val moving = c.step?.let { if (it.moving == SplitClip.FRONT) c.front else back } ?: -1
        for (sd in 0 until 2) {
            state[sd] = c.footState(sd, t)
            when (state[sd]) {
                0 -> { copy3(homeBall, sd, ball, sd); pitch[sd] = 0.0 }
                2 -> copy3(splitBall, sd, ball, sd) // pitch of a back foot is solved later
                else -> {
                    val st = c.step!!
                    val x = ((t % c.period) + c.period) % c.period
                    val outward = x <= st.out1
                    val w = travel(c, t, sd)
                    val e = if (outward) w else 1 - w
                    for (k in 0 until 3) ball[3 * sd + k] = homeBall[3 * sd + k] + w * (splitBall[3 * sd + k] - homeBall[3 * sd + k])
                    ball[3 * sd + 1] += st.lift * mo.frame.heightM * sin(PI * e)
                    // the heel rises late on the way back and drops late on the way home, while the foot is far from the hip
                    pitch[sd] = if (sd != back) 0.0 else if (outward) smoother(e / 0.85) * landPitch else (1 - smoother((e - 0.15) / 0.85)) * liftPitch
                }
            }
        }
        // the balance target: between the feet that carry weight
        val sm = if (moving >= 0) moving else c.front
        val other = 1 - sm
        // a foot in the air counts where it is on its way (its home and split balance points mixed as it travels), so
        // the target moves without a jump at lift-off and landing
        val wm = travel(c, t, sm)
        val mx = homeMid[2 * sm] + wm * (splitMid[2 * sm] - homeMid[2 * sm])
        val mz = homeMid[2 * sm + 1] + wm * (splitMid[2 * sm + 1] - homeMid[2 * sm + 1])
        // a back foot that stays put moves its balance point from mid-foot to its ball as its heel may rise: while the
        // back leg sets the height (drive 1) its heel is down
        val ow = if (state[other] != 2) 0.0 else if (other == back && moving >= 0) 1 - driveNow else 1.0
        val ox = homeMid[2 * other] + ow * (splitMid[2 * other] - homeMid[2 * other])
        val oz = homeMid[2 * other + 1] + ow * (splitMid[2 * other + 1] - homeMid[2 * other + 1])
        targetX = ox + shareNow * (mx - ox); targetZ = oz + shareNow * (mz - oz)
        val dyn = c.step?.dynamic == true
        mo.support = when {
            dyn && (state[0] == 1 || state[1] == 1) -> polyStep
            state[0] == 1 -> polyOne[1]
            state[1] == 1 -> polyOne[0]
            state[0] == 2 || state[1] == 2 -> polySplit
            else -> polyHome
        }
    }

    /**
     * Where foot [sd] is between home (0) and its split place (1): 0/1 while planted, a C2 ease while it swings (no
     * speed or acceleration at lift-off and landing).
     */
    private fun travel(c: SplitClip, t: Double, sd: Int): Double {
        val st = c.footState(sd, t)
        if (st != 1) return if (st == 2) 1.0 else 0.0
        val s = c.step!!
        val x = ((t % c.period) + c.period) % c.period
        val outward = x <= s.out1
        val u = (if (outward) (x - s.out0) / (s.out1 - s.out0) else (x - s.back0) / (s.back1 - s.back0)).coerceIn(0.0, 1.0)
        val e = u * u * u * (u * (6 * u - 15) + 10)
        return if (outward) e else 1 - e
    }

    /** C2 ease of x clamped to 0..1 (no speed or acceleration at either end). */
    private fun smoother(x: Double): Double {
        val u = x.coerceIn(0.0, 1.0)
        return u * u * u * (u * (6 * u - 15) + 10)
    }

    /** Newton on the pelvis's side and fore-aft position: the centre of mass on the target. */
    private fun balance() {
        var x = rest[3 * Motion3d.PELVIS]; var z = targetZ - 0.02
        for (it in 0 until 12) {
            solve(x, z)
            val fx = mo.com[0] - targetX; val fz = mo.com[2] - targetZ
            if (abs(fx) < 1e-9 && abs(fz) < 1e-9) break
            val h = 1e-5
            solve(x + h, z); val axx = (mo.com[0] - targetX - fx) / h; val azx = (mo.com[2] - targetZ - fz) / h
            solve(x, z + h); val axz = (mo.com[0] - targetX - fx) / h; val azz = (mo.com[2] - targetZ - fz) / h
            val det = axx * azz - axz * azx
            if (abs(det) < 1e-9) break
            x -= (azz * fx - axz * fz) / det
            z -= (-azx * fx + axx * fz) / det
        }
        lastX = x; lastZ = z
    }

    private var lastX = 0.0; private var lastZ = 0.0

    private fun solveAt(px: Double, pz: Double) = solve(px, pz)

    private fun solve(px: Double, pz: Double) {
        val c = clip!!
        val l = leanNow * H3.DEG
        mo.rotX(0.65 * l, Motion3d.SPINE1); mo.rotX(0.8 * l, Motion3d.SPINE2); mo.rotX(l, Motion3d.SPINE3)
        mo.rotX(0.35 * l, Motion3d.NECK); mo.rotX(0.0, Motion3d.HEAD)
        H3.copy9(globals, 9 * Motion3d.SPINE3, globals, 9 * Motion3d.CLAV_L); H3.copy9(globals, 9 * Motion3d.SPINE3, globals, 9 * Motion3d.CLAV_R)
        mo.rotX(0.5 * l, Motion3d.PELVIS)
        mo.pelvisTilt = 0.5 * l
        // the pelvis height: from the front leg's knee curve, the back leg's, or a smooth mix of the two ([SplitClip.drive])
        // while the weight moves from one to the other; a foot in the air never sets it
        val back = 1 - c.front
        val wd = when { state[c.front] == 1 -> 1.0; state[back] == 1 -> 0.0; else -> driveNow }
        var py = 0.0
        if (wd < 1.0) py += (1 - wd) * heightFor(c.front, kF, px, pz)
        if (wd > 0.0) py += wd * heightFor(back, kB, px, pz)
        // never higher than every leg can reach with its knee a little bent (a planted foot flat, a swinging foot where
        // it is): a smooth min, so a leg never snaps straight (the IK's kink) and a stepping foot always gets there
        // (how much the limit counts, [reachWeight], fades to nothing for a back foot on its ball, whose heel rises
        // to reach instead)
        for (sd in 0 until 2) {
            val w = reachWeight(c, sd)
            if (w <= 0.0) continue
            val hm = heightFor(sd, REACH_KNEE, px, pz, pitchFor = if (state[sd] == 1) Double.NaN else 0.0)
            val dd = py - hm
            py -= w * (py - 0.5 * (py + hm - sqrt(dd * dd + REACH_SOFT * REACH_SOFT)))
        }
        joints[0] = px; joints[1] = py; joints[2] = pz
        for (j in UPPER) mo.fk(j)
        // the back foot, planted on its ball in the split stance: the heel rises until the back knee has its angle (none
        // while the back knee's curve leaves the leg slack: the foot stays flat)
        if (state[back] == 2) pitch[back] = backPitch(back, kB)
        for (sd in 0 until 2) leg(sd)
        for (sd in 0 until 2) {
            val a = if (sd == 0) 0 else 4
            mo.fk(Motion3d.ARM_L + a)
            mo.armAngles(sd)
            mo.fk(Motion3d.ELBOW_L + a)
            mo.hand(sd)
            mo.fk(Motion3d.WRIST_L + a)
        }
        mo.computeCom(0.0, Prop.NONE, jointFeet = true)
    }

    /**
     * Weight of leg [sd]'s reach limit: 1 for a flat foot (home, the front foot) and a swinging front foot; 0 for a
     * back foot on its ball, except while the back leg itself sets the height ([SplitClip.drive]); a back foot stepping
     * between the two eases from one to the other with its travel (no jump at lift-off or landing).
     */
    private fun reachWeight(c: SplitClip, sd: Int): Double {
        val back = 1 - c.front
        if (sd != back) return 1.0
        return when (state[sd]) {
            0 -> 1.0
            1 -> 1 - travel(c, time, sd)
            else -> if (c.step != null && c.step.moving == SplitClip.FRONT) driveNow else 0.0
        }
    }

    /** Pelvis height that gives leg [sd] the knee angle [knee] (degrees) to its foot, set flat (heel down). */
    /** ... with the foot at heel lift [pitchFor] (degrees; NaN: as it is now). */
    private fun heightFor(sd: Int, knee: Double, px: Double, pz: Double, pitchFor: Double = 0.0): Double {
        val keep = pitch[sd]
        if (!pitchFor.isNaN()) pitch[sd] = pitchFor
        ankleOf(sd, s, 0)
        pitch[sd] = keep
        val hj = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
        mo.relRest(hj, Motion3d.PELVIS, s, 3)
        H3.apply(globals, 9 * Motion3d.PELVIS, s, 3, s, 6)
        val k = knee * H3.DEG
        val d = sqrt(mo.lt[sd] * mo.lt[sd] + mo.ls[sd] * mo.ls[sd] + 2 * mo.lt[sd] * mo.ls[sd] * cos(k))
        val dx = s[0] - px - s[6]; val dz = s[2] - pz - s[8]
        return s[1] + sqrt(maxOf(d * d - dx * dx - dz * dz, 0.0)) - s[7]
    }

    /** The heel lift (degrees, >= 0, smooth near 0) about the ball that gives the back knee [knee] degrees. */
    private fun backPitch(sd: Int, knee: Double): Double {
        val k = knee * H3.DEG
        wantGap = sqrt(mo.lt[sd] * mo.lt[sd] + mo.ls[sd] * mo.ls[sd] + 2 * mo.lt[sd] * mo.ls[sd] * cos(k))
        // the hip-ankle distance falls as the heel rises (the ankle swings up toward the hip)
        var lo = -20.0; var hi = 85.0
        if (gap(sd, lo) < 0) return softPos(lo)
        if (gap(sd, hi) > 0) return softPos(hi)
        for (i in 0 until 40) {
            val mid = 0.5 * (lo + hi)
            if (gap(sd, mid) > 0) lo = mid else hi = mid
        }
        return softPos(0.5 * (lo + hi))
    }

    private var wantGap = 0.0

    /** Hip-to-ankle distance minus [wantGap] with the heel lifted [p] degrees. */
    private fun gap(sd: Int, p: Double): Double {
        val hj = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
        pitch[sd] = p
        ankleOf(sd, s, 12)
        val ex = s[12] - joints[3 * hj]; val ey = s[13] - joints[3 * hj + 1]; val ez = s[14] - joints[3 * hj + 2]
        return sqrt(ex * ex + ey * ey + ez * ez) - wantGap
    }

    /**
     * max(p, 0) with a rounded corner (C1, exactly 0 for p <= 0, p - [SOFT]/2 from [SOFT] up): a flat back foot rises
     * without a jolt, and stays exactly flat while the back leg's own curve sets the height (a forward lunge's landing).
     */
    private fun softPos(p: Double): Double = when {
        p <= 0 -> 0.0
        p < SOFT -> p * p / (2 * SOFT)
        else -> p - SOFT / 2
    }

    /** Ankle of foot [sd] (its ball, heel lift and turn) into out[o..o+2]; its rotation into r[9 sd]. */
    private fun ankleOf(sd: Int, out: DoubleArray, o: Int) {
        H3.rodrigues(1.0, 0.0, 0.0, pitch[sd] * H3.DEG, r, 18)
        H3.mul(yaw, 9 * sd, r, 18, r, 9 * sd)
        H3.apply(r, 9 * sd, footRest, 3 * sd, out, o)
        for (k in 0 until 3) out[o + k] += ball[3 * sd + k]
    }

    private fun leg(sd: Int) {
        val o = if (sd == 0) 0 else 4
        ankleOf(sd, s, 18)
        mo.legTo(sd, s[18], s[19], s[20], mo.fwd[3 * sd], 0.0, mo.fwd[3 * sd + 2])
        H3.copy9(r, 9 * sd, globals, 9 * (Motion3d.ANKLE_L + o))
        H3.copy9(yaw, 9 * sd, globals, 9 * (Motion3d.TOE_L + o))
        mo.fk(Motion3d.TOE_L + o)
    }

    private fun prepare(c: SplitClip) {
        val back = 1 - c.front
        val hipW = mo.hipWidth
        for (sd in 0 until 2) {
            val sg = if (sd == 0) 1.0 else -1.0
            val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
            val tj = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
            legLen[sd] = mo.lt[sd] + mo.ls[sd]
            H3.rodrigues(0.0, 1.0, 0.0, sg * c.toeOut * H3.DEG, yaw, 9 * sd)
            for (k in 0 until 3) footRest[3 * sd + k] = rest[3 * a + k] - rest[3 * tj + k]
            H3.apply(yaw, 9 * sd, footRest, 3 * sd, footVec, 3 * sd)
            // home: the ankle at half the width, its own sole on the floor, at the rest fore-aft place
            val ay = rest[3 * a + 1] - (if (sd == 0) mo.frame.soleYL else mo.frame.soleYR)
            homeBall[3 * sd] = sg * c.width * hipW / 2 - footVec[3 * sd]
            homeBall[3 * sd + 1] = ay - footVec[3 * sd + 1]
            homeBall[3 * sd + 2] = rest[3 * a + 2] - footVec[3 * sd + 2]
        }
        // split: the front ankle ahead of the back ball by [length] leg lengths, centred on the home place for a split
        // squat; a step keeps the foot that stays at home where it is
        val len = c.length * (legLen[0] + legLen[1]) / 2
        val st = c.step
        for (sd in 0 until 2) copy3(homeBall, sd, splitBall, sd)
        val f = c.front
        when {
            st == null -> {
                val mid = (homeBall[3 * f + 2] + footVec[3 * f + 2] + homeBall[3 * back + 2]) / 2
                splitBall[3 * f + 2] = mid + len / 2 - footVec[3 * f + 2]
                splitBall[3 * back + 2] = mid - len / 2
            }
            st.moving == SplitClip.FRONT -> splitBall[3 * f + 2] = homeBall[3 * back + 2] + len - footVec[3 * f + 2]
            else -> splitBall[3 * back + 2] = homeBall[3 * f + 2] + footVec[3 * f + 2] - len
        }
        // foot outlines on the floor: whole sole (flat) or the part ahead of the ball's heel side (on the ball)
        fun sole(sd: Int, b: DoubleArray, toesOnly: Boolean): List<DoubleArray> {
            val a = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
            val sole = mo.soles[sd]
            val out = ArrayList<DoubleArray>()
            for (i in 0 until sole.size / 2) {
                s[0] = sole[2 * i] - rest[3 * a]; s[1] = 0.0; s[2] = sole[2 * i + 1] - rest[3 * a + 2]
                H3.apply(yaw, 9 * sd, s, 0, s, 3)
                val x = b[3 * sd] + footVec[3 * sd] + s[3]; val z = b[3 * sd + 2] + footVec[3 * sd + 2] + s[5]
                // the toe pad: everything ahead of 1 cm behind the ball
                val along = (x - b[3 * sd]) * yaw[9 * sd + 2] + (z - b[3 * sd + 2]) * yaw[9 * sd + 8]
                if (!toesOnly || along > -BALL_BACK) out += doubleArrayOf(x, z)
            }
            if (toesOnly) {
                // the ball's own width at the joint (the pad's back edge), so the polygon has area
                val sg = if (sd == 0) 1.0 else -1.0
                for (w in doubleArrayOf(-0.04, 0.035)) out += doubleArrayOf(b[3 * sd] + sg * w * yaw[9 * sd] - BALL_BACK * yaw[9 * sd + 2], b[3 * sd + 2] + sg * w * yaw[9 * sd + 6] - BALL_BACK * yaw[9 * sd + 8])
            }
            return out
        }
        fun poly(pts: List<DoubleArray>): DoubleArray {
            val h = BodyFrame.hull(pts)
            return DoubleArray(2 * h.size).also { for ((i, p) in h.withIndex()) { it[2 * i] = p[0]; it[2 * i + 1] = p[1] } }
        }
        val homeL = sole(0, homeBall, false); val homeR = sole(1, homeBall, false)
        polyHome = poly(homeL + homeR)
        polyOne[0] = poly(homeL); polyOne[1] = poly(homeR)
        polySplit = poly(sole(f, splitBall, false) + sole(back, splitBall, true))
        val moving = if (st == null) f else if (st.moving == SplitClip.FRONT) f else back
        polyStep = poly(sole(1 - moving, homeBall, false) + sole(moving, splitBall, moving == f))
        for (sd in 0 until 2) {
            mid(sole(sd, homeBall, false), homeMid, sd)
            if (sd == f) mid(sole(sd, splitBall, false), splitMid, sd)
            else { splitMid[2 * sd] = splitBall[3 * sd]; splitMid[2 * sd + 1] = splitBall[3 * sd + 2] }
            // the knee-tracking pole and the dorsiflexion measure use the foot's own axis
            mo.fwd[3 * sd] = yaw[9 * sd + 2]; mo.fwd[3 * sd + 1] = 0.0; mo.fwd[3 * sd + 2] = yaw[9 * sd + 8]
            val kn = if (sd == 0) Motion3d.KNEE_L else Motion3d.KNEE_R
            val an = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
            for (k in 0 until 3) s[k] = rest[3 * kn + k] - rest[3 * an + k]
            H3.apply(yaw, 9 * sd, s, 0, s, 3)
            mo.shinTilt0[sd] = Math.toDegrees(kotlin.math.atan2(s[3] * mo.fwd[3 * sd] + s[5] * mo.fwd[3 * sd + 2], s[4]))
        }
        prepared = c
        // a reverse step lands the back foot on its ball at the heel lift the split stance has at that moment
        landPitch = 0.0; liftPitch = 0.0
        if (st != null && st.moving == SplitClip.BACK) {
            frameAt(c, st.out1 + 1e-9); balance(); landPitch = pitch[back]
            frameAt(c, st.back0 - 1e-9); balance(); liftPitch = pitch[back]
        }
    }

    /** Mid-foot of an outline (heel to toe along its own long axis at [Motion3d.MIDFOOT]), into out[2 sd]. */
    private fun mid(pts: List<DoubleArray>, out: DoubleArray, sd: Int) {
        val fx = yaw[9 * sd + 2]; val fz = yaw[9 * sd + 8]
        var lo = 1e9; var hi = -1e9; var cx = 0.0; var cz = 0.0
        for (p in pts) { val a = p[0] * fx + p[1] * fz; lo = minOf(lo, a); hi = maxOf(hi, a); cx += p[0]; cz += p[1] }
        cx /= pts.size; cz /= pts.size
        val ca = cx * fx + cz * fz
        val along = lo + Motion3d.MIDFOOT * (hi - lo) - ca
        out[2 * sd] = cx + along * fx; out[2 * sd + 1] = cz + along * fz
    }

    private fun copy3(a: DoubleArray, sd: Int, b: DoubleArray, sb: Int) { for (k in 0 until 3) b[3 * sb + k] = a[3 * sd + k] }

    companion object {
        private val UPPER = intArrayOf(Motion3d.SPINE1, Motion3d.SPINE2, Motion3d.SPINE3, Motion3d.NECK, Motion3d.HEAD, Motion3d.CLAV_L, Motion3d.CLAV_R, Motion3d.HIP_L, Motion3d.HIP_R)
        /** Rounded corner of the heel lift at 0 (degrees). */
        private const val SOFT = 8.0
        /** The knee angle (degrees) and softness (m) of the reach limit on the pelvis height. */
        private const val REACH_KNEE = 5.0
        private const val REACH_SOFT = 0.025
        /** The toe pad reaches this far behind the ball joint (m). */
        private const val BALL_BACK = 0.012
    }
}
