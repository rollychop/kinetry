package app.klabs.kinetry.core.cue

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The "Air" breath sound (guided-mode critique R10–R12, research §1.2): one breath cycle (inhale, then
 * exhale) rendered from maths, as 16-bit mono PCM to loop on one streaming track. Pink-ish noise (Paul
 * Kellet's filter) through a state-variable band-pass whose centre rises over the inhale and falls over the
 * exhale, with a little of its low-pass so it reads as air, not hiss. [BreathStyle.AIR_TONE] moves the band
 * up for a phone speaker and adds one quiet tone that glides up a fourth on the inhale and back down.
 *
 * Inhale and exhale are one continuous render (the filters keep their state across the turn), and the level
 * is near silence (under −60 dB) at both turns and at the loop point, so nothing clicks. Seeded: the same
 * pace, style and rate always give the same samples (a JVM hash test pins them). No asset bytes, no licence.
 */
object BreathSynth {
    /** The loudest 400 ms of the sound sits here (dBFS RMS): a quiet bed under the cues (≈ −26 LUFS). */
    const val TARGET_DB = -26.0

    /** Never louder than this peak. */
    const val PEAK_DB = -1.0

    /** The level at each turn and at the loop point: at most this (dB below full level). */
    const val TURN_DB = -60.0

    /** The output rate when the phone doesn't say its own. */
    const val DEFAULT_RATE = 48_000

    data class Band(val lowHz: Double, val highHz: Double)

    /** Earphones: about 350 → 850 Hz. */
    val AIR_BAND = Band(350.0, 850.0)

    /** A phone speaker: moved up to about 600 → 1,600 Hz, where small speakers still play. */
    val SPEAKER_BAND = Band(600.0, 1_600.0)

    /** One breath cycle at [rate] Hz: exactly [samples] long, inhale first. [style] AIR or AIR_TONE (else AIR). */
    fun render(pace: BreathPace, style: BreathStyle, rate: Int = DEFAULT_RATE, seed: Long = 1L): ShortArray {
        val tone = style == BreathStyle.AIR_TONE
        val band = if (tone) SPEAKER_BAND else AIR_BAND
        val n = samples(pace.cycleMs, rate)
        val nIn = samples(pace.inMs, rate).coerceAtMost(n)
        val out = DoubleArray(n)
        var rng = if (seed == 0L) 0x2545F4914F6CDD1DL else seed
        // Pink filter state (Paul Kellet, economy version).
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0
        // State-variable filter state.
        var low = 0.0; var bp = 0.0
        var tonePhase = 0.0
        val toneLow = if (tone) 659.26 else 329.63 // E5 on a speaker (E4 for reference)
        val toneHigh = toneLow * 4.0 / 3.0 // up a fourth (A)
        for (i in 0 until n) {
            rng = rng xor (rng shl 13); rng = rng xor (rng ushr 7); rng = rng xor (rng shl 17)
            val white = ((rng ushr 11).toDouble() / (1L shl 53).toDouble()) * 2.0 - 1.0
            b0 = 0.99765 * b0 + white * 0.0990460
            b1 = 0.96300 * b1 + white * 0.2965164
            b2 = 0.57000 * b2 + white * 1.0526913
            val pink = (b0 + b1 + b2 + white * 0.1848) * 0.2
            val inhale = i < nIn
            val t = if (inhale) i.toDouble() / nIn else (i - nIn).toDouble() / max(1, n - nIn)
            // The centre glides on a log scale: up on the inhale, down on the exhale.
            val sweep = if (inhale) t else 1.0 - t
            val fc = band.lowHz * (band.highHz / band.lowHz).pow(sweep)
            val f = 2.0 * sin(PI * min(fc, rate / 6.0) / rate)
            val q = 0.9
            val high = pink - low - q * bp
            bp += f * high
            low += f * bp
            var v = bp + 0.25 * low
            if (tone) {
                val hz = toneLow * (toneHigh / toneLow).pow(sweep)
                tonePhase += 2.0 * PI * hz / rate
                if (tonePhase > 2.0 * PI) tonePhase -= 2.0 * PI
                v += 0.25 * sin(tonePhase) // about −12 dB under the noise's level
            }
            out[i] = v * envelope(inhale, t)
        }
        return toPcm(normalise(out, rate))
    }

    /** The level shape: the inhale swells (sin² to 80 %), holds, eases off over its last 15 %; the exhale rises fast (8 %), then decays. */
    fun envelope(inhale: Boolean, t: Double): Double {
        val floor = 10.0.pow(TURN_DB / 20.0) * 0.5
        val e = if (inhale) {
            when {
                t < 0.80 -> sin(PI / 2 * t / 0.80).let { it * it }
                t < 0.85 -> 1.0
                else -> cos(PI / 2 * (t - 0.85) / 0.15).let { it * it }
            }
        } else {
            when {
                t < 0.08 -> sin(PI / 2 * t / 0.08).let { it * it }
                else -> (1.0 - (t - 0.08) / 0.92).coerceAtLeast(0.0).pow(1.6)
            }
        }
        return if (e < floor) 0.0 else e
    }

    fun samples(ms: Long, rate: Int): Int = (ms * rate / 1000.0).roundToInt()

    /** Scales [x] so its loudest 400 ms is [TARGET_DB] RMS, and its peak no more than [PEAK_DB]. */
    private fun normalise(x: DoubleArray, rate: Int): DoubleArray {
        val loud = loudestRms(x, rate)
        if (loud <= 0.0) return x
        var gain = 10.0.pow(TARGET_DB / 20.0) / loud
        val peak = x.maxOf { abs(it) } * gain
        val cap = 10.0.pow(PEAK_DB / 20.0)
        if (peak > cap) gain *= cap / peak
        return DoubleArray(x.size) { x[it] * gain }
    }

    /** The RMS of the loudest 400 ms window of [x] (full scale = 1.0). */
    fun loudestRms(x: DoubleArray, rate: Int): Double {
        val w = max(1, rate * 400 / 1000)
        if (x.size <= w) return sqrt(x.sumOf { it * it } / max(1, x.size))
        var sum = 0.0
        for (i in 0 until w) sum += x[i] * x[i]
        var best = sum
        for (i in w until x.size) {
            sum += x[i] * x[i] - x[i - w] * x[i - w]
            if (sum > best) best = sum
        }
        return sqrt(max(0.0, best) / w)
    }

    private fun toPcm(x: DoubleArray): ShortArray =
        ShortArray(x.size) { (x[it] * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort() }

    /** [pcm] as doubles in −1..1 (for tests and the level check). */
    fun toDouble(pcm: ShortArray): DoubleArray = DoubleArray(pcm.size) { pcm[it] / 32768.0 }
}

/**
 * Where the breath bed is in its cycle, on the hold's clock (one source with the dot and the bell: R12).
 * [zeroMs] is when the hold's timer read 0 (as [PlayerCuePlan] counts it), [startMs] how long after that the
 * first inhale begins, [stopMs] when the bed falls silent (3 s before the hold ends, so the 3-2-1 stands alone).
 */
data class BreathBed(
    val pace: BreathPace,
    val style: BreathStyle,
    val zeroMs: Long,
    val startMs: Long,
    val stopMs: Long,
) {
    /** Position in the cycle at clock time [at], or null when the bed is silent then. */
    fun phaseAt(at: Long): Long? {
        val into = at - zeroMs - startMs
        if (into < 0 || at >= stopMs) return null
        return into % pace.cycleMs
    }
}
