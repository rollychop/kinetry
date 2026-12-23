package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Gentle flags (§3.4): triggers and the once-per-14-days throttle. */
class FlagsTest {
    private val today = 500L
    private val day = 86_400_000L

    private fun trendOf(perWeekPct: Double, weeks: Int = 4, start: Double = 80.0, lastDay: Long = today): List<TrendPoint> {
        val days = weeks * 7L
        val pts = (0..days).map { d -> WeightPoint(lastDay - days + d, start * (1 - perWeekPct / 100 * d / 7.0)) }
        return Trend.ema(pts)
    }

    @Test fun fastLossOverOnePercentAWeek() {
        assertTrue(GentleFlags.fastLoss(trendOf(1.6, weeks = 8), today))
        assertFalse(GentleFlags.fastLoss(trendOf(0.5, weeks = 8), today))
        // Weight gain on a Lose goal is never flagged.
        assertFalse(GentleFlags.fastLoss(trendOf(-1.5, weeks = 8), today))
        // Old data doesn't flag.
        assertFalse(GentleFlags.fastLoss(trendOf(1.6, weeks = 8, lastDay = today - 10), today))
        // Less than 3 weeks of data: no flag.
        assertFalse(GentleFlags.fastLoss(trendOf(3.0, weeks = 2), today))
    }

    @Test fun lowIntakeFiveOfTheLastSevenCompleteDays() {
        fun days(vararg kcal: Double) = kcal.mapIndexed { i, k -> DayIntake(today - 1 - i, k, true) }
        assertTrue(GentleFlags.lowIntake(days(900.0, 900.0, 900.0, 900.0, 900.0, 2000.0, 2000.0), 1200, today))
        assertFalse(GentleFlags.lowIntake(days(900.0, 900.0, 900.0, 900.0, 2000.0, 2000.0, 2000.0), 1200, today))
        // Six complete days are not enough to say.
        assertFalse(GentleFlags.lowIntake(days(900.0, 900.0, 900.0, 900.0, 900.0, 900.0), 1200, today))
        // Partial days don't count, and today doesn't either.
        val partial = days(900.0, 900.0, 900.0, 900.0, 900.0, 900.0, 900.0).map { it.copy(complete = false) }
        assertFalse(GentleFlags.lowIntake(partial, 1200, today))
        val withToday = listOf(DayIntake(today, 100.0, true)) + days(900.0, 900.0, 900.0, 900.0, 2000.0, 2000.0, 2000.0)
        assertFalse(GentleFlags.lowIntake(withToday, 1200, today))
        // Days older than two weeks are out.
        val old = (0 until 7).map { DayIntake(today - 20 - it, 800.0, true) }
        assertFalse(GentleFlags.lowIntake(old, 1200, today))
    }

    @Test fun belowFloorTwice() {
        assertFalse(GentleFlags.belowFloorEdits(1))
        assertTrue(GentleFlags.belowFloorEdits(2))
    }

    /** Acceptance 5: at most once per 14 days. */
    @Test fun throttle() {
        val t0 = 1_000_000_000L
        assertTrue(GentleFlags.visible(null, t0))
        assertTrue(GentleFlags.startsShowing(null, t0))
        val shown = FlagRecord(t0, null)
        // Still on screen until dismissed, without a new showing.
        assertTrue(GentleFlags.visible(shown, t0 + 3 * day))
        assertFalse(GentleFlags.startsShowing(shown, t0 + 3 * day))
        val dismissed = shown.copy(dismissedAt = t0 + day)
        assertFalse(GentleFlags.visible(dismissed, t0 + 13 * day))
        assertTrue(GentleFlags.visible(dismissed, t0 + 14 * day))
        assertTrue(GentleFlags.startsShowing(dismissed, t0 + 14 * day))
    }
}
