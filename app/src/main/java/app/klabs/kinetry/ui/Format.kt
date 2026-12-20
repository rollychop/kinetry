package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.klabs.kinetry.R
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.core.training.WeightUnit
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** A weight in the user's unit without the unit: `62.5`, `135`, `1.25`. */
fun weightNumber(kg: Double, unit: WeightUnit): String {
    val v = Math.round(Units.fromKg(kg, unit) * 100) / 100.0
    return if (abs(v - v.roundToLong()) < 1e-9) v.roundToLong().toString() else v.toString().trimEnd('0').trimEnd('.')
}

@Composable
fun unitLabel(unit: WeightUnit): String = stringResource(if (unit == WeightUnit.KG) R.string.unit_kg else R.string.unit_lb)

/** `62.5 kg`. */
@Composable
fun weightText(kg: Double, unit: WeightUnit): String = stringResource(R.string.value_unit, weightNumber(kg, unit), unitLabel(unit))

/** A whole number with the locale's grouping: `4,250`. */
fun grouped(v: Double): String = NumberFormat.getIntegerInstance(Locale.getDefault()).format(v.roundToLong())

/** `16 DEC`-style short date for chart ends and lists. */
fun dayMonth(date: java.time.LocalDate): String = date.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))

/** `07:30` or `7:30 pm`, as the locale writes times. */
fun timeOfDay(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()
        .format(DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT).withLocale(Locale.getDefault()))

/** An estimate (e1RM) to the nearest 0.5 kg or 1 lb, as the insights round it: `81.5`. */
fun estimateNumber(kg: Double, unit: WeightUnit): String {
    val step = if (unit == WeightUnit.KG) 0.5 else 1.0
    val v = app.klabs.kinetry.core.training.Plates.round(Units.fromKg(kg, unit), step)
    return if (abs(v - v.roundToLong()) < 1e-9) v.roundToLong().toString() else v.toString().trimEnd('0').trimEnd('.')
}

@Composable
fun estimateText(kg: Double, unit: WeightUnit): String = stringResource(R.string.value_unit, estimateNumber(kg, unit), unitLabel(unit))
