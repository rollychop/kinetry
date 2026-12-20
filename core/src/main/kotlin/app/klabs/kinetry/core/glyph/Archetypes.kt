package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.content.GlyphRef
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.glyph.GlyphPoint as P
import app.klabs.kinetry.core.glyph.GlyphPose.Companion.sym
import app.klabs.kinetry.core.glyph.Segment as S

/**
 * The catalogue of pose-glyph archetypes. Every exercise names one in `glyph.archetype`
 * (validated by [app.klabs.kinetry.core.content.ContentRepository.validate]).
 *
 * Side-view archetypes face +x with the LEFT side nearest the viewer; for one-sided moves the
 * left (near) leg is the front or working leg. Front-view archetypes follow the yoga camera
 * convention: the RIGHT leg is the front or lifted leg.
 */
object Archetypes {
    private val SIDE = GlyphView.SIDE
    private val FRONT = GlyphView.FRONT

    private fun k(pose: GlyphPose, level: Pair<P, P>? = null) = GlyphKeyframe(pose, level)

    private fun a(
        id: String, view: GlyphView, key: KeyAngle, working: Set<S>, standing: Boolean,
        vararg frames: GlyphKeyframe,
    ) = GlyphArchetype(id, view, frames.toList(), key, working, standing)

    private val knee = KeyAngle(GlyphJoint.KNEE)
    private val hip = KeyAngle(GlyphJoint.HIP)
    private val elbow = KeyAngle(GlyphJoint.ELBOW)
    private val shoulder = KeyAngle(GlyphJoint.SHOULDER)
    private val core = setOf(S.TORSO)

    // Reusable poses.
    private val standing = sym(shoulder = 6.0, elbow = 8.0)
    private val handsPlank = sym(torso = 66.0, shoulder = 66.0)
    private val quadruped = sym(torso = 90.0, shoulder = 90.0, hip = 90.0, knee = 90.0)
    private val lungeBottom = GlyphPose(
        torso = 5.0, lShoulder = 15.0, lElbow = 15.0, lHip = 95.0, lKnee = 90.0,
        rShoulder = -10.0, rElbow = 10.0, rHip = -10.0, rKnee = 80.0,
    )
    private val wideStance = sym(shoulder = 10.0, elbow = 5.0, hip = 30.0)
    private val supineKnees = sym(torso = -90.0, shoulder = 0.0, hip = 50.0, knee = 100.0)

    /** Every archetype, in a stable order. */
    val all: List<GlyphArchetype> = listOf(
        // Standing, side view
        a("stand", SIDE, hip, core, true, k(standing), k(standing.copy(neck = 3.0, lShoulder = 10.0, rShoulder = 10.0))),
        a("squat", SIDE, knee, S.THIGHS, true,
            k(sym(shoulder = 25.0, elbow = 5.0)),
            k(sym(torso = 40.0, shoulder = 130.0, hip = 120.0, knee = 100.0))),
        a("hinge", SIDE, hip, core + S.THIGHS, true,
            k(sym()),
            k(sym(torso = 75.0, shoulder = 75.0, hip = 70.0, knee = 15.0))),
        a("lunge", SIDE, knee, S.THIGHS, true, k(standing), k(lungeBottom)),
        a("split_squat", SIDE, knee, S.THIGHS, true,
            k(GlyphPose(lShoulder = 8.0, lElbow = 10.0, rShoulder = 8.0, rElbow = 10.0, lHip = 25.0, rHip = -25.0)),
            k(lungeBottom)),
        a("chair", SIDE, knee, S.THIGHS, true,
            k(sym(shoulder = 170.0, elbow = 5.0)),
            k(sym(torso = 35.0, shoulder = 160.0, elbow = 5.0, hip = 75.0, knee = 65.0))),
        a("forward_fold", SIDE, hip, S.THIGHS + core, true,
            k(sym(shoulder = 5.0)),
            k(sym(torso = 130.0, shoulder = 110.0, hip = 130.0, knee = 5.0))),
        a("warrior_1", SIDE, knee, S.THIGHS + S.ARMS, true,
            k(GlyphPose(lShoulder = 10.0, rShoulder = 10.0, lHip = 30.0, rHip = -30.0)),
            k(GlyphPose(lShoulder = 175.0, rShoulder = 175.0, lHip = 60.0, lKnee = 55.0, rHip = -42.0))),
        a("balance_t", SIDE, hip, core + setOf(S.L_THIGH, S.R_THIGH, S.R_SHIN), true,
            k(sym(shoulder = 175.0)),
            k(GlyphPose(torso = 90.0, lShoulder = 175.0, rShoulder = 175.0, lHip = 90.0, lKnee = 5.0))),
        a("quad_stretch", SIDE, KeyAngle(GlyphJoint.KNEE, Side.RIGHT), setOf(S.R_THIGH), true,
            k(standing),
            k(standing.copy(lShoulder = 20.0, rShoulder = -30.0, rElbow = 0.0, rHip = -5.0, rKnee = 150.0))),
        a("run", SIDE, knee, S.LEGS, true,
            k(GlyphPose(torso = 8.0, lShoulder = -30.0, lElbow = 80.0, rShoulder = 40.0, rElbow = 80.0, lHip = 40.0, lKnee = 20.0, rHip = -20.0, rKnee = 60.0)),
            k(GlyphPose(torso = 8.0, lShoulder = 40.0, lElbow = 80.0, rShoulder = -30.0, rElbow = 80.0, lHip = -20.0, lKnee = 60.0, rHip = 40.0, rKnee = 20.0))),
        a("curl", SIDE, elbow, S.ARMS, true, k(sym(elbow = 5.0)), k(sym(shoulder = 5.0, elbow = 135.0))),
        a("row_bent", SIDE, elbow, S.ARMS + core, true,
            k(sym(torso = 60.0, shoulder = 60.0, hip = 55.0, knee = 20.0)),
            k(sym(torso = 60.0, shoulder = -40.0, elbow = 100.0, hip = 55.0, knee = 20.0))),
        // Standing, front view
        a("jump_jack", FRONT, shoulder, S.ARMS + S.LEGS, true,
            k(sym(shoulder = 10.0, hip = 4.0)),
            k(sym(shoulder = 160.0, elbow = 10.0, hip = 22.0, lift = 0.02))),
        a("overhead_press", FRONT, elbow, S.ARMS, true,
            k(sym(shoulder = 60.0, elbow = 120.0)), k(sym(shoulder = 165.0, elbow = 10.0))),
        a("lateral_raise", FRONT, shoulder, setOf(S.L_UPPER_ARM, S.R_UPPER_ARM), true,
            k(sym(shoulder = 8.0, elbow = 10.0)), k(sym(shoulder = 88.0, elbow = 10.0))),
        a("side_bend", FRONT, KeyAngle(GlyphJoint.SHOULDER, Side.RIGHT), core, true,
            k(sym(shoulder = 170.0)),
            k(GlyphPose(torso = 25.0, lShoulder = 160.0, rShoulder = 170.0, lHip = 25.0, rHip = -25.0))),
        a("tree", FRONT, KeyAngle(GlyphJoint.KNEE, Side.RIGHT), S.LEGS, true,
            k(GlyphPose(lShoulder = 30.0, lElbow = 130.0, rShoulder = 30.0, rElbow = 130.0, lHip = 3.0, rHip = 60.0, rKnee = 150.0)),
            k(GlyphPose(lShoulder = 170.0, lElbow = 10.0, rShoulder = 170.0, rElbow = 10.0, lHip = 3.0, rHip = 60.0, rKnee = 150.0))),
        a("warrior_2", FRONT, KeyAngle(GlyphJoint.KNEE, Side.RIGHT), S.THIGHS + S.ARMS, true,
            k(wideStance),
            k(GlyphPose(lShoulder = 90.0, rShoulder = 90.0, lHip = 49.0, rHip = 70.0, rKnee = 80.0))),
        a("triangle", FRONT, KeyAngle(GlyphJoint.HIP, Side.RIGHT), core + S.LEGS, true,
            k(sym(shoulder = 90.0, hip = 30.0)),
            k(GlyphPose(torso = -65.0, lShoulder = 90.0, rShoulder = 90.0, lHip = -35.0, rHip = 95.0))),
        a("goddess", FRONT, knee, S.THIGHS, true,
            k(sym(shoulder = 10.0, hip = 35.0)),
            k(sym(shoulder = 90.0, elbow = 90.0, hip = 60.0, knee = 75.0))),
        a("pull_up", FRONT, elbow, S.ARMS + core, false,
            k(sym(shoulder = 170.0, elbow = 5.0, lift = 0.05)),
            k(sym(shoulder = 120.0, elbow = 110.0, lift = 0.185))),
        // Floor, hands or forearms down
        a("push_up", SIDE, elbow, S.ARMS, false,
            k(handsPlank, P.L_WRIST to P.L_ANKLE),
            k(sym(torso = 81.0, shoulder = -19.0, elbow = 100.0), P.L_WRIST to P.L_ANKLE)),
        a("push_up_knees", SIDE, elbow, S.ARMS, false,
            k(sym(torso = 60.0, shoulder = 60.0, knee = 90.0), P.L_WRIST to P.L_KNEE),
            k(sym(torso = 75.0, shoulder = -15.0, elbow = 100.0, knee = 90.0), P.L_WRIST to P.L_KNEE)),
        a("plank", SIDE, hip, core + S.THIGHS, false,
            k(sym(torso = 77.0, shoulder = 77.0, elbow = 90.0), P.L_ELBOW to P.L_ANKLE),
            k(sym(torso = 77.0, shoulder = 77.0, elbow = 90.0, neck = 5.0), P.L_ELBOW to P.L_ANKLE)),
        a("side_plank", FRONT, hip, core, false,
            k(GlyphPose(torso = 70.0, lShoulder = 70.0, lElbow = 90.0, rShoulder = 20.0), P.L_ELBOW to P.L_ANKLE),
            k(GlyphPose(torso = 70.0, lShoulder = 70.0, lElbow = 90.0, rShoulder = 160.0), P.L_ELBOW to P.L_ANKLE)),
        a("mountain_climber", SIDE, hip, S.LEGS + core, false,
            k(handsPlank.copy(lHip = 90.0, lKnee = 100.0), P.L_WRIST to P.R_ANKLE),
            k(handsPlank.copy(rHip = 90.0, rKnee = 100.0), P.L_WRIST to P.L_ANKLE)),
        a("burpee", SIDE, hip, S.LEGS + S.ARMS, false,
            k(standing),
            k(sym(torso = 45.0, shoulder = 45.0, hip = 135.0, knee = 135.0)),
            k(handsPlank, P.L_WRIST to P.L_ANKLE),
            k(sym(shoulder = 170.0, lift = 0.05))),
        a("down_dog", SIDE, hip, core + S.THIGHS, false,
            k(handsPlank, P.L_WRIST to P.L_ANKLE),
            k(sym(torso = 140.0, shoulder = 170.0, hip = 105.0, knee = 10.0), P.L_WRIST to P.L_ANKLE)),
        a("cat_cow", SIDE, hip, core, false,
            k(quadruped.copy(torso = 95.0, neck = -20.0), P.L_WRIST to P.L_KNEE),
            k(quadruped.copy(torso = 85.0, neck = 25.0), P.L_WRIST to P.L_KNEE)),
        a("bird_dog", SIDE, hip, core + setOf(S.L_THIGH, S.L_SHIN, S.R_UPPER_ARM, S.R_FOREARM), false,
            k(quadruped, P.L_WRIST to P.L_KNEE),
            k(quadruped.copy(rShoulder = 180.0, lHip = 0.0, lKnee = 0.0), P.L_WRIST to P.R_KNEE)),
        a("child", SIDE, hip, core, false,
            k(sym(shoulder = 10.0, hip = 90.0, knee = 175.0), P.L_KNEE to P.L_ANKLE),
            k(sym(torso = 80.0, shoulder = 180.0, hip = 150.0, knee = 160.0), P.L_KNEE to P.L_ANKLE)),
        a("kneeling_lunge", SIDE, KeyAngle(GlyphJoint.HIP, Side.RIGHT), setOf(S.R_THIGH), false,
            k(GlyphPose(lShoulder = 8.0, rShoulder = 8.0, lHip = 90.0, lKnee = 90.0, rHip = -20.0, rKnee = 70.0)),
            k(GlyphPose(lShoulder = 175.0, rShoulder = 175.0, lHip = 100.0, lKnee = 105.0, rHip = -35.0, rKnee = 55.0))),
        a("pigeon", SIDE, KeyAngle(GlyphJoint.HIP, Side.RIGHT), S.THIGHS, false,
            k(GlyphPose(lShoulder = 10.0, rShoulder = 10.0, lHip = 80.0, lKnee = 150.0, rHip = -80.0)),
            k(GlyphPose(torso = 75.0, lShoulder = 170.0, rShoulder = 170.0, lHip = 155.0, lKnee = 150.0, rHip = -5.0))),
        // Floor, lying or seated
        a("cobra", SIDE, hip, core, false,
            k(sym(torso = 90.0, shoulder = -60.0, elbow = 150.0), P.L_HIP to P.L_ANKLE),
            k(sym(torso = 40.0, shoulder = 30.0, elbow = 80.0, hip = -50.0), P.L_KNEE to P.L_ANKLE)),
        a("prone", SIDE, hip, core + S.THIGHS, false,
            k(sym(torso = 90.0, shoulder = 180.0), P.L_WRIST to P.L_ANKLE),
            k(sym(torso = 80.0, shoulder = 175.0, hip = -15.0))),
        a("bridge", SIDE, hip, core + S.THIGHS, false,
            k(supineKnees),
            k(sym(torso = -90.0, shoulder = -25.0, hip = 10.0, knee = 95.0), P.L_SHOULDER to P.L_ANKLE)),
        a("crunch", SIDE, hip, core, false,
            k(supineKnees.copy(lShoulder = 10.0, rShoulder = 10.0)),
            k(sym(torso = -60.0, shoulder = 30.0, hip = 80.0, knee = 100.0))),
        a("dead_bug", SIDE, KeyAngle(GlyphJoint.HIP, Side.RIGHT), core, false,
            k(sym(torso = -90.0, shoulder = 90.0, hip = 90.0, knee = 90.0)),
            k(sym(torso = -90.0, shoulder = 90.0, hip = 90.0, knee = 90.0).copy(lShoulder = 170.0, rHip = 15.0, rKnee = 5.0))),
        a("lying_stretch", SIDE, hip, setOf(S.L_THIGH, S.L_SHIN), false,
            k(sym(torso = -90.0)),
            k(sym(torso = -90.0).copy(lShoulder = 60.0, rShoulder = 60.0, lHip = 80.0))),
        a("supine_twist", SIDE, hip, core, false,
            k(supineKnees.copy(lShoulder = 90.0, rShoulder = 90.0)),
            k(sym(torso = -90.0, shoulder = 90.0, hip = 85.0, knee = 90.0))),
        a("bench_press", SIDE, elbow, S.ARMS, false,
            k(sym(torso = -90.0, shoulder = 90.0, knee = 90.0)),
            k(sym(torso = -90.0, shoulder = -60.0, elbow = 150.0, knee = 90.0))),
        a("leg_raise", SIDE, hip, core + S.THIGHS, false,
            k(sym(shoulder = 180.0, lift = 0.05)),
            k(sym(shoulder = 180.0, hip = 95.0, knee = 90.0, lift = 0.24))),
        a("boat", SIDE, hip, core + S.THIGHS, false,
            k(sym(torso = -10.0, shoulder = 80.0, hip = 115.0, knee = 125.0)),
            k(sym(torso = -35.0, shoulder = 55.0, hip = 95.0, knee = 10.0))),
        a("seated", SIDE, hip, core, false,
            k(sym(shoulder = 40.0, elbow = 40.0, hip = 90.0, knee = 165.0)),
            k(sym(shoulder = 40.0, elbow = 40.0, hip = 90.0, knee = 165.0, neck = 5.0))),
        a("seated_fold", SIDE, hip, core + S.THIGHS, false,
            k(sym(shoulder = 10.0, hip = 90.0)),
            k(sym(torso = 60.0, shoulder = 150.0, hip = 150.0))),
    )

    private val byIdMap = all.associateBy { it.id }

    /** The archetype with this id, or null. */
    fun byId(id: String): GlyphArchetype? = byIdMap[id]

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
