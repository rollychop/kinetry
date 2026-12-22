package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.geom.Vec2
import app.klabs.kinetry.core.pose.Angles
import app.klabs.kinetry.core.pose.JointAngles
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.pose.SideSelector
import app.klabs.kinetry.core.pose.VisibilityGate
import kotlin.math.abs
import kotlin.math.atan2

// Rep coaches added with the missing-workouts pass (docs/missing-workouts.md#camera-candidates).

/** Interior angle at [b] from trusted positions (visibility ≥ 0.25, so a dim far side still counts), or null. */
private fun posAngle(frame: PoseFrame, a: Int, b: Int, c: Int): Double? {
    val pa = frame.position(a) ?: return null
    val pb = frame.position(b) ?: return null
    val pc = frame.position(c) ?: return null
    return Angles.at(pa, pb, pc).takeUnless { it.isNaN() }
}

/** Hip angle shoulder–hip–knee of [side] from trusted positions. */
private fun hipAngle(frame: PoseFrame, side: Side): Double? =
    PoseLandmark.of(side).let { posAngle(frame, it.shoulder, it.hip, it.knee) }

/** The smaller of two values and its side; either may be missing. */
private fun smaller(l: Double?, r: Double?): Pair<Double, Side>? = when {
    l != null && r != null -> if (l <= r) l to Side.LEFT else r to Side.RIGHT
    l != null -> l to Side.LEFT
    r != null -> r to Side.RIGHT
    else -> null
}

/**
 * How far the near hip→shoulder line rises from horizontal, signed: 0 lying flat, +90 upright with the
 * shoulders above the hips, negative with the shoulders below the hips (a glute bridge or a shoulder
 * stand); or null.
 */
private fun trunkLift(frame: PoseFrame, near: Side): Double? {
    for (s in arrayOf(near, near.other)) {
        val i = PoseLandmark.of(s)
        if (!VisibilityGate.allUsable(frame, i.hip, i.shoulder)) continue
        val hip = frame.point(i.hip)
        val sh = frame.point(i.shoulder)
        val deg = Angles.segmentAngleFromHorizontal(hip, sh)
        if (!deg.isNaN()) return if (sh.y > hip.y) -deg else deg
    }
    return null
}

/**
 * How far the legs point up from the floor: the larger of the two hip→ankle lines' angle from horizontal,
 * signed (+ with the ankle above the hip, − below it, as when standing, sitting or in a glute bridge), or
 * null when neither leg is seen.
 */
private fun legLift(frame: PoseFrame): Double? {
    var best: Double? = null
    for (s in Side.entries) {
        val i = PoseLandmark.of(s)
        val hip = frame.position(i.hip) ?: continue
        val ankle = frame.position(i.ankle) ?: continue
        val deg = Angles.segmentAngleFromHorizontal(hip, ankle)
        if (deg.isNaN()) continue
        val signed = if (ankle.y > hip.y) -deg else deg
        if (best == null || signed > best) best = signed
    }
    return best
}

/** Ankle gap ÷ shoulder width, face-on, or NaN. */
private fun stanceWidth(frame: PoseFrame): Double {
    if (!VisibilityGate.allUsable(frame, STANCE)) return Double.NaN
    val shoulders = abs(frame.point(PoseLandmark.LEFT_SHOULDER).x - frame.point(PoseLandmark.RIGHT_SHOULDER).x)
    if (shoulders <= 0.0) return Double.NaN
    return abs(frame.point(PoseLandmark.LEFT_ANKLE).x - frame.point(PoseLandmark.RIGHT_ANKLE).x) / shoulders
}

private val STANCE = intArrayOf(PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE, PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER)

private fun inRep(phase: RepPhase) = phase == RepPhase.MOVING || phase == RepPhase.BOTTOM

/** True when an attempt got to the bottom (a rep, or a no-rep for a reason other than depth). */
private fun reachedBottom(event: RepEvent) =
    event is RepEvent.Rep || (event is RepEvent.NoRep && event.reason != NoRepReason.DEPTH && event.reason != NoRepReason.RANGE)

/**
 * Single-leg Romanian deadlift, side view. Counts on the smaller hip angle (shoulder–hip–knee, from
 * positions so a dim far leg still counts): the standing leg's, since the free leg reaches back in line
 * with the torso (rest ≥ 160°, start < 140°, depth ≤ 120°). Tallied per standing leg: the lower ankle at
 * the bottom of the rep, else the leg with the smaller hip angle.
 *
 * A rep window counts only when the free foot rose at least 15% of leg length above the standing foot and
 * the torso leaned at least 30°: a two-footed bend, a walking stride or a high-knee march is dropped
 * silently. When an ankle is never seen during the rep (the far foot hidden), the lift can't be measured:
 * the window then counts on the hinge alone: the lean, the two hip angles at least 30° apart at the bottom
 * (the free leg reaching back in line with the torso, where a two-footed bend or squat has them equal) and
 * the standing knee, where seen, straighter than 130°. Per rep at the bottom: standing knee bent past 130° → "Push your hips back" (a squat, not a
 * hinge); free leg's hip angle under 150° → "Reach your leg back" (each needs that leg seen clearly).
 * Shallow → "Hinge a bit lower"; not standing up → "Stand all the way up".
 */
class HingeCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "single_leg_rdl", CameraView.SIDE,
    thresholds.hinge.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.DECREASING, it.minRom) },
    thresholds,
    sideSelector = SideSelector(thresholds.timing.sideSwitchMargin, thresholds.timing.sideSwitchHoldMs, SideSelector.LEG),
) {
    override val keyLabel = "HIP"
    private val h = thresholds.hinge
    private var frameSide: Side? = null
    private var maxLift = 0.0
    private var liftSeen = false
    private var maxLean = 0.0
    private var deepest = Double.NaN
    private var deepSide: Side? = null
    private var standingKnee: Double? = null
    private var freeHip: Double? = null

    private var frameSplit: Double? = null
    private var split: Double? = null

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val l = hipAngle(frame, Side.LEFT)
        val r = hipAngle(frame, Side.RIGHT)
        val (v, side) = smaller(l, r) ?: return null
        frameSide = side
        frameSplit = if (l != null && r != null) abs(l - r) else null
        return v
    }

    /** Free foot's rise above the standing foot in leg lengths (+), and the standing (lower) side; NaN if unknown. */
    private fun footLift(frame: PoseFrame, near: Side): Pair<Double, Side?> {
        val la = frame.position(PoseLandmark.LEFT_ANKLE) ?: return Double.NaN to null
        val ra = frame.position(PoseLandmark.RIGHT_ANKLE) ?: return Double.NaN to null
        val leg = legLengthEither(frame, near)
        if (!(leg > 0)) return Double.NaN to null
        return abs(la.y - ra.y) / leg to (if (la.y >= ra.y) Side.LEFT else Side.RIGHT)
    }

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        val (lift, lower) = footLift(frame, angles.side ?: Side.LEFT)
        if (!lift.isNaN()) {
            liftSeen = true
            if (lift > maxLift) maxLift = lift
        }
        angles.torsoLean?.let { if (it > maxLean) maxLean = it }
        if (deepest.isNaN() || feature < deepest) {
            deepest = feature
            split = frameSplit
            val standing = if (!lift.isNaN() && lift >= h.footLift / 2 && lower != null) lower else frameSide
            deepSide = standing
            if (standing != null) {
                val s = PoseLandmark.of(standing)
                val f = PoseLandmark.of(standing.other)
                standingKnee = if (usable(frame, s.hip, s.knee, s.ankle)) Angles.at(frame, s.hip, s.knee, s.ankle).takeUnless { it.isNaN() } else null
                freeHip = if (usable(frame, f.shoulder, f.hip, f.knee)) Angles.at(frame, f.shoulder, f.hip, f.knee).takeUnless { it.isNaN() } else null
            } else {
                standingKnee = null; freeHip = null
            }
        }
    }

    override fun startWindow() {
        maxLift = 0.0; liftSeen = false; maxLean = 0.0; split = null; deepest = Double.NaN; deepSide = null; standingKnee = null; freeHip = null
    }

    override fun windowValid(): Boolean {
        if (maxLean < h.minLean) return false
        if (liftSeen) return maxLift >= h.footLift
        // An ankle unseen all rep: judge the hinge from the hips and the standing knee instead.
        val straightKnee = standingKnee?.let { it >= h.standingKneeMin }
        return split?.let { it >= h.legSplit && straightKnee != false } ?: (straightKnee == true)
    }

    override fun windowSide(): Side? = deepSide

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> = emptyList()

    override fun repCues(event: RepEvent): List<Cue> {
        val out = timingCues(event, CueKey.HINGE_LOWER, CueKey.STAND_TALL).toMutableList()
        if (reachedBottom(event)) {
            standingKnee?.let { if (it < h.standingKneeMin) out += CueKey.HINGE_HIPS.cue }
            freeHip?.let { if (it < h.backLegMin) out += CueKey.BACK_LEG_LONG.cue }
        }
        return out
    }
}

/** The lying core moves [LyingCoreCoach] counts; [id] is the coach id in exercises.json. */
enum class LyingMove(val id: String) {
    CRUNCH("crunch"),
    REVERSE_CRUNCH("reverse_crunch"),
    LEG_RAISE("leg_raise"),
    V_UP("v_up"),
    ;

    /** Counter thresholds for this move. */
    fun config(t: CoachThresholds): RepConfig = t.lyingCore.let {
        when (this) {
            CRUNCH -> timingConfig(t, it.crunchRest, it.crunchStart, it.crunchPeak, RepDirection.INCREASING, it.crunchMinRom)
            REVERSE_CRUNCH -> timingConfig(t, it.reverseRest, it.reverseStart, it.reversePeak, RepDirection.DECREASING, it.reverseMinRom)
            LEG_RAISE -> timingConfig(t, it.legRaiseRest, it.legRaiseStart, it.legRaisePeak, RepDirection.DECREASING, it.legRaiseMinRom)
            V_UP -> timingConfig(t, it.vUpRest, it.vUpStart, it.vUpPeak, RepDirection.DECREASING, it.vUpMinRom)
        }
    }

    companion object {
        fun ofId(id: String): LyingMove? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Lying core moves, side view at floor level:
 * - **Crunch:** counts on the shoulders' lift, the hip→shoulder line from horizontal (flat ≤ 10°, start
 *   > 15°, up ≥ 25°; key label TORSO). Ready when lying with the feet down (hip→ankle line within 30° of
 *   horizontal). Rising past 60° → "Just lift your shoulders"; shallow → "Curl up higher".
 * - **Reverse crunch:** hip angle shoulder–hip–knee, from knees over hips (≥ 80°) to knees at the chest
 *   (≤ 58°). Ready when the torso lies within 40° of horizontal (the pelvis curls up). Shallow →
 *   "Knees closer to chest".
 * - **Lying leg raise:** hip angle with straight legs (≥ 150° near the floor, ≤ 105° pointing up). Ready
 *   when the torso lies within 30° of horizontal. Live: knees bent past 140° → "Keep your legs straight".
 *   Shallow → "Lift your legs higher".
 * - **V-up:** hip angle (≥ 150° flat, ≤ 85° in the V). The lying check is made between reps (the torso
 *   rises in the V, so not during one). Live: "Keep your legs straight". Shallow → "Reach for your shins".
 *
 * The hip angle is the smaller of the two legs' (positions, so a dim far leg still counts). Not coming
 * back down → "Lower all the way". A standing or walking person is never lying, so never counted.
 * The shoulders' lift is signed, so hips above the shoulders (a glute bridge) is never a curl.
 *
 * Leg raise and V-up: a rep window counts only when the legs lift off the floor (a hip→ankle line at
 * least 20° or 25° above horizontal at some point); otherwise it is dropped silently. So a straight-leg
 * sit-up, a glute bridge, or sitting down on a chair after the set never counts.
 */
class LyingCoreCoach(val move: LyingMove, thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    move.id, CameraView.SIDE, move.config(thresholds), thresholds,
) {
    override val keyLabel = if (move == LyingMove.CRUNCH) "TORSO" else "HIP"
    private val c = thresholds.lyingCore
    private var windowMax = Double.NaN
    private var windowLegLift = Double.NaN
    private var lastLyingMs = NEVER

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? = when (move) {
        LyingMove.CRUNCH -> trunkLift(frame, angles.side ?: Side.LEFT)
        else -> smaller(hipAngle(frame, Side.LEFT), hipAngle(frame, Side.RIGHT))?.first
    }

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean {
        val near = angles.side ?: Side.LEFT
        return when (move) {
            LyingMove.CRUNCH -> lineNearHorizontal(frame, near, { it.hip }, { it.ankle }, c.lyingMax) == true
            LyingMove.REVERSE_CRUNCH -> trunkLift(frame, near)?.let { abs(it) <= c.reverseLyingMax } == true
            // The torso rises in the V: checked between reps only (lying seen in the last second, as the torso
            // lifts first), so a set can't run on into sitting or standing.
            LyingMove.V_UP -> {
                val t = frame.timestampMs
                if (trunkLift(frame, near)?.let { abs(it) <= c.lyingMax } == true) lastLyingMs = t
                inRep(counter.phase) || (lastLyingMs != NEVER && t >= lastLyingMs && t - lastLyingMs <= c.vUpLyingGraceMs)
            }
            else -> trunkLift(frame, near)?.let { abs(it) <= c.lyingMax } == true
        }
    }

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        if (windowMax.isNaN() || feature > windowMax) windowMax = feature
        legLift(frame)?.let { if (windowLegLift.isNaN() || it > windowLegLift) windowLegLift = it }
    }

    override fun startWindow() {
        windowMax = Double.NaN; windowLegLift = Double.NaN
    }

    override fun windowValid(): Boolean = when (move) {
        LyingMove.LEG_RAISE -> windowLegLift >= c.legRaiseLegLift
        LyingMove.V_UP -> windowLegLift >= c.vUpLegLift
        else -> true
    }

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        if (move != LyingMove.LEG_RAISE && move != LyingMove.V_UP) return emptyList()
        if (!inRep(phase)) return emptyList()
        val i = PoseLandmark.of(angles.side ?: Side.LEFT)
        if (!usable(frame, i.hip, i.knee, i.ankle)) return emptyList()
        val knee = Angles.at(frame, i.hip, i.knee, i.ankle)
        return if (!knee.isNaN() && knee < c.straightKneeMin) LEGS_STRAIGHT else emptyList()
    }

    override fun repCues(event: RepEvent): List<Cue> = when (move) {
        LyingMove.CRUNCH -> timingCues(event, CueKey.CURL_HIGHER, CueKey.LOWER_FULLY).let {
            if (event !is RepEvent.Abandoned && !windowMax.isNaN() && windowMax > c.crunchSitUpAbove) it + CueKey.SHOULDERS_ONLY.cue else it
        }
        LyingMove.REVERSE_CRUNCH -> timingCues(event, CueKey.KNEES_TO_CHEST, CueKey.LOWER_FULLY)
        LyingMove.LEG_RAISE -> timingCues(event, CueKey.LEGS_HIGHER, CueKey.LOWER_FULLY)
        LyingMove.V_UP -> timingCues(event, CueKey.REACH_SHINS, CueKey.LOWER_FULLY)
    }

    override fun reset() {
        super.reset()
        lastLyingMs = NEVER
    }

    private companion object {
        val LEGS_STRAIGHT = listOf(CueKey.LEGS_STRAIGHT.cue)
        const val NEVER = Long.MIN_VALUE
    }
}

/**
 * Donkey kick, side view on hands and knees. Counts on the kicking leg's hip extension: 360° minus the
 * signed shoulder–hip–knee angle (sign from the floor, so it works facing either way), about 90° with the
 * thigh under the hip, 180° in line with the back (rest ≤ 110°, start > 125°, up ≥ 155°). The kicking
 * leg is the one with the larger extension; reps are tallied per kicking leg.
 * Ready on all fours: the near shoulder–hip line within 35° of horizontal and the other thigh under its
 * hip. Live: past 195° → "Don't arch your back" (safety). Shallow → "Kick a bit higher"; not lowering the
 * knee back under the hip → "Lower all the way".
 */
class DonkeyKickCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "donkey_kick", CameraView.SIDE,
    thresholds.kick.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.INCREASING, it.minRom) },
    thresholds,
) {
    override val keyLabel = "HIP"
    private val k = thresholds.kick
    private var frameKick: Side? = null
    private var frameSupport: Double? = null
    private var frameValue = Double.NaN
    private var peak = Double.NaN
    private var kickSide: Side? = null

    private fun extension(frame: PoseFrame, side: Side): Double? {
        val i = PoseLandmark.of(side)
        val s = frame.position(i.shoulder) ?: return null
        val h = frame.position(i.hip) ?: return null
        val kn = frame.position(i.knee) ?: return null
        val signed = Angles.bodyLine(s, h, kn).signed
        return if (signed.isNaN()) null else 360.0 - signed
    }

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val l = extension(frame, Side.LEFT)
        val r = extension(frame, Side.RIGHT)
        val v = when {
            l != null && r != null -> {
                frameKick = if (l >= r) Side.LEFT else Side.RIGHT
                frameSupport = minOf(l, r)
                maxOf(l, r)
            }
            else -> {
                frameKick = if (l != null) Side.LEFT else if (r != null) Side.RIGHT else null
                frameSupport = null
                l ?: r
            }
        }
        frameValue = v ?: Double.NaN
        return v
    }

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean {
        val flat = lineNearHorizontal(frame, angles.side ?: Side.LEFT, { it.shoulder }, { it.hip }, k.horizontalMax) == true
        return flat && (frameSupport?.let { it <= k.supportMax } ?: true)
    }

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        if (peak.isNaN() || feature > peak) {
            peak = feature
            kickSide = frameKick
        }
    }

    override fun startWindow() {
        peak = Double.NaN; kickSide = null
    }

    override fun windowSide(): Side? = kickSide

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> =
        if (!frameValue.isNaN() && frameValue > k.archAbove) DONT_ARCH else emptyList()

    override fun repCues(event: RepEvent) = timingCues(event, CueKey.KICK_HIGHER, CueKey.LOWER_FULLY)

    private companion object {
        val DONT_ARCH = listOf(CueKey.DONT_ARCH.cue)
    }
}

/**
 * Dumbbell front raise, side view. Counts on the hip–shoulder–wrist angle of the near arm (the far arm if
 * the near one is hidden): down ≤ 25°, start > 45°, up ≥ 80° (shoulder height is 90°). Ready when standing
 * (torso lean ≤ 30°). Live, during a rep: torso lean > 15° → "Don't lean back". Per rep: raised past 115°
 * → "Stop at shoulder height"; shallow → "Raise to shoulder height"; not lowered → "Lower all the way".
 * A walking arm swing stays under the start angle.
 */
class FrontRaiseCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "front_raise", CameraView.SIDE,
    thresholds.frontRaise.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.INCREASING, it.minRom) },
    thresholds,
) {
    override val keyLabel = "SHOULDER"
    override val requiredLandmarks: IntArray get() = ExerciseCoach.ARMS
    private val f = thresholds.frontRaise
    private var windowMax = Double.NaN

    private fun arm(frame: PoseFrame, s: Side): Double? {
        val i = PoseLandmark.of(s)
        if (!VisibilityGate.allUsable(frame, i.hip, i.shoulder, i.wrist)) return null
        return Angles.at(frame, i.hip, i.shoulder, i.wrist).takeUnless { it.isNaN() }
    }

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val near = angles.side ?: Side.LEFT
        return arm(frame, near) ?: arm(frame, near.other)
    }

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean = angles.torsoLean?.let { it <= f.uprightMax } ?: true

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        if (windowMax.isNaN() || feature > windowMax) windowMax = feature
    }

    override fun startWindow() {
        windowMax = Double.NaN
    }

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        if (!inRep(phase)) return emptyList()
        return if (angles.torsoLean?.let { it > f.leanMax } == true) NO_LEAN else emptyList()
    }

    override fun repCues(event: RepEvent): List<Cue> {
        val out = timingCues(event, CueKey.RAISE_HIGHER, CueKey.LOWER_FULLY)
        return if (event is RepEvent.Rep && !windowMax.isNaN() && windowMax > f.overAbove) out + CueKey.STOP_AT_SHOULDER.cue else out
    }

    private companion object {
        val NO_LEAN = listOf(CueKey.NO_LEAN_BACK.cue)
    }
}

/**
 * Sumo squat, front view. Counts on the mean of the two knee angles seen face-on: in a sumo squat the knees
 * travel out over the toes, so the bend shows (rest ≥ 155°, start < 140°, depth ≤ 115°, looser than the
 * side-view squat because a face-on angle is foreshortened). Ready, before the set only: standing (torso
 * lean ≤ 30°) in a wide stance (ankles at least 1.3 shoulder widths apart). Live, during a rep: knees
 * closer together than 85% of the ankle gap → "Push your knees out". Shallow → "Go a bit lower"; not
 * standing up → "Stand all the way up". No "Chest up": face-on, a forward lean of the chest doesn't show.
 * Walking toward the camera bends the knees out of the picture's plane, so it never reaches the start angle.
 */
class SumoSquatCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "sumo_squat", CameraView.FRONT,
    thresholds.sumo.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.DECREASING, it.minRom) },
    thresholds,
    gateOnlyAtSetup = true,
) {
    override val keyLabel = "KNEE"
    private val s = thresholds.sumo

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val l = angles.left.knee
        val r = angles.right.knee
        return if (l != null && r != null) (l + r) / 2 else l ?: r
    }

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean {
        if (angles.torsoLean?.let { it > s.uprightMax } == true) return false
        val w = stanceWidth(frame)
        return !w.isNaN() && w >= s.wideStance
    }

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        if (!inRep(phase)) return emptyList()
        val out = ArrayList<Cue>(2)
        val bent = feature(angles, frame)?.let { it < s.start } == true
        if (bent && VisibilityGate.allUsable(frame, KNEES_ANKLES, VisibilityGate.MIN_VISIBILITY_FOR_CUES)) {
            val knees = abs(frame.point(PoseLandmark.LEFT_KNEE).x - frame.point(PoseLandmark.RIGHT_KNEE).x)
            val ankles = abs(frame.point(PoseLandmark.LEFT_ANKLE).x - frame.point(PoseLandmark.RIGHT_ANKLE).x)
            if (ankles > 0 && knees < s.kneesInMin * ankles) out += CueKey.KNEES_OUT.cue
        }
        return out
    }

    override fun repCues(event: RepEvent) = timingCues(event, CueKey.GO_LOWER, CueKey.STAND_TALL)

    private companion object {
        val KNEES_ANKLES = intArrayOf(PoseLandmark.LEFT_KNEE, PoseLandmark.RIGHT_KNEE, PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE)
    }
}

/**
 * Side (lateral) lunge, front view. Counts on the more bent knee seen face-on (rest ≥ 155°, start < 140°,
 * depth ≤ 110°) and tallies reps per bent leg. Ready, before the set only: standing (torso lean ≤ 30°).
 * A rep window counts only when, at its bottom, the ankles are at least 1.4 shoulder widths apart (a step
 * out) and the other knee is straighter than 120° (else it was a squat); others are dropped silently.
 * Per rep at the bottom: other knee bent past 150° → "Keep other leg straight". Shallow → "Go a bit
 * lower"; not standing up → "Stand all the way up". No "Chest up": face-on, a forward lean doesn't show.
 */
class SideLungeCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "side_lunge", CameraView.FRONT,
    thresholds.sideLunge.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.DECREASING, it.minRom) },
    thresholds,
    gateOnlyAtSetup = true,
) {
    override val keyLabel = "KNEE"
    private val s = thresholds.sideLunge
    private var frameSide: Side? = null
    private var frameOther: Double? = null
    private var deepest = Double.NaN
    private var deepSide: Side? = null
    private var otherKnee: Double? = null
    private var step = Double.NaN

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val l = angles.left.knee
        val r = angles.right.knee
        val (v, side) = smaller(l, r) ?: return null
        frameSide = side
        frameOther = if (side == Side.LEFT) r else l
        return v
    }

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean = angles.torsoLean?.let { it <= s.uprightMax } ?: true

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        if (deepest.isNaN() || feature < deepest) {
            deepest = feature
            deepSide = frameSide
            otherKnee = frameOther
            step = stanceWidth(frame)
        }
    }

    override fun startWindow() {
        deepest = Double.NaN; deepSide = null; otherKnee = null; step = Double.NaN
    }

    override fun windowValid(): Boolean =
        (step.isNaN() || step >= s.minStep) && (otherKnee?.let { it >= s.squatKnee } ?: true)

    override fun windowSide(): Side? = deepSide

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> = emptyList()

    override fun repCues(event: RepEvent): List<Cue> {
        val out = timingCues(event, CueKey.GO_LOWER, CueKey.STAND_TALL)
        return if (reachedBottom(event) && otherKnee?.let { it < s.straightMin } == true) out + CueKey.OTHER_LEG_STRAIGHT.cue else out
    }
}

/**
 * Side-lying leg raise, filmed face-on with the body lying across the picture. Counts on the top leg's
 * hip angle measured from the body line, signed: 180° with the legs stacked along the torso, smaller as
 * the leg lifts toward the ceiling, over 180° if it drops below the line (rest ≥ 165°, start < 160°,
 * up ≤ 145°, at least 20° of travel). Signed, so landmark noise around a straight line averages out
 * instead of always reading as a small lift; the body line is the shoulder midpoint → hip midpoint. The
 * lifted leg is the one lifted more; reps are tallied per lifted leg. Ready when lying on the side (torso
 * within 30° of horizontal), checked on every frame. Live: the lifted knee bent past 150° → "Keep your
 * legs straight". Shallow → "Lift your leg higher"; not lowered → "Lower all the way". Standing or
 * walking is never lying, so never counted.
 */
class SideLegRaiseCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "side_leg_raise", CameraView.FRONT,
    thresholds.sideLegRaise.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.DECREASING, it.minRom) },
    thresholds,
) {
    override val keyLabel = "HIP"
    private val s = thresholds.sideLegRaise
    private var frameSide: Side? = null
    private var deepest = Double.NaN
    private var topSide: Side? = null

    /** The body line, shoulder midpoint → hip midpoint (either side alone if one is unseen), or null. */
    private fun bodyAxis(frame: PoseFrame): Vec2? {
        val sh = midOrEither(frame, PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER) ?: return null
        val hp = midOrEither(frame, PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP) ?: return null
        val d = hp - sh
        return if (d.length > 0.0) d else null
    }

    /** How far [side]'s thigh is lifted from the body line toward the top of the picture, in degrees (signed). */
    private fun lift(frame: PoseFrame, side: Side, axis: Vec2): Double? {
        val i = PoseLandmark.of(side)
        val hip = frame.position(i.hip) ?: return null
        val knee = frame.position(i.knee) ?: return null
        val t = knee - hip
        if (t.length == 0.0) return null
        val deg = Math.toDegrees(atan2(axis cross t, axis dot t))
        // Positive when the thigh turns from the body line toward image −y (up, away from the floor).
        return if (axis.x < 0) deg else -deg
    }

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val axis = bodyAxis(frame) ?: return null
        val l = lift(frame, Side.LEFT, axis)
        val r = lift(frame, Side.RIGHT, axis)
        val (v, side) = when {
            l != null && r != null -> if (l >= r) l to Side.LEFT else r to Side.RIGHT
            l != null -> l to Side.LEFT
            r != null -> r to Side.RIGHT
            else -> return null
        }
        frameSide = side
        return 180.0 - v
    }

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean =
        angles.torsoLean?.let { abs(it - 90.0) <= s.lyingMax } == true

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        if (deepest.isNaN() || feature < deepest) {
            deepest = feature
            topSide = frameSide
        }
    }

    override fun startWindow() {
        deepest = Double.NaN; topSide = null
    }

    override fun windowSide(): Side? = topSide

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        if (!inRep(phase)) return emptyList()
        val side = frameSide ?: return emptyList()
        val i = PoseLandmark.of(side)
        if (!usable(frame, i.hip, i.knee, i.ankle)) return emptyList()
        val knee = Angles.at(frame, i.hip, i.knee, i.ankle)
        return if (!knee.isNaN() && knee < s.straightKneeMin) LEGS_STRAIGHT else emptyList()
    }

    override fun repCues(event: RepEvent) = timingCues(event, CueKey.LEG_HIGHER, CueKey.LOWER_FULLY)

    private companion object {
        val LEGS_STRAIGHT = listOf(CueKey.LEGS_STRAIGHT.cue)
    }
}

/** Midpoint of two trusted positions, or the one that is trusted, or null. */
private fun midOrEither(frame: PoseFrame, a: Int, b: Int): Vec2? {
    val pa = frame.position(a)
    val pb = frame.position(b)
    return when {
        pa != null && pb != null -> Vec2.mid(pa, pb)
        else -> pa ?: pb
    }
}
