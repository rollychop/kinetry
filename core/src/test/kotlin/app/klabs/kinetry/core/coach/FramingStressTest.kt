package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.at
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [FramingCheck] states and precedence, and how [CoachSession] debounces and voices them. */
class FramingStressTest {
    private val stand = archetypePoses("squat")[0]
    private val side = SyntheticPose(GlyphView.SIDE).frame(0, stand)
    private val front = SyntheticPose(GlyphView.FRONT).frame(0, stand)
    private val legs = intArrayOf(25, 26, 27, 28)
    private val core = intArrayOf(11, 12, 23, 24)

    private fun check(f: PoseFrame, v: CameraView) = FramingCheck.check(f, v)

    @Test
    fun eachStatusInBothViews() {
        assertEquals(FramingStatus.OK, check(side, CameraView.SIDE))
        assertEquals(FramingStatus.OK, check(front, CameraView.FRONT))
        assertEquals(FramingStatus.TURN_SIDE, check(front, CameraView.SIDE))
        assertEquals(FramingStatus.FACE_CAMERA, check(side, CameraView.FRONT))
        assertEquals(FramingStatus.NO_PERSON, check(SyntheticPose(GlyphView.SIDE).empty(0), CameraView.SIDE))
        assertEquals(FramingStatus.NO_PERSON, check(FrameOps.edit(side, core) { it.copy(presence = 0.1f) }, CameraView.SIDE))
        assertEquals(FramingStatus.STEP_BACK, check(FrameOps.shift(front, 0.0, 0.08), CameraView.FRONT))
        assertEquals(FramingStatus.MORE_LIGHT, check(FrameOps.edit(front, IntArray(33) { it }) { it.copy(visibility = 0.3f) }, CameraView.FRONT))
    }

    @Test
    fun precedenceIsPersonThenCutOffThenLightThenView() {
        // Wrong view + dark + feet cut off → STEP_BACK wins over light and view.
        val bad = FrameOps.edit(FrameOps.shift(front, 0.0, 0.08), IntArray(33) { it }) { it.copy(visibility = 0.3f) }
        assertEquals(FramingStatus.STEP_BACK, check(bad, CameraView.SIDE))
        // Wrong view + dark → MORE_LIGHT.
        assertEquals(FramingStatus.MORE_LIGHT, check(FrameOps.edit(front, IntArray(33) { it }) { it.copy(visibility = 0.3f) }, CameraView.SIDE))
        // No presence on the core beats everything.
        assertEquals(FramingStatus.NO_PERSON, check(FrameOps.edit(bad, core) { it.copy(presence = 0.0f) }, CameraView.SIDE))
    }

    @Test
    fun sideViewNeedsOnlyTheNearLegFrontViewNeedsBoth() {
        val farCut = FrameOps.edit(side, intArrayOf(26, 28)) { it.copy(presence = 0.1f) }
        assertEquals(FramingStatus.OK, check(farCut, CameraView.SIDE))
        val oneFootOut = FrameOps.edit(front, intArrayOf(28)) { it.copy(x = 1.01f) }
        assertEquals(FramingStatus.STEP_BACK, check(oneFootOut, CameraView.FRONT))
    }

    @Test
    fun corruptCoordinatesAreOutOfFrameNotACrash() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -0.5f, 1.5f)) {
            assertEquals(FramingStatus.STEP_BACK, check(FrameOps.edit(front, legs) { it.copy(y = bad) }, CameraView.FRONT), "y=$bad")
        }
        // Shoulders and hips collapsed to one point: no facing ratio, so no view cue.
        val collapsed = FrameOps.edit(side, core) { it.copy(x = 0.5f, y = 0.5f) }
        assertTrue(FramingCheck.facingRatio(collapsed).isNaN())
        assertEquals(FramingStatus.OK, check(collapsed, CameraView.SIDE))
    }

    @Test
    fun walkingInFromTheEdgeIsStepBackUntilTheWholeBodyIsIn() {
        // Enters from the right: fully out (x+0.9), half in (x+0.47), then centred.
        val gen = SyntheticPose(GlyphView.FRONT)
        val states = listOf(0.9, 0.47, 0.0).map { dx -> check(FrameOps.shift(gen.frame(0, stand), dx, 0.0), CameraView.FRONT) }
        assertEquals(FramingStatus.STEP_BACK, states[0])
        assertEquals(FramingStatus.STEP_BACK, states[1])
        assertEquals(FramingStatus.OK, states[2])
    }

    // --- Session debounce and voice ---------------------------------------------------------------

    private fun session() = CoachSession(SquatCoach())

    @Test
    fun framingThatFlickersFasterThanTheDebounceNeverChanges() {
        val s = session()
        val gen = SyntheticPose(GlyphView.SIDE)
        val states = gen.at(30, 0, 6000) { stand }.map { f ->
            // 300 ms cut off, 300 ms fine, …
            if ((f.timestampMs / 300) % 2 == 1L) s.update(FrameOps.shift(f, 0.0, 0.08)) else s.update(f)
        }
        assertTrue(states.all { it.framing == FramingStatus.OK }, "flickering framing leaked: ${states.map { it.framing }.toSet()}")
    }

    @Test
    fun framingChangeNeedsTheDebounceAndIsSpokenOnce() {
        val s = session()
        val gen = SyntheticPose(GlyphView.SIDE)
        val states = gen.at(30, 0, 6000) { stand }.map { f -> s.update(if (f.timestampMs in 2000 until 4000) FrameOps.shift(f, 0.0, 0.08) else f) }
        val firstBad = states.first { it.framing == FramingStatus.STEP_BACK }
        assertTrue(firstBad.timestampMs in 2700..2766, "changed at ${firstBad.timestampMs}")
        assertEquals(FramingStatus.STEP_BACK.key, firstBad.spoken?.key)
        assertEquals(1, states.count { it.spoken?.key == FramingStatus.STEP_BACK.key })
        val back = states.first { it.timestampMs > 4000 && it.framing == FramingStatus.OK }
        assertTrue(back.timestampMs in 4700..4766, "back at ${back.timestampMs}")
        assertTrue(back.spoken != null, "returning to frame should be acknowledged")
    }

    @Ignore("BUG: CoachSession never speaks a framing problem that is present from the first frame (e.g. feet cut off at the start), so a user away from the phone gets no 'Step back'")
    @Test
    fun framingProblemFromTheFirstFrameIsSpoken() {
        val s = session()
        val gen = SyntheticPose(GlyphView.SIDE)
        val states = gen.at(30, 0, 3000) { stand }.map { s.update(FrameOps.shift(it, 0.0, 0.08)) }
        assertTrue(states.all { it.framing == FramingStatus.STEP_BACK })
        assertTrue(states.any { it.spoken?.key == FramingStatus.STEP_BACK.key }, "never spoken")
    }

    /**
     * The session doesn't feed the arbiter while framing is bad; check that a fault seen just before an
     * interruption doesn't skip its 400 ms persistence when a new fault appears after framing returns.
     */
    @Test
    fun faultPersistenceRestartsAfterAFramingInterruption() {
        val push = archetypePoses("push_up")[0]
        val sag = push.copy(lHip = -25.0, rHip = -25.0)
        val gen = SyntheticPose(GlyphView.SIDE)
        val s = CoachSession(PushUpCoach())
        // 1 s clean, 300 ms sag (not yet shown), 2 s out of frame, 600 ms clean in frame, then a new sag
        // from 3900 ms. Framing is debounced back to OK at about 4000 ms.
        val frames = gen.at(30, 0, 1000) { push } + gen.at(30, 1000, 300) { sag } +
            gen.at(30, 1300, 2000) { sag }.map { FrameOps.shift(it, 0.0, 0.3) } +
            gen.at(30, 3300, 600) { push } + gen.at(30, 3900, 3000) { sag }
        val states = frames.map(s::update)
        assertTrue(states.any { it.framing == FramingStatus.STEP_BACK })
        val shown = states.first { it.timestampMs > 3300 && it.cue?.key == CueKey.HIPS_SAG.key }.timestampMs
        assertTrue(shown - 3900 >= 400, "the new sag was shown ${shown - 3900} ms after it started")
    }
}
