package app.klabs.kinetry.core.training

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Kind of insight, for the app to pick a translated template. */
enum class InsightKind { E1RM_UP, E1RM_STEADY, E1RM_BELOW_BEST, VOLUME_UP, VOLUME_TOTAL, MINUTES_UP, MINUTES_TOTAL, NO_DATA }

/**
 * One plain-language sentence above a chart.
 * @property text English sentence.
 * @property args the numbers in [text], for translated templates.
 */
data class Insight(val kind: InsightKind, val text: String, val args: List<String> = emptyList())

/**
 * Insight sentences. They compare only with the user's own history, and a drop is never framed as a
 * failure: it is stated as a plain number next to the best so far, or not mentioned.
 */
object Insights {
    private fun fmt(v: Double): String =
        if (abs(v - v.roundToInt()) < 0.05) v.roundToInt().toString() else String.format(Locale.ROOT, "%.1f", v)

    private fun weeks(n: Int) = if (n == 1) "1 week" else "$n weeks"

    /**
     * e1RM trend over the last [windowWeeks] weeks, e.g. "Squat estimate up 5 kg in 6 weeks".
     * @param points (date, e1RM in kg), any order.
     */
    fun e1rmTrend(name: String, points: List<Pair<LocalDate, Double>>, today: LocalDate, unit: WeightUnit, windowWeeks: Int = 6): Insight {
        val inWindow = points.filter { !it.first.isAfter(today) && !it.first.isBefore(today.minusWeeks(windowWeeks.toLong())) }
            .sortedBy { it.first }
        if (inWindow.isEmpty()) return Insight(InsightKind.NO_DATA, "Log a few sets of $name to see your estimate.")
        val step = if (unit == WeightUnit.KG) 0.5 else 1.0
        val first = inWindow.first()
        val last = inWindow.last()
        val lastV = Plates.round(Units.fromKg(last.second, unit), step)
        val best = Plates.round(Units.fromKg(points.filter { !it.first.isAfter(today) }.maxOf { it.second }, unit), step)
        val delta = lastV - Plates.round(Units.fromKg(first.second, unit), step)
        val span = ceil(ChronoUnit.DAYS.between(first.first, last.first) / 7.0).toInt().coerceAtLeast(1)
        val u = unit.symbol
        return when {
            delta >= step && inWindow.size > 1 ->
                Insight(InsightKind.E1RM_UP, "$name estimate up ${fmt(delta)} $u in ${weeks(span)}", listOf(name, fmt(delta), u, span.toString()))
            lastV + step <= best ->
                Insight(InsightKind.E1RM_BELOW_BEST, "$name estimate ${fmt(lastV)} $u. Your best so far is ${fmt(best)} $u.", listOf(name, fmt(lastV), u, fmt(best)))
            else ->
                Insight(InsightKind.E1RM_STEADY, "$name estimate steady at ${fmt(lastV)} $u", listOf(name, fmt(lastV), u))
        }
    }

    /**
     * Weekly volume against the average of earlier weeks, e.g. "Squat volume up 8% on your 4-week average".
     * A lower week is shown as its total only.
     */
    fun volume(name: String, thisWeekKg: Double, previousWeeksKg: List<Double>, unit: WeightUnit): Insight {
        val total = Units.fromKg(thisWeekKg, unit).roundToInt()
        val prev = previousWeeksKg.filter { it > 0 }
        if (prev.isNotEmpty()) {
            val avg = prev.average()
            val pct = ((thisWeekKg - avg) / avg * 100).roundToInt()
            if (pct >= 1) {
                return Insight(InsightKind.VOLUME_UP, "$name volume up $pct% on your ${prev.size}-week average",
                    listOf(name, pct.toString(), prev.size.toString()))
            }
        }
        return Insight(InsightKind.VOLUME_TOTAL, "$name volume this week: $total ${unit.symbol}", listOf(name, total.toString(), unit.symbol))
    }

    /** Minutes in a discipline this week, mentioning last week only when this week is higher. */
    fun minutes(discipline: String, thisWeek: Int, lastWeek: Int): Insight =
        if (thisWeek > lastWeek && lastWeek > 0) {
            Insight(InsightKind.MINUTES_UP, "$thisWeek minutes of $discipline this week, ${thisWeek - lastWeek} more than last week",
                listOf(thisWeek.toString(), discipline, (thisWeek - lastWeek).toString()))
        } else {
            Insight(InsightKind.MINUTES_TOTAL, "$thisWeek minutes of $discipline this week", listOf(thisWeek.toString(), discipline))
        }
}
