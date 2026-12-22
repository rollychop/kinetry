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
    val hinge: Hinge = Hinge(),
    val lyingCore: LyingCore = LyingCore(),
    val kick: DonkeyKick = DonkeyKick(),
    val frontRaise: FrontRaise = FrontRaise(),
    val sumo: SumoSquat = SumoSquat(),
    val sideLunge: SideLunge = SideLunge(),
    val sideLegRaise: SideLegRaise = SideLegRaise(),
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
        /**
         * Jump lunges never stand up between reps: the knees only straighten this far in the air, so this
         * is the rest angle of the `jump` variant (which also uses 1-frame dwell, the move is quick).
         */
        val jumpRest: Double = 150.0,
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

    /**
     * Single-leg Romanian deadlift, side view. Counts on the smaller hip angle (shoulder–hip–knee): the
     * standing leg's, since the free leg stays in line with the torso.
     */
    @Serializable
    data class Hinge(
        val rest: Double = 160.0,
        val start: Double = 140.0,
        /** About 60° of torso lean with the standing thigh upright. */
        val peak: Double = 120.0,
        val minRom: Double = 30.0,
        /** The free foot must rise at least this fraction of leg length above the standing foot during the rep. */
        val footLift: Double = 0.15,
        /** The torso must lean at least this far during the rep (a high-knee march keeps it upright). */
        val minLean: Double = 30.0,
        /**
         * With an ankle unseen all rep (no foot lift to measure), the two hip angles must differ by at least
         * this at the bottom: the free leg in line with the torso, where a two-footed bend has them equal.
         */
        val legSplit: Double = 30.0,
        /** Standing knee bent more than this at the bottom → "Push your hips back" (a squat, not a hinge). */
        val standingKneeMin: Double = 130.0,
        /** Free leg's hip angle below this at the bottom → "Reach your leg back". */
        val backLegMin: Double = 150.0,
    )

    /** Lying core moves, side view at floor level. Each counts on one angle; see [LyingCoreCoach]. */
    @Serializable
    data class LyingCore(
        /** Crunch: shoulders' lift, the hip→shoulder line from horizontal (0 = flat). */
        val crunchRest: Double = 10.0,
        val crunchStart: Double = 15.0,
        val crunchPeak: Double = 25.0,
        val crunchMinRom: Double = 12.0,
        /** Crunch rising past this is a sit-up → "Just lift your shoulders". */
        val crunchSitUpAbove: Double = 60.0,
        /** Reverse crunch: hip angle shoulder–hip–knee from knees over hips (~90°) to knees at the chest. */
        val reverseRest: Double = 80.0,
        val reverseStart: Double = 72.0,
        val reversePeak: Double = 58.0,
        val reverseMinRom: Double = 18.0,
        /** Lying leg raise: hip angle with straight legs, from near the floor to pointing up. */
        val legRaiseRest: Double = 150.0,
        val legRaiseStart: Double = 140.0,
        val legRaisePeak: Double = 105.0,
        val legRaiseMinRom: Double = 40.0,
        /** V-up: hip angle from lying flat to the V. */
        val vUpRest: Double = 150.0,
        val vUpStart: Double = 130.0,
        val vUpPeak: Double = 85.0,
        val vUpMinRom: Double = 50.0,
        /**
         * Leg raise and V-up: during a rep the legs must lift at least this far off the floor (the higher
         * hip→ankle line, degrees above horizontal), or the window is dropped (a sit-up, a glute bridge,
         * sitting down on a chair).
         */
        val legRaiseLegLift: Double = 20.0,
        val vUpLegLift: Double = 25.0,
        /** V-up: lying seen within this long still counts as lying when a rep starts (the torso lifts first). */
        val vUpLyingGraceMs: Long = 1000,
        /** Ready (lying down): the hip→shoulder line (or hip→ankle for the crunch) within this of horizontal. */
        val lyingMax: Double = 30.0,
        /** Reverse crunch: the pelvis curls up, so the torso may tilt this far and still count as lying. */
        val reverseLyingMax: Double = 40.0,
        /** Leg raise and V-up: knee bent more than this → "Keep your legs straight". */
        val straightKneeMin: Double = 140.0,
    )

    /**
     * Donkey kick, side view on hands and knees. Counts on the kicking leg's hip extension: the signed
     * shoulder–hip–knee angle seen from the floor, 90° with the thigh under the hip, 180° in line with the
     * back, more when the leg passes the line (arching).
     */
    @Serializable
    data class DonkeyKick(
        val rest: Double = 110.0,
        val start: Double = 125.0,
        val peak: Double = 155.0,
        val minRom: Double = 30.0,
        val archAbove: Double = 195.0,
        /** Ready: the near shoulder–hip line within this of horizontal… */
        val horizontalMax: Double = 35.0,
        /** …and the supporting thigh under the hip (its extension at most this). */
        val supportMax: Double = 125.0,
    )

    /** Dumbbell front raise, side view. Counts on the hip–shoulder–wrist angle. */
    @Serializable
    data class FrontRaise(
        val rest: Double = 25.0,
        val start: Double = 45.0,
        val peak: Double = 80.0,
        val minRom: Double = 35.0,
        /** Raised past this → "Stop at shoulder height". */
        val overAbove: Double = 115.0,
        /** Torso lean above this during a rep → "Don't lean back". */
        val leanMax: Double = 15.0,
        /** Ready: standing (torso lean at most this). */
        val uprightMax: Double = 30.0,
    )

    /** Sumo squat, front view. Counts on the mean knee angle seen face-on (knees travel out, so it shows). */
    @Serializable
    data class SumoSquat(
        val rest: Double = 155.0,
        val start: Double = 140.0,
        /** Looser than the side-view squat: a face-on knee angle is foreshortened. */
        val peak: Double = 115.0,
        val minRom: Double = 35.0,
        /** Ready: a wide stance, ankle gap at least this many shoulder widths… */
        val wideStance: Double = 1.3,
        /** …and standing (torso lean at most this). */
        val uprightMax: Double = 30.0,
        /** During a rep the knee gap below this fraction of the ankle gap → "Push your knees out". */
        val kneesInMin: Double = 0.85,
    )

    /** Side (lateral) lunge, front view. Counts on the more bent knee; tallied per bent leg. */
    @Serializable
    data class SideLunge(
        val rest: Double = 155.0,
        val start: Double = 140.0,
        val peak: Double = 110.0,
        val minRom: Double = 35.0,
        /** At the bottom the ankles at least this many shoulder widths apart (a step out, not a squat). */
        val minStep: Double = 1.4,
        /** At the bottom the other knee straighter than this, or the rep was a squat and is ignored. */
        val squatKnee: Double = 120.0,
        /** At the bottom the other knee bent past this → "Keep other leg straight". */
        val straightMin: Double = 150.0,
        val uprightMax: Double = 30.0,
    )

    /**
     * Side-lying leg raise, filmed face-on with the body across the picture. Counts on the top leg's hip
     * angle from the body line, signed: 180° with the legs stacked, smaller as the leg lifts.
     */
    @Serializable
    data class SideLegRaise(
        val rest: Double = 165.0,
        val start: Double = 160.0,
        val peak: Double = 145.0,
        val minRom: Double = 20.0,
        /** Ready (lying on the side): torso lean within this of horizontal (90°). */
        val lyingMax: Double = 30.0,
        /** The lifted knee bent more than this → "Keep your legs straight". */
        val straightKneeMin: Double = 150.0,
    )
}
