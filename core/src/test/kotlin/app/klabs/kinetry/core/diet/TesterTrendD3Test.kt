package app.klabs.kinetry.core.diet

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D3 tester: the trend with gaps, single points, duplicates, time zones and DST; staleness at 14 days; adaptive
 * energy use with sparse, noisy and jumpy data and goal changes; the flags' throttle at its edges.
 */
class TesterTrendD3Test {
    private val today = 20_444L
    private val dayMs = 86_400_000L

    // ---- Trend ----

    @Test fun aSinglePointIsItsOwnTrendAndHasNoSummary() {
        val t = Trend.ema(listOf(WeightPoint(today, 70.0)))
        assertEquals(listOf(TrendPoint(today, 70.0, 70.0)), t)
        assertNull(Trend.summary(t, today))
        assertFalse(Trend.stale(t, today))
        assertNull(Trend.summary(emptyList(), today))
        assertFalse(Trend.stale(emptyList(), today))
    }

    @Test fun duplicateSameDayWeighInsCountOnceAndTheLastGivenWins() {
        val pts = listOf(WeightPoint(today - 2, 70.0), WeightPoint(today, 71.0), WeightPoint(today, 69.0), WeightPoint(today - 2, 72.0))
        val t = Trend.ema(pts)
        assertEquals(listOf(today - 2, today), t.map { it.day })
        assertEquals(72.0, t[0].raw)
        assertEquals(69.0, t[1].raw)
    }

    @Test fun badValuesAreDroppedNotAveragedIn() {
        val t = Trend.ema(listOf(WeightPoint(today - 1, 70.0), WeightPoint(today, Double.NaN), WeightPoint(today, 0.0), WeightPoint(today, -3.0)))
        assertEquals(1, t.size)
        assertTrue(t.all { it.trend.isFinite() })
    }

    @Test fun gapMarkingAndStalenessAtExactly14Days() {
        val g14 = Trend.ema(listOf(WeightPoint(today - 14, 70.0), WeightPoint(today, 70.0)))
        assertFalse(g14.last().gapBefore, "14 days is not a gap")
        val g15 = Trend.ema(listOf(WeightPoint(today - 15, 70.0), WeightPoint(today, 70.0)))
        assertTrue(g15.last().gapBefore, "15 days is")
        val t = Trend.ema((0..6).map { WeightPoint(today - 40 + it * 4, 70.0 - it * 0.2) })
        val last = t.last().day
        assertFalse(Trend.stale(t, last + 14))
        assertNotNull(Trend.summary(t, last + 14))
        assertTrue(Trend.stale(t, last + 15))
        assertNull(Trend.summary(t, last + 15), "paused, not guessed")
    }

    @Test fun aLongGapLetsTheNextWeighInCountForNearlyAllOfIt() {
        val t = Trend.ema(listOf(WeightPoint(today - 120, 80.0), WeightPoint(today, 70.0)))
        assertTrue(abs(t.last().trend - 70.0) < 0.1, "${t.last().trend}")
    }

    /** A 5 kg scale error among daily weigh-ins moves the trend by about α × 5, not 5. */
    @Test fun aOneDayScaleErrorMovesTheTrendByAboutAlphaOnly() {
        val pts = (0..30).map { WeightPoint(today - 30 + it, 70.0) } + WeightPoint(today, 75.0)
        val t = Trend.ema(pts)
        assertEquals(70.0 + Trend.ALPHA * 5, t.last().trend, 1e-9)
        assertFalse(GentleFlags.fastLoss(Trend.ema((0..30).map { WeightPoint(today - 30 + it, 70.0) } + WeightPoint(today, 65.0)), today))
    }

    /** Epoch days come from local dates, so a DST night or a time zone change never makes two days or skips one. */
    @Test fun dstAndTimeZoneChangesKeepOneWeighInPerLocalDay() {
        val london = ZoneId.of("Europe/London")
        // 29 → 30 Mar 2025 (clocks forward) and 25 → 26 Oct 2025 (clocks back): consecutive epoch days.
        for (d in listOf(LocalDate.of(2025, 3, 29), LocalDate.of(2025, 10, 25))) {
            val a = ZonedDateTime.of(d.atTime(23, 30), london).toLocalDate().toEpochDay()
            val b = ZonedDateTime.of(d.plusDays(1).atTime(0, 30), london).toLocalDate().toEpochDay()
            assertEquals(1, b - a)
        }
        // Flying west: the same instant is "yesterday" in the new zone; a weigh-in there replaces that day's, and
        // the trend is unchanged in order and count.
        val instant = ZonedDateTime.of(LocalDate.of(2026, 12, 22).atTime(6, 0), ZoneId.of("Asia/Kolkata")).toInstant()
        val inIndia = instant.atZone(ZoneId.of("Asia/Kolkata")).toLocalDate().toEpochDay()
        val inLa = instant.atZone(ZoneId.of("America/Los_Angeles")).toLocalDate().toEpochDay()
        assertEquals(1, inIndia - inLa)
        val t = Trend.ema(listOf(WeightPoint(inLa - 1, 70.0), WeightPoint(inIndia, 69.8), WeightPoint(inLa, 69.9)))
        assertEquals(listOf(inLa - 1, inLa, inIndia), t.map { it.day })
        // A "today" before the last weigh-in (the clock went back a day) neither crashes nor calls it stale.
        assertFalse(Trend.stale(t, inLa))
    }

    /**
     * Fix round 1 (review #1): a trend carried across a 56-day gap is not "recent", so the 4-week sentence doesn't
     * say "down 4 kg in 4 weeks"; the stretch starts at the first weigh-in after the gap (3 days: too short to say).
     */
    @Test fun summaryAcrossAGapDoesNotCarryTheOldTrendIn() {
        val t = Trend.ema(listOf(WeightPoint(today - 60, 80.0), WeightPoint(today - 59, 80.0), WeightPoint(today - 3, 76.0), WeightPoint(today, 75.8)))
        assertNull(Trend.summary(t, today))
        // With a recent carry (the window start 10 days after a weigh-in) it still carries.
        val near = Trend.ema(listOf(WeightPoint(today - 38, 80.0), WeightPoint(today - 20, 79.0), WeightPoint(today, 78.0)))
        val s = Trend.summary(near, today)!!
        assertEquals(today - 28, s.fromDay)
        assertEquals(TrendDirection.DOWN, s.direction)
    }

    // ---- Adaptive energy use ----

    private fun days(range: LongRange, kcal: (Long) -> Double, complete: Boolean = true) = range.map { DayIntake(it, kcal(it), complete) }

    @Test fun sparseWeighInsOnlyAtTheStartStillGiveAFiniteBlendInsideTheBand() {
        val ds = days(today - 21..today - 1, { 2200.0 })
        val ws = (0..5).map { WeightPoint(today - 21 + it, 70.0 + it * 0.1) }
        val r = AdaptiveTdee.compute(today, ds, ws, 2300.0, 0, deficit = false)
        assertTrue(r.ready)
        assertTrue(r.tdee.isFinite() && r.tdee in 0.75 * 2300.0..1.35 * 2300.0, "$r")
    }

    @Test fun noisyDailyWeighInsAroundASteadyWeightKeepEnergyUseNearIntake() {
        val ds = days(today - 40..today - 1, { 2200.0 })
        val ws = (today - 40..today - 1).map { d -> WeightPoint(d, 70.0 + if (d % 2 == 0L) 1.5 else -1.5) }
        val r = AdaptiveTdee.compute(today, ds, ws, 2200.0, 0, deficit = false)
        assertTrue(r.ready)
        assertTrue(abs(r.tdeeObs!! - 2200.0) < 150, "noise moved energy use to ${r.tdeeObs}")
    }

    @Test fun aSudden5KgScaleErrorCanMoveTheShownEnergyUseBy150AtMost() {
        val ds = days(today - 40..today - 1, { 2200.0 })
        val ws = (today - 40..today - 2).map { WeightPoint(it, 70.0) } + WeightPoint(today - 1, 65.0)
        val r = AdaptiveTdee.compute(today, ds, ws, 2200.0, 0, deficit = false)
        val used = AdaptiveTdee.step(2200.0, r.tdee)
        assertTrue(abs(used - 2200.0) <= 150.0 + 1e-9)
        assertTrue(r.tdee in 0.75 * 2200..1.35 * 2200)
    }

    @Test fun duplicateAndNonFiniteDaysCountOnce() {
        val base = days(today - 21..today - 1, { 2000.0 })
        val ds = base + base + DayIntake(today - 2, Double.NaN, true)
        val ws = (today - 21..today - 1 step 2).map { WeightPoint(it, 70.0) }
        val r = AdaptiveTdee.compute(today, ds, ws, 2000.0, 0, deficit = false)
        assertEquals(21, r.completeDays)
        assertEquals(2000.0, r.tdeeObs!!, 1e-6)
    }

    @Test fun aGoalStartedInTheFutureOrJustNowKeepsThePrior() {
        val ds = days(today - 30..today - 1, { 1800.0 })
        val ws = (today - 30..today - 1).map { WeightPoint(it, 80.0 - (it - today + 30) * 0.05) }
        // The clock went back after the goal started: the window is empty, nothing breaks.
        val future = AdaptiveTdee.compute(today, ds, ws, 2400.0, today + 3, deficit = true)
        assertFalse(future.ready)
        assertEquals(2400.0, future.tdee)
        // Deficit started 10 days ago: only 3 usable days.
        val recent = AdaptiveTdee.compute(today, ds, ws, 2400.0, today - 10, deficit = true)
        assertFalse(recent.ready)
        assertEquals(2400.0, recent.tdee)
        // The same data with Maintain (no deficit skip) is ready.
        assertTrue(AdaptiveTdee.compute(today, ds, ws, 2400.0, today - 10, deficit = false).ready)
    }

    @Test fun weighInsAfterTheWindowNeverLeakIn() {
        val ds = days(today - 21..today - 1, { 2000.0 })
        val ws = (today - 21..today - 1).map { WeightPoint(it, 70.0) } + WeightPoint(today, 60.0) + WeightPoint(today + 5, 50.0)
        val r = AdaptiveTdee.compute(today, ds, ws, 2000.0, 0, deficit = false)
        assertEquals(2000.0, r.tdeeObs!!, 1e-6)
    }

    // ---- Flags throttle edges ----

    @Test fun throttleAtExactly14DaysAndWithTheClockGoingBack() {
        val shown = 1_800_000_000_000L
        val dismissed = FlagRecord(shown, shown + dayMs)
        assertFalse(GentleFlags.visible(dismissed, shown + 14 * dayMs - 1))
        assertTrue(GentleFlags.visible(dismissed, shown + 14 * dayMs))
        assertFalse(GentleFlags.startsShowing(dismissed, shown + 14 * dayMs - 1))
        assertTrue(GentleFlags.startsShowing(dismissed, shown + 14 * dayMs))
        // The clock set back a year: a dismissed flag doesn't come back early, and no new showing starts.
        assertFalse(GentleFlags.visible(dismissed, shown - 365 * dayMs))
        assertFalse(GentleFlags.startsShowing(dismissed, shown - 365 * dayMs))
        // Shown, not yet dismissed: stays on screen, but that is the same showing (no new start).
        val open = FlagRecord(shown, null)
        assertTrue(GentleFlags.visible(open, shown + dayMs))
        assertFalse(GentleFlags.startsShowing(open, shown + dayMs))
    }

    @Test fun lowIntakeIgnoresDuplicateDaysAndOldDays() {
        val seven = (1..7).map { DayIntake(today - it, if (it <= 5) 900.0 else 2000.0, true) }
        assertTrue(GentleFlags.lowIntake(seven, 1200, today))
        // The same five low days twice don't make ten.
        val dup = (1..5).flatMap { listOf(DayIntake(today - it, 900.0, true), DayIntake(today - it, 900.0, true)) }
        assertFalse(GentleFlags.lowIntake(dup, 1200, today))
        // Seven low days, all over two weeks ago.
        assertFalse(GentleFlags.lowIntake((15..21).map { DayIntake(today - it, 900.0, true) }, 1200, today))
        // Exactly at the floor is not below it.
        assertFalse(GentleFlags.lowIntake((1..7).map { DayIntake(today - it, 1200.0, true) }, 1200, today))
    }

    @Test fun fastLossNeedsAStartingTrendThreeWeeksBack() {
        // 20 days of fast loss: no trend point at or before the start day, so no flag.
        val t = Trend.ema((0..20).map { WeightPoint(today - 20 + it, 80.0 - it * 0.3) })
        assertFalse(GentleFlags.fastLoss(t, today))
        // 22 days: flags.
        val t2 = Trend.ema((0..22).map { WeightPoint(today - 22 + it, 80.0 - it * 0.3) })
        assertTrue(GentleFlags.fastLoss(t2, today))
    }
}
