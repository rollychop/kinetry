package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.human3d.Motion3d.Companion.HEAD
import app.klabs.kinetry.core.human3d.Motion3d.Companion.NECK
import app.klabs.kinetry.core.human3d.Motion3d.Companion.SPINE1
import app.klabs.kinetry.core.human3d.Motion3d.Companion.SPINE2
import app.klabs.kinetry.core.human3d.Motion3d.Companion.SPINE3
import app.klabs.kinetry.core.human3d.PoseKit.Companion.SUPINE
import app.klabs.kinetry.core.human3d.PoseKit.Companion.down
import app.klabs.kinetry.core.human3d.PoseKit.Companion.turned
import app.klabs.kinetry.core.human3d.PoseKit.Companion.unit
import app.klabs.kinetry.core.human3d.PoseKit.Companion.vec

/**
 * Packs P3 batch B1, yoga and floor basics (reviews/3d-packs-plan.md §7 P3): each move shows the first side its
 * catalog steps describe (app/src/main/assets/content/exercises.json), its form cues checked against the sources in
 * reviews/3d-b1.md. A hold plays as a slow breath (6 s); cat-cow as its own slow cycle.
 */
object YogaClips {
    const val BREATH = 6.0
    private const val IN = 2.6
    /** 0 at the end of an exhale, 1 at the top of an inhale (monotone, so a hold turns smoothly). */
    private val breath = Curve.of(BREATH, 0.0, 0.0, IN, 1.0)
    private val BREATH_KEYS = doubleArrayOf(0.0, IN)

    private const val L = 0; private const val R = 1
    private val FWD = vec(0.0, 0.0, 1.0); private val BACK = vec(0.0, 0.0, -1.0); private val UP = vec(0.0, 1.0, 0.0)

    /** A held pose: [f] builds it for breath b in 0..1. */
    private fun hold(id: String, bits: Int, plants: Int = 0, elbow: Double = 6.0, level: Pair<Set<String>, Set<String>>? = null,
                     more: List<Set<String>> = emptyList(), byExtra: Boolean = false, f: PoseKit.(Double) -> Unit) =
        object : PoseMove(id, BREATH, BREATH_KEYS, IN, bits, plants) {
            override fun build(k: PoseKit, t: Double) = k.f(breath.at(t))
            override val plantElbow: Double get() = elbow
            override val level: Pair<Set<String>, Set<String>>? get() = level
            override val levelMore: List<Set<String>> get() = more
            override val levelByExtra: Boolean get() = byExtra
        }

    /** Lying on the back, also leveled: the heels (extra 0, the legs' lift) and the back of the head (extra 1, the neck). */
    private val HEELS = setOf("ankle_l", "ankle_r"); private val HEELS_L = setOf("ankle_l"); private val SKULL = setOf("head")

    /** Lying on the back: the pelvis and the upper back rest on the floor together. */
    private val ON_BACK = setOf("pelvis", "hip_l", "hip_r") to setOf("spine3", "spine2", "clav_l", "clav_r")

    /** The kneecap or a foot's forward turned out about the limb axis [d] by [deg] on side [sd] (external rotation). */
    private fun out(sd: Int, v: DoubleArray, d: DoubleArray, deg: Double) = turned(v, d, if (sd == 0) -deg else deg)

    /** A foot pointed by [plantar] degrees (toes away from the shin) and turned out by [outDeg] (body vectors). */
    private fun footPointed(sd: Int, plantar: Double, outDeg: Double): Pair<DoubleArray, DoubleArray> {
        val rx = PoseKit.rot(1.0, 0.0, 0.0, plantar)
        val toe = DoubleArray(3).also { H3.apply(rx, 0, FWD, 0, it, 0) }
        val sole = DoubleArray(3).also { H3.apply(rx, 0, UP, 0, it, 0) }
        val axis = vec(0.0, -1.0, 0.0)
        return out(sd, toe, axis, outDeg) to out(sd, sole, axis, outDeg)
    }

    /** Mountain pose (Tadasana): feet hip-width, toes forward, knees soft, arms long by the sides, palms in. */
    val MOUNTAIN: PoseMove = hold("mountain_pose", Move3d.FOOT_L or Move3d.FOOT_R, Move3d.FOOT_L or Move3d.FOOT_R) { b ->
        pelvisAt(0.0, 0.9, 0.0)
        pelvisTurn(0.0)
        turn(SPINE1, 0.0); turn(SPINE2, -0.6 * b); turn(SPINE3, -1.2 * b)
        turn(NECK, 1.0); turn(HEAD, -1.0 + 0.5 * b)
        for (sd in 0..1) {
            val sg = if (sd == 0) 1.0 else -1.0
            leg(sd, down(sd, 0.0, 0.0), FWD, 4.0, unit(sg * 0.07, 0.0, 1.0), UP)
            val up = down(sd, 0.0, 7.0 + 1.5 * b)
            arm(sd, up, BACK, 9.0)
        }
    }

    /** Corpse pose (Savasana): on the back, legs long and apart, the feet falling open, arms away from the body, palms up. */
    val CORPSE: PoseMove = hold("corpse_pose", Move3d.FOOT_L or Move3d.FOOT_R or PoseMove.SEAT_ON or PoseMove.BACK_ON or PoseMove.HEAD_ON or Move3d.HAND_L or Move3d.HAND_R,
        Move3d.HAND_L or Move3d.HAND_R, elbow = 14.0, level = ON_BACK, more = listOf(HEELS, SKULL)) { b ->
        body(SUPINE)
        pelvisAt(0.0, 0.2, -0.1)
        pelvisTurn(0.0)
        turn(SPINE1, SUP_SPINE); turn(SPINE2, SUP_SPINE - 0.5 * b); turn(SPINE3, -1.0 * b)
        turn(NECK, SUP_NECK + extra[1]); turn(HEAD, SUP_HEAD)
        for (sd in 0..1) {
            val th = down(sd, extra[0], 9.0)
            val (toe, sole) = footPointed(sd, 38.0, 0.0)
            leg(sd, th, out(sd, FWD, th, 35.0), 3.0, out(sd, toe, th, 40.0), out(sd, sole, th, 40.0))
            val up = down(sd, -12.0, 28.0)
            arm(sd, up, unit(0.0, 0.3, -1.0), 12.0, up, FWD)
        }
    }

    /**
     * Downward-facing dog (Adho Mukha Svanasana): hands shoulder-width, fingers forward, feet hip-width, heels toward
     * the floor; hips lifted up and back, a long spine in line with the arms, the head between the arms, knees soft.
     */
    val DOWN_DOG: PoseMove = object : PoseMove("downward_dog", BREATH, BREATH_KEYS, IN, Move3d.FOOT_L or Move3d.FOOT_R or Move3d.HAND_L or Move3d.HAND_R,
        Move3d.FOOT_L or Move3d.FOOT_R or Move3d.HAND_L or Move3d.HAND_R) {
        override fun build(k: PoseKit, t: Double) {
            val b = breath.at(t)
            k.pelvisAt(0.0, 0.9, 0.0)
            k.pelvisTurn(DD_PELVIS)
            k.turn(SPINE1, 7.0 - 1.0 * b); k.turn(SPINE2, 6.0 - 1.0 * b); k.turn(SPINE3, 5.0 - 1.0 * b)
            k.turn(NECK, 4.0); k.turn(HEAD, 6.0)
            val trunk = DD_PELVIS + 18.0 - 3.0 * b
            for (sd in 0..1) {
                val sg = if (sd == 0) 1.0 else -1.0
                val th = down(sd, -DD_LEG, 2.0)
                val kc = PoseKit.unit(0.0, -kotlin.math.sin(DD_LEG * H3.DEG), kotlin.math.cos(DD_LEG * H3.DEG))
                k.leg(sd, th, kc, 7.0, unit(sg * 0.03, 0.0, 1.0), UP)
                // the arms in line with the trunk, a little wider than the shoulders; the elbows' points out and back
                val up = PoseKit.unit(sg * 0.10, kotlin.math.cos(trunk * H3.DEG), kotlin.math.sin(trunk * H3.DEG))
                k.arm(sd, up, unit(sg * 1.0, -0.3, 0.0), 4.0, unit(sg * 0.08, 0.0, 1.0), vec(0.0, 1.0, 0.0))
            }
        }
    }
    private const val DD_PELVIS = 124.5
    private const val DD_LEG = 24.0

    /** Child's pose (Balasana): knees apart, big toes together, hips toward the heels, forehead down, arms back by the feet, palms up. */
    val CHILD: PoseMove = hold("child_pose", Move3d.KNEE_L or Move3d.KNEE_R or PoseMove.SHIN_L_ON or PoseMove.SHIN_R_ON or PoseMove.HEAD_ON or Move3d.HAND_L or Move3d.HAND_R,
        Move3d.HAND_L or Move3d.HAND_R, elbow = 10.0, level = setOf("knee_l", "knee_r") to setOf("head"), more = listOf(setOf("ankle_l", "ankle_r")), byExtra = true) { b ->
        pelvisTurn(CH_PELVIS)
        hipsAt(0.0, 0.32, 0.0)
        turn(SPINE1, 13.0 + 0.8 * b); turn(SPINE2, 13.0 - 0.4 * b); turn(SPINE3, 10.0 - 0.4 * b)
        turn(NECK, 9.0 + extra[0]); turn(HEAD, 6.0)
        for (sd in 0..1) {
            val sg = if (sd == 0) 1.0 else -1.0
            val th = down(sd, CH_THIGH, 16.0)
            val kc = PoseKit.unit(0.0, kotlin.math.sin(CH_THIGH * H3.DEG), kotlin.math.cos(CH_THIGH * H3.DEG))
            leg(sd, th, out(sd, kc, th, -12.0), 138.0 + extra[1] / 3, unit(-sg * 0.12, 0.12, -1.0), unit(0.0, 1.0, 0.1))
            val up = unit(sg * 0.34, -0.54, -0.77)
            arm(sd, up, unit(sg * 0.5, -1.0, 0.0), 8.0, up, unit(-sg * 0.3, 1.0, 0.0))
        }
    }
    private const val CH_PELVIS = 78.0
    private const val CH_THIGH = 48.0

    /** Cat-cow (Marjaryasana-Bitilasana): hands under the shoulders, knees under the hips; inhale into cow, exhale into cat. */
    const val CAT_COW_PERIOD = 8.0
    private val catCow = Curve.of(CAT_COW_PERIOD, 0.0, -1.0, 0.7, -1.0, 3.7, 1.0, 4.4, 1.0)
    val CAT_COW: PoseMove = object : PoseMove("cat_cow", CAT_COW_PERIOD, doubleArrayOf(0.0, 0.7, 3.7, 4.4), 4.0,
        Move3d.KNEE_L or Move3d.KNEE_R or PoseMove.SHIN_L_ON or PoseMove.SHIN_R_ON or Move3d.HAND_L or Move3d.HAND_R, Move3d.HAND_L or Move3d.HAND_R) {
        override val plantElbow: Double get() = 7.0
        override fun build(k: PoseKit, t: Double) {
            val c = catCow.at(t)
            // cow (c = 1): the pelvis tips forward, the spine extends, the chest and gaze lift; cat (c = -1): the tail tucks,
            // the back rounds up, the chin tucks
            // the chest keeps its angle (the turns add up to none), so the shoulders stay over the hands: the bend is
            // in the low and middle back
            k.pelvisTurn(CC_PELVIS + 12.0 * c)
            k.hipsAt(0.0, 0.5, 0.0)
            k.turn(SPINE1, -14.0 * c); k.turn(SPINE2, -10.0 * c); k.turn(SPINE3, 12.0 * c - 4.0)
            k.turn(Motion3d.NECK, -14.0 * c - 8.0); k.turn(Motion3d.HEAD, -10.0 * c - 6.0)
            for (sd in 0..1) {
                val sg = if (sd == 0) 1.0 else -1.0
                k.leg(sd, down(sd, 0.0, 2.0), FWD, 97.0, unit(0.0, 0.15, -1.0), unit(0.0, 1.0, 0.15))
                k.arm(sd, down(sd, 0.0, 2.0), BACK, 3.0, unit(sg * 0.1, 0.0, 1.0), vec(0.0, -1.0, 0.0))
            }
        }
    }
    private const val CC_PELVIS = 93.0

    /**
     * Supine twist (Supta Matsyendrasana), first side as the steps: on the back, the right knee bent and guided across
     * to the left, the right arm open to the side, the gaze right; the shoulders stay down.
     */
    val SUPINE_TWIST: PoseMove = hold("supine_twist", Move3d.FOOT_L or PoseMove.SEAT_ON or PoseMove.BACK_ON or PoseMove.HEAD_ON or Move3d.KNEE_R or Move3d.HAND_L or Move3d.HAND_R,
        Move3d.HAND_L or Move3d.HAND_R, elbow = 12.0, level = ON_BACK, more = listOf(HEELS_L, SKULL)) { b ->
        body(SUPINE)
        // the pelvis rolls to the left about its left hip, the chest counter-turns and stays down
        pelvisTurn(0.0, 0.0, ST_ROLL)
        pelvisPivot(0.0, 0.0, -0.11, 0.0, 0.0, 0.0)
        turn(SPINE1, SUP_SPINE, 0.0, -0.32 * ST_ROLL); turn(SPINE2, SUP_SPINE - 0.4 * b, 0.0, -0.36 * ST_ROLL); turn(SPINE3, -0.8 * b, 0.0, -0.27 * ST_ROLL)
        turn(Motion3d.NECK, SUP_NECK + extra[1], 0.0, -25.0); turn(Motion3d.HEAD, SUP_HEAD, 0.0, -20.0)
        // left leg long on the floor
        val thL = down(L, extra[0], 4.0)
        val (toe, sole) = footPointed(L, 35.0, 0.0)
        leg(L, thL, out(L, FWD, thL, 20.0), 4.0, out(L, toe, thL, 25.0), out(L, sole, thL, 25.0))
        // right hip and knee bent, the knee across the body toward the floor on the left
        val thR = unit(0.95, -0.15, 0.0)
        leg(R, thR, unit(0.0, 0.95, 0.15), 95.0)
        for (sd in 0..1) {
            val up = down(sd, -10.0, if (sd == R) 88.0 else 50.0)
            arm(sd, up, unit(0.0, 0.3, -1.0), 10.0, up, if (sd == R) FWD else BACK)
        }
    }
    private const val ST_ROLL = 42.0

    /**
     * Not in the batch (reviews/3d-b1.md): the crossed knee (flexed 115-135 deg with the hip turned out) fails the
     * knee-volume gate on the bodies (LOD1 female keeps 0.58 of the straight knee's outer radius); kept for a later
     * body fix. Easy pose (Sukhasana): seated cross-legged, each foot under the other knee, sitting tall, hands resting on the knees. */
    val EASY: PoseMove = object : PoseMove("easy_pose", BREATH, BREATH_KEYS, IN, PoseMove.SEAT_ON or Move3d.FOOT_L or Move3d.FOOT_R or PoseMove.SHIN_L_ON or PoseMove.SHIN_R_ON) {
        // the seat and the feet both down: the feet's height (extra 0) is found for each body
        override val level: Pair<Set<String>, Set<String>> get() = setOf("pelvis", "hip_l", "hip_r") to setOf("ankle_l", "ankle_r", "toe_l", "toe_r")
        override val levelByExtra: Boolean get() = true
        override fun build(k: PoseKit, t: Double) {
            val b = breath.at(t)
            k.pelvisTurn(EZ_PELVIS)
            k.hipsAt(0.0, EZ_HIP_Y, 0.0)
            k.turn(SPINE1, -2.0); k.turn(SPINE2, -3.0 - 0.6 * b); k.turn(SPINE3, -2.0 - 1.2 * b)
            k.turn(Motion3d.NECK, 4.0); k.turn(Motion3d.HEAD, 2.0 + 0.4 * b)
            for (sd in 0..1) {
                k.leg(sd, down(sd, 70.0, 40.0), FWD, 120.0)
                k.arm(sd, down(sd, 30.0, 25.0), BACK, 30.0)
            }
        }

        override fun after(k: PoseKit, t: Double) {
            for (sd in 0..1) {
                val sg = if (sd == 0) 1.0 else -1.0
                // the foot under the other knee, on its outer edge; the left shin in front of the right
                val front = if (sd == L) EZ_FRONT else EZ_BACK
                val w = k.toWorld(vec(-sg * EZ_FOOT_X, 0.0, front))
                k.legIk(sd, w[0], EZ_ANKLE_Y + k.extra[0] / 500, w[2], unit(sg * 1.0, 0.45, 0.35), unit(-sg * 0.75, -0.15, 0.65), unit(sg * 0.55, 0.45, 0.70))
            }
            for (sd in 0..1) {
                val sg = if (sd == 0) 1.0 else -1.0
                val kn = k.joint(if (sd == 0) Motion3d.KNEE_L else Motion3d.KNEE_R)
                // the palm resting on the top of the knee, fingers forward and out
                val p = doubleArrayOf(kn[0], kn[1] + EZ_KNEE_TOP, kn[2] - 0.01)
                val f = unit(sg * 0.35, -0.25, 1.0); val n = vec(0.0, -1.0, 0.0)
                val w = DoubleArray(3); k.wristForPalm(sd, p, k.toWorld(f), k.toWorld(n), w)
                k.armIk(sd, w[0], w[1], w[2], unit(sg * 1.0, 0.0, -0.6), f, n)
            }
        }
    }
    private const val EZ_PELVIS = 6.0
    private const val EZ_HIP_Y = 0.10
    private const val EZ_ANKLE_Y = 0.085
    private const val EZ_FOOT_X = 0.13
    private const val EZ_FRONT = 0.36
    private const val EZ_BACK = 0.28
    private const val EZ_KNEE_TOP = 0.058

    /** Seated forward fold (Paschimottanasana): legs long, knees soft, hinging from the hips with a long spine, hands on the shins. */
    val SEATED_FOLD: PoseMove = object : PoseMove("seated_forward_fold", BREATH, BREATH_KEYS, 0.0, PoseMove.SEAT_ON or Move3d.FOOT_L or Move3d.FOOT_R) {
        // the seat and the heels both down: the thighs' angle (extra 0) is found for each body
        override val level: Pair<Set<String>, Set<String>> get() = setOf("pelvis", "hip_l", "hip_r") to setOf("ankle_l", "ankle_r")
        override val levelByExtra: Boolean get() = true
        override fun build(k: PoseKit, t: Double) {
            val b = breath.at(t)
            // inhale lengthens (a little less fold), exhale folds a little further
            k.pelvisTurn(SF_PELVIS - 2.0 * b)
            k.hipsAt(0.0, 0.12, 0.0)
            k.turn(SPINE1, 12.0 - 1.0 * b); k.turn(SPINE2, 12.0 - 1.0 * b); k.turn(SPINE3, 8.0 - 1.0 * b)
            k.turn(Motion3d.NECK, 10.0); k.turn(Motion3d.HEAD, 4.0)
            for (sd in 0..1) {
                val th = down(sd, 92.5 + k.extra[0] / 3, 3.0)
                k.leg(sd, th, unit(0.0, 1.0, 0.0), 12.0)
                k.arm(sd, down(sd, 60.0, 10.0), BACK, 10.0)
            }
        }

        override fun after(k: PoseKit, t: Double) {
            for (sd in 0..1) {
                val sg = if (sd == 0) 1.0 else -1.0
                val kn = k.joint(if (sd == 0) Motion3d.KNEE_L else Motion3d.KNEE_R)
                val an = k.joint(if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R)
                val p = DoubleArray(3) { kn[it] + SF_ALONG * (an[it] - kn[it]) }
                p[1] += SF_SHIN_TOP
                val f = unit(sg * 0.15, -0.2, 1.0); val n = vec(0.0, -1.0, 0.0)
                val w = DoubleArray(3); k.wristForPalm(sd, p, k.toWorld(f), k.toWorld(n), w)
                k.armIk(sd, w[0], w[1], w[2], unit(sg * 1.0, 0.4, 0.0), f, n)
            }
        }
    }
    private const val SF_PELVIS = 30.0
    private const val SF_ALONG = 0.72
    private const val SF_SHIN_TOP = 0.052

    /**
     * Warrior II (Virabhadrasana II), first side as the steps: feet about a leg's length apart, the right foot turned out to
     * the right (toward -x), the back foot turned slightly in; the right knee bent over the ankle toward the little toes,
     * the back leg long; the torso upright between the legs, arms level at shoulder height, the gaze past the right
     * fingertips.
     */
    val WARRIOR_2: PoseMove = object : PoseMove("warrior_2", BREATH, BREATH_KEYS, IN, Move3d.FOOT_L or Move3d.FOOT_R) {
        override fun build(k: PoseKit, t: Double) {
            val b = breath.at(t)
            k.pelvisTurn(4.0, 0.0, -8.0)
            val ay = k.soleAnkleY(L)
            k.pelvisAt(W2_PELVIS_X, k.standY(L, W2_PELVIS_X, 0.0, W2_HALF, ay, -0.03, 3.0), 0.0)
            k.turn(SPINE1, -4.0, 0.0, 4.0); k.turn(SPINE2, -1.0 - 0.6 * b, 0.0, 2.0); k.turn(SPINE3, -1.0 - 1.0 * b, 0.0, 2.0)
            k.turn(Motion3d.NECK, 2.0, 0.0, -30.0); k.turn(Motion3d.HEAD, 0.0, 0.0, -45.0)
            for (sd in 0..1) {
                val sg = if (sd == 0) 1.0 else -1.0
                // the legs as placed in [after]; here only so the joints exist
                k.leg(sd, down(sd, 0.0, 20.0), FWD, 10.0)
                val up = unit(sg * 1.0, 0.03 * b - 0.02, 0.0)
                k.arm(sd, up, BACK, 3.0, up, vec(0.0, -1.0, 0.0))
            }
        }

        override fun after(k: PoseKit, t: Double) {
            // back (left) foot turned 15 deg in, front (right) foot pointing right
            k.legIk(L, W2_HALF, k.soleAnkleY(L), -0.03, unit(0.25, 0.0, 1.0), unit(-0.26, 0.0, 0.97), UP)
            k.legIk(R, -W2_HALF, k.soleAnkleY(R), 0.0, unit(-1.0, 0.0, 0.12), unit(-1.0, 0.0, 0.0), UP)
        }
    }
    private const val W2_HALF = 0.60
    private const val W2_PELVIS_X = -0.13

    /**
     * Triangle pose (Trikonasana), first side as the steps: feet wide, the right foot turned out to the right, both legs
     * long; the trunk tipped sideways over the right leg with both sides of the waist long, the right hand on the shin,
     * the left arm reaching up in line with it, the chest open to the front.
     */
    val TRIANGLE: PoseMove = object : PoseMove("triangle_pose", BREATH, BREATH_KEYS, IN, Move3d.FOOT_L or Move3d.FOOT_R) {
        override fun build(k: PoseKit, t: Double) {
            val b = breath.at(t)
            k.pelvisTurn(0.0, -TR_PELVIS, -6.0)
            val ay = k.soleAnkleY(L)
            // the pelvis between the feet where both legs are long (knees soft at 3 deg)
            var lo = -0.25; var hi = 0.35
            repeat(50) {
                val x = 0.5 * (lo + hi)
                if (k.standY(L, x, 0.0, TR_HALF, ay, -0.03, 3.0) > k.standY(R, x, 0.0, -TR_HALF, ay, 0.0, 3.0)) hi = x else lo = x
            }
            val x = 0.5 * (lo + hi)
            k.pelvisAt(x, k.standY(L, x, 0.0, TR_HALF, ay, -0.03, 3.0), 0.0)
            k.turn(SPINE1, 0.0, -8.0, 6.0); k.turn(SPINE2, -0.5 * b, -8.0, 6.0); k.turn(SPINE3, -1.0 * b, -5.0, 4.0)
            k.turn(Motion3d.NECK, 0.0, 6.0, 20.0); k.turn(Motion3d.HEAD, -5.0, 0.0, 25.0)
            for (sd in 0..1) k.leg(sd, down(sd, 0.0, 25.0), FWD, 4.0)
            // the left arm straight up
            k.arm(L, unit(0.05, 1.0, 0.0), unit(1.0, 0.0, 0.0), 3.0, unit(0.05, 1.0, 0.0), vec(0.0, 0.0, 1.0))
            k.arm(R, unit(-0.3, -1.0, 0.1), BACK, 5.0)
        }

        override fun after(k: PoseKit, t: Double) {
            k.legIk(L, TR_HALF, k.soleAnkleY(L), -0.03, unit(0.1, 0.0, 1.0), unit(-0.26, 0.0, 0.97), UP)
            k.legIk(R, -TR_HALF, k.soleAnkleY(R), 0.0, unit(-1.0, 0.0, 0.0), unit(-1.0, 0.0, 0.0), UP)
            // the right palm on the front of the right shin (it faces right, as the foot), fingers down
            val kn = k.joint(Motion3d.KNEE_R); val an = k.joint(Motion3d.ANKLE_R)
            val p = DoubleArray(3) { kn[it] + TR_ALONG * (an[it] - kn[it]) }
            p[0] -= TR_SHIN_FRONT
            val f = unit(0.0, -1.0, 0.1); val n = vec(1.0, 0.0, 0.0)
            val w = DoubleArray(3); k.wristForPalm(R, p, f, n, w)
            k.armIk(R, w[0], w[1], w[2], unit(-0.3, 0.0, -1.0), f, n)
        }
    }
    private const val TR_HALF = 0.47
    private const val TR_PELVIS = 55.0
    private const val TR_ALONG = 0.45
    private const val TR_SHIN_FRONT = 0.045

    /**
     * Tree pose (Vrksasana), first side as the steps: standing on the left leg, the right sole pressed on the inner left
     * calf below the knee (never on the knee), the right knee open to the side, hips level, arms reaching overhead.
     */
    val TREE: PoseMove = object : PoseMove("tree_pose", BREATH, BREATH_KEYS, IN, Move3d.FOOT_L) {
        override val balance: Boolean get() = true
        override fun build(k: PoseKit, t: Double) {
            val b = breath.at(t)
            k.pelvisTurn(2.0)
            k.pelvisAt(0.0, k.standY(L, 0.0, 0.0, TREE_FOOT_X, k.soleAnkleY(L), -0.02, 10.0), 0.0)
            k.turn(SPINE1, -1.0); k.turn(SPINE2, -1.0 - 0.6 * b); k.turn(SPINE3, -1.0 - 1.0 * b)
            k.turn(Motion3d.NECK, 2.0); k.turn(Motion3d.HEAD, -2.0)
            k.leg(L, down(L, 0.0, 0.0), FWD, 4.0)
            k.leg(R, down(R, 40.0, 50.0), FWD, 100.0)
            for (sd in 0..1) {
                val sg = if (sd == 0) 1.0 else -1.0
                val up = unit(sg * (0.16 + 0.01 * b), 1.0, 0.04)
                k.arm(sd, up, unit(0.0, 0.0, 1.0), 4.0, up, vec(-sg * 1.0, 0.0, 0.0))
            }
        }

        override fun after(k: PoseKit, t: Double) {
            k.legIk(L, TREE_FOOT_X, k.soleAnkleY(L), -0.02, FWD, unit(0.05, 0.0, 1.0), UP)
            // the right sole on the inner left calf: the foot's sole faces +x (the calf), toes down and forward
            val kn = k.joint(Motion3d.KNEE_L); val an = k.joint(Motion3d.ANKLE_L)
            val c = DoubleArray(3) { kn[it] + TREE_ALONG * (an[it] - kn[it]) }
            val toe = unit(0.0, -0.85, 0.5)
            val a = doubleArrayOf(c[0] - TREE_CALF - TREE_SOLE, c[1] - TREE_HEEL * toe[1], c[2] - TREE_HEEL * toe[2])
            k.legIk(R, a[0], a[1], a[2], unit(-1.0, 0.25, 0.45), toe, unit(-1.0, 0.0, 0.0), fromFloor = false)
        }
    }
    private const val TREE_FOOT_X = 0.06
    private const val TREE_ALONG = 0.48
    private const val TREE_CALF = 0.050
    private const val TREE_SOLE = 0.065
    private const val TREE_HEEL = 0.04

    /** Lying on the back: the upper back and the back of the head down on the floor (the rest pose stands a little forward). */
    private const val SUP_SPINE = -1.0
    private const val SUP_NECK = 0.0
    private const val SUP_HEAD = -2.0

    val ALL: List<PoseMove> get() = listOf(CORPSE, CHILD, CAT_COW, SUPINE_TWIST, MOUNTAIN, SEATED_FOLD, TREE, DOWN_DOG, TRIANGLE, WARRIOR_2)
}
