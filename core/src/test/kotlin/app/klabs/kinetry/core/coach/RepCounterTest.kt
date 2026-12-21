package app.klabs.kinetry.core.coach

import kotlin.math.PI
import kotlin.math.cos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RepCounterTest {
    private val squat = RepConfig(rest = 160.0, start = 140.0, peak = 100.0, direction = RepDirection.DECREASING, minRom = 40.0)
    private val dt = 33L

    /** Feeds values at 30 fps from [t0]; returns the events and the next timestamp. */
    private fun feed(c: RepCounter, values: List<Double?>, t0: Long = 0): Pair<List<RepEvent>, Long> {
        var t = t0
        val events = mutableListOf<RepEvent>()
        for (v in values) {
            c.update(t, v)?.let { events += it }
            t += dt
        }
        return events to t
    }

    private fun hold(v: Double?, ms: Long) = List((ms / dt).toInt()) { v }

    /** One cosine rep from [top] to [bottom] and back over [ms]. */
    private fun rep(top: Double, bottom: Double, ms: Long = 1500): List<Double> {
        val n = (ms / dt).toInt()
        return List(n) { i -> top - (top - bottom) * (1 - cos(2 * PI * i / n)) / 2 }
    }

    @Test
    fun countsCleanReps() {
        val c = RepCounter(squat)
        val values = hold(175.0, 500) + (1..5).flatMap { rep(175.0, 85.0) } + hold(175.0, 500)
        val (events, _) = feed(c, values)
        assertEquals(5, c.reps)
        assertEquals(0, c.noReps)
        assertEquals(5, events.count { it is RepEvent.Rep })
        val first = events.first() as RepEvent.Rep
        assertEquals(1, first.index)
        assertTrue(first.min < 90 && first.max > 160)
        assertTrue(first.endMs - first.startMs in 1000..1700)
    }

    @Test
    fun doesNotCountBeforeArmed() {
        val c = RepCounter(squat)
        // Starts already at the bottom: no TOP yet, so nothing counts until standing for 3 frames.
        feed(c, hold(90.0, 300) + listOf(165.0, 165.0))
        assertEquals(RepPhase.IDLE, c.phase)
        feed(c, listOf(165.0), 400)
        assertEquals(RepPhase.TOP, c.phase)
        assertEquals(0, c.reps)
    }

    @Test
    fun shallowRepIsNoRepWithDepthReason() {
        val c = RepCounter(squat)
        val (events, _) = feed(c, hold(175.0, 300) + rep(175.0, 120.0) + rep(175.0, 120.0) + hold(175.0, 300))
        assertEquals(0, c.reps)
        assertEquals(2, c.noReps)
        events.forEach { assertEquals(NoRepReason.DEPTH, (it as RepEvent.NoRep).reason) }
    }

    @Test
    fun movementInsideDeadBandIsIgnored() {
        val c = RepCounter(squat)
        val (events, _) = feed(c, hold(175.0, 300) + rep(175.0, 145.0) + hold(175.0, 300))
        assertTrue(events.isEmpty())
        assertEquals(0, c.noReps)
    }

    @Test
    fun jitterAtThresholdsDoesNotDoubleCount() {
        val rnd = Random(3)
        val c = RepCounter(squat)
        fun noisy(v: Double) = v + rnd.nextDouble(-4.0, 4.0)
        val values = buildList {
            repeat(10) { add(175.0) }
            repeat(3) {
                // Hover around the start threshold, dip just past the peak and wobble there,
                // then wobble around the rest threshold before standing.
                repeat(10) { add(noisy(140.0)) }
                repeat(20) { add(noisy(100.0)) }
                repeat(10) { add(noisy(140.0)) }
                repeat(15) { add(noisy(160.0)) }
                repeat(10) { add(175.0) }
            }
        }
        feed(c, values)
        assertEquals(3, c.reps)
        assertEquals(0, c.noReps)
    }

    @Test
    fun lockoutNoRepWhenNotReturningToTop() {
        val c = RepCounter(squat)
        val values = hold(175.0, 300) + rep(175.0, 85.0, 800).take(12) + // down to the bottom
            List(8) { 150.0 } + List(15) { 85.0 } + List(8) { 175.0 }
        val (events, _) = feed(c, values)
        assertEquals(NoRepReason.LOCKOUT, (events[0] as RepEvent.NoRep).reason)
        assertIs<RepEvent.Rep>(events[1])
        assertEquals(1, c.reps)
        assertEquals(1, c.noReps)
    }

    @Test
    fun tooFastAndTooSlow() {
        val fast = RepCounter(squat)
        val (e1, _) = feed(fast, hold(175.0, 300) + listOf(130.0, 95.0, 95.0, 170.0, 170.0) + hold(175.0, 300))
        assertEquals(NoRepReason.TOO_FAST, (e1.single() as RepEvent.NoRep).reason)

        val slow = RepCounter(squat.copy(maxRepMs = 3000))
        val (e2, _) = feed(slow, hold(175.0, 300) + rep(175.0, 85.0, 5000) + hold(175.0, 300))
        assertEquals(NoRepReason.TOO_SLOW, (e2.single() as RepEvent.NoRep).reason)
    }

    @Test
    fun rangeBelowMinimumIsNoRep() {
        val c = RepCounter(squat.copy(minRom = 100.0))
        val (events, _) = feed(c, hold(175.0, 300) + rep(175.0, 95.0) + hold(175.0, 300))
        assertEquals(NoRepReason.RANGE, (events.single() as RepEvent.NoRep).reason)
    }

    @Test
    fun shortGapHoldsState() {
        val c = RepCounter(squat)
        val r = rep(175.0, 85.0)
        val values = hold(175.0, 300) + r.take(20) + hold(null, 300) + r.drop(20) + hold(175.0, 300)
        feed(c, values)
        assertEquals(1, c.reps)
    }

    @Test
    fun longGapAbandonsRepAndRearms() {
        val c = RepCounter(squat)
        val r = rep(175.0, 85.0)
        val values = hold(175.0, 300) + r.take(23) + hold(null, 900) + r.drop(23)
        val (events, t) = feed(c, values)
        assertIs<RepEvent.Abandoned>(events.single())
        assertEquals(0, c.reps)
        assertEquals(0, c.noReps)
        // Needs to be armed again, then counts normally.
        feed(c, hold(175.0, 300) + rep(175.0, 85.0) + hold(175.0, 200), t)
        assertEquals(1, c.reps)
    }

    @Test
    fun nullBeforeAnyValueIsIgnored() {
        val c = RepCounter(squat)
        assertNull(c.update(0, null))
        assertNull(c.update(10_000, Double.NaN))
        assertEquals(RepPhase.IDLE, c.phase)
    }

    @Test
    fun increasingDirection() {
        val bridge = RepConfig(rest = 140.0, start = 150.0, peak = 165.0, direction = RepDirection.INCREASING)
        val c = RepCounter(bridge)
        val up = rep(130.0, 178.0) // "bottom" here is the top of the bridge
        feed(c, hold(130.0, 300) + up + up + up + hold(130.0, 300))
        assertEquals(3, c.reps)
    }

    @Test
    fun resetClearsCounts() {
        val c = RepCounter(squat)
        feed(c, hold(175.0, 300) + rep(175.0, 85.0) + hold(175.0, 300))
        c.reset()
        assertEquals(0, c.reps)
        assertEquals(RepPhase.IDLE, c.phase)
    }

    @Test
    fun rejectsUnorderedThresholds() {
        assertFailsWith<IllegalArgumentException> { RepConfig(100.0, 140.0, 160.0, RepDirection.DECREASING) }
        assertFailsWith<IllegalArgumentException> { RepConfig(160.0, 140.0, 100.0, RepDirection.INCREASING) }
    }

    private fun squatConfig() = CoachThresholds().let { t ->
        RepConfig(
            rest = t.squat.rest,
            start = t.squat.start,
            peak = t.squat.peak,
            direction = RepDirection.DECREASING,
            minRom = t.squat.minRom,
            minRepMs = t.timing.minRepMs,
            maxRepMs = t.timing.maxRepMs,
            gapMs = t.timing.gapMs,
            notReadyMs = t.timing.notReadyMs,
            armFrames = t.timing.armFrames,
            peakFrames = t.timing.peakFrames,
            returnFrames = t.timing.returnFrames,
        )
    }

    // Recorded-style squat angle sequence: standing 176° → bottom 60° → standing 176°.
    private val oneRecordedSquat = listOf(
        176.0, 175.0, 173.0, 165.0, 152.0, 136.0, 118.0, 99.0, 82.0, 68.0, 60.0, 60.0, 63.0,
        74.0, 91.0, 110.0, 130.0, 149.0, 164.0, 173.0, 176.0, 176.0, 176.0,
    )

    @Test
    fun recordedNormalSquatCountsOne() {
        val c = RepCounter(squatConfig())
        val (events, _) = feed(c, listOf(176.0, 176.0, 176.0) + oneRecordedSquat)
        assertEquals(1, c.reps)
        assertEquals(0, c.noReps)
        assertEquals(1, events.count { it is RepEvent.Rep })
    }

    @Test
    fun recordedFiveSquatsCountFive() {
        val c = RepCounter(squatConfig())
        val values = listOf(176.0, 176.0, 176.0) + List(5) { oneRecordedSquat }.flatten()
        feed(c, values)
        assertEquals(5, c.reps)
        assertEquals(0, c.noReps)
    }

    @Test
    fun recordedDipTo130CountsZero() {
        val c = RepCounter(squatConfig())
        val dip = listOf(
            176.0, 176.0, 176.0,
            174.0, 168.0, 158.0, 147.0, 138.0, 132.0, 130.0, 130.0, 133.0, 141.0, 152.0, 163.0, 172.0, 176.0, 176.0, 176.0,
        )
        feed(c, dip)
        assertEquals(0, c.reps)
    }

    @Test
    fun recordedLandmarkDropoutsAtBottomStillCount() {
        val c = RepCounter(squatConfig())
        // 5 dropout frames (165 ms at 30 fps) right at the bottom stay within gapMs (500 ms).
        val withDropout = listOf(
            176.0, 175.0, 170.0, 155.0, 136.0, 118.0, 98.0, 78.0, 62.0,
            null, null, null, null, null,
            64.0, 82.0, 105.0, 128.0, 150.0, 166.0, 174.0, 176.0, 176.0, 176.0,
        )
        feed(c, listOf(176.0, 176.0, 176.0) + withDropout)
        assertEquals(1, c.reps)
        assertEquals(0, c.noReps)
    }

    @Test
    fun recordedJitterAround160DoesNotDoubleCount() {
        val c = RepCounter(squatConfig())
        val jitterAtTop = listOf(158.0, 162.0, 159.0, 161.0, 157.0, 163.0, 160.0, 158.0, 164.0, 159.0, 162.0, 161.0)
        feed(c, listOf(176.0, 176.0, 176.0) + jitterAtTop + oneRecordedSquat + jitterAtTop)
        assertEquals(1, c.reps)
        assertEquals(0, c.noReps)
    }
}
