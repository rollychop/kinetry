package app.klabs.kinetry.core.pose

import kotlin.math.PI
import kotlin.math.abs

/**
 * One Euro filter (Casiez, Roussel, Vogel, CHI 2012): a low-pass filter whose cutoff rises with speed,
 * so it removes jitter when still and adds little lag when moving.
 *
 * Use one instance per smoothed feature (e.g. one knee angle), and [reset] after a tracking gap.
 *
 * @param minCutoff cutoff in Hz at zero speed; lower = smoother when still. Default 1.0.
 * @param beta speed coefficient; higher = less lag when moving. Default 0.0 (for angles in degrees try 0.005–0.05).
 * @param dCutoff cutoff in Hz for the derivative. Default 1.0.
 */
class OneEuroFilter(
    val minCutoff: Double = 1.0,
    val beta: Double = 0.0,
    val dCutoff: Double = 1.0,
) {
    init {
        require(minCutoff > 0 && dCutoff > 0 && beta >= 0) { "bad One Euro parameters" }
    }

    private var xPrev = Double.NaN
    private var dxPrev = 0.0
    private var tPrev = 0L

    /** The last output, or NaN before the first sample. */
    val value: Double get() = xPrev

    private fun alpha(cutoff: Double, te: Double): Double {
        val r = 2 * PI * cutoff * te
        return r / (r + 1)
    }

    /**
     * Filters sample [x] taken at [timestampMs]. The first sample passes through unchanged.
     *
     * A sample whose timestamp does not move forward (a duplicate or late frame) is ignored: the
     * previous output is returned and the state is unchanged, so one bad frame can't cause a spike.
     * A timestamp more than [FrameTime.CLOCK_RESET_MS] behind restarts the filter at [x].
     * A non-finite [x] is ignored the same way (NaN before the first sample).
     */
    fun filter(x: Double, timestampMs: Long): Double {
        if (!x.isFinite()) return xPrev
        if (xPrev.isNaN() || FrameTime.isClockReset(timestampMs, tPrev)) {
            xPrev = x; dxPrev = 0.0; tPrev = timestampMs
            return x
        }
        if (timestampMs <= tPrev) return xPrev
        val te = (timestampMs - tPrev) / 1000.0
        val dx = (x - xPrev) / te
        val aD = alpha(dCutoff, te)
        val dxHat = aD * dx + (1 - aD) * dxPrev
        val cutoff = minCutoff + beta * abs(dxHat)
        val a = alpha(cutoff, te)
        val xHat = a * x + (1 - a) * xPrev
        xPrev = xHat; dxPrev = dxHat; tPrev = timestampMs
        return xHat
    }

    /** Forgets the history; the next sample passes through unchanged. */
    fun reset() {
        xPrev = Double.NaN; dxPrev = 0.0; tPrev = 0L
    }
}
