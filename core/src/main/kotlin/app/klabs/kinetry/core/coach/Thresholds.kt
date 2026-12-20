package app.klabs.kinetry.core.coach

/**
 * Every tunable number of the camera coach, in one place. Defaults are the starting values from
 * research-pose.md §5.3; they need tuning on recorded reps. Angles are interior degrees.
 */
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
    data class Timing(
        val minRepMs: Long = 400,
        val maxRepMs: Long = 10_000,
        /** Tracking gaps up to this long hold the rep state; longer ones abandon the rep. */
        val gapMs: Long = 500,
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

    data class Squat(
        val rest: Double = 160.0,
        val start: Double = 140.0,
        val peak: Double = 100.0,
        val torsoLeanMax: Double = 45.0,
        /** Heel rise as a fraction of leg (hip–ankle) length. */
        val heelRise: Double = 0.03,
        val minRom: Double = 40.0,
    )

    data class PushUp(
        val rest: Double = 155.0,
        val start: Double = 135.0,
        val peak: Double = 95.0,
        /** Signed body line below this = hips sagging. */
        val sagBelow: Double = 160.0,
        /** Signed body line above this = hips piking. */
        val pikeAbove: Double = 200.0,
        val minRom: Double = 40.0,
    )

    data class Lunge(
        val rest: Double = 160.0,
        val start: Double = 140.0,
        val peak: Double = 100.0,
        val backKneeMax: Double = 130.0,
        val torsoLeanMax: Double = 25.0,
        val frontShinMax: Double = 35.0,
        val minRom: Double = 40.0,
    )

    data class Plank(
        val lineMin: Double = 165.0,
        val lineMax: Double = 195.0,
        /** The shoulder–ankle line must be within this many degrees of horizontal. */
        val horizontalMax: Double = 30.0,
        val forearmElbowMin: Double = 70.0,
        val forearmElbowMax: Double = 110.0,
        val highElbowMin: Double = 150.0,
        /** Shoulder–elbow horizontal offset allowed, as a fraction of upper-arm length (forearm plank). */
        val stackTolerance: Double = 0.15,
    )

    data class Bridge(
        /** Signed hip angle (shoulder–hip–knee): down at or below [rest], up at or above [peak]. */
        val rest: Double = 140.0,
        val start: Double = 150.0,
        val peak: Double = 165.0,
        val archAbove: Double = 185.0,
        val kneeMinAtTop: Double = 70.0,
        val kneeMaxAtTop: Double = 110.0,
        val minRom: Double = 20.0,
    )

    data class JumpingJack(
        val armsClosed: Double = 45.0,
        val armsOpen: Double = 140.0,
        /** Ankle gap / shoulder width. */
        val feetClosed: Double = 1.1,
        val feetOpen: Double = 1.5,
        val filterMinCutoff: Double = 2.5,
        val filterBeta: Double = 0.05,
    )

    data class Hold(
        /** Time in pose before the hold timer starts (that time is then counted). */
        val startDelayMs: Long = 500,
        /** Time out of pose that is forgiven if the user comes back. */
        val graceMs: Long = 500,
        /** Visibility needed for hold joints. */
        val minVisibility: Float = 0.5f,
    )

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
