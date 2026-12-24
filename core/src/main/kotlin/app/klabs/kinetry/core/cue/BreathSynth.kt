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

    /**
     * The tone's level next to the noise in [BreathStyle.AIR_TONE]: about 12 dB under it (UI critique S1, the
     * tone at +1 dB over the noise read as a whistle). A test splits the two and checks the ratio.
     */
    const val TONE_GAIN = 0.056f

    /** The breath bed's low cut (UI critique S4): earbuds barely play below it, phones not at all. */
    const val HIGH_PASS_HZ = 200.0

    /** Filter coefficients and the envelope are worked out once per block of this many samples (UI critique S2). */
    private const val BLOCK = 32

    /** One breath cycle at [rate] Hz: exactly [samples] long, inhale first. [style] AIR or AIR_TONE (else AIR). */
    fun render(pace: BreathPace, style: BreathStyle, rate: Int = DEFAULT_RATE, seed: Long = 1L): ShortArray =
        toPcm(normalise(raw(pace, style, rate, seed), rate))

    /**
     * The cycle before normalising. [noise] and [tone] switch the two parts (a test measures them apart).
     * Cheap enough for a low-end phone (UI critique S2): the sweep is a per-sample multiplicative step, the
     * filter coefficient and the envelope are worked out per [BLOCK] samples (the envelope interpolated in
     * between), and the tone is a rotating phasor, so the loop has no pow, sin or exp per sample.
     */
    internal fun raw(
        pace: BreathPace, style: BreathStyle, rate: Int, seed: Long = 1L, noise: Boolean = true, tone: Boolean = true,
    ): FloatArray {
        val withTone = style == BreathStyle.AIR_TONE && tone
        val band = if (style == BreathStyle.AIR_TONE) SPEAKER_BAND else AIR_BAND
        val n = samples(pace.cycleMs, rate)
        val nIn = samples(pace.inMs, rate).coerceAtMost(n)
        val swell = swellOf(pace.inMs)
        val out = FloatArray(n)
        var rng = if (seed == 0L) 0x2545F4914F6CDD1DL else seed
        // Pink filter state (Paul Kellet, economy version).
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0
        // State-variable filter state.
        var low = 0.0; var bp = 0.0
        // One-pole high-pass state.
        val hpA = kotlin.math.exp(-2.0 * PI * HIGH_PASS_HZ / rate)
        var hpIn = 0.0; var hpOut = 0.0
        val toneLow = 659.26 // E5 (Air + tone is the speaker style)
        val ratio = 4.0 / 3.0 // up a fourth (A) on the inhale
        // The tone: a phasor (c, s) turned by (dc, ds) each sample; re-normalised per block.
        var tc = 1.0; var ts = 0.0
        val q = 0.9
        val fMax = 2.0 * sin(PI / 6.0)
        var i = 0
        while (i < n) {
            val inhale = i < nIn
            val len = if (inhale) nIn else max(1, n - nIn)
            val i0 = if (inhale) i else i - nIn
            // This block stays inside one phase.
            val end = min(i + BLOCK, if (inhale) nIn else n)
            val m = end - i
            val t0 = i0.toDouble() / len
            val t1 = (i0 + m).toDouble() / len
            val sweep0 = if (inhale) t0 else 1.0 - t0
            val sweep1 = if (inhale) t1 else 1.0 - t1
            // The centre at the block's middle (log scale, up on the inhale, down on the exhale).
            val mid = (sweep0 + sweep1) / 2
            val fc = band.lowHz * (band.highHz / band.lowHz).pow(mid)
            val f = min(fMax, 2.0 * sin(PI * min(fc, rate / 6.0) / rate))
            val e0 = envelope(inhale, t0, swell)
            val e1 = envelope(inhale, t1.coerceAtMost(1.0), swell)
            val de = (e1 - e0) / m
            var env = e0
            var dc = 1.0; var ds = 0.0
            if (withTone) {
                val hz = toneLow * ratio.pow(mid)
                val w = 2.0 * PI * hz / rate
                dc = kotlin.math.cos(w); ds = sin(w)
                val r = 1.0 / sqrt(tc * tc + ts * ts)
                tc *= r; ts *= r
            }
            for (j in 0 until m) {
                rng = rng xor (rng shl 13); rng = rng xor (rng ushr 7); rng = rng xor (rng shl 17)
                val white = ((rng ushr 11).toDouble() * INV_2_53) * 2.0 - 1.0
                b0 = 0.99765 * b0 + white * 0.0990460
                b1 = 0.96300 * b1 + white * 0.2965164
                b2 = 0.57000 * b2 + white * 1.0526913
                val pink = (b0 + b1 + b2 + white * 0.1848) * 0.2
                val high = pink - low - q * bp
                bp += f * high
                low += f * bp
                val air = bp + 0.25 * low
                // High-pass the air (S4).
                hpOut = hpA * (hpOut + air - hpIn)
                hpIn = air
                var v = if (noise) hpOut else 0.0
                if (withTone) {
                    val nc = tc * dc - ts * ds
                    ts = tc * ds + ts * dc
                    tc = nc
                    v += TONE_GAIN * ts
                }
                out[i + j] = (v * env).toFloat()
                env += de
            }
            i = end
        }
        // The turns and the loop point are exact zeros (the envelope's floor), so nothing clicks.
        out[0] = 0f
        if (nIn in 1 until n) { out[nIn - 1] = 0f; out[nIn] = 0f }
        out[n - 1] = 0f
        return out
    }

    private const val INV_2_53 = 1.0 / (1L shl 53).toDouble()

    /** How long the inhale swells: about 1.2 s, at most 35 % of a short inhale (UI recheck N3). */
    const val SWELL_MS = 1_200.0

    /** The inhale's swell as a part of it: a fixed time, so half a second in is as loud at every pace. */
    fun swellOf(inMs: Long): Double = min(0.35, SWELL_MS / max(1L, inMs))

    /**
     * The level shape (UI critique S3: the turn was mushy on a speaker). The inhale swells (sin² over [swell], about
     * 1.2 s: [swellOf]), holds, eases off over its last 15 %; the exhale rises fast (8 %), decays (power 1.1) and fades
     * out over its last 10 %. Both phases are at least −12 dB re the peak half a second in at every pace, and near
     * silence at the turns.
     */
    fun envelope(inhale: Boolean, t: Double, swell: Double = 0.35): Double {
        val floor = 10.0.pow(TURN_DB / 20.0) * 0.5
        val e = if (inhale) {
            when {
                t < swell -> sin(PI / 2 * t / swell).let { it * it }
                t < 0.85 -> 1.0
                else -> cos(PI / 2 * ((t - 0.85) / 0.15).coerceAtMost(1.0)).let { it * it }
            }
        } else {
            when {
                t < 0.08 -> sin(PI / 2 * t / 0.08).let { it * it }
                else -> {
                    val d = (1.0 - (t - 0.08) / 0.92).coerceAtLeast(0.0).pow(1.1)
                    if (t > 0.90) d * cos(PI / 2 * ((t - 0.90) / 0.10).coerceAtMost(1.0)).let { it * it } else d
                }
            }
        }
        return if (e < floor) 0.0 else e
    }

    fun samples(ms: Long, rate: Int): Int = (ms * rate / 1000.0).roundToInt()

    /** Scales [x] in place so its loudest 400 ms is [TARGET_DB] RMS, and its peak no more than [PEAK_DB]. */
    private fun normalise(x: FloatArray, rate: Int): FloatArray {
        val loud = loudestRms(x, rate)
        if (loud <= 0.0) return x
        var gain = 10.0.pow(TARGET_DB / 20.0) / loud
        var peak = 0f
        for (v in x) { val a = abs(v); if (a > peak) peak = a }
        val cap = 10.0.pow(PEAK_DB / 20.0)
        if (peak * gain > cap) gain *= cap / (peak * gain)
        val g = gain.toFloat()
        for (k in x.indices) x[k] *= g
        return x
    }

    /** The RMS of the loudest 400 ms window of [x] (full scale = 1.0). */
    fun loudestRms(x: DoubleArray, rate: Int): Double = loudestRms(FloatArray(x.size) { x[it].toFloat() }, rate)

    /** The RMS of the loudest 400 ms window of [x] (full scale = 1.0). */
    fun loudestRms(x: FloatArray, rate: Int): Double {
        val w = max(1, rate * 400 / 1000)
        if (x.size <= w) {
            var all = 0.0
            for (v in x) all += v.toDouble() * v
            return sqrt(all / max(1, x.size))
        }
        var sum = 0.0
        for (i in 0 until w) sum += x[i].toDouble() * x[i]
        var best = sum
        for (i in w until x.size) {
            sum += x[i].toDouble() * x[i] - x[i - w].toDouble() * x[i - w]
            if (sum > best) best = sum
        }
        return sqrt(max(0.0, best) / w)
    }

    private fun toPcm(x: FloatArray): ShortArray =
        ShortArray(x.size) { (x[it] * 32767f).roundToInt().coerceIn(-32768, 32767).toShort() }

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
    /**
     * Which hold this is, stable across a pause and resume (whose [zeroMs] moves): the move, its logged sets and the
     * side. Empty: the hold is known by [zeroMs] only. [BedChoice] keeps a hold's fallback by it (tester T5).
     */
    val hold: String = "",
) {
    /** The hold's identity for choices that last the whole hold. */
    val holdKey: String get() = hold.ifEmpty { "z$zeroMs" }

    /** Position in the cycle at clock time [at], or null when the bed is silent then. */
    fun phaseAt(at: Long): Long? {
        val into = at - zeroMs - startMs
        if (into < 0 || at >= stopMs) return null
        return into % pace.cycleMs
    }

    /**
     * Position in a loop of [cycles] cycles at clock time [at] (Real breath's 4-cycle round-robin loop: item 7),
     * or null when the bed is silent then. The dot keeps [phaseAt]; only the mixer reads the loop.
     */
    fun loopPhaseAt(at: Long, cycles: Int): Long? {
        val into = at - zeroMs - startMs
        if (into < 0 || at >= stopMs) return null
        return into % (pace.cycleMs * cycles.coerceAtLeast(1))
    }
}
