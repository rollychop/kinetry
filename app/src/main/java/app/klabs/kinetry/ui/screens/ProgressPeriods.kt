package app.klabs.kinetry.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.ProgressData
import app.klabs.kinetry.core.log.ProgressModel
import app.klabs.kinetry.core.log.ProgressRange
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.ui.dayMonth
import app.klabs.kinetry.ui.disciplineLabel
import app.klabs.kinetry.ui.unitLabel
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * One bar of the volume and minutes charts: a week for 4W and 3M, a month for 1Y (B8, critique M2
 * majors 5 and 6). [partial] marks the period still running, drawn and worded as "so far".
 */
data class Period(
    val start: LocalDate,
    val end: LocalDate,
    /** The tick label, upper case: `16 DEC`, `JAN`, `DEC '25`. */
    val label: String,
    val volumeKg: Double,
    val minutes: Map<Discipline, Int>,
    val partial: Boolean,
) {
    val totalMinutes: Int get() = minutes.values.sum()
}

object Periods {
    fun of(
        data: ProgressData,
        range: ProgressRange,
        today: LocalDate,
        zone: ZoneId,
        locale: Locale,
        disciplineOf: (String) -> Discipline?,
    ): List<Period> {
        if (range != ProgressRange.Y1) {
            return data.weeks.mapIndexed { i, w ->
                Period(
                    w, w.plusDays(6), dayMonth(w).uppercase(locale),
                    data.volume.getOrNull(i)?.second ?: 0.0,
                    data.minutes.getOrNull(i)?.minutes.orEmpty(),
                    partial = w.plusDays(6).isAfter(today),
                )
            }
        }
        val now = YearMonth.from(today)
        val months = (11 downTo 0).map { now.minusMonths(it.toLong()) }
        return months.mapIndexed { i, m ->
            val inMonth = data.sessions.filter { YearMonth.from(it.date(zone)) == m }
            val minutes = HashMap<Discipline, Int>()
            inMonth.forEach { s -> ProgressModel.minutesOf(s, disciplineOf).forEach { (d, v) -> minutes[d] = (minutes[d] ?: 0) + v } }
            val name = m.month.getDisplayName(TextStyle.SHORT, locale).uppercase(locale).trimEnd('.')
            // The year goes on the current month (always labelled) and on each January, so a year view
            // never reads as reversed.
            val label = if (i == 11 || m.monthValue == 1) "$name '" + "%02d".format(m.year % 100) else name
            Period(m.atDay(1), m.atEndOfMonth(), label, inMonth.sumOf { it.volumeKg }, minutes.filterValues { it > 0 }, partial = m == now)
        }
    }

    /** How far through [p] today is, 0..1 (for "on pace"). */
    fun elapsed(p: Period, today: LocalDate): Double {
        val days = ChronoUnit.DAYS.between(p.start, p.end) + 1
        val done = (ChronoUnit.DAYS.between(p.start, today) + 1).coerceIn(1, days)
        return done.toDouble() / days
    }
}

/** "4,250" with the locale's grouping. */
private fun groupedInt(v: Double): String = String.format(Locale.getDefault(), "%,d", Math.round(v))

/**
 * The volume sentence (B1): it interprets the current period against the user's own average of the
 * earlier ones in range, reads a period still running as pace ("so far"), and never leads with zero.
 */
@Composable
fun volumeInsight(periods: List<Period>, range: ProgressRange, sessions: List<LogSession>, unit: WeightUnit, today: LocalDate): String {
    val u = unitLabel(unit)
    val pattern = stringResource(R.string.value_unit, "\u0000", u)
    fun amount(kg: Double) = pattern.replace("\u0000", groupedInt(Units.fromKg(kg, unit)))
    val cur = periods.lastOrNull()
    val earlier = periods.dropLast(1).map { it.volumeKg }.filter { it > 0 }.let { if (range == ProgressRange.Y1) it else it.takeLast(4) }
    val monthly = range == ProgressRange.Y1
    if (cur != null && cur.volumeKg > 0 && earlier.isNotEmpty()) {
        val avg = earlier.average()
        val pace = avg * Periods.elapsed(cur, today)
        val now = amount(cur.volumeKg)
        return when {
            cur.volumeKg >= avg -> stringResource(if (monthly) R.string.progress_vol_ahead_m else R.string.progress_vol_ahead_w, now, amount(avg))
            cur.volumeKg >= pace * 0.9 -> stringResource(if (monthly) R.string.progress_vol_pace_m else R.string.progress_vol_pace_w, now)
            else -> stringResource(if (monthly) R.string.progress_vol_early_m else R.string.progress_vol_early_w, now, amount(avg))
        }
    }
    val total = periods.sumOf { it.volumeKg }
    val count = sessions.count { it.volumeKg > 0 }
    return pluralStringResource(R.plurals.progress_vol_range, count, amount(total), rangePhrase(range), count)
}

/** The minutes sentence, the same way; at zero it falls back to days trained in the range. */
@Composable
fun minutesInsight(
    periods: List<Period>, range: ProgressRange, filter: Discipline?, days: Map<LocalDate, List<Discipline>>, today: LocalDate,
): String {
    val what = filter?.let { disciplineLabel(it).lowercase(Locale.getDefault()) } ?: stringResource(R.string.progress_training_word)
    val cur = periods.lastOrNull()
    val earlier = periods.dropLast(1).map { it.totalMinutes }.filter { it > 0 }.let { if (range == ProgressRange.Y1) it else it.takeLast(4) }
    val monthly = range == ProgressRange.Y1
    if (cur != null && cur.totalMinutes > 0 && earlier.isNotEmpty()) {
        val avg = Math.round(earlier.average()).toInt()
        val m = cur.totalMinutes
        val pace = avg * Periods.elapsed(cur, today)
        return when {
            m >= avg -> pluralStringResource(if (monthly) R.plurals.progress_min_ahead_m else R.plurals.progress_min_ahead_w, m, m, what, avg)
            m >= pace * 0.9 -> pluralStringResource(if (monthly) R.plurals.progress_min_pace_m else R.plurals.progress_min_pace_w, m, m, what)
            else -> pluralStringResource(if (monthly) R.plurals.progress_min_early_m else R.plurals.progress_min_early_w, m, m, what, avg)
        }
    }
    val trainedDays = days.count { (_, ds) -> filter == null || filter in ds }
    val who = filter?.let { disciplineLabel(it) } ?: stringResource(R.string.progress_training_cap)
    return pluralStringResource(R.plurals.progress_min_days, trainedDays, who, trainedDays, rangePhrase(range))
}

@Composable
fun rangePhrase(range: ProgressRange): String = stringResource(
    when (range) {
        ProgressRange.W4 -> R.string.progress_phrase_4w
        ProgressRange.M3 -> R.string.progress_phrase_3m
        ProgressRange.Y1 -> R.string.progress_phrase_1y
    },
)
