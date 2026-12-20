package app.klabs.kinetry.core.coach

/** Which way the counting feature moves during the working part of a rep. */
enum class RepDirection {
    /** Rest is a high value, the bottom a low one (squat knee angle). */
    DECREASING,

    /** Rest is a low value, the top a high one (glute bridge hip angle). */
    INCREASING,
}

/**
 * Thresholds and timing for a [RepCounter].
 *
 * @property rest the feature is "at rest" beyond this value (e.g. knee ≥ 160°).
 * @property start crossing this starts a rep (e.g. knee < 140°). Must lie between [rest] and [peak].
 * @property peak the feature must reach this for the rep to count (e.g. knee ≤ 100°).
 * @property minRom the rep's range (max − min) must be at least this.
 * @property armFrames consecutive rest frames needed before the first rep.
 * @property peakFrames consecutive frames at [peak] to confirm depth.
 * @property returnFrames consecutive rest frames to finish a rep.
 */
data class RepConfig(
    val rest: Double,
    val start: Double,
    val peak: Double,
    val direction: RepDirection,
    val minRom: Double = 0.0,
    val minRepMs: Long = 400,
    val maxRepMs: Long = 10_000,
    val gapMs: Long = 500,
    val armFrames: Int = 3,
    val peakFrames: Int = 2,
    val returnFrames: Int = 2,
) {
    init {
        val ordered = if (direction == RepDirection.DECREASING) rest > start && start > peak else rest < start && start < peak
        require(ordered) { "thresholds must be ordered rest → start → peak" }
        require(minRepMs in 0..maxRepMs && armFrames >= 1 && peakFrames >= 1 && returnFrames >= 1)
    }
}

/** Phase of the rep state machine. */
enum class RepPhase { IDLE, TOP, MOVING, BOTTOM }

/** Why a movement didn't count. */
enum class NoRepReason {
    /** Started the rep but didn't reach the depth threshold. */
    DEPTH,

    /** Reached depth but went back down before reaching the top again. */
    LOCKOUT,

    /** Faster than the minimum rep time (often a tracking glitch). */
    TOO_FAST,

    /** Slower than the maximum rep time. */
    TOO_SLOW,

    /** The range of motion was below the minimum. */
    RANGE,
}

/** Something the counter decided on a frame. */
sealed interface RepEvent {
    val startMs: Long
    val endMs: Long
    val min: Double
    val max: Double

    /** A counted rep; [index] is 1-based. */
    data class Rep(val index: Int, override val startMs: Long, override val endMs: Long, override val min: Double, override val max: Double) : RepEvent

    /** A movement that started but didn't count. */
    data class NoRep(val reason: NoRepReason, override val startMs: Long, override val endMs: Long, override val min: Double, override val max: Double) : RepEvent

    /** A rep in progress was dropped because tracking was lost for longer than the gap limit. */
    data class Abandoned(override val startMs: Long, override val endMs: Long, override val min: Double, override val max: Double) : RepEvent
}

/**
 * Generic hysteresis rep counter: TOP → MOVING → BOTTOM → TOP counts a rep.
 *
 * - IDLE → TOP after [RepConfig.armFrames] frames at rest.
 * - TOP → MOVING when the feature crosses [RepConfig.start].
 * - MOVING → BOTTOM after [RepConfig.peakFrames] frames at [RepConfig.peak].
 * - MOVING → TOP (no-rep, DEPTH) if it returns to rest without reaching the peak.
 * - BOTTOM → TOP after [RepConfig.returnFrames] rest frames: a rep, unless it was shorter than
 *   [RepConfig.minRepMs] (TOO_FAST), longer than [RepConfig.maxRepMs] (TOO_SLOW) or its range was
 *   below [RepConfig.minRom] (RANGE).
 * - BOTTOM, back past start, then down to the peak again without reaching rest: no-rep (LOCKOUT)
 *   and a new rep begins.
 * - A null value (joints not visible) holds the state; a gap longer than [RepConfig.gapMs]
 *   abandons a rep in progress and returns to IDLE.
 *
 * Feed it a smoothed feature. Not thread-safe.
 */
class RepCounter(val config: RepConfig) {
    var phase: RepPhase = RepPhase.IDLE
        private set

    /** Counted reps. */
    var reps: Int = 0
        private set

    /** No-reps so far. */
    var noReps: Int = 0
        private set

    private var streak = 0
    private var lastValidMs: Long? = null
    private var lastRestMs = 0L
    private var repStartMs = 0L
    private var min = Double.NaN
    private var max = Double.NaN
    private var risen = false

    private val dec = config.direction == RepDirection.DECREASING
    private fun isRest(v: Double) = if (dec) v >= config.rest else v <= config.rest
    private fun pastStart(v: Double) = if (dec) v < config.start else v > config.start
    private fun atPeak(v: Double) = if (dec) v <= config.peak else v >= config.peak

    /** Feeds one frame. [value] is null when the joints aren't visible. Returns an event, if any. */
    fun update(timestampMs: Long, value: Double?): RepEvent? {
        if (value == null || value.isNaN()) {
            val last = lastValidMs ?: return null
            if (timestampMs - last > config.gapMs && phase != RepPhase.IDLE) {
                val inRep = phase == RepPhase.MOVING || phase == RepPhase.BOTTOM
                val ev = if (inRep) RepEvent.Abandoned(repStartMs, timestampMs, min, max) else null
                phase = RepPhase.IDLE
                streak = 0
                return ev
            }
            return null
        }
        lastValidMs = timestampMs
        return when (phase) {
            RepPhase.IDLE -> {
                streak = if (isRest(value)) streak + 1 else 0
                if (streak >= config.armFrames) { phase = RepPhase.TOP; streak = 0; lastRestMs = timestampMs }
                null
            }
            RepPhase.TOP -> {
                if (isRest(value)) lastRestMs = timestampMs
                if (pastStart(value)) begin(value) else null
            }
            RepPhase.MOVING -> {
                track(value)
                when {
                    atPeak(value) -> {
                        streak++
                        if (streak >= config.peakFrames) { phase = RepPhase.BOTTOM; streak = 0; risen = false }
                        null
                    }
                    isRest(value) -> {
                        streak++
                        if (streak >= config.returnFrames) finish(timestampMs, NoRepReason.DEPTH) else null
                    }
                    else -> { streak = 0; null }
                }
            }
            RepPhase.BOTTOM -> {
                track(value)
                when {
                    isRest(value) -> {
                        streak++
                        if (streak >= config.returnFrames) finish(timestampMs, null) else null
                    }
                    !pastStart(value) -> { streak = 0; risen = true; null }
                    risen && atPeak(value) -> {
                        // Came back up part way and went down again: the last rep never locked out.
                        val ev = RepEvent.NoRep(NoRepReason.LOCKOUT, repStartMs, timestampMs, min, max)
                        noReps++
                        repStartMs = timestampMs; min = value; max = value; risen = false; streak = 0
                        ev
                    }
                    else -> { streak = 0; null }
                }
            }
        }
    }

    private fun begin(value: Double): RepEvent? {
        phase = RepPhase.MOVING
        repStartMs = lastRestMs
        min = value; max = value; streak = 0
        return null
    }

    private fun track(v: Double) {
        if (v < min) min = v
        if (v > max) max = v
    }

    private fun finish(t: Long, forced: NoRepReason?): RepEvent {
        phase = RepPhase.TOP
        streak = 0
        lastRestMs = t
        val dur = t - repStartMs
        val reason = forced ?: when {
            dur < config.minRepMs -> NoRepReason.TOO_FAST
            dur > config.maxRepMs -> NoRepReason.TOO_SLOW
            max - min < config.minRom -> NoRepReason.RANGE
            else -> null
        }
        return if (reason == null) {
            reps++
            RepEvent.Rep(reps, repStartMs, t, min, max)
        } else {
            noReps++
            RepEvent.NoRep(reason, repStartMs, t, min, max)
        }
    }

    /** Starts over with no reps. */
    fun reset() {
        phase = RepPhase.IDLE; reps = 0; noReps = 0; streak = 0; lastValidMs = null; risen = false
    }
}
