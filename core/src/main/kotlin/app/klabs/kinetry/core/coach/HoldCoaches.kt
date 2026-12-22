package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.content.JointTarget
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.Angles
import app.klabs.kinetry.core.pose.FrameTime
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
 * 165–195°, the shoulder–ankle line is within 30° of horizontal (also the "ready" gate), and the
 * elbow is 70–110° (forearm) or ≥ 150° (high plank). The body line and the elbow are smoothed.
 * Only in-pose time counts ([HoldTimer], 1 s grace).
 * Faults: sag → "Lift your hips in line" (safety), pike → "Lower your hips in line"; forearm plank:
 * shoulders more than 15% of upper-arm length ahead of the elbows, or elbow outside 70–110°, →
 * "Shoulders over elbows", arms straight → "Lower onto your forearms"; high plank: bent arms →
 * "Straighten your arms".
 */
class PlankCoach(
    private val style: PlankStyle = PlankStyle.FOREARM,
    private val thresholds: CoachThresholds = CoachThresholds(),
) : ExerciseCoach {
    override val id = "plank"
    override val kind = CameraKind.HOLD
    override val view = CameraView.SIDE
    override val keyLabel = "HIP"
    override val requiredLandmarks: IntArray =
        if (style == PlankStyle.HIGH) ExerciseCoach.ARMS else intArrayOf(PoseLandmark.LEFT_ELBOW)
    private val p = thresholds.plank
    private val extractor = JointAngleExtractor()
    private val timer = HoldTimer(thresholds.hold.startDelayMs, thresholds.hold.graceMs, thresholds.timing.gapMs)
    private val lineFilter = OneEuroFilter(thresholds.timing.filterMinCutoff, thresholds.timing.filterBeta)
    private val elbowFilter = OneEuroFilter(thresholds.timing.filterMinCutoff, thresholds.timing.filterBeta)
    private var lastMs = NONE
    private var lastFrameMs = NONE
    private var lastOut: CoachFrame? = null
    private val faults = ArrayList<Cue>(3)

    override fun update(frame: PoseFrame): CoachFrame {
        val t = frame.timestampMs
        lastOut?.let { if (FrameTime.isStale(t, lastFrameMs)) return it }
        lastFrameMs = t
        val angles = extractor.extract(frame)
        val side = angles.side ?: Side.LEFT
        val i = PoseLandmark.of(side)
        faults.clear()
        var inPose = false
        var line: Double? = null
        var tracking = false
        var ready = false
        val rawElbow = angles.of(side).elbow
        if (VisibilityGate.allUsable(frame, i.shoulder, i.hip, i.ankle) && rawElbow != null) {
            tracking = true
            val sh = frame.point(i.shoulder)
            val ankle = frame.point(i.ankle)
            val raw = Angles.bodyLine(sh, frame.point(i.hip), ankle).signed
            if (lastMs != NONE && (t - lastMs > thresholds.timing.gapMs || t < lastMs)) { lineFilter.reset(); elbowFilter.reset() }
            lastMs = t
            val l = lineFilter.filter(raw, t)
            val elbow = elbowFilter.filter(rawElbow, t)
            line = l.takeIf { it.isFinite() }
            ready = Angles.segmentAngleFromHorizontal(sh, ankle) <= p.horizontalMax
            if (ready && line != null && elbow.isFinite()) {
                val straight = l in p.lineMin..p.lineMax
                val armsOk = when (style) {
                    PlankStyle.FOREARM -> elbow in p.forearmElbowMin..p.forearmElbowMax
                    PlankStyle.HIGH -> elbow >= p.highElbowMin
                }
                if (l < p.lineMin) faults += CueKey.HIPS_SAG.cue
                if (l > p.lineMax) faults += CueKey.HIPS_HIGH.cue
                when (style) {
                    PlankStyle.FOREARM -> when {
                        elbow >= p.forearmStraightArm -> faults += CueKey.FOREARMS_DOWN.cue
                        !armsOk || !stacked(frame, side) -> faults += CueKey.STACK_SHOULDERS.cue
                    }
                    PlankStyle.HIGH -> if (!armsOk) faults += CueKey.STRAIGHTEN_ARMS.cue
                }
                inPose = straight && armsOk
            }
        }
        val phase = timer.update(t, inPose)
        return CoachFrame(
            timestampMs = t, reps = 0, noReps = 0, holdMs = timer.heldMs, repPhase = null, holdPhase = phase,
            keyAngle = line, side = angles.side, faults = if (faults.isEmpty()) emptyList() else ArrayList(faults),
            oneShots = emptyList(), event = null, tracking = tracking, ready = ready,
        ).also { lastOut = it }
    }

    /** Shoulders not too far ahead of the elbows, in the facing direction (head vs hips). */
    private fun stacked(frame: PoseFrame, side: Side): Boolean {
        val i = PoseLandmark.of(side)
        if (!VisibilityGate.allUsable(frame, i.shoulder, i.elbow)) return true
        val head = frame.position(PoseLandmark.NOSE) ?: return true
        val hip = frame.position(i.hip) ?: return true
        val dir = if (head.x >= hip.x) 1.0 else -1.0
        val sh = frame.point(i.shoulder)
        val el = frame.point(i.elbow)
        return (sh.x - el.x) * dir <= p.stackTolerance * (sh - el).length
    }

    override fun traces(): List<RepTrace> = emptyList()

    override fun reset() {
        timer.reset(); lineFilter.reset(); elbowFilter.reset(); extractor.reset()
        lastMs = NONE; lastFrameMs = NONE; lastOut = null
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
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
 *   orientation has the smaller total error: the better one on the first measurable frame, then
 *   switching only when the other has been clearly better for [SWITCH_HOLD_MS]. Time held is also kept per side ([heldMs]).
 * - Side view: `left_*` joints mean the side nearer the camera.
 * - In pose when every joint is visible and within tolerance; the [HoldTimer] counts in-pose time
 *   (0.5 s start delay, 1 s grace by default). With a joint hidden the frame is not tracking.
 * - A joint outside its tolerance raises its `cueIfLow` / `cueIfHigh` (alignment priority), with key
 *   `pose.<exercise>.<joint>.low|high`.
 */
class PoseHoldCoach(
    override val id: String,
    override val view: CameraView,
    targets: List<JointTarget>,
    private val holdSide: HoldSide = HoldSide.AUTO,
    private val thresholds: CoachThresholds = CoachThresholds(),
) : ExerciseCoach {
    override val kind = CameraKind.HOLD

    /** One target with its cues precomputed for both orientations. */
    private class Target(val joint: JointId, val target: Double, val tolerance: Double, val low: Array<Cue>, val high: Array<Cue>)

    private val parsed: List<Target> = targets.map { t ->
        val joint = JointId.fromKey(t.joint) ?: error("unknown joint ${t.joint}")
        require(t.tolerance > 0 && t.tolerance.isFinite()) { "tolerance must be positive for ${t.joint}" }
        fun cue(mirror: Boolean, low: Boolean): Cue {
            val j = if (mirror) joint.mirrored else joint
            val text = if (low) t.cueIfLow else t.cueIfHigh
            val short = if (low) t.cueShortIfLow else t.cueShortIfHigh
            fun sided(s: String) = if (mirror && view == CameraView.FRONT) swapSides(s) else s
            return Cue("pose.$id.${j.key}.${if (low) "low" else "high"}", sided(text), CuePriority.ALIGNMENT, short?.let(::sided))
        }
        Target(joint, t.target, t.tolerance, arrayOf(cue(false, true), cue(true, true)), arrayOf(cue(false, false), cue(true, false)))
    }
    /** Every cue this hold can show, both orientations (tests and the content checks). */
    fun allCues(): List<Cue> = parsed.flatMap { it.low.toList() + it.high.toList() }

    override val keyLabel: String = parsed.firstOrNull()?.let { label(it.joint) } ?: "HOLD"
    override val requiredLandmarks: IntArray = when {
        parsed.any { it.joint.isElbow } -> ExerciseCoach.ARMS
        parsed.any { it.joint.isShoulder } -> intArrayOf(PoseLandmark.LEFT_ELBOW)
        else -> ExerciseCoach.NO_LANDMARKS
    }
    private val extractor = JointAngleExtractor(thresholds.hold.minVisibility)
    private val timer = HoldTimer(thresholds.hold.startDelayMs, thresholds.hold.graceMs, thresholds.timing.gapMs)
    private val filters = Array(JointId.entries.size) { OneEuroFilter(thresholds.timing.filterMinCutoff, thresholds.timing.filterBeta) }
    private val smoothed = DoubleArray(JointId.entries.size)
    private val faults = ArrayList<Cue>(4)
    private var lastMs = NONE
    private var lastFrameMs = NONE
    private var lastOut: CoachFrame? = null
    private var mirrored = holdSide == HoldSide.LEFT
    private var challengerSince = NONE
    private var oriented = false
    private val heldBySide = LongArray(2)

    /**
     * Front view, AUTO: when set, the first judgement takes the side this returns for that frame's time
     * (null: judge as usual). A replay re-run sets it to the side the live coach picked, since a
     * symmetric pose's two error sums can differ only by noise and the stored rounding could tip them.
     */
    var firstSide: ((timestampMs: Long) -> Side?)? = null

    /** The side the pose is being done on (the front/lifted leg), as currently judged. */
    val workingSide: Side get() = if (mirrored) Side.LEFT else Side.RIGHT

    /** Counted hold time with [side] as the working side. */
    fun heldMs(side: Side): Long = heldBySide[side.ordinal]

    override fun update(frame: PoseFrame): CoachFrame {
        val t = frame.timestampMs
        lastOut?.let { if (FrameTime.isStale(t, lastFrameMs)) return it }
        lastFrameMs = t
        val angles = extractor.extract(frame)
        if (lastMs != NONE && (t - lastMs > thresholds.timing.gapMs || t < lastMs)) filters.forEach { it.reset() }
        lastMs = t
        for (j in JointId.entries) {
            val raw = measure(angles, j)
            smoothed[j.ordinal] = if (raw == null || !raw.isFinite()) Double.NaN else filters[j.ordinal].filter(raw, t)
        }
        if (view == CameraView.FRONT && holdSide == HoldSide.AUTO) chooseOrientation(t)
        faults.clear()
        var allVisible = true
        var key: Double? = null
        val m = if (mirrored) 1 else 0
        for ((idx, target) in parsed.withIndex()) {
            val j = if (mirrored) target.joint.mirrored else target.joint
            val v = smoothed[j.ordinal]
            if (idx == 0) key = v.takeUnless { it.isNaN() }
            if (v.isNaN()) { allVisible = false; continue }
            val diff = v - target.target
            if (abs(diff) > target.tolerance) faults += if (diff < 0) target.low[m] else target.high[m]
        }
        val inPose = allVisible && faults.isEmpty()
        val before = timer.heldMs
        val phase = timer.update(t, inPose)
        heldBySide[workingSide.ordinal] += timer.heldMs - before
        return CoachFrame(
            timestampMs = t, reps = 0, noReps = 0, holdMs = timer.heldMs, repPhase = null, holdPhase = phase,
            keyAngle = key, side = angles.side,
            faults = if (allVisible && faults.isNotEmpty()) ArrayList(faults) else emptyList(),
            oneShots = emptyList(), event = null, tracking = allVisible, workingSide = workingSide,
        ).also { lastOut = it }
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

    private fun error(mirror: Boolean): Double {
        var sum = 0.0
        for (target in parsed) {
            val v = smoothed[(if (mirror) target.joint.mirrored else target.joint).ordinal]
            if (v.isNaN()) return Double.NaN
            sum += abs(v - target.target) / target.tolerance
        }
        return sum
    }

    private fun chooseOrientation(t: Long) {
        val asIs = error(false)
        val mir = error(true)
        if (asIs.isNaN() || mir.isNaN()) { challengerSince = NONE; return }
        if (!oriented) {
            // First judgement: take the better fit at once.
            oriented = true
            val hint = firstSide?.invoke(t)
            if (hint != null) mirrored = hint == Side.LEFT else if (asIs != mir) mirrored = mir < asIs
            return
        }
        val mine = if (mirrored) mir else asIs
        val other = if (mirrored) asIs else mir
        if (other + SWITCH_MARGIN < mine) {
            if (challengerSince == NONE) challengerSince = t
            if (t - challengerSince >= SWITCH_HOLD_MS) { mirrored = !mirrored; challengerSince = NONE }
        } else {
            challengerSince = NONE
        }
    }

    override fun traces(): List<RepTrace> = emptyList()

    override fun reset() {
        timer.reset(); filters.forEach { it.reset() }; extractor.reset()
        lastMs = NONE; lastFrameMs = NONE; lastOut = null; mirrored = holdSide == HoldSide.LEFT
        challengerSince = NONE; oriented = false; heldBySide.fill(0)
    }

    companion object {
        /** Total normalised error the other orientation must beat the current one by. */
        private const val SWITCH_MARGIN = 0.5

        /** How long the other orientation must keep winning before switching. */
        const val SWITCH_HOLD_MS = 500L

        private const val NONE = Long.MIN_VALUE

        private fun label(j: JointId) = when (j) {
            JointId.LEFT_KNEE, JointId.RIGHT_KNEE -> "KNEE"
            JointId.LEFT_HIP, JointId.RIGHT_HIP -> "HIP"
            JointId.LEFT_ELBOW, JointId.RIGHT_ELBOW -> "ELBOW"
            JointId.LEFT_SHOULDER, JointId.RIGHT_SHOULDER -> "SHOULDER"
            JointId.TORSO_LEAN -> "TORSO"
        }

        // A whole word only, and never the "right" of "right angle" / "right-angle" (90°, not a side).
        private val sideWord = Regex("\\b(left|right|Left|Right)\\b(?![\\s-]+angles?\\b)")

        /** Swaps the words left and right as sides, keeping capitalisation ("right angle" stays). */
        fun swapSides(text: String): String = text.replace(sideWord) {
            when (it.value) {
                "left" -> "right"; "right" -> "left"; "Left" -> "Right"; else -> "Left"
            }
        }
    }
}
