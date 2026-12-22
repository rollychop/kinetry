package app.klabs.kinetry.core.testing

import app.klabs.kinetry.core.glyph.GlyphKinematics
import app.klabs.kinetry.core.glyph.GlyphPoint as P
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphPose.Companion.sym
import app.klabs.kinetry.core.glyph.GlyphView

/**
 * Fixed poses for the coach tests. They used to come from the glyph catalogue, but the drawings
 * change for looks; the rep and hold tests need poses whose joint angles stay put.
 */
internal object CoachPoses {
    private val standing = sym(shoulder = 6.0, elbow = 8.0)
    private val handsPlank = sym(torso = 66.0, shoulder = 66.0)
    private val lungeBottom = GlyphPose(
        torso = 5.0, lShoulder = 15.0, lElbow = 15.0, lHip = 95.0, lKnee = 90.0,
        rShoulder = -10.0, rElbow = 10.0, rHip = -10.0, rKnee = 80.0,
    )
    private val wideStance = sym(shoulder = 10.0, elbow = 5.0, hip = 30.0)
    private val supineKnees = sym(torso = -90.0, shoulder = 0.0, hip = 50.0, knee = 100.0)

    private fun lv(p: GlyphPose, view: GlyphView, a: P, b: P) = GlyphKinematics.level(p, view, a, b)

    private val poses: Map<String, List<GlyphPose>> = mapOf(
        "stand" to listOf(standing, standing.copy(neck = 3.0, lShoulder = 10.0, rShoulder = 10.0)),
        "squat" to listOf(sym(shoulder = 25.0, elbow = 5.0), sym(torso = 40.0, shoulder = 130.0, hip = 120.0, knee = 100.0)),
        "lunge" to listOf(standing, lungeBottom),
        "chair" to listOf(sym(shoulder = 170.0, elbow = 5.0), sym(torso = 35.0, shoulder = 160.0, elbow = 5.0, hip = 75.0, knee = 65.0)),
        "jump_jack" to listOf(sym(shoulder = 10.0, hip = 4.0), sym(shoulder = 160.0, elbow = 10.0, hip = 22.0, lift = 0.02)),
        "tree" to listOf(
            GlyphPose(lShoulder = 30.0, lElbow = 130.0, rShoulder = 30.0, rElbow = 130.0, lHip = 3.0, rHip = 60.0, rKnee = 150.0),
            GlyphPose(lShoulder = 170.0, lElbow = 10.0, rShoulder = 170.0, rElbow = 10.0, lHip = 3.0, rHip = 60.0, rKnee = 150.0),
        ),
        "warrior_2" to listOf(wideStance, GlyphPose(lShoulder = 90.0, rShoulder = 90.0, lHip = 49.0, rHip = 70.0, rKnee = 80.0)),
        "push_up" to listOf(
            lv(handsPlank, GlyphView.SIDE, P.L_WRIST, P.L_ANKLE),
            lv(sym(torso = 81.0, shoulder = -19.0, elbow = 100.0), GlyphView.SIDE, P.L_WRIST, P.L_ANKLE),
        ),
        "bridge" to listOf(
            supineKnees,
            lv(sym(torso = -90.0, shoulder = -25.0, hip = 10.0, knee = 95.0), GlyphView.SIDE, P.L_SHOULDER, P.L_ANKLE),
        ),
        // ---- New coaches (side view: l* is the near side) ----
        // Single-leg RDL on the near (left) leg: the free leg stays in line with the torso. Hip 180° → 105°.
        "hinge" to listOf(
            GlyphPose(lShoulder = 5.0, rShoulder = 5.0),
            GlyphPose(torso = 75.0, lShoulder = 75.0, rShoulder = 75.0, lHip = 75.0, lKnee = 15.0),
        ),
        // Both feet down: a two-footed bend, not a single-leg RDL.
        "bend" to listOf(
            GlyphPose(lShoulder = 5.0, rShoulder = 5.0),
            GlyphPose(torso = 75.0, lShoulder = 75.0, rShoulder = 75.0, lHip = 75.0, lKnee = 15.0, rHip = 75.0, rKnee = 15.0),
        ),
        // Crunch: lying, knees bent and feet down; the trunk rises 30° (thighs keep their direction).
        "crunch" to listOf(sym(torso = -90.0, hip = 50.0, knee = 100.0), sym(torso = -60.0, hip = 80.0, knee = 100.0)),
        // Reverse crunch: knees over hips (hip 90°) → knees to the chest, pelvis curled (hip 50°).
        "reverse_crunch" to listOf(sym(torso = -90.0, hip = 90.0, knee = 90.0), sym(torso = -105.0, hip = 130.0, knee = 90.0)),
        // Lying leg raise: hip 172° → 92°.
        "leg_raise" to listOf(sym(torso = -90.0, hip = 8.0), sym(torso = -90.0, hip = 88.0)),
        // V-up: flat with arms overhead → the V (hip 76°).
        "v_up" to listOf(sym(torso = -88.0, shoulder = 180.0, hip = 4.0), sym(torso = -34.0, shoulder = 94.0, hip = 104.0)),
        // Donkey kick with the near (left) leg, from all fours: extension 90° → 178°.
        "donkey_kick" to listOf(
            sym(torso = 90.0, shoulder = 90.0, hip = 90.0, knee = 90.0),
            GlyphPose(torso = 90.0, lShoulder = 90.0, rShoulder = 90.0, lHip = 2.0, lKnee = 94.0, rHip = 90.0, rKnee = 90.0),
        ),
        // Front raise: arms 8° → 90°.
        "front_raise" to listOf(sym(shoulder = 8.0, elbow = 2.0), sym(shoulder = 90.0, elbow = 2.0)),
        // Front view. Sumo squat, wide stance: knees 180° → 104°, knees out over the toes.
        "squat_sumo" to listOf(sym(shoulder = -8.0, hip = 20.0), sym(shoulder = -8.0, hip = 68.0, knee = 76.0)),
        // Sumo squat with the knees caving in (knee gap far under the ankle gap).
        "squat_sumo_caving" to listOf(sym(shoulder = -8.0, hip = 20.0), sym(shoulder = -8.0, hip = -5.0, knee = -75.0)),
        // Side lunge to the right: right knee 102°, left leg straight and out.
        "lunge_lateral" to listOf(
            sym(shoulder = 10.0, hip = 4.0),
            GlyphPose(lShoulder = 10.0, rShoulder = 10.0, lHip = 45.0, rHip = 80.0, rKnee = 78.0),
        ),
        // Wide squat (both knees bend): not a side lunge.
        "wide_squat" to listOf(sym(shoulder = 10.0, hip = 4.0), sym(shoulder = 10.0, hip = 55.0, knee = 75.0)),
        // Side-lying leg raise, filmed face-on: body across the picture, the right (top) leg lifts 45°.
        "side_leg_raise" to listOf(
            GlyphPose(torso = 90.0, lShoulder = 180.0, rShoulder = 7.0),
            GlyphPose(torso = 90.0, lShoulder = 180.0, rShoulder = 7.0, rHip = 45.0),
        ),
    )

    fun of(id: String): List<GlyphPose> = poses[id] ?: error("no coach test pose $id")
}
