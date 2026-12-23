package app.klabs.kinetry.core.diet

import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The time-aware EMA (docs/diet-plan.md §5, R13): gaps, cadence independence, carry, summary. */
class TrendTest {
    private fun line(day: Long) = 80.0 - 0.05 * day

    @Test fun alphaIsTwoOverNPlusOne() {
        assertEquals(2.0 / 21, Trend.ALPHA, 1e-12)
        assertEquals(Trend.ALPHA, Trend.alphaFor(1), 1e-12)
        assertEquals(Trend.ALPHA, Trend.alphaFor(0), 1e-12)
        assertEquals(1 - (1 - Trend.ALPHA).pow(10), Trend.alphaFor(10), 1e-12)
    }

    /** Acceptance 3: daily and twice-weekly weigh-ins of the same line agree within 0.2 kg after 6 weeks. */
    @Test fun dailyAndTwiceWeeklyAgree() {
        val daily = (0L..42L).map { WeightPoint(it, line(it)) }
        // Twice a week: Mon and Thu (gaps of 3 and 4 days), and day 42 itself.
        val twice = (0L..42L).filter { it % 7 == 0L || it % 7 == 3L }.map { WeightPoint(it, line(it)) }
        val a = Trend.ema(daily).last()
        val b = Trend.ema(twice).last()
        assertEquals(42L, a.day)
        assertEquals(42L, b.day)
        assertTrue(abs(a.trend - b.trend) < 0.2, "daily ${a.trend} vs twice weekly ${b.trend}")
        // A per-weigh-in α (not time-aware) would lag far more: the reason for the rule.
        var naive = twice.first().kg
        twice.drop(1).forEach { naive += Trend.ALPHA * (it.kg - naive) }
        assertTrue(abs(naive - a.trend) > 0.5, "the naive EMA lags by ${abs(naive - a.trend)}")
    }

    @Test fun aTenDayGapMovesByAlphaEff() {
        val t = Trend.ema(listOf(WeightPoint(0, 70.0), WeightPoint(10, 68.0)))
        val expected = 70.0 + Trend.alphaFor(10) * (68.0 - 70.0)
        assertEquals(expected, t[1].trend, 1e-12)
        assertTrue(abs(t[1].trend - (70.0 + Trend.ALPHA * -2.0)) > 0.5, "not one α step")
        assertFalse(t[1].gapBefore)
    }

    @Test fun longGapsAreMarkedAndNearlyReset() {
        val t = Trend.ema(listOf(WeightPoint(0, 70.0), WeightPoint(1, 70.2), WeightPoint(60, 66.0)))
        assertTrue(t[2].gapBefore)
        assertTrue(abs(t[2].trend - 66.0) < 0.05, "after 59 days the new weigh-in counts for nearly all: ${t[2].trend}")
    }

    @Test fun oneWeighInPerDayLastWinsAndOrderDoesNotMatter() {
        val t = Trend.ema(listOf(WeightPoint(5, 71.0), WeightPoint(1, 70.0), WeightPoint(5, 72.0), WeightPoint(3, Double.NaN)))
        assertEquals(listOf(1L, 5L), t.map { it.day })
        assertEquals(72.0, t[1].raw)
    }

    @Test fun carriedBetweenWeighIns() {
        val t = Trend.ema(listOf(WeightPoint(10, 70.0), WeightPoint(20, 69.0)))
        assertNull(Trend.at(t, 9))
        assertEquals(70.0, Trend.at(t, 15))
        assertEquals(t[1].trend, Trend.at(t, 400))
    }

    @Test fun summaryNeedsRecentDataAndAWeek() {
        val pts = (0L..28L step 2).map { WeightPoint(it, line(it)) }
        val t = Trend.ema(pts)
        val s = Trend.summary(t, today = 28)!!
        assertEquals(TrendDirection.DOWN, s.direction)
        assertEquals(4, s.weeks)
        assertTrue(s.deltaKg < 0)
        // The last weigh-in more than two weeks old: paused, not guessed.
        assertNull(Trend.summary(t, today = 43))
        assertTrue(Trend.stale(t, 43))
        // One weigh-in, or two within a week: nothing to say yet.
        assertNull(Trend.summary(Trend.ema(listOf(WeightPoint(0, 70.0))), 0))
        assertNull(Trend.summary(Trend.ema(listOf(WeightPoint(0, 70.0), WeightPoint(3, 70.4))), 3))
        // Flat: steady.
        val flat = Trend.ema((0L..28L step 7).map { WeightPoint(it, 70.0 + if (it % 14 == 0L) 0.2 else -0.2) })
        assertEquals(TrendDirection.STEADY, Trend.summary(flat, 28)!!.direction)
    }
}
