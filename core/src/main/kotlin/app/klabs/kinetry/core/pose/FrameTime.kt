package app.klabs.kinetry.core.pose

/**
 * Timestamp rules shared by the filters, rep counters, hold timers and coaches.
 *
 * Frames should arrive with increasing timestamps, but a camera pipeline can re-deliver a frame,
 * deliver one late, or restart its clock. A frame whose timestamp is not after the last one is
 * *stale* and is ignored (it never adds time or changes state), unless it is more than
 * [CLOCK_RESET_MS] behind, which is treated as a clock restart.
 */
object FrameTime {
    /** A timestamp this far behind the last one is a clock restart, not a stale frame. */
    const val CLOCK_RESET_MS = 10_000L

    /** True when a frame at [t] after one at [last] is a duplicate or late frame that should be ignored. */
    fun isStale(t: Long, last: Long): Boolean = t <= last && last - t <= CLOCK_RESET_MS

    /** True when a frame at [t] after one at [last] means the clock was restarted. */
    fun isClockReset(t: Long, last: Long): Boolean = last - t > CLOCK_RESET_MS
}
