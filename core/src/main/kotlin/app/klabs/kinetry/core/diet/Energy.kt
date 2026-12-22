package app.klabs.kinetry.core.diet

/*
 * Energy estimates for the diet module (docs/diet-plan.md §5, docs/research-diet/body-nutrition.md §1).
 * Estimates only, for adults; every number the app shows from here is labelled as one.
 */

/** The sex used for the estimate. [X] is "prefer not to say": the constants are averaged (BN §1.1). */
enum class EstimateSex { M, F, X }

/** Activity level and its physical activity level multiplier (BN §1.2). */
enum class Activity(val pal: Double) {
    SEDENTARY(1.2),
    LIGHT(1.375),
    MODERATE(1.55),
    VERY(1.725),
    EXTREME(1.9),
}

object Energy {
    /** Mifflin–St Jeor (BN §1.1): 10W + 6.25H − 5A + 5 (M) / −161 (F) / −78 (not said). */
    fun bmrMifflin(sex: EstimateSex, kg: Double, cm: Double, age: Int): Double {
        val constant = when (sex) {
            EstimateSex.M -> 5.0
            EstimateSex.F -> -161.0
            EstimateSex.X -> -78.0
        }
        return 10 * kg + 6.25 * cm - 5 * age + constant
    }

    /** Katch–McArdle (BN §1.1): 370 + 21.6 × lean body mass. Only for device, Navy or RFM body fat (D3). */
    fun bmrKatch(leanKg: Double): Double = 370 + 21.6 * leanKg

    /** The prior energy use: BMR × PAL. */
    fun tdee(bmr: Double, activity: Activity): Double = bmr * activity.pal
}
