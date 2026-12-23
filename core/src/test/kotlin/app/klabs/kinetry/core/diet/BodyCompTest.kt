package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** BN §6 body-fat vectors, BMI classes in both sets, WHtR bands, the combine rule, the insight and low-fat note. */
class BodyCompTest {
    private val m = EstimateSex.M
    private val f = EstimateSex.F

    // BN §6 vectors
    @Test fun navyMale() = assertEquals(16.94, BodyComp.navyMale(175.0, 85.0, 38.0)!!, 0.01)
    @Test fun navyFemale() = assertEquals(30.31, BodyComp.navyFemale(160.0, 75.0, 98.0, 32.0)!!, 0.01)
    @Test fun rfmMale() = assertEquals(22.82, BodyComp.rfm(m, 175.0, 85.0), 0.01)
    @Test fun rfmFemale() = assertEquals(33.33, BodyComp.rfm(f, 160.0, 75.0), 0.01)
    @Test fun deurenbergMale() = assertEquals(18.13, BodyComp.deurenberg(m, BodyComp.bmi(70.0, 175.0), 30), 0.01)
    @Test fun deurenbergFemale() = assertEquals(28.69, BodyComp.deurenberg(f, BodyComp.bmi(58.0, 160.0), 30), 0.01)

    @Test fun notSaidAveragesTheFormulas() {
        val r = BodyComp.rfm(EstimateSex.X, 170.0, 80.0)
        assertEquals((BodyComp.rfm(m, 170.0, 80.0) + BodyComp.rfm(f, 170.0, 80.0)) / 2, r, 1e-9)
        val d = BodyComp.deurenberg(EstimateSex.X, 23.0, 40)
        assertEquals((BodyComp.deurenberg(m, 23.0, 40) + BodyComp.deurenberg(f, 23.0, 40)) / 2, d, 1e-9)
        val n = BodyComp.navy(EstimateSex.X, 170.0, 80.0, 35.0, 98.0)!!.first
        assertEquals((BodyComp.navyMale(170.0, 80.0, 35.0)!! + BodyComp.navyFemale(170.0, 80.0, 98.0, 35.0)!!) / 2, n, 1e-9)
        // Without the hip, "not said" has no Navy value.
        assertNull(BodyComp.navy(EstimateSex.X, 170.0, 80.0, 35.0, null))
    }

    @Test fun navyGuards() {
        assertNull(BodyComp.navyMale(175.0, 38.0, 38.0), "waist − neck ≤ 0 is rejected")
        assertNull(BodyComp.navyFemale(160.0, 10.0, 10.0, 40.0), "waist + hip − neck ≤ 0 is rejected")
        assertNull(BodyComp.navy(f, 160.0, 75.0, 32.0, null), "women need the hip")
        val (v, remeasure) = BodyComp.navy(m, 175.0, 40.0, 38.0, null)!!
        assertTrue(v >= 3.0 && remeasure, "a tiny waist − neck gives an implausible value: clamped, re-measure")
        assertFalse(BodyComp.navy(m, 175.0, 85.0, 38.0, null)!!.second)
    }

    @Test fun bmiClassesBothSets() {
        fun w(b: Double) = BodyComp.bmiClass(b, BmiCutoffs.WHO)
        fun a(b: Double) = BodyComp.bmiClass(b, BmiCutoffs.ASIAN)
        assertEquals(listOf(BmiClass.BELOW, BmiClass.TYPICAL, BmiClass.TYPICAL, BmiClass.ABOVE, BmiClass.ABOVE, BmiClass.HIGH), listOf(18.4, 18.5, 24.9, 25.0, 29.9, 30.0).map(::w))
        assertEquals(listOf(BmiClass.BELOW, BmiClass.TYPICAL, BmiClass.TYPICAL, BmiClass.ABOVE, BmiClass.ABOVE, BmiClass.HIGH), listOf(18.4, 18.5, 22.9, 23.0, 27.4, 27.5).map(::a))
    }

    @Test fun whtrBands() {
        assertEquals(0.5, BodyComp.whtr(85.0, 170.0), 1e-9)
        assertEquals(WhtrBand.UNDER_HALF, BodyComp.whtrBand(0.40))
        assertEquals(WhtrBand.UNDER_HALF, BodyComp.whtrBand(0.499))
        assertEquals(WhtrBand.ABOVE_HALF, BodyComp.whtrBand(0.50))
        assertEquals(WhtrBand.ABOVE_HALF, BodyComp.whtrBand(0.59))
        assertEquals(WhtrBand.WELL_ABOVE_HALF, BodyComp.whtrBand(0.60))
    }

    @Test fun combineRulePrefersDeviceThenTapeThenBmi() {
        val device = BodyComp.estimate(m, 175.0, 70.0, 30, 85.0, 38.0, null, devicePct = 21.0)!!
        assertEquals(BfMethod.DEVICE, device.method)
        assertEquals(18.0, device.low, 1e-9)
        // Navy + RFM: their mean, range covering both ± 3.
        val both = BodyComp.estimate(m, 175.0, 70.0, 30, 85.0, 38.0, null)!!
        val n = BodyComp.navyMale(175.0, 85.0, 38.0)!!
        val r = BodyComp.rfm(m, 175.0, 85.0)
        assertEquals(BfMethod.NAVY_RFM, both.method)
        assertEquals((n + r) / 2, both.pct, 1e-9)
        assertEquals(minOf(n, r) - 3, both.low, 1e-9)
        assertEquals(maxOf(n, r) + 3, both.high, 1e-9)
        // Waist without neck: RFM ± 5.
        val rfm = BodyComp.estimate(m, 175.0, 70.0, 30, 85.0, null, null)!!
        assertEquals(BfMethod.RFM, rfm.method)
        assertEquals(r - 5, rfm.low, 1e-9)
        // No waist: Deurenberg ± 6, only with weight and age.
        val d = BodyComp.estimate(m, 175.0, 70.0, 30, null, null, null)!!
        assertEquals(BfMethod.DEURENBERG, d.method)
        assertEquals(18.13, d.pct, 0.01)
        assertEquals(d.pct + 6, d.high, 1e-9)
        assertNull(BodyComp.estimate(m, 175.0, null, 30, null, null, null))
        assertNull(BodyComp.estimate(m, null, 70.0, 30, 85.0, 38.0, null))
        // A typo on the device value (0 or 99) isn't used.
        assertEquals(BfMethod.NAVY_RFM, BodyComp.estimate(m, 175.0, 70.0, 30, 85.0, 38.0, null, devicePct = 99.0)!!.method)
    }

    @Test fun notSaidWidensTheRange() {
        val x = BodyComp.estimate(EstimateSex.X, 170.0, null, null, 80.0, null, null)!!
        val r = BodyComp.rfm(EstimateSex.X, 170.0, 80.0)
        assertEquals(r - 5 - 2, x.low, 1e-9)
        assertEquals(r + 5 + 2, x.high, 1e-9)
    }

    @Test fun implausibleNavyFallsBackToRfmAndAsksToRemeasure() {
        val e = BodyComp.estimate(m, 175.0, 70.0, 30, 40.0, 38.0, null)!!
        assertEquals(BfMethod.RFM, e.method)
        assertTrue(e.remeasure)
    }

    @Test fun onlyTapeAndDeviceValuesFeedKatch() {
        assertTrue(BfMethod.NAVY.usableForBmr && BfMethod.RFM.usableForBmr && BfMethod.NAVY_RFM.usableForBmr && BfMethod.DEVICE.usableForBmr)
        assertFalse(BfMethod.DEURENBERG.usableForBmr)
    }

    @Test fun aboveTypicalByAgeAndSex() {
        assertEquals(19.0, BodyComp.aboveTypical(18, m))
        assertEquals(32.0, BodyComp.aboveTypical(39, f))
        assertEquals(21.0, BodyComp.aboveTypical(40, m))
        assertEquals(35.0, BodyComp.aboveTypical(70, f))
        assertEquals((24.0 + 35.0) / 2, BodyComp.aboveTypical(65, EstimateSex.X))
    }

    private fun bf(pct: Double, method: BfMethod = BfMethod.NAVY_RFM) = BfEstimate(pct, pct - 3, pct + 3, method)

    /** Truth table of the insight rule (BN §3.4), with missing inputs and Hide body fat. */
    @Test fun insightTruthTable() {
        // 70 kg, 175 cm: BMI 22.9, typical in both sets.
        fun ins(waist: Double?, b: BfEstimate?, hide: Boolean = false, kg: Double? = 70.0, age: Int? = 30, sex: EstimateSex = m) =
            BodyComp.insight(sex, age, kg, 175.0, waist, b, BmiCutoffs.ASIAN, hide)
        // Waist under half and under 90, body fat typical: nothing.
        assertNull(ins(80.0, bf(18.0)))
        // WHtR ≥ 0.5 (87.5 cm) holds: waist reason.
        assertEquals(Insight(waist = true, bodyFat = false), ins(88.0, bf(18.0)))
        // Body fat ≥ 19 + 2 with a small waist: body-fat reason only.
        assertEquals(Insight(waist = false, bodyFat = true), ins(80.0, bf(21.0)))
        // Just under the margin: nothing.
        assertNull(ins(80.0, bf(20.9)))
        // Both.
        assertEquals(Insight(waist = true, bodyFat = true), ins(90.0, bf(24.0)))
        // Hide body fat: the body-fat reason is dropped; the card then needs the waist reason.
        assertNull(ins(80.0, bf(21.0), hide = true))
        assertEquals(Insight(waist = true, bodyFat = false), ins(90.0, bf(24.0), hide = true))
        // A BMI-only estimate never counts.
        assertNull(ins(80.0, bf(30.0, BfMethod.DEURENBERG)))
        // Missing inputs: never.
        assertNull(ins(null, bf(30.0)))
        assertNull(ins(95.0, bf(30.0), kg = null))
        assertNull(ins(95.0, bf(30.0), age = null))
        assertNull(ins(95.0, bf(30.0), age = 17))
        // BMI not typical (above): never, whatever the waist.
        assertNull(BodyComp.insight(m, 30, 80.0, 175.0, 100.0, bf(30.0), BmiCutoffs.ASIAN, false))
        // Same person under WHO cut-offs (BMI 26.1 is above typical there too): never.
        assertNull(BodyComp.insight(m, 30, 80.0, 175.0, 100.0, bf(30.0), BmiCutoffs.WHO, false))
        // BMI 23.5: above typical for Asian, typical for WHO.
        assertNull(BodyComp.insight(m, 30, 72.0, 175.0, 92.0, null, BmiCutoffs.ASIAN, false))
        assertNotNull(BodyComp.insight(m, 30, 72.0, 175.0, 92.0, null, BmiCutoffs.WHO, false))
    }

    @Test fun waistCutOffsBySex() {
        // WHtR under 0.5 at 180 cm with an 89 cm waist; 90 is large for men.
        assertFalse(BodyComp.centralFat(m, 89.0, 180.0))
        assertTrue(BodyComp.centralFat(m, 90.0, 180.0))
        // Women: 80 cm, even with WHtR 0.47.
        assertTrue(BodyComp.centralFat(f, 80.0, 170.0))
        // Not said: waist-to-height only.
        assertFalse(BodyComp.centralFat(EstimateSex.X, 84.0, 170.0))
        assertTrue(BodyComp.centralFat(EstimateSex.X, 85.0, 170.0))
    }

    @Test fun lowBodyFatThresholds() {
        assertTrue(BodyComp.lowBodyFat(bf(13.9), f))
        assertFalse(BodyComp.lowBodyFat(bf(14.0), f))
        assertTrue(BodyComp.lowBodyFat(bf(5.9), m))
        assertFalse(BodyComp.lowBodyFat(bf(6.0), m))
        assertTrue(BodyComp.lowBodyFat(bf(9.9), EstimateSex.X))
    }
}
