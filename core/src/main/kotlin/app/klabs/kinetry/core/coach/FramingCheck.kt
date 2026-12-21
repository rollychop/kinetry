package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.pose.VisibilityGate

/** Whether the camera sees the user well enough. [key] maps to a string resource; [text] is the English default. */
enum class FramingStatus(val key: String, val text: String) {
    OK("framing.ok", "You're in frame"),
    NO_PERSON("framing.no_person", "Step into view"),
    STEP_BACK("framing.step_back", "Step back"),
    MORE_LIGHT("framing.more_light", "More light needed"),
    TURN_SIDE("framing.turn_side", "Turn side-on"),
    FACE_CAMERA("framing.face_camera", "Face the camera");

    /** This status as an info cue. */
    val cue: Cue = Cue(key, text, CuePriority.INFO)
}

/**
 * Checks framing, in this order: no person → body cut off → too dark → wrong view.
 *
 * - NO_PERSON: no landmarks, or the main joints' presence is very low.
 * - STEP_BACK: shoulders, hips, knees, ankles or the exercise's extra landmarks (e.g. wrists for
 *   jumping jacks) out of frame or not present (both sides for front view, the nearer side for
 *   side view).
 * - MORE_LIGHT: joints are in frame but the better-seen side's mean visibility is low.
 * - TURN_SIDE / FACE_CAMERA: shoulder width ÷ torso length says the user faces the wrong way.
 */
object FramingCheck {
    private val core = intArrayOf(
        PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER, PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP,
    )

    /**
     * Checks [frame] for an exercise filmed from [view].
     * @param required extra landmarks the exercise needs in frame, as LEFT-side indices
     *   ([ExerciseCoach.requiredLandmarks]); they are checked on the same side(s) as the body.
     */
    fun check(
        frame: PoseFrame,
        view: CameraView,
        t: CoachThresholds.Framing = CoachThresholds.Framing(),
        required: IntArray = ExerciseCoach.NO_LANDMARKS,
    ): FramingStatus {
        if (frame.isEmpty) return FramingStatus.NO_PERSON
        if (VisibilityGate.meanPresence(frame, core) < 0.2) return FramingStatus.NO_PERSON

        fun inFrame(i: Int): Boolean {
            val l = frame[i]
            val m = VisibilityGate.EDGE_MARGIN
            return l.presence >= t.minPresence && l.x > m && l.x < 1 - m && l.y > m && l.y < 1 - m
        }
        fun sideInFrame(s: Side): Boolean {
            val i = PoseLandmark.of(s)
            for (j in i.body) if (!inFrame(j)) return false
            for (j in required) if (!inFrame(PoseLandmark.onSide(j, s))) return false
            return true
        }
        val framed = when (view) {
            CameraView.FRONT -> sideInFrame(Side.LEFT) && sideInFrame(Side.RIGHT)
            CameraView.SIDE -> sideInFrame(Side.LEFT) || sideInFrame(Side.RIGHT)
        }
        if (!framed) return FramingStatus.STEP_BACK

        fun vis(s: Side): Double = VisibilityGate.meanVisibility(frame, PoseLandmark.of(s).body)
        if (maxOf(vis(Side.LEFT), vis(Side.RIGHT)) < t.minVisibility) return FramingStatus.MORE_LIGHT

        val ratio = facingRatio(frame)
        if (!ratio.isNaN()) {
            if (view == CameraView.SIDE && ratio > t.facingRatio) return FramingStatus.TURN_SIDE
            if (view == CameraView.FRONT && ratio < t.sideRatio) return FramingStatus.FACE_CAMERA
        }
        return FramingStatus.OK
    }

    /** Shoulder width ÷ torso length in pixels: about 0.6+ facing the camera, under 0.35 side-on. */
    fun facingRatio(frame: PoseFrame): Double {
        if (frame.isEmpty) return Double.NaN
        val width = (frame.point(PoseLandmark.LEFT_SHOULDER) - frame.point(PoseLandmark.RIGHT_SHOULDER)).length
        val torso = (frame.mid(PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER) -
            frame.mid(PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP)).length
        return if (torso <= 0.0) Double.NaN else width / torso
    }
}
