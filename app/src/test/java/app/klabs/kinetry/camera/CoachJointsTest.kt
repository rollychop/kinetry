package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.coach.RepTrace
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.ui.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The overlay's marks: the key angle's joints, the joint behind each cue, and the chart's depth scale. */
class CoachJointsTest {
    private fun spec(id: String) = TestData.repo.exercise(id)!!.camera!!

    @Test fun squatKeyAngleIsTheKneeOnTheMatchingSide() {
        val bottom = archetypePoses("squat")[1]
        val f = SyntheticPose(GlyphView.SIDE).frame(0, bottom)
        val left = CoachJoints.angleAt(f, CoachJoints.Triple(PoseLandmark.LEFT_HIP, PoseLandmark.LEFT_KNEE, PoseLandmark.LEFT_ANKLE))!!
        val t = CoachJoints.keyTriple(spec("squat"), "KNEE", left, f, null)
        assertNotNull(t)
        assertTrue(t!!.vertex == PoseLandmark.LEFT_KNEE || t.vertex == PoseLandmark.RIGHT_KNEE)
        assertEquals(left, CoachJoints.angleAt(f, t)!!, 1.0)
    }

    @Test fun frontViewYogaUsesItsFirstTargetOnTheWorkingSide() {
        val tree = spec("tree_pose")
        val first = tree.targets.first().joint
        val f = SyntheticPose(GlyphView.FRONT).frame(0, archetypePoses("tree")[1])
        val right = CoachJoints.keyTriple(tree, "KNEE", null, f, Side.RIGHT)!!
        val left = CoachJoints.keyTriple(tree, "KNEE", null, f, Side.LEFT)!!
        assertTrue(first, right.vertex != left.vertex)
    }

    @Test fun cuesPointAtTheirJoint() {
        val f = SyntheticPose(GlyphView.SIDE).frame(0, archetypePoses("squat")[1])
        assertEquals(listOf(PoseLandmark.LEFT_KNEE), CoachJoints.flagged(spec("squat"), CueKey.GO_LOWER.cue, f, Side.LEFT))
        assertEquals(listOf(PoseLandmark.RIGHT_HIP), CoachJoints.flagged(spec("squat"), CueKey.CHEST_UP.cue, f, Side.RIGHT))
        assertEquals(listOf(PoseLandmark.LEFT_ANKLE), CoachJoints.flagged(spec("squat"), CueKey.HEELS_DOWN.cue, f, Side.LEFT))
        assertEquals(listOf(PoseLandmark.LEFT_ELBOW), CoachJoints.flagged(spec("push_up"), CueKey.CHEST_LOWER.cue, f, Side.LEFT))
        // Front view: both feet for "Jump your feet wider".
        val jj = CoachJoints.flagged(spec("jumping_jack"), CueKey.FEET_WIDER.cue, f, null)
        assertEquals(setOf(PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE), jj.toSet())
        // Tempo and framing cues have no joint.
        assertTrue(CoachJoints.flagged(spec("squat"), CueKey.SLOW_DOWN.cue, f, Side.LEFT).isEmpty())
        assertTrue(CoachJoints.flagged(spec("squat"), CueKey.LOOKS_GOOD.cue, f, Side.LEFT).isEmpty())
    }

    @Test fun yogaCueKeysNameTheirJoint() {
        val f = SyntheticPose(GlyphView.FRONT).frame(0, archetypePoses("tree")[1])
        val cue = Cue("pose.tree_pose.right_knee.low", "Open your knee", CuePriority.ALIGNMENT)
        assertEquals(listOf(PoseLandmark.RIGHT_KNEE), CoachJoints.flagged(spec("tree_pose"), cue, f, Side.LEFT))
        // Side view: left_/right_ mean the near side.
        val side = SyntheticPose(GlyphView.SIDE).frame(0, GlyphPose())
        val dog = Cue("pose.downward_dog.left_hip.high", "Lift your hips", CuePriority.ALIGNMENT)
        assertEquals(listOf(PoseLandmark.RIGHT_HIP), CoachJoints.flagged(spec("downward_dog"), dog, side, Side.RIGHT))
    }

    @Test fun repTargetMeasuresDepthBothWays() {
        val squat = RepTarget.of("squat")!!
        val deep = RepTrace(1, true, null, 0, 1000, 92.0, 170.0)
        val shallow = RepTrace(2, false, NoRepReason.DEPTH, 0, 1000, 130.0, 170.0)
        assertTrue(squat.progress(deep) > 1.0)
        assertTrue(squat.progress(shallow) < 1.0)
        assertEquals(92.0, squat.reached(deep), 0.0)
        val bridge = RepTarget.of("glute_bridge")!!
        val up = RepTrace(1, true, null, 0, 1000, 135.0, 172.0)
        assertTrue(bridge.progress(up) > 1.0)
        assertEquals(172.0, bridge.reached(up), 0.0)
        assertEquals(null, RepTarget.of("plank"))
    }
}
