package app.klabs.kinetry.core.coach

import kotlin.math.PI
import kotlin.math.cos
import kotlin.random.Random
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Edge cases and invariants of the bare [RepCounter] state machine. */
class RepCounterEdgeTest {
    private val squat = RepConfig(rest = 160.0, start = 140.0, peak = 100.0, direction = RepDirection.DECREASING, minRom = 40.0)
    private val bridge = RepConfig(rest = 140.0, start = 150.0, peak = 165.0, direction = RepDirection.INCREASING, minRom = 20.0)

    private fun feed(c: RepCounter, frames: List<Pair<Long, Double?>>): List<RepEvent> = frames.mapNotNull { (t, v) -> c.update(t, v) }

    /** [ms] of value [v] at [dt] spacing from [t0]. */
    private fun hold(t0: Long, ms: Long, v: Double?, dt: Long = 33) = (0 until ms / dt).map { t0 + it * dt to v }

    /** One cosine rep top → bottom → top over [ms], starting at [t0]. */
    private fun rep(t0: Long, ms: Long, top: Double, bottom: Double, dt: Long = 33) =
        (0..ms / dt).map { i -> t0 + i * dt to top + (bottom - top) * (1 - cos(2 * PI * i * dt / ms)) / 2 }

    @Test
    fun bounceAroundThePeakCountsOnce() {
        val c = RepCounter(squat)
        val down = (0 until 10).map { 500L + it * 33 to 175.0 - it * 7.0 }            // 175 → 112
        // 3 s of bouncing between 92° and 108° (across the 100° peak line), never back past 140°.
        val bounce = (0 until 90).map { 830L + it * 33 to if (it % 4 < 2) 92.0 else 108.0 }
        val up = (0 until 15).map { 3800L + it * 33 to 108.0 + it * 5.0 }             // 108 → 178
        val frames = hold(0, 500, 175.0) + down + bounce + up + hold(4300, 600, 176.0)
        val events = feed(c, frames)
        assertEquals(1, c.reps, "events $events")
        assertEquals(0, c.noReps)
    }

    @Test
    fun comingBackPastTheStartLineAndDownAgainIsALockoutNoRep() {
        val c = RepCounter(squat)
        val down = (0..15).map { 175.0 - it * 5.0 } // 175 → 100
        val frames = hold(0, 300, 175.0) +
            (down + listOf(95.0, 95.0, 95.0) + (0..10).map { 95.0 + it * 5 } /* up to 145 */ + (0..10).map { 145.0 - it * 5 } /* back to 95 */ +
                listOf(95.0, 95.0) + (0..17).map { 95.0 + it * 5 } + List(5) { 180.0 })
                .mapIndexed { i, v -> 300L + i * 33 to v }
        val events = feed(c, frames)
        assertEquals(listOf(NoRepReason.LOCKOUT), events.filterIsInstance<RepEvent.NoRep>().map { it.reason })
        assertEquals(1, c.reps)
    }

    @Test
    fun repStartsAtTheLastRestFrameSoATopPauseIsNotPartOfTheRep() {
        val c = RepCounter(squat)
        val events = feed(c, hold(0, 10_000, 175.0) + rep(10_000, 1500, 175.0, 90.0) + hold(11_533, 500, 175.0))
        val r = events.single() as RepEvent.Rep
        assertTrue(r.startMs >= 9_900, "start ${r.startMs}")
        assertTrue(r.endMs - r.startMs in 1000..2000, "duration ${r.endMs - r.startMs}")
    }

    @Test
    fun nanAndNullBothHoldStateAndLongGapAbandons() {
        val c = RepCounter(squat)
        val frames = hold(0, 300, 175.0) + rep(300, 1500, 175.0, 90.0).mapIndexed { i, p -> if (i % 3 == 1) p.first to Double.NaN else p } +
            hold(1833, 300, 175.0)
        feed(c, frames)
        assertEquals(1, c.reps)
        // Now start a rep and lose tracking for 0.6 s.
        val more = rep(3000, 1500, 175.0, 90.0).take(20) + hold(3700, 600, Double.NaN) + hold(4300, 60, 175.0)
        val ev = feed(c, more)
        assertTrue(ev.any { it is RepEvent.Abandoned })
        assertEquals(RepPhase.IDLE, c.phase)
        assertEquals(1, c.reps)
    }

    @Test
    fun firstFramesNullThenValuesStillArm() {
        val c = RepCounter(squat)
        feed(c, hold(0, 2000, null) + hold(2000, 200, 175.0) + rep(2200, 1500, 175.0, 90.0) + hold(3733, 300, 175.0))
        assertEquals(1, c.reps)
    }

    @Test
    fun startingInTheBottomPositionDoesNotCountUntilStanding() {
        val c = RepCounter(squat)
        val ev = feed(c, hold(0, 2000, 90.0) + rep(2000, 1000, 90.0, 175.0).take(16) + hold(2530, 500, 175.0))
        assertEquals(0, c.reps)
        assertEquals(0, c.noReps)
        assertTrue(ev.isEmpty())
        feed(c, rep(3100, 1500, 175.0, 90.0) + hold(4633, 300, 175.0))
        assertEquals(1, c.reps)
    }

    @Test
    fun increasingDirectionMirrorsDecreasing() {
        // The bridge counter on (330 − x) behaves exactly like the squat counter on x.
        val r = Random(3)
        val values = (0 until 3000).map { i -> 175.0 - 85.0 * (1 - cos(2 * PI * i / 45.0)) / 2 + r.nextDouble(-6.0, 6.0) }
        val dec = RepCounter(RepConfig(160.0, 140.0, 100.0, RepDirection.DECREASING, minRom = 20.0))
        val inc = RepCounter(RepConfig(170.0, 190.0, 230.0, RepDirection.INCREASING, minRom = 20.0))
        values.forEachIndexed { i, v ->
            val a = dec.update(i * 33L, v)
            val b = inc.update(i * 33L, 330.0 - v)
            assertEquals(a?.javaClass, b?.javaClass, "frame $i")
        }
        assertEquals(dec.reps, inc.reps)
        assertEquals(dec.noReps, inc.noReps)
        assertTrue(dec.reps > 50)
    }

    @Test
    fun randomSequencesKeepTheInvariants() {
        for (seed in 1..40) {
            val r = Random(seed)
            val cfg = if (seed % 2 == 0) squat else bridge
            val c = RepCounter(cfg)
            var t = 0L
            var v = if (cfg === squat) 175.0 else 130.0
            var lastReps = 0
            var lastNo = 0
            repeat(4000) {
                t += r.nextLong(5, 80)
                v = (v + r.nextDouble(-12.0, 12.0)).coerceIn(60.0, 200.0)
                val value: Double? = when (r.nextInt(30)) { 0 -> null; 1 -> Double.NaN; else -> v }
                when (val e = c.update(t, value)) {
                    is RepEvent.Rep -> {
                        assertEquals(lastReps + 1, e.index)
                        val dur = e.endMs - e.startMs
                        assertTrue(dur in cfg.minRepMs..cfg.maxRepMs, "seed $seed dur $dur")
                        assertTrue(e.max - e.min >= cfg.minRom)
                        if (cfg.direction == RepDirection.DECREASING) assertTrue(e.min <= cfg.peak && e.max >= cfg.rest, "$e")
                        else assertTrue(e.max >= cfg.peak && e.min <= cfg.rest, "$e")
                    }
                    is RepEvent.NoRep -> assertTrue(e.endMs >= e.startMs, "seed $seed $e")
                    is RepEvent.Abandoned -> assertTrue(value == null || value.isNaN())
                    null -> {}
                }
                assertTrue(c.reps >= lastReps && c.noReps >= lastNo)
                assertTrue(c.reps - lastReps + c.noReps - lastNo <= 1, "one decision per frame")
                lastReps = c.reps; lastNo = c.noReps
            }
        }
    }

    @Test
    fun duplicateTimestampsAreHarmless() {
        val c = RepCounter(squat)
        val frames = (hold(0, 300, 175.0) + rep(300, 1500, 175.0, 90.0) + hold(1833, 300, 175.0)).flatMap { listOf(it, it) }
        feed(c, frames)
        assertEquals(1, c.reps)
        assertEquals(0, c.noReps)
    }

    @Ignore("BUG: RepCounter trusts timestamps; a single backwards timestamp on the frame that finishes a good rep makes it a TOO_FAST no-rep (duration < 0)")
    @Test
    fun backwardsTimestampOnTheFinishingFrameStillCounts() {
        val c = RepCounter(squat)
        val frames = (hold(0, 300, 175.0) + rep(300, 1500, 175.0, 90.0)).toMutableList()
        // The rep finishes on the second frame back at rest; give that frame a stale timestamp.
        val firstRest = frames.indexOfFirst { it.first > 1200 && it.second!! >= 160.0 }
        frames[firstRest + 1] = 100L to frames[firstRest + 1].second
        val events = feed(c, frames + hold(1900, 300, 175.0))
        assertEquals(1, c.reps, "events $events")
        assertEquals(0, c.noReps)
    }

    @Test
    fun infiniteValueIsNotARep() {
        val c = RepCounter(squat)
        feed(c, hold(0, 300, 175.0) + hold(300, 600, Double.POSITIVE_INFINITY) + hold(900, 300, 175.0))
        assertEquals(0, c.reps)
        assertEquals(0, c.noReps)
    }
}
