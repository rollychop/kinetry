package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TargetsTest {
    private val man = TargetInput(EstimateSex.M, 70.0, 175.0, 30, Activity.MODERATE, Goal.MAINTAIN)

    /** BN §6: female, TDEE 1500, deficit 400, BMR 1269 → max(1100, 1269, 1200) = 1269, shown as 1300. */
    @Test fun floorVectorRoundsUp() {
        val (kcal, applied) = TargetMath.loseTarget(1500.0, 400.0, 1269.0, EstimateSex.F)
        assertTrue(applied)
        assertEquals(1300, kcal)
    }

    /** BN §6: 70 kg at 0.5 %/week → 0.35 kg/week → 385 kcal/day. */
    @Test fun deficitVector() = assertEquals(385.0, TargetMath.deficit(70.0, 0.5, 3000.0), 1e-9)

    @Test fun deficitCaps() {
        // 25% of TDEE caps a small person's deficit; 750 caps a large one's; the rate stops at 1%.
        assertEquals(0.25 * 1400, TargetMath.deficit(90.0, 0.75, 1400.0), 1e-9)
        assertEquals(750.0, TargetMath.deficit(150.0, 0.75, 4000.0), 1e-9)
        assertEquals(TargetMath.deficit(100.0, 1.0, 5000.0), TargetMath.deficit(100.0, 3.0, 5000.0), 1e-9)
    }

    @Test fun surplusCaps() {
        assertEquals(125.0, TargetMath.surplus(2500.0, 5.0), 1e-9)
        assertEquals(500.0, TargetMath.surplus(4000.0, 15.0), 1e-9)
        assertEquals(2000 * 0.15, TargetMath.surplus(2000.0, 20.0), 1e-9)
    }

    @Test fun roundingToFifty() {
        assertEquals(2550, TargetMath.round50(2555.6, false))
        assertEquals(2600, TargetMath.round50(2575.0, false))
        assertEquals(1300, TargetMath.round50(1251.0, true))
        assertEquals(1500, TargetMath.round50(1500.0, true), "a floor already on 50 stays")
    }

    @Test fun sexFloors() {
        assertEquals(1200, TargetMath.sexFloor(EstimateSex.F))
        assertEquals(1500, TargetMath.sexFloor(EstimateSex.M))
        assertEquals(1500, TargetMath.sexFloor(EstimateSex.X), "not said takes the higher floor")
    }

    @Test fun neverBelowBmrOrFloor() {
        val small = TargetInput(EstimateSex.F, 48.0, 152.0, 30, Activity.SEDENTARY, Goal.LOSE, ratePctPerWeek = 0.75)
        val t = TargetMath.compute(small)
        assertTrue(t.floorApplied)
        assertTrue(t.kcal!! >= t.bmr)
        assertTrue(t.kcal!! >= 1200)
        assertEquals(0, t.kcal!! % 50)
    }

    @Test fun maintainIsTdeeRounded() {
        val t = TargetMath.compute(man)
        assertEquals(TargetMath.round50(1648.75 * 1.55, false), t.kcal)
        assertFalse(t.floorApplied)
    }

    @Test fun loseSteadyForTheReferenceMan() {
        val t = TargetMath.compute(man.copy(goal = Goal.LOSE))
        // TDEE 2555.6 − 385 = 2170.6 → 2150.
        assertEquals(2150, t.kcal)
        assertEquals(385.0, t.adjustment, 1e-9)
    }

    @Test fun justTrackHasNoEnergyTarget() {
        val t = TargetMath.compute(man.copy(goal = Goal.TRACK, customKcal = 1800))
        assertNull(t.kcal)
        assertEquals(25, t.fibreG)
    }

    @Test fun noLoseAtBmi184() {
        // 1.70 m: BMI 18.4 is 53.2 kg.
        val kg = 18.4 * 1.7 * 1.7
        assertFalse(TargetMath.loseAllowed(kg, 170.0))
        assertTrue(TargetMath.loseAllowed(18.5 * 1.7 * 1.7 + 0.01, 170.0))
        // An old Lose goal works out as Maintain below 18.5.
        val t = TargetMath.compute(TargetInput(EstimateSex.F, kg, 170.0, 25, Activity.LIGHT, Goal.LOSE))
        assertEquals(0.0, t.adjustment)
        assertEquals(53.465, TargetMath.minGoalWeight(170.0), 1e-9)
    }

    @Test fun customTargetClampedAtTheFloor() {
        val input = TargetInput(EstimateSex.F, 58.0, 160.0, 30, Activity.SEDENTARY, Goal.LOSE, customKcal = 900)
        val t = TargetMath.compute(input)
        assertTrue(t.customClamped)
        assertEquals(t.floorKcal, t.kcal)
        assertEquals(1300, t.floorKcal, "max(BMR 1269, 1200) rounded up")
        assertTrue(TargetMath.needsConfirm(5001))
        assertFalse(TargetMath.needsConfirm(5000))
        assertEquals(1800 to false, TargetMath.clampCustom(1800, 1300))
    }

    @Test fun protein() {
        // Moderate, maintain: 1.2 g/kg.
        assertEquals(84, TargetMath.protein(man))
        // Sedentary or just tracking: 1.0.
        assertEquals(70, TargetMath.protein(man.copy(activity = Activity.SEDENTARY)))
        assertEquals(70, TargetMath.protein(man.copy(goal = Goal.TRACK)))
        // Building muscle, or losing while training: 1.6.
        assertEquals(112, TargetMath.protein(man.copy(goal = Goal.GAIN)))
        assertEquals(112, TargetMath.protein(man.copy(goal = Goal.LOSE)))
        // Above the typical range the reference weight is the weight at the top of it (Asian 22.9 at 1.75 m = 70.13 kg).
        val heavy = man.copy(kg = 95.0)
        assertEquals((22.9 * 1.75 * 1.75 * 1.2).let { Math.round(it).toInt() }, TargetMath.protein(heavy))
        assertEquals((24.9 * 1.75 * 1.75 * 1.2).let { Math.round(it).toInt() }, TargetMath.protein(heavy.copy(cutoffs = BmiCutoffs.WHO)))
        assertEquals(112, TargetMath.protein(man, higherFatAtTypicalWeight = true))
    }

    @Test fun water() {
        assertEquals(8, TargetMath.glasses(TargetMath.waterMl(EstimateSex.F)))
        assertEquals(10, TargetMath.glasses(TargetMath.waterMl(EstimateSex.M)))
        assertEquals(9, TargetMath.glasses(TargetMath.waterMl(EstimateSex.X)))
    }

    @Test fun paceOptions() {
        assertEquals(listOf(0.25, 0.5, 0.75), Pace.entries.map { it.pctPerWeek })
        assertEquals(Pace.STEADY, Pace.of(0.5))
    }
}
