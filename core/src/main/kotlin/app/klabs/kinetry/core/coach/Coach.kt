package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.FrameTime
import app.klabs.kinetry.core.pose.JointAngleExtractor
import app.klabs.kinetry.core.pose.JointAngles
import app.klabs.kinetry.core.pose.OneEuroFilter
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.pose.SideSelector

/**
 * What a coach measured on one frame (before cue arbitration; see [CoachSession]).
 *
 * @property keyAngle the smoothed annotated angle (e.g. knee), for the live `KNEE 92°` label.
 * @property faults live faults on this frame; the arbiter applies persistence.
 * @property oneShots cues raised by a finished rep (e.g. "Go a bit lower").
 * @property repsBySide counted reps per working side (lunge front leg); empty when not tracked.
 * @property tracking false when a joint the exercise needs isn't visible, so nothing can be judged.
 * @property ready false when the user isn't in the exercise's start posture (e.g. standing during
 *   push-ups): no reps start, no faults are reported and the timer doesn't run.
 * @property workingSide the side a one-sided hold is being done on, as judged now (yoga holds).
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
    val tracking: Boolean = true,
    val ready: Boolean = true,
    val workingSide: Side? = null,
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

/** A camera check for one exercise. Feed it every frame in order, from one thread. */
interface ExerciseCoach {
    /** Coach id (`squat`, `push_up`, …, or the yoga exercise id). */
    val id: String
    val kind: CameraKind
    val view: CameraView

    /** Label of the key angle, e.g. `KNEE` (the UI appends `92°`). */
    val keyLabel: String

    /**
     * Landmarks the exercise needs in frame beyond shoulders, hips, knees and ankles, as LEFT-side
     * indices (e.g. [PoseLandmark.LEFT_WRIST]); [FramingCheck] maps them to the side it checks.
     */
    val requiredLandmarks: IntArray get() = NO_LANDMARKS

    /** Processes one frame. */
    fun update(frame: PoseFrame): CoachFrame

    /** Attempts so far (rep coaches; empty for holds). */
    fun traces(): List<RepTrace>

    /** Starts over. */
    fun reset()

    companion object {
        /** No extra landmarks. */
        val NO_LANDMARKS = IntArray(0)

        /** Elbows and wrists. */
        val ARMS = intArrayOf(PoseLandmark.LEFT_ELBOW, PoseLandmark.LEFT_WRIST)
    }
}

/**
 * Shared machinery for rep-counted exercises: angle extraction, One Euro smoothing of the counting
 * feature (reset after a tracking gap), a start-posture gate ([ready]), the [RepCounter], per-rep
 * key-angle traces and per-rep cues. Duplicate or late frames ([FrameTime]) are ignored.
 */
abstract class RepCoach(
    final override val id: String,
    final override val view: CameraView,
    config: RepConfig,
    protected val thresholds: CoachThresholds,
    private val smooth: Boolean = true,
    /**
     * True: the [ready] gate is enforced only before the set (and after leaving the frame); during
     * the set brief failures are ignored. False (default): every frame must be ready.
     */
    private val gateOnlyAtSetup: Boolean = false,
    sideSelector: SideSelector = SideSelector(thresholds.timing.sideSwitchMargin, thresholds.timing.sideSwitchHoldMs),
) : ExerciseCoach {
    final override val kind = CameraKind.REPS
    protected val extractor = JointAngleExtractor(sideSelector = sideSelector)
    protected val counter = RepCounter(config)
    private val filter = OneEuroFilter(thresholds.timing.filterMinCutoff, thresholds.timing.filterBeta)
    private var lastFeatureMs = NONE
    private var lastTrackedMs = NONE
    private var lastFrameMs = NONE
    private var setActive = false
    private var lastKeyAngle: Double? = null
    private var lastOut: CoachFrame? = null
    private var keyMin = Double.NaN
    private var keyMax = Double.NaN
    private val traceList = mutableListOf<RepTrace>()
    private val sideCounts = LinkedHashMap<Side, Int>()
    private var sideCountsView: Map<Side, Int> = emptyMap()

    /** Raw counting feature for this frame, or null if its joints aren't visible. */
    protected abstract fun feature(angles: JointAngles, frame: PoseFrame): Double?

    /**
     * True when the user is in the exercise's start posture on this frame (called only when the
     * feature is visible). Reps start, and faults are reported, only when ready. With
     * [gateOnlyAtSetup] it is enforced only before the set starts and again after leaving the frame
     * for [CoachThresholds.Timing.leaveFrameResetMs]; while a set is running, brief failures then do
     * not reset the counter or show "Get into position".
     */
    protected open fun ready(angles: JointAngles, frame: PoseFrame): Boolean = true

    /**
     * False when the movement in the current rep window isn't the exercise (e.g. a walking stride in
     * the lunge check); a rep or no-rep finishing now is then dropped silently.
     */
    protected open fun windowValid(): Boolean = true

    /** Annotated angle; defaults to the (smoothed) counting feature. */
    protected open fun keyAngle(angles: JointAngles, frame: PoseFrame, feature: Double): Double? = feature

    /** Live faults on a tracked frame in the start posture. */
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
        val prevOut = lastOut
        if (prevOut != null && FrameTime.isStale(t, lastFrameMs)) return prevOut.copy(event = null, oneShots = emptyList())
        if (lastTrackedMs != NONE && FrameTime.isClockReset(t, lastTrackedMs)) {
            setActive = false; lastTrackedMs = NONE; lastKeyAngle = null
        }
        lastFrameMs = t
        val angles = extractor.extract(frame)
        val raw = feature(angles, frame)?.takeIf { it.isFinite() }
        // Re-engage the setup gate only after the person leaves frame / loses tracking long enough.
        if (setActive && lastTrackedMs != NONE && t - lastTrackedMs >= thresholds.timing.leaveFrameResetMs) {
            setActive = false
        }
        if (raw != null) lastTrackedMs = t
        val rawReady = raw != null && ready(angles, frame)
        val effectiveReady = if (setActive && gateOnlyAtSetup) raw != null else rawReady
        val value = raw?.let {
            val last = lastFeatureMs
            if (last != NONE && (t - last > thresholds.timing.gapMs || t < last)) filter.reset()
            lastFeatureMs = t
            if (smooth) filter.filter(it, t) else it
        }
        val window = counter.windowId
        val event = counter.update(t, value, effectiveReady, windowValid())
        val after = counter.phase
        if (after != RepPhase.IDLE) setActive = true
        val newWindow = counter.windowId != window
        val key = value?.let { keyAngle(angles, frame, it) }
            ?: lastKeyAngle?.takeIf { lastFeatureMs != NONE && t - lastFeatureMs <= thresholds.timing.gapMs }
        if (value != null) {
            lastKeyAngle = key?.takeIf { it.isFinite() }
        } else if (lastFeatureMs != NONE && t - lastFeatureMs > thresholds.timing.gapMs) {
            lastKeyAngle = null
        }
        if (newWindow && event == null) resetKey().also { startWindow() }
        val inWindow = after == RepPhase.MOVING || after == RepPhase.BOTTOM
        if (key != null && (inWindow || event != null)) {
            if (keyMin.isNaN() || key < keyMin) keyMin = key
            if (keyMax.isNaN() || key > keyMax) keyMax = key
        }
        if (value != null && effectiveReady && inWindow && !(newWindow && event != null)) observe(angles, frame, value, after)
        var cues = emptyList<Cue>()
        if (event != null && event !is RepEvent.Abandoned) {
            val counted = event is RepEvent.Rep
            val side = windowSide()
            if (counted && side != null) {
                sideCounts[side] = (sideCounts[side] ?: 0) + 1
                sideCountsView = LinkedHashMap(sideCounts)
            }
            traceList += RepTrace(
                index = traceList.size + 1, counted = counted, reason = (event as? RepEvent.NoRep)?.reason,
                startMs = event.startMs, endMs = event.endMs,
                minAngle = if (keyMin.isNaN()) event.min else keyMin,
                maxAngle = if (keyMax.isNaN()) event.max else keyMax, side = side,
            )
            cues = repCues(event)
        }
        if (event != null) {
            resetKey()
            if (newWindow || event is RepEvent.Abandoned) startWindow()
        }
        val faults = if (value != null && rawReady && after != RepPhase.IDLE) liveFaults(angles, frame, after) else emptyList()
        return CoachFrame(
            timestampMs = t, reps = counter.reps, noReps = counter.noReps, holdMs = 0, repPhase = after,
            holdPhase = null, keyAngle = key, side = angles.side, faults = faults, oneShots = cues,
            event = event, repsBySide = sideCountsView, tracking = raw != null, ready = effectiveReady,
        ).also { lastOut = it }
    }

    private fun resetKey() {
        keyMin = Double.NaN; keyMax = Double.NaN
    }

    override fun traces(): List<RepTrace> = traceList.toList()

    override fun reset() {
        counter.reset(); filter.reset(); extractor.reset(); traceList.clear(); sideCounts.clear()
        sideCountsView = emptyMap(); lastFeatureMs = NONE; lastTrackedMs = NONE; lastFrameMs = NONE
        setActive = false; lastKeyAngle = null; lastOut = null; resetKey()
        startWindow()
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

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
