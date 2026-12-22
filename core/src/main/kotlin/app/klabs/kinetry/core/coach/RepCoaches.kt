package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.Angles
import app.klabs.kinetry.core.pose.JointAngles
import app.klabs.kinetry.core.pose.OneEuroFilter
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.pose.SideAngles
import app.klabs.kinetry.core.pose.SideSelector
import app.klabs.kinetry.core.pose.VisibilityGate
import kotlin.math.abs

internal fun timingConfig(
    t: CoachThresholds, rest: Double, start: Double, peak: Double, dir: RepDirection, minRom: Double,
    armFrames: Int = t.timing.armFrames, peakFrames: Int = t.timing.peakFrames, returnFrames: Int = t.timing.returnFrames,
) = RepConfig(
    rest = rest, start = start, peak = peak, direction = dir, minRom = minRom,
    minRepMs = t.timing.minRepMs, maxRepMs = t.timing.maxRepMs, gapMs = t.timing.gapMs, notReadyMs = t.timing.notReadyMs,
    armFrames = armFrames, peakFrames = peakFrames, returnFrames = returnFrames,
)

/** The chosen side's value, or the other side's if the chosen one isn't visible. */
internal inline fun nearFirst(a: JointAngles, pick: (SideAngles) -> Double?): Double? {
    val s = a.side ?: return pick(a.left) ?: pick(a.right)
    return pick(a.of(s)) ?: pick(a.of(s.other))
}

internal fun usable(frame: PoseFrame, a: Int, b: Int) = VisibilityGate.allUsable(frame, a, b, VisibilityGate.MIN_VISIBILITY_FOR_CUES)
internal fun usable(frame: PoseFrame, a: Int, b: Int, c: Int) = VisibilityGate.allUsable(frame, a, b, c, VisibilityGate.MIN_VISIBILITY_FOR_CUES)

/** Hip–knee plus knee–ankle length of [side] from trusted positions, or NaN. */
internal fun legLength(frame: PoseFrame, side: Side): Double {
    val i = PoseLandmark.of(side)
    val h = frame.position(i.hip) ?: return Double.NaN
    val k = frame.position(i.knee) ?: return Double.NaN
    val a = frame.position(i.ankle) ?: return Double.NaN
    return (h - k).length + (k - a).length
}

/** Leg length from the preferred side, else the other. */
internal fun legLengthEither(frame: PoseFrame, prefer: Side): Double {
    val a = legLength(frame, prefer)
    return if (a > 0) a else legLength(frame, prefer.other)
}

/** The line [a]→[b] is within [maxDeg] of horizontal (both landmarks usable on [side] or the other side). */
internal fun lineNearHorizontal(frame: PoseFrame, side: Side, a: (PoseLandmark.SideIndex) -> Int, b: (PoseLandmark.SideIndex) -> Int, maxDeg: Double): Boolean? {
    for (s in arrayOf(side, side.other)) {
        val i = PoseLandmark.of(s)
        if (!VisibilityGate.allUsable(frame, a(i), b(i))) continue
        val deg = Angles.segmentAngleFromHorizontal(frame.point(a(i)), frame.point(b(i)))
        if (!deg.isNaN()) return deg <= maxDeg
    }
    return null
}

/**
 * Which way a side-view user faces along image x: +1 or −1, or 0 if unknown. Uses the near foot
 * (heel → toe), then the nose relative to the hips.
 */
internal fun facing(frame: PoseFrame, near: Side): Int {
    for (s in arrayOf(near, near.other)) {
        val i = PoseLandmark.of(s)
        val heel = frame.position(i.heel) ?: continue
        val toe = frame.position(i.footIndex) ?: continue
        val dx = toe.x - heel.x
        if (abs(dx) > 1e-6) return if (dx > 0) 1 else -1
    }
    val nose = frame.position(PoseLandmark.NOSE) ?: return 0
    val lh = frame.position(PoseLandmark.LEFT_HIP)
    val rh = frame.position(PoseLandmark.RIGHT_HIP)
    val hipX = when {
        lh != null && rh != null -> (lh.x + rh.x) / 2
        else -> (lh ?: rh)?.x ?: return 0
    }
    val dx = nose.x - hipX
    return if (abs(dx) < 1e-6) 0 else if (dx > 0) 1 else -1
}

/**
 * Bodyweight squat, side view. Counts on the near knee angle (rest ≥ 160°, start < 140°, depth ≤ 100°).
 * Ready when both feet are planted (ankle heights within 10% of leg length), checked only before
 * the set. A rep window with a lifted foot counts only if it reaches depth and the hip drops
 * (≥ 20% of leg length) or both knees bend (3 frames in a row), and the hip comes back within 10% of
 * leg length of its standing height, so walking strides, high-knee marching and stepping down
 * from a box never count. Live: chest lean > 45° ("Chest up"), heel rising > 3% of the standing leg
 * length above its standing baseline ("Keep heels down").
 * Per rep: shallow → "Go a bit lower", not standing up → "Stand all the way up", too fast → "Slow it down".
 */
class SquatCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "squat", CameraView.SIDE,
    thresholds.squat.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.DECREASING, it.minRom) },
    thresholds,
    gateOnlyAtSetup = true,
    sideSelector = SideSelector(thresholds.timing.sideSwitchMargin, thresholds.timing.sideSwitchHoldMs, SideSelector.LEG),
) {
    override val keyLabel = "KNEE"
    private val s = thresholds.squat

    /** Standing heel height and leg length, per side (index = Side.ordinal). */
    private val heelBaseline = doubleArrayOf(Double.NaN, Double.NaN)
    private val legAtBaseline = doubleArrayOf(Double.NaN, Double.NaN)
    private var unplantedInWindow = false
    private var windowMin = Double.NaN
    /** Standing near-hip height and leg length, per side, for the hip-drop check. */
    private val hipBaseline = doubleArrayOf(Double.NaN, Double.NaN)
    private val legAtHipBaseline = doubleArrayOf(Double.NaN, Double.NaN)
    private var maxHipDrop = 0.0
    private var bothKneesBent = false
    private var bentStreak = 0
    /** Near hip drop on the current frame while in a rep (NaN outside one or when unknown). */
    private var currentHipDrop = Double.NaN

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val knee = nearFirst(angles) { it.knee } ?: return null
        val inRep = counter.phase == RepPhase.MOVING || counter.phase == RepPhase.BOTTOM
        // Only on the way back up (knee straight again), for the end-of-rep hip-return check.
        currentHipDrop = if (inRep && knee >= s.rest) hipDrop(angles, frame) else Double.NaN
        if (!inRep && knee >= s.rest) recordStanding(angles, frame)
        return knee
    }

    /** Near hip drop below its standing height, in standing leg lengths (+ = lower), or NaN. */
    private fun hipDrop(angles: JointAngles, frame: PoseFrame): Double {
        val near = angles.side ?: Side.LEFT
        for (side in arrayOf(near, near.other)) {
            val k = side.ordinal
            if (hipBaseline[k].isNaN()) continue
            val hip = frame.position(PoseLandmark.of(side).hip) ?: continue
            return (hip.y - hipBaseline[k]) / legAtHipBaseline[k]
        }
        return Double.NaN
    }

    /** Updates the standing hip height of the near side (knee straight, outside a rep). */
    private fun recordStanding(angles: JointAngles, frame: PoseFrame) {
        val side = angles.side ?: Side.LEFT
        val hip = frame.position(PoseLandmark.of(side).hip) ?: return
        val leg = legLength(frame, side)
        if (!(leg > 0)) return
        val k = side.ordinal
        hipBaseline[k] = if (hipBaseline[k].isNaN()) hip.y else hipBaseline[k] * 0.8 + hip.y * 0.2
        legAtHipBaseline[k] = if (legAtHipBaseline[k].isNaN()) leg else legAtHipBaseline[k] * 0.8 + leg * 0.2
    }

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        // Smoothed knee, the same value the counter uses, so a noisy raw dip can't make a stride "deep".
        if (windowMin.isNaN() || feature < windowMin) windowMin = feature
        if (!ready(angles, frame)) unplantedInWindow = true
        val l = angles.left.knee
        val r = angles.right.knee
        // A single noisy far-knee frame must not pass for squat evidence: need a run of frames.
        bentStreak = if (l != null && r != null && l < s.start && r < s.start) bentStreak + 1 else 0
        if (bentStreak >= s.bothKneesBentFrames) bothKneesBent = true
        val drop = hipDrop(angles, frame)
        if (!drop.isNaN() && drop > maxHipDrop) maxHipDrop = drop
    }

    override fun startWindow() {
        unplantedInWindow = false
        windowMin = Double.NaN
        maxHipDrop = 0.0
        bothKneesBent = false
        bentStreak = 0
    }

    /**
     * Rejects windows with a lifted foot (walking stride, high-knee march, step-up) unless they
     * reach squat depth and show squat evidence: the hip drops, or both knees bend; and the hip
     * comes back up to near its standing height when the rep ends.
     */
    override fun windowValid(): Boolean = !unplantedInWindow ||
        (!windowMin.isNaN() && windowMin <= s.peak && (maxHipDrop >= s.hipDropMin || bothKneesBent) &&
            // Stepping down from a box ends with the hip lower than it started: not a squat.
            (currentHipDrop.isNaN() || currentHipDrop <= s.hipReturnMax))

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean {
        val la = frame.position(PoseLandmark.LEFT_ANKLE) ?: return true
        val ra = frame.position(PoseLandmark.RIGHT_ANKLE) ?: return true
        val leg = legLengthEither(frame, angles.side ?: Side.LEFT)
        if (!(leg > 0)) return true
        return abs(la.y - ra.y) <= s.plantedMax * leg
    }

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        val side = angles.side ?: Side.LEFT
        val i = PoseLandmark.of(side)
        val k = side.ordinal
        val heelOk = usable(frame, i.heel, i.hip, i.ankle)
        if (phase == RepPhase.TOP && heelOk) {
            val y = frame.point(i.heel).y
            val leg = (frame.point(i.hip) - frame.point(i.ankle)).length
            heelBaseline[k] = if (heelBaseline[k].isNaN()) y else heelBaseline[k] * 0.8 + y * 0.2
            legAtBaseline[k] = if (legAtBaseline[k].isNaN()) leg else legAtBaseline[k] * 0.8 + leg * 0.2
        }
        if (phase != RepPhase.MOVING && phase != RepPhase.BOTTOM) return emptyList()
        val chest = angles.torsoLean?.let { it > s.torsoLeanMax } == true
        val heel = heelOk && !heelBaseline[k].isNaN() &&
            heelBaseline[k] - frame.point(i.heel).y > s.heelRise * legAtBaseline[k]
        return when {
            chest && heel -> listOf(CueKey.CHEST_UP.cue, CueKey.HEELS_DOWN.cue)
            chest -> CHEST_UP
            heel -> HEELS_DOWN
            else -> emptyList()
        }
    }

    override fun repCues(event: RepEvent) = timingCues(event, CueKey.GO_LOWER, CueKey.STAND_TALL)

    override fun reset() {
        super.reset(); heelBaseline.fill(Double.NaN); legAtBaseline.fill(Double.NaN)
        hipBaseline.fill(Double.NaN); legAtHipBaseline.fill(Double.NaN)
    }

    private companion object {
        val CHEST_UP = listOf(CueKey.CHEST_UP.cue)
        val HEELS_DOWN = listOf(CueKey.HEELS_DOWN.cue)
    }
}

/**
 * Push-up, side view at floor level. Counts on the near elbow (rest ≥ 155°, start < 135°, depth ≤ 95°).
 * Ready when the shoulder–ankle (or –knee for [kneeMode]) line is within 40° of horizontal, so
 * bending the arms while standing or kneeling up never counts or cues.
 * Live: body line (shoulder–hip–ankle, or –knee) sagging below 160° → "Lift your hips in
 * line" (safety); piking above 200° (signed) → "Lower your hips in line".
 * Per rep: shallow → "Chest closer to the floor", no lockout → "Straighten your arms".
 * Elbow flare is not checked: a side view can't see it (research-pose.md §5.4).
 */
class PushUpCoach(
    private val kneeMode: Boolean = false,
    thresholds: CoachThresholds = CoachThresholds(),
) : RepCoach(
    "push_up", CameraView.SIDE,
    thresholds.pushUp.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.DECREASING, it.minRom) },
    thresholds,
) {
    override val keyLabel = "ELBOW"
    override val requiredLandmarks: IntArray get() = ExerciseCoach.ARMS
    private val p = thresholds.pushUp

    override fun feature(angles: JointAngles, frame: PoseFrame) = nearFirst(angles) { it.elbow }

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean =
        lineNearHorizontal(frame, angles.side ?: Side.LEFT, { it.shoulder }, { if (kneeMode) it.knee else it.ankle }, p.horizontalMax) == true

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        val line = bodyLine(frame, angles.side ?: Side.LEFT) ?: return emptyList()
        return when {
            line < p.sagBelow -> SAG
            line > p.pikeAbove -> PIKE
            else -> emptyList()
        }
    }

    private fun bodyLine(frame: PoseFrame, side: Side): Double? {
        val i = PoseLandmark.of(side)
        val end = if (kneeMode) i.knee else i.ankle
        if (!usable(frame, i.shoulder, i.hip, end)) return null
        return Angles.bodyLine(frame.point(i.shoulder), frame.point(i.hip), frame.point(end)).signed.takeUnless { it.isNaN() }
    }

    override fun repCues(event: RepEvent) = timingCues(event, CueKey.CHEST_LOWER, CueKey.STRAIGHTEN_ARMS)

    private companion object {
        val SAG = listOf(CueKey.HIPS_SAG.cue)
        val PIKE = listOf(CueKey.HIPS_HIGH.cue)
    }
}

/**
 * Forward or reverse lunge and split squat, side view; with `jump`, the jump lunge (rest 150°, since the
 * knees only straighten that far in the air, and 1-frame dwell).
 *
 * The count runs on the more bent of the two knees (rest ≥ 160°, start < 140°, depth ≤ 105°),
 * smoothed. Joint *positions* are trusted down to visibility 0.25, because the far leg in a side
 * view is often reported at 0.15–0.5 even though MediaPipe still places it fairly well; each knee
 * angle is held through dropouts up to the gap limit, so a flickering far leg doesn't make the
 * counted angle jump between legs. With the far leg fully hidden the near knee counts alone.
 *
 * Reps are tallied per front (working) leg. The front leg of a rep is voted on over its deeper
 * frames: by ankle order along the facing direction when both ankles are placed, else by the near
 * thigh pointing forward (front leg) or down/back (back leg). With no vote the leg of the set's
 * previous rep is used, since a split squat set keeps one leg in front.
 *
 * A rep window is not a lunge (and is dropped silently) when the ankles were placed but on average
 * less than [CoachThresholds.Lunge.minSplit] leg lengths apart in the deep part of the rep, or, when the
 * far ankle was never placed there, when the hip didn't drop at least
 * [CoachThresholds.Lunge.hipDropMin] of the standing leg length below its standing height. So
 * walking strides and high-knee marching never count.
 * The start gate is checked only before the set ([RepCoach] `gateOnlyAtSetup`).
 * Live: torso lean > 25° → "Stay tall" (only once the feet are split). Per rep, at the bottom: back
 * knee > 130° → "Drop your back knee"; front shin > 35° from vertical → "Take a longer step". Each
 * of these needs that leg seen clearly (visibility ≥ 0.6); an occluded leg's cue is skipped.
 */
class LungeCoach(
    thresholds: CoachThresholds = CoachThresholds(),
    /** Jump lunge: rest at [CoachThresholds.Lunge.jumpRest] (no standing up between reps) and 1-frame dwell. */
    jump: Boolean = false,
) : RepCoach(
    "lunge", CameraView.SIDE,
    thresholds.lunge.let {
        if (jump) timingConfig(thresholds, it.jumpRest, it.start, it.peak, RepDirection.DECREASING, it.minRom, armFrames = 1, peakFrames = 1, returnFrames = 1)
        else timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.DECREASING, it.minRom)
    },
    thresholds,
    gateOnlyAtSetup = true,
    sideSelector = SideSelector(thresholds.timing.sideSwitchMargin, thresholds.timing.sideSwitchHoldMs, SideSelector.LEG),
) {
    override val keyLabel = "KNEE"
    private val l = thresholds.lunge
    private val restAngle = if (jump) l.jumpRest else l.rest
    private val holdMs = thresholds.timing.gapMs

    // Last trusted knee angle per side (index = Side.ordinal), held through short dropouts.
    private val heldKnee = doubleArrayOf(Double.NaN, Double.NaN)
    private val heldKneeMs = longArrayOf(NONE, NONE)

    // This frame, from feature(), for observe().
    private var frameSplit = Double.NaN
    private var frameThigh = Double.NaN
    private var frameHipDrop = Double.NaN
    private var currentSplit = 0.0

    // Standing near-hip height and leg length per side, for the hip-drop check.
    private val hipBaseline = doubleArrayOf(Double.NaN, Double.NaN)
    private val legAtHipBaseline = doubleArrayOf(Double.NaN, Double.NaN)

    // Facts about the current rep window.
    private var deepest = Double.NaN
    private var deepSplitSum = 0.0
    private var deepSplitFrames = 0
    private var maxHipDrop = Double.NaN
    private val frontVotes = IntArray(2)
    private var backKnee: Double? = null
    private var shin: Double? = null
    private var bottomFront: Side? = null

    /** The front leg of the set's last tallied rep (split squats keep one leg in front). */
    private var lastFront: Side? = null

    private fun kneeAngle(frame: PoseFrame, side: Side): Double? {
        val i = PoseLandmark.of(side)
        val h = frame.position(i.hip) ?: return null
        val k = frame.position(i.knee) ?: return null
        val a = frame.position(i.ankle) ?: return null
        return Angles.at(h, k, a).takeUnless { it.isNaN() }
    }

    /** [kneeAngle], or the last one seen within the gap limit. */
    private fun heldKneeAngle(frame: PoseFrame, side: Side): Double? {
        val k = side.ordinal
        val t = frame.timestampMs
        val v = kneeAngle(frame, side)
        if (v != null) {
            heldKnee[k] = v; heldKneeMs[k] = t
            return v
        }
        val last = heldKneeMs[k]
        return if (last != NONE && t >= last && t - last <= holdMs && !heldKnee[k].isNaN()) heldKnee[k] else null
    }

    /** Ankle split along the facing direction in leg lengths (+ = left ankle in front), or NaN. */
    private fun split(frame: PoseFrame, dir: Int, leg: Double): Double {
        val la = frame.position(PoseLandmark.LEFT_ANKLE) ?: return Double.NaN
        val ra = frame.position(PoseLandmark.RIGHT_ANKLE) ?: return Double.NaN
        if (dir == 0 || !(leg > 0)) return Double.NaN
        return (la.x - ra.x) * dir / leg
    }

    /** How far [side]'s knee is ahead of its hip along the facing direction, in leg lengths, or NaN. */
    private fun thighForward(frame: PoseFrame, side: Side, dir: Int, leg: Double): Double {
        val i = PoseLandmark.of(side)
        val h = frame.position(i.hip) ?: return Double.NaN
        val k = frame.position(i.knee) ?: return Double.NaN
        if (dir == 0 || !(leg > 0)) return Double.NaN
        return (k.x - h.x) * dir / leg
    }

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val near = angles.side ?: Side.LEFT
        val dir = facing(frame, near)
        val leg = legLengthEither(frame, near)
        val sp = split(frame, dir, leg)
        frameSplit = sp
        currentSplit = if (sp.isNaN()) 0.0 else abs(sp)
        frameThigh = thighForward(frame, near, dir, leg)
        val lk = heldKneeAngle(frame, Side.LEFT)
        val rk = heldKneeAngle(frame, Side.RIGHT)
        val v = when {
            lk != null && rk != null -> minOf(lk, rk)
            else -> lk ?: rk
        } ?: return null
        frameHipDrop = hipDrop(frame, near)
        if (counter.phase != RepPhase.MOVING && counter.phase != RepPhase.BOTTOM && v >= restAngle) recordStanding(frame, near)
        return v
    }

    private fun recordStanding(frame: PoseFrame, side: Side) {
        val hip = frame.position(PoseLandmark.of(side).hip) ?: return
        val leg = legLength(frame, side)
        if (!(leg > 0)) return
        val k = side.ordinal
        hipBaseline[k] = if (hipBaseline[k].isNaN()) hip.y else hipBaseline[k] * 0.8 + hip.y * 0.2
        legAtHipBaseline[k] = if (legAtHipBaseline[k].isNaN()) leg else legAtHipBaseline[k] * 0.8 + leg * 0.2
    }

    /** Near hip drop below its standing height, in standing leg lengths (+ = lower), or NaN. */
    private fun hipDrop(frame: PoseFrame, near: Side): Double {
        for (side in arrayOf(near, near.other)) {
            val k = side.ordinal
            if (hipBaseline[k].isNaN()) continue
            val hip = frame.position(PoseLandmark.of(side).hip) ?: continue
            return (hip.y - hipBaseline[k]) / legAtHipBaseline[k]
        }
        return Double.NaN
    }

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        if (!frameHipDrop.isNaN()) maxHipDrop = if (maxHipDrop.isNaN()) frameHipDrop else maxOf(maxHipDrop, frameHipDrop)
        // The deeper part of the rep: half way from the start threshold to depth, or below.
        val deep = feature <= (l.start + l.peak) / 2
        val near = angles.side ?: Side.LEFT
        if (deep) {
            if (!frameSplit.isNaN()) {
                deepSplitSum += abs(frameSplit); deepSplitFrames++
                if (abs(frameSplit) >= l.splitForSide) frontVotes[(if (frameSplit > 0) Side.LEFT else Side.RIGHT).ordinal] += 2
            }
            if (!frameThigh.isNaN()) {
                if (frameThigh >= l.thighForwardFront) frontVotes[near.ordinal]++
                else if (frameThigh <= l.thighForwardBack) frontVotes[near.other.ordinal]++
            }
        }
        if (deepest.isNaN() || feature < deepest) {
            deepest = feature
            val f = when {
                abs(frameSplit) >= l.splitForSide -> if (frameSplit > 0) Side.LEFT else Side.RIGHT
                frameThigh >= l.thighForwardFront -> near
                frameThigh <= l.thighForwardBack -> near.other
                else -> null
            }
            bottomFront = f
            if (f != null) {
                val fi = PoseLandmark.of(f)
                val bi = PoseLandmark.of(f.other)
                backKnee = if (usable(frame, bi.hip, bi.knee, bi.ankle)) Angles.at(frame, bi.hip, bi.knee, bi.ankle).takeUnless { it.isNaN() } else null
                shin = if (usable(frame, fi.knee, fi.ankle)) Angles.segmentAngleFromVertical(frame.point(fi.knee), frame.point(fi.ankle)).takeUnless { it.isNaN() } else null
            } else {
                backKnee = null; shin = null
            }
        }
    }

    override fun windowValid(): Boolean {
        // Feet seen: they must split. Far ankle never placed: the hip must drop instead.
        if (deepSplitFrames > 0) return deepSplitSum / deepSplitFrames >= l.minSplit
        return maxHipDrop.isNaN() || maxHipDrop >= l.hipDropMin
    }

    override fun startWindow() {
        deepest = Double.NaN; deepSplitSum = 0.0; deepSplitFrames = 0; maxHipDrop = Double.NaN
        frontVotes.fill(0); backKnee = null; shin = null; bottomFront = null
    }

    override fun windowSide(): Side? {
        val (lv, rv) = frontVotes[Side.LEFT.ordinal] to frontVotes[Side.RIGHT.ordinal]
        val side = when {
            lv > rv -> Side.LEFT
            rv > lv -> Side.RIGHT
            else -> bottomFront ?: lastFront
        }
        if (side != null) lastFront = side
        return side
    }

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        if (phase != RepPhase.MOVING && phase != RepPhase.BOTTOM) return emptyList()
        if (currentSplit < l.minSplit) return emptyList()
        val lean = angles.torsoLean ?: return emptyList()
        return if (lean > l.torsoLeanMax) STAY_TALL else emptyList()
    }

    override fun repCues(event: RepEvent): List<Cue> {
        val out = timingCues(event, CueKey.GO_LOWER, CueKey.STAND_TALL).toMutableList()
        val reachedBottom = event is RepEvent.Rep || (event is RepEvent.NoRep && event.reason != NoRepReason.DEPTH)
        if (reachedBottom) {
            backKnee?.let { if (it > l.backKneeMax) out += CueKey.BACK_KNEE_LOWER.cue }
            shin?.let { if (it > l.frontShinMax) out += CueKey.LONGER_STEP.cue }
        }
        return out
    }

    override fun reset() {
        super.reset()
        heldKnee.fill(Double.NaN); heldKneeMs.fill(NONE); hipBaseline.fill(Double.NaN); legAtHipBaseline.fill(Double.NaN)
        lastFront = null
    }

    private companion object {
        val STAY_TALL = listOf(CueKey.STAY_TALL.cue)
        const val NONE = Long.MIN_VALUE
    }
}

/**
 * Glute bridge, side view at floor level. Counts on the signed hip angle shoulder–hip–knee
 * (down ≤ 140°, start > 150°, up ≥ 165°); above 180° means the hips rose past the shoulder–knee line.
 * Ready when lying down (shoulder–ankle line within 30° of horizontal).
 * Live: past 185° → "Don't arch your back" (safety). Per rep at the top: knee < 70° → "Walk your feet out",
 * > 110° → "Heels closer to hips". Not high enough → "Lift your hips higher".
 */
class GluteBridgeCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "glute_bridge", CameraView.SIDE,
    thresholds.bridge.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.INCREASING, it.minRom) },
    thresholds,
) {
    override val keyLabel = "HIP"
    private val b = thresholds.bridge
    private var topHip = Double.NaN
    private var topKnee: Double? = null

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val side = angles.side ?: Side.LEFT
        return signedHip(frame, side) ?: signedHip(frame, side.other)
    }

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean =
        lineNearHorizontal(frame, angles.side ?: Side.LEFT, { it.shoulder }, { it.ankle }, b.horizontalMax) == true

    private fun signedHip(frame: PoseFrame, side: Side): Double? {
        val i = PoseLandmark.of(side)
        if (!VisibilityGate.allUsable(frame, i.shoulder, i.hip, i.knee)) return null
        return Angles.bodyLine(frame.point(i.shoulder), frame.point(i.hip), frame.point(i.knee)).signed.takeUnless { it.isNaN() }
    }

    override fun startWindow() {
        topHip = Double.NaN; topKnee = null
    }

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        if (topHip.isNaN() || feature > topHip) {
            topHip = feature
            topKnee = nearFirst(angles) { it.knee }
        }
    }

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        val hip = feature(angles, frame) ?: return emptyList()
        return if (hip > b.archAbove) DONT_ARCH else emptyList()
    }

    override fun repCues(event: RepEvent): List<Cue> {
        val out = timingCues(event, CueKey.HIPS_HIGHER, CueKey.HIPS_HIGHER).toMutableList()
        if (event is RepEvent.Rep) {
            topKnee?.let {
                if (it < b.kneeMinAtTop) out += CueKey.FEET_FURTHER.cue
                if (it > b.kneeMaxAtTop) out += CueKey.HEELS_CLOSER.cue
            }
        }
        return out
    }

    private companion object {
        val DONT_ARCH = listOf(CueKey.DONT_ARCH.cue)
    }
}

/**
 * Jumping jack, front view. Arms = mean hip–shoulder–wrist angle; feet = ankle gap ÷ shoulder width.
 * Each is mapped to 0 (closed: arms ≤ 45°, feet ≤ 1.1×) … 1 (open: arms ≥ 140°, feet ≥ 1.5×) and the
 * counter runs on their mean with a dead band: closed at ≤ 0.2, open at ≥ 0.85, so "open" needs both
 * (nearly) open and "closed" both (nearly) closed. [armsOnly] (step jacks) counts on the arms alone.
 * Ready when standing upright. A rep that doesn't open fully → "Hands all the way up" or
 * "Jump your feet wider". Arms and feet have their own faster One Euro filters (the feet in ratio
 * units) and the counter uses 1-frame dwell, because the move is quick.
 */
class JumpingJackCoach(
    private val armsOnly: Boolean = false,
    thresholds: CoachThresholds = CoachThresholds(),
) : RepCoach(
    "jumping_jack", CameraView.FRONT,
    thresholds.jack.let {
        timingConfig(thresholds, it.restOpenness, it.startOpenness, it.peakOpenness, RepDirection.INCREASING, 0.0, armFrames = 2, peakFrames = 1, returnFrames = 1)
    },
    thresholds,
    smooth = false,
) {
    override val keyLabel = "SHOULDER"
    override val requiredLandmarks: IntArray get() = ExerciseCoach.ARMS
    private val j = thresholds.jack
    private val armFilter = OneEuroFilter(j.filterMinCutoff, j.filterBeta)
    private val feetFilter = OneEuroFilter(j.feetMinCutoff, j.feetBeta)
    private var lastMs = Long.MIN_VALUE
    private var arm = Double.NaN
    private var maxArmOpen = 0.0
    private var maxFeetOpen = 0.0

    private fun armAngle(frame: PoseFrame, s: Side): Double? {
        val i = PoseLandmark.of(s)
        if (!VisibilityGate.allUsable(frame, i.hip, i.shoulder, i.wrist)) return null
        return Angles.at(frame, i.hip, i.shoulder, i.wrist).takeUnless { it.isNaN() }
    }

    private fun open(v: Double, closed: Double, open: Double) = ((v - closed) / (open - closed)).coerceIn(0.0, 1.0)

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val t = frame.timestampMs
        val l = armAngle(frame, Side.LEFT)
        val r = armAngle(frame, Side.RIGHT)
        val rawArm = when {
            l != null && r != null -> (l + r) / 2
            else -> l ?: r
        } ?: return null
        if (lastMs != Long.MIN_VALUE && (t - lastMs > thresholds.timing.gapMs || t < lastMs)) { armFilter.reset(); feetFilter.reset() }
        lastMs = t
        arm = armFilter.filter(rawArm, t)
        val armOpen = open(arm, j.armsClosed, j.armsOpen)
        val inWindow = counter.phase == RepPhase.MOVING || counter.phase == RepPhase.BOTTOM
        if (armsOnly) {
            if (inWindow) maxArmOpen = maxOf(maxArmOpen, armOpen)
            return armOpen
        }
        if (!VisibilityGate.allUsable(frame, FEET)) return null
        val shoulders = abs(frame.point(PoseLandmark.LEFT_SHOULDER).x - frame.point(PoseLandmark.RIGHT_SHOULDER).x)
        if (shoulders <= 0.0) return null
        val feet = feetFilter.filter(abs(frame.point(PoseLandmark.LEFT_ANKLE).x - frame.point(PoseLandmark.RIGHT_ANKLE).x) / shoulders, t)
        val feetOpen = open(feet, j.feetClosed, j.feetOpen)
        if (inWindow) {
            maxArmOpen = maxOf(maxArmOpen, armOpen)
            maxFeetOpen = maxOf(maxFeetOpen, feetOpen)
        }
        return (armOpen + feetOpen) / 2
    }

    override fun ready(angles: JointAngles, frame: PoseFrame): Boolean = angles.torsoLean?.let { it <= j.uprightMax } ?: true

    override fun keyAngle(angles: JointAngles, frame: PoseFrame, feature: Double): Double? = arm.takeUnless { it.isNaN() }

    override fun startWindow() {
        maxArmOpen = 0.0; maxFeetOpen = 0.0
    }

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> = emptyList()

    override fun repCues(event: RepEvent): List<Cue> {
        val out = mutableListOf<Cue>()
        if (event is RepEvent.NoRep && (event.reason == NoRepReason.DEPTH || event.reason == NoRepReason.RANGE)) {
            if (maxArmOpen < 1.0) out += CueKey.HANDS_OVERHEAD.cue
            if (!armsOnly && maxFeetOpen < 1.0) out += CueKey.FEET_WIDER.cue
        } else if (event is RepEvent.NoRep && event.reason == NoRepReason.TOO_FAST) {
            out += CueKey.SLOW_DOWN.cue
        }
        return out
    }

    override fun reset() {
        super.reset(); armFilter.reset(); feetFilter.reset(); lastMs = Long.MIN_VALUE; arm = Double.NaN; startWindow()
    }

    private companion object {
        val FEET = intArrayOf(PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE, PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER)
    }
}
