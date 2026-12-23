package app.klabs.kinetry.core.diet

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/*
 * Body composition estimates (docs/diet-plan.md §2.8, §5; docs/research-diet/body-nutrition.md §2, §3).
 * Every number here is an estimate with a range, for adults only. No body types (somatotypes) and no photos.
 */

/** BMI range words (BN §3.1): never "obese" or "overweight" in the app. */
enum class BmiClass { BELOW, TYPICAL, ABOVE, HIGH }

/** Waist-to-height bands (BN §3.2): under 0.5, 0.50–0.59, 0.60 and over. */
enum class WhtrBand { UNDER_HALF, ABOVE_HALF, WELL_ABOVE_HALF }

/** Where a body fat estimate came from, best first (BN §2.4). */
enum class BfMethod {
    /** A value the user typed from a scale or a scan. */
    DEVICE,
    /** US Navy tape method (neck, waist, and hip for women). */
    NAVY,
    /** Relative fat mass (height and waist). */
    RFM,
    /** Navy and RFM together: their mean, with a range covering both. */
    NAVY_RFM,
    /** From BMI and age only: rough, and never used for Katch–McArdle. */
    DEURENBERG;

    /** Katch–McArdle may use it (BN §1.1): a device value or a tape estimate, never one from BMI alone. */
    val usableForBmr: Boolean get() = this != DEURENBERG
}

/** A body fat estimate: the value, a range around it, the method, and [remeasure] when the tape readings look off. */
data class BfEstimate(val pct: Double, val low: Double, val high: Double, val method: BfMethod, val remeasure: Boolean = false)

/**
 * "Higher body fat at a typical weight" (BN §3.4). [waist]: the waist rule fired (WHtR ≥ 0.5 or a large waist);
 * [bodyFat]: the body fat estimate is above the typical range by the margin. At least one is true.
 */
data class Insight(val waist: Boolean, val bodyFat: Boolean)

object BodyComp {
    /** BMI below this: no Lose goal, and a Lose goal switches to Maintain (§3.3). */
    const val BMI_LOW = 18.5

    /** Navy results outside this range ask for a re-measure (BN §2.1). */
    const val NAVY_SANE_LOW = 5.0
    const val NAVY_SANE_HIGH = 55.0

    /** Half-widths of the ranges shown (BN §2.4; design choices from the methods' errors). */
    const val RANGE_DEVICE = 3.0
    const val RANGE_NAVY = 4.0
    const val RANGE_RFM = 5.0
    const val RANGE_DEURENBERG = 6.0
    const val RANGE_BOTH = 3.0
    /** "Prefer not to say": the female/male average, with the range widened by this. */
    const val RANGE_NOT_SAID = 2.0

    /** A device value is taken in this range (anything else is a typo). */
    val DEVICE_RANGE = 2.0..70.0

    fun bmi(kg: Double, cm: Double): Double = kg / ((cm / 100) * (cm / 100))

    /** Float error allowed when a value sits exactly on a cut-off (64.0 kg / 1.6² = 24.999999999999996). */
    private const val EPS = 1e-9

    /**
     * The BMI as shown: one decimal, rounded down (so 18.46 shows "18.4", not "18.5" beside Below), with float error
     * on a cut-off forgiven. The range words are decided on this same value.
     */
    fun bmiShown(bmi: Double): Double = kotlin.math.floor(bmi * 10 + EPS) / 10

    /** BMI words for the selected cut-off set: WHO 18.5 / 25 / 30, Asian 18.5 / 23 / 27.5 (BN §3.1), on [bmiShown]. */
    fun bmiClass(bmi: Double, set: BmiCutoffs): BmiClass {
        val (above, high) = when (set) {
            BmiCutoffs.WHO -> 25.0 to 30.0
            BmiCutoffs.ASIAN -> 23.0 to 27.5
        }
        val b = bmiShown(bmi)
        return when {
            b < BMI_LOW -> BmiClass.BELOW
            b < above -> BmiClass.TYPICAL
            b < high -> BmiClass.ABOVE
            else -> BmiClass.HIGH
        }
    }

    fun whtr(waistCm: Double, heightCm: Double): Double = waistCm / heightCm

    /** Waist-to-height as shown: two decimals, rounded down (0.4994 shows "0.49"); the band is decided on it. */
    fun whtrShown(r: Double): Double = kotlin.math.floor(r * 100 + EPS) / 100

    fun whtrBand(r: Double): WhtrBand {
        val v = whtrShown(r)
        return when {
            v < 0.5 -> WhtrBand.UNDER_HALF
            v < 0.6 -> WhtrBand.ABOVE_HALF
            else -> WhtrBand.WELL_ABOVE_HALF
        }
    }

    /** Navy, men, metric (Hodgdon–Beckett): null when waist − neck ≤ 0. */
    fun navyMale(heightCm: Double, waistCm: Double, neckCm: Double): Double? {
        val d = waistCm - neckCm
        if (d <= 0 || heightCm <= 0) return null
        return 495 / (1.0324 - 0.19077 * log10(d) + 0.15456 * log10(heightCm)) - 450
    }

    /** Navy, women, metric: null when waist + hip − neck ≤ 0. */
    fun navyFemale(heightCm: Double, waistCm: Double, hipCm: Double, neckCm: Double): Double? {
        val d = waistCm + hipCm - neckCm
        if (d <= 0 || heightCm <= 0) return null
        return 495 / (1.29579 - 0.35004 * log10(d) + 0.22100 * log10(heightCm)) - 450
    }

    /**
     * Navy for [sex], clamped to 3–60. Women need the hip; "not said" averages both formulas, so it needs the hip
     * too. Null when a reading is missing or the readings can't give a result. The Boolean is true when the result
     * is outside 5–55 ("please re-measure").
     */
    fun navy(sex: EstimateSex, heightCm: Double, waistCm: Double?, neckCm: Double?, hipCm: Double?): Pair<Double, Boolean>? {
        if (waistCm == null || neckCm == null) return null
        val raw = when (sex) {
            EstimateSex.M -> navyMale(heightCm, waistCm, neckCm)
            EstimateSex.F -> hipCm?.let { navyFemale(heightCm, waistCm, it, neckCm) }
            EstimateSex.X -> {
                val m = navyMale(heightCm, waistCm, neckCm)
                val f = hipCm?.let { navyFemale(heightCm, waistCm, it, neckCm) }
                if (m != null && f != null) (m + f) / 2 else null
            }
        } ?: return null
        if (raw.isNaN() || raw.isInfinite()) return null
        val v = raw.coerceIn(3.0, 60.0)
        return v to (raw < NAVY_SANE_LOW || raw > NAVY_SANE_HIGH)
    }

    /** Relative fat mass (Woolcott & Bergman 2018): 64 − 20 × height / waist + 12 for women; 6 when not said. */
    fun rfm(sex: EstimateSex, heightCm: Double, waistCm: Double): Double {
        val female = when (sex) {
            EstimateSex.M -> 0.0
            EstimateSex.F -> 1.0
            EstimateSex.X -> 0.5
        }
        return 64 - 20 * (heightCm / waistCm) + 12 * female
    }

    /** Deurenberg 1991 from BMI: 1.20 BMI + 0.23 age − 10.8 for men − 5.4; men and women averaged when not said. */
    fun deurenberg(sex: EstimateSex, bmi: Double, age: Int): Double {
        val male = when (sex) {
            EstimateSex.M -> 1.0
            EstimateSex.F -> 0.0
            EstimateSex.X -> 0.5
        }
        return 1.20 * bmi + 0.23 * age - 10.8 * male - 5.4
    }

    /**
     * The estimate to show (BN §2.4): a device value first, then Navy and RFM (their mean, with a range covering
     * both ± 3), RFM alone, and Deurenberg only when there is no waist. A Navy result outside 5–55 is left out and
     * the estimate is marked [BfEstimate.remeasure]. Null without enough inputs.
     */
    fun estimate(
        sex: EstimateSex,
        heightCm: Double?,
        kg: Double?,
        age: Int?,
        waistCm: Double?,
        neckCm: Double?,
        hipCm: Double?,
        devicePct: Double? = null,
    ): BfEstimate? {
        val widen = if (sex == EstimateSex.X) RANGE_NOT_SAID else 0.0
        if (devicePct != null && devicePct in DEVICE_RANGE) {
            return BfEstimate(devicePct, devicePct - RANGE_DEVICE, devicePct + RANGE_DEVICE, BfMethod.DEVICE)
        }
        if (heightCm == null || heightCm <= 0) return null
        if (waistCm != null && waistCm > 0) {
            val rawRfm = rfm(sex, heightCm, waistCm)
            // RFM outside 5–55 is a tape or typing slip, like Navy's: shown clamped, with "please re-measure".
            val rfmOff = rawRfm.isNaN() || rawRfm < NAVY_SANE_LOW || rawRfm > NAVY_SANE_HIGH
            val r = rawRfm.coerceIn(3.0, 60.0)
            val n = navy(sex, heightCm, waistCm, neckCm, hipCm)
            return when {
                n != null && !n.second && !rfmOff -> {
                    val mean = (n.first + r) / 2
                    BfEstimate(mean, min(n.first, r) - RANGE_BOTH - widen, max(n.first, r) + RANGE_BOTH + widen, BfMethod.NAVY_RFM)
                }
                else -> BfEstimate(r, r - RANGE_RFM - widen, r + RANGE_RFM + widen, BfMethod.RFM, remeasure = n != null || rfmOff)
            }.clamped()
        }
        if (kg == null || age == null) return null
        val d = deurenberg(sex, bmi(kg, heightCm), age).coerceIn(3.0, 60.0)
        return BfEstimate(d, d - RANGE_DEURENBERG - widen, d + RANGE_DEURENBERG + widen, BfMethod.DEURENBERG).clamped()
    }

    private fun BfEstimate.clamped() = copy(low = low.coerceAtLeast(2.0), high = high.coerceAtMost(65.0))

    /**
     * The top of the typical body fat range for age and sex (BN §3.3, Gallagher 2000): men 19 / 21 / 24, women
     * 32 / 33 / 35 for 20–39 / 40–59 / 60+. 18–19 use the first band. Not said: the average.
     */
    fun aboveTypical(age: Int, sex: EstimateSex): Double {
        val (m, f) = when {
            age < 40 -> 19.0 to 32.0
            age < 60 -> 21.0 to 33.0
            else -> 24.0 to 35.0
        }
        return when (sex) {
            EstimateSex.M -> m
            EstimateSex.F -> f
            EstimateSex.X -> (m + f) / 2
        }
    }

    /** Margin over [aboveTypical] before body fat counts as high: the estimates carry about ± 4 (BN §3.4). */
    const val HIGH_BF_MARGIN = 2.0

    /** The Indian waist cut-offs (BN §3.2): 90 cm men, 80 cm women. Not said uses waist-to-height only. */
    fun largeWaist(sex: EstimateSex, waistCm: Double): Boolean = when (sex) {
        EstimateSex.M -> waistCm >= 90.0
        EstimateSex.F -> waistCm >= 80.0
        EstimateSex.X -> false
    }

    /** More fat around the middle: WHtR ≥ 0.5 or a large waist. */
    fun centralFat(sex: EstimateSex, waistCm: Double, heightCm: Double): Boolean =
        whtrBand(whtr(waistCm, heightCm)) != WhtrBand.UNDER_HALF || largeWaist(sex, waistCm)

    /**
     * "Higher body fat at a typical weight" (BN §3.4): BMI in the typical range and (more fat around the middle, or
     * body fat at least 2 points over the typical range). Null when any input is missing (weight, height, waist,
     * age), or the rule doesn't hold. With [hideBodyFat] the body-fat reason is dropped, so the card shows only
     * when the waist reason holds, in its waist wording. A BMI-only estimate never counts: it adds nothing to BMI.
     */
    fun insight(
        sex: EstimateSex,
        age: Int?,
        kg: Double?,
        heightCm: Double?,
        waistCm: Double?,
        bf: BfEstimate?,
        cutoffs: BmiCutoffs,
        hideBodyFat: Boolean,
    ): Insight? {
        if (age == null || age < Safety.ADULT_AGE || kg == null || heightCm == null || heightCm <= 0 || waistCm == null || waistCm <= 0) return null
        if (bmiClass(bmi(kg, heightCm), cutoffs) != BmiClass.TYPICAL) return null
        val waist = centralFat(sex, waistCm, heightCm)
        // A tape slip (re-measure) says nothing about body fat.
        val fat = !hideBodyFat && bf != null && !bf.remeasure && bf.method != BfMethod.DEURENBERG && bf.pct >= aboveTypical(age, sex) + HIGH_BF_MARGIN
        return if (waist || fat) Insight(waist, fat) else null
    }

    /** The neutral low body fat note (§2.8): below 14% for women, 6% for men, 10% when not said. Never praise. */
    fun lowBodyFat(bf: BfEstimate, sex: EstimateSex): Boolean = bf.pct < when (sex) {
        EstimateSex.F -> 14.0
        EstimateSex.M -> 6.0
        EstimateSex.X -> 10.0
    }
}

/** A reading of one site (cm, or % for a scale or scan) and the day it was taken. */
data class SiteReading(val value: Double, val day: Long)

/**
 * The readings a body fat estimate may use (D3 review #3): sites are measured on their own days, so an old neck,
 * hip or scale value is not combined with today's waist.
 *
 * - Navy uses the neck and hip only when each is within [COMBINE_DAYS] of the waist used; otherwise RFM alone, and
 *   [sitesDropped] asks for them again.
 * - A scale or scan value counts only when it is at most [OLD_DAYS] old and not older than the latest waist.
 * - [old]: the newest reading used is more than [OLD_DAYS] old; the card says when it is from, and Katch–McArdle
 *   (the targets) never uses it.
 */
data class BodySites(
    val waist: SiteReading?,
    val neck: SiteReading?,
    val hip: SiteReading?,
    val device: SiteReading?,
    val sitesDropped: Boolean,
) {
    /** The newest reading an estimate from these sites rests on (the device's, or the waist's). */
    val newestDay: Long? get() = device?.day ?: waist?.day

    fun old(today: Long): Boolean = newestDay?.let { today - it > OLD_DAYS } == true

    companion object {
        const val COMBINE_DAYS = 30
        const val OLD_DAYS = 90

        fun pick(waist: SiteReading?, neck: SiteReading?, hip: SiteReading?, device: SiteReading?, today: Long): BodySites {
            fun near(r: SiteReading?) = r?.takeIf { w -> waist != null && kotlin.math.abs(w.day - waist.day) <= COMBINE_DAYS }
            val n = near(neck)
            val h = near(hip)
            val dropped = waist != null && ((neck != null && n == null) || (hip != null && h == null))
            val d = device?.takeIf { today - it.day <= OLD_DAYS && (waist == null || it.day >= waist.day) }
            return BodySites(waist, n, h, d, dropped)
        }
    }
}
