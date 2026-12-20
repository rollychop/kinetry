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
    )

    fun of(id: String): List<GlyphPose> = poses[id] ?: error("no coach test pose $id")
}
