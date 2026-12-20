package app.klabs.kinetry.core.training

import kotlin.math.floor
import kotlin.math.round

/** Weight unit shown to the user. Weights are stored in kg. */
enum class WeightUnit(val symbol: String) {
    KG("kg"), LB("lb");

    /** Default load step for progression: 2.5 kg or 5 lb. */
    val progressionStep: Double get() = if (this == KG) 2.5 else 5.0
}

/** Unit conversion. */
object Units {
    /** Exact definition of the avoirdupois pound. */
    const val KG_PER_LB = 0.45359237

    fun kgToLb(kg: Double): Double = kg / KG_PER_LB
    fun lbToKg(lb: Double): Double = lb * KG_PER_LB

    /** [kg] expressed in [unit]. */
    fun fromKg(kg: Double, unit: WeightUnit): Double = if (unit == WeightUnit.KG) kg else kgToLb(kg)

    /** [value] in [unit] expressed in kg. */
    fun toKg(value: Double, unit: WeightUnit): Double = if (unit == WeightUnit.KG) value else lbToKg(value)
}

/**
 * How a bar is loaded: plates for one side, and what couldn't be matched.
 * @property total what the bar actually weighs loaded this way.
 * @property remainder target − [total]: positive when the plates can't make up the target exactly,
 *   negative when the target is below the empty bar ([belowBar]).
 */
data class PlateLoad(val perSide: List<Double>, val total: Double, val remainder: Double) {
    /** True when the target is lighter than the empty bar. */
    val belowBar: Boolean get() = remainder < -1e-9
}

/** Rounding to loadable weights. All values are in the user's unit. */
object Plates {
    /** Common plates (kg). */
    val KG_PLATES = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)

    /** Common plates (lb). */
    val LB_PLATES = listOf(45.0, 35.0, 25.0, 10.0, 5.0, 2.5)

    /** Rounds [weight] to the nearest multiple of [increment] (halves round up). [increment] ≤ 0 returns [weight]. */
    fun round(weight: Double, increment: Double): Double {
        if (increment <= 0.0) return weight
        val n = floor(weight / increment + 0.5 + 1e-9)
        return n * increment
    }

    /** Rounds down to a multiple of [increment], so a suggestion never exceeds what was intended. */
    fun roundDown(weight: Double, increment: Double): Double {
        if (increment <= 0.0) return weight
        return floor(weight / increment + 1e-9) * increment
    }

    /**
     * Greedy plate breakdown for [total] on a [bar] using [plates] (each available in pairs, any number).
     * [PlateLoad.remainder] is the part of [total] that couldn't be loaded; it is negative when
     * [total] is below the empty bar.
     */
    fun load(total: Double, bar: Double, plates: List<Double>): PlateLoad {
        var perSide = (total - bar) / 2
        if (perSide <= 0) return PlateLoad(emptyList(), bar, round((total - bar) * 1e6) / 1e6)
        val used = mutableListOf<Double>()
        for (p in plates.sortedDescending()) {
            while (perSide + 1e-9 >= p) {
                used += p; perSide -= p
            }
        }
        val loaded = bar + 2 * used.sum()
        return PlateLoad(used, loaded, round((total - loaded) * 1e6) / 1e6)
    }
}
