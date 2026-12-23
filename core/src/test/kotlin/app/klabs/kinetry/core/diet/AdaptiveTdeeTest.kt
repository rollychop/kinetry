package app.klabs.kinetry.core.diet

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Adaptive TDEE (docs/diet-plan.md §5, D3 acceptance 4): blend, clamps, ±150 per recompute, windows, floors. */
class AdaptiveTdeeTest {
    private val today = 1000L

    /** [n] complete days before today, eating [kcal], and a weigh-in every [every] days on a line of [perDay] kg/day. */
    private fun data(n: Int, kcal: Double, every: Int = 2, perDay: Double = 0.0, complete: Boolean = true): Pair<List<DayIntake>, List<WeightPoint>> {
        val days = (1..n).map { DayIntake(today - it, kcal, complete) }
        val weighs = (0..60).filter { it % every == 0 }.map { WeightPoint(today - 60 + it, 80.0 + perDay * it) }
        return days to weighs
    }

    @Test fun staysAtThePriorWithFewerThan14CompleteDays() {
        val (d, w) = data(13, 1800.0)
        val r = AdaptiveTdee.compute(today, d, w, prior = 2400.0, goalStartedDay = 0, deficit = false)
        assertFalse(r.ready)
        assertEquals(13, r.completeDays)
        assertEquals(2400.0, r.tdee)
        assertNull(r.tdeeObs)
    }

    @Test fun partialDaysDoNotCount() {
        val (d, w) = data(21, 1800.0, complete = false)
        assertFalse(AdaptiveTdee.compute(today, d, w, 2400.0, 0, false).ready)
    }

    @Test fun needsSixWeighIns() {
        val (d, _) = data(21, 1800.0)
        val w = (0..4).map { WeightPoint(today - 1 - it * 4, 80.0) }
        val r = AdaptiveTdee.compute(today, d, w, 2400.0, 0, false)
        assertFalse(r.ready)
        assertEquals(5, r.weighIns)
    }

    @Test fun stableWeightMeansIntakeIsEnergyUse() {
        val (d, w) = data(21, 2200.0)
        val r = AdaptiveTdee.compute(today, d, w, prior = 2400.0, goalStartedDay = 0, deficit = false)
        assertTrue(r.ready)
        assertEquals(2200.0, r.tdeeObs!!, 1e-6)
        // confidence = 21/28 × 1 (10+ weigh-ins)
        assertEquals(0.75, r.confidence, 1e-9)
        assertEquals(0.25 * 2400 + 0.75 * 2200, r.tdee, 1e-6)
    }

    @Test fun losingWeightMeansEnergyUseAboveIntake() {
        // −0.05 kg/day ⇒ about 385 kcal/day above intake (the trend's slope over the window).
        val (d, w) = data(21, 2000.0, every = 1, perDay = -0.05)
        val r = AdaptiveTdee.compute(today, d, w, 2400.0, 0, false)
        assertTrue(r.ready)
        assertTrue(abs(r.tdeeObs!! - (2000 + 385)) < 40, "obs ${r.tdeeObs}")
    }

    @Test fun clampedToThePriorsBand() {
        val (low, w) = data(28, 800.0)
        assertEquals(0.75 * 2400, AdaptiveTdee.compute(today, low, w, 2400.0, 0, false).tdee, 1e-6)
        val (high, w2) = data(28, 6000.0)
        assertEquals(1.35 * 2400, AdaptiveTdee.compute(today, high, w2, 2400.0, 0, false).tdee, 1e-6)
    }

    @Test fun eachRecomputeMovesAtMost150() {
        assertEquals(2250.0, AdaptiveTdee.step(2400.0, 1800.0))
        assertEquals(2550.0, AdaptiveTdee.step(2400.0, 3240.0))
        assertEquals(2420.0, AdaptiveTdee.step(2400.0, 2420.0))
        // Three weekly recomputes walk toward a far value 150 at a time.
        var used = 2400.0
        repeat(3) { used = AdaptiveTdee.step(used, 1800.0) }
        assertEquals(1950.0, used)
        // And the shown target moves by no more than that: maintain = TDEE, rounded to 50.
        val base = TargetInput(EstimateSex.M, 80.0, 178.0, 35, Activity.MODERATE, Goal.MAINTAIN)
        val before = TargetMath.compute(base).kcal!!
        val prior = TargetMath.compute(base).tdeePrior
        val after = TargetMath.compute(base.copy(tdeeFactor = AdaptiveTdee.step(prior, prior * 0.75) / prior)).kcal!!
        assertTrue(abs(before - after) <= 150, "$before → $after")
    }

    @Test fun ignoresTheFirstWeekAfterADeficitStarts() {
        val goalStart = today - 10
        val w = AdaptiveTdee.window(today, goalStart, deficit = true)
        assertEquals(goalStart + 7, w.first)
        assertEquals(today - 1, w.last)
        // Not a deficit: the full 21 days.
        assertEquals(today - 21, AdaptiveTdee.window(today, goalStart, deficit = false).first)
        // So with 21 logged days, only 3 count: not ready.
        val (d, ws) = data(21, 1800.0)
        assertFalse(AdaptiveTdee.compute(today, d, ws, 2400.0, goalStart, deficit = true).ready)
        assertTrue(AdaptiveTdee.compute(today, d, ws, 2400.0, today - 40, deficit = true).ready)
    }

    @Test fun todayIsNeverInTheWindow() {
        val days = (0..20).map { DayIntake(today - it, if (it == 0) 0.0 else 2200.0, true) }
        val (_, w) = data(1, 0.0)
        val r = AdaptiveTdee.compute(today, days, w, 2400.0, 0, false)
        assertEquals(20, r.completeDays)
        assertEquals(2200.0, r.tdeeObs!!, 1e-6)
    }

    @Test fun dueOncePerWeek() {
        assertTrue(AdaptiveTdee.due(null, today))
        assertFalse(AdaptiveTdee.due(today - 6, today))
        assertTrue(AdaptiveTdee.due(today - 7, today))
    }

    @Test fun floorsAreReappliedAfterAnUpdate() {
        // A small, inactive woman losing: an adaptive factor of 0.75 can't take the target under the floor.
        val input = TargetInput(EstimateSex.F, 50.0, 152.0, 40, Activity.SEDENTARY, Goal.LOSE, ratePctPerWeek = 0.75)
        val t = TargetMath.compute(input.copy(tdeeFactor = 0.75))
        assertTrue(t.kcal!! >= t.floorKcal)
        assertTrue(t.floorApplied)
        assertEquals(1200, t.floorKcal)
    }
}
