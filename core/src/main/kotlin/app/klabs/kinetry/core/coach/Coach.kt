package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.JointAngleExtractor
import app.klabs.kinetry.core.pose.JointAngles
import app.klabs.kinetry.core.pose.OneEuroFilter
import app.klabs.kinetry.core.pose.PoseFrame

/**
 * What a coach measured on one frame (before cue arbitration; see [CoachSession]).
 *
 * @property keyAngle the smoothed annotated angle (e.g. knee), for the live `KNEE 92°` label.
 * @property faults live faults on this frame; the arbiter applies persistence.
 * @property oneShots cues raised by a finished rep (e.g. "Go a bit lower").
 * @property repsBySide counted reps per working side (lunge front leg); empty when not tracked.
 */
data class CoachFrame(
    val timestampMs: Long,
    val reps: Int,
    val noReps: Int,
    val holdMs: Long,
    val repPhase: RepPhase?,
    val holdPhase: HoldPhase?,
    val keyAngle: Double?,
    val side: Side?,
    val faults: List<Cue>,
    val oneShots: List<Cue>,
    val event: RepEvent?,
    val repsBySide: Map<Side, Int> = emptyMap(),
)

/**
 * One attempt in a session: a counted rep or a no-rep, with the range of the key angle.
 * [index] counts all attempts from 1.
 */
data class RepTrace(
    val index: Int,
    val counted: Boolean,
    val reason: NoRepReason?,
    val startMs: Long,
    val endMs: Long,
    val minAngle: Double,
    val maxAngle: Double,
    val side: Side? = null,
)

/** A camera check for one exercise. Feed it every frame in order; not thread-safe. */
interface ExerciseCoach {
    /** Coach id (`squat`, `push_up`, …, or the yoga exercise id). */
    val id: String
    val kind: CameraKind
    val view: CameraView

    /** Label of the key angle, e.g. `KNEE` (the UI appends `92°`). */
    val keyLabel: String

    /** Processes one frame. */
    fun update(frame: PoseFrame): CoachFrame

    /** Attempts so far (rep coaches; empty for holds). */
    fun traces(): List<RepTrace>

    /** Starts over. */
    fun reset()
}

/**
 * Shared machinery for rep-counted exercises: angle extraction, One Euro smoothing of the counting
 * feature (reset after a tracking gap), the [RepCounter], per-rep key-angle traces and per-rep cues.
 */
abstract class RepCoach(
    final override val id: String,
    final override val view: CameraView,
    config: RepConfig,
    protected val thresholds: CoachThresholds,
    private val smooth: Boolean = true,
) : ExerciseCoach {
    final override val kind = CameraKind.REPS
    protected val extractor = JointAngleExtractor()
    protected val counter = RepCounter(config)
    private val filter = OneEuroFilter(thresholds.timing.filterMinCutoff, thresholds.timing.filterBeta)
    private var lastFeatureMs: Long? = null
    private var keyMin = Double.NaN
    private var keyMax = Double.NaN
    private val traceList = mutableListOf<RepTrace>()
    private val sideCounts = LinkedHashMap<Side, Int>()

    /** Raw counting feature for this frame, or null if its joints aren't visible. */
    protected abstract fun feature(angles: JointAngles, frame: PoseFrame): Double?

    /** Annotated angle; defaults to the (smoothed) counting feature. */
    protected open fun keyAngle(angles: JointAngles, frame: PoseFrame, feature: Double): Double? = feature

    /** Live faults on a tracked frame. */
    protected abstract fun liveFaults(angles: JointAngles, frame: PoseFrame, phase: RepPhase): List<Cue>

    /** Called on tracked frames inside a rep window, to gather per-rep facts. */
    protected open fun observe(angles: JointAngles, frame: PoseFrame, feature: Double, phase: RepPhase) {}

    /** Called when a new rep window starts. */
    protected open fun startWindow() {}

    /** Cues for a finished attempt. */
    protected abstract fun repCues(event: RepEvent): List<Cue>

    /** The working side of the attempt just finished, if the exercise tracks one. */
    protected open fun windowSide(): Side? = null

    override fun update(frame: PoseFrame): CoachFrame {
        val t = frame.timestampMs
        val angles = extractor.extract(frame)
        val raw = feature(angles, frame)
        val value = raw?.let {
            val last = lastFeatureMs
            if (last != null && t - last > thresholds.timing.gapMs) filter.reset()
            lastFeatureMs = t
            if (smooth) filter.filter(it, t) else it
        }
        val before = counter.phase
        val event = counter.update(t, value)
        val after = counter.phase
        val key = value?.let { keyAngle(angles, frame, it) }
        if (before == RepPhase.TOP && after == RepPhase.MOVING) {
            keyMin = Double.NaN; keyMax = Double.NaN; startWindow()
        }
        if (key != null && (after == RepPhase.MOVING || after == RepPhase.BOTTOM || event != null)) {
            if (keyMin.isNaN() || key < keyMin) keyMin = key
            if (keyMax.isNaN() || key > keyMax) keyMax = key
        }
        if (value != null && (after == RepPhase.MOVING || after == RepPhase.BOTTOM)) observe(angles, frame, value, after)
        var cues = emptyList<Cue>()
        if (event != null && event !is RepEvent.Abandoned) {
            val counted = event is RepEvent.Rep
            val side = windowSide()
            if (counted && side != null) sideCounts[side] = (sideCounts[side] ?: 0) + 1
            traceList += RepTrace(
                index = traceList.size + 1, counted = counted, reason = (event as? RepEvent.NoRep)?.reason,
                startMs = event.startMs, endMs = event.endMs,
                minAngle = if (keyMin.isNaN()) event.min else keyMin,
                maxAngle = if (keyMax.isNaN()) event.max else keyMax, side = side,
            )
            cues = repCues(event)
            keyMin = Double.NaN; keyMax = Double.NaN
            if (event is RepEvent.NoRep && event.reason == NoRepReason.LOCKOUT) startWindow()
        }
        val faults = if (value != null && after != RepPhase.IDLE) liveFaults(angles, frame, after) else emptyList()
        return CoachFrame(
            timestampMs = t, reps = counter.reps, noReps = counter.noReps, holdMs = 0, repPhase = after,
            holdPhase = null, keyAngle = key, side = angles.side, faults = faults, oneShots = cues,
            event = event, repsBySide = sideCounts.toMap(),
        )
    }

    override fun traces(): List<RepTrace> = traceList.toList()

    override fun reset() {
        counter.reset(); filter.reset(); extractor.reset(); traceList.clear(); sideCounts.clear()
        lastFeatureMs = null; keyMin = Double.NaN; keyMax = Double.NaN
    }

    /** Standard cues for timing and range no-reps; [depth] and [lockout] are exercise-specific. */
    protected fun timingCues(event: RepEvent, depth: CueKey, lockout: CueKey): List<Cue> = when (event) {
        is RepEvent.NoRep -> when (event.reason) {
            NoRepReason.DEPTH, NoRepReason.RANGE -> listOf(depth.cue)
            NoRepReason.LOCKOUT -> listOf(lockout.cue)
            NoRepReason.TOO_FAST -> listOf(CueKey.SLOW_DOWN.cue)
            NoRepReason.TOO_SLOW -> emptyList()
        }
        else -> emptyList()
    }
}
