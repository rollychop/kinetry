package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tester's edge cases for the D2 safety gate, the diary summary and portion maths (docs/diet-plan.md §2.2–2.5, §3). */
class DiaryPortionsSafetyEdgeTest {
    // --- Age gate (§3.1) ---

    @Test fun ageGateAcrossTheEighteenthYear() {
        val now = 2026
        // 2009: 17 by year → no question, minor.
        assertFalse(Safety.needsBirthdayQuestion(2009, now))
        assertEquals(AgeBand.MINOR, Safety.band(Safety.age(2009, now)))
        // 2008: exactly 18 by year → asked; "no" is 17, "yes" is 18.
        assertTrue(Safety.needsBirthdayQuestion(2008, now))
        assertEquals(AgeBand.MINOR, Safety.band(Safety.age(2008, now, hadBirthday = false)))
        assertEquals(AgeBand.ADULT, Safety.band(Safety.age(2008, now, hadBirthday = true)))
        // A leap-day birthday (29 Feb 2008) is still just the year 2008 here: same question, same answers.
        assertEquals(17, Safety.age(2008, now, hadBirthday = false))
        // 2007: 19 by year → no question, adult even if "no" was stored from an earlier year.
        assertEquals(19, Safety.age(2007, now, hadBirthday = false))
        // 64 is adult, 65 senior.
        assertEquals(AgeBand.ADULT, Safety.band(64))
        assertEquals(AgeBand.SENIOR, Safety.band(65))
    }

    @Test fun birthYearValidity() {
        assertTrue(Safety.validBirthYear(1900, 2026))
        assertTrue(Safety.validBirthYear(2026, 2026), "born this year is valid (and a minor)")
        assertEquals(AgeBand.MINOR, Safety.band(Safety.age(2026, 2026)))
        assertFalse(Safety.validBirthYear(2027, 2026), "future year")
        assertFalse(Safety.validBirthYear(0, 2026))
        assertFalse(Safety.validBirthYear(-5, 2026))
        assertFalse(Safety.validBirthYear(1899, 2026))
        // A future birth year gives a negative age: the mode stays the diary without numbers.
        assertEquals(DietMode.DIARY_NO_NUMBERS, Safety.mode(Safety.age(2030, 2026), NoTargetsReason.NONE, false, Goal.MAINTAIN, true))
    }

    @Test fun modeTruthTableForAdults() {
        for (age in listOf(18, 40, 65, 90)) {
            for (reason in listOf(null, NoTargetsReason.NONE, NoTargetsReason.PREGNANCY_OR_BREASTFEEDING, NoTargetsReason.HEALTH_CONDITION)) {
                for (justTrack in listOf(false, true)) for (goal in listOf(null) + Goal.entries) for (w in listOf(false, true)) {
                    val m = Safety.mode(age, reason, justTrack, goal, w)
                    val targets = reason == NoTargetsReason.NONE && !justTrack && goal != null && goal != Goal.TRACK && w
                    assertEquals(if (targets) DietMode.TARGETS else DietMode.TRACK, m, "age $age $reason jt=$justTrack $goal w=$w")
                }
            }
        }
        // Under 18 nothing unlocks numbers.
        for (age in listOf(0, 10, 17)) assertEquals(DietMode.DIARY_NO_NUMBERS, Safety.mode(age, NoTargetsReason.NONE, false, Goal.LOSE, true))
    }

    @Test fun safetyAnswersEveryCombination() {
        for (p in listOf(false, true)) for (e in listOf(false, true)) for (h in listOf(false, true)) {
            val r = SafetyAnswers(p, e, h).reason
            val want = when {
                p -> NoTargetsReason.PREGNANCY_OR_BREASTFEEDING
                e || h -> NoTargetsReason.HEALTH_CONDITION
                else -> NoTargetsReason.NONE
            }
            assertEquals(want, r, "p=$p e=$e h=$h")
        }
    }

    @Test fun flagThrottleAtTheBoundary() {
        val day = 86_400_000L
        assertFalse(Safety.canShowFlag(0, 14 * day - 1))
        assertTrue(Safety.canShowFlag(0, 14 * day))
        // A clock that went back (time zone or manual change) doesn't show the flag again early.
        assertFalse(Safety.canShowFlag(10 * day, 5 * day))
    }

    // --- Slots by time of day (§2.2) ---

    @Test fun slotForEveryHour() {
        val default = Diary.slots(earlyTea = false, lateNight = false)
        assertEquals(Diary.DEFAULT_SLOTS, default)
        val all = Diary.slots(earlyTea = true, lateNight = true)
        assertEquals(MealSlot.entries, all)
        val want = mapOf(
            7 to MealSlot.BREAKFAST, 10 to MealSlot.BREAKFAST, 11 to MealSlot.LUNCH, 15 to MealSlot.LUNCH,
            16 to MealSlot.SNACKS, 18 to MealSlot.SNACKS, 19 to MealSlot.DINNER, 22 to MealSlot.DINNER, 23 to MealSlot.DINNER,
        )
        for ((h, s) in want) assertEquals(s, Diary.slotAt(h, default), "hour $h")
        assertEquals(MealSlot.EARLY_TEA, Diary.slotAt(5, all))
        assertEquals(MealSlot.LATE_NIGHT, Diary.slotAt(23, all))
        assertEquals(MealSlot.LATE_NIGHT, Diary.slotAt(1, all))
        // Every hour of the day lands in a shown slot, whichever slots are shown.
        for (et in listOf(false, true)) for (ln in listOf(false, true)) {
            val shown = Diary.slots(et, ln)
            for (h in 0..23) assertTrue(Diary.slotAt(h, shown) in shown, "hour $h et=$et ln=$ln")
        }
    }

    @Test fun nextSlotLine() {
        val default = Diary.DEFAULT_SLOTS
        assertEquals(MealSlot.LUNCH, Diary.nextSlot(9, default))
        assertEquals(MealSlot.DINNER, Diary.nextSlot(17, default))
        assertNull(Diary.nextSlot(21, default), "nothing after dinner")
        assertEquals(MealSlot.LATE_NIGHT, Diary.nextSlot(21, Diary.slots(false, true)))
    }

    // --- Summary and plate balance (§2.2) ---

    @Test fun summaryTotalsSlotsAndPlate() {
        val items = listOf(
            DiaryItem(MealSlot.BREAKFAST, Nutrients(224.0, 7.2), FoodGroup.CEREAL, "roti", 2.0),
            DiaryItem(MealSlot.LUNCH, Nutrients(165.0, 8.25), FoodGroup.PULSE_PROTEIN, "katori", 1.0),
            DiaryItem(MealSlot.LUNCH, Nutrients(90.0), FoodGroup.DRINK, "glass", 1.0),
            DiaryItem(MealSlot.SNACKS, Nutrients(650.0), FoodGroup.OTHER),
            DiaryItem(MealSlot.DINNER, Nutrients(60.0), FoodGroup.VEG_FRUIT, "roti", 0.5),
        )
        val s = Diary.summary(items)
        assertEquals(1189.0, s.totals.kcal, 1e-9)
        assertEquals(255.0, s.bySlot.getValue(MealSlot.LUNCH).kcal, 1e-9)
        assertEquals(5, s.items)
        assertEquals(2, s.plate[PlateGroup.CEREALS], "2 roti count as 2 servings")
        assertEquals(1, s.plate[PlateGroup.PULSES_PROTEIN])
        assertEquals(1, s.plate[PlateGroup.VEG_FRUIT], "half a piece still counts as one serving")
        assertEquals(0, s.plate[PlateGroup.DAIRY])
        assertEquals(PlateGroup.entries.toSet(), s.plate.keys, "every group shows, zeros included")
        val empty = Diary.summary(emptyList())
        assertEquals(0.0, empty.totals.kcal)
        assertEquals(0, empty.items)
        assertTrue(empty.bySlot.isEmpty())
    }

    @Test fun unknownFoodGroupIsOther() {
        assertEquals(FoodGroup.OTHER, FoodGroup.of(null))
        assertEquals(FoodGroup.OTHER, FoodGroup.of("cereal"), "names are upper case")
        assertNull(Diary.plateGroup(FoodGroup.DRINK))
        assertNull(Diary.plateGroup(FoodGroup.FAT_SUGAR))
    }

    @Test fun glassTapsAtTheEdges() {
        assertEquals(1, Diary.tapGlass(0, 1, 8))
        assertEquals(0, Diary.tapGlass(1, 1, 8), "tapping the only filled glass empties it")
        assertEquals(8, Diary.tapGlass(3, 8, 8))
        assertEquals(7, Diary.tapGlass(8, 8, 8))
        assertEquals(10, Diary.tapGlass(0, 12, 10), "never above the total")
    }

    // --- Portions (§2.4, §5.3) ---

    private val dal = Per100(Nutrients(110.0, 5.5, 13.75, 3.67, 3.0), oilG = 1.6)

    @Test fun portionsRecomputeFromPer100AtEveryOilLevel() {
        val m = Portions.compute(dal, 150.0)
        assertEquals(165.0, m.totals.kcal, 1e-9)
        val light = Portions.compute(dal, 150.0, OilLevel.LIGHT)
        assertEquals(165.0 - 2.4 * 0.5 * 9, light.totals.kcal, 1e-9)
        val rich = Portions.compute(dal, 150.0, OilLevel.RICH)
        assertEquals(165.0 + 2.4 * 0.75 * 9, rich.totals.kcal, 1e-9)
        // Oil changes fat only; protein and fibre stay.
        assertEquals(m.totals.protein, rich.totals.protein, 1e-9)
        assertEquals(m.totals.fibre, light.totals.fibre, 1e-9)
        // A food with no oil value ignores the level.
        val plain = Per100(Nutrients(130.0, 2.7))
        assertEquals(Portions.compute(plain, 100.0).totals, Portions.compute(plain, 100.0, OilLevel.RICH).totals)
    }

    @Test fun zeroAndHugeGrams() {
        assertEquals(Nutrients.ZERO, Portions.compute(dal, 0.0).totals)
        assertEquals(Nutrients.ZERO.kcal, Portions.compute(dal, 0.0, OilLevel.LIGHT).totals.kcal, 1e-9)
        val big = Portions.compute(dal, 1000.0)
        assertEquals(1100.0, big.totals.kcal, 1e-9)
    }

    @Test fun lightOilNeverGoesNegative() {
        // Oil listed above the food's fat (bad data): light oil can't make fat or kcal negative.
        val odd = Per100(Nutrients(10.0, 0.0, 0.0, 0.5, 0.0), oilG = 10.0)
        val r = Portions.compute(odd, 100.0, OilLevel.LIGHT)
        assertTrue(r.totals.kcal >= 0.0)
        assertTrue(r.totals.fat >= 0.0)
    }

    @Test fun rangeMidpointMovesWithOil() {
        val biryani = Per100(Nutrients(180.0, 6.0, 25.0, 6.0, 1.0), oilG = 4.0, kcalLow = 150.0, kcalHigh = 210.0)
        val r = Portions.compute(biryani, 200.0)
        assertEquals(300.0, r.kcalLow!!, 1e-9)
        assertEquals(420.0, r.kcalHigh!!, 1e-9)
        assertEquals(360.0, r.totals.kcal, 1e-9, "the midpoint is logged")
        val rich = Portions.compute(biryani, 200.0, OilLevel.RICH)
        val oilKcal = 4.0 * 2 * 0.75 * 9
        assertEquals(300.0 + oilKcal, rich.kcalLow!!, 1e-9)
        assertEquals(360.0 + oilKcal, rich.totals.kcal, 1e-9)
        // Only one end known: no range, and the plain value is used.
        val half = Portions.compute(biryani.copy(kcalHigh = null), 100.0)
        assertNull(half.kcalHigh)
        assertEquals(180.0, half.totals.kcal, 1e-9)
    }

    @Test fun gramsAndSizes() {
        assertEquals(80.0, Portions.grams(40.0, 2.0), 1e-9)
        assertEquals(42.0, Portions.grams(40.0, 1.5, SizeTag.S), 1e-9)
        assertEquals(84.0, Portions.grams(40.0, 1.5, SizeTag.L), 1e-9)
        assertEquals(5, Portions.snapGrams(0.0), "never below one ruler step")
        assertEquals(5, Portions.snapGrams(2.4))
        assertEquals(150, Portions.snapGrams(152.4))
        assertEquals(155, Portions.snapGrams(152.5))
        assertTrue(Portions.isCountUnit("roti"))
        assertFalse(Portions.isCountUnit("katori"))
        assertFalse(Portions.isCountUnit(null))
    }

    @Test fun customFoodBasisEdges() {
        val v = Nutrients(250.0, 9.0)
        assertEquals(v, Portions.customPer100(Portions.Basis.PER_100G, v, null)!!.nutrients)
        assertNull(Portions.customPer100(Portions.Basis.PER_SERVING, v, null))
        assertNull(Portions.customPer100(Portions.Basis.PER_SERVING, v, 0.0), "a zero serving weight is servings only")
        assertNull(Portions.customPer100(Portions.Basis.PER_SERVING, v, -10.0))
        assertEquals(500.0, Portions.customPer100(Portions.Basis.PER_SERVING, v, 50.0)!!.nutrients.kcal, 1e-9)
        // Zero-kcal custom food (black tea, water) is fine.
        assertEquals(0.0, Portions.perServing(Nutrients.ZERO, 3.0).kcal)
        assertEquals(750.0, Portions.perServing(v, 3.0).kcal, 1e-9)
    }
}
