package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.PoseFrame

/**
 * What the camera screen shows after a frame.
 *
 * @property framing debounced framing status; when not OK, [cue] is the framing cue.
 * @property cue the single cue to show (null only before the first frame).
 * @property spoken non-null on the frame a new cue appears: speak it (and/or haptic tick).
 * @property holdSeconds counted good-form hold time.
 * @property keyAngle smoothed key angle for the `KNEE 92°` label.
 */
data class CoachState(
    val timestampMs: Long,
    val framing: FramingStatus,
    val reps: Int,
    val noReps: Int,
    val repsBySide: Map<Side, Int>,
    val holdSeconds: Double,
    val holdPhase: HoldPhase?,
    val cue: Cue?,
    val spoken: Cue?,
    val keyLabel: String,
    val keyAngle: Double?,
    val side: Side?,
    val event: RepEvent?,
)

/**
 * End-of-set summary, saved to the log.
 *
 * @property traces every attempt with its key-angle min/max (empty for holds).
 * @property mostFrequentCue the fault cue shown most often (never "Looks good"), or null.
 */
data class SessionSummary(
    val coachId: String,
    val reps: Int,
    val noReps: Int,
    val noRepsByReason: Map<NoRepReason, Int>,
    val repsBySide: Map<Side, Int>,
    val traces: List<RepTrace>,
    val mostFrequentCue: Cue?,
    val holdSeconds: Double,
    val totalSeconds: Double,
)

/**
 * Runs one camera set: framing check → coach → cue arbitration. Feed it every frame from the pose
 * engine (in timestamp order) and draw the returned [CoachState]. Not thread-safe.
 */
class CoachSession(
    val coach: ExerciseCoach,
    private val thresholds: CoachThresholds = CoachThresholds(),
) {
    private val arbiter = CueArbiter(
        thresholds.timing.cuePersistMs, thresholds.timing.cueMinShowMs, thresholds.timing.voiceRepeatMs,
    )
    private val cueByKey = HashMap<String, Cue>()
    private var framing = FramingStatus.OK
    private var framingCandidate: FramingStatus? = null
    private var candidateSince = 0L
    private var firstMs: Long? = null
    private var lastMs = 0L
    private var last: CoachFrame? = null
    private var started = false

    /** Processes one frame. */
    fun update(frame: PoseFrame): CoachState {
        val t = frame.timestampMs
        if (firstMs == null) firstMs = t
        lastMs = t
        val framingChanged = updateFraming(FramingCheck.check(frame, coach.view, thresholds.framing), t)
        val f = coach.update(frame)
        last = f
        val cue: Cue?
        val spoken: Cue?
        if (framing != FramingStatus.OK) {
            cue = Cue(framing.key, framing.text, CuePriority.INFO)
            spoken = if (framingChanged) cue else null
        } else {
            (f.faults + f.oneShots).forEach { cueByKey[it.key] = it }
            val out = arbiter.update(t, f.faults, f.oneShots)
            cue = out.cue
            spoken = out.spoken ?: if (framingChanged && started) out.cue else null
        }
        started = true
        return CoachState(
            timestampMs = t, framing = framing, reps = f.reps, noReps = f.noReps, repsBySide = f.repsBySide,
            holdSeconds = f.holdMs / 1000.0, holdPhase = f.holdPhase, cue = cue, spoken = spoken,
            keyLabel = coach.keyLabel, keyAngle = f.keyAngle, side = f.side, event = f.event,
        )
    }

    private fun updateFraming(now: FramingStatus, t: Long): Boolean {
        if (!started) {
            framing = now; framingCandidate = null
            return false
        }
        if (now == framing) { framingCandidate = null; return false }
        if (framingCandidate != now) { framingCandidate = now; candidateSince = t; return false }
        if (t - candidateSince >= thresholds.framing.debounceMs) {
            framing = now; framingCandidate = null
            return true
        }
        return false
    }

    /** Summary of the set so far. */
    fun summary(): SessionSummary {
        val traces = coach.traces()
        val f = last
        val top = arbiter.shownCounts.filterKeys { it != CueKey.LOOKS_GOOD.key }
            .maxByOrNull { it.value }?.key?.let { cueByKey[it] }
        return SessionSummary(
            coachId = coach.id,
            reps = f?.reps ?: 0,
            noReps = f?.noReps ?: 0,
            noRepsByReason = traces.filter { !it.counted }.groupingBy { it.reason!! }.eachCount(),
            repsBySide = f?.repsBySide.orEmpty(),
            traces = traces,
            mostFrequentCue = top,
            holdSeconds = (f?.holdMs ?: 0) / 1000.0,
            totalSeconds = firstMs?.let { (lastMs - it) / 1000.0 } ?: 0.0,
        )
    }

    /** Starts a new set with the same coach. */
    fun reset() {
        coach.reset(); arbiter.reset(); cueByKey.clear()
        framing = FramingStatus.OK; framingCandidate = null; firstMs = null; last = null; started = false
    }
}

/** Creates coaches from content [CameraSpec]s. */
object Coaches {
    /** Ids of the built-in (code) coaches. Any other id is a data-driven yoga hold. */
    val BUILT_IN = setOf("squat", "push_up", "lunge", "plank", "glute_bridge", "jumping_jack")

    /** True if [spec] can be coached. */
    fun supports(spec: CameraSpec): Boolean = spec.id in BUILT_IN || (spec.kind == CameraKind.HOLD && spec.targets.isNotEmpty())

    /**
     * Builds the coach for [spec].
     * @param side for one-sided yoga holds; ignored otherwise.
     * @throws IllegalArgumentException if [spec] isn't supported.
     */
    fun create(spec: CameraSpec, side: HoldSide = HoldSide.AUTO, thresholds: CoachThresholds = CoachThresholds()): ExerciseCoach =
        when (spec.id) {
            "squat" -> SquatCoach(thresholds)
            "push_up" -> PushUpCoach(kneeMode = spec.variant == "knee", thresholds = thresholds)
            "lunge" -> LungeCoach(thresholds)
            "plank" -> PlankCoach(if (spec.variant == "high") PlankStyle.HIGH else PlankStyle.FOREARM, thresholds)
            "glute_bridge" -> GluteBridgeCoach(thresholds)
            "jumping_jack" -> JumpingJackCoach(armsOnly = spec.variant == "arms_only", thresholds = thresholds)
            else -> {
                require(spec.kind == CameraKind.HOLD && spec.targets.isNotEmpty()) { "no coach for ${spec.id}" }
                PoseHoldCoach(spec.id, spec.view, spec.targets, side, thresholds)
            }
        }

    /** Shortcut: a [CoachSession] for [spec]. */
    fun session(spec: CameraSpec, side: HoldSide = HoldSide.AUTO, thresholds: CoachThresholds = CoachThresholds()) =
        CoachSession(create(spec, side, thresholds), thresholds)
}
