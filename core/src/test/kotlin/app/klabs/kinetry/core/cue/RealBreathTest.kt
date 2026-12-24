package app.klabs.kinetry.core.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Real breath's renderer (critique B2, items 4–10): stretch quality, turns, loop, level, determinism. */
class RealBreathTest {
    companion object {
        const val SRC = 24_000

        /** A stationary noise take: Gaussian-ish noise (sum of 4 uniforms), 10 ms edges only. */
        fun flatTake(ms: Long, kind: BreathTake.Kind = BreathTake.Kind.IN, seed: Long = 5L, amp: Double = 0.05): TakePcm {
            val rng = RealBreath.Rng(seed)
            val n = (ms * SRC / 1000).toInt()
            val x = FloatArray(n) { ((rng.next() + rng.next() + rng.next() + rng.next() - 2.0) * amp * 1.7).toFloat() }
            // Breath's energy is mostly under ~6 kHz (research §1.3): two one-pole low-passes at about 4 kHz.
            val k = 1 - kotlin.math.exp(-2 * Math.PI * 4_000.0 / SRC)
            repeat(2) { var z = 0.0; for (i in 0 until n) { z += k * (x[i] - z); x[i] = (z * 1.6).toFloat() } }
            val f = SRC / 100
            for (k in 0 until f) { val w = (k.toFloat() / f); x[k] *= w; x[n - 1 - k] *= w }
            return TakePcm(BreathTake("t$seed-$ms", kind, BreathVoice.DEEPER, ms, ""), SRC, x)
        }

        /** A breath-like take: quick rise (150 ms), a gentle hold, a 300 ms decay to −24 dB, like the shipped cuts. */
        fun breathTake(ms: Long, kind: BreathTake.Kind, seed: Long): TakePcm {
            val t = flatTake(ms, kind, seed)
            val n = t.pcm.size
            for (i in 0 until n) {
                val ms0 = i * 1000.0 / SRC
                val g = when {
                    ms0 < 150 -> ms0 / 150
                    ms0 > ms - 300 -> 10.0.pow((-24.0 * (ms0 - (ms - 300)) / 300) / 20)
                    else -> 1.0 - 0.3 * (ms0 - 150) / ms
                }
                t.pcm[i] = (t.pcm[i] * g).toFloat()
            }
            return t
        }

        private fun Double.pow(e: Double) = Math.pow(this, e)

        val INS = listOf(breathTake(1_450, BreathTake.Kind.IN, 11), breathTake(1_550, BreathTake.Kind.IN, 12), breathTake(1_350, BreathTake.Kind.IN, 13))
        val OUTS = listOf(breathTake(2_750, BreathTake.Kind.OUT, 21), breathTake(2_800, BreathTake.Kind.OUT, 22), breathTake(2_700, BreathTake.Kind.OUT, 23))
    }

    private fun db(v: Double) = 20 * log10(max(v, 1e-12))

    private fun rmsDb(x: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += x[i].toDouble() * x[i]
        return db(sqrt(s / max(1, to - from)))
    }

    /** 50 ms RMS levels (dB) every 25 ms over [from, to). */
    private fun levels(x: FloatArray, rate: Int, from: Int, to: Int): List<Double> {
        val w = rate / 20; val h = rate / 40
        val out = ArrayList<Double>()
        var s = from
        while (s + w <= to) { out += rmsDb(x, s, s + w); s += h }
        return out
    }

    private fun sd(v: List<Double>): Double { val m = v.average(); return sqrt(v.sumOf { (it - m) * (it - m) } / v.size) }

    private fun hash(pcm: ShortArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val b = ByteArray(pcm.size * 2)
        for (i in pcm.indices) { b[2 * i] = pcm[i].toInt().toByte(); b[2 * i + 1] = (pcm[i].toInt() shr 8).toByte() }
        return md.digest(b).joinToString("") { "%02x".format(it) }.take(16)
    }

    @Test fun stretchKeepsTheNoiseSteadyAndTheLevel() {
        // Items 4/B2: ripple sd ≤ source + 0.2 dB and level within ±0.3 dB, at ×0.75, ×1.0, ×1.8, and the ×3 and
        // ×5.5 the shipped takes (~1.5 s in, ~2.75 s out) need at 4·6 and 8·8.
        val take = flatTake(2_000)
        val srcMid = levels(take.pcm, SRC, SRC * 3 / 10, take.pcm.size - SRC * 4 / 10)
        val srcSd = sd(srcMid)
        val srcLevel = rmsDb(take.pcm, SRC * 3 / 10, take.pcm.size - SRC * 4 / 10)
        for (factor in listOf(0.75, 1.0, 1.8, 3.0, 5.5)) {
            val rate = 48_000
            val n = (2.0 * factor * rate).toInt()
            val y = RealBreath.phase(take, n, rate)
            val from = (0.3 * rate).toInt(); val to = n - (0.4 * rate).toInt()
            val outSd = sd(levels(y, rate, from, to))
            assertTrue("×$factor ripple ${"%.2f".format(outSd)} vs source ${"%.2f".format(srcSd)}", outSd <= srcSd + 0.2)
            val level = rmsDb(y, from, to)
            assertEquals("×$factor level", srcLevel, level, 0.3)
        }
    }

    @Test fun phaseIsExactlyTheLengthAndSilentAtItsEdges() {
        for (n in listOf(48_000 * 3, 48_000 * 8 + 7, 24_000 * 10)) {
            val y = RealBreath.phase(INS[0], n, 48_000)
            assertEquals(n, y.size)
            assertEquals(0f, y[0], 0f)
            assertEquals(0f, y[n - 1], 1e-6f)
        }
    }

    @Test fun loopIsFourCyclesWithNoClickAtTurnsOrTheLoopPoint() {
        for (pace in listOf(BreathPace.of(3_000, 3_000), BreathPace.DEFAULT, BreathPace.of(8_000, 8_000))) {
            val rate = 48_000
            val k = RealBreath.cyclesFor(pace, rate)
            val pcm = RealBreath.render(pace, INS, OUTS, rate)
            val cycle = BreathSynth.samples(pace.cycleMs, rate)
            assertEquals("${pace.label()}", (k * cycle).toDouble(), pcm.size.toDouble(), 1.0)
            assertTrue(k in 2..4)
            val x = RealBreath.toFloat(pcm)
            val nIn = BreathSynth.samples(pace.inMs, rate)
            val turns = (0 until k).flatMap { c -> listOf(c * cycle, c * cycle + nIn) } + listOf(pcm.size)
            for (t in turns) {
                for (i in t - rate / 1000..t + rate / 1000) {
                    val a = x[Math.floorMod(i, x.size)]; val b = x[Math.floorMod(i - 1, x.size)]
                    assertTrue("${pace.label()} step at $i: ${abs(a - b)}", abs(a - b) < 0.01f) // −40 dBFS
                }
            }
        }
    }

    @Test fun fourCycleMemoryStaysUnderSixMegabytes() {
        for (rate in listOf(44_100, 48_000, 96_000)) for (inS in 3..8) for (outS in 3..10) {
            val pace = BreathPace.of(inS * 1000L, outS * 1000L)
            val bytes = 2L * RealBreath.cyclesFor(pace, rate) * BreathSynth.samples(pace.cycleMs, rate)
            assertTrue("$rate ${pace.label()}: $bytes", bytes <= RealBreath.MAX_LOOP_BYTES || RealBreath.cyclesFor(pace, rate) == 2)
        }
        assertEquals(4, RealBreath.cyclesFor(BreathPace.DEFAULT, 48_000))
    }

    /** Item 9: each phase reaches −10 dB re its peak within 350 ms, stays above −20 dB until ≥ 85 %, edges at the floor. */
    @Test fun everyPhaseIsAudibleFromItsTurnToNearTheNext() {
        // 8·10 is past the 16 s cycle cap (BreathPace.of makes it 8·8), so the longest phases are 8·8 and 6·10.
        for (pace in listOf(BreathPace.of(3_000, 3_000), BreathPace.DEFAULT, BreathPace.of(8_000, 8_000), BreathPace.of(6_000, 10_000))) {
            val rate = 48_000
            val x = RealBreath.toFloat(RealBreath.render(pace, INS, OUTS, rate))
            val cycle = BreathSynth.samples(pace.cycleMs, rate)
            val nIn = BreathSynth.samples(pace.inMs, rate)
            for (c in 0 until RealBreath.cyclesFor(pace, rate)) {
                for ((from, len) in listOf(c * cycle to nIn, c * cycle + nIn to cycle - nIn)) {
                    val env = ArrayList<Pair<Double, Double>>() // (fraction of the phase at window centre, dB)
                    val w = rate / 20; val h = rate / 100
                    var s = 0
                    while (s + w <= len) { env += ((s + w / 2.0) / len) to rmsDb(x, from + s, from + s + w); s += h }
                    val peak = env.maxOf { it.second }
                    val onset = env.first { it.second >= peak - 10 }.first * len * 1000 / rate
                    val last = env.last { it.second >= peak - 20 }.first
                    assertTrue("${pace.label()} c$c onset $onset ms", onset <= 350)
                    assertTrue("${pace.label()} c$c sustain to ${"%.2f".format(last)}", last >= 0.85)
                    val floor = 10.0.pow(peak / 20) * 10.0.pow(-60.0 / 20) * sqrt(2.0)
                    assertTrue(abs(x[from]) <= floor && abs(x[from + len - 1]) <= floor)
                }
            }
        }
    }

    private fun Double.pow(e: Double) = Math.pow(this, e)

    @Test fun aClickInTheMiddleIsNeverRepeated() {
        val take = flatTake(2_000, seed = 9L, amp = 0.02)
        val at = SRC // 1 s, the middle
        for (k in 0 until 6) take.pcm[at + k] += if (k % 2 == 0) 0.5f else -0.5f
        assertTrue(take.marks.any { abs(it - 1_000) < 10 })
        val rate = 48_000
        val y = RealBreath.phase(take, (2.0 * 1.8 * rate).toInt(), rate)
        val marks = RealBreath.transients(y, rate)
        val middle = marks.filter { it > 300 && it < y.size * 1000.0 / rate - 400 }
        assertTrue("clicks in the stretched middle: $middle", middle.isEmpty())
    }

    @Test fun takePickingKeepsTheStretchInRangeWhenItCan() {
        val short = flatTake(2_500, seed = 1); val long = flatTake(4_500, seed = 2)
        assertEquals(short, RealBreath.fitting(listOf(short, long), 3_000).first())
        assertEquals(long, RealBreath.fitting(listOf(short, long), 6_000).first())
        // Out of range on both: the closest one (long for a 10 s exhale).
        assertEquals(listOf(long), RealBreath.fitting(listOf(short, long), 10_000))
        // Several in range: all of them, for the round-robin.
        assertEquals(2, RealBreath.fitting(listOf(flatTake(2_600, seed = 3), flatTake(2_700, seed = 4)), 3_000).size)
    }

    @Test fun loopIsLevelledOnAirsWeightedLeq() {
        // Fix round 1 (UI S2): matched on the A-weighted Leq over the cycle, not only the loudest 400 ms, so Real breath
        // and Air sound equally loud over a whole breath on earphones (within 1 dB at every preset).
        val rate = 48_000
        for (pace in BreathPace.PRESETS) {
            val x = RealBreath.toFloat(RealBreath.render(pace, INS, OUTS, rate))
            val real = RealBreath.leqADb(x, 0, x.size, rate)
            assertEquals(pace.label(), RealBreath.TARGET_LEQ_A_DB, real, 1.0)
            val n = BreathSynth.samples(pace.cycleMs, rate)
            val air = RealBreath.toFloat(BreathSynth.render(pace, BreathStyle.AIR, rate))
            val airDb = RealBreath.leqADb(air, 0, n, rate)
            assertTrue("${pace.label()}: Air ${"%.2f".format(airDb)} vs Real ${"%.2f".format(real)}", abs(airDb - real) <= 1.0)
        }
    }

    @Test fun theTargetsAreAirsOwnLevels() {
        // TARGET_LEQ_A_DB is Air's cycle Leq at 4·6; SPEAKER_GAIN_DB lifts Real breath on the phone speaker to Air + tone's
        // speaker-weighted Leq (measured on the shipped takes' WAVs in fix round 1: within 1 dB at every preset).
        val rate = 48_000
        val n = BreathSynth.samples(BreathPace.DEFAULT.cycleMs, rate)
        val air = RealBreath.toFloat(BreathSynth.render(BreathPace.DEFAULT, BreathStyle.AIR, rate))
        assertEquals(RealBreath.TARGET_LEQ_A_DB, RealBreath.leqADb(air, 0, n, rate), 0.1)
        val tone = RealBreath.toFloat(BreathSynth.render(BreathPace.DEFAULT, BreathStyle.AIR_TONE, rate))
        val toneSpk = RealBreath.leqSpeakerDb(tone, 0, n, rate)
        assertTrue("Air + tone on the speaker ${"%.2f".format(toneSpk)}", toneSpk in -30.6..-29.8)
        assertTrue(RealBreath.SPEAKER_GAIN_DB in 0.0..3.0)
    }

    @Test fun streamedLeqMatchesTheArrayFilters() {
        val rate = 48_000
        val x = flatTake(3_000, seed = 9).pcm
        val y = RealBreath.aWeighted(x, 24_000)
        val ref = 10 * kotlin.math.log10(y.sumOf { it * it } / y.size)
        assertEquals(ref, RealBreath.leqADb(x, 0, x.size, 24_000), 0.01)
        // The speaker weighting only takes away (lows), never adds.
        assertTrue(RealBreath.leqSpeakerDb(x, 0, x.size, 24_000) <= RealBreath.leqADb(x, 0, x.size, 24_000))
        assertEquals(rate, 48_000)
    }

    @Test fun aFixedRenderIsAlwaysTheSameAndSeedsDiffer() {
        val a = RealBreath.render(BreathPace.DEFAULT, INS, OUTS, 48_000, seed = 3L)
        val b = RealBreath.render(BreathPace.DEFAULT, INS, OUTS, 48_000, seed = 3L)
        assertEquals(hash(a), hash(b))
        assertTrue(hash(a) != hash(RealBreath.render(BreathPace.DEFAULT, INS, OUTS, 48_000, seed = 4L)))
        // Pinned per (pace, seed, rate): a DSP change must re-pin on purpose.
        assertEquals(PIN_4_6_S3_48K, hash(a))
        assertEquals(PIN_3_3_S1_44K, hash(RealBreath.render(BreathPace.of(3_000, 3_000), INS, OUTS, 44_100, seed = 1L)))
    }

    @Test fun cyclesUseDifferentTakes() {
        // Round-robin (item 7): consecutive cycles of the loop are not the same samples.
        val rate = 48_000
        val pace = BreathPace.DEFAULT
        val x = RealBreath.render(pace, INS, OUTS, rate)
        val cycle = BreathSynth.samples(pace.cycleMs, rate)
        for (c in 1 until 4) {
            var same = 0
            for (i in 0 until cycle step 97) if (x[i] == x[c * cycle + i]) same++
            assertTrue(same < cycle / 97 / 4)
        }
    }

    /** Six takes per kind with the shipped lengths (BreathPins.TAKES), so the pools are today's. */
    private fun shipped(kind: BreathTake.Kind) = BreathPins.TAKES.filter { it.kind == kind }.mapIndexed { i, t -> breathTake(t.lengthMs, kind, 300L + 10 * kind.ordinal + i) }

    @Test fun theLoopRotatesTheShippedTakesAtEveryPreset() {
        // Code review M2t: the take ids per cycle, with the shipped lengths: ≥ 3 different inhales and exhales in a loop
        // at 4·6, 4·4 and 5·5, and across seeds (holds) every shipped take plays.
        val ins = shipped(BreathTake.Kind.IN)
        val outs = shipped(BreathTake.Kind.OUT)
        assertEquals(6, ins.size)
        assertEquals(6, outs.size)
        for (pace in listOf(BreathPace.DEFAULT, BreathPace.of(4_000, 4_000), BreathPace.of(5_000, 5_000), BreathPace.of(3_000, 3_000), BreathPace.of(8_000, 10_000))) {
            val plan = RealBreath.plan(pace, ins, outs, seed = 7L, cycles = 4)
            assertTrue("${pace.label()} inhales ${plan.map { it.inhale.take.id }}", plan.map { it.inhale.take.id }.toSet().size >= 3)
            assertTrue("${pace.label()} exhales ${plan.map { it.exhale.take.id }}", plan.map { it.exhale.take.id }.toSet().size >= 3)
            val heard = (1L..12L).flatMap { seed -> RealBreath.plan(pace, ins, outs, seed, 4).flatMap { listOf(it.inhale, it.exhale) } }
            val missing = (ins + outs).map { it.take.id }.toSet() - heard.map { it.take.id }.toSet()
            assertTrue("${pace.label()} never played: $missing", missing.isEmpty())
        }
    }

    @Test fun aTakeWithALongQuietEndStillFillsThePhase() {
        // Fix round 1 (item 9 with every take in rotation): like the shipped exhales, a 1.1 s breath and then 1.4 s
        // hovering at −21 dB. The weighted time map gives the quiet end little of the phase, so every phase from 3 s
        // to 10 s stays within 20 dB of its peak to ≥ 85 % (a plain linear map fails at 3–4 s: ~0.8).
        val t = breathTake(2_600, BreathTake.Kind.OUT, 91)
        val q = Math.pow(10.0, -21.0 / 20).toFloat()
        for (i in SRC * 1_100 / 1000 until t.pcm.size - SRC * 300 / 1000) t.pcm[i] *= q
        val rate = 48_000
        for (ms in listOf(3_000L, 4_000L, 6_000L, 10_000L)) {
            val n = (ms * rate / 1000).toInt()
            val y = RealBreath.phase(t, n, rate)
            val w = rate / 20; val h = rate / 100
            val env = ArrayList<Pair<Int, Double>>()
            var s = 0
            while (s + w <= n) {
                var e = 0.0
                for (i in s until s + w) e += y[i].toDouble() * y[i]
                env += (s + w / 2) to 10 * kotlin.math.log10(e / w + 1e-30)
                s += h
            }
            val peak = env.maxOf { it.second }
            val last = env.last { it.second >= peak - 20 }.first.toDouble() / n
            assertTrue("$ms ms: sustain $last", last >= 0.85)
        }
    }

    @Test fun aSlowStartIsSkippedSoTheTurnIsHeardEarly() {
        // Fix round 1 (S1): a take whose breath rises late loses its quiet lead-in (up to LEAD_KEEP_MS before the onset).
        val t = breathTake(1_500, BreathTake.Kind.IN, 77)
        for (i in 0 until SRC * 400 / 1000) t.pcm[i] *= 0.1f
        assertTrue("lead ${t.lead}", t.lead in SRC * 200 / 1000..SRC * 300 / 1000)
        assertEquals(0, breathTake(1_500, BreathTake.Kind.IN, 78).lead)
    }

    @Test fun rendersFastEnoughForALowEndPhone() {
        val rate = 48_000
        repeat(3) { RealBreath.render(BreathPace.DEFAULT, INS, OUTS, rate) } // warm up
        var best = Long.MAX_VALUE
        repeat(3) {
            val t0 = System.nanoTime()
            RealBreath.render(BreathPace.DEFAULT, INS, OUTS, rate)
            best = min(best, (System.nanoTime() - t0) / 1_000_000)
        }
        println("Real breath 4·6 ×4 at 48 kHz: $best ms")
        // B2's target is < 100 ms on a JVM box (fix round 1: ~50 ms here); 150 leaves room for a busy CI runner.
        assertTrue("render $best ms", best < 150)
    }

    @Test fun oneShotIsResampledAndFadedOut() {
        val t = breathTake(800, BreathTake.Kind.EXERT, 31)
        val y = RealBreath.oneShot(t, 48_000, maxMs = 600)
        assertEquals(48_000 * 600 / 1000, y.size)
        assertEquals(0, y.last().toInt())
    }

    @Test fun airWeightedLevelIsTheTakeTarget() {
        // process.py levels each take's loudest 400 ms to TARGET_A_DB, between Air (earphones) and Air + tone (speaker).
        for (style in listOf(BreathStyle.AIR, BreathStyle.AIR_TONE)) {
            val air = RealBreath.loudestADb(RealBreath.toFloat(BreathSynth.render(BreathPace.DEFAULT, style, 48_000)), 48_000)
            assertEquals("$style", RealBreath.TARGET_A_DB, air, 0.8)
        }
    }

    @Test fun aWeightingIsZeroAtOneKilohertz() {
        for (rate in listOf(24_000, 48_000)) {
            val tone = FloatArray(rate) { (0.5 * kotlin.math.sin(2 * Math.PI * 1000 * it / rate)).toFloat() }
            assertEquals(db(0.5 / sqrt(2.0)), RealBreath.loudestADb(tone, rate), 0.1)
        }
    }
}

const val PIN_4_6_S3_48K = "05d6db4eb87e3316"
const val PIN_3_3_S1_44K = "604913b7a5886f6b"
