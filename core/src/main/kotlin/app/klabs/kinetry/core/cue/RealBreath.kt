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

    /**
     * Fix round 1 (UI S1, tester T2): samples of quiet lead-in the renderer skips, so the breath rises within
     * [RealBreath.LEAD_KEEP_MS] of the turn. CI already cuts the shipped takes there (≈ 0 for them); this guards any
     * take that comes with a slow start.
     */
    val lead: Int by lazy { RealBreath.leadIn(pcm, rate) }

    /** The middle's time-map weights per 10 ms after [lead] ([RealBreath.weights]). */
    val weights: DoubleArray by lazy { RealBreath.weights(pcm, rate, lead) }

    /** The length the renderer uses (after [lead]). */
    val usedMs: Long get() = (pcm.size - lead) * 1000L / rate
}

/** The takes playing in each cycle of a loop (inhale, exhale): [RealBreath.plan]. */
data class BreathCycle(val inhale: TakePcm, val exhale: TakePcm)

/**
 * The "Real breath" bed (reviews/real-breath-critique.md items 4–10, step B2): recorded CC0 takes, fitted to any
 * pace on the phone. Pure Kotlin, no Android, seeded: the same takes, pace, rate and seed give the same samples.
 *
 * - Each phase (inhale, exhale) is one take. The pool for a phase is every take whose stretch factor is in
 *   0.75–1.8 ([fitting]); when fewer than [MIN_POOL] are, the pool also takes the closest ones outside it (every take
 *   within [POOL_SPREAD] of the closest), so the loop still rotates several takes at the default pace with today's
 *   short calm takes (code review M2, UI M1). Item 9 wins over the 1.8 cap: the phase is always filled.
 * - The take's first [ATTACK_MS] and last [TAIL_MS] (after its quiet [TakePcm.lead]) are copied as they are
 *   (resampled); the middle is a granular noise stretch: sqrt-Hann grains at 50 % overlap (power-complementary, so
 *   uncorrelated grains keep the level: item 4), [GRAIN_MS] (±[JITTER_MS]) up to a middle stretch of ×1.8 and
 *   [LONG_GRAIN_MS] (±[LONG_JITTER_MS]) above it (code review S8: longer grains smear a slowed breath less), read
 *   around a pointer that follows the time map (weighted: stretches of the take under [QUIET_DB] get [QUIET_WEIGHT] of
 *   the time a loud stretch gets, so a take's quiet end never eats the phase: item 9 with every take), with a 4-tap Catmull-Rom interpolator at srcRate/outRate (resample +
 *   stretch in one pass: item 8). No new envelope on top of the take's own, only the edges' 10 ms fades.
 * - [render] makes [cyclesFor] cycles (4 normally) as one loop; [seed] shuffles the pools, so each seed (each hold,
 *   in SessionAudio) plays another set and order of takes, and every take gets played; ±1 dB and ±2 % rate per cycle
 *   (item 7).
 * - The loop is levelled on the A-weighted Leq of its first cycle ([TARGET_LEQ_A_DB], Air's own; fix round 1, UI
 *   S2), measured with streaming float filters (no whole-loop pass: code review S7); peak at most −1 dBFS. On the
 *   phone speaker SessionAudio adds [SPEAKER_GAIN_DB], so it matches Air + tone there.
 */
object RealBreath {
    /** The A-weighted level of Air's loudest 400 ms (dBFS RMS): what tools/sounds/breath/process.py levels each take to. */
    const val TARGET_A_DB = -26.6

    /**
     * The loop's level: the A-weighted Leq of a cycle, dBFS (fix round 1, UI S2). Air's own cycle Leq at 4·6, so on
     * earphones Real breath and Air sound equally loud over a whole breath, not only at their loudest.
     */
    const val TARGET_LEQ_A_DB = -31.5

    /**
     * Added on the phone speaker (SessionAudio), so Real breath's speaker-weighted Leq matches Air + tone's, the sound
     * speaker users had in release 13 and the fallback they'd hear (UI S2): measured by RealBreathLevelTest.
     */
    const val SPEAKER_GAIN_DB = 1.6
    const val PEAK_DB = -1.0
    const val ATTACK_MS = 250
    const val TAIL_MS = 350
    const val GRAIN_MS = 60
    const val JITTER_MS = 30
    const val LONG_GRAIN_MS = 90
    const val LONG_JITTER_MS = 45
    const val EDGE_FADE_MS = 10
    const val CROSS_MS = 40

    /** A take's breath should reach −10 dB re its peak this soon (CI's take check); quieter lead-in before that is skipped (S1). */
    const val LEAD_KEEP_MS = 150

    /** The weighted time map (item 9): a take's stretches quieter than this re its loudest 50 ms get [QUIET_WEIGHT]. */
    const val QUIET_DB = -18.0
    const val QUIET_WEIGHT = 0.1

    /** The stretch range a take should stay in (item 6). */
    const val MIN_FACTOR = 0.75
    const val MAX_FACTOR = 1.8

    /** At least this many takes per phase in the rotation (M2), from outside 0.75–1.8 when needed. */
    const val MIN_POOL = 3

    /** Outside 0.75–1.8: every take whose overshoot is within this (log) of the closest one joins the pool. */
    val POOL_SPREAD = ln(1.25)

    /** Real breath sits in the speech band: speech ducks it 12 dB (Air 8 dB): item 11. */
    const val DUCK_DB = 12.0

    /** Round-robin cycles per loop (item 7), fewer (down to 1) when the loop would pass [MAX_LOOP_BYTES]. */
    const val LOOP_CYCLES = 4
    const val MAX_LOOP_BYTES = 6_000_000L

    /** Item 5: a grain never reads within this of a mark. */
    const val CLICK_GUARD_MS = 20.0

    /** The session track's rate on a phone whose output runs at [device] Hz: at most 48 kHz (memory: N1/N3, T6). */
    const val MAX_RATE = 48_000
    fun rateFor(device: Int): Int = min(device, MAX_RATE)

    /** How many cycles one loop holds at [rate]: 4, or fewer (at least 1) to keep the loop ≤ 6 MB (N1, T6). */
    fun cyclesFor(pace: BreathPace, rate: Int): Int {
        val bytes = 2L * BreathSynth.samples(pace.cycleMs, rate)
        return (MAX_LOOP_BYTES / max(1L, bytes)).toInt().coerceIn(1, LOOP_CYCLES)
    }

    /**
     * The takes that may play a [phaseMs] phase, best first: those within [MIN_FACTOR]..[MAX_FACTOR] (nearest 1.15 on
     * a log scale); with fewer than [MIN_POOL] of them, also the closest ones outside it (within [POOL_SPREAD] of the
     * closest), so the loop rotates them.
     */
    fun fitting(takes: List<TakePcm>, phaseMs: Long): List<TakePcm> {
        if (takes.isEmpty()) return emptyList()
        val ideal = ln(1.15)
        fun factor(t: TakePcm) = phaseMs.toDouble() / max(1L, t.usedMs)
        val (inside, out) = takes.partition { factor(it) in MIN_FACTOR..MAX_FACTOR }
        val inRange = inside.sortedBy { abs(ln(factor(it)) - ideal) }
        if (inRange.size >= MIN_POOL || out.isEmpty()) return inRange
        val outside = { t: TakePcm -> val f = factor(t); if (f > MAX_FACTOR) ln(f / MAX_FACTOR) else ln(MIN_FACTOR / f) }
        val sorted = out.sortedBy(outside)
        val best = outside(sorted.first())
        return inRange + sorted.filter { outside(it) <= best + POOL_SPREAD + 1e-9 }
    }

    /** Which takes play in each of [cycles] cycles for [seed]: the pools shuffled by the seed, then in turn. */
    fun plan(pace: BreathPace, ins: List<TakePcm>, outs: List<TakePcm>, seed: Long, cycles: Int): List<BreathCycle> {
        require(ins.isNotEmpty() && outs.isNotEmpty()) { "Real breath needs an inhale and an exhale take" }
        val order = Rng(mix(seed xor ORDER_SALT))
        val inPool = shuffled(fitting(ins, pace.inMs), order)
        val outPool = shuffled(fitting(outs, pace.outMs), order)
        return List(cycles) { c -> BreathCycle(inPool[c % inPool.size], outPool[c % outPool.size]) }
    }

    private fun <T> shuffled(x: List<T>, rng: Rng): List<T> {
        val a = x.toMutableList()
        for (i in a.size - 1 downTo 1) {
            val j = (rng.next() * (i + 1)).toInt().coerceAtMost(i)
            val t = a[i]; a[i] = a[j]; a[j] = t
        }
        return a
    }

    /** The loop: [cyclesFor] cycles of [pace] at [rate], inhales from [ins], exhales from [outs]. */
    fun render(pace: BreathPace, ins: List<TakePcm>, outs: List<TakePcm>, rate: Int, seed: Long = 1L, cycles: Int = cyclesFor(pace, rate)): ShortArray {
        val takes = plan(pace, ins, outs, seed, cycles)
        val nCycle = BreathSynth.samples(pace.cycleMs, rate)
        val nIn = BreathSynth.samples(pace.inMs, rate).coerceAtMost(nCycle)
        val out = FloatArray(nCycle * cycles)
        val rng = Rng(seed)
        val gains = FloatArray(cycles)
        for (c in 0 until cycles) {
            val gain = 10.0.pow(rng.range(-1.0, 1.0) / 20).toFloat()
            val speed = 1.0 + rng.range(-0.02, 0.02)
            phase(takes[c].inhale, nIn, rate, speed, rng, out, c * nCycle)
            phase(takes[c].exhale, nCycle - nIn, rate, speed, rng, out, c * nCycle + nIn)
            gains[c] = gain
        }
        // Level on cycle 0 before the per-cycle gains (so its ±1 dB doesn't move the target), then apply both.
        val level = leqADb(out, 0, nCycle, rate)
        var g = if (level < -200) 1.0 else 10.0.pow((TARGET_LEQ_A_DB - level) / 20)
        var peak = 0f
        for (c in 0 until cycles) {
            var p = 0f
            for (k in c * nCycle until (c + 1) * nCycle) p = max(p, abs(out[k]))
            peak = max(peak, p * gains[c])
        }
        val cap = 10.0.pow(PEAK_DB / 20)
        if (peak * g > cap) g = cap / peak
        val pcm = ShortArray(out.size)
        for (c in 0 until cycles) {
            val gc = (g * gains[c]).toFloat() * 32767f
            for (k in c * nCycle until (c + 1) * nCycle) pcm[k] = (out[k] * gc).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return pcm
    }

    /** One take fitted to exactly [n] samples at [rate]: attack and tail as they are, the middle stretched. */
    fun phase(t: TakePcm, n: Int, rate: Int, speed: Double = 1.0, rng: Rng = Rng(1L)): FloatArray {
        val out = FloatArray(max(0, n))
        phase(t, n, rate, speed, rng, out, 0)
        return out
    }

    /** As [phase], written into [dst] from [at] (no per-phase arrays beyond the grains' own). */
    fun phase(t: TakePcm, n: Int, rate: Int, speed: Double, rng: Rng, dst: FloatArray, at: Int) {
        if (n <= 0) return
        val pcm = t.pcm
        val base = t.lead.toDouble()
        val step = t.rate.toDouble() / rate * speed // source samples per output sample (in time, at speed)
        val srcLen = (pcm.size - t.lead).toDouble()
        // The ends, in output samples, shrunk on a short phase or take so the middle always exists.
        var a = ATTACK_MS * rate / 1000.0
        var b = TAIL_MS * rate / 1000.0
        val srcEnds = (a + b) * step
        val shrink = min(1.0, min(0.5 * n / (a + b), 0.5 * srcLen / max(1.0, srcEnds)))
        a *= shrink; b *= shrink
        val midOut = n - a - b
        val midSrc = srcLen - (a + b) * step
        val slope = midSrc / midOut // source samples per output sample in the middle
        val stretch = step / max(1e-9, slope)
        // The middle's time map is weighted (fix round 1, item 9): quiet stretches of the take (under −18 dB re its
        // loudest 50 ms) get [QUIET_WEIGHT] of the output time a loud stretch gets, so the breath's body fills the
        // phase and the turn stays audible to ≥ 85 % with every shipped take, not only the loudest ones.
        val w = t.weights
        val wStep = t.rate / 100.0 // the weights' 10 ms frames, in source samples
        val m0 = a * step; val m1 = srcLen - b * step
        val c0 = cum(w, m0 / wStep); val c1 = cum(w, m1 / wStep)
        fun map(j: Double): Double = when {
            j < a -> j * step
            j < n - b -> if (c1 - c0 <= 1e-9) m0 + (j - a) * slope else uncum(w, c0 + (j - a) / midOut * (c1 - c0)) * wStep
            else -> srcLen - (n - j) * step
        }
        val cross = CROSS_MS * rate / 1000.0
        val fadeIn0 = a - cross / 2; val fadeIn1 = a + cross / 2
        val fadeOut0 = n - b - cross / 2; val fadeOut1 = n - b + cross / 2
        // The granular middle, from a little before a − cross/2 to a little after n − b + cross/2, into dst.
        val long = stretch > MAX_FACTOR
        val grain = max(8, (if (long) LONG_GRAIN_MS else GRAIN_MS) * rate / 1000)
        val hop = grain / 2
        val jitter = (if (long) LONG_JITTER_MS else JITTER_MS) * t.rate / 1000.0
        val readLen = grain * step
        val guard = CLICK_GUARD_MS * t.rate / 1000.0
        val marks = t.marks.map { it * t.rate / 1000.0 - base }
        val window = windowFor(grain)
        val g0 = max(0, fadeIn0.toInt() - 1)
        val g1 = min(n, fadeOut1.toInt() + 2)
        var start = (fadeIn0 - grain).toInt()
        val stop = (fadeOut1 + grain).toInt()
        val maxFrom = max(1.0, srcLen - readLen - 3)
        while (start < stop) {
            val centre = (start + grain / 2).toDouble().coerceIn(0.0, n.toDouble())
            var from = map(centre) - readLen / 2 + rng.range(-jitter, jitter)
            from = from.coerceIn(1.0, maxFrom)
            // Item 5: move a grain off a click (try the other side of the jitter window, then the nearest clean spot).
            if (marks.isNotEmpty() && marks.any { m -> m in from - guard..from + readLen + guard }) {
                val clean = candidatesAround(from, jitter * 3, readLen, guard, marks, srcLen)
                if (clean != null) from = clean
            }
            val u0 = max(max(0, -start), g0 - start); val u1 = min(grain, g1 - start)
            var pos = base + from + u0 * step
            for (u in u0 until u1) {
                dst[at + start + u] += window[u] * interpF(pcm, pos)
                pos += step
            }
            start += hop
        }
        // Blend in place: direct at the ends, granular in the middle, equal-power crossfades of [cross].
        val headEnd = min(n, kotlin.math.ceil(fadeIn1).toInt())
        for (j in 0 until headEnd) {
            val d = interpF(pcm, base + j * step)
            val g = if (j < fadeIn0) 0.0 else sin(PI / 2 * (j - fadeIn0) / cross)
            dst[at + j] = (dst[at + j] * g + d * sqrt(max(0.0, 1 - g * g))).toFloat()
        }
        val tailStart = max(headEnd, fadeOut0.toInt().coerceAtLeast(0))
        for (j in tailStart until n) {
            val d = interpF(pcm, base + srcLen - (n - j) * step)
            val g = if (j >= fadeOut1) 0.0 else if (j < fadeOut0) 1.0 else cos(PI / 2 * (j - fadeOut0) / cross)
            dst[at + j] = (dst[at + j] * g + d * sqrt(max(0.0, 1 - g * g))).toFloat()
        }
        // The edges: 10 ms raised-cosine fades, exact zeros at the turns.
        val f = max(1, EDGE_FADE_MS * rate / 1000)
        for (k in 0 until min(f, n)) {
            val w = sin(PI / 2 * k / f).let { it * it }.toFloat()
            dst[at + k] *= w
            dst[at + n - 1 - k] *= w
        }
    }

    private val windows = java.util.concurrent.ConcurrentHashMap<Int, FloatArray>()
    private fun windowFor(grain: Int) = windows.getOrPut(grain) { FloatArray(grain) { sin(PI * (it + 0.5) / grain).toFloat() } }

    /** Catmull-Rom in float, as [interp] (the renderer's hot loop). */
    private fun interpF(x: FloatArray, pos: Double): Float {
        val i = pos.toInt()
        if (i < 1 || i + 2 >= x.size) return interp(x, pos)
        val f = (pos - i).toFloat()
        val p0 = x[i - 1]; val p1 = x[i]; val p2 = x[i + 1]; val p3 = x[i + 2]
        return p1 + 0.5f * f * (p2 - p0 + f * (2f * p0 - 5f * p1 + 4f * p2 - p3 + f * (3f * (p1 - p2) + p3 - p0)))
    }

    /** Cumulative weight of [w] (per-frame weights) up to fractional frame [f]. */
    private fun cum(w: DoubleArray, f: Double): Double {
        if (f <= 0) return 0.0
        val i = f.toInt().coerceAtMost(w.size - 1)
        var s = 0.0
        for (k in 0 until i) s += w[k]
        return s + w[i] * (f - i).coerceAtMost(1.0) + (if (f > w.size) f - w.size else 0.0)
    }

    /** The fractional frame where the cumulative weight of [w] reaches [c] (inverse of [cum]). */
    private fun uncum(w: DoubleArray, c: Double): Double {
        var s = 0.0
        for (k in w.indices) {
            if (s + w[k] >= c) return k + (c - s) / w[k]
            s += w[k]
        }
        return w.size + (c - s)
    }

    /**
     * The middle's time-map weights per 10 ms frame (after the lead): 1 where the take is within [QUIET_DB] of its
     * loudest 50 ms, [QUIET_WEIGHT] where it is quieter.
     */
    fun weights(x: FloatArray, rate: Int, lead: Int): DoubleArray {
        val f = max(1, rate / 100)
        val frames = max(1, (x.size - lead) / f)
        val e = DoubleArray(frames) { k -> var sum = 0.0; for (i in lead + k * f until min(x.size, lead + (k + 1) * f)) sum += x[i].toDouble() * x[i]; sum }
        // 50 ms windows (5 frames) for the level, as the checks measure it.
        val lv = DoubleArray(frames) { k -> var sum = 0.0; for (i in max(0, k - 2)..min(frames - 1, k + 2)) sum += e[i]; sum }
        val peak = lv.max()
        if (peak <= 0) return DoubleArray(frames) { 1.0 }
        val floor = peak * 10.0.pow(QUIET_DB / 10)
        return DoubleArray(frames) { k -> if (lv[k] >= floor) 1.0 else QUIET_WEIGHT }
    }

    /**
     * Samples of quiet lead-in before (onset − [LEAD_KEEP_MS]), onset as process.py measures it: the centre of the
     * first 50 ms window (10 ms hop) at −10 dB re the loudest window.
     */
    fun leadIn(x: FloatArray, rate: Int): Int {
        val w = max(1, rate / 20)
        val h = max(1, rate / 100)
        if (x.size < 2 * w) return 0
        val e = ArrayList<Double>()
        var s = 0
        while (s + w <= x.size) {
            var sum = 0.0
            for (k in s until s + w) sum += x[k].toDouble() * x[k]
            e += sum
            s += h
        }
        val peak = e.max()
        if (peak <= 0) return 0
        val onset = e.indexOfFirst { it >= peak * 0.1 } * h + w / 2
        return (onset - LEAD_KEEP_MS * rate / 1000).coerceIn(0, x.size / 3)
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
        val (secs, g) = aWeighting(rate)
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

    private fun toPcm(x: FloatArray): ShortArray =
        ShortArray(x.size) { (x[it] * 32767f).roundToInt().coerceIn(-32768, 32767).toShort() }

    /**
     * The A-weighted Leq (dBFS RMS) of [x] from [from] for [n] samples: the same filters as [aWeighted], streamed in
     * float, no arrays (code review S7).
     */
    fun leqADb(x: FloatArray, from: Int, n: Int, rate: Int): Double = leqDb(x, from, n, rate, speaker = false)

    /**
     * As [leqADb] after a phone-speaker roll-off (two 2nd-order Butterworth high-passes at 400 Hz): how loud a bed is
     * on a phone speaker (UI critique S2's weighting).
     */
    fun leqSpeakerDb(x: FloatArray, from: Int, n: Int, rate: Int): Double = leqDb(x, from, n, rate, speaker = true)

    private fun leqDb(x: FloatArray, from: Int, n: Int, rate: Int, speaker: Boolean): Double {
        val secs = ArrayList<DoubleArray>()
        if (speaker) {
            val w = 2 * PI * 400.0 / rate; val al = sin(w) / (2 / sqrt(2.0)); val c = cos(w); val a0 = 1 + al
            val hp = doubleArrayOf((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, 1.0, -2 * c / a0, (1 - al) / a0)
            secs += hp; secs += hp
        }
        val (aSecs, g) = aWeighting(rate)
        secs.addAll(aSecs)
        val st = DoubleArray(secs.size * 4)
        var sum = 0.0
        for (i in from until from + n) {
            var v = x[i] * g
            for ((k, s) in secs.withIndex()) {
                val o = k * 4
                val r = s[0] * v + s[1] * st[o] + s[2] * st[o + 1] - s[4] * st[o + 2] - s[5] * st[o + 3]
                st[o + 1] = st[o]; st[o] = v; st[o + 3] = st[o + 2]; st[o + 2] = r
                v = r
            }
            sum += v * v
        }
        return 10 * log10(max(sum / max(1, n), 1e-24))
    }

    /** The A-weighting biquads (b0, b1, b2, 1, a1, a2) and the gain for 0 dB at 1 kHz. */
    private fun aWeighting(rate: Int): Pair<List<DoubleArray>, Double> {
        fun pz(hz: Double): Double { val k = 2 * PI * hz / (2 * rate); return (1 - k) / (1 + k) }
        val p1 = pz(20.598997); val p2 = pz(107.65265); val p3 = pz(737.86223); val p4 = pz(12194.217)
        val secs = listOf(
            doubleArrayOf(1.0, -2.0, 1.0, 1.0, -2 * p1, p1 * p1),
            doubleArrayOf(1.0, -2.0, 1.0, 1.0, -2 * p4, p4 * p4),
            doubleArrayOf(1.0, 2.0, 1.0, 1.0, -(p2 + p3), p2 * p3),
        )
        val w = 2 * PI * 1000.0 / rate
        var hr = 1.0; var hi = 0.0
        for (s in secs) {
            val (nr, ni) = poly(s[0], s[1], s[2], w)
            val (dr, di) = poly(s[3], s[4], s[5], w)
            val den = dr * dr + di * di
            val qr = (nr * dr + ni * di) / den; val qi = (ni * dr - nr * di) / den
            val r = hr * qr - hi * qi; hi = hr * qi + hi * qr; hr = r
        }
        return secs to 1.0 / sqrt(hr * hr + hi * hi)
    }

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

    private const val ORDER_SALT = 0x5DEECE66DL

    /** SplitMix64's finaliser: nearby seeds (hold 1, 2, 3…) give unrelated take orders. */
    private fun mix(z0: Long): Long {
        var z = z0 + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

}
