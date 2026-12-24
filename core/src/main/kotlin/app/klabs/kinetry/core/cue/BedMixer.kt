package app.klabs.kinetry.core.cue

import kotlin.math.abs
import kotlin.math.pow

/**
 * The breath bed's mixer (code review F2): fills one chunk of the session track at a time from a looped
 * breath cycle, with the bed's level, the speech duck and the volume. Pure (no Android), so a JVM test can
 * check that nothing clicks.
 *
 * Every change is a fade: the bed fades in from silence; it fades out over the full [FADE_MS] (across
 * chunks, still playing the cycle it was playing) when it stops (pause, 3 s before the end, skip, Done),
 * before a jump (the clock moved more than [JUMP_MS]: a pause, +15 s), before a switch to another bed
 * (pace or style), and before the track closes ([closing]). Speech ducks it by the bed's own depth over [DUCK_MS]:
 * [DUCK_DB] for Air, [RealBreath.DUCK_DB] for Real breath, which sits in the speech band (item 11).
 */
class BedMixer(val rate: Int) {
    private var cur: ShortArray? = null
    private var curKey: String? = null
    private var pos = 0L
    private var gain = 0.0
    private var duck = 1.0
    private val fadeStep = 1.0 / (rate * FADE_MS / 1000.0)
    private val duckRamp = rate * DUCK_MS / 1000.0

    /** True while any bed is still heard (a fade-out not yet at silence included). */
    val audible: Boolean get() = gain > 0.0

    /**
     * Fills [out] with the next chunk. [cycle]: the bed that should play now (null: silence), identified by
     * [key]; [want]: where in [cycle] its first sample should come from, by the hold's clock. [ducked]: a line
     * is being said, [duckDb] deep. [closing]: the track is about to close (fade out, whatever [cycle] says).
     */
    fun mix(
        out: ShortArray, cycle: ShortArray?, key: String?, want: Long, ducked: Boolean, volume: Double, closing: Boolean = false,
        duckDb: Double = DUCK_DB,
    ) {
        val target = if (closing) null else cycle
        val duckGain = 10.0.pow(-duckDb / 20.0)
        // The same 80 ms from full level to the duck at any depth.
        val duckStep = (1.0 - duckGain) / duckRamp
        val duckTarget = if (ducked) duckGain else 1.0
        // Does what plays now have to go (another bed, none, or the clock moved away)?
        var leaving = cur != null && (target == null || key != curKey || drift(want, cur!!) > rate * JUMP_MS / 1000)
        var start = want
        for (i in out.indices) {
            if (leaving && gain <= 0.0) {
                // The old bed has faded out: drop it; the new one (if any) starts at its place now.
                cur = null
                curKey = null
                leaving = false
            }
            if (cur == null && target != null && !leaving) {
                cur = target
                curKey = key
                pos = Math.floorMod(start + i, target.size.toLong())
                start = want
            }
            val c = cur
            val up = c != null && !leaving
            gain = if (up) minOf(1.0, gain + fadeStep) else maxOf(0.0, gain - fadeStep)
            duck = if (duck < duckTarget) minOf(duckTarget, duck + duckStep) else maxOf(duckTarget, duck - duckStep)
            val src = if (c != null) {
                val v = c[pos.toInt()]
                pos = (pos + 1) % c.size
                v.toDouble()
            } else 0.0
            out[i] = (src * gain * duck * volume).toInt().coerceIn(-32768, 32767).toShort()
        }
        if (cur != null && gain <= 0.0 && (target == null || leaving)) {
            cur = null
            curKey = null
        }
    }

    /** How far [want] is from where the bed plays now, around the loop. */
    private fun drift(want: Long, c: ShortArray): Long {
        val d = abs(Math.floorMod(want, c.size.toLong()) - pos)
        return minOf(d, c.size - d)
    }

    companion object {
        const val FADE_MS = 30.0
        const val DUCK_DB = 8.0
        const val DUCK_MS = 80.0
        const val JUMP_MS = 100L
    }
}
