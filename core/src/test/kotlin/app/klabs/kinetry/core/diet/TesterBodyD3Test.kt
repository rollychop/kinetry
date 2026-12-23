package app.klabs.kinetry.core.diet

import org.junit.Ignore
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D3 tester: body fat formulas at the extremes and in both units, missing sites, BMI and WHtR boundaries, the
 * insight's inputs, the floors under every adaptive factor. Pure Kotlin (runs in tools/core-test).
 */
class TesterBodyD3Test {
    private val sexes = EstimateSex.entries

    // ---- Body fat: every estimate is finite, inside the clamp, and its range holds it ----

    @Test fun everyEstimateOverAWideGridIsFiniteClampedAndInsideItsRange() {
        var n = 0
        for (sex in sexes) for (h in listOf(120.0, 150.0, 175.0, 200.0, 230.0)) for (w in listOf(40.0, 60.0, 85.0, 120.0, 250.0))
            for (neck in listOf(null, 20.0, 38.0, 80.0, 260.0)) for (hip in listOf(null, 50.0, 100.0, 250.0)) for (kg in listOf(20.0, 70.0, 400.0)) {
                val e = BodyComp.estimate(sex, h, kg, 30, w, neck, hip) ?: error("no estimate for $sex $h $w")
                n++
                val where = "$sex h=$h w=$w neck=$neck hip=$hip → $e"
                assertTrue(e.pct.isFinite() && e.low.isFinite() && e.high.isFinite(), where)
                assertTrue(e.pct in 3.0..60.0, where)
                assertTrue(e.low <= e.pct && e.pct <= e.high, where)
                assertTrue(e.low >= 2.0 && e.high <= 65.0, where)
            }
        assertTrue(n > 1000)
    }

    @Test fun bmiOnlyEstimateAtTheWeightAndAgeExtremesStaysInsideTheClamp() {
        for (sex in sexes) for (kg in listOf(20.0, 25.0, 350.0, 400.0)) for (h in listOf(120.0, 220.0)) for (age in listOf(18, 65, 110)) {
            val e = BodyComp.estimate(sex, h, kg, age, null, null, null)!!
            assertEquals(BfMethod.DEURENBERG, e.method)
            assertTrue(e.pct in 3.0..60.0 && e.low <= e.pct && e.high >= e.pct, "$sex $kg $h $age → $e")
        }
    }

    @Test fun neckAtOrAboveTheWaistGivesNoNavyAndNoCrash() {
        // Men: waist − neck ≤ 0 would take the log of zero or a negative number.
        assertNull(BodyComp.navyMale(175.0, 38.0, 38.0))
        assertNull(BodyComp.navyMale(175.0, 38.0, 45.0))
        assertNull(BodyComp.navy(EstimateSex.M, 175.0, 40.0, 41.0, null))
        // Women: waist + hip − neck ≤ 0.
        assertNull(BodyComp.navyFemale(160.0, 20.0, 10.0, 40.0))
        // A hair over zero: finite, clamped, flagged.
        val tiny = BodyComp.navy(EstimateSex.M, 175.0, 38.0001, 38.0, null)!!
        assertTrue(tiny.first.isFinite() && tiny.first in 3.0..60.0)
        assertTrue(tiny.second, "a result from a 0.0001 cm difference asks for a re-measure")
        // The estimate falls back to the waist method instead of failing.
        val e = BodyComp.estimate(EstimateSex.M, 175.0, 70.0, 30, 85.0, 90.0, null)!!
        assertEquals(BfMethod.RFM, e.method)
    }

    @Test fun womenAndNotSaidNeedTheHipForNavyMenDoNot() {
        assertNull(BodyComp.navy(EstimateSex.F, 160.0, 75.0, 32.0, null))
        assertNull(BodyComp.navy(EstimateSex.X, 160.0, 75.0, 32.0, null))
        assertNotNull(BodyComp.navy(EstimateSex.M, 175.0, 85.0, 38.0, null))
        assertEquals(BfMethod.RFM, BodyComp.estimate(EstimateSex.F, 160.0, 58.0, 30, 75.0, 32.0, null)!!.method)
        assertEquals(BfMethod.NAVY_RFM, BodyComp.estimate(EstimateSex.F, 160.0, 58.0, 30, 75.0, 32.0, 98.0)!!.method)
        // A hip without a neck isn't enough either.
        assertEquals(BfMethod.RFM, BodyComp.estimate(EstimateSex.F, 160.0, 58.0, 30, 75.0, null, 98.0)!!.method)
    }

    @Test fun missingHeightOrWaistNeverInventsAValue() {
        assertNull(BodyComp.estimate(EstimateSex.M, null, 70.0, 30, 85.0, 38.0, null))
        assertNull(BodyComp.estimate(EstimateSex.M, 0.0, 70.0, 30, 85.0, 38.0, null))
        assertNull(BodyComp.estimate(EstimateSex.M, -175.0, 70.0, 30, 85.0, 38.0, null))
        // No waist: BMI only, and only with weight and age.
        assertNull(BodyComp.estimate(EstimateSex.M, 175.0, null, 30, null, 38.0, null))
        assertNull(BodyComp.estimate(EstimateSex.M, 175.0, 70.0, null, null, 38.0, null))
        // A zero waist counts as missing.
        assertEquals(BfMethod.DEURENBERG, BodyComp.estimate(EstimateSex.M, 175.0, 70.0, 30, 0.0, 38.0, null)!!.method)
        // A device value wins even without a height.
        assertEquals(BfMethod.DEVICE, BodyComp.estimate(EstimateSex.M, null, null, null, null, null, null, devicePct = 22.0)!!.method)
        // A device typo outside 2–70 is ignored, not shown.
        assertEquals(BfMethod.RFM, BodyComp.estimate(EstimateSex.M, 175.0, 70.0, 30, 85.0, null, null, devicePct = 220.0)!!.method)
        assertEquals(BfMethod.RFM, BodyComp.estimate(EstimateSex.M, 175.0, 70.0, 30, 85.0, null, null, devicePct = Double.NaN)!!.method)
    }

    /** The app keeps centimetres; the form converts inches with 2.54. RFM is a ratio, so inches give the same. */
    @Test fun rfmIsTheSameInInchesAndCentimetres() {
        for (sex in sexes) for ((h, w) in listOf(175.0 to 85.0, 160.0 to 75.0, 190.0 to 110.0)) {
            assertEquals(BodyComp.rfm(sex, h, w), BodyComp.rfm(sex, h / 2.54, w / 2.54), 1e-9)
        }
        // And the conversion the Measure form applies lands on the BN vector.
        val inches = 85.0 / 2.54
        assertEquals(22.82, BodyComp.rfm(EstimateSex.M, 175.0, inches * 2.54), 0.01)
    }

    @Test fun navyFromInchReadingsConvertedTo_cmMatchesTheVector() {
        val (h, w, n) = Triple(175.0 / 2.54, 85.0 / 2.54, 38.0 / 2.54)
        assertEquals(16.94, BodyComp.navyMale(h * 2.54, w * 2.54, n * 2.54)!!, 0.01)
        // Weight in pounds converted to kg gives the BMI-based vector too.
        val kg = (70.0 / 0.45359237) * 0.45359237
        assertEquals(18.13, BodyComp.deurenberg(EstimateSex.M, BodyComp.bmi(kg, 175.0), 30), 0.01)
    }

    /**
     * BN §2.1 clamps to 3–60 and asks for a re-measure outside 5–55; the Navy path does that. The waist method alone
     * clamps a result of −5% (190 cm, 55 cm waist: both inside the Measure form's limits) to "about 3%" with no
     * re-measure mark, and the low body fat note then shows on a typo.
     */
    @Ignore("BUG: an RFM-only result outside 5–55 is clamped to 3 or 60 but not marked re-measure (Navy is)")
    @Test fun anRfmResultOutsideTheSaneRangeAsksForARemeasure() {
        val low = BodyComp.estimate(EstimateSex.M, 190.0, 80.0, 30, 55.0, null, null)!!
        assertEquals(BfMethod.RFM, low.method)
        assertTrue(low.remeasure, "RFM −5% shown as $low")
        val high = BodyComp.estimate(EstimateSex.F, 150.0, 80.0, 30, 250.0, null, null)!!
        assertTrue(high.remeasure, "RFM 64% shown as $high")
    }

    // ---- BMI and WHtR boundaries ----

    private fun kgFor(bmi: Double, cm: Double) = bmi * (cm / 100) * (cm / 100)

    @Test fun bmiBoundariesOnTheValueItself() {
        for (set in BmiCutoffs.entries) {
            assertEquals(BmiClass.BELOW, BodyComp.bmiClass(18.49, set))
            assertEquals(BmiClass.TYPICAL, BodyComp.bmiClass(18.5, set))
        }
        assertEquals(BmiClass.TYPICAL, BodyComp.bmiClass(22.99, BmiCutoffs.ASIAN))
        assertEquals(BmiClass.ABOVE, BodyComp.bmiClass(23.0, BmiCutoffs.ASIAN))
        assertEquals(BmiClass.ABOVE, BodyComp.bmiClass(27.49, BmiCutoffs.ASIAN))
        assertEquals(BmiClass.HIGH, BodyComp.bmiClass(27.5, BmiCutoffs.ASIAN))
        assertEquals(BmiClass.TYPICAL, BodyComp.bmiClass(24.99, BmiCutoffs.WHO))
        assertEquals(BmiClass.ABOVE, BodyComp.bmiClass(25.0, BmiCutoffs.WHO))
        assertEquals(BmiClass.HIGH, BodyComp.bmiClass(30.0, BmiCutoffs.WHO))
    }

    /**
     * Weights typed to 0.1 kg and heights in whole cm that make BMI exactly 25, 27.5 or 30 come out a hair under
     * in floating point (64.0 / 1.6² = 24.999999999999996), so the class is one band low while the screen shows
     * "25.0". Every such pair from 25–350 kg and 120–220 cm (found by exact fractions).
     */
    @Ignore("BUG: BMI exactly on a cut-off (64.0 kg at 160 cm = 25.0) is classed one band low by float error")
    @Test fun bmiExactlyOnACutOffFromRealInputsGetsTheUpperBand() {
        val cases = listOf(
            Triple(64.0, 160.0, BmiCutoffs.WHO) to BmiClass.ABOVE,
            Triple(121.0, 220.0, BmiCutoffs.WHO) to BmiClass.ABOVE,
            Triple(76.8, 160.0, BmiCutoffs.WHO) to BmiClass.HIGH,
            Triple(145.2, 220.0, BmiCutoffs.WHO) to BmiClass.HIGH,
            Triple(70.4, 160.0, BmiCutoffs.ASIAN) to BmiClass.HIGH,
            Triple(89.1, 180.0, BmiCutoffs.ASIAN) to BmiClass.HIGH,
            Triple(133.1, 220.0, BmiCutoffs.ASIAN) to BmiClass.HIGH,
        )
        val wrong = cases.filter { (in3, want) -> BodyComp.bmiClass(BodyComp.bmi(in3.first, in3.second), in3.third) != want }
        assertEquals(emptyList(), wrong.map { "${it.first} → ${BodyComp.bmiClass(BodyComp.bmi(it.first.first, it.first.second), it.first.third)}" })
    }

    @Test fun loseIsAllowedExactlyFromBmi185AndTheMinimumGoalWeightSitsOnIt() {
        for (cm in listOf(150.0, 163.0, 175.0, 199.0)) {
            val min = TargetMath.minGoalWeight(cm)
            assertTrue(TargetMath.loseAllowed(min, cm), "at $min kg / $cm cm")
            assertFalse(TargetMath.loseAllowed(min - 0.1, cm))
            assertEquals(BmiClass.TYPICAL, BodyComp.bmiClass(BodyComp.bmi(min, cm) + 1e-12, BmiCutoffs.ASIAN))
        }
    }

    @Test fun whtrBoundariesAtHalfAndSixTenthsForManyHeights() {
        var h = 140.0
        while (h <= 210.0) {
            assertEquals(WhtrBand.ABOVE_HALF, BodyComp.whtrBand(BodyComp.whtr(h / 2, h)), "half of $h")
            assertEquals(WhtrBand.UNDER_HALF, BodyComp.whtrBand(BodyComp.whtr(h / 2 - 0.1, h)))
            assertEquals(WhtrBand.WELL_ABOVE_HALF, BodyComp.whtrBand(BodyComp.whtr(h * 0.6, h)), "0.6 of $h")
            assertEquals(WhtrBand.ABOVE_HALF, BodyComp.whtrBand(BodyComp.whtr(h * 0.6 - 0.1, h)))
            h += 0.5
        }
    }

    // ---- Insight inputs ----

    @Test fun insightNeedsEveryInputAndAnAdult() {
        val bf = BodyComp.estimate(EstimateSex.M, 175.0, 68.0, 30, 92.0, 37.0, null)
        fun ins(age: Int? = 30, kg: Double? = 68.0, h: Double? = 175.0, w: Double? = 92.0, cut: BmiCutoffs = BmiCutoffs.ASIAN) =
            BodyComp.insight(EstimateSex.M, age, kg, h, w, bf, cut, hideBodyFat = false)
        assertNotNull(ins())
        assertNull(ins(age = null))
        assertNull(ins(age = 17))
        assertNull(ins(kg = null))
        assertNull(ins(h = null))
        assertNull(ins(h = 0.0))
        assertNull(ins(w = null))
        assertNull(ins(w = 0.0))
        // BMI 24 at 175 cm is typical under WHO but above under the Asian set.
        val kg24 = kgFor(24.0, 175.0)
        assertNull(ins(kg = kg24, cut = BmiCutoffs.ASIAN))
        assertNotNull(ins(kg = kg24, cut = BmiCutoffs.WHO))
    }

    @Test fun aBmiOnlyEstimateNeverFiresTheBodyFatReason() {
        // Waist small enough that the waist reason is off; a high Deurenberg value must not fire it alone.
        val deur = BfEstimate(40.0, 34.0, 46.0, BfMethod.DEURENBERG)
        assertNull(BodyComp.insight(EstimateSex.M, 60, 68.0, 175.0, 80.0, deur, BmiCutoffs.ASIAN, hideBodyFat = false))
        val tape = deur.copy(method = BfMethod.RFM)
        assertEquals(Insight(waist = false, bodyFat = true), BodyComp.insight(EstimateSex.M, 60, 68.0, 175.0, 80.0, tape, BmiCutoffs.ASIAN, hideBodyFat = false))
        // Hide body fat: the body-fat-only case disappears entirely.
        assertNull(BodyComp.insight(EstimateSex.M, 60, 68.0, 175.0, 80.0, tape, BmiCutoffs.ASIAN, hideBodyFat = true))
    }

    @Test fun lowBodyFatNoteBoundaries() {
        fun e(p: Double) = BfEstimate(p, p - 3, p + 3, BfMethod.DEVICE)
        assertTrue(BodyComp.lowBodyFat(e(13.99), EstimateSex.F))
        assertFalse(BodyComp.lowBodyFat(e(14.0), EstimateSex.F))
        assertTrue(BodyComp.lowBodyFat(e(5.99), EstimateSex.M))
        assertFalse(BodyComp.lowBodyFat(e(6.0), EstimateSex.M))
    }

    // ---- Floors under every adaptive factor and input ----

    @Test fun floorsAreNeverViolatedWhateverTheFactorGoalOrBodyFat() {
        var n = 0
        for (sex in sexes) for (kg in listOf(25.0, 45.0, 70.0, 120.0, 350.0)) for (cm in listOf(120.0, 160.0, 220.0))
            for (age in listOf(18, 40, 90)) for (act in Activity.entries) for (goal in Goal.entries)
                for (factor in listOf(0.01, 0.75, 1.0, 1.35, 3.0, Double.NaN, -1.0)) for (bf in listOf(null, 3.0, 45.0)) for (custom in listOf(null, 0, 800, 6000)) {
                    val t = TargetMath.compute(
                        TargetInput(sex, kg, cm, age, act, goal, ratePctPerWeek = 1.0, customKcal = custom, bodyFatPct = bf, tdeeFactor = factor),
                    )
                    n++
                    val mifflin = Energy.bmrMifflin(sex, kg, cm, age)
                    assertTrue(t.floorKcal >= TargetMath.sexFloor(sex) && t.floorKcal >= mifflin - 1e-6, "floor ${t.floorKcal} < $mifflin")
                    assertEquals(0, t.floorKcal % 50)
                    if (goal == Goal.TRACK) assertNull(t.kcal) else assertTrue(t.kcal!! >= t.floorKcal, "$sex $kg $cm $age $act $goal f=$factor bf=$bf c=$custom → ${t.kcal} < ${t.floorKcal}")
                    assertTrue(t.tdee.isFinite() && t.tdee > 0)
                }
        assertTrue(n > 10_000)
    }

    @Test fun theAdaptiveStepNeverMovesMoreThan150EvenFromAWildCandidate() {
        for (prev in listOf(1500.0, 2200.0, 3500.0)) for (cand in listOf(0.0, 900.0, prev, 5000.0, 1e9)) {
            val s = AdaptiveTdee.step(prev, cand)
            assertTrue(abs(s - prev) <= 150.0 + 1e-9, "$prev → $cand gave $s")
        }
    }
}
