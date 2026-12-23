package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** D3 additions to the targets: Katch–McArdle only with a body fat value, the insight's protein, the adaptive factor. */
class TargetsBodyTest {
    private val base = TargetInput(EstimateSex.M, 70.0, 175.0, 30, Activity.MODERATE, Goal.MAINTAIN)

    @Test fun withoutBodyFatItIsMifflinAlone() {
        val t = TargetMath.compute(base)
        assertEquals(1648.75, t.bmr, 1e-9)
        assertEquals(1648.75, t.bmrMifflin, 1e-9)
        assertNull(t.bmrKatch)
        assertEquals(t.tdee, t.tdeePrior, 1e-9)
    }

    @Test fun withBodyFatTheBmrIsTheMeanOfBoth() {
        // 20% of 70 kg: LBM 56 kg, Katch 1579.6 (BN §6).
        val t = TargetMath.compute(base.copy(bodyFatPct = 20.0))
        assertEquals(1579.6, t.bmrKatch!!, 1e-9)
        assertEquals((1648.75 + 1579.6) / 2, t.bmr, 1e-9)
        assertEquals(t.bmr * 1.55, t.tdeePrior, 1e-9)
        // The floor stays Mifflin's.
        assertEquals(TargetMath.floor(1648.75, EstimateSex.M), t.floorKcal)
    }

    @Test fun implausibleBodyFatIsIgnored() {
        assertNull(TargetMath.compute(base.copy(bodyFatPct = 0.0)).bmrKatch)
        assertNull(TargetMath.compute(base.copy(bodyFatPct = Double.NaN)).bmrKatch)
    }

    @Test fun insightRaisesProteinTo16() {
        val plain = TargetMath.compute(base.copy(activity = Activity.SEDENTARY)).proteinG
        val insight = TargetMath.compute(base.copy(activity = Activity.SEDENTARY, higherFatAtTypicalWeight = true)).proteinG
        assertEquals(70, plain)
        assertEquals(112, insight)
    }

    @Test fun adaptiveFactorScalesEnergyUse() {
        val t = TargetMath.compute(base.copy(tdeeFactor = 0.9))
        assertEquals(t.tdeePrior * 0.9, t.tdee, 1e-9)
        assertEquals(TargetMath.round50(t.tdeePrior * 0.9, false), t.kcal)
    }
}
