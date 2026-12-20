package app.klabs.kinetry.core.coach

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
 *
 * So the total only includes time in pose, give or take sub-second wobbles.
 */
class HoldTimer(
    private val startDelayMs: Long = 500,
    private val graceMs: Long = 500,
) {
    var phase: HoldPhase = HoldPhase.WAITING
        private set

    /** Counted hold time. */
    var heldMs: Long = 0
        private set

    /** Wall time since the first frame (for "total" display). */
    var totalMs: Long = 0
        private set

    private var firstMs: Long? = null
    private var lastMs: Long? = null
    private var poseSince: Long? = null
    private var graceSince = 0L
    private var pending = 0L

    /** Feeds one frame; [inPose] is false when out of pose or not visible. Returns the phase. */
    fun update(timestampMs: Long, inPose: Boolean): HoldPhase {
        val first = firstMs ?: timestampMs.also { firstMs = it }
        totalMs = timestampMs - first
        val dt = lastMs?.let { (timestampMs - it).coerceAtLeast(0) } ?: 0L
        lastMs = timestampMs
        when (phase) {
            HoldPhase.WAITING, HoldPhase.PAUSED -> {
                if (inPose) {
                    val since = poseSince ?: timestampMs.also { poseSince = it }
                    if (timestampMs - since >= startDelayMs) {
                        heldMs += timestampMs - since
                        phase = HoldPhase.HOLDING
                        poseSince = null
                    }
                } else {
                    poseSince = null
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
        firstMs = null; lastMs = null; poseSince = null; pending = 0
    }
}
