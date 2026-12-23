package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PortionsTest {
    private val dal = Per100(Nutrients(110.0, 5.5, 14.0, 3.6, 3.0), oilG = 1.6)

    @Test fun recomputeFromPer100() {
        val r = Portions.compute(dal, 150.0)
        assertEquals(165.0, r.totals.kcal, 1e-9)
        assertEquals(8.25, r.totals.protein, 1e-9)
        // Doubling grams doubles everything (no scaling of old totals involved).
        assertEquals(330.0, Portions.compute(dal, 300.0).totals.kcal, 1e-9)
    }

    @Test fun oilLevelOnThePer100Basis() {
        // 150 g holds 2.4 g of added oil. Rich adds 75% of it (1.8 g fat, 16.2 kcal); Light removes half (1.2 g, 10.8 kcal).
        val rich = Portions.compute(dal, 150.0, OilLevel.RICH)
        assertEquals(165.0 + 16.2, rich.totals.kcal, 1e-9)
        assertEquals(5.4 + 1.8, rich.totals.fat, 1e-9)
        val light = Portions.compute(dal, 150.0, OilLevel.LIGHT)
        assertEquals(165.0 - 10.8, light.totals.kcal, 1e-9)
        // A food with no oil value ignores the level.
        val rice = Per100(Nutrients(130.0, 2.6, 28.0, 0.3, 0.4))
        assertEquals(195.0, Portions.compute(rice, 150.0, OilLevel.RICH).totals.kcal, 1e-9)
    }

    @Test fun rangeLogsTheMidpoint() {
        val biryani = Per100(Nutrients(180.0, 7.0, 22.0, 7.0, 1.0), kcalLow = 150.0, kcalHigh = 220.0)
        val r = Portions.compute(biryani, 200.0)
        assertEquals(300.0, r.kcalLow!!, 1e-9)
        assertEquals(440.0, r.kcalHigh!!, 1e-9)
        assertEquals(370.0, r.totals.kcal, 1e-9)
    }

    @Test fun countUnitsAndSizes() {
        assertTrue(Portions.isCountUnit("roti"))
        assertTrue(!Portions.isCountUnit("katori"))
        assertEquals(80.0, Portions.grams(40.0, 2.0), 1e-9)
        assertEquals(42.0, Portions.grams(60.0, 1.0, SizeTag.S), 1e-9)
        assertEquals(84.0, Portions.grams(60.0, 1.0, SizeTag.L), 1e-9)
        assertEquals(150, Portions.snapGrams(151.0))
        assertEquals(5, Portions.snapGrams(0.0))
    }

    @Test fun customFoodBasis() {
        val values = Nutrients(250.0, 6.0, 30.0, 12.0, 2.0)
        // Per 100 g: as typed.
        assertEquals(values, Portions.customPer100(Portions.Basis.PER_100G, values, null)!!.nutrients)
        // Per serving with a weight: per 100 g derived (a 50 g serving → ×2).
        assertEquals(500.0, Portions.customPer100(Portions.Basis.PER_SERVING, values, 50.0)!!.nutrients.kcal, 1e-9)
        // Per serving without a weight: servings only.
        assertNull(Portions.customPer100(Portions.Basis.PER_SERVING, values, null))
        assertEquals(375.0, Portions.perServing(values, 1.5).kcal, 1e-9)
    }
}
