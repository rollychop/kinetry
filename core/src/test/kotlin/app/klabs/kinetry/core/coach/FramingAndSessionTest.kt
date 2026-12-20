package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.content.JointTarget
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.testing.run
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FramingAndSessionTest {
    private val stand = archetypePoses("stand")[0]
    private val side = SyntheticPose(GlyphView.SIDE)
    private val front = SyntheticPose(GlyphView.FRONT)

    private fun PoseFrame.mapLandmarks(f: (Int, app.klabs.kinetry.core.pose.Landmark) -> app.klabs.kinetry.core.pose.Landmark) =
        copy(landmarks = landmarks.mapIndexed(f))

    @Test
    fun okWhenWholeBodyVisibleInRightView() {
        assertEquals(FramingStatus.OK, FramingCheck.check(side.frame(0, stand), CameraView.SIDE))
        assertEquals(FramingStatus.OK, FramingCheck.check(front.frame(0, stand), CameraView.FRONT))
    }

    @Test
    fun noPerson() {
        assertEquals(FramingStatus.NO_PERSON, FramingCheck.check(side.empty(0), CameraView.SIDE))
        val ghost = side.frame(0, stand).mapLandmarks { _, l -> l.copy(presence = 0.05f) }
        assertEquals(FramingStatus.NO_PERSON, FramingCheck.check(ghost, CameraView.SIDE))
    }

    @Test
    fun stepBackWhenFeetAreCutOff() {
        val cut = front.frame(0, stand).mapLandmarks { i, l ->
            if (i in listOf(PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE)) l.copy(y = 0.995f, presence = 0.2f) else l
        }
        assertEquals(FramingStatus.STEP_BACK, FramingCheck.check(cut, CameraView.FRONT))
        // In side view one fully visible side is enough.
        val oneSide = side.frame(0, stand).mapLandmarks { i, l -> if (i == PoseLandmark.RIGHT_ANKLE) l.copy(y = 1.2f) else l }
        assertEquals(FramingStatus.OK, FramingCheck.check(oneSide, CameraView.SIDE))
    }

    @Test
    fun moreLightWhenVisibilityIsLow() {
        val dim = front.frame(0, stand, visibility = 0.3f)
        assertEquals(FramingStatus.MORE_LIGHT, FramingCheck.check(dim, CameraView.FRONT))
    }

    @Test
    fun wrongView() {
        assertEquals(FramingStatus.TURN_SIDE, FramingCheck.check(front.frame(0, stand), CameraView.SIDE))
        assertEquals(FramingStatus.FACE_CAMERA, FramingCheck.check(side.frame(0, stand), CameraView.FRONT))
        assertTrue(FramingCheck.facingRatio(side.frame(0, stand)) < 0.35)
        assertTrue(FramingCheck.facingRatio(front.frame(0, stand)) >= 0.55)
        assertTrue(FramingCheck.facingRatio(side.empty(0)).isNaN())
    }

    @Test
    fun framingStatusesHavePlainShortText() {
        FramingStatus.entries.forEach {
            assertTrue(it.key.startsWith("framing."))
            assertTrue(it.text.split(' ').size in 2..4, it.text)
        }
    }

    @Test
    fun sessionShowsDebouncedFramingCueAndSpeaksIt() {
        val s = CoachSession(SquatCoach())
        val states = side.run(0, 1000, { stand }).map(s::update) + side.run(1000, 2000, { null }).map(s::update)
        assertEquals(FramingStatus.OK, states.first().framing)
        val lost = states.first { it.framing == FramingStatus.NO_PERSON }
        assertTrue(lost.timestampMs >= 1000 + 700, "framing changed at ${lost.timestampMs}")
        assertEquals("framing.no_person", lost.cue?.key)
        assertEquals("framing.no_person", lost.spoken?.key)
        assertEquals(1, states.count { it.spoken?.key == "framing.no_person" })
    }

    @Test
    fun summaryOfEmptySession() {
        val s = CoachSession(PlankCoach())
        val sum = s.summary()
        assertEquals(0, sum.reps)
        assertEquals(0.0, sum.holdSeconds)
        assertEquals(0.0, sum.totalSeconds)
        assertNull(sum.mostFrequentCue)
        assertEquals("plank", sum.coachId)
    }

    @Test
    fun factoryBuildsEveryContentCameraCheck() {
        for (e in TestContent.repo.cameraExercises()) {
            val spec = e.camera!!
            assertTrue(Coaches.supports(spec), e.id)
            val coach = Coaches.create(spec)
            assertEquals(spec.kind, coach.kind, e.id)
            assertEquals(spec.view, coach.view, e.id)
            assertTrue(coach.keyLabel.isNotBlank())
        }
        assertIs<PushUpCoach>(Coaches.create(TestContent.repo.exercise("knee_push_up")!!.camera!!))
        assertIs<PlankCoach>(Coaches.create(TestContent.repo.exercise("plank_pose")!!.camera!!))
        assertIs<JumpingJackCoach>(Coaches.create(TestContent.repo.exercise("low_impact_jack")!!.camera!!))
        assertIs<PoseHoldCoach>(Coaches.create(TestContent.repo.exercise("tree_pose")!!.camera!!))
    }

    @Test
    fun factoryRejectsUnknownChecks() {
        val bad = CameraSpec("burpee", CameraKind.REPS, CameraView.SIDE)
        assertFalse(Coaches.supports(bad))
        assertFailsWith<IllegalArgumentException> { Coaches.create(bad) }
        val hold = CameraSpec("x", CameraKind.HOLD, CameraView.FRONT, targets = listOf(JointTarget("left_knee", 170.0, 10.0, "a", "b")))
        assertTrue(Coaches.supports(hold))
        assertIs<PoseHoldCoach>(Coaches.session(hold).coach)
    }

    @Test
    fun cueKeysAreStableAndShort() {
        val keys = CueKey.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        CueKey.entries.forEach {
            assertTrue(it.key.startsWith("cue."))
            assertTrue(it.text.split(' ').size in 2..5, it.text)
            assertEquals(it, CueKey.fromKey(it.key))
        }
        assertNull(CueKey.fromKey("pose.tree_pose.left_knee.low"))
    }
}
