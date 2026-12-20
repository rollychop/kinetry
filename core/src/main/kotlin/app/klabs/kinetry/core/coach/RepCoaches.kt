package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.Angles
import app.klabs.kinetry.core.pose.JointAngles
import app.klabs.kinetry.core.pose.OneEuroFilter
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.pose.SideAngles
import app.klabs.kinetry.core.pose.VisibilityGate
import kotlin.math.abs

private fun timingConfig(
    t: CoachThresholds, rest: Double, start: Double, peak: Double, dir: RepDirection, minRom: Double,
    armFrames: Int = 3, peakFrames: Int = 2, returnFrames: Int = 2,
) = RepConfig(
    rest = rest, start = start, peak = peak, direction = dir, minRom = minRom,
    minRepMs = t.timing.minRepMs, maxRepMs = t.timing.maxRepMs, gapMs = t.timing.gapMs,
    armFrames = armFrames, peakFrames = peakFrames, returnFrames = returnFrames,
)

/** The chosen side's value, or the other side's if the chosen one isn't visible. */
private inline fun nearFirst(a: JointAngles, pick: (SideAngles) -> Double?): Double? {
    val s = a.side ?: return pick(a.left) ?: pick(a.right)
    return pick(a.of(s)) ?: pick(a.of(s.other))
}

private fun usable(frame: PoseFrame, vararg idx: Int) = VisibilityGate.allUsable(frame, idx, VisibilityGate.MIN_VISIBILITY_FOR_CUES)

/**
 * Bodyweight squat, side view. Counts on the near knee angle (rest ≥ 160°, start < 140°, depth ≤ 100°).
 * Live: chest lean > 45° ("Chest up"), heel rising > 3% of leg length ("Keep heels down").
 * Per rep: shallow → "Go a bit lower", not standing up → "Stand all the way up", too fast → "Slow it down".
 */
class SquatCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "squat", CameraView.SIDE,
    thresholds.squat.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.DECREASING, it.minRom) },
    thresholds,
) {
    override val keyLabel = "KNEE"
    private val s = thresholds.squat
    private var heelBaseline = Double.NaN

    override fun feature(angles: JointAngles, frame: PoseFrame) = nearFirst(angles) { it.knee }

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        val out = mutableListOf<Cue>()
        val side = angles.side ?: Side.LEFT
        val i = PoseLandmark.of(side)
        val heelOk = usable(frame, i.heel, i.hip, i.ankle)
        if (phase == RepPhase.TOP && heelOk) {
            val y = frame.point(i.heel).y
            heelBaseline = if (heelBaseline.isNaN()) y else heelBaseline * 0.8 + y * 0.2
        }
        if (phase == RepPhase.MOVING || phase == RepPhase.BOTTOM) {
            angles.torsoLean?.let { if (it > s.torsoLeanMax) out += CueKey.CHEST_UP.cue }
            if (heelOk && !heelBaseline.isNaN()) {
                val leg = (frame.point(i.hip) - frame.point(i.ankle)).length
                if (heelBaseline - frame.point(i.heel).y > s.heelRise * leg) out += CueKey.HEELS_DOWN.cue
            }
        }
        return out
    }

    override fun repCues(event: RepEvent) = timingCues(event, CueKey.GO_LOWER, CueKey.STAND_TALL)

    override fun reset() {
        super.reset(); heelBaseline = Double.NaN
    }
}

/**
 * Push-up, side view at floor level. Counts on the near elbow (rest ≥ 155°, start < 135°, depth ≤ 95°).
 * Live: body line (shoulder–hip–ankle, or –knee for [kneeMode]) sagging below 160° → "Lift your hips in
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
    private val p = thresholds.pushUp

    override fun feature(angles: JointAngles, frame: PoseFrame) = nearFirst(angles) { it.elbow }

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        val line = bodyLine(frame, angles.side ?: Side.LEFT) ?: return emptyList()
        return when {
            line < p.sagBelow -> listOf(CueKey.HIPS_SAG.cue)
            line > p.pikeAbove -> listOf(CueKey.HIPS_HIGH.cue)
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
}

/**
 * Forward or reverse lunge (and split squat), side view. Counts on the front knee, taken as the smaller
 * knee angle (rest ≥ 160°, start < 140°, depth ≤ 100°), and tallies reps per front leg.
 * Live: torso lean > 25° → "Stay tall". Per rep, at the bottom: back knee > 130° → "Drop your back knee";
 * front shin > 35° from vertical → "Take a longer step".
 */
class LungeCoach(thresholds: CoachThresholds = CoachThresholds()) : RepCoach(
    "lunge", CameraView.SIDE,
    thresholds.lunge.let { timingConfig(thresholds, it.rest, it.start, it.peak, RepDirection.DECREASING, it.minRom) },
    thresholds,
) {
    override val keyLabel = "KNEE"
    private val l = thresholds.lunge
    private var bestFront = Double.NaN
    private var frontSide: Side? = null
    private var backKnee: Double? = null
    private var shin: Double? = null

    override fun feature(angles: JointAngles, frame: PoseFrame): Double? {
        val a = angles.left.knee
        val b = angles.right.knee
        return when {
            a != null && b != null -> minOf(a, b)
            else -> a ?: b
        }
    }

    override fun startWindow() {
        bestFront = Double.NaN; frontSide = null; backKnee = null; shin = null
    }

    override fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {
        val lk = angles.left.knee
        val rk = angles.right.knee
        val front = when {
            lk != null && rk != null -> if (lk <= rk) Side.LEFT else Side.RIGHT
            lk != null -> Side.LEFT
            rk != null -> Side.RIGHT
            else -> return
        }
        val f = angles.of(front).knee ?: return
        if (bestFront.isNaN() || f < bestFront) {
            bestFront = f
            frontSide = front
            backKnee = angles.of(front.other).knee
            val i = PoseLandmark.of(front)
            shin = if (usable(frame, i.knee, i.ankle)) Angles.segmentAngleFromVertical(frame.point(i.knee), frame.point(i.ankle)) else null
        }
    }

    override fun windowSide(): Side? = frontSide

    override fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue> {
        if (phase != RepPhase.MOVING && phase != RepPhase.BOTTOM) return emptyList()
        val lean = angles.torsoLean ?: return emptyList()
        return if (lean > l.torsoLeanMax) listOf(CueKey.STAY_TALL.cue) else emptyList()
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
}

/**
 * Glute bridge, side view at floor level. Counts on the signed hip angle shoulder–hip–knee
 * (down ≤ 140°, start > 150°, up ≥ 165°); above 180° means the hips rose past the shoulder–knee line.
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

    private fun signedHip(frame: PoseFrame, side: Side): Double? {
        val i = PoseLandmark.of(side)
        if (!VisibilityGate.allUsable(frame, intArrayOf(i.shoulder, i.hip, i.knee))) return null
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
        return if (hip > b.archAbove) listOf(CueKey.DONT_ARCH.cue) else emptyList()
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
}

/**
 * Jumping jack, front view. Arms = mean hip–shoulder–wrist angle; feet = ankle gap ÷ shoulder width.
 * Each is mapped to 0 (closed: arms ≤ 45°, feet ≤ 1.1×) … 1 (open: arms ≥ 140°, feet ≥ 1.5×) and the
 * counter runs on their mean, so "open" needs both open and "closed" needs both closed.
 * [armsOnly] (step jacks) counts on the arms alone. A rep that doesn't open fully → "Hands all the way up"
 * or "Jump your feet wider". Uses faster smoothing and 1-frame dwell because the move is quick.
 */
class JumpingJackCoach(
    private val armsOnly: Boolean = false,
    thresholds: CoachThresholds = CoachThresholds(),
) : RepCoach(
    "jumping_jack", CameraView.FRONT,
    timingConfig(thresholds, 0.0, 0.25, 1.0, RepDirection.INCREASING, 0.0, armFrames = 2, peakFrames = 1, returnFrames = 1),
    thresholds,
    smooth = false,
) {
    override val keyLabel = "SHOULDER"
    private val j = thresholds.jack
    private val armFilter = OneEuroFilter(j.filterMinCutoff, j.filterBeta)
    private val feetFilter = OneEuroFilter(j.filterMinCutoff, j.filterBeta / 100)
    private var lastMs: Long? = null
    private var arm = Double.NaN
    private var maxArmOpen = 0.0
    private var maxFeetOpen = 0.0

    private fun armAngle(frame: PoseFrame, s: Side): Double? {
        val i = PoseLandmark.of(s)
        if (!VisibilityGate.allUsable(frame, intArrayOf(i.hip, i.shoulder, i.wrist))) return null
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
        lastMs?.let { if (t - it > thresholds.timing.gapMs) { armFilter.reset(); feetFilter.reset() } }
        lastMs = t
        arm = armFilter.filter(rawArm, t)
        val armOpen = open(arm, j.armsClosed, j.armsOpen)
        if (armsOnly) return armOpen.also { maxArmOpen = maxOf(maxArmOpen, it) }
        val ids = intArrayOf(PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE, PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER)
        if (!VisibilityGate.allUsable(frame, ids)) return null
        val shoulders = abs(frame.point(PoseLandmark.LEFT_SHOULDER).x - frame.point(PoseLandmark.RIGHT_SHOULDER).x)
        if (shoulders <= 0.0) return null
        val feet = feetFilter.filter(abs(frame.point(PoseLandmark.LEFT_ANKLE).x - frame.point(PoseLandmark.RIGHT_ANKLE).x) / shoulders, t)
        val feetOpen = open(feet, j.feetClosed, j.feetOpen)
        maxArmOpen = maxOf(maxArmOpen, armOpen)
        maxFeetOpen = maxOf(maxFeetOpen, feetOpen)
        return (armOpen + feetOpen) / 2
    }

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
        startWindow()
        return out
    }

    override fun reset() {
        super.reset(); armFilter.reset(); feetFilter.reset(); lastMs = null; arm = Double.NaN; startWindow()
    }
}
