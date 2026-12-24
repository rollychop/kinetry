package app.klabs.kinetry.core.cue

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** One recorded breath phase (assets/breath/<id>.ogg), cut and levelled by CI (tools/sounds/breath). */
data class BreathTake(val id: String, val kind: Kind, val voice: BreathVoice, val lengthMs: Long, val sha256: String) {
    enum class Kind { IN, OUT, EXERT }
}

/** Real breath's timbre (critique item 12): never Male/Female. v1 ships Deeper only. */
enum class BreathVoice { DEEPER, LIGHTER }

/** A take decoded to mono PCM at [rate] Hz (24 kHz as shipped). */
class TakePcm(val take: BreathTake, val rate: Int, val pcm: FloatArray) {
    val lengthMs: Long get() = pcm.size * 1000L / rate

    /** Item 5: where clicks, swallows or nostril flutter are (ms), so grains never read across them. */
    val marks: List<Double> by lazy { RealBreath.transients(pcm, rate) }
}

/**
 * The "Real breath" bed (reviews/real-breath-critique.md items 4–10, step B2): recorded CC0 takes, fitted to any
 * pace on the phone. Pure Kotlin, no Android, seeded: the same takes, pace, rate and seed give the same samples.
 *
 * - Each phase (inhale, exhale) is one take: the take whose stretch factor is nearest 1.15 within 0.75–1.8
 *   ([pick]); outside that range the closest take is stretched further, so the phase is still filled and the turn
 *   stays audible (item 9 wins over the 1.8 cap).
 * - The take's first [ATTACK_MS] and last [TAIL_MS] are copied as they are (resampled); the middle is a granular
 *   noise stretch: 60 ms sqrt-Hann grains at 50 % overlap (power-complementary, so uncorrelated grains keep the
 *   level: item 4), read at ±30 ms jitter around a pointer that follows the time map (the breath's own evolution
 *   is kept), each grain read with a 4-tap Catmull-Rom interpolator at srcRate/outRate (resample + stretch in one
 *   pass: item 8). No new envelope on top of the take's own, only the edges' 10 ms fades.
 * - [render] makes [cyclesFor] cycles (4 normally) as one loop, a different take each cycle where there are
 *   several, ±1 dB and ±2 % rate per cycle (item 7), so ten minutes never sound like one cycle repeated.
 * - The loop is levelled on its A-weighted loudest 400 ms to [TARGET_A_DB], Air's own weighted level, so switching
 *   Air ↔ Real breath doesn't jump (item 10); peak at most −1 dBFS.
 */
object RealBreath {
    /** The A-weighted level of Air's loudest 400 ms (dBFS RMS); tools/sounds/breath/process.py uses the same. */
    const val TARGET_A_DB = -26.6
    const val PEAK_DB = -1.0
    const val ATTACK_MS = 250
    const val TAIL_MS = 350
    const val GRAIN_MS = 60
    const val JITTER_MS = 30
    const val EDGE_FADE_MS = 10
    const val CROSS_MS = 40

    /** The stretch range a take should stay in (item 6). */
    const val MIN_FACTOR = 0.75
    const val MAX_FACTOR = 1.8

    /** Real breath sits in the speech band: speech ducks it 12 dB (Air 8 dB): item 11. */
    const val DUCK_DB = 12.0

    /** Round-robin cycles per loop (item 7), fewer when the loop would pass [MAX_LOOP_BYTES]. */
    const val LOOP_CYCLES = 4
    const val MAX_LOOP_BYTES = 6_000_000L

    /** Item 5: a grain never reads within this of a mark. */
    const val CLICK_GUARD_MS = 20.0

    /** How many cycles one loop holds at [rate]: 4, or fewer (at least 2) to keep the loop ≤ 6 MB. */
    fun cyclesFor(pace: BreathPace, rate: Int): Int {
        val bytes = 2L * BreathSynth.samples(pace.cycleMs, rate)
        return (MAX_LOOP_BYTES / max(1L, bytes)).toInt().coerceIn(2, LOOP_CYCLES)
    }

    /**
     * The takes that fit a [phaseMs] phase best, best first: within [MIN_FACTOR]..[MAX_FACTOR] (nearest 1.15 on a
     * log scale), else the closest one outside it.
     */
    fun fitting(takes: List<TakePcm>, phaseMs: Long): List<TakePcm> {
        if (takes.isEmpty()) return emptyList()
        val ideal = ln(1.15)
        fun factor(t: TakePcm) = phaseMs.toDouble() / max(1L, t.lengthMs)
        val inRange = takes.filter { factor(it) in MIN_FACTOR..MAX_FACTOR }.sortedBy { abs(ln(factor(it)) - ideal) }
        if (inRange.isNotEmpty()) return inRange
        val outside = { t: TakePcm -> val f = factor(t); if (f > MAX_FACTOR) ln(f / MAX_FACTOR) else ln(MIN_FACTOR / f) }
        val best = takes.minOf(outside)
        return takes.filter { outside(it) <= best + 1e-9 }
    }

    /** The loop: [cyclesFor] cycles of [pace] at [rate], inhales from [ins], exhales from [outs]. */
    fun render(pace: BreathPace, ins: List<TakePcm>, outs: List<TakePcm>, rate: Int, seed: Long = 1L, cycles: Int = cyclesFor(pace, rate)): ShortArray {
        require(ins.isNotEmpty() && outs.isNotEmpty()) { "Real breath needs an inhale and an exhale take" }
        val nCycle = BreathSynth.samples(pace.cycleMs, rate)
        val nIn = BreathSynth.samples(pace.inMs, rate).coerceAtMost(nCycle)
        val out = FloatArray(nCycle * cycles)
        val rng = Rng(seed)
        val inPool = fitting(ins, pace.inMs)
        val outPool = fitting(outs, pace.outMs)
        for (c in 0 until cycles) {
            val gain = 10.0.pow(rng.range(-1.0, 1.0) / 20).toFloat()
            val speed = 1.0 + rng.range(-0.02, 0.02)
            val tin = inPool[c % inPool.size]
            val tout = outPool[(c + cycles / 2) % outPool.size]
            phase(tin, nIn, rate, speed, rng).copyInto(out, c * nCycle)
            phase(tout, nCycle - nIn, rate, speed, rng).copyInto(out, c * nCycle + nIn)
            for (k in c * nCycle until (c + 1) * nCycle) out[k] *= gain
        }
        return toPcm(normalise(out, rate))
    }

    /** One take fitted to exactly [n] samples at [rate]: attack and tail as they are, the middle stretched. */
    fun phase(t: TakePcm, n: Int, rate: Int, speed: Double = 1.0, rng: Rng = Rng(1L)): FloatArray {
        val out = FloatArray(n)
        if (n <= 0) return out
        val step = t.rate.toDouble() / rate * speed // source samples per output sample (in time, at speed)
        val srcLen = t.pcm.size.toDouble()
        // The ends, in output samples, shrunk on a short phase or take so the middle always exists.
        var a = ATTACK_MS * rate / 1000.0
        var b = TAIL_MS * rate / 1000.0
        val srcEnds = (a + b) * step
        val shrink = min(1.0, min(0.5 * n / (a + b), 0.5 * srcLen / max(1.0, srcEnds)))
        a *= shrink; b *= shrink
        val midOut = n - a - b
        val midSrc = srcLen - (a + b) * step
        val slope = midSrc / midOut // source samples per output sample in the middle
        fun map(j: Double): Double = when {
            j < a -> j * step
            j < n - b -> a * step + (j - a) * slope
            else -> srcLen - (n - j) * step
        }
        val cross = CROSS_MS * rate / 1000.0
        // Direct copy (attack and tail), extended into the middle by half the crossfade at the original speed.
        val direct = FloatArray(n)
        val headEnd = min(n.toDouble(), a + cross / 2)
        val tailStart = max(0.0, n - b - cross / 2)
        for (j in 0 until n) {
            val s = when {
                j < headEnd -> j * step
                j >= tailStart -> srcLen - (n - j) * step
                else -> continue
            }
            direct[j] = interp(t.pcm, s)
        }
        // The granular middle, from a little before a − cross/2 to a little after n − b + cross/2.
        val grain = max(8, GRAIN_MS * rate / 1000)
        val hop = grain / 2
        val gran = FloatArray(n)
        val jitter = JITTER_MS * t.rate / 1000.0
        val readLen = grain * step
        val guard = CLICK_GUARD_MS * t.rate / 1000.0
        val marks = t.marks.map { it * t.rate / 1000.0 }
        var start = (a - cross / 2 - grain).toInt()
        val stop = (n - b + cross / 2 + grain).toInt()
        val window = FloatArray(grain) { sin(PI * (it + 0.5) / grain).toFloat() }
        while (start < stop) {
            val centre = (start + grain / 2).toDouble().coerceIn(0.0, n.toDouble())
            var from = map(centre) - readLen / 2 + rng.range(-jitter, jitter)
            from = from.coerceIn(1.0, max(1.0, srcLen - readLen - 3))
            // Item 5: move a grain off a click (try the other side of the jitter window, then the nearest clean spot).
            if (marks.any { m -> m in from - guard..from + readLen + guard }) {
                val clean = candidatesAround(from, jitter * 3, readLen, guard, marks, srcLen)
                if (clean != null) from = clean
            }
            val u0 = max(0, -start); val u1 = min(grain, n - start)
            for (u in u0 until u1) gran[start + u] += window[u] * interp(t.pcm, from + u * step)
            start += hop
        }
        // Blend: direct at the ends, granular in the middle, equal-power crossfades of [cross].
        for (j in 0 until n) {
            val g = when {
                j < a - cross / 2 -> 0.0
                j < a + cross / 2 -> sin(PI / 2 * (j - (a - cross / 2)) / cross)
                j < n - b - cross / 2 -> 1.0
                j < n - b + cross / 2 -> cos(PI / 2 * (j - (n - b - cross / 2)) / cross)
                else -> 0.0
            }
            val d = sqrt(max(0.0, 1 - g * g))
            out[j] = (gran[j] * g + direct[j] * d).toFloat()
        }
        // The edges: 10 ms raised-cosine fades, exact zeros at the turns.
        val f = max(1, EDGE_FADE_MS * rate / 1000)
        for (k in 0 until min(f, n)) {
            val w = sin(PI / 2 * k / f).let { it * it }.toFloat()
            out[k] *= w
            out[n - 1 - k] *= w
        }
        return out
    }

    private fun candidatesAround(from: Double, span: Double, len: Double, guard: Double, marks: List<Double>, srcLen: Double): Double? {
        val steps = 24
        for (k in 1..steps) {
            for (sign in intArrayOf(1, -1)) {
                val c = (from + sign * span * k / steps).coerceIn(1.0, max(1.0, srcLen - len - 3))
                if (marks.none { m -> m in c - guard..c + len + guard }) return c
            }
        }
        return null
    }

    /** Catmull-Rom (4-tap) at fractional [pos] (item 8: no linear interpolation). */
    fun interp(x: FloatArray, pos: Double): Float {
        val i = pos.toInt()
        val f = pos - i
        val p0: Double; val p1: Double; val p2: Double; val p3: Double
        if (i >= 1 && i + 2 < x.size) {
            p0 = x[i - 1].toDouble(); p1 = x[i].toDouble(); p2 = x[i + 1].toDouble(); p3 = x[i + 2].toDouble()
        } else {
            fun at(k: Int) = if (k < 0 || k >= x.size) 0.0 else x[k].toDouble()
            p0 = at(i - 1); p1 = at(i); p2 = at(i + 1); p3 = at(i + 2)
        }
        val v = p1 + 0.5 * f * (p2 - p0 + f * (2 * p0 - 5 * p1 + 4 * p2 - p3 + f * (3 * (p1 - p2) + p3 - p0)))
        return v.toFloat()
    }

    /** A take on its own at [rate] (the rep exhale, the Sound lab): resampled, at most [maxMs], faded. */
    fun oneShot(t: TakePcm, rate: Int, maxMs: Long = Long.MAX_VALUE): ShortArray {
        val step = t.rate.toDouble() / rate
        val n = min((t.pcm.size / step).toLong(), maxMs * rate / 1000).toInt().coerceAtLeast(0)
        val y = FloatArray(n) { interp(t.pcm, it * step) }
        val f = max(1, 30 * rate / 1000)
        for (k in 0 until min(f, n)) {
            val w = sin(PI / 2 * k / f).let { it * it }.toFloat()
            y[n - 1 - k] *= w
            if (k < f / 3) y[k] *= sin(PI / 2 * k / (f / 3)).let { it * it }.toFloat()
        }
        return toPcm(y)
    }

    // ------------------------------------------------------------------ levels

    /** A-weighting (IEC 61672 poles, bilinear without prewarp, 0 dB at 1 kHz): as process.py's a_weighting. */
    fun aWeighted(x: FloatArray, rate: Int): DoubleArray {
        fun pz(hz: Double): Double { val k = 2 * PI * hz / (2 * rate); return (1 - k) / (1 + k) }
        val p1 = pz(20.598997); val p2 = pz(107.65265); val p3 = pz(737.86223); val p4 = pz(12194.217)
        val secs = listOf(
            doubleArrayOf(1.0, -2.0, 1.0, 1.0, -2 * p1, p1 * p1),
            doubleArrayOf(1.0, -2.0, 1.0, 1.0, -2 * p4, p4 * p4),
            doubleArrayOf(1.0, 2.0, 1.0, 1.0, -(p2 + p3), p2 * p3),
        )
        // |H| at 1 kHz for the gain.
        val w = 2 * PI * 1000.0 / rate
        var hr = 1.0; var hi = 0.0
        for (s in secs) {
            val (nr, ni) = poly(s[0], s[1], s[2], w)
            val (dr, di) = poly(s[3], s[4], s[5], w)
            val den = dr * dr + di * di
            val qr = (nr * dr + ni * di) / den; val qi = (ni * dr - nr * di) / den
            val r = hr * qr - hi * qi; hi = hr * qi + hi * qr; hr = r
        }
        val g = 1.0 / sqrt(hr * hr + hi * hi)
        val y = DoubleArray(x.size) { x[it] * g }
        for (s in secs) {
            val b0 = s[0]; val b1 = s[1]; val b2 = s[2]; val a1 = s[4]; val a2 = s[5]
            var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
            for (i in y.indices) {
                val v = y[i]
                val r = b0 * v + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1; x1 = v; y2 = y1; y1 = r
                y[i] = r
            }
        }
        return y
    }

    private fun poly(c0: Double, c1: Double, c2: Double, w: Double): Pair<Double, Double> =
        Pair(c0 + c1 * cos(w) + c2 * cos(2 * w), -(c1 * sin(w) + c2 * sin(2 * w)))

    /** The A-weighted RMS of the loudest 400 ms of [x], dBFS. */
    fun loudestADb(x: FloatArray, rate: Int): Double {
        val y = aWeighted(x, rate)
        val w = max(1, rate * 400 / 1000)
        if (y.size <= w) return 20 * log10(max(sqrt(y.sumOf { it * it } / max(1, y.size)), 1e-12))
        var sum = 0.0
        for (i in 0 until w) sum += y[i] * y[i]
        var best = sum
        for (i in w until y.size) { sum += y[i] * y[i] - y[i - w] * y[i - w]; if (sum > best) best = sum }
        return 20 * log10(max(sqrt(max(0.0, best) / w), 1e-12))
    }

    private fun normalise(x: FloatArray, rate: Int): FloatArray {
        val level = loudestADb(x, rate)
        if (level < -200) return x
        var gain = 10.0.pow((TARGET_A_DB - level) / 20)
        var peak = 0f
        for (v in x) peak = max(peak, abs(v))
        val cap = 10.0.pow(PEAK_DB / 20)
        if (peak * gain > cap) gain = cap / peak
        val g = gain.toFloat()
        for (k in x.indices) x[k] *= g
        return x
    }

    private fun toPcm(x: FloatArray): ShortArray =
        ShortArray(x.size) { (x[it] * 32767f).roundToInt().coerceIn(-32768, 32767).toShort() }

    /** 16-bit PCM as floats in −1..1. */
    fun toFloat(pcm: ShortArray): FloatArray = FloatArray(pcm.size) { pcm[it] / 32768f }

    /**
     * Item 5, the same detector as process.py: 5 ms windows whose crest (peak over the median 5 ms RMS within
     * ±100 ms) is more than 3× the median crest there. Returns the windows' centres in ms.
     */
    fun transients(x: FloatArray, rate: Int, ratio: Double = 3.0): List<Double> {
        val w = max(1, rate * 5 / 1000)
        val h = max(1, w / 2)
        val rms = ArrayList<Double>(); val peaks = ArrayList<Double>(); val starts = ArrayList<Int>()
        var s = 0
        while (s + w <= x.size) {
            var sq = 0.0; var pk = 0.0
            for (k in s until s + w) { val v = x[k].toDouble(); sq += v * v; pk = max(pk, abs(v)) }
            rms += sqrt(sq / w); peaks += pk; starts += s
            s += h
        }
        val span = max(1, (0.1 * rate / h).toInt())
        fun local(v: List<Double>, i: Int): Double {
            val part = v.subList(max(0, i - span), min(v.size, i + span + 1)).sorted()
            return part[part.size / 2]
        }
        val crests = peaks.indices.map { i -> val m = local(rms, i); if (m > 1e-9) peaks[i] / m else 0.0 }
        val marks = ArrayList<Double>()
        for (i in crests.indices) {
            val med = local(crests, i)
            if (med > 0 && crests[i] > ratio * med) marks += (starts[i] + w / 2.0) * 1000.0 / rate
        }
        return marks
    }

    /** A tiny seeded generator (xorshift64), the same on every phone. */
    class Rng(seed: Long) {
        private var s = if (seed == 0L) 0x2545F4914F6CDD1DL else seed
        fun next(): Double {
            s = s xor (s shl 13); s = s xor (s ushr 7); s = s xor (s shl 17)
            return (s ushr 11).toDouble() / (1L shl 53).toDouble()
        }
        fun range(lo: Double, hi: Double) = lo + (hi - lo) * next()
    }

}
