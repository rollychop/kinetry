package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.pose.FrameTime

/** State of a [HoldTimer]. */
enum class HoldPhase {
    /** Not in pose yet (or not long enough to start). */
    WAITING,

    /** In pose; time is counting. */
    HOLDING,

    /** Just left the pose; the time is kept if the user returns within the grace period. */
    GRACE,

    /** Out of pose longer than the grace period; the timer is paused. */
    PAUSED,
}

/**
 * Counts "good-form seconds" of an isometric hold.
 *
 * - The timer starts once the pose has been held for [startDelayMs]; that time is then counted too.
 * - Leaving the pose starts a [graceMs] grace period. Coming back within it keeps the grace time
 *   (a wobble); staying out longer drops the grace time and pauses.
 * - After a pause the pose must again be held for [startDelayMs] before time counts.
 * - Frames that stop arriving for more than [gapMs] count as out of pose for the gap: the gap is
 *   never counted, and a gap longer than [graceMs] pauses the timer.
 * - Duplicate or late timestamps are ignored ([FrameTime]), so the counted time never exceeds the
 *   time that passed.
 *
 * So the total only includes time in pose, give or take sub-second wobbles.
 */
class HoldTimer(
    private val startDelayMs: Long = 500,
    private val graceMs: Long = 1000,
    private val gapMs: Long = 500,
) {
    var phase: HoldPhase = HoldPhase.WAITING
        private set

    /** Counted hold time. */
    var heldMs: Long = 0
        private set

    /** Wall time since the first frame (for "total" display). */
    var totalMs: Long = 0
        private set

    private var firstMs = NONE
    private var lastMs = NONE
    private var poseSince = NONE
    private var graceSince = 0L
    private var pending = 0L

    /** Feeds one frame; [inPose] is false when out of pose or not visible. Returns the phase. */
    fun update(timestampMs: Long, inPose: Boolean): HoldPhase {
        val last = lastMs
        if (last != NONE && FrameTime.isStale(timestampMs, last)) return phase
        if (last == NONE || FrameTime.isClockReset(timestampMs, last)) {
            if (last != NONE) firstMs = timestampMs - totalMs
            lastMs = timestampMs
            if (firstMs == NONE) firstMs = timestampMs
            return step(timestampMs, inPose, 0L)
        }
        totalMs = timestampMs - firstMs
        var dt = timestampMs - last
        lastMs = timestampMs
        if (dt > gapMs) {
            // No frames for a while: treat the gap as out of pose from the last frame on.
            when (phase) {
                HoldPhase.HOLDING -> { phase = HoldPhase.GRACE; graceSince = last; pending = 0 }
                HoldPhase.GRACE -> pending = 0
                HoldPhase.WAITING, HoldPhase.PAUSED -> poseSince = NONE
            }
            if (phase == HoldPhase.GRACE && timestampMs - graceSince > graceMs) { phase = HoldPhase.PAUSED; pending = 0 }
            dt = 0
        }
        return step(timestampMs, inPose, dt)
    }

    private fun step(timestampMs: Long, inPose: Boolean, dt: Long): HoldPhase {
        when (phase) {
            HoldPhase.WAITING, HoldPhase.PAUSED -> {
                if (inPose) {
                    if (poseSince == NONE) poseSince = timestampMs
                    if (timestampMs - poseSince >= startDelayMs) {
                        heldMs += timestampMs - poseSince
                        phase = HoldPhase.HOLDING
                        poseSince = NONE
                    }
                } else {
                    poseSince = NONE
                }
            }
            HoldPhase.HOLDING -> {
                if (inPose) {
                    heldMs += dt
                } else {
                    phase = HoldPhase.GRACE
                    graceSince = timestampMs
                    pending = dt
                }
            }
            HoldPhase.GRACE -> {
                if (inPose) {
                    heldMs += pending + dt
                    pending = 0
                    phase = HoldPhase.HOLDING
                } else if (timestampMs - graceSince > graceMs) {
                    pending = 0
                    phase = HoldPhase.PAUSED
                } else {
                    pending += dt
                }
            }
        }
        return phase
    }

    /** Counted seconds (rounded down). */
    val heldSeconds: Int get() = (heldMs / 1000).toInt()

    /** Starts over. */
    fun reset() {
        phase = HoldPhase.WAITING; heldMs = 0; totalMs = 0
        firstMs = NONE; lastMs = NONE; poseSince = NONE; pending = 0
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
