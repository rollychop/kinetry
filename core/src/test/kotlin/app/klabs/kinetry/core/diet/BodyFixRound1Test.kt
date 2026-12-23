package app.klabs.kinetry.core.diet

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D3 fix round 1: long gaps, stale sites, shown values and their words, the weigh-in typo guard. */
class BodyFixRound1Test {
    private val today = 20_000L

    /** The review's case: one setup weigh-in at 85 kg, nothing for 6 months, then 80 kg every 2 days for 10 days. */
    private fun setupThenResume(resumeDays: Int, every: Int = 2): List<WeightPoint> =
        listOf(WeightPoint(today - resumeDays - 180, 85.0)) + (0..resumeDays step every).map { WeightPoint(today - resumeDays + it, 80.0) }

    @Test fun aSetupWeighInMonthsAgoNeverMakesAFastLossFlag() {
        assertFalse(GentleFlags.fastLoss(Trend.ema(setupThenResume(10)), today))
        assertFalse(GentleFlags.fastLoss(Trend.ema(setupThenResume(24)), today))
        // The trend starts again after the gap: right after it, it is the weigh-in itself.
        val t = Trend.ema(setupThenResume(10))
        assertEquals(80.0, t[1].trend, 1e-12)
        assertTrue(t[1].gapBefore)
    }

    @Test fun aSetupWeighInMonthsAgoNeverMakesTheTrendSentenceSayDown5Kg() {
        val t = Trend.ema(setupThenResume(10))
        val s = assertNotNull(Trend.summary(t, today))
        assertEquals(today - 10, s.fromDay, "the stretch starts at the first weigh-in after the gap")
        assertEquals(TrendDirection.STEADY, s.direction)
        assertEquals(1, s.weeks)
    }

    @Test fun aSetupWeighInMonthsAgoDoesNotInflateAdaptiveEnergyUse() {
        val pts = listOf(WeightPoint(today - 200, 85.0)) + (today - 16..today - 1).map { WeightPoint(it, 80.0) }
        val days = (today - 21..today - 1).map { DayIntake(it, 2000.0, true) }
        val r = AdaptiveTdee.compute(today, days, pts, 2300.0, 0, deficit = false)
        assertTrue(r.ready, "$r")
        assertEquals(2000.0, r.tdeeObs!!, 1.0)
    }

    @Test fun aGapInsideTheAdaptiveWindowRestartsItsStart() {
        // Weigh-ins early in the window, a 16-day gap, then 3 days: no recent two-week stretch, so not ready.
        val pts = (today - 21..today - 19).map { WeightPoint(it, 80.0) } + (today - 3..today - 1).map { WeightPoint(it, 76.0) }
        val days = (today - 21..today - 1).map { DayIntake(it, 2000.0, true) }
        assertFalse(AdaptiveTdee.compute(today, days, pts, 2300.0, 0, deficit = false).ready)
    }

    @Test fun fastLossStillShowsForThreeRealWeeksOfFastLoss() {
        val t = Trend.ema((0..28).map { WeightPoint(today - 28 + it, 80.0 * (1 - 0.016 * it / 7.0)) })
        assertTrue(GentleFlags.fastLoss(t, today))
        // Two weigh-ins three weeks apart are not enough to say.
        val two = Trend.ema(listOf(WeightPoint(today - 21, 80.0), WeightPoint(today, 76.0)))
        assertFalse(GentleFlags.fastLoss(two, today))
    }

    @Test fun startAtCarriesOnlyFromARecentWeighIn() {
        val t = Trend.ema(listOf(WeightPoint(0, 70.0), WeightPoint(40, 68.0), WeightPoint(45, 67.8)))
        assertEquals(TrendStart(10L, 70.0, true), Trend.startAt(t, 10))
        val far = assertNotNull(Trend.startAt(t, 20))
        assertEquals(40L, far.day)
        assertFalse(far.carried)
        assertNull(Trend.startAt(t, 46 + Trend.GAP_DAYS.toLong()))
    }

    // ---- Stale sites (review #3) ----

    @Test fun anOldNeckIsNotCombinedWithTodaysWaist() {
        val sites = BodySites.pick(SiteReading(84.0, today), SiteReading(38.0, today - 365), null, null, today)
        assertNull(sites.neck)
        assertTrue(sites.sitesDropped)
        val bf = BodyComp.estimate(EstimateSex.M, 175.0, 75.0, 30, sites.waist?.value, sites.neck?.value, sites.hip?.value)!!
        assertEquals(BfMethod.RFM, bf.method)
        // Within 30 days: combined.
        val near = BodySites.pick(SiteReading(84.0, today), SiteReading(38.0, today - 30), SiteReading(96.0, today - 3), null, today)
        assertNotNull(near.neck)
        assertNotNull(near.hip)
        assertFalse(near.sitesDropped)
    }

    @Test fun aScaleValueCountsOnlyWhenRecentAndNotOlderThanTheTape() {
        val waist = SiteReading(84.0, today - 10)
        assertNull(BodySites.pick(waist, null, null, SiteReading(22.0, today - 20), today).device, "older than the tape")
        assertNull(BodySites.pick(null, null, null, SiteReading(22.0, today - 91), today).device, "over 90 days old")
        assertNotNull(BodySites.pick(waist, null, null, SiteReading(22.0, today - 5), today).device)
        assertNotNull(BodySites.pick(null, null, null, SiteReading(22.0, today - 90), today).device)
    }

    @Test fun oldReadingsAreMarkedOld() {
        assertTrue(BodySites.pick(SiteReading(84.0, today - 91), null, null, null, today).old(today))
        assertFalse(BodySites.pick(SiteReading(84.0, today - 90), null, null, null, today).old(today))
        assertFalse(BodySites.pick(null, null, null, null, today).old(today))
    }

    // ---- Shown values and their words ----

    @Test fun theShownBmiRoundsDownAndItsWordsFollowIt() {
        assertEquals(18.4, BodyComp.bmiShown(18.46), 1e-12)
        assertEquals(BmiClass.BELOW, BodyComp.bmiClass(18.46, BmiCutoffs.ASIAN))
        assertEquals(22.9, BodyComp.bmiShown(22.96), 1e-12)
        assertEquals(BmiClass.TYPICAL, BodyComp.bmiClass(22.96, BmiCutoffs.ASIAN))
        assertEquals(25.0, BodyComp.bmiShown(BodyComp.bmi(64.0, 160.0)), 1e-12)
        assertEquals(0.49, BodyComp.whtrShown(BodyComp.whtr(87.4, 175.0)), 1e-12)
        assertEquals(WhtrBand.UNDER_HALF, BodyComp.whtrBand(BodyComp.whtr(87.4, 175.0)))
        assertEquals(WhtrBand.ABOVE_HALF, BodyComp.whtrBand(BodyComp.whtr(87.5, 175.0)))
    }

    @Test fun aRemeasureEstimateNeverGivesTheBodyFatReason() {
        val bf = BfEstimate(60.0, 55.0, 65.0, BfMethod.RFM, remeasure = true)
        assertNull(BodyComp.insight(EstimateSex.M, 30, 65.0, 175.0, 80.0, bf, BmiCutoffs.WHO, hideBodyFat = false))
    }

    // ---- Weigh-in typo guard (review #8) ----

    @Test fun aWeighInFarFromTheRecentTrendIsAnOutlier() {
        val t = Trend.ema((0..10).map { WeightPoint(today - 10 + it, 75.0) })
        assertTrue(Trend.outlier(t, 57.0, today))
        assertTrue(Trend.outlier(t, 79.0, today))
        assertFalse(Trend.outlier(t, 74.0, today))
        // No recent trend: nothing to compare with.
        assertFalse(Trend.outlier(t, 57.0, today + 30))
        assertFalse(Trend.outlier(emptyList(), 57.0, today))
    }

    @Test fun oneTypoMovesTheTrendByAlphaOnly() {
        val t = Trend.ema((0..10).map { WeightPoint(today - 10 + it, 75.0) } + WeightPoint(today + 1, 57.0))
        assertTrue(abs(t.last().trend - 75.0) < 2.0)
        assertTrue(BodyComp.bmi(t.last().trend, 175.0) > BodyComp.BMI_LOW)
    }
}
