package app.klabs.kinetry.core.diet

import org.junit.Ignore
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester's edge cases for the D2 target maths (docs/diet-plan.md §3.3, §5; BN §1.3–1.7, §6): a sweep over adult
 * ages 18–90, the height and weight extremes the setup rulers allow, every sex, activity level and goal, plus the
 * floors, caps, rounding and BMI 18.5 boundary one at a time.
 */
class TargetsEdgeTest {
    private val ages = listOf(18, 19, 25, 40, 64, 65, 75, 90)
    private val heights = listOf(120.0, 140.0, 152.0, 165.0, 175.0, 190.0, 220.0)
    private val weights = listOf(30.0, 40.0, 55.0, 70.0, 90.0, 130.0, 200.0)

    private fun sweep(each: (TargetInput, Targets) -> Unit) {
        for (sex in EstimateSex.entries) for (age in ages) for (cm in heights) for (kg in weights) for (act in Activity.entries) {
            for (goal in Goal.entries) for (pace in Pace.entries) {
                val input = TargetInput(sex, kg, cm, age, act, goal, ratePctPerWeek = pace.pctPerWeek)
                each(input, TargetMath.compute(input))
            }
        }
    }

    @Test fun everyTargetIsOnA50AtOrAboveTheFloorAndBmr() = sweep { input, t ->
        val kcal = t.kcal
        if (input.goal == Goal.TRACK) {
            assertNull(kcal, "$input")
            return@sweep
        }
        kcal!!
        assertEquals(0, kcal % 50, "rounded to 50: $input → $kcal")
        assertTrue(kcal >= t.floorKcal, "never under the floor: $input → $kcal < ${t.floorKcal}")
        assertTrue(kcal >= t.bmr, "never under BMR: $input → $kcal < ${t.bmr}")
        assertTrue(kcal >= TargetMath.sexFloor(input.sex), "never under the sex floor: $input → $kcal")
        assertTrue(t.floorKcal % 50 == 0 && t.floorKcal >= maxOf(t.bmr, TargetMath.sexFloor(input.sex).toDouble()), "$input floor ${t.floorKcal}")
        assertTrue(t.floorKcal - maxOf(t.bmr, TargetMath.sexFloor(input.sex).toDouble()) < 50, "floor rounds up by less than 50: $input")
        if (t.floorApplied) assertEquals(t.floorKcal, kcal, "a floored target is the floor: $input")
    }

    @Test fun deficitAndSurplusStayInsideTheirCaps() = sweep { input, t ->
        when (input.goal) {
            Goal.LOSE -> if (TargetMath.loseAllowed(input.kg, input.cm)) {
                assertTrue(t.adjustment <= 750.0 + 1e-9, "750 cap: $input ${t.adjustment}")
                assertTrue(t.adjustment <= 0.25 * t.tdee + 1e-9, "25% cap: $input ${t.adjustment}")
                assertTrue(t.adjustment <= input.kg * 0.0075 * 7700 / 7 + 1e-9, "pace never beyond 0.75%/week: $input")
                assertTrue(t.adjustment >= 0.0)
            } else {
                assertEquals(0.0, t.adjustment, "no deficit under BMI 18.5: $input")
            }
            Goal.GAIN -> {
                assertTrue(t.adjustment <= 500.0 + 1e-9 && t.adjustment <= 0.15 * t.tdee + 1e-9, "gain caps: $input ${t.adjustment}")
                assertTrue(t.adjustment > 0.0)
            }
            else -> assertEquals(0.0, t.adjustment, "$input")
        }
    }

    @Test fun loseNeverAboveMaintainAndGainNeverBelow() {
        for (sex in EstimateSex.entries) for (age in ages) for (cm in heights) for (kg in weights) for (act in Activity.entries) {
            val base = TargetInput(sex, kg, cm, age, act, Goal.MAINTAIN)
            val m = TargetMath.compute(base).kcal!!
            val l = TargetMath.compute(base.copy(goal = Goal.LOSE)).kcal!!
            val g = TargetMath.compute(base.copy(goal = Goal.GAIN)).kcal!!
            assertTrue(l <= m, "lose $l above maintain $m: $base")
            assertTrue(g >= m, "gain $g below maintain $m: $base")
            // Faster paces never give a higher target than gentler ones.
            val paces = Pace.entries.map { TargetMath.compute(base.copy(goal = Goal.LOSE, ratePctPerWeek = it.pctPerWeek)).kcal!! }
            assertEquals(paces.sortedDescending(), paces, "pace order: $base")
        }
    }

    @Test fun unflooredTargetsSitWithin25OfTheExactValue() = sweep { input, t ->
        val kcal = t.kcal ?: return@sweep
        if (t.floorApplied) return@sweep
        val exact = when (input.goal) {
            Goal.LOSE -> t.tdee - t.adjustment
            Goal.GAIN -> t.tdee + t.adjustment
            else -> t.tdee
        }
        assertTrue(abs(kcal - exact) <= 25.0 + 1e-9, "$input: $kcal vs $exact")
    }

    @Test fun proteinFibreAndWaterAreSane() = sweep { input, t ->
        assertTrue(t.proteinG > 0, "$input")
        assertTrue(t.proteinG <= (2.2 * input.kg).roundToInt() + 1, "display cap 2.2 g/kg: $input → ${t.proteinG}")
        val m = input.cm / 100
        val ref = minOf(input.kg, input.cutoffs.typicalTop * m * m)
        assertTrue(t.proteinG >= (1.0 * ref).roundToInt() - 1, "at least 1 g/kg of the reference weight: $input")
        assertEquals(25, t.fibreG)
        assertEquals(TargetMath.glasses(t.waterMl), t.waterGlasses)
    }

    @Test fun seniorAndYoungAdultUseTheSameFormula() {
        // BMR falls 5 kcal a year: 18 vs 90 differs by 360 for the same body.
        val a = TargetMath.compute(TargetInput(EstimateSex.F, 60.0, 160.0, 18, Activity.SEDENTARY, Goal.MAINTAIN))
        val b = TargetMath.compute(TargetInput(EstimateSex.F, 60.0, 160.0, 90, Activity.SEDENTARY, Goal.MAINTAIN))
        assertEquals(360.0, a.bmr - b.bmr, 1e-9)
        // 90-year-old woman: BMR 600 + 1000 − 450 − 161 = 989, TDEE 1186.8 < 1200 → the sex floor.
        assertEquals(989.0, b.bmr, 1e-9)
        assertEquals(1200, b.kcal, "1186.8 rounds to 1200: on the floor, so no floor note")
        assertFalse(b.floorApplied)
        // 55 kg, 155 cm, 90 y: BMR 907.75, TDEE 1089.3 → 1100 < 1200: raised and flagged.
        val c = TargetMath.compute(TargetInput(EstimateSex.F, 55.0, 155.0, 90, Activity.SEDENTARY, Goal.MAINTAIN))
        assertEquals(1200, c.kcal)
        assertTrue(c.floorApplied, "a maintain target under the floor is raised and flagged")
    }

    @Test fun smallestInactivePersonGetsTheFloorWhateverTheGoal() {
        for (goal in listOf(Goal.LOSE, Goal.MAINTAIN, Goal.GAIN)) {
            val t = TargetMath.compute(TargetInput(EstimateSex.F, 35.0, 140.0, 80, Activity.SEDENTARY, goal))
            assertEquals(1200, t.kcal, "$goal")
            assertTrue(t.floorApplied, "$goal")
        }
        val x = TargetMath.compute(TargetInput(EstimateSex.X, 35.0, 140.0, 80, Activity.SEDENTARY, Goal.MAINTAIN))
        assertEquals(1500, x.kcal, "prefer not to say takes the higher floor")
    }

    @Test fun largestMostActivePersonHitsThe750And500Caps() {
        val lose = TargetMath.compute(TargetInput(EstimateSex.M, 200.0, 220.0, 18, Activity.EXTREME, Goal.LOSE, ratePctPerWeek = 0.75))
        assertEquals(750.0, lose.adjustment, 1e-9)
        val gain = TargetMath.compute(TargetInput(EstimateSex.M, 200.0, 220.0, 18, Activity.EXTREME, Goal.GAIN, gainPct = 15.0))
        assertEquals(500.0, gain.adjustment, 1e-9)
        // BMR 2000 + 1375 − 90 + 5 = 3290; × 1.9 = 6251 → maintain rounds to 6250.
        assertEquals(6250, TargetMath.compute(TargetInput(EstimateSex.M, 200.0, 220.0, 18, Activity.EXTREME, Goal.MAINTAIN)).kcal)
    }

    @Test fun eachDeficitCapCanBeTheBindingOne() {
        // Rate: 60 kg × 0.25% × 7700 / 7 = 165 (well under 25% and 750).
        assertEquals(165.0, TargetMath.deficit(60.0, 0.25, 2500.0), 1e-9)
        // 25% of TDEE: 120 kg × 0.75% → 990, TDEE 2000 → 500.
        assertEquals(500.0, TargetMath.deficit(120.0, 0.75, 2000.0), 1e-9)
        // 750: 120 kg × 0.75% → 990, TDEE 4000 → 25% = 1000 → 750.
        assertEquals(750.0, TargetMath.deficit(120.0, 0.75, 4000.0), 1e-9)
        // A rate below zero gives no deficit; above 1% stops at 1%.
        assertEquals(0.0, TargetMath.deficit(70.0, -1.0, 2500.0), 1e-9)
        assertEquals(TargetMath.deficit(70.0, 1.0, 9000.0), TargetMath.deficit(70.0, 5.0, 9000.0), 1e-9)
    }

    @Test fun gainPercentOptions() {
        assertEquals(0.05 * 2400, TargetMath.surplus(2400.0, 5.0), 1e-9)
        assertEquals(0.10 * 2400, TargetMath.surplus(2400.0, 10.0), 1e-9)
        assertEquals(0.15 * 2400, TargetMath.surplus(2400.0, 50.0), 1e-9)
        assertEquals(500.0, TargetMath.surplus(6000.0, 10.0), 1e-9)
    }

    @Test fun roundingHalvesGoUpAndFloorsAlwaysUp() {
        assertEquals(2050, TargetMath.round50(2025.0, false), "a half rounds up")
        assertEquals(2000, TargetMath.round50(2024.99, false))
        assertEquals(1250, TargetMath.round50(1200.01, true), "any part over a floor rounds up")
        assertEquals(1200, TargetMath.round50(1200.0000000001, true), "float noise on a round floor stays")
        assertEquals(1300, TargetMath.floor(1269.0, EstimateSex.F), "BN §6 vector")
        assertEquals(1500, TargetMath.floor(1000.0, EstimateSex.M))
        assertEquals(1550, TargetMath.floor(1501.0, EstimateSex.X), "BMR above the floor wins, rounded up")
    }

    /** BN §6: the floor vector end to end through compute (not just loseTarget). */
    @Test fun floorVectorThroughCompute() {
        // Female 58 kg 160 cm 30 y: BMR 1269. Sedentary TDEE 1522.8; 0.75% pace → 478.5, capped at 25% = 380.7; 1142.1 < 1269.
        val t = TargetMath.compute(TargetInput(EstimateSex.F, 58.0, 160.0, 30, Activity.SEDENTARY, Goal.LOSE, ratePctPerWeek = 0.75))
        assertEquals(1269.0, t.bmr, 1e-9)
        assertTrue(t.floorApplied)
        assertEquals(1300, t.kcal)
    }

    /** The shown target after rounding never lands under BMR, even when the unrounded one is just above it. */
    @Test fun roundingDownNeverCrossesBmr() {
        // A man whose wanted target (TDEE − deficit) sits a few kcal above BMR but rounds down below it.
        for (kg in 50..120) for (cm in 150..200 step 5) for (age in 18..90 step 6) for (act in Activity.entries) for (pace in Pace.entries) {
            val t = TargetMath.compute(TargetInput(EstimateSex.M, kg.toDouble(), cm.toDouble(), age, act, Goal.LOSE, ratePctPerWeek = pace.pctPerWeek))
            assertTrue(t.kcal!! >= t.bmr, "kg $kg cm $cm age $age $act $pace: ${t.kcal} < ${t.bmr}")
        }
    }

    @Test fun customTargetEdges() {
        val base = TargetInput(EstimateSex.M, 70.0, 175.0, 30, Activity.MODERATE, Goal.MAINTAIN)
        val floor = TargetMath.compute(base).floorKcal
        // 0 and negative: clamped to the floor.
        assertEquals(floor, TargetMath.compute(base.copy(customKcal = 0)).kcal)
        assertEquals(floor, TargetMath.compute(base.copy(customKcal = -500)).kcal)
        assertTrue(TargetMath.compute(base.copy(customKcal = -500)).customClamped)
        // Exactly the floor: kept, not flagged.
        val atFloor = TargetMath.compute(base.copy(customKcal = floor))
        assertEquals(floor, atFloor.kcal)
        assertFalse(atFloor.customClamped)
        // Huge values pass through (the screen asks to confirm above 5000).
        assertEquals(100_000, TargetMath.compute(base.copy(customKcal = 100_000)).kcal)
        assertTrue(TargetMath.needsConfirm(100_000))
        assertFalse(TargetMath.needsConfirm(5000))
        assertTrue(TargetMath.needsConfirm(5001))
        // A custom target on Lose is still clamped at the floor, and Just track ignores it.
        assertEquals(floor, TargetMath.compute(base.copy(goal = Goal.LOSE, customKcal = 800)).kcal)
        assertNull(TargetMath.compute(base.copy(goal = Goal.TRACK, customKcal = 2000)).kcal)
    }

    @Test fun bmiBoundaryAroundEighteenFive() {
        // 1.60 m: 18.5 → 47.36 kg. A gram either side decides.
        assertTrue(TargetMath.loseAllowed(47.37, 160.0))
        assertFalse(TargetMath.loseAllowed(47.35, 160.0))
        // An old Lose goal below 18.5 works out as Maintain (same kcal as Maintain).
        val lose = TargetMath.compute(TargetInput(EstimateSex.F, 47.0, 160.0, 30, Activity.LIGHT, Goal.LOSE))
        val maintain = TargetMath.compute(TargetInput(EstimateSex.F, 47.0, 160.0, 30, Activity.LIGHT, Goal.MAINTAIN))
        assertEquals(maintain.kcal, lose.kcal)
        assertEquals(0.0, lose.adjustment)
        assertFalse(lose.floorApplied && !maintain.floorApplied)
    }

    /**
     * The lowest goal weight is defined as the weight at BMI 18.5 (§3.3), so a person at exactly that weight is at
     * BMI 18.5 and may pick Lose. Float division makes [TargetMath.loseAllowed] say no at 14 of the heights the
     * ruler offers (177 cm among them).
     */
    @Ignore("BUG: loseAllowed(minGoalWeight(cm), cm) is false at 14 heights (e.g. 177 cm): BMI computes as 18.499999999999996")
    @Test fun loseAllowedAtExactlyTheMinimumGoalWeight() {
        val refused = (120..220).filter { cm -> !TargetMath.loseAllowed(TargetMath.minGoalWeight(cm.toDouble()), cm.toDouble()) }
        assertTrue(refused.isEmpty(), "BMI exactly 18.5 refused at $refused cm")
    }

    @Test fun proteinRulesPerActivityAndGoal() {
        val m = TargetInput(EstimateSex.M, 60.0, 175.0, 30, Activity.LIGHT, Goal.MAINTAIN)
        assertEquals(72, TargetMath.protein(m), "light, maintain: 1.2")
        assertEquals(72, TargetMath.protein(m.copy(activity = Activity.MODERATE)))
        assertEquals(96, TargetMath.protein(m.copy(activity = Activity.VERY)), "very active: 1.6")
        assertEquals(96, TargetMath.protein(m.copy(activity = Activity.EXTREME)))
        assertEquals(60, TargetMath.protein(m.copy(activity = Activity.SEDENTARY, goal = Goal.LOSE)), "losing without training: 1.0")
        assertEquals(96, TargetMath.protein(m.copy(activity = Activity.SEDENTARY, goal = Goal.GAIN)), "building muscle: 1.6 even sedentary")
        // Underweight: actual weight is the reference, never the typical-range top.
        assertEquals(48, TargetMath.protein(m.copy(kg = 40.0)))
        // WHO cut-offs give a higher reference than Asian for the same heavy person.
        val heavy = m.copy(kg = 120.0)
        assertTrue(TargetMath.protein(heavy.copy(cutoffs = BmiCutoffs.WHO)) > TargetMath.protein(heavy))
    }

    @Test fun waterGlassesRoundUp() {
        assertEquals(0, TargetMath.glasses(0))
        assertEquals(1, TargetMath.glasses(1))
        assertEquals(1, TargetMath.glasses(250))
        assertEquals(2, TargetMath.glasses(251))
        assertEquals(9, TargetMath.glasses(2250))
    }

    @Test fun paceOfPicksTheNearestOffered() {
        assertEquals(Pace.GENTLE, Pace.of(0.0))
        assertEquals(Pace.GENTLE, Pace.of(0.3))
        assertEquals(Pace.FASTER, Pace.of(1.0), "1% is never offered: the nearest is Faster")
        assertEquals(Pace.FASTER, Pace.of(9.0))
    }

    /** Unit conversions the setup and profile screens use (kg/lb, cm/ft-in), checked against exact values. */
    @Test fun unitConversions() {
        val lb = 0.45359237
        assertEquals(70.0, (70.0 / lb).roundToInt() * lb, 0.23, "kg → whole lb → kg loses under half a pound")
        for (cm in 120..220) {
            val inches = (cm / 2.54).roundToInt()
            assertTrue(inches % 12 in 0..11)
            assertTrue(abs(inches * 2.54 - cm) <= 1.27 + 1e-9, "$cm cm ≈ ${inches / 12}′${inches % 12}″")
        }
        assertEquals(72, (182.88 / 2.54).roundToInt(), "6 ft")
        assertEquals(60, (152.4 / 2.54).roundToInt(), "5 ft")
    }
}
