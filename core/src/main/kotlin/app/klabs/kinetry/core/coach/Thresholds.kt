package app.klabs.kinetry.core.coach

import kotlinx.serialization.Serializable

/**
 * Every tunable number of the camera coach, in one place. Defaults are the starting values from
 * research-pose.md §5.3; they need tuning on recorded reps. Angles are interior degrees.
 *
 * Serializable so each motion replay records the thresholds its set was judged with.
 */
@Serializable
data class CoachThresholds(
    val timing: Timing = Timing(),
    val squat: Squat = Squat(),
    val pushUp: PushUp = PushUp(),
    val lunge: Lunge = Lunge(),
    val plank: Plank = Plank(),
    val bridge: Bridge = Bridge(),
    val jack: JumpingJack = JumpingJack(),
    val hold: Hold = Hold(),
    val framing: Framing = Framing(),
) {
    /** Shared timing rules. */
    @Serializable
    data class Timing(
        val minRepMs: Long = 400,
        val maxRepMs: Long = 10_000,
        /**
         * Tracking gaps up to this long hold the rep state; longer ones (hidden joints, or no frames
         * arriving at all) abandon the rep, and hold timers treat them as out of pose.
         */
        val gapMs: Long = 500,
        /** Out of the start posture this long during a rep abandons it (used when setup gate is active). */
        val notReadyMs: Long = 200,
        /** Re-check the setup posture gate after the person leaves frame / loses tracking this long. */
        val leaveFrameResetMs: Long = 1_500,
        /** Hysteresis frame counts for rep states (arm at rest, hold peak, confirm return to rest). */
        val armFrames: Int = 3,
        val peakFrames: Int = 2,
        val returnFrames: Int = 2,
        /** Side-view selection hysteresis: challenger must lead by [sideSwitchMargin] for [sideSwitchHoldMs]. */
        val sideSwitchMargin: Double = 0.15,
        val sideSwitchHoldMs: Long = 1_000,
        /** A fault must persist this long before its cue shows. */
        val cuePersistMs: Long = 400,
        /** A shown cue stays at least this long. */
        val cueMinShowMs: Long = 1500,
        /** The same cue is not spoken again within this time. */
        val voiceRepeatMs: Long = 4000,
        /** One Euro filter for joint angles (degrees). */
        val filterMinCutoff: Double = 1.2,
        val filterBeta: Double = 0.02,
    )

    @Serializable
    data class Squat(
        val rest: Double = 160.0,
        val start: Double = 140.0,
        val peak: Double = 100.0,
        val torsoLeanMax: Double = 45.0,
        /** Heel rise as a fraction of leg (hip–ankle) length. */
        val heelRise: Double = 0.03,
        val minRom: Double = 40.0,
        /** Feet planted (ready): the ankles' heights differ by at most this fraction of leg length. */
        val plantedMax: Double = 0.1,
        /**
         * A rep window with a lifted foot still counts only with squat evidence: the hip drops at
         * least this fraction of the standing leg length, or both knees bend past [start].
         */
        val hipDropMin: Double = 0.2,
        /**
         * A rep window with a lifted foot must end with the hip back within this fraction of the
         * standing leg length of where it started (stepping down from a box ends lower).
         */
        val hipReturnMax: Double = 0.1,
        /** "Both knees bent" squat evidence needs this many frames in a row. */
        val bothKneesBentFrames: Int = 3,
    )

    @Serializable
    data class PushUp(
        val rest: Double = 155.0,
        val start: Double = 135.0,
        val peak: Double = 95.0,
        /** Signed body line below this = hips sagging. */
        val sagBelow: Double = 160.0,
        /** Signed body line above this = hips piking. */
        val pikeAbove: Double = 200.0,
        val minRom: Double = 40.0,
        /** Ready (in push-up position) when the shoulder–ankle (or –knee) line is within this of horizontal. */
        val horizontalMax: Double = 40.0,
    )

    @Serializable
    data class Lunge(
        val rest: Double = 160.0,
        val start: Double = 140.0,
        /**
         * Front-knee depth for a counted rep. 105° (research: 100°) leaves margin for a 15 fps phone that
         * also loses frames: the smoothed angle lags the true bottom by a few degrees there.
         */
        val peak: Double = 105.0,
        val backKneeMax: Double = 130.0,
        val torsoLeanMax: Double = 25.0,
        val frontShinMax: Double = 35.0,
        val minRom: Double = 40.0,
        /**
         * At the bottom of a lunge the ankles must be at least this many leg lengths apart along the
         * facing direction; a shallower "rep" (e.g. a walking stride) is ignored.
         */
        val minSplit: Double = 0.5,
        /** Ankle split (leg lengths) above which the front leg is told by ankle order. */
        val splitForSide: Double = 0.15,
        /**
         * A lunge drops the hip at least this fraction of the standing leg length below its standing
         * height; walking and marching keep it level.
         */
        val hipDropMin: Double = 0.15,
        /** Near knee at least this far (leg lengths) ahead of its hip at depth: the near leg is in front. */
        val thighForwardFront: Double = 0.2,
        /** Near knee at most this far ahead of its hip (behind it when negative): the near leg is the back leg. */
        val thighForwardBack: Double = 0.05,
    )

    @Serializable
    data class Plank(
        val lineMin: Double = 165.0,
        val lineMax: Double = 195.0,
        /** The shoulder–ankle line must be within this many degrees of horizontal. */
        val horizontalMax: Double = 30.0,
        val forearmElbowMin: Double = 70.0,
        val forearmElbowMax: Double = 110.0,
        val highElbowMin: Double = 150.0,
        /**
         * Forearm plank: shoulders may be ahead of the elbows (in the facing direction) by this
         * fraction of upper-arm length (research-pose.md §5.3).
         */
        val stackTolerance: Double = 0.15,
        /** Forearm plank: an elbow straighter than this is a high plank ("Lower onto your forearms"). */
        val forearmStraightArm: Double = 140.0,
    )

    @Serializable
    data class Bridge(
        /** Signed hip angle (shoulder–hip–knee): down at or below [rest], up at or above [peak]. */
        val rest: Double = 140.0,
        val start: Double = 150.0,
        val peak: Double = 165.0,
        val archAbove: Double = 185.0,
        val kneeMinAtTop: Double = 70.0,
        val kneeMaxAtTop: Double = 110.0,
        val minRom: Double = 20.0,
        /** Ready (lying down) when the shoulder–ankle line is within this of horizontal. */
        val horizontalMax: Double = 30.0,
    )

    @Serializable
    data class JumpingJack(
        val armsClosed: Double = 45.0,
        val armsOpen: Double = 140.0,
        /** Ankle gap / shoulder width. */
        val feetClosed: Double = 1.1,
        val feetOpen: Double = 1.5,
        /**
         * Counting thresholds on the 0 (closed) … 1 (open) openness scale: closed at or below
         * [restOpenness], a rep starts above [startOpenness], open at or above [peakOpenness].
         * The dead band keeps a quick jack that doesn't quite close or open on every frame counting.
         */
        val restOpenness: Double = 0.2,
        val startOpenness: Double = 0.4,
        val peakOpenness: Double = 0.85,
        /** One Euro filter for the arm angle (degrees). */
        val filterMinCutoff: Double = 2.5,
        val filterBeta: Double = 0.05,
        /** One Euro filter for the feet ratio (shoulder widths; a few units per second when jumping). */
        val feetMinCutoff: Double = 2.5,
        val feetBeta: Double = 2.0,
        /** Torso lean above this means not standing (not ready). */
        val uprightMax: Double = 35.0,
    )

    @Serializable
    data class Hold(
        /** Time in pose before the hold timer starts (that time is then counted). */
        val startDelayMs: Long = 500,
        /** Time out of pose that is forgiven if the user comes back (research-pose.md §5.2: 1 s). */
        val graceMs: Long = 1000,
        /** Visibility needed for hold joints. */
        val minVisibility: Float = 0.5f,
    )

    @Serializable
    data class Framing(
        val minPresence: Double = 0.5,
        val minVisibility: Double = 0.5,
        /** Shoulder width / torso length above this = facing the camera. */
        val facingRatio: Double = 0.6,
        /** Shoulder width / torso length below this = side-on. */
        val sideRatio: Double = 0.35,
        /** A new framing status must last this long before it changes. */
        val debounceMs: Long = 700,
    )
}
