package app.klabs.kinetry.core.diet

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What the user wants from the diet module (§2.1 step 3). [TRACK] shows no targets. */
enum class Goal { LOSE, MAINTAIN, GAIN, TRACK }

/** The BMI cut-off set (BN §3.1). Asian is the default when the device region is India. */
enum class BmiCutoffs(val typicalTop: Double) {
    ASIAN(22.9),
    WHO(24.9),
}

/** Lose-weight paces, as % of body weight per week (BN §1.3). 1% is the internal maximum, never offered. */
enum class Pace(val pctPerWeek: Double) {
    GENTLE(0.25),
    STEADY(0.5),
    FASTER(0.75);

    companion object {
        fun of(pct: Double): Pace = entries.minByOrNull { kotlin.math.abs(it.pctPerWeek - pct) } ?: STEADY
    }
}

/** Everything the targets are worked out from. Weight and height are in kg and cm. */
data class TargetInput(
    val sex: EstimateSex,
    val kg: Double,
    val cm: Double,
    val age: Int,
    val activity: Activity,
    val goal: Goal,
    val ratePctPerWeek: Double = Pace.STEADY.pctPerWeek,
    val gainPct: Double = 5.0,
    val cutoffs: BmiCutoffs = BmiCutoffs.ASIAN,
    /** A target the user typed; clamped at the floor. */
    val customKcal: Int? = null,
    /**
     * Body fat % for Katch–McArdle (BN §1.1): only a device value or a tape estimate the user chose to use, never one
     * from BMI alone. With it the BMR is the mean of Mifflin–St Jeor and Katch–McArdle; the floor stays Mifflin's.
     */
    val bodyFatPct: Double? = null,
    /** "Higher body fat at a typical weight" (BN §3.4): protein 1.6 g/kg. */
    val higherFatAtTypicalWeight: Boolean = false,
    /** Adaptive energy use as a factor on the formula's (1.0 until the logs say otherwise; D3). */
    val tdeeFactor: Double = 1.0,
)

/**
 * The worked-out targets. [kcal] is null for Just track. [floorApplied] means the energy target was raised to
 * the floor (and rounded up); [customClamped] means a typed target was raised to the floor.
 */
data class Targets(
    val kcal: Int?,
    /** The BMR used: Mifflin–St Jeor, or its mean with Katch–McArdle when [bmrKatch] is set. */
    val bmr: Double,
    /** The energy use the target is worked out from: [tdeePrior] × the adaptive factor. */
    val tdee: Double,
    /** The deficit (lose) or surplus (gain) used, in kcal per day; 0 otherwise. */
    val adjustment: Double,
    val floorApplied: Boolean,
    val customClamped: Boolean,
    /** The floor: max(BMR, 1200 F / 1500 M and not said), rounded up to 50. */
    val floorKcal: Int,
    val proteinG: Int,
    val fibreG: Int,
    val waterMl: Int,
    val waterGlasses: Int,
    val bmrMifflin: Double = bmr,
    /** Katch–McArdle's BMR when a body fat value was used; null otherwise. */
    val bmrKatch: Double? = null,
    /** BMR × activity, before the adaptive factor. */
    val tdeePrior: Double = tdee,
)

/** Targets and their limits (docs/diet-plan.md §3.3, §5; BN §1.3–1.7). */
object TargetMath {
    const val FLOOR_F = 1200
    const val FLOOR_M = 1500
    const val CUSTOM_CONFIRM_ABOVE = 5000
    const val MAX_RATE_PCT = 1.0
    const val FIBRE_G = 25
    const val GLASS_ML = 250

    /** 1200 for women, 1500 for men and for "prefer not to say" (the higher floor, BN §1.1). */
    fun sexFloor(sex: EstimateSex): Int = if (sex == EstimateSex.F) FLOOR_F else FLOOR_M

    fun bmi(kg: Double, cm: Double): Double = kg / ((cm / 100) * (cm / 100))

    /**
     * No Lose goal below BMI 18.5 (§3.3). BMI is compared with a tiny tolerance, so the weight at exactly 18.5
     * (which floating point can work out as 18.499999999999996) is allowed.
     */
    fun loseAllowed(kg: Double, cm: Double): Boolean = bmi(kg, cm) >= 18.5 - 1e-9

    /** The lowest goal weight: the weight at BMI 18.5 for this height. */
    fun minGoalWeight(cm: Double): Double = 18.5 * (cm / 100) * (cm / 100)

    /** min(W × rate × 7700 / 7, 25% of TDEE, 750). The rate is capped at 1% a week. */
    fun deficit(kg: Double, ratePctPerWeek: Double, tdee: Double): Double {
        val rate = ratePctPerWeek.coerceIn(0.0, MAX_RATE_PCT) / 100
        return minOf(kg * rate * 7700 / 7, 0.25 * tdee, 750.0)
    }

    /** +5% (default) or +10% of TDEE, at most +15% and +500 kcal. */
    fun surplus(tdee: Double, gainPct: Double): Double = minOf(tdee * gainPct / 100, tdee * 0.15, 500.0)

    /** Round to the nearest 50; up when a floor applied, so a shown target never sits below the floor. */
    fun round50(kcal: Double, floorApplied: Boolean): Int =
        if (floorApplied) (ceil(kcal / 50 - 1e-9) * 50).toInt() else ((kcal / 50).roundToInt() * 50)

    /** The floor for this person: max(BMR, sex floor), rounded up to 50. */
    fun floor(bmr: Double, sex: EstimateSex): Int = round50(max(bmr, sexFloor(sex).toDouble()), floorApplied = true)

    /** target = max(TDEE − deficit, BMR, sex floor) (§3.3), rounded; returns the value and whether the floor applied. */
    fun loseTarget(tdee: Double, deficit: Double, bmr: Double, sex: EstimateSex): Pair<Int, Boolean> {
        val wanted = tdee - deficit
        val floor = max(bmr, sexFloor(sex).toDouble())
        return if (wanted < floor) round50(floor, true) to true else round50(wanted, false) to false
    }

    /** A typed target, raised to the floor if it is below it. Returns the value and whether it was raised. */
    fun clampCustom(custom: Int, floorKcal: Int): Pair<Int, Boolean> =
        if (custom < floorKcal) floorKcal to true else custom to false

    /** True when a typed target needs a second look before it is saved (above 5000 kcal). */
    fun needsConfirm(custom: Int): Boolean = custom > CUSTOM_CONFIRM_ABOVE

    /**
     * Protein in g/day (BN §1.6): 1.0 g/kg sedentary or just tracking, 1.2 lightly to moderately active, 1.6 when
     * strength-focused (building muscle, very or extremely active) or losing weight while training, or when
     * [higherFatAtTypicalWeight]. Above the typical BMI range it uses the weight at the top of that range.
     */
    fun protein(input: TargetInput, higherFatAtTypicalWeight: Boolean = false): Int {
        val perKg = when {
            higherFatAtTypicalWeight || input.higherFatAtTypicalWeight -> 1.6
            input.goal == Goal.GAIN -> 1.6
            input.activity == Activity.VERY || input.activity == Activity.EXTREME -> 1.6
            input.goal == Goal.LOSE && input.activity != Activity.SEDENTARY -> 1.6
            input.goal == Goal.TRACK || input.activity == Activity.SEDENTARY -> 1.0
            else -> 1.2
        }.coerceAtMost(2.2)
        val m = input.cm / 100
        val reference = min(input.kg, input.cutoffs.typicalTop * m * m)
        return (reference * perKg).roundToInt()
    }

    /** Water: 2.0 L women, 2.5 L men, 2.25 L not said (BN §1.7). */
    fun waterMl(sex: EstimateSex): Int = when (sex) {
        EstimateSex.F -> 2000
        EstimateSex.M -> 2500
        EstimateSex.X -> 2250
    }

    /** Water as 250 ml glasses, rounded up. */
    fun glasses(ml: Int): Int = (ml + GLASS_ML - 1) / GLASS_ML

    fun compute(input: TargetInput): Targets {
        val bmrM = Energy.bmrMifflin(input.sex, input.kg, input.cm, input.age)
        val bmrK = input.bodyFatPct?.takeIf { it.isFinite() && it in 2.0..70.0 }?.let { Energy.bmrKatch(input.kg * (1 - it / 100)) }
        val bmr = if (bmrK != null) (bmrM + bmrK) / 2 else bmrM
        val prior = Energy.tdee(bmr, input.activity)
        val tdee = prior * input.tdeeFactor.takeIf { it.isFinite() && it > 0 }.let { it ?: 1.0 }
        // The floor is never under Mifflin's BMR (BN §1.4), whatever the BMR used for energy use.
        val floorKcal = floor(bmrM, input.sex)
        var floorApplied = false
        var adjustment = 0.0
        var kcal: Int? = when (input.goal) {
            Goal.TRACK -> null
            Goal.MAINTAIN -> round50(tdee, false)
            Goal.GAIN -> {
                adjustment = surplus(tdee, input.gainPct)
                round50(tdee + adjustment, false)
            }
            Goal.LOSE -> if (!loseAllowed(input.kg, input.cm)) {
                // Below BMI 18.5 Lose isn't offered; an old Lose goal works out as Maintain.
                round50(tdee, false)
            } else {
                adjustment = deficit(input.kg, input.ratePctPerWeek, tdee)
                val (v, applied) = loseTarget(tdee, adjustment, bmrM, input.sex)
                floorApplied = applied
                v
            }
        }
        if (kcal != null && kcal < floorKcal) {
            // A maintain or gain target under the floor (a very small, inactive person): raise it too.
            kcal = floorKcal
            floorApplied = true
        }
        var clamped = false
        if (kcal != null && input.customKcal != null) {
            val (v, c) = clampCustom(input.customKcal, floorKcal)
            kcal = v
            clamped = c
        }
        val water = waterMl(input.sex)
        return Targets(
            kcal = kcal,
            bmr = bmr,
            tdee = tdee,
            adjustment = adjustment,
            floorApplied = floorApplied,
            customClamped = clamped,
            floorKcal = floorKcal,
            proteinG = protein(input),
            fibreG = FIBRE_G,
            waterMl = water,
            waterGlasses = glasses(water),
            bmrMifflin = bmrM,
            bmrKatch = bmrK,
            tdeePrior = prior,
        )
    }
}
