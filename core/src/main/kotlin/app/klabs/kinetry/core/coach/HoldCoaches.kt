package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.content.JointTarget
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.Angles
import app.klabs.kinetry.core.pose.JointAngleExtractor
import app.klabs.kinetry.core.pose.JointAngles
import app.klabs.kinetry.core.pose.JointId
import app.klabs.kinetry.core.pose.OneEuroFilter
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.pose.VisibilityGate
import kotlin.math.abs

/** Plank style. */
enum class PlankStyle { FOREARM, HIGH }

/**
 * Plank hold, side view at floor level. In pose when the signed body line (shoulder–hip–ankle) is
 * 165–195°, the shoulder–ankle line is within 30° of horizontal, and the elbow is 70–110° (forearm)
 * or ≥ 150° (high plank). Only in-pose time counts ([HoldTimer]).
 * Faults: sag → "Lift your hips in line" (safety), pike → "Lower your hips in line",
 * shoulders not over elbows (forearm) → "Shoulders over elbows", bent arms (high) → "Straighten your arms".
 */
class PlankCoach(
    private val style: PlankStyle = PlankStyle.FOREARM,
    private val thresholds: CoachThresholds = CoachThresholds(),
) : ExerciseCoach {
    override val id = "plank"
    override val kind = CameraKind.HOLD
    override val view = CameraView.SIDE
    override val keyLabel = "HIP"
    private val p = thresholds.plank
    private val extractor = JointAngleExtractor()
    private val timer = HoldTimer(thresholds.hold.startDelayMs, thresholds.hold.graceMs)
    private val filter = OneEuroFilter(thresholds.timing.filterMinCutoff, thresholds.timing.filterBeta)
    private var lastMs: Long? = null

    override fun update(frame: PoseFrame): CoachFrame {
        val t = frame.timestampMs
        val angles = extractor.extract(frame)
        val side = angles.side ?: Side.LEFT
        val i = PoseLandmark.of(side)
        val faults = mutableListOf<Cue>()
        var inPose = false
        var line: Double? = null
        if (VisibilityGate.allUsable(frame, intArrayOf(i.shoulder, i.hip, i.ankle))) {
            val sh = frame.point(i.shoulder)
            val ankle = frame.point(i.ankle)
            val raw = Angles.bodyLine(sh, frame.point(i.hip), ankle).signed
            lastMs?.let { if (t - it > thresholds.timing.gapMs) filter.reset() }
            lastMs = t
            line = filter.filter(raw, t)
            val horizontal = Angles.segmentAngleFromHorizontal(sh, ankle) <= p.horizontalMax
            val straight = line in p.lineMin..p.lineMax
            val elbow = angles.of(side).elbow
            val armsOk = when (style) {
                PlankStyle.FOREARM -> elbow != null && elbow in p.forearmElbowMin..p.forearmElbowMax
                PlankStyle.HIGH -> elbow != null && elbow >= p.highElbowMin
            }
            if (horizontal) {
                if (line < p.lineMin) faults += CueKey.HIPS_SAG.cue
                if (line > p.lineMax) faults += CueKey.HIPS_HIGH.cue
                when (style) {
                    PlankStyle.FOREARM -> if (elbow != null && (!armsOk || !stacked(frame, side))) faults += CueKey.STACK_SHOULDERS.cue
                    PlankStyle.HIGH -> if (elbow != null && !armsOk) faults += CueKey.STRAIGHTEN_ARMS.cue
                }
            }
            inPose = horizontal && straight && armsOk
        }
        val phase = timer.update(t, inPose)
        return CoachFrame(
            timestampMs = t, reps = 0, noReps = 0, holdMs = timer.heldMs, repPhase = null, holdPhase = phase,
            keyAngle = line, side = angles.side, faults = faults, oneShots = emptyList(), event = null,
        )
    }

    private fun stacked(frame: PoseFrame, side: Side): Boolean {
        val i = PoseLandmark.of(side)
        if (!VisibilityGate.allUsable(frame, intArrayOf(i.shoulder, i.elbow))) return true
        val sh = frame.point(i.shoulder)
        val el = frame.point(i.elbow)
        return abs(sh.x - el.x) <= p.stackTolerance * (sh - el).length
    }

    override fun traces(): List<RepTrace> = emptyList()

    override fun reset() {
        timer.reset(); filter.reset(); extractor.reset(); lastMs = null
    }
}

/** Which way round a one-sided yoga pose is done. */
enum class HoldSide {
    /** As the data is written: right leg front or lifted. */
    RIGHT,

    /** Mirrored: left leg front or lifted. */
    LEFT,

    /** Pick whichever fits the user better (front view only; side view always uses the near side). */
    AUTO,
}

/**
 * Data-driven yoga hold: each [JointTarget] is a joint angle ± tolerance.
 *
 * - Front view: joints are anatomical. Data assumes the right leg is front/lifted; [HoldSide.LEFT]
 *   mirrors every joint (and "left"/"right" in the cue text). [HoldSide.AUTO] uses whichever
 *   orientation has the smaller total error, switching only when the other is clearly better.
 * - Side view: `left_*` joints mean the side nearer the camera.
 * - In pose when every joint is visible and within tolerance; the [HoldTimer] counts in-pose time
 *   (0.5 s start delay, 0.5 s grace by default).
 * - A joint outside its tolerance raises its `cueIfLow` / `cueIfHigh` (alignment priority), with key
 *   `pose.<exercise>.<joint>.low|high`.
 */
class PoseHoldCoach(
    override val id: String,
    override val view: CameraView,
    private val targets: List<JointTarget>,
    private val holdSide: HoldSide = HoldSide.AUTO,
    private val thresholds: CoachThresholds = CoachThresholds(),
) : ExerciseCoach {
    override val kind = CameraKind.HOLD
    override val keyLabel: String = targets.firstOrNull()?.let { JointId.fromKey(it.joint) }?.let(::label) ?: "HOLD"
    private val parsed = targets.map { (JointId.fromKey(it.joint) ?: error("unknown joint ${it.joint}")) to it }
    private val extractor = JointAngleExtractor(thresholds.hold.minVisibility)
    private val timer = HoldTimer(thresholds.hold.startDelayMs, thresholds.hold.graceMs)
    private val filters = HashMap<JointId, OneEuroFilter>()
    private var lastMs: Long? = null
    private var mirrored = holdSide == HoldSide.LEFT

    /** The side the pose is being done on (the front/lifted leg), as currently judged. */
    val workingSide: Side get() = if (mirrored) Side.LEFT else Side.RIGHT

    override fun update(frame: PoseFrame): CoachFrame {
        val t = frame.timestampMs
        val angles = extractor.extract(frame)
        if (lastMs?.let { t - it > thresholds.timing.gapMs } == true) filters.values.forEach { it.reset() }
        lastMs = t
        val smoothed = HashMap<JointId, Double>()
        for (j in JointId.entries) {
            val raw = measure(angles, j) ?: continue
            smoothed[j] = filters.getOrPut(j) { OneEuroFilter(thresholds.timing.filterMinCutoff, thresholds.timing.filterBeta) }.filter(raw, t)
        }
        if (view == CameraView.FRONT && holdSide == HoldSide.AUTO) chooseOrientation(smoothed)
        val faults = mutableListOf<Cue>()
        var allVisible = true
        var key: Double? = null
        for ((idx, pair) in parsed.withIndex()) {
            val (joint, target) = pair
            val j = if (mirrored) joint.mirrored else joint
            val v = smoothed[j]
            if (idx == 0) key = v
            if (v == null) { allVisible = false; continue }
            val diff = v - target.target
            if (abs(diff) > target.tolerance) faults += cue(j, target, low = diff < 0)
        }
        val inPose = allVisible && faults.isEmpty()
        val phase = timer.update(t, inPose)
        return CoachFrame(
            timestampMs = t, reps = 0, noReps = 0, holdMs = timer.heldMs, repPhase = null, holdPhase = phase,
            keyAngle = key, side = angles.side, faults = if (allVisible) faults else emptyList(),
            oneShots = emptyList(), event = null,
        )
    }

    /** Front view: anatomical joint. Side view: `left_*`/`right_*` both mean the near side. */
    private fun measure(a: JointAngles, j: JointId): Double? {
        if (view == CameraView.FRONT || j.side == null) return a[j]
        val near = a.chosen
        return when (j) {
            JointId.LEFT_KNEE, JointId.RIGHT_KNEE -> near.knee
            JointId.LEFT_HIP, JointId.RIGHT_HIP -> near.hip
            JointId.LEFT_ELBOW, JointId.RIGHT_ELBOW -> near.elbow
            JointId.LEFT_SHOULDER, JointId.RIGHT_SHOULDER -> near.shoulder
            JointId.TORSO_LEAN -> a.torsoLean
        }
    }

    private fun error(values: Map<JointId, Double>, mirror: Boolean): Double? {
        var sum = 0.0
        for ((joint, target) in parsed) {
            val v = values[if (mirror) joint.mirrored else joint] ?: return null
            sum += abs(v - target.target) / target.tolerance
        }
        return sum
    }

    private fun chooseOrientation(values: Map<JointId, Double>) {
        val asIs = error(values, false) ?: return
        val mir = error(values, true) ?: return
        val mine = if (mirrored) mir else asIs
        val other = if (mirrored) asIs else mir
        if (other + SWITCH_MARGIN < mine) mirrored = !mirrored
    }

    private fun cue(j: JointId, t: JointTarget, low: Boolean): Cue {
        val text = if (low) t.cueIfLow else t.cueIfHigh
        val shown = if (mirrored && view == CameraView.FRONT) swapSides(text) else text
        return Cue("pose.$id.${j.key}.${if (low) "low" else "high"}", shown, CuePriority.ALIGNMENT)
    }

    override fun traces(): List<RepTrace> = emptyList()

    override fun reset() {
        timer.reset(); filters.clear(); extractor.reset(); lastMs = null; mirrored = holdSide == HoldSide.LEFT
    }

    companion object {
        /** Total normalised error the other orientation must beat the current one by. */
        private const val SWITCH_MARGIN = 0.5

        private fun label(j: JointId) = when (j) {
            JointId.LEFT_KNEE, JointId.RIGHT_KNEE -> "KNEE"
            JointId.LEFT_HIP, JointId.RIGHT_HIP -> "HIP"
            JointId.LEFT_ELBOW, JointId.RIGHT_ELBOW -> "ELBOW"
            JointId.LEFT_SHOULDER, JointId.RIGHT_SHOULDER -> "SHOULDER"
            JointId.TORSO_LEAN -> "TORSO"
        }

        private val sideWord = Regex("\\b(left|right|Left|Right)\\b")

        /** Swaps the words left and right, keeping capitalisation. */
        fun swapSides(text: String): String = text.replace(sideWord) {
            when (it.value) {
                "left" -> "right"; "right" -> "left"; "Left" -> "Right"; else -> "Left"
            }
        }
    }
}
