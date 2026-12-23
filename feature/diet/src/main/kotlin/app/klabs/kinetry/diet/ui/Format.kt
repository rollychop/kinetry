package app.klabs.kinetry.diet.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.Serving
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Formatting shared by the diet screens. Every computed number is shown with ≈ (an estimate). */
object DietFormat {
    fun int(v: Double): String = NumberFormat.getIntegerInstance(Locale.getDefault()).format(v.roundToInt())

    /** "≈1,450". */
    fun approx(v: Double): String = "≈" + int(v)

    /** 1, 1.5, 0.5: no trailing ".0". */
    fun count(v: Double): String =
        if (abs(v - v.roundToInt()) < 1e-6) v.roundToInt().toString() else String.format(Locale.getDefault(), "%.1f", v)

    /** Grams, rounded to whole grams. */
    fun grams(v: Double): String = int(v)

    /** A file size in MB with one decimal ("6.1"). */
    fun mb(bytes: Long): String = String.format(Locale.getDefault(), "%.1f", bytes / 1_000_000.0)
}

@Composable
fun slotLabel(slot: MealSlot): String = stringResource(
    when (slot) {
        MealSlot.EARLY_TEA -> R.string.food_slot_early_tea
        MealSlot.BREAKFAST -> R.string.food_slot_breakfast
        MealSlot.LUNCH -> R.string.food_slot_lunch
        MealSlot.SNACKS -> R.string.food_slot_snacks
        MealSlot.DINNER -> R.string.food_slot_dinner
        MealSlot.LATE_NIGHT -> R.string.food_slot_late_night
    },
)

/** The plural resource for a household unit, or null for grams, ml and custom serving labels. */
fun unitPlural(unit: String): Int? = when (unit) {
    "katori" -> R.plurals.food_unit_katori
    "roti" -> R.plurals.food_unit_roti
    "paratha" -> R.plurals.food_unit_paratha
    "puri" -> R.plurals.food_unit_puri
    "idli" -> R.plurals.food_unit_idli
    "dosa" -> R.plurals.food_unit_dosa
    "piece" -> R.plurals.food_unit_piece
    "slice" -> R.plurals.food_unit_slice
    "egg" -> R.plurals.food_unit_egg
    "cup" -> R.plurals.food_unit_cup
    "glass" -> R.plurals.food_unit_glass
    "bowl" -> R.plurals.food_unit_bowl
    "plate" -> R.plurals.food_unit_plate
    "tbsp" -> R.plurals.food_unit_tbsp
    "tsp" -> R.plurals.food_unit_tsp
    "serving" -> R.plurals.food_unit_serving
    else -> null
}

/** "2 roti", "1 katori", "150 g". */
@Composable
fun unitAmount(unit: String, count: Double): String {
    if (unit == "g") return stringResource(R.string.food_grams, DietFormat.grams(count))
    if (unit == "ml") return stringResource(R.string.food_ml, DietFormat.grams(count))
    val res = unitPlural(unit) ?: return "${DietFormat.count(count)} $unit"
    // Up to 1 (0.5 too) takes the "one" form: Hindi's CLDR "one" covers 0–1, and "0.5 katori" reads right in English.
    val n = if (count <= 1.0 + 1e-6) 1 else 2
    return pluralStringResource(res, n, DietFormat.count(count))
}

/** The bare unit name for a chip ("katori", "roti", "g"). */
@Composable
fun unitName(unit: String): String = when (unit) {
    "g" -> stringResource(R.string.food_unit_g)
    "ml" -> stringResource(R.string.food_unit_ml)
    else -> unitPlural(unit)?.let { pluralStringResource(it, 1, "").trim() } ?: unit
}

/** "2 roti · 80 g" for an entry; just the amount for grams or a quick add with no portion. */
@Composable
fun portionLine(e: FoodLogEntry): String? {
    val unit = e.unit ?: return null
    // Number and unit are joined by a no-break space, so "150 g" never splits at big text.
    val amount = unitAmount(unit, e.unitCount ?: e.grams ?: 1.0).nbsp()
    val g = e.grams
    return if (unit != "g" && unit != "ml" && g != null) "$amount · ${stringResource(R.string.food_grams, DietFormat.grams(g)).nbsp()}" else amount
}

/** Spaces as no-break spaces (a number and its unit stay on one line). */
private fun String.nbsp(): String = replace(' ', '\u00A0')

/** The food's display name: Hindi first when the UI is in Hindi and a Hindi name exists. */
@Composable
fun displayName(name: String, nameHi: String?): String =
    if (hindiUi() && !nameHi.isNullOrBlank()) nameHi else name

/** True when the UI is in Hindi. */
@Composable
fun hindiUi(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "hi"

/** The secondary name under the display name (the other language), or null. */
@Composable
fun secondName(name: String, nameHi: String?): String? =
    if (hindiUi()) (if (!nameHi.isNullOrBlank()) name else null) else nameHi?.takeIf { it.isNotBlank() }

/** "PER KATORI ≈180 KCAL · P 9 G" (kcal left out when hidden; protein left out in the diary without numbers). */
@Composable
fun perPortionLine(choice: FoodChoice, showKcal: Boolean, showNutrients: Boolean = true): String {
    val s: Serving = choice.defaultServing()
    val r = choice.result(s)
    val unit = choice.unitDefault
    val per = if (unit == null || unit.unit == "g") stringResource(R.string.food_per_100g)
    else stringResource(R.string.food_per_unit, unitName(unit.unit).let { name ->
        // A data serving label like "1 cup (240 ml)" says more; a bare "1 serving" reads better as "per serving", in either language.
        if (unit.unit == "serving" && unit.labelEn.isNotBlank() && !unit.labelEn.trim().equals("1 serving", ignoreCase = true)) unit.labelEn else name
    })
    val parts = mutableListOf(per)
    if (showKcal) parts += stringResource(R.string.food_kcal_approx, DietFormat.int(r.totals.kcal))
    if (showNutrients) parts += stringResource(R.string.food_protein_short, DietFormat.int(r.totals.protein))
    return parts.joinToString(" · ")
}

/** The source annotation, only for non-Kinetry sources (§2.3). */
@Composable
fun sourceLabel(source: String): String? = when (source) {
    "usda" -> stringResource(R.string.food_source_usda)
    "cofid" -> stringResource(R.string.food_source_cofid)
    "fndds" -> stringResource(R.string.food_source_usda)
    "off" -> stringResource(R.string.food_source_off)
    "custom" -> stringResource(R.string.food_source_mine)
    else -> null
}

/** The diet annotation (text, not a coloured dot), only when the tag is known. */
@Composable
fun dietTagLabel(tag: String?): String? = when (tag) {
    "VEG" -> stringResource(R.string.food_tag_veg)
    "EGG" -> stringResource(R.string.food_tag_egg)
    "NONVEG" -> stringResource(R.string.food_tag_nonveg)
    else -> null
}
