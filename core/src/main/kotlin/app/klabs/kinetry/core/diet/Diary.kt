package app.klabs.kinetry.core.diet

import kotlin.math.roundToInt

/** Meal slots (BN §5.1). Early tea and Late night are off until turned on in Settings → Diet. */
enum class MealSlot { EARLY_TEA, BREAKFAST, LUNCH, SNACKS, DINNER, LATE_NIGHT }

/** Food groups as the packs store them (§6.2). */
enum class FoodGroup { CEREAL, PULSE_PROTEIN, VEG_FRUIT, DAIRY, FAT_SUGAR, DRINK, MIXED, OTHER;
    companion object {
        fun of(s: String?): FoodGroup = entries.firstOrNull { it.name == s } ?: OTHER
    }
}

/** The four groups the plate balance counts (shown when Hide calories is on, §2.2). */
enum class PlateGroup { CEREALS, PULSES_PROTEIN, VEG_FRUIT, DAIRY }

/** One logged item as the summary needs it. */
data class DiaryItem(
    val slot: MealSlot,
    val totals: Nutrients,
    val group: FoodGroup = FoodGroup.OTHER,
    val unit: String? = null,
    val count: Double? = null,
)

/** A day's totals and plate balance. */
data class DaySummary(val totals: Nutrients, val bySlot: Map<MealSlot, Nutrients>, val plate: Map<PlateGroup, Int>, val items: Int)

object Diary {
    val DEFAULT_SLOTS = listOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.SNACKS, MealSlot.DINNER)

    /** The slots shown, in day order. */
    fun slots(earlyTea: Boolean, lateNight: Boolean): List<MealSlot> =
        MealSlot.entries.filter {
            when (it) {
                MealSlot.EARLY_TEA -> earlyTea
                MealSlot.LATE_NIGHT -> lateNight
                else -> true
            }
        }

    /**
     * The slot Add food opens by time of day: early tea before 7 (when shown), breakfast until 11, lunch until 4 pm,
     * snacks until 7 pm, dinner until 11 pm, then late night (when shown) or dinner.
     */
    fun slotAt(hour: Int, shown: List<MealSlot>): MealSlot {
        val wanted = when {
            hour < 4 && MealSlot.LATE_NIGHT in shown -> MealSlot.LATE_NIGHT
            hour < 7 && MealSlot.EARLY_TEA in shown -> MealSlot.EARLY_TEA
            hour < 11 -> MealSlot.BREAKFAST
            hour < 16 -> MealSlot.LUNCH
            hour < 19 -> MealSlot.SNACKS
            hour < 23 -> MealSlot.DINNER
            MealSlot.LATE_NIGHT in shown -> MealSlot.LATE_NIGHT
            else -> MealSlot.DINNER
        }
        return if (wanted in shown) wanted else MealSlot.DINNER
    }

    /** The next slot after the current hour's, for the "LUNCH NEXT" line, or null late at night. */
    fun nextSlot(hour: Int, shown: List<MealSlot>): MealSlot? {
        val now = slotAt(hour, shown)
        val i = shown.indexOf(now)
        return shown.getOrNull(i + 1)
    }

    fun plateGroup(g: FoodGroup): PlateGroup? = when (g) {
        FoodGroup.CEREAL -> PlateGroup.CEREALS
        FoodGroup.PULSE_PROTEIN -> PlateGroup.PULSES_PROTEIN
        FoodGroup.VEG_FRUIT -> PlateGroup.VEG_FRUIT
        FoodGroup.DAIRY -> PlateGroup.DAIRY
        else -> null
    }

    /** Servings of one item for the plate balance: whole pieces for count units (at least 1), else 1. */
    fun servings(item: DiaryItem): Int =
        if (Portions.isCountUnit(item.unit) && item.count != null) item.count.roundToInt().coerceAtLeast(1) else 1

    fun summary(items: List<DiaryItem>): DaySummary {
        val total = items.fold(Nutrients.ZERO) { a, i -> a + i.totals }
        val bySlot = items.groupBy { it.slot }.mapValues { (_, v) -> v.fold(Nutrients.ZERO) { a, i -> a + i.totals } }
        val plate = PlateGroup.entries.associateWith { 0 }.toMutableMap()
        for (i in items) plateGroup(i.group)?.let { plate[it] = plate.getValue(it) + servings(i) }
        return DaySummary(total, bySlot, plate, items.size)
    }

    /** Water glasses: tapping glass [k] (1-based) sets the count to k; tapping the last filled glass sets k − 1. */
    fun tapGlass(filled: Int, k: Int, total: Int): Int = (if (k == filled) k - 1 else k).coerceIn(0, total)
}
