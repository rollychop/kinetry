package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.pose.FrameTime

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
 * @property gapMs a tracking gap longer than this (hidden joints, or no frames at all) abandons a
 *   rep in progress and the counter must re-arm.
 * @property notReadyMs leaving the start posture (see [RepCounter.update]'s `ready`) for this long
 *   during a rep abandons it.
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
    val notReadyMs: Long = 200,
    val armFrames: Int = 3,
    val peakFrames: Int = 2,
    val returnFrames: Int = 2,
) {
    init {
        val ordered = if (direction == RepDirection.DECREASING) rest > start && start > peak else rest < start && start < peak
        require(ordered) { "thresholds must be ordered rest → start → peak" }
        require(minRepMs in 0..maxRepMs && armFrames >= 1 && peakFrames >= 1 && returnFrames >= 1 && gapMs > 0 && notReadyMs >= 0)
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

    /**
     * A rep in progress was dropped without counting: tracking was lost for longer than the gap
     * limit, frames stopped arriving, the user left the start posture, or the coach judged the
     * movement not to be the exercise (e.g. a walking stride). Neither a rep nor a no-rep.
     */
    data class Abandoned(override val startMs: Long, override val endMs: Long, override val min: Double, override val max: Double) : RepEvent
}

/**
 * Generic hysteresis rep counter: TOP → MOVING → BOTTOM → TOP counts a rep.
 *
 * - IDLE → TOP after [RepConfig.armFrames] frames at rest in the start posture.
 * - TOP → MOVING when the feature crosses [RepConfig.start], in the start posture. Out of the posture
 *   for [RepConfig.notReadyMs] at the top disarms it until the next rest frame in the posture.
 * - MOVING → BOTTOM after [RepConfig.peakFrames] frames at [RepConfig.peak].
 * - MOVING → TOP when it returns to rest: a no-rep (DEPTH) unless the peak was reached on some frame;
 *   a shallow movement shorter than [RepConfig.minRepMs] is ignored as noise ([RepEvent.Abandoned]).
 * - BOTTOM → TOP after [RepConfig.returnFrames] rest frames: a rep, unless it was shorter than
 *   [RepConfig.minRepMs] (TOO_FAST), longer than [RepConfig.maxRepMs] (TOO_SLOW) or its range was
 *   below [RepConfig.minRom] (RANGE).
 * - BOTTOM, back past start, then down to the peak again without reaching rest: no-rep (LOCKOUT)
 *   and a new rep begins.
 * - A null value (joints not visible) holds the state. A gap longer than [RepConfig.gapMs] since the
 *   last valid value, whether frames were null or missing altogether, abandons a rep in progress
 *   and returns to IDLE.
 * - Out of the start posture for [RepConfig.notReadyMs] during a rep abandons it.
 * - Duplicate or late timestamps are ignored ([FrameTime]).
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

    /** Increases each time a new rep window starts (a rep begins, or a LOCKOUT starts the next one). */
    var windowId: Int = 0
        private set

    private var restStreak = 0
    private var peakStreak = 0
    private var lastValidMs = NONE
    private var lastSeenMs = NONE
    private var lastRestMs = 0L
    private var repStartMs = 0L
    private var min = Double.NaN
    private var max = Double.NaN
    private var risen = false
    private var topArmed = false
    private var notReadySince = NONE

    private val dec = config.direction == RepDirection.DECREASING
    private fun isRest(v: Double) = if (dec) v >= config.rest else v <= config.rest
    private fun pastStart(v: Double) = if (dec) v < config.start else v > config.start
    private fun atPeak(v: Double) = if (dec) v <= config.peak else v >= config.peak
    private val inRep: Boolean get() = phase == RepPhase.MOVING || phase == RepPhase.BOTTOM

    /**
     * Feeds one frame. Returns an event, if any.
     *
     * @param value the feature, or null when the joints aren't visible.
     * @param ready true when the user is in the exercise's start posture (e.g. body horizontal for
     *   a push-up). The counter only arms and starts reps when ready.
     * @param valid false when the coach judges the movement so far not to be the exercise; a rep or
     *   no-rep finishing on this frame is then reported as [RepEvent.Abandoned] instead.
     */
    fun update(timestampMs: Long, value: Double?, ready: Boolean = true, valid: Boolean = true): RepEvent? {
        val seen = lastSeenMs
        if (seen != NONE && FrameTime.isStale(timestampMs, seen)) return null
        var gapEvent: RepEvent? = null
        if (seen != NONE && FrameTime.isClockReset(timestampMs, seen)) {
            if (inRep) gapEvent = RepEvent.Abandoned(repStartMs, seen, min, max)
            toIdle()
            lastValidMs = NONE
        }
        lastSeenMs = timestampMs
        val lastValid = lastValidMs
        if (lastValid != NONE && timestampMs - lastValid > config.gapMs && phase != RepPhase.IDLE) {
            if (inRep) gapEvent = RepEvent.Abandoned(repStartMs, timestampMs, min, max)
            toIdle()
        }
        if (value == null || !value.isFinite()) return gapEvent
        lastValidMs = timestampMs
        val ev = step(timestampMs, value, ready, valid)
        return gapEvent ?: ev
    }

    private fun step(t: Long, value: Double, ready: Boolean, valid: Boolean): RepEvent? {
        when (phase) {
            RepPhase.IDLE -> {
                restStreak = if (ready && isRest(value)) restStreak + 1 else 0
                if (restStreak >= config.armFrames) {
                    phase = RepPhase.TOP; restStreak = 0; lastRestMs = t; topArmed = true
                }
                return null
            }
            RepPhase.TOP -> {
                if (!ready) {
                    // A moment out of posture (noise) waits; a longer one disarms until the next rest.
                    if (notReadySince == NONE) notReadySince = t
                    if (t - notReadySince >= config.notReadyMs) topArmed = false
                    return null
                }
                notReadySince = NONE
                if (isRest(value)) { lastRestMs = t; topArmed = true }
                if (pastStart(value) && topArmed) begin(value)
                return null
            }
            RepPhase.MOVING, RepPhase.BOTTOM -> {
                if (!ready) {
                    if (notReadySince == NONE) notReadySince = t
                    if (t - notReadySince >= config.notReadyMs) {
                        val ev = RepEvent.Abandoned(repStartMs, t, min, max)
                        phase = RepPhase.TOP; topArmed = false; restStreak = 0; peakStreak = 0; notReadySince = t
                        return ev
                    }
                } else {
                    notReadySince = NONE
                }
                track(value)
                return if (phase == RepPhase.MOVING) moving(t, value, valid) else bottom(t, value, valid)
            }
        }
    }

    private fun moving(t: Long, value: Double, valid: Boolean): RepEvent? {
        when {
            atPeak(value) -> {
                restStreak = 0
                peakStreak++
                if (peakStreak >= config.peakFrames) { phase = RepPhase.BOTTOM; peakStreak = 0; risen = false }
            }
            isRest(value) -> {
                peakStreak = 0
                restStreak++
                if (restStreak >= config.returnFrames) {
                    // Depth reached on fewer than peakFrames frames still counts as reached.
                    val reached = atPeak(if (dec) min else max)
                    return finish(t, if (reached) null else NoRepReason.DEPTH, valid)
                }
            }
            else -> { peakStreak = 0; restStreak = 0 }
        }
        return null
    }

    private fun bottom(t: Long, value: Double, valid: Boolean): RepEvent? {
        when {
            isRest(value) -> {
                restStreak++
                if (restStreak >= config.returnFrames) return finish(t, null, valid)
            }
            !pastStart(value) -> { restStreak = 0; risen = true }
            risen && atPeak(value) -> {
                // Came back up part way and went down again: the last rep never locked out.
                val ev = if (valid) {
                    noReps++
                    RepEvent.NoRep(NoRepReason.LOCKOUT, repStartMs, t, min, max)
                } else {
                    RepEvent.Abandoned(repStartMs, t, min, max)
                }
                repStartMs = t; min = value; max = value; risen = false; restStreak = 0; peakStreak = 0
                windowId++
                return ev
            }
            else -> restStreak = 0
        }
        return null
    }

    private fun begin(value: Double) {
        phase = RepPhase.MOVING
        repStartMs = lastRestMs
        min = value; max = value; restStreak = 0; peakStreak = 0; notReadySince = NONE
        windowId++
    }

    private fun track(v: Double) {
        if (v < min) min = v
        if (v > max) max = v
    }

    private fun finish(t: Long, forced: NoRepReason?, valid: Boolean): RepEvent {
        phase = RepPhase.TOP
        restStreak = 0; peakStreak = 0; notReadySince = NONE
        lastRestMs = t
        topArmed = true
        val dur = t - repStartMs
        // A shallow blip shorter than a real rep is tracking noise, not an attempt.
        if (!valid || (forced == NoRepReason.DEPTH && dur < config.minRepMs)) return RepEvent.Abandoned(repStartMs, t, min, max)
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

    private fun toIdle() {
        phase = RepPhase.IDLE; restStreak = 0; peakStreak = 0; topArmed = false; risen = false; notReadySince = NONE
    }

    /** Starts over with no reps. */
    fun reset() {
        toIdle(); reps = 0; noReps = 0; lastValidMs = NONE; lastSeenMs = NONE
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
