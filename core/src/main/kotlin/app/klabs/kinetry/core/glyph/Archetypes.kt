package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.content.GlyphRef
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.geom.Vec2
import app.klabs.kinetry.core.glyph.GlyphPoint as P
import app.klabs.kinetry.core.glyph.GlyphProp as Prop
import app.klabs.kinetry.core.glyph.Segment as S

/**
 * The catalogue of pose-glyph archetypes. Every exercise names one in `glyph.archetype`
 * (validated by [app.klabs.kinetry.core.content.ContentRepository.validate]).
 *
 * Poses are written with absolute segment directions (see [Lb]) and converted to joint angles,
 * so a pose reads like a drawing. Side-view archetypes face +x with the LEFT side nearest the
 * viewer; the near leg is the front or working leg. Front-view one-sided poses bend or lift the
 * subject's RIGHT leg (screen-left), like the yoga camera targets.
 */
object Archetypes {
    private val SIDE = GlyphView.SIDE
    private val FRONT = GlyphView.FRONT

    /**
     * A limb as two absolute directions in degrees: [u] for the upper arm or thigh, [l] for the
     * forearm or shin. 0 = straight down, 90 = forward (+x, screen-right), 180 = up, -90 = back.
     */
    private data class Lb(val u: Double, val l: Double) {
        /** Mirror image across the vertical (front view: the other side). */
        val m: Lb get() = Lb(-u, -l)
    }

    private fun lb(u: Number, l: Number = u) = Lb(u.toDouble(), l.toDouble())

    /** Side view. [torso] is the lean of pelvis→neck from vertical (+ forward, 90 = face down, -90 = face up). */
    private fun side(
        torso: Number, arm: Lb, leg: Lb, farArm: Lb = arm, farLeg: Lb = leg, neck: Number = 0, lift: Number = 0,
    ): GlyphPose {
        val t = torso.toDouble()
        return GlyphPose(
            torso = t, neck = neck.toDouble(),
            lShoulder = arm.u + t, lElbow = arm.l - arm.u, lHip = leg.u + t, lKnee = leg.u - leg.l,
            rShoulder = farArm.u + t, rElbow = farArm.l - farArm.u, rHip = farLeg.u + t, rKnee = farLeg.u - farLeg.l,
            lift = lift.toDouble(),
        )
    }

    /**
     * Front view in screen directions. `l*` limbs are the subject's left (screen-right); [torso]
     * leans the trunk toward screen-right.
     */
    private fun front(
        lArm: Lb, rArm: Lb, lLeg: Lb, rLeg: Lb, torso: Number = 0, neck: Number = 0, lift: Number = 0,
    ): GlyphPose {
        val t = torso.toDouble()
        return GlyphPose(
            torso = t, neck = neck.toDouble(),
            lShoulder = lArm.u + t, lElbow = lArm.l - lArm.u, lHip = lLeg.u + t, lKnee = lLeg.u - lLeg.l,
            rShoulder = -t - rArm.u, rElbow = rArm.u - rArm.l, rHip = -t - rLeg.u, rKnee = rLeg.l - rLeg.u,
            lift = lift.toDouble(),
        )
    }

    /** Symmetric front view: [arm] and [leg] are the screen-right limbs, mirrored for the other side. */
    private fun frontSym(arm: Lb, leg: Lb, neck: Number = 0, lift: Number = 0) =
        front(arm, arm.m, leg, leg.m, 0, neck, lift)

    private fun k(pose: GlyphPose, level: Pair<P, P>? = null, tilt: Number = 0, pins: Array<GlyphPin> = emptyArray()) =
        GlyphKeyframe(pose, level, tilt.toDouble(), pins.toList())

    private fun pin(end: P, to: P, dx: Number = 0, dy: Number = 0) = GlyphPin(end, to, Vec2(dx.toDouble(), dy.toDouble()))

    /** Both wrists to the same spot. */
    private fun hands(to: P, dx: Number = 0, dy: Number = 0) =
        arrayOf(pin(P.L_WRIST, to, dx, dy), pin(P.R_WRIST, to, dx, dy))

    private class B(
        val id: String, val view: GlyphView, val key: KeyAngle, val working: Set<S>, val standing: Boolean,
        val props: List<Prop> = emptyList(), val anchor: P? = null,
    ) {
        fun of(vararg frames: GlyphKeyframe) = GlyphArchetype(id, view, frames.toList(), key, working, standing, props, anchor)
    }

    private fun stand(id: String, key: KeyAngle, working: Set<S>, props: List<Prop> = emptyList(), anchor: P? = P.L_ANKLE) =
        B(id, SIDE, key, working, true, props, anchor)

    private fun floor(id: String, key: KeyAngle, working: Set<S>, props: List<Prop> = emptyList(), anchor: P? = null) =
        B(id, SIDE, key, working, false, props, anchor)

    private fun frontStand(id: String, key: KeyAngle, working: Set<S>, props: List<Prop> = emptyList()) =
        B(id, FRONT, key, working, true, props)

    private fun frontFloor(id: String, key: KeyAngle, working: Set<S>, props: List<Prop> = emptyList()) =
        B(id, FRONT, key, working, false, props)

    private val knee = KeyAngle(GlyphJoint.KNEE)
    private val kneeR = KeyAngle(GlyphJoint.KNEE, Side.RIGHT)
    private val hip = KeyAngle(GlyphJoint.HIP)
    private val hipR = KeyAngle(GlyphJoint.HIP, Side.RIGHT)
    private val elbow = KeyAngle(GlyphJoint.ELBOW)
    private val shoulder = KeyAngle(GlyphJoint.SHOULDER)
    private val shoulderR = KeyAngle(GlyphJoint.SHOULDER, Side.RIGHT)
    private val core = setOf(S.TORSO)
    private val nearLeg = setOf(S.L_THIGH, S.L_SHIN)

    // Reusable limbs and poses.
    private val straight = lb(0, 0)
    private val upright = side(0, lb(3, 8), straight, lb(-3, 4), lb(-2, -2))
    private val armsUp = lb(160, 166)

    /** Plank on the hands: body line rises 25° from the ankles so straight arms reach the floor. */
    private val plankHigh = side(64.6, lb(0, 0), lb(-64.6, -64.6))

    /** Hands-and-knees: thighs vertical, shins on the floor, arms vertical. */
    private val quadruped = side(90, lb(0, 0), lb(0, -90))

    /** Lying on the back, knees bent, feet flat. */
    private val supineKnees = side(-90, lb(88, 88), lb(140, -8))

    private fun squatBottom(arm: Lb, torso: Number = 35, farArm: Lb = arm) =
        side(torso, arm, lb(96, -26), farArm)

    private fun splitBottom(arm: Lb, farArm: Lb = arm, torso: Number = 3) =
        side(torso, arm, lb(82, -16), farArm, lb(-12, -95))

    /** Rear (far) ankle of a split stance, heel raised, relative to the front ankle. */
    private val rearFoot = pin(P.R_ANKLE, P.L_ANKLE, -0.43, -0.065)

    private val lunge = B("lunge", SIDE, knee, S.THIGHS, true, anchor = P.R_ANKLE).of(
        k(upright),
        k(splitBottom(lb(-8, 6), lb(8, 14)), pins = arrayOf(rearFoot)),
    )

    /** Every archetype, in a stable order. */
    val all: List<GlyphArchetype> = listOf(
        // ---------- Standing, side view ----------
        stand("calf_raise", knee, setOf(S.L_SHIN, S.R_SHIN)).of(
            k(side(0, lb(0, 2), straight, lb(-2, 0), lb(-2, -2))),
            k(side(0, lb(0, 2), straight, lb(-2, 0), lb(-2, -2), lift = 0.04)),
        ),
        stand("ankle_circles", knee, nearLeg, anchor = P.R_ANKLE).of(
            k(side(0, lb(-35, 62), lb(38, 18), lb(-35, 62), straight)),
            k(side(0, lb(-35, 62), lb(38, -8), lb(-35, 62), straight)),
        ),
        stand("farmer_carry", hip, core + S.ARMS, listOf(Prop.DUMBBELLS), anchor = null).of(
            k(side(0, lb(1, 1), lb(16, 4), lb(-1, -1), lb(-16, -30))),
            k(side(0, lb(1, 1), lb(-16, -30), lb(-1, -1), lb(16, 4))),
        ),
        stand("walk", knee, S.LEGS, anchor = null).of(
            k(side(4, lb(-16, -6), lb(20, 6), lb(18, 36), lb(-16, -34))),
            k(side(4, lb(18, 36), lb(-16, -34), lb(-16, -6), lb(20, 6))),
        ),
        stand("run", knee, S.LEGS, anchor = null).of(
            k(side(10, lb(-38, 52), lb(58, -10), lb(40, 128), lb(-28, -96), lift = 0.03)),
            k(side(10, lb(40, 128), lb(-28, -96), lb(-38, 52), lb(58, -10), lift = 0.03)),
        ),
        stand("high_knees", hip, S.THIGHS, anchor = null).of(
            k(side(2, lb(-40, 48), lb(98, -6), lb(42, 140), lb(-4, -10), lift = 0.02)),
            k(side(2, lb(42, 140), lb(-4, -10), lb(-40, 48), lb(98, -6), lift = 0.02)),
        ),
        stand("march", hip, S.THIGHS, anchor = null).of(
            k(side(0, lb(-22, 20), lb(72, -2), lb(24, 70), lb(-2, -2))),
            k(side(0, lb(24, 70), lb(-2, -2), lb(-22, 20), lb(72, -2))),
        ),
        stand("butt_kicks", knee, S.LEGS, anchor = null).of(
            k(side(6, lb(-30, 50), lb(-12, -168), lb(30, 120), lb(2, -4), lift = 0.02)),
            k(side(6, lb(30, 120), lb(2, -4), lb(-30, 50), lb(-12, -168), lift = 0.02)),
        ),
        stand("jump_rope", knee, S.LEGS + setOf(S.L_FOREARM, S.R_FOREARM)).of(
            k(side(2, lb(8, 62), lb(6, -12), lb(8, 62), lb(6, -12))),
            k(side(2, lb(8, 62), lb(0, -4), lb(8, 62), lb(0, -4), lift = 0.06)),
        ),
        stand("boxing", elbow, S.ARMS).of(
            k(side(6, lb(28, 158), lb(10, -2), lb(18, 150), lb(-16, -14))),
            k(side(10, lb(88, 90), lb(10, -2), lb(18, 150), lb(-16, -14))),
        ),
        stand("squat", knee, S.THIGHS).of(
            k(side(0, lb(8, 14), straight, lb(4, 10), lb(-2, -2))),
            k(squatBottom(lb(86, 92))),
        ),
        stand("squat_back", knee, S.THIGHS, listOf(Prop.BARBELL_BACK)).of(
            k(side(0, lb(-42, 150), straight, lb(-42, 150), lb(-2, -2))),
            k(squatBottom(lb(-84, 108), torso = 42)),
        ),
        stand("squat_front", knee, S.THIGHS, listOf(Prop.BARBELL_FRONT)).of(
            k(side(0, lb(96, 222), straight, lb(96, 222), lb(-2, -2))),
            k(side(20, lb(76, 202), lb(100, -34))),
        ),
        // The bell at the chest: upper arms down and in front of the ribs, forearms straight up to it.
        stand("squat_goblet", knee, S.THIGHS, listOf(Prop.KETTLEBELL)).of(
            k(side(0, lb(28, 178), straight, lb(28, 178), lb(-2, -2))),
            k(squatBottom(lb(48, 178), torso = 26)),
        ),
        stand("squat_jump", knee, S.LEGS).of(
            k(squatBottom(lb(-30, -20), torso = 40)),
            k(side(0, lb(162, 168), lb(0, -8), lb(158, 164), lb(-4, -12), lift = 0.07)),
        ),
        stand("tuck_jump", hip, S.THIGHS).of(
            k(side(20, lb(-30, -20), lb(55, -30))),
            k(side(12, lb(80, 104), lb(150, -2), lb(80, 104), lb(144, -8), lift = 0.18)),
        ),
        stand("split_squat", knee, S.THIGHS).of(
            k(side(0, lb(-8, 6), lb(34, -10), lb(8, 14), lb(-20, -40)), pins = arrayOf(rearFoot)),
            k(splitBottom(lb(-8, 6), lb(8, 14)), pins = arrayOf(rearFoot)),
        ),
        stand("split_squat_bench", knee, S.THIGHS, listOf(Prop.BENCH_REAR_FOOT, Prop.DUMBBELLS)).of(
            k(side(2, lb(1, 1), lb(26, -6), lb(-1, -1), lb(-30, -120)), pins = arrayOf(pin(P.R_ANKLE, P.L_ANKLE, -0.5, -0.24))),
            k(side(4, lb(1, 1), lb(82, -14), lb(-1, -1), lb(-5, -150)), pins = arrayOf(pin(P.R_ANKLE, P.L_ANKLE, -0.5, -0.24))),
        ),
        lunge,
        lunge.copy(id = "lunge_reverse", anchor = P.L_ANKLE),
        stand("step_up", knee, nearLeg, listOf(Prop.STEP, Prop.DUMBBELLS)).of(
            k(side(12, lb(1, 1), lb(58, -2), lb(-1, -1), lb(-10, -14)), pins = arrayOf(pin(P.R_ANKLE, P.L_ANKLE, -0.24, 0.16))),
            k(side(0, lb(1, 1), lb(0, 0), lb(-1, -1), lb(74, -2), lift = 0.16)),
        ),
        stand("stair_climb", knee, S.LEGS, listOf(Prop.STEP)).of(
            k(side(10, lb(-24, 10), lb(58, -2), lb(24, 70), lb(-10, -14)), pins = arrayOf(pin(P.R_ANKLE, P.L_ANKLE, -0.24, 0.16))),
            k(side(4, lb(24, 70), lb(0, 0), lb(-24, 10), lb(74, -2), lift = 0.16)),
        ),
        stand("wall_sit", knee, S.THIGHS, listOf(Prop.WALL_BACK)).of(
            k(side(0, lb(24, 80), lb(90, 0), lb(24, 80), lb(88, 0))),
            k(side(0, lb(30, 88), lb(90, 0), lb(30, 88), lb(88, 0), neck = 3)),
        ),
        stand("hinge", hip, core + S.THIGHS).of(
            k(side(0, lb(2, 2), straight, lb(-2, -2), lb(-2, -2))),
            k(side(72, lb(4, 4), lb(12, -6), lb(0, 0), lb(10, -6))),
        ),
        stand("good_morning", hip, core + S.THIGHS).of(
            k(side(0, lb(150, -100), straight, lb(150, -100), lb(-2, -2))),
            k(side(72, lb(78, -172), lb(12, -6), lb(78, -172), lb(10, -6))),
        ),
        stand("deadlift", hip, core + S.THIGHS, listOf(Prop.BARBELL)).of(
            k(side(0, lb(2, 2), straight, lb(0, 0), lb(-2, -2))),
            k(side(52, lb(2, 2), lb(66, -30), lb(0, 0), lb(64, -30))),
        ),
        stand("rdl", hip, core + S.THIGHS, listOf(Prop.BARBELL)).of(
            k(side(0, lb(2, 2), straight, lb(0, 0), lb(-2, -2))),
            k(side(76, lb(2, 2), lb(14, -6), lb(0, 0), lb(12, -6))),
        ),
        stand("rdl_db", hip, core + S.THIGHS, listOf(Prop.DUMBBELLS)).of(
            k(side(0, lb(2, 2), straight, lb(0, 0), lb(-2, -2))),
            k(side(76, lb(2, 2), lb(14, -6), lb(0, 0), lb(12, -6))),
        ),
        stand("kb_swing", hip, core + S.THIGHS, listOf(Prop.KETTLEBELL)).of(
            k(side(62, lb(-26, -26), lb(30, -22))),
            k(side(-4, lb(92, 92), lb(0, 0))),
        ),
        // Still pictures use keyframe 1, so the hang comes second: straight arms, the bar under the
        // shoulders at knee height. The pull is the first frame of the loop.
        stand("row_barbell", elbow, S.ARMS + core, listOf(Prop.BARBELL)).of(
            k(side(66, lb(-104, 0), lb(24, -14))),
            k(side(66, lb(0, 0), lb(24, -14))),
        ),
        stand("row_db", elbow, S.ARMS + core, listOf(Prop.DUMBBELLS)).of(
            k(side(66, lb(0, 0), lb(24, -14))),
            k(side(66, lb(-128, 4), lb(24, -14))),
        ),
        // A soft stance (legs apart, knees unlocked) so the figure isn't a single line; the near arm
        // curls while the far one hangs, which shows the elbow bend against a straight arm.
        // Soft knees, a staggered stance and the elbows a touch ahead of the body, so the side view
        // reads as a person curling, not a thin "1" (M1 minor 16).
        stand("curl", elbow, S.ARMS, listOf(Prop.DUMBBELLS)).of(
            k(side(4, lb(12, 14), lb(10, 2), lb(8, 10), lb(-8, -12))),
            k(side(4, lb(14, 150), lb(10, 2), lb(8, 10), lb(-8, -12))),
        ),
        stand("triceps_ext", elbow, S.ARMS, listOf(Prop.DUMBBELL)).of(
            k(side(0, lb(164, 168), straight, lb(164, 168), lb(-2, -2))),
            k(side(0, lb(162, -12), straight, lb(162, -12), lb(-2, -2))),
        ),
        stand("overhead_triceps", elbow, setOf(S.L_UPPER_ARM, S.L_FOREARM)).of(
            k(side(0, lb(164, 168), straight, lb(150, 150), lb(-2, -2)), pins = arrayOf(pin(P.R_WRIST, P.L_ELBOW, 0.0, 0.02))),
            k(side(0, lb(166, -10), straight, lb(150, 150), lb(-2, -2)), pins = arrayOf(pin(P.R_WRIST, P.L_ELBOW, 0.0, 0.02))),
        ),
        stand("wrist_stretch", elbow, setOf(S.L_FOREARM)).of(
            k(side(0, lb(86, 88), straight, lb(60, 90), lb(-2, -2)), pins = arrayOf(pin(P.R_WRIST, P.L_WRIST, 0.03, 0.03))),
            k(side(0, lb(86, 88), straight, lb(60, 90), lb(-2, -2), neck = 3), pins = arrayOf(pin(P.R_WRIST, P.L_WRIST, 0.035, 0.05))),
        ),
        stand("doorway", shoulder, setOf(S.L_UPPER_ARM), listOf(Prop.DOOR_FRAME)).of(
            k(side(0, lb(-88, 178), lb(4, 0), lb(2, 4), lb(-6, -8))),
            k(side(8, lb(-92, 172), lb(22, 0), lb(2, 4), lb(-16, -22))),
        ),
        stand("quad_stretch", kneeR, setOf(S.R_THIGH, S.R_SHIN), listOf(Prop.WALL_FRONT)).of(
            k(side(0, lb(78, 84), straight, lb(-30, -20), lb(-20, -150)), pins = arrayOf(pin(P.R_WRIST, P.R_ANKLE))),
            k(side(0, lb(78, 84), straight, lb(-30, -20), lb(-25, -165)), pins = arrayOf(pin(P.R_WRIST, P.R_ANKLE))),
        ),
        stand("leg_swings", hip, nearLeg, anchor = P.R_ANKLE).of(
            k(side(0, lb(84, 86), lb(62, 56), lb(-20, -10), straight)),
            k(side(4, lb(84, 86), lb(-34, -38), lb(-20, -10), straight)),
        ),
        stand("calf_stretch", knee, setOf(S.R_SHIN), listOf(Prop.WALL_FRONT)).of(
            k(side(22, lb(70, 76), lb(24, -12), lb(70, 76), lb(-24, -24))),
            k(side(26, lb(66, 72), lb(30, -18), lb(66, 72), lb(-26, -26))),
        ),
        stand("knee_to_wall", knee, nearLeg, listOf(Prop.WALL_FRONT)).of(
            k(side(8, lb(80, 86), lb(28, -12), lb(80, 86), lb(-22, -24))),
            k(side(10, lb(74, 82), lb(56, -34), lb(74, 82), lb(-22, -24))),
        ),
        // ---------- Standing yoga, side view ----------
        stand("chair", knee, S.THIGHS + S.ARMS).of(
            k(side(0, lb(150, 158), straight, lb(146, 154), lb(-2, -2))),
            k(side(35, lb(132, 136), lb(50, -15), lb(132, 136), lb(50, -15))),
        ),
        stand("warrior_1", knee, S.THIGHS + S.ARMS).of(
            k(side(0, lb(8, 14), lb(62, -8), lb(4, 10), lb(-30, -34)), pins = arrayOf(pin(P.R_ANKLE, P.L_ANKLE, -0.55, 0.0))),
            // Arms up and a little forward, so they rise in front of the face rather than out of the head.
            k(side(-4, lb(150, 158), lb(76, -8), lb(146, 154), lb(-40, -40)), pins = arrayOf(pin(P.R_ANKLE, P.L_ANKLE, -0.55, 0.0))),
        ),
        stand("high_lunge", knee, S.THIGHS + S.ARMS).of(
            k(splitBottom(lb(60, 40), lb(60, 40), torso = 20), pins = arrayOf(rearFoot)),
            k(splitBottom(armsUp, armsUp, torso = 0), pins = arrayOf(rearFoot)),
        ),
        stand("warrior_3", hip, core + S.LEGS).of(
            k(side(0, armsUp, straight, armsUp, lb(-12, -12))),
            k(side(90, lb(90, 90), straight, lb(90, 90), lb(-90, -90))),
        ),
        stand("warrior_3_chair", hip, core + S.LEGS, listOf(Prop.CHAIR_HANDS)).of(
            k(side(70, lb(46, 46), straight, lb(46, 46), lb(-70, -70))),
            k(side(88, lb(40, 40), straight, lb(40, 40), lb(-88, -88))),
        ),
        stand("dancer", hipR, setOf(S.R_THIGH, S.R_SHIN) + core).of(
            k(side(10, lb(150, 156), straight, lb(-40, -40), lb(-30, -170)), pins = arrayOf(pin(P.R_WRIST, P.R_ANKLE))),
            k(side(30, lb(130, 134), straight, lb(-60, -60), lb(-100, 165)), pins = arrayOf(pin(P.R_WRIST, P.R_ANKLE))),
        ),
        // Elbows stacked at shoulder height, forearms up in front of the face; the far leg crosses over
        // the standing thigh and its foot hooks behind the standing calf (it never floats).
        stand("eagle", knee, S.THIGHS + S.ARMS).of(
            k(side(14, lb(92, 178), lb(50, -24), lb(86, 176), lb(70, -20)),
                pins = arrayOf(pin(P.R_ANKLE, P.L_ANKLE, -0.04, -0.09))),
            k(side(20, lb(92, 178), lb(58, -28), lb(86, 176), lb(76, -24)),
                pins = arrayOf(pin(P.R_ANKLE, P.L_ANKLE, -0.04, -0.10))),
        ),
        stand("forward_fold", hip, S.THIGHS + core).of(
            k(side(0, armsUp, straight, armsUp, lb(-2, -2))),
            k(side(150, lb(30, 30), lb(4, -2), lb(30, 30), lb(4, -2)), pins = hands(P.L_ANKLE, 0.09, -0.03)),
        ),
        stand("halfway_lift", hip, S.THIGHS + core).of(
            k(side(150, lb(30, 30), lb(4, -2)), pins = hands(P.L_ANKLE, 0.09, -0.03)),
            k(side(92, lb(10, 10), lb(8, -4)), pins = hands(P.L_KNEE, 0.03, 0.09)),
        ),
        stand("wide_fold", hip, S.THIGHS + core).of(
            k(side(0, lb(20, 20), lb(16, 16), lb(20, 20), lb(-16, -16))),
            k(side(140, lb(20, 20), lb(18, 18), lb(20, 20), lb(-14, -14)), pins = hands(P.L_ANKLE, -0.12, -0.02)),
        ),
        stand("pyramid", hip, S.THIGHS + core).of(
            k(side(0, lb(-40, 130), lb(22, 22), lb(-40, 130), lb(-24, -24))),
            k(side(138, lb(20, 20), lb(24, 24), lb(20, 20), lb(-24, -24)), pins = hands(P.L_ANKLE, -0.06, -0.02)),
        ),
        // Deep squat, elbows pressed inside the knees, palms together at the chest.
        stand("garland", knee, S.THIGHS).of(
            k(side(18, lb(44, 150), lb(118, -42)), pins = hands(P.NECK, 0.07, 0.11)),
            k(side(14, lb(44, 150), lb(118, -42), neck = 4), pins = hands(P.NECK, 0.07, 0.10)),
        ),
        stand("wgs", hipR, setOf(S.R_THIGH) + core, anchor = P.L_ANKLE).of(
            k(side(62, lb(10, 10), lb(84, -14), lb(10, 10), lb(-12, -95)),
                pins = arrayOf(rearFoot, pin(P.L_WRIST, P.L_ANKLE, -0.09, 0.0), pin(P.R_WRIST, P.L_ANKLE, -0.09, 0.0))),
            k(side(62, lb(10, 10), lb(84, -14), lb(-170, -170), lb(-12, -95)),
                pins = arrayOf(rearFoot, pin(P.L_WRIST, P.L_ANKLE, -0.09, 0.0))),
        ),
        // ---------- Standing, front view ----------
        frontStand("mountain", hip, core).of(
            k(frontSym(lb(8, 10), lb(-1, -1))),
            k(frontSym(lb(16, 22), lb(-1, -1))),
        ),
        frontStand("jump_jack", shoulder, S.ARMS + S.LEGS).of(
            k(frontSym(lb(8, 10), lb(2, 2))),
            k(frontSym(lb(150, 160), lb(18, 18), lift = 0.03)),
        ),
        frontStand("step_jack", shoulder, S.ARMS + S.LEGS).of(
            k(frontSym(lb(8, 10), lb(2, 2))),
            k(front(lb(150, 160), lb(-150, -160), lb(2, 2), lb(-24, -24))),
        ),
        frontStand("lateral_shuffle", knee, S.THIGHS).of(
            k(frontSym(lb(24, 70), lb(36, 6))),
            k(front(lb(24, 70), lb(-24, -70), lb(18, 4), lb(-42, -8), torso = -6, lift = 0.02)),
        ),
        frontStand("skater", kneeR, S.LEGS).of(
            k(front(lb(-40, -60), lb(-60, -70), lb(10, 22), lb(-24, 2), torso = -10)),
            k(front(lb(60, 70), lb(40, 60), lb(24, -2), lb(-10, -22), torso = 10, lift = 0.02)),
        ),
        frontStand("hip_circles", hip, core).of(
            k(front(lb(38, -48), lb(-38, 48), lb(8, 8), lb(-8, -8), torso = 7)),
            k(front(lb(38, -48), lb(-38, 48), lb(8, 8), lb(-8, -8), torso = -7)),
        ),
        frontStand("shoulder_rolls", shoulder, setOf(S.SHOULDERS)).of(
            k(frontSym(lb(6, 8), lb(-1, -1))),
            k(frontSym(lb(12, 14), lb(-1, -1), neck = 0)),
        ),
        frontStand("overhead_press", elbow, S.ARMS, listOf(Prop.BARBELL)).of(
            k(frontSym(lb(38, 176), lb(4, 4))),
            k(frontSym(lb(168, 172), lb(4, 4))),
        ),
        frontStand("overhead_press_db", elbow, S.ARMS, listOf(Prop.DUMBBELLS)).of(
            k(frontSym(lb(70, 178), lb(4, 4))),
            k(frontSym(lb(166, 172), lb(4, 4))),
        ),
        frontStand("lateral_raise", shoulder, setOf(S.L_UPPER_ARM, S.R_UPPER_ARM), listOf(Prop.DUMBBELLS)).of(
            k(frontSym(lb(10, 12), lb(3, 3))),
            k(frontSym(lb(86, 90), lb(3, 3))),
        ),
        frontStand("band_pull_apart", shoulder, S.ARMS, listOf(Prop.BAND)).of(
            k(frontSym(lb(60, -150), lb(3, 3))),
            k(frontSym(lb(90, 92), lb(3, 3))),
        ),
        frontStand("wall_slides", shoulder, S.ARMS).of(
            k(frontSym(lb(72, 158), lb(3, 3))),
            k(frontSym(lb(150, 156), lb(3, 3))),
        ),
        frontStand("cross_body", shoulderR, setOf(S.L_UPPER_ARM)).of(
            k(front(lb(-84, -88), lb(-20, 70), lb(3, 3), lb(-3, -3)), pins = arrayOf(pin(P.R_WRIST, P.L_ELBOW))),
            k(front(lb(-88, -90), lb(-20, 70), lb(3, 3), lb(-3, -3), neck = -3), pins = arrayOf(pin(P.R_WRIST, P.L_ELBOW, 0.02, 0.0))),
        ),
        frontStand("neck_side", shoulder, setOf(S.NECK)).of(
            k(front(lb(160, -100), lb(-6, -8), lb(3, 3), lb(-3, -3), neck = 8), pins = arrayOf(pin(P.L_WRIST, P.HEAD, -0.07, -0.02))),
            k(front(lb(160, -100), lb(-6, -8), lb(3, 3), lb(-3, -3), neck = 26), pins = arrayOf(pin(P.L_WRIST, P.HEAD, -0.07, -0.02))),
        ),
        frontStand("side_bend", shoulderR, core).of(
            k(frontSym(lb(168, 174), lb(3, 3))),
            k(front(lb(150, 146), lb(158, 154), lb(3, 3), lb(-3, -3), torso = 24)),
        ),
        frontStand("tree", kneeR, S.LEGS).of(
            k(front(lb(30, -150), lb(-30, 150), lb(-1, -1), lb(-60, 30)),
                pins = arrayOf(pin(P.R_ANKLE, P.L_KNEE, -0.025, -0.07), pin(P.L_WRIST, P.NECK, 0.0, 0.13), pin(P.R_WRIST, P.NECK, 0.0, 0.13))),
            k(front(lb(168, 174), lb(-168, -174), lb(-1, -1), lb(-60, 30)),
                pins = arrayOf(pin(P.R_ANKLE, P.L_KNEE, -0.025, -0.07))),
        ),
        frontStand("warrior_2", kneeR, S.THIGHS + S.ARMS).of(
            k(front(lb(20, 20), lb(-20, -20), lb(36, 36), lb(-34, -34))),
            k(front(lb(90, 90), lb(-90, -90), lb(50, 50), lb(-72, 0))),
        ),
        frontStand("reverse_warrior", kneeR, S.THIGHS + core).of(
            k(front(lb(90, 90), lb(-90, -90), lb(50, 50), lb(-72, 0))),
            k(front(lb(30, 20), lb(-196, -200), lb(50, 50), lb(-72, 0), torso = 22)),
        ),
        frontStand("side_angle", kneeR, S.THIGHS + core).of(
            k(front(lb(90, 90), lb(-90, -90), lb(50, 50), lb(-72, 0))),
            k(front(lb(232, 232), lb(-20, 20), lb(52, 52), lb(-74, -2), torso = -55),
                pins = arrayOf(pin(P.R_WRIST, P.R_KNEE, 0.02, -0.035))),
        ),
        frontStand("triangle", hipR, core + S.LEGS).of(
            k(front(lb(90, 90), lb(-90, -90), lb(34, 34), lb(-34, -34))),
            k(front(lb(155, 155), lb(-25, -25), lb(34, 34), lb(-34, -34), torso = -65)),
        ),
        frontStand("goddess", knee, S.THIGHS).of(
            k(frontSym(lb(12, 14), lb(30, 30))),
            k(frontSym(lb(92, 178), lb(70, -5))),
        ),
        frontStand("half_moon", hipR, core + S.LEGS).of(
            k(front(lb(160, 166), lb(-160, -166), lb(3, 3), lb(-3, -3))),
            k(front(lb(180, 180), lb(0, 0), lb(90, 90), lb(0, 0), torso = -90)),
        ),
        frontStand("pull_up", elbow, S.ARMS + core, listOf(Prop.PULLUP_BAR)).of(
            k(frontSym(lb(158, 160), lb(-2, -2), lift = 0.03)),
            k(frontSym(lb(98, 186), lb(-2, -2), lift = 0.16)),
        ),
        // ---------- Floor, side view ----------
        floor("push_up", elbow, S.ARMS, anchor = P.L_ANKLE).of(
            k(plankHigh, P.L_WRIST to P.L_ANKLE),
            k(side(80, lb(-128, 24), lb(-80, -80)), pins = hands(P.L_ANKLE, 0.66, 0.0)),
        ),
        floor("push_up_knees", elbow, S.ARMS, anchor = P.L_KNEE).of(
            k(side(51, lb(0, 0), lb(-51, -130)), P.L_WRIST to P.L_KNEE),
            k(side(74, lb(-128, 24), lb(-74, -140)), pins = hands(P.L_KNEE, 0.44, 0.0)),
        ),
        floor("push_up_incline", elbow, S.ARMS, listOf(Prop.BENCH_HANDS), anchor = P.L_ANKLE).of(
            k(side(40, lb(10, 10), lb(-40, -40)), pins = hands(P.L_ANKLE, 0.52, -0.28)),
            k(side(57, lb(-128, 24), lb(-57, -57)), pins = hands(P.L_ANKLE, 0.52, -0.28)),
        ),
        floor("plank_high", hip, core + S.THIGHS, anchor = P.L_ANKLE).of(
            k(plankHigh, P.L_WRIST to P.L_ANKLE),
            k(plankHigh.copy(neck = 6.0), P.L_WRIST to P.L_ANKLE),
        ),
        floor("chaturanga", elbow, S.ARMS + core, anchor = P.L_ANKLE).of(
            k(plankHigh, P.L_WRIST to P.L_ANKLE),
            k(side(84, lb(-150, 10), lb(-84, -84)), pins = hands(P.L_ANKLE, 0.6, 0.0)),
        ),
        floor("plank", hip, core + S.THIGHS, anchor = P.L_ANKLE).of(
            k(side(76.8, lb(0, 90), lb(-76.8, -76.8)), P.L_ELBOW to P.L_ANKLE),
            k(side(76.8, lb(0, 90), lb(-76.8, -76.8), neck = 6), P.L_ELBOW to P.L_ANKLE),
        ),
        floor("mountain_climber", hip, S.LEGS + core, anchor = P.L_WRIST).of(
            k(side(64.6, lb(0, 0), lb(40, -50), lb(0, 0), lb(-64.6, -64.6)), P.L_WRIST to P.R_ANKLE),
            k(side(64.6, lb(0, 0), lb(-64.6, -64.6), lb(0, 0), lb(40, -50)), P.L_WRIST to P.L_ANKLE),
        ),
        floor("burpee", hip, S.LEGS + S.ARMS).of(
            k(upright),
            k(side(55, lb(10, 10), lb(120, -40)), pins = hands(P.L_ANKLE, 0.18, 0.0)),
            k(plankHigh, P.L_WRIST to P.L_ANKLE),
            k(side(0, lb(162, 168), lb(0, -6), lb(158, 164), lb(-4, -10), lift = 0.06)),
        ),
        floor("pike_push_up", elbow, S.ARMS + core, anchor = P.L_ANKLE).of(
            k(side(138, lb(36, 36), lb(-36, -36)), P.L_WRIST to P.L_ANKLE),
            k(side(158, lb(-30, 60), lb(-36, -36)), pins = hands(P.L_ANKLE, 0.56, 0.0)),
        ),
        floor("down_dog", hip, core + S.THIGHS, anchor = P.L_ANKLE).of(
            k(plankHigh, P.L_WRIST to P.L_ANKLE),
            k(side(140, lb(40, 40), lb(-36, -36)), P.L_WRIST to P.L_ANKLE),
        ),
        floor("dolphin", hip, core + S.THIGHS, anchor = P.L_ANKLE).of(
            k(side(76.8, lb(0, 90), lb(-76.8, -76.8)), P.L_ELBOW to P.L_ANKLE),
            k(side(140, lb(16, 92), lb(-36, -36)), P.L_WRIST to P.L_ANKLE),
        ),
        floor("cobra", hip, core, anchor = P.L_ANKLE).of(
            k(side(84, lb(-140, 20), lb(-90, -90)), pins = hands(P.L_ANKLE, 0.6, 0.0)),
            k(side(56, lb(-60, 10), lb(-88, -88), neck = -12), pins = hands(P.L_ANKLE, 0.62, 0.0)),
        ),
        floor("upward_dog", hip, core, anchor = P.L_ANKLE).of(
            k(side(84, lb(-140, 20), lb(-90, -90)), pins = hands(P.L_ANKLE, 0.66, 0.0)),
            k(side(34, lb(0, 0), lb(-82, -82), neck = -14), pins = hands(P.L_ANKLE, 0.7, 0.0)),
        ),
        floor("sphinx", hip, core, anchor = P.L_ANKLE).of(
            k(side(84, lb(10, 94), lb(-90, -90)), P.L_ELBOW to P.L_ANKLE),
            k(side(68, lb(0, 90), lb(-90, -90), neck = -6), P.L_ELBOW to P.L_ANKLE),
        ),
        floor("locust", hip, core + S.THIGHS, anchor = P.L_HIP).of(
            k(side(90, lb(-90, -90), lb(-90, -90))),
            k(side(76, lb(-104, -106), lb(-102, -102), neck = -6)),
        ),
        floor("superman", hip, core + S.THIGHS, anchor = P.L_HIP).of(
            k(side(90, lb(90, 90), lb(-90, -90))),
            k(side(78, lb(104, 106), lb(-102, -102), neck = -6)),
        ),
        floor("bow", hipR, core + S.THIGHS, anchor = P.L_HIP).of(
            k(side(80, lb(-100, -100), lb(-100, 115)), pins = hands(P.L_ANKLE)),
            k(side(60, lb(-120, -120), lb(-120, 120), neck = -8), pins = hands(P.L_ANKLE)),
        ),
        floor("cat_cow", hip, core, anchor = P.L_KNEE).of(
            k(quadruped.copy(neck = -26.0), P.L_WRIST to P.L_KNEE),
            k(quadruped.copy(neck = 34.0), P.L_WRIST to P.L_KNEE, tilt = 4),
        ),
        floor("thread_needle", shoulder, core + setOf(S.L_UPPER_ARM), anchor = P.L_KNEE).of(
            k(quadruped, P.R_WRIST to P.L_KNEE),
            k(side(108, lb(-70, -70), lb(18, -90), lb(30, 30), lb(18, -90), neck = 10), pins = arrayOf(pin(P.R_WRIST, P.L_KNEE, 0.42, 0.0))),
        ),
        floor("bird_dog", hip, core + nearLeg + setOf(S.R_UPPER_ARM, S.R_FOREARM), anchor = P.R_KNEE).of(
            k(quadruped, P.L_WRIST to P.L_KNEE),
            k(side(90, lb(0, 0), lb(-90, -90), lb(90, 90), lb(0, -90)), P.L_WRIST to P.R_KNEE),
        ),
        // Hips on the heels, the chest folded over the thighs, forehead down on the mat, arms long ahead.
        floor("child", hip, core, anchor = P.L_KNEE).of(
            k(side(0, lb(4, 4), lb(80, -90)), P.L_KNEE to P.L_ANKLE),
            k(side(94, lb(80, 86), lb(64, -90), neck = -12)),
        ),
        floor("puppy", shoulder, core, anchor = P.L_KNEE).of(
            k(quadruped, P.L_WRIST to P.L_KNEE),
            k(side(118, lb(100, 100), lb(4, -90)), pins = hands(P.L_KNEE, 0.5, 0.0)),
        ),
        floor("frog", hip, S.THIGHS, anchor = P.L_KNEE).of(
            k(side(90, lb(0, 90), lb(0, -90)), P.L_ELBOW to P.L_KNEE),
            k(side(78, lb(10, 92), lb(-24, -90)), P.L_ELBOW to P.L_KNEE),
        ),
        floor("knees_chest_chin", elbow, core, anchor = P.L_KNEE).of(
            k(quadruped, P.L_WRIST to P.L_KNEE),
            k(side(124, lb(-170, 10), lb(-10, -90)), pins = hands(P.L_KNEE, 0.4, 0.0)),
        ),
        floor("low_lunge", hipR, setOf(S.R_THIGH), anchor = P.L_ANKLE).of(
            k(side(0, lb(56, 10), lb(90, -10), lb(56, 10), lb(-19.4, -90))),
            k(side(-6, armsUp, lb(90, -10), armsUp, lb(-26, -90)), P.R_KNEE to P.L_ANKLE),
        ),
        floor("kneeling_lunge", hipR, setOf(S.R_THIGH), anchor = P.L_ANKLE).of(
            k(side(0, lb(-35, 62), lb(90, -10), lb(-35, 62), lb(-19.4, -90))),
            k(side(-4, lb(-35, 62), lb(96, -16), lb(-35, 62), lb(-28, -90)), P.R_KNEE to P.L_ANKLE),
        ),
        floor("camel", hip, core, anchor = P.L_KNEE).of(
            k(side(0, lb(-30, 70), lb(0, -90)), P.L_KNEE to P.L_ANKLE, 0, hands(P.L_HIP, -0.06, 0.02)),
            k(side(-42, lb(-150, -150), lb(16, -90), neck = -30), P.L_KNEE to P.L_ANKLE, 0, hands(P.L_ANKLE, 0.0, -0.03)),
        ),
        floor("pigeon", hipR, S.THIGHS, anchor = P.L_KNEE).of(
            k(side(0, lb(0, 0), lb(76, -100), lb(0, 0), lb(-86, -88)), pins = hands(P.L_KNEE, -0.12, 0.0)),
            k(side(100, lb(100, 100), lb(76, -100), lb(100, 100), lb(-86, -88)), pins = hands(P.L_KNEE, 0.4, 0.0)),
        ),
        // Seated
        floor("staff", hip, core, anchor = P.L_HIP).of(
            k(side(0, lb(0, 0), lb(90, 90)), pins = hands(P.L_HIP, -0.05, 0.03)),
            k(side(0, lb(0, 0), lb(90, 90), neck = 4), pins = hands(P.L_HIP, -0.05, 0.03)),
        ),
        floor("seated_fold", hip, core + S.THIGHS, anchor = P.L_HIP).of(
            k(side(0, lb(170, 172), lb(90, 90))),
            k(side(64, lb(92, 92), lb(90, 90), neck = 8), pins = hands(P.L_ANKLE, -0.02, -0.03)),
        ),
        floor("head_to_knee", hip, core + nearLeg, anchor = P.L_HIP).of(
            k(side(0, lb(170, 172), lb(90, 90), farLeg = lb(70, -110))),
            k(side(62, lb(92, 92), lb(90, 90), farLeg = lb(70, -110), neck = 8), pins = hands(P.L_ANKLE, -0.02, -0.03)),
        ),
        // Sitting tall, the far leg long on the mat, the near knee up with its foot planted by the far
        // knee. The near arm hugs the knee, then hooks the elbow outside it with the forearm up; the far
        // hand props on the floor behind the hips.
        floor("seated_twist", hip, core, anchor = P.L_HIP).of(
            k(side(0, lb(30, 30), lb(130, -10), lb(-20, -20), lb(90, 90)),
                pins = arrayOf(pin(P.L_WRIST, P.L_KNEE, 0.03, 0.05), pin(P.R_WRIST, P.L_HIP, -0.16, 0.0))),
            k(side(-4, lb(70, 172), lb(130, -10), lb(-20, -20), lb(90, 90)),
                pins = arrayOf(pin(P.R_WRIST, P.L_HIP, -0.17, 0.0))),
        ),
        floor("boat", hip, core + S.THIGHS, anchor = P.L_HIP).of(
            k(side(-28, lb(92, 92), lb(132, 90))),
            k(side(-34, lb(92, 92), lb(128, 128))),
        ),
        // Both legs folded on the floor: the front thigh forward with its shin tucked back under it, the
        // back thigh behind with its shin trailing along the mat. Sitting on the floor, not on a seat.
        floor("hip_90_90", hip, S.THIGHS, anchor = P.L_HIP).of(
            k(side(0, lb(20, 20), lb(88, -86), lb(-20, -20), lb(-70, -92)),
                pins = arrayOf(pin(P.R_WRIST, P.L_HIP, -0.1, 0.0))),
            k(side(30, lb(60, 60), lb(88, -86), lb(-20, -20), lb(-70, -92)),
                pins = arrayOf(pin(P.L_WRIST, P.L_KNEE, 0.0, 0.0), pin(P.R_WRIST, P.L_HIP, -0.1, 0.0))),
        ),
        // Seated on a chair
        floor("chair_seated", hip, core, listOf(Prop.CHAIR), anchor = P.L_ANKLE).of(
            k(side(0, lb(14, 70), lb(88, 0)), pins = hands(P.L_KNEE, -0.04, -0.02)),
            k(side(0, lb(14, 70), lb(88, 0), neck = -16), pins = hands(P.L_KNEE, -0.04, -0.02)),
        ),
        floor("chair_ext", hip, core, listOf(Prop.CHAIR), anchor = P.L_ANKLE).of(
            k(side(0, lb(150, -100), lb(88, 0)), pins = hands(P.HEAD, -0.07, 0.0)),
            k(side(-18, lb(150, -100), lb(88, 0), neck = -10), pins = hands(P.HEAD, -0.07, 0.0)),
        ),
        floor("chair_twist", hip, core, listOf(Prop.CHAIR), anchor = P.L_ANKLE).of(
            k(side(0, lb(30, 80), lb(88, 0)), pins = arrayOf(pin(P.L_WRIST, P.L_KNEE, 0.0, -0.03), pin(P.R_WRIST, P.L_KNEE, -0.04, -0.02))),
            k(side(0, lb(30, 80), lb(88, 0), neck = 10), pins = arrayOf(pin(P.L_WRIST, P.L_KNEE, 0.02, -0.02), pin(P.R_WRIST, P.L_HIP, -0.12, -0.12))),
        ),
        // Lying on the back
        floor("savasana", hip, core, anchor = P.L_HIP).of(
            k(side(-90, lb(76, 76), lb(84, 84))),
            k(side(-90, lb(76, 76), lb(84, 84), neck = 2)),
        ),
        floor("bridge", hip, core + S.THIGHS, anchor = P.L_ANKLE).of(
            k(supineKnees, P.L_SHOULDER to P.L_ANKLE),
            k(side(-114, lb(88, 88), lb(112, -6)), P.L_SHOULDER to P.L_ANKLE),
        ),
        floor("bridge_single", hip, core + setOf(S.R_THIGH), anchor = P.R_ANKLE).of(
            k(side(-90, lb(88, 88), lb(140, 140), lb(88, 88), lb(140, -8)), P.L_SHOULDER to P.R_ANKLE),
            k(side(-114, lb(88, 88), lb(112, 112), lb(88, 88), lb(112, -6)), P.L_SHOULDER to P.R_ANKLE),
        ),
        floor("pelvic_tilt", hip, core, anchor = P.L_ANKLE).of(
            k(supineKnees, P.L_SHOULDER to P.L_ANKLE),
            k(side(-97, lb(88, 88), lb(134, -8)), P.L_SHOULDER to P.L_ANKLE),
        ),
        floor("hip_thrust", hip, core + S.THIGHS, listOf(Prop.BENCH_SHOULDERS, Prop.BARBELL_HIPS), anchor = P.L_SHOULDER).of(
            k(side(-58, lb(60, 100), lb(114, -14)), pins = hands(P.L_HIP, 0.02, -0.07)),
            k(side(-90, lb(60, 100), lb(90, 0)), pins = hands(P.L_HIP, 0.02, -0.07)),
        ),
        floor("bicycle_crunch", hip, core + S.THIGHS, anchor = P.L_HIP).of(
            k(side(-64, lb(150, -100), lb(146, 74), lb(150, -100), lb(100, 100)), pins = hands(P.HEAD, -0.07, 0.0)),
            k(side(-64, lb(150, -100), lb(100, 100), lb(150, -100), lb(146, 74)), pins = hands(P.HEAD, -0.07, 0.0)),
        ),
        floor("hollow", hip, core + S.THIGHS, anchor = P.L_HIP).of(
            k(side(-80, lb(-112, -112), lb(98, 98))),
            k(side(-72, lb(-104, -104), lb(106, 106))),
        ),
        floor("dead_bug", hipR, core + setOf(S.R_THIGH, S.R_SHIN, S.L_UPPER_ARM, S.L_FOREARM), anchor = P.L_HIP).of(
            k(side(-90, lb(180, 180), lb(180, 90))),
            k(side(-90, lb(-100, -100), lb(180, 90), lb(180, 180), lb(100, 100))),
        ),
        floor("bench_press", elbow, S.ARMS, listOf(Prop.BENCH, Prop.BARBELL), anchor = P.L_ANKLE).of(
            k(side(-90, lb(180, 180), lb(78, 0))),
            k(side(-90, lb(0, 0), lb(78, 0)), pins = hands(P.L_SHOULDER, 0.06, -0.075)),
        ),
        floor("bench_press_db", elbow, S.ARMS, listOf(Prop.BENCH, Prop.DUMBBELLS), anchor = P.L_ANKLE).of(
            k(side(-90, lb(180, 180), lb(78, 0))),
            k(side(-90, lb(0, 0), lb(78, 0)), pins = hands(P.L_SHOULDER, 0.04, -0.06)),
        ),
        floor("incline_press_db", elbow, S.ARMS, listOf(Prop.BENCH_INCLINE, Prop.DUMBBELLS), anchor = P.L_ANKLE).of(
            k(side(-40, lb(172, 174), lb(86, 0))),
            k(side(-40, lb(10, 10), lb(86, 0)), pins = hands(P.L_SHOULDER, 0.07, -0.07)),
        ),
        floor("lat_pulldown", elbow, S.ARMS, listOf(Prop.SEAT, Prop.CABLE_BAR), anchor = P.L_ANKLE).of(
            k(side(-6, lb(166, 170), lb(88, 0))),
            k(side(-12, lb(-6, 168), lb(88, 0))),
        ),
        floor("cable_row", elbow, S.ARMS, listOf(Prop.SEAT, Prop.CABLE_BAR), anchor = P.L_ANKLE).of(
            k(side(10, lb(86, 88), lb(84, 40))),
            k(side(-6, lb(-70, 90), lb(84, 40))),
        ),
        // Seated on the floor, legs long, the band round the feet: arms reach to it, then row back.
        floor("band_row", elbow, S.ARMS, listOf(Prop.STRAP), anchor = P.L_HIP).of(
            k(side(14, lb(82, 82), lb(90, 90))),
            k(side(-4, lb(-60, 88), lb(90, 90))),
        ),
        floor("bench_dip", elbow, S.ARMS, listOf(Prop.BENCH_HANDS), anchor = P.L_ANKLE).of(
            k(side(-6, lb(-14, -14), lb(84, 0)), pins = hands(P.L_ANKLE, -0.3, -0.26)),
            k(side(-6, lb(-120, -10), lb(72, -10)), pins = hands(P.L_ANKLE, -0.3, -0.26)),
        ),
        floor("inverted_row", elbow, S.ARMS, listOf(Prop.PULLUP_BAR), anchor = P.L_ANKLE).of(
            k(side(-66, lb(180, 180), lb(66, 66))),
            k(side(-46, lb(150, 60), lb(46, 46)), pins = hands(P.L_ANKLE, -0.68, -0.623)),
        ),
        floor("hanging_knee_raise", hip, core + S.THIGHS, listOf(Prop.PULLUP_BAR), anchor = P.L_WRIST).of(
            k(side(0, lb(168, 168), lb(0, 0), lb(168, 168), lb(-2, -2), lift = 0.02)),
            k(side(-6, lb(168, 168), lb(96, -2), lb(168, 168), lb(92, -6), lift = 0.29)),
        ),
        floor("happy_baby", hip, S.THIGHS, anchor = P.L_HIP).of(
            k(side(-90, lb(140, 140), lb(-105, 180)), pins = hands(P.L_ANKLE)),
            k(side(-90, lb(140, 140), lb(-110, 176), neck = 3), pins = hands(P.L_ANKLE)),
        ),
        floor("knees_to_chest", hip, S.THIGHS, anchor = P.L_HIP).of(
            k(side(-90, lb(140, 140), lb(170, 100)), pins = hands(P.L_KNEE, 0.03, 0.05)),
            k(side(-90, lb(140, 140), lb(-160, 110)), pins = hands(P.L_KNEE, 0.03, 0.05)),
        ),
        floor("lying_strap", hip, nearLeg, listOf(Prop.STRAP), anchor = P.L_HIP).of(
            k(side(-90, lb(150, 160), lb(150, 150), lb(88, 88), lb(86, 86))),
            k(side(-90, lb(160, 170), lb(184, 184), lb(88, 88), lb(86, 86))),
        ),
        // On the back. The far (support) leg in tabletop: thigh up, shin level. The near ankle crosses
        // over the support thigh just below its knee, the near knee falling open toward the feet; both
        // hands hold behind the support thigh and draw it in.
        floor("figure_four", hip, S.THIGHS, anchor = P.L_HIP).of(
            k(side(-90, lb(88, 88), lb(120, 60), lb(88, 88), lb(172, 90)),
                pins = arrayOf(pin(P.L_ANKLE, P.R_KNEE, 0.0, 0.05))),
            k(side(-90, lb(150, 150), lb(130, 64), lb(150, 150), lb(190, 100)),
                pins = arrayOf(pin(P.L_ANKLE, P.R_KNEE, 0.0, 0.05), pin(P.L_WRIST, P.R_KNEE, -0.03, 0.09), pin(P.R_WRIST, P.R_KNEE, -0.03, 0.09))),
        ),
        // On the back, knees bent; they lower to one side under the near hand. (An arm out to the side
        // would point at the viewer, so the near hand rests on the knees instead of standing up.)
        floor("supine_twist", hip, core, anchor = P.L_HIP).of(
            k(side(-90, lb(122, 112), lb(150, 70), lb(-96, -96), lb(150, 70))),
            k(side(-90, lb(104, 96), lb(112, 30), lb(-96, -96), lb(118, 40))),
        ),
        // Knees drawn up and together, the far hand resting by the hips. The near arm starts reaching
        // straight up over the chest, then sweeps open and lays on the mat past the head, the head
        // turning to follow the hand (the opening of the book).
        floor("open_book", shoulder, core + setOf(S.L_UPPER_ARM, S.L_FOREARM), anchor = P.L_HIP).of(
            k(side(-90, lb(172, 172), lb(140, 40), lb(88, 88), lb(140, 40))),
            k(side(-90, lb(-94, -94), lb(140, 40), lb(88, 88), lb(140, 40), neck = -6)),
        ),
        floor("legs_up_wall", hip, S.THIGHS, listOf(Prop.WALL_FRONT), anchor = P.L_HIP).of(
            k(side(-90, lb(-96, -96), lb(180, 180))),
            k(side(-90, lb(-96, -96), lb(180, 180), neck = 2)),
        ),
        floor("fish", hip, core, anchor = P.L_HIP).of(
            k(side(-90, lb(80, 80), lb(85, 85))),
            k(side(-66, lb(10, 92), lb(86, 86), neck = -50), P.L_ELBOW to P.L_ANKLE),
        ),
        // ---------- Floor, front view ----------
        frontFloor("side_plank", hip, core).of(
            k(front(lb(0, 90), lb(-120, 0), lb(-69, -69), lb(-69, -69), torso = 69), P.L_ELBOW to P.L_ANKLE),
            k(front(lb(0, 90), lb(180, 180), lb(-69, -69), lb(-69, -69), torso = 69), P.L_ELBOW to P.L_ANKLE),
        ),
        frontFloor("side_plank_high", hip, core).of(
            k(front(lb(0, 0), lb(-120, 0), lb(-66, -66), lb(-66, -66), torso = 66), P.L_WRIST to P.L_ANKLE),
            k(front(lb(0, 0), lb(180, 180), lb(-66, -66), lb(-66, -66), torso = 66), P.L_WRIST to P.L_ANKLE),
        ),
        // Cross-legged: knees out and a little up, shins crossing at the ankles; elbows soft, hands on the knees.
        frontFloor("easy_pose", hip, core).of(
            k(frontSym(lb(14, 50), lb(66, -104)), pins = arrayOf(pin(P.L_WRIST, P.L_KNEE, -0.01, -0.035), pin(P.R_WRIST, P.R_KNEE, 0.01, -0.035))),
            k(frontSym(lb(14, 50), lb(66, -104), neck = 4), pins = arrayOf(pin(P.L_WRIST, P.L_KNEE, -0.01, -0.035), pin(P.R_WRIST, P.R_KNEE, 0.01, -0.035))),
        ),
        // Breathing drills, cross-legged: told apart by the hands.
        // Belly breathing: one hand on the belly, the other on its knee.
        frontFloor("breath_belly", hip, core).of(
            k(frontSym(lb(14, 50), lb(66, -104)), pins = arrayOf(pin(P.L_WRIST, P.L_HIP, -0.035, -0.07), pin(P.R_WRIST, P.R_KNEE, 0.01, -0.035))),
            k(frontSym(lb(14, 50), lb(66, -104), neck = 4), pins = arrayOf(pin(P.L_WRIST, P.L_HIP, -0.02, -0.07), pin(P.R_WRIST, P.R_KNEE, 0.01, -0.035))),
        ),
        // Alternate-nostril breathing: the right hand's fingers at the nose, the left hand on its knee.
        // (The elbow lifts out to the side: in a flat front view a hand at the nose can't hang below it.)
        frontFloor("breath_nostril", hip, core).of(
            k(front(lb(14, 50), lb(-150, -240), lb(66, -104), lb(-66, 104)), pins = arrayOf(pin(P.L_WRIST, P.L_KNEE, -0.01, -0.035), pin(P.R_WRIST, P.HEAD, -0.02, 0.03))),
            k(front(lb(14, 50), lb(-150, -240), lb(66, -104), lb(-66, 104), neck = 4), pins = arrayOf(pin(P.L_WRIST, P.L_KNEE, -0.01, -0.035), pin(P.R_WRIST, P.HEAD, 0.0, 0.03))),
        ),
        // Bhramari (humming bee): both hands at the ears, elbows out.
        frontFloor("breath_bhramari", hip, core).of(
            k(frontSym(lb(14, 50), lb(66, -104)), pins = arrayOf(pin(P.L_WRIST, P.HEAD, 0.07, 0.0), pin(P.R_WRIST, P.HEAD, -0.07, 0.0))),
            k(frontSym(lb(14, 50), lb(66, -104), neck = 4), pins = arrayOf(pin(P.L_WRIST, P.HEAD, 0.07, 0.0), pin(P.R_WRIST, P.HEAD, -0.07, 0.0))),
        ),
        frontFloor("bound_angle", knee, S.THIGHS).of(
            k(frontSym(lb(24, -20), lb(70, -80)),
                pins = arrayOf(pin(P.L_ANKLE, P.L_HIP, -0.05, 0.075), pin(P.R_ANKLE, P.R_HIP, 0.05, 0.075), pin(P.L_WRIST, P.L_HIP, 0.1, 0.035), pin(P.R_WRIST, P.R_HIP, -0.1, 0.035))),
            // Hands rest on the thighs: arms reaching in to the feet read as one tall triangle at thumbnail size.
            k(frontSym(lb(24, -20), lb(78, -80)),
                pins = arrayOf(pin(P.L_ANKLE, P.L_HIP, -0.05, 0.075), pin(P.R_ANKLE, P.R_HIP, 0.05, 0.075), pin(P.L_WRIST, P.L_HIP, 0.1, 0.035), pin(P.R_WRIST, P.R_HIP, -0.1, 0.035))),
        ),
        // ---------- Added for the missing-workouts pass ----------
        // Standing, side view
        stand("rdl_single", hip, core + S.LEGS, listOf(Prop.DUMBBELLS)).of(
            k(side(0, lb(2, 2), straight, lb(0, 0), lb(-2, -2))),
            k(side(80, lb(2, 2), lb(10, -4), lb(0, 0), lb(-80, -80))),
        ),
        stand("front_raise", shoulder, setOf(S.L_UPPER_ARM, S.R_UPPER_ARM), listOf(Prop.DUMBBELLS)).of(
            k(side(2, lb(8, 10), lb(10, 2), lb(4, 6), lb(-8, -12))),
            k(side(2, lb(90, 92), lb(10, 2), lb(86, 88), lb(-8, -12))),
        ),
        // A rope to a post at head height: arms long toward it, then pulled to the face, elbows high and
        // back (the upper arm level with the shoulder, the hands by the ears).
        stand("face_pull", elbow, S.ARMS, listOf(Prop.ROPE_FRONT)).of(
            k(side(-4, lb(100, 100), lb(10, 2), lb(98, 98), lb(-10, -14))),
            k(side(-6, lb(-84, 130), lb(10, 2), lb(-80, 128), lb(-10, -14))),
        ),
        stand("pushdown", elbow, S.ARMS, listOf(Prop.CABLE_BAR)).of(
            k(side(10, lb(8, 120), lb(8, 2), lb(6, 118), lb(-8, -12))),
            k(side(10, lb(10, 12), lb(8, 2), lb(8, 10), lb(-8, -12))),
        ),
        // Side-on to a band post, knees soft in a staggered stance: hands at the chest, then pressed
        // straight out at chest height against the band's pull.
        stand("pallof", elbow, core + S.ARMS, listOf(Prop.BAND_ANCHOR)).of(
            k(side(4, lb(16, 120), lb(22, -4), lb(12, 116), lb(-10, -30)), pins = hands(P.NECK, 0.07, 0.11)),
            k(side(4, lb(78, 78), lb(22, -4), lb(76, 76), lb(-10, -30))),
        ),
        // Arms overhead, then the whole front arches back from the hips (about 145° at the hip).
        stand("standing_backbend", hip, core).of(
            k(side(0, lb(172, 174), lb(2, 2), lb(170, 172), lb(-2, -2))),
            k(side(-48, lb(228, 234), lb(10, 10), lb(226, 232), lb(6, 6), neck = -18)),
        ),
        stand("hip_car", hip, nearLeg, anchor = P.R_ANKLE).of(
            k(side(0, lb(-35, 62), lb(94, -4), lb(-35, 62), straight)),
            k(side(4, lb(-35, 62), lb(50, -40), lb(-35, 62), straight)),
            k(side(10, lb(-35, 62), lb(-30, -120), lb(-35, 62), straight)),
        ),
        stand("shoulder_car", shoulder, S.ARMS).of(
            k(side(0, lb(60, 62), straight, lb(56, 58), lb(-2, -2))),
            k(side(0, lb(156, 162), straight, lb(152, 158), lb(-2, -2))),
            k(side(4, lb(310, 310), straight, lb(314, 314), lb(-2, -2))),
        ),
        // Standing, front view
        frontStand("squat_sumo", knee, S.THIGHS, listOf(Prop.DUMBBELL)).of(
            k(frontSym(lb(-8, -8), lb(20, 20)), pins = hands(P.L_HIP, -GlyphKinematics.HIP_HALF, 0.0)),
            k(frontSym(lb(-8, -8), lb(68, -8)), pins = hands(P.L_HIP, -GlyphKinematics.HIP_HALF, 0.0)),
        ),
        frontStand("lunge_lateral", kneeR, S.THIGHS).of(
            k(frontSym(lb(8, 10), lb(4, 4))),
            k(front(lb(40, 150), lb(-40, -150), lb(48, 48), lb(-62, -6), torso = -8), pins = hands(P.NECK, 0.0, 0.17)),
        ),
        // The hug first, so the page and the tiles open on the arms wide (the hug alone reads as hands on hips).
        frontStand("chest_fly", shoulder, S.ARMS).of(
            k(frontSym(lb(40, -30), lb(4, 4)), pins = hands(P.NECK, 0.0, 0.2)),
            k(frontSym(lb(82, 70), lb(4, 4))),
        ),
        // Band pass-through: both arms long, wide grip on the band, from the hips to overhead.
        frontStand("pass_through", shoulder, S.ARMS, listOf(Prop.BAND)).of(
            k(frontSym(lb(24, 24), lb(4, 4))),
            k(frontSym(lb(152, 152), lb(4, 4))),
        ),
        // Floor, side view
        floor("crunch", hip, core, anchor = P.L_ANKLE).of(
            k(side(-90, lb(150, -100), lb(140, -8)), P.L_SHOULDER to P.L_ANKLE, pins = hands(P.HEAD, -0.07, 0.0)),
            k(side(-72, lb(150, -100), lb(140, -8), neck = 10), pins = hands(P.HEAD, -0.07, 0.0)),
        ),
        floor("reverse_crunch", hip, core + S.THIGHS, anchor = P.L_SHOULDER).of(
            k(side(-90, lb(88, 88), lb(180, 90))),
            k(side(-108, lb(88, 88), lb(210, 160))),
        ),
        floor("v_up", hip, core + S.THIGHS, anchor = P.L_HIP).of(
            k(side(-88, lb(268, 268), lb(92, 92))),
            k(side(-34, lb(128, 128), lb(138, 138))),
        ),
        floor("russian_twist", shoulder, core, anchor = P.L_HIP).of(
            k(side(-40, lb(60, 120), lb(128, 10)), pins = hands(P.NECK, 0.14, 0.2)),
            k(side(-40, lb(20, 60), lb(128, 10), neck = 6), pins = hands(P.L_HIP, 0.02, -0.02)),
        ),
        floor("flutter_kick", hip, S.THIGHS + core, anchor = P.L_HIP).of(
            k(side(-88, lb(88, 88), lb(112, 112), farLeg = lb(98, 98), neck = 6)),
            k(side(-88, lb(88, 88), lb(98, 98), farLeg = lb(112, 112), neck = 6)),
        ),
        floor("leg_raise", hip, S.THIGHS + core, anchor = P.L_HIP).of(
            k(side(-90, lb(88, 88), lb(96, 96))),
            k(side(-90, lb(88, 88), lb(172, 172))),
        ),
        floor("shoulder_tap", shoulder, core + S.ARMS, anchor = P.L_ANKLE).of(
            k(plankHigh, P.L_WRIST to P.L_ANKLE),
            k(plankHigh, P.R_WRIST to P.L_ANKLE, pins = arrayOf(pin(P.L_WRIST, P.R_SHOULDER, 0.0, 0.03))),
        ),
        floor("renegade_row", elbow, S.ARMS + core, listOf(Prop.DUMBBELLS), anchor = P.L_ANKLE).of(
            // Hands rest on the dumbbells, so the figure sits a bell's height up.
            k(plankHigh.copy(lift = 0.05), P.L_WRIST to P.L_ANKLE),
            k(side(64.6, lb(-110, 20), lb(-64.6, -64.6), lb(0, 0), lift = 0.05), P.R_WRIST to P.L_ANKLE),
        ),
        floor("bear_crawl", hip, S.LEGS + S.ARMS, anchor = P.L_WRIST).of(
            k(side(92, lb(8, 8), lb(14, -68), lb(-10, -10), lb(-8, -80)), P.L_WRIST to P.R_ANKLE),
            k(side(92, lb(-10, -10), lb(-8, -80), lb(8, 8), lb(14, -68)), P.R_WRIST to P.L_ANKLE),
        ),
        floor("inchworm", hip, core + S.ARMS, anchor = P.L_ANKLE).of(
            k(side(150, lb(30, 30), lb(4, -2)), pins = hands(P.L_ANKLE, 0.09, -0.03)),
            k(side(140, lb(40, 40), lb(-36, -36)), P.L_WRIST to P.L_ANKLE),
            k(plankHigh, P.L_WRIST to P.L_ANKLE),
        ),
        floor("quad_rock", elbow, S.ARMS).of(
            // Hands and knees with the hands on the floor (the arm is longer than the thigh, so the
            // shoulders sit a little above the hips), then rocking forward over the wrists.
            k(side(76, lb(0, 0), lb(0, -90))),
            k(side(76, lb(-22, -22), lb(-22, -90))),
        ),
        floor("donkey_kick", hip, nearLeg + core, anchor = P.R_KNEE).of(
            k(quadruped, P.L_WRIST to P.L_KNEE),
            k(side(90, lb(0, 0), lb(-88, -182), lb(0, 0), lb(0, -90)), P.L_WRIST to P.R_KNEE),
        ),
        floor("lizard", hipR, setOf(S.R_THIGH) + nearLeg, anchor = P.L_ANKLE).of(
            k(side(50, lb(0, 0), lb(90, -10), lb(0, 0), lb(-24, -90)), P.R_KNEE to P.L_ANKLE, pins = hands(P.L_ANKLE, -0.1, 0.0)),
            k(side(64, lb(0, 0), lb(96, -14), lb(0, 0), lb(-28, -90)), P.R_KNEE to P.L_ANKLE, pins = hands(P.L_ANKLE, -0.08, 0.0)),
        ),
        floor("couch_stretch", hipR, setOf(S.R_THIGH), listOf(Prop.WALL_REAR), anchor = P.L_ANKLE).of(
            k(side(30, lb(40, 40), lb(90, -10), lb(40, 40), lb(-20, 176)), P.R_KNEE to P.L_ANKLE, pins = hands(P.L_KNEE, 0.0, -0.02)),
            k(side(2, lb(30, 60), lb(90, -10), lb(30, 60), lb(-24, 176)), P.R_KNEE to P.L_ANKLE, pins = hands(P.L_KNEE, -0.02, -0.03)),
        ),
        // Kneeling, sitting back on the heels: hips raised to heel height, the shin flat behind the knee
        // and the foot behind the hips.
        floor("vajrasana", hip, core, anchor = P.L_KNEE).of(
            k(side(0, lb(14, 70), lb(62, -96)), P.L_KNEE to P.L_ANKLE, pins = hands(P.L_KNEE, -0.07, -0.025)),
            k(side(0, lb(14, 70), lb(62, -96), neck = 5), P.L_KNEE to P.L_ANKLE, pins = hands(P.L_KNEE, -0.07, -0.025)),
        ),
        // Skull-shining breath on the heels: hands on the knees, the belly snapping in (a small curl).
        floor("kapalabhati", hip, core, anchor = P.L_KNEE).of(
            k(side(0, lb(14, 70), lb(62, -96)), P.L_KNEE to P.L_ANKLE, pins = hands(P.L_KNEE, -0.02, -0.02)),
            k(side(7, lb(14, 70), lb(62, -96), neck = 6), P.L_KNEE to P.L_ANKLE, pins = hands(P.L_KNEE, -0.02, -0.02)),
        ),
        floor("reverse_table", hip, core + S.THIGHS, anchor = P.L_ANKLE).of(
            k(side(-24, lb(-16, -16), lb(116, 16))),
            k(side(-90, lb(-6, -6), lb(90, 0), neck = -10), P.L_WRIST to P.L_ANKLE),
        ),
        floor("wheel", hip, core + S.ARMS, anchor = P.L_ANKLE).of(
            k(side(-114, lb(-150, -84), lb(112, -6)), P.L_SHOULDER to P.L_ANKLE),
            k(side(-132, lb(-12, -12), lb(48, -8), neck = -26), P.L_WRIST to P.L_ANKLE),
        ),
        floor("crow", elbow, S.ARMS + core, anchor = P.L_WRIST).of(
            k(side(55, lb(10, 10), lb(120, -40)), pins = hands(P.L_ANKLE, 0.18, 0.0)),
            k(side(96, lb(-22, 6), lb(70, -112), neck = -14)),
        ),
        floor("sun_salutation_a", hip, core + S.ARMS, anchor = P.L_ANKLE).of(
            k(side(-4, lb(150, 158), straight, lb(146, 154), lb(-2, -2))),
            k(side(150, lb(30, 30), lb(4, -2), lb(30, 30), lb(4, -2)), pins = hands(P.L_ANKLE, 0.09, -0.03)),
            k(side(56, lb(-60, 10), lb(-88, -88), neck = -12), pins = hands(P.L_ANKLE, 0.62, 0.0)),
            k(side(140, lb(40, 40), lb(-36, -36)), P.L_WRIST to P.L_ANKLE),
        ),
        // Warrior I, chair, chaturanga, down dog (the flow's own loop, started one step on so the page and
        // the tiles open on chair pose; the flat chaturanga reads as lying down at tile size).
        floor("sun_salutation_b", knee, S.THIGHS + S.ARMS, anchor = P.L_ANKLE).of(
            k(side(-4, lb(150, 158), lb(76, -8), lb(146, 154), lb(-40, -40)), pins = arrayOf(pin(P.R_ANKLE, P.L_ANKLE, -0.55, 0.0))),
            k(side(35, lb(132, 136), lb(50, -15), lb(132, 136), lb(50, -15))),
            k(side(84, lb(210, 370), lb(-84, -84)), pins = hands(P.L_ANKLE, 0.6, 0.0)),
            k(side(140, lb(40, 40), lb(-36, -36)), P.L_WRIST to P.L_ANKLE),
        ),
        // Machines and benches
        floor("leg_press", knee, S.THIGHS, listOf(Prop.BENCH_INCLINE, Prop.FOOTPLATE), anchor = P.L_HIP).of(
            k(side(-50, lb(40, 80), lb(132, 132), lift = 0.2)),
            k(side(-50, lb(40, 80), lb(166, 86), lift = 0.2)),
        ),
        floor("leg_extension", knee, nearLeg, listOf(Prop.SEAT), anchor = P.L_HIP).of(
            k(side(0, lb(14, 14), lb(88, 6), lb(14, 14), lb(88, 0))),
            k(side(0, lb(14, 14), lb(88, 84), lb(14, 14), lb(88, 0))),
        ),
        floor("leg_curl", knee, setOf(S.L_SHIN, S.R_SHIN, S.L_THIGH, S.R_THIGH), listOf(Prop.BENCH), anchor = P.L_HIP).of(
            k(side(90, lb(0, 80), lb(-90, -90), lift = 0.12)),
            k(side(90, lb(0, 80), lb(-90, -194), lift = 0.12)),
        ),
        floor("skull_crusher", elbow, S.ARMS, listOf(Prop.BENCH, Prop.DUMBBELLS), anchor = P.L_ANKLE).of(
            k(side(-90, lb(176, 176), lb(78, 0))),
            k(side(-90, lb(196, 264), lb(78, 0))),
        ),
        floor("push_up_decline", elbow, S.ARMS, listOf(Prop.BENCH_FEET), anchor = P.L_WRIST).of(
            k(side(100, lb(0, 0), lb(-100, -100))),
            k(side(112, lb(-128, 30), lb(-112, -112))),
        ),
        floor("bike", knee, S.LEGS, listOf(Prop.BIKE), anchor = P.L_HIP).of(
            k(side(30, lb(62, 66), lb(30, -6), lb(62, 66), lb(110, 2))),
            k(side(30, lb(62, 66), lb(110, 2), lb(62, 66), lb(30, -6))),
        ),
        floor("rower", knee, S.LEGS + S.ARMS, listOf(Prop.SEAT, Prop.FOOTPLATE), anchor = P.L_ANKLE).of(
            k(side(24, lb(88, 88), lb(152, 30), lift = 0.1)),
            k(side(-24, lb(-40, 90), lb(96, 88), lift = 0.1)),
        ),
        // Floor, front view: lying on the side, head to screen-right.
        frontFloor("side_leg_raise", hipR, setOf(S.R_THIGH, S.R_SHIN)).of(
            k(front(lb(90, 90), lb(-97, -97), lb(-90, -90), lb(-94, -94), torso = 90), P.L_WRIST to P.L_ANKLE),
            k(front(lb(90, 90), lb(-97, -97), lb(-90, -90), lb(-130, -130), torso = 90), P.L_WRIST to P.L_ANKLE),
        ),
    )

    /**
     * Figures that are not exercises: empty states and the welcome screen. Not validated against
     * the content, and not returned by [byId].
     */
    val vignettes: List<GlyphArchetype> by lazy {
        val fold = byId("forward_fold")!!.keyframes[1]
        listOf(
            B("shrug", FRONT, elbow, S.ARMS, true).of(
                k(frontSym(lb(36, 118), lb(2, 2))),
                k(frontSym(lb(32, 112), lb(2, 2), neck = 8)),
            ),
            B("stand_bottle", SIDE, elbow, setOf(S.L_UPPER_ARM, S.L_FOREARM), true, listOf(Prop.BOTTLE), P.L_ANKLE).of(
                k(side(0, lb(4, 30), straight, lb(-4, 4), lb(-6, -6))),
                k(side(-4, lb(36, 170), straight, lb(-4, 4), lb(-6, -6), neck = -16)),
            ),
            B("welcome", SIDE, knee, S.THIGHS, true, anchor = P.L_ANKLE).of(
                k(squatBottom(lb(86, 92))),
                fold,
                k(splitBottom(lb(-8, 6), lb(8, 14)), pins = arrayOf(rearFoot)),
            ),
        )
    }

    private val byIdMap = all.associateBy { it.id }
    private val vignetteMap by lazy { vignettes.associateBy { it.id } }

    /** The archetype with this id, or null. */
    fun byId(id: String): GlyphArchetype? = byIdMap[id]

    /** A vignette (empty state, welcome) by id: `shrug`, `stand_bottle`, `welcome`. */
    fun vignette(id: String): GlyphArchetype? = vignetteMap[id]

    /** All ids. */
    val ids: Set<String> get() = byIdMap.keys

    /**
     * The animation for an exercise's `glyph` field: the archetype with its overrides applied
     * (later overrides win), or null if the archetype doesn't exist.
     */
    fun forRef(ref: GlyphRef): GlyphAnimation? {
        val a = byId(ref.archetype) ?: return null
        val frames = a.keyframes.mapIndexed { i, k ->
            val angles = ref.overrides.filter { it.frames == null || i in it.frames }
                .fold(emptyMap<String, Double>()) { acc, o -> acc + o.angles }
            k.copy(pose = k.pose.with(angles))
        }
        return GlyphAnimation(a, frames)
    }
}
