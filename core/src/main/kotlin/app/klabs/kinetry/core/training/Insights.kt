package app.klabs.kinetry.core.training

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Kind of insight. [key] is stable: the app maps it to a (plural) string resource and fills in
 * [Insight.args]; see each kind for its arguments.
 */
enum class InsightKind(val key: String) {
    /** args: name, delta, unit, weeks. quantity = weeks. "Squat estimate up 5 kg in 6 weeks". */
    E1RM_UP("insight.e1rm_up"),

    /** args: name, value, unit. "Squat estimate steady at 100 kg" (two or more points). */
    E1RM_STEADY("insight.e1rm_steady"),

    /** args: name, value, unit, best. "Squat estimate 100 kg. Your best so far is 110 kg." */
    E1RM_BELOW_BEST("insight.e1rm_below_best"),

    /** args: name, value, unit. "Squat estimate 100 kg" (a single point: no trend yet). */
    E1RM_FIRST("insight.e1rm_first"),

    /** args: name, percent, weeks. quantity = weeks. "Squat volume up 8% on your 4-week average". */
    VOLUME_UP("insight.volume_up"),

    /**
     * args: name, amount, unit, weeks. quantity = weeks. "Squat volume up 900 kg on your 4-week
     * average" (used instead of a silly percentage when the earlier weeks were tiny).
     */
    VOLUME_UP_BY("insight.volume_up_by"),

    /** args: name, total, unit. "Squat volume this week: 800 kg". */
    VOLUME_TOTAL("insight.volume_total"),

    /** args: minutes, discipline, more. quantity = minutes. "45 minutes of yoga this week, 15 more than last week". */
    MINUTES_UP("insight.minutes_up"),

    /** args: minutes, discipline. quantity = minutes. "1 minute of yoga this week". */
    MINUTES_TOTAL("insight.minutes_total"),

    /** args: name. "Log a few sets of Squat to see your estimate." */
    NO_DATA("insight.no_data"),

    /** args: more, discipline, minutes. quantity = more. "4 minutes longer than your last cardio session". */
    SESSION_LONGER("insight.session_longer"),

    /** args: minutes, discipline. quantity = minutes. "Your longest cardio session so far: 26 minutes". */
    SESSION_LONGEST("insight.session_longest"),

    /**
     * args: minutes, discipline, count. quantity = count. "Your first cardio session" or "5 cardio
     * sessions logged so far": a session no longer than the last, said without repeating its minutes,
     * which the card already shows (UI recheck minor 9).
     */
    SESSION_COUNT("insight.session_count"),

    /** args: name, percent. "Squat: 80% of reps counted in your first camera session". */
    FORM_FIRST("insight.form_first"),

    /** args: name, now, before. "Squat: 92% of reps counted lately, up from 75%". */
    FORM_UP("insight.form_up"),

    /** args: name, percent, sessions. quantity = sessions. "Squat: 88% of reps counted across 6 camera sessions". */
    FORM_STEADY("insight.form_steady"),
}

/**
 * One plain-language sentence above a chart, as data: the app formats it from [kind]'s string
 * resource (a plural resource where [quantity] is set) with [args] in order.
 *
 * @property args the values to fill in, already formatted as numbers in the user's unit.
 * @property quantity the number that decides singular or plural (minutes, weeks), or null.
 */
data class Insight(val kind: InsightKind, val args: List<String>, val quantity: Int? = null) {
    /** Stable string key ([InsightKind.key]). */
    val key: String get() = kind.key

    /** The English sentence ([Insights.english]); for tests and logs, not for display in other languages. */
    val text: String get() = Insights.english(this)
}

/**
 * Insight sentences. They compare only with the user's own history, and a drop is never framed as a
 * failure: it is stated as a plain number next to the best so far, or not mentioned.
 */
object Insights {
    /** Above this percentage the volume change is shown as an amount, not a percentage. */
    const val MAX_PERCENT = 100

    private fun fmt(v: Double): String =
        if (abs(v - v.roundToInt()) < 0.05) v.roundToInt().toString() else String.format(Locale.ROOT, "%.1f", v)

    private fun plural(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

    /** English text of [i] (the app uses string resources instead). */
    fun english(i: Insight): String {
        val a = i.args
        return when (i.kind) {
            InsightKind.E1RM_UP -> "${a[0]} estimate up ${a[1]} ${a[2]} in ${plural(a[3].toInt(), "week", "weeks")}"
            InsightKind.E1RM_STEADY -> "${a[0]} estimate steady at ${a[1]} ${a[2]}"
            InsightKind.E1RM_BELOW_BEST -> "${a[0]} estimate ${a[1]} ${a[2]}. Your best so far is ${a[3]} ${a[2]}."
            InsightKind.E1RM_FIRST -> "${a[0]} estimate ${a[1]} ${a[2]}"
            InsightKind.VOLUME_UP -> "${a[0]} volume up ${a[1]}% on your ${a[2]}-week average"
            InsightKind.VOLUME_UP_BY -> "${a[0]} volume up ${a[1]} ${a[2]} on your ${a[3]}-week average"
            InsightKind.VOLUME_TOTAL -> "${a[0]} volume this week: ${a[1]} ${a[2]}"
            InsightKind.MINUTES_UP -> "${plural(a[0].toInt(), "minute", "minutes")} of ${a[1]} this week, ${a[2]} more than last week"
            InsightKind.MINUTES_TOTAL -> "${plural(a[0].toInt(), "minute", "minutes")} of ${a[1]} this week"
            InsightKind.NO_DATA -> "Log a few sets of ${a[0]} to see your estimate."
            InsightKind.SESSION_LONGER -> "${plural(a[0].toInt(), "minute", "minutes")} longer than your last ${a[1]} session"
            InsightKind.SESSION_LONGEST -> "Your longest ${a[1]} session so far: ${plural(a[0].toInt(), "minute", "minutes")}"
            InsightKind.FORM_FIRST -> "${a[0]}: ${a[1]}% of reps counted in your first camera session"
            InsightKind.FORM_UP -> "${a[0]}: ${a[1]}% of reps counted lately, up from ${a[2]}%"
            InsightKind.FORM_STEADY -> "${a[0]}: ${a[1]}% of reps counted across ${a[2]} camera sessions"
            InsightKind.SESSION_COUNT ->
                if (a[2] == "1") "Your first ${a[1]} session" else "${a[2]} ${a[1]} sessions logged so far"
        }
    }

    /**
     * e1RM trend over the last [windowWeeks] weeks, e.g. "Squat estimate up 5 kg in 6 weeks".
     * A single point gives the estimate only ([InsightKind.E1RM_FIRST]), never a trend.
     * @param points (date, e1RM in kg), any order.
     */
    fun e1rmTrend(name: String, points: List<Pair<LocalDate, Double>>, today: LocalDate, unit: WeightUnit, windowWeeks: Int = 6): Insight {
        val inWindow = points.filter { !it.first.isAfter(today) && !it.first.isBefore(today.minusWeeks(windowWeeks.toLong())) }
            .sortedBy { it.first }
        if (inWindow.isEmpty()) return Insight(InsightKind.NO_DATA, listOf(name))
        val step = if (unit == WeightUnit.KG) 0.5 else 1.0
        val first = inWindow.first()
        val last = inWindow.last()
        val lastV = Plates.round(Units.fromKg(last.second, unit), step)
        val best = Plates.round(Units.fromKg(points.filter { !it.first.isAfter(today) }.maxOf { it.second }, unit), step)
        val delta = lastV - Plates.round(Units.fromKg(first.second, unit), step)
        val span = ceil(ChronoUnit.DAYS.between(first.first, last.first) / 7.0).toInt().coerceAtLeast(1)
        val u = unit.symbol
        return when {
            delta >= step && inWindow.size > 1 -> Insight(InsightKind.E1RM_UP, listOf(name, fmt(delta), u, span.toString()), span)
            lastV + step <= best -> Insight(InsightKind.E1RM_BELOW_BEST, listOf(name, fmt(lastV), u, fmt(best)))
            inWindow.size == 1 -> Insight(InsightKind.E1RM_FIRST, listOf(name, fmt(lastV), u))
            else -> Insight(InsightKind.E1RM_STEADY, listOf(name, fmt(lastV), u))
        }
    }

    /**
     * Weekly volume against the average of earlier weeks, e.g. "Squat volume up 8% on your 4-week average".
     * A rise of more than [MAX_PERCENT]% (a tiny earlier average) is stated as an amount instead.
     * A lower week is shown as its total only.
     */
    fun volume(name: String, thisWeekKg: Double, previousWeeksKg: List<Double>, unit: WeightUnit): Insight {
        val total = Units.fromKg(thisWeekKg, unit).roundToInt()
        val prev = previousWeeksKg.filter { it > 0 }
        if (prev.isNotEmpty()) {
            val avg = prev.average()
            val pct = ((thisWeekKg - avg) / avg * 100).roundToInt()
            if (pct in 1..MAX_PERCENT) {
                return Insight(InsightKind.VOLUME_UP, listOf(name, pct.toString(), prev.size.toString()), prev.size)
            }
            if (pct > MAX_PERCENT) {
                val more = Units.fromKg(thisWeekKg - avg, unit).roundToInt()
                return Insight(InsightKind.VOLUME_UP_BY, listOf(name, more.toString(), unit.symbol, prev.size.toString()), prev.size)
            }
        }
        return Insight(InsightKind.VOLUME_TOTAL, listOf(name, total.toString(), unit.symbol))
    }

    /**
     * About one session (Today's last-session card): its minutes in its main discipline, set against the
     * earlier sessions of that discipline ([earlier], oldest first). Longer than every one of at least two
     * earlier sessions: the longest so far; longer than the last: by how much; else how many sessions of
     * it there have been. A shorter session is never framed as a drop.
     */
    fun session(discipline: String, minutes: Int, earlier: List<Int>): Insight {
        val prev = earlier.filter { it > 0 }
        return when {
            prev.size >= 2 && minutes > prev.max() ->
                Insight(InsightKind.SESSION_LONGEST, listOf(minutes.toString(), discipline), minutes)
            prev.isNotEmpty() && minutes > prev.last() -> {
                val more = minutes - prev.last()
                Insight(InsightKind.SESSION_LONGER, listOf(more.toString(), discipline, minutes.toString()), more)
            }
            else -> (prev.size + 1).let { n -> Insight(InsightKind.SESSION_COUNT, listOf(minutes.toString(), discipline, n.toString()), n) }
        }
    }

    /** Minutes in a discipline this week, mentioning last week only when this week is higher. */
    fun minutes(discipline: String, thisWeek: Int, lastWeek: Int): Insight =
        if (thisWeek > lastWeek && lastWeek > 0) {
            Insight(InsightKind.MINUTES_UP, listOf(thisWeek.toString(), discipline, (thisWeek - lastWeek).toString()), thisWeek)
        } else {
            Insight(InsightKind.MINUTES_TOTAL, listOf(thisWeek.toString(), discipline), thisWeek)
        }
}
