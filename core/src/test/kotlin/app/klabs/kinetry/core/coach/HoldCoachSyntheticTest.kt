package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.glyph.GlyphKinematics
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.testing.run
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plank and yoga holds on synthetic landmarks. */
class HoldCoachSyntheticTest {
    private val plank = GlyphPose.sym(torso = 77.0, shoulder = 77.0, elbow = 90.0)
    private val plankLevel = GlyphPoint.L_ELBOW to GlyphPoint.L_ANKLE

    /** A plank with the hips bent by [hip] while the upper arms stay vertical (forearms on the floor). */
    private fun plankWithHips(hip: Double): GlyphPose {
        var p = plank.copy(lHip = hip, rHip = hip)
        repeat(4) {
            p = GlyphKinematics.level(p, GlyphView.SIDE, GlyphPoint.L_ELBOW, GlyphPoint.L_ANKLE)
            p = p.copy(lShoulder = p.torso, rShoulder = p.torso)
        }
        return p
    }

    private fun runSession(coach: ExerciseCoach, frames: List<PoseFrame>): Pair<CoachSession, List<CoachState>> {
        val s = CoachSession(coach)
        return s to frames.map(s::update)
    }

    @Test
    fun plankHoldAccruesOnlyWhileStraight() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val sag = plankWithHips(-25.0)
        val frames = gen.run(0, 3000, { plank }, plankLevel) +
            gen.run(3000, 2000, { sag }) +
            gen.run(5000, 3000, { plank }, plankLevel)
        val (s, states) = runSession(PlankCoach(), frames)
        val held = s.summary().holdSeconds
        assertTrue(held in 5.4..6.1, "held $held s of 6 s straight")
        assertEquals(8.0, s.summary().totalSeconds, 0.1)
        // No time accrues during the sag (the 1 s grace time is dropped once the user stays out).
        val atSagStart = states.first { it.timestampMs >= 3600 }.holdSeconds
        val atSagEnd = states.last { it.timestampMs < 5000 }.holdSeconds
        assertEquals(atSagStart, atSagEnd, 0.001)
        // The sag cue needs 400 ms of persistence.
        val cueAt = states.first { it.cue?.key == CueKey.HIPS_SAG.key }.timestampMs
        assertTrue(cueAt in 3400..4100, "sag cue at $cueAt")
        assertTrue(states.none { it.timestampMs < 3400 && it.cue?.key == CueKey.HIPS_SAG.key })
        assertEquals(CueKey.HIPS_SAG.key, s.summary().mostFrequentCue?.key)
    }

    @Test
    fun plankPikeIsCuedAndNotCounted() {
        val gen = SyntheticPose(GlyphView.SIDE)
        val pike = plankWithHips(35.0)
        val (s, states) = runSession(PlankCoach(), gen.run(0, 3000, { pike }))
        assertEquals(0.0, s.summary().holdSeconds)
        assertTrue(states.any { it.cue?.key == CueKey.HIPS_HIGH.key })
    }

    @Test
    fun highPlankNeedsStraightArms() {
        val gen = SyntheticPose(GlyphView.SIDE)
        val high = archetypePoses("push_up")[0]
        val hands = GlyphPoint.L_WRIST to GlyphPoint.L_ANKLE
        val (ok, _) = runSession(PlankCoach(PlankStyle.HIGH), gen.run(0, 2000, { high }, hands))
        assertTrue(ok.summary().holdSeconds > 1.8)
        // A forearm plank doesn't pass as a high plank.
        val (bent, states) = runSession(PlankCoach(PlankStyle.HIGH), gen.run(0, 2000, { plank }, plankLevel))
        assertEquals(0.0, bent.summary().holdSeconds)
        assertTrue(states.any { it.cue?.key == CueKey.STRAIGHTEN_ARMS.key })
    }

    @Test
    fun plankLostTrackingDoesNotCount() {
        val gen = SyntheticPose(GlyphView.SIDE)
        val frames = gen.run(0, 2000, { plank }, plankLevel) + gen.run(2000, 2000, { null }) + gen.run(4000, 2000, { plank }, plankLevel)
        val (s, _) = runSession(PlankCoach(), frames)
        assertTrue(s.summary().holdSeconds in 3.6..4.1, "held ${s.summary().holdSeconds}")
    }

    // --- Yoga ----------------------------------------------------------------------------------

    private fun spec(id: String) = TestContent.repo.exercise(id)!!.camera!!

    private fun yoga(id: String, side: HoldSide = HoldSide.AUTO) = Coaches.create(spec(id), side) as PoseHoldCoach

    @Test
    fun treePoseAccruesWithinTolerance() {
        val gen = SyntheticPose(GlyphView.FRONT, jitterPx = 1.0)
        val tree = archetypePoses("tree")[1]
        val coach = yoga("tree_pose")
        val (s, states) = runSession(coach, gen.run(0, 4000, { tree }))
        assertTrue(s.summary().holdSeconds in 3.4..4.0, "held ${s.summary().holdSeconds}")
        assertEquals(Side.RIGHT, coach.workingSide)
        assertTrue(states.drop(5).all { it.cue?.key == CueKey.LOOKS_GOOD.key })
    }

    @Test
    fun treePoseMirrorsForTheOtherLeg() {
        val gen = SyntheticPose(GlyphView.FRONT, jitterPx = 1.0)
        val leftLeg = archetypePoses("tree")[1].mirrored()
        val auto = yoga("tree_pose")
        val (a, _) = runSession(auto, gen.run(0, 4000, { leftLeg }))
        assertTrue(a.summary().holdSeconds in 3.4..4.0)
        assertEquals(Side.LEFT, auto.workingSide)

        val (l, _) = runSession(yoga("tree_pose", HoldSide.LEFT), gen.run(0, 4000, { leftLeg }))
        assertTrue(l.summary().holdSeconds in 3.4..4.0)

        // Forced to the right leg, the left-leg tree is out of tolerance and cues the right knee.
        val (r, states) = runSession(yoga("tree_pose", HoldSide.RIGHT), gen.run(0, 4000, { leftLeg }))
        assertEquals(0.0, r.summary().holdSeconds)
        assertTrue(states.any { it.cue?.key == "pose.tree_pose.left_knee.low" })
    }

    @Test
    fun treePoseOutOfToleranceCuesJoint() {
        val gen = SyntheticPose(GlyphView.FRONT)
        val standing = archetypePoses("stand")[0]
        val (s, states) = runSession(yoga("tree_pose", HoldSide.RIGHT), gen.run(0, 3000, { standing.copy(lShoulder = 10.0) }))
        assertEquals(0.0, s.summary().holdSeconds)
        val cue = states.last().cue!!
        assertEquals("pose.tree_pose.right_knee.high", cue.key)
        assertEquals(CuePriority.ALIGNMENT, cue.priority)
    }

    @Test
    fun mirroredCueTextSwapsSides() {
        val gen = SyntheticPose(GlyphView.FRONT)
        val w2 = archetypePoses("warrior_2")[1].mirrored()
        val lowLeftArmMirror = w2.copy(rShoulder = 40.0) // in the mirrored pose this is the subject's right arm
        val (_, states) = runSession(yoga("warrior_2", HoldSide.LEFT), gen.run(0, 3000, { lowLeftArmMirror }))
        val cue = states.mapNotNull { it.cue }.first { it.key.startsWith("pose.warrior_2.") && it.key.endsWith(".low") }
        assertEquals("pose.warrior_2.right_shoulder.low", cue.key)
        assertEquals("Raise your right arm to shoulder height.", cue.text)
        assertEquals("Lift your right leg.", PoseHoldCoach.swapSides("Lift your left leg."))
        assertEquals("Right then left", PoseHoldCoach.swapSides("Left then right"))
    }

    @Test
    fun swapSidesLeavesRightAnglesAlone() {
        assertEquals("Bend your right elbow to a right angle.", PoseHoldCoach.swapSides("Bend your left elbow to a right angle."))
        assertEquals("Keep the left knee at a right-angle", PoseHoldCoach.swapSides("Keep the right knee at a right-angle"))
        assertEquals("Two right angles, left side", PoseHoldCoach.swapSides("Two right angles, right side"))
        // Whole words only, and swapping twice gives the text back.
        assertEquals("Upright, bright, leftover", PoseHoldCoach.swapSides("Upright, bright, leftover"))
        val s = "Left arm up, right knee at a right angle."
        assertEquals(s, PoseHoldCoach.swapSides(PoseHoldCoach.swapSides(s)))
    }

    @Test
    fun warriorTwoHoldsBothSides() {
        val gen = SyntheticPose(GlyphView.FRONT, jitterPx = 1.0)
        val w2 = archetypePoses("warrior_2")[1]
        val (r, _) = runSession(yoga("warrior_2"), gen.run(0, 3000, { w2 }))
        val (l, _) = runSession(yoga("warrior_2"), gen.run(0, 3000, { w2.mirrored() }))
        assertTrue(r.summary().holdSeconds in 2.4..3.0, "right ${r.summary().holdSeconds}")
        assertTrue(l.summary().holdSeconds in 2.4..3.0, "left ${l.summary().holdSeconds}")
        // Stepping out of the pose for 2 s pauses the timer.
        val stand = archetypePoses("warrior_2")[0]
        val frames = gen.run(0, 2000, { w2 }) + gen.run(2000, 2000, { stand }) + gen.run(4000, 2000, { w2 })
        val (b, _) = runSession(yoga("warrior_2"), frames)
        assertTrue(b.summary().holdSeconds in 3.2..4.1, "with break ${b.summary().holdSeconds}")
    }

    @Test
    fun sideViewYogaUsesNearSide() {
        val gen = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0)
        val chair = archetypePoses("chair")[1]
        val coach = yoga("chair_pose")
        assertEquals(CameraView.SIDE, coach.view)
        assertEquals(CameraKind.HOLD, coach.kind)
        val (s, _) = runSession(coach, gen.run(0, 3000, { chair }))
        assertTrue(s.summary().holdSeconds in 2.4..3.0, "held ${s.summary().holdSeconds}")
    }

    @Test
    fun everyYogaGlyphHoldsItsOwnCameraTargets() {
        // The glyph for each camera-checked yoga pose should satisfy its own targets (front pose keyframe).
        val repo = TestContent.repo
        // Cobra is skipped: a rigid-spine stick figure can't reach its hip and elbow targets with the
        // pelvis and hands on the floor (the real spine curves). Its targets need checking on real poses.
        for (e in repo.cameraExercises().filter { it.camera!!.targets.isNotEmpty() && it.id != "cobra_pose" }) {
            val anim = app.klabs.kinetry.core.glyph.Archetypes.forRef(e.glyph)!!
            val view = if (e.camera!!.view == CameraView.FRONT) GlyphView.FRONT else GlyphView.SIDE
            val gen = SyntheticPose(view)
            val pose = anim.poses.last()
            val (s, states) = runSession(yoga(e.id), gen.run(0, 2500, { pose }))
            assertTrue(s.summary().holdSeconds > 1.5, "${e.id} held ${s.summary().holdSeconds}, last cue ${states.last().cue}")
        }
    }
}
