package app.klabs.kinetry.core.diet

import kotlin.math.roundToInt

/** Energy and macronutrients. Values are per 100 g in [Per100], totals elsewhere. */
data class Nutrients(
    val kcal: Double = 0.0,
    val protein: Double = 0.0,
    val carbs: Double = 0.0,
    val fat: Double = 0.0,
    val fibre: Double = 0.0,
) {
    operator fun plus(o: Nutrients) = Nutrients(kcal + o.kcal, protein + o.protein, carbs + o.carbs, fat + o.fat, fibre + o.fibre)
    operator fun times(k: Double) = Nutrients(kcal * k, protein * k, carbs * k, fat * k, fibre * k)

    companion object {
        val ZERO = Nutrients()
    }
}

/** A food's values per 100 g (per 100 ml for drinks), copied into each log entry so history never changes. */
data class Per100(
    val nutrients: Nutrients,
    /** Grams of added oil per 100 g of the cooked dish; null when the food has no oil level. */
    val oilG: Double? = null,
    val kcalLow: Double? = null,
    val kcalHigh: Double? = null,
)

/** How much oil went in (BN §5.3): Light −50% of the recipe's added oil, Medium as written, Rich +75%. */
enum class OilLevel(val change: Double) {
    LIGHT(-0.5),
    MEDIUM(0.0),
    RICH(0.75),
}

/** Portion size where the portion table has no explicit sizes: 0.7 / 1 / 1.4 × the default (§6.3). */
enum class SizeTag(val factor: Double) {
    S(0.7),
    M(1.0),
    L(1.4),
}

/** A worked-out portion: totals plus the kcal range when the dish varies a lot. */
data class PortionResult(val totals: Nutrients, val kcalLow: Double?, val kcalHigh: Double?)

/** Portion maths for the serving sheet and for editing entries (docs/diet-plan.md §2.4, §6.1). */
object Portions {
    /** Units counted in whole pieces: the sheet shows 1 · 2 · 3 · 4 chips for these. */
    val COUNT_UNITS = setOf("roti", "puri", "idli", "piece", "slice", "egg", "paratha", "dosa")

    /** Household units in the order the sheet shows them. */
    val UNIT_ORDER = listOf("katori", "roti", "paratha", "puri", "idli", "dosa", "piece", "slice", "egg", "cup", "glass", "bowl", "plate", "tbsp", "tsp", "serving", "g", "ml")

    const val KCAL_PER_G_FAT = 9.0
    const val MIN_COUNT = 0.5
    const val MAX_COUNT = 10.0
    const val GRAM_STEP = 5

    fun isCountUnit(unit: String?): Boolean = unit != null && unit in COUNT_UNITS

    /** Grams for [count] of a unit weighing [gramsPerUnit], scaled by [size] where the table has no sizes. */
    fun grams(gramsPerUnit: Double, count: Double, size: SizeTag? = null): Double =
        gramsPerUnit * count * (size?.factor ?: 1.0)

    /**
     * Totals for [grams] of a food, recomputed from its per-100 g values (never by scaling old totals). The oil
     * level changes only the recipe's added oil: [Per100.oilG] × grams/100 × [OilLevel.change] grams of fat,
     * 9 kcal each. The kcal range moves with the same oil change.
     */
    fun compute(per100: Per100, grams: Double, oil: OilLevel = OilLevel.MEDIUM): PortionResult {
        val k = grams / 100.0
        var totals = per100.nutrients * k
        var oilKcal = 0.0
        val oilG = per100.oilG
        if (oilG != null && oil != OilLevel.MEDIUM) {
            val extraFat = oilG * k * oil.change
            oilKcal = extraFat * KCAL_PER_G_FAT
            totals = totals.copy(kcal = (totals.kcal + oilKcal).coerceAtLeast(0.0), fat = (totals.fat + extraFat).coerceAtLeast(0.0))
        }
        val low = per100.kcalLow?.let { (it * k + oilKcal).coerceAtLeast(0.0) }
        val high = per100.kcalHigh?.let { (it * k + oilKcal).coerceAtLeast(0.0) }
        // With a range the midpoint is logged (§2.4).
        if (low != null && high != null) totals = totals.copy(kcal = (low + high) / 2)
        return PortionResult(totals, low, high)
    }

    /**
     * A custom food's totals. Per 100 g foods scale by grams. Per serving foods scale by servings; with a known
     * serving weight their per-100 g values are derived so grams can be edited later.
     */
    fun customPer100(basis: Basis, values: Nutrients, servingG: Double?): Per100? = when (basis) {
        Basis.PER_100G -> Per100(values)
        Basis.PER_SERVING -> servingG?.takeIf { it > 0 }?.let { Per100(values * (100.0 / it)) }
    }

    /** A per serving custom food with no serving weight: logged in servings only. */
    fun perServing(values: Nutrients, servings: Double): Nutrients = values * servings

    /** Rounds grams to the 5 g step of the sheet's ruler. */
    fun snapGrams(g: Double): Int = ((g / GRAM_STEP).roundToInt() * GRAM_STEP).coerceAtLeast(GRAM_STEP)

    enum class Basis { PER_100G, PER_SERVING }
}
