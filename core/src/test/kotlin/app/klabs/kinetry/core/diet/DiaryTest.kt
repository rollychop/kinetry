package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DiaryTest {
    private val shown = Diary.DEFAULT_SLOTS

    @Test fun slotByTimeOfDay() {
        assertEquals(MealSlot.BREAKFAST, Diary.slotAt(8, shown))
        assertEquals(MealSlot.LUNCH, Diary.slotAt(13, shown))
        assertEquals(MealSlot.SNACKS, Diary.slotAt(17, shown))
        assertEquals(MealSlot.DINNER, Diary.slotAt(21, shown))
        assertEquals(MealSlot.DINNER, Diary.slotAt(23, shown))
        val all = Diary.slots(earlyTea = true, lateNight = true)
        assertEquals(MealSlot.EARLY_TEA, Diary.slotAt(6, all))
        assertEquals(MealSlot.LATE_NIGHT, Diary.slotAt(23, all))
        assertEquals(MealSlot.LATE_NIGHT, Diary.slotAt(1, all))
        assertEquals(MealSlot.LUNCH, Diary.nextSlot(9, shown))
        assertNull(Diary.nextSlot(21, shown))
    }

    @Test fun summaryAndPlateBalance() {
        val items = listOf(
            DiaryItem(MealSlot.LUNCH, Nutrients(224.0, 7.2, 40.0, 4.0, 4.0), FoodGroup.CEREAL, "roti", 2.0),
            DiaryItem(MealSlot.LUNCH, Nutrients(165.0, 8.2, 21.0, 5.4, 4.5), FoodGroup.PULSE_PROTEIN, "katori", 1.0),
            DiaryItem(MealSlot.SNACKS, Nutrients(60.0, 3.0, 5.0, 3.0, 0.0), FoodGroup.DAIRY, "glass", 1.0),
            DiaryItem(MealSlot.SNACKS, Nutrients(100.0), FoodGroup.OTHER),
        )
        val s = Diary.summary(items)
        assertEquals(549.0, s.totals.kcal, 1e-9)
        assertEquals(389.0, s.bySlot.getValue(MealSlot.LUNCH).kcal, 1e-9)
        assertEquals(mapOf(PlateGroup.CEREALS to 2, PlateGroup.PULSES_PROTEIN to 1, PlateGroup.VEG_FRUIT to 0, PlateGroup.DAIRY to 1), s.plate)
    }

    @Test fun glassTaps() {
        assertEquals(5, Diary.tapGlass(2, 5, 10))
        assertEquals(4, Diary.tapGlass(5, 5, 10), "tapping the last filled glass empties it")
        assertEquals(0, Diary.tapGlass(1, 1, 10))
        assertEquals(3, Diary.tapGlass(5, 3, 10))
    }
}
