package app.klabs.kinetry.core.training

import app.klabs.kinetry.core.content.Discipline
import java.time.LocalDate

/** Estimated one-rep max. */
object OneRepMax {
    /** Estimates beyond this many reps are not made more precise; higher reps are capped to it. */
    const val MAX_REPS = 12

    /** Epley: w × (1 + r/30). */
    fun epley(weight: Double, reps: Int): Double = weight * (1 + reps / 30.0)

    /** Brzycki: w × 36 / (37 − r). */
    fun brzycki(weight: Double, reps: Int): Double = weight * 36.0 / (37 - reps)

    /**
     * e1RM for a set: the weight itself for 1 rep, Epley for 2–10 reps, Brzycki for 11–12, and reps above
     * 12 are capped at 12 (a conservative estimate). Null for no weight or no reps.
     */
    fun estimate(weight: Double?, reps: Int?): Double? {
        if (weight == null || reps == null || reps < 1 || weight <= 0.0) return null
        val r = reps.coerceAtMost(MAX_REPS)
        return when {
            r == 1 -> weight
            r <= 10 -> epley(weight, r)
            else -> brzycki(weight, r)
        }
    }
}

/**
 * A logged set, as the training logic sees it. Weight is in kg; [reps] or [holdSec] may be null.
 * [durationSec] is the active time (cardio intervals, holds), used for minutes per discipline.
 */
data class SetRecord(
    val exerciseId: String,
    val date: LocalDate,
    val weightKg: Double? = null,
    val reps: Int? = null,
    val holdSec: Int? = null,
    val durationSec: Int? = null,
)

/** Kind of personal record. */
enum class PrType {
    HEAVIEST_WEIGHT,
    BEST_E1RM,
    MOST_REPS_AT_WEIGHT,
    LONGEST_HOLD,

    /** Most reps in one set with no weight logged (bodyweight). */
    MOST_REPS,
}

/**
 * A new personal record.
 * @property value the new best (kg, reps or seconds).
 * @property previous the best before this session.
 * @property weightKg for [PrType.MOST_REPS_AT_WEIGHT], the weight it was at.
 */
data class PersonalRecord(
    val type: PrType,
    val exerciseId: String,
    val value: Double,
    val previous: Double,
    val date: LocalDate,
    val weightKg: Double? = null,
)

/**
 * Finds personal records, always against the user's own history.
 *
 * A record needs an earlier value to beat: the first time an exercise (or a weight, for reps-at-weight,
 * or a bodyweight set, for most reps) is logged sets the baseline and is not reported. Within a session only the best improvement per
 * record kind (and per weight) is reported.
 */
object PrDetector {
    private const val WEIGHT_EPS = 0.01

    private class Bests {
        var heaviest: Double? = null
        var e1rm: Double? = null
        var hold: Double? = null
        var bodyweightReps: Int? = null
        val repsAt = HashMap<Long, Int>()
    }

    private fun weightKey(w: Double) = Math.round(w / WEIGHT_EPS)

    /** Records set by [session] compared with [history] (history must not include the session). */
    fun detect(history: List<SetRecord>, session: List<SetRecord>): List<PersonalRecord> {
        val t = Tracker()
        t.addAll(history)
        return t.check(session)
    }

    /**
     * Running bests per exercise, so a whole history is checked in one pass: [check] each session
     * against the sessions before it, then [addAll] it. Linear in the number of sets.
     */
    class Tracker {
        private val bests = HashMap<String, Bests>()

        fun addAll(sets: List<SetRecord>) = sets.forEach { add(bests.getOrPut(it.exerciseId, ::Bests), it) }

        /** Records [session] sets against what was added so far, without adding it. */
        fun check(session: List<SetRecord>): List<PersonalRecord> {
            val found = LinkedHashMap<String, PersonalRecord>()
            for (s in session) {
                val prev = bests[s.exerciseId] ?: continue
                fun report(type: PrType, value: Double, before: Double?, weight: Double? = null) {
                    if (before == null || value <= before + 1e-9) return
                    val k = "$type|${s.exerciseId}|${weight?.let(::weightKey)}"
                    val old = found[k]
                    if (old == null || value > old.value) found[k] = PersonalRecord(type, s.exerciseId, value, before, s.date, weight)
                }
                s.weightKg?.takeIf { (s.reps ?: 0) > 0 }?.let { report(PrType.HEAVIEST_WEIGHT, it, prev.heaviest) }
                OneRepMax.estimate(s.weightKg, s.reps)?.let { report(PrType.BEST_E1RM, it, prev.e1rm) }
                if (s.weightKg != null && s.reps != null) {
                    report(PrType.MOST_REPS_AT_WEIGHT, s.reps.toDouble(), prev.repsAt[weightKey(s.weightKg)]?.toDouble(), s.weightKg)
                }
                if (s.weightKg == null && s.reps != null && s.reps > 0) {
                    report(PrType.MOST_REPS, s.reps.toDouble(), prev.bodyweightReps?.toDouble())
                }
                s.holdSec?.let { report(PrType.LONGEST_HOLD, it.toDouble(), prev.hold) }
            }
            return found.values.toList()
        }
    }

    private fun add(b: Bests, s: SetRecord) {
        if (s.weightKg != null && (s.reps ?: 0) > 0) b.heaviest = maxOf(b.heaviest ?: 0.0, s.weightKg)
        OneRepMax.estimate(s.weightKg, s.reps)?.let { b.e1rm = maxOf(b.e1rm ?: 0.0, it) }
        if (s.weightKg != null && s.reps != null) {
            val k = weightKey(s.weightKg)
            b.repsAt[k] = maxOf(b.repsAt[k] ?: 0, s.reps)
        }
        if (s.weightKg == null && s.reps != null && s.reps > 0) b.bodyweightReps = maxOf(b.bodyweightReps ?: 0, s.reps)
        s.holdSec?.let { b.hold = maxOf(b.hold ?: 0.0, it.toDouble()) }
    }
}

/** Time spent in one discipline on one day. */
data class ActivityEntry(val date: LocalDate, val discipline: Discipline, val durationSec: Int)

/** Totals for the Progress screen. */
object TrainingStats {
    /** The first day of the week containing [date]. */
    fun weekStart(date: LocalDate, firstDay: java.time.DayOfWeek = java.time.DayOfWeek.MONDAY): LocalDate {
        val diff = (date.dayOfWeek.value - firstDay.value + 7) % 7
        return date.minusDays(diff.toLong())
    }

    /** Weight × reps for a set, or null when either is missing. */
    fun volumeKg(s: SetRecord): Double? = if (s.weightKg != null && s.reps != null) s.weightKg * s.reps else null

    /** Tonnage (kg) per week, keyed by week start, oldest first. Sets without weight are skipped. */
    fun weeklyVolume(sets: List<SetRecord>, firstDay: java.time.DayOfWeek = java.time.DayOfWeek.MONDAY): Map<LocalDate, Double> =
        sets.mapNotNull { s -> volumeKg(s)?.let { weekStart(s.date, firstDay) to it } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }.toSortedMap()

    /** Number of sets per week, keyed by week start. */
    fun weeklySets(sets: List<SetRecord>, firstDay: java.time.DayOfWeek = java.time.DayOfWeek.MONDAY): Map<LocalDate, Int> =
        sets.groupingBy { weekStart(it.date, firstDay) }.eachCount().toSortedMap()

    /** Whole minutes per discipline for entries dated [from]..[to] (inclusive). Disciplines with no time are omitted. */
    fun minutesByDiscipline(entries: List<ActivityEntry>, from: LocalDate, to: LocalDate): Map<Discipline, Int> =
        entries.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }
            .groupBy { it.discipline }
            .mapValues { (_, v) -> v.sumOf { it.durationSec } / 60 }
            .filterValues { it > 0 }

    /** Best e1RM per day for one exercise, oldest first (for the e1RM chart). */
    fun e1rmByDay(sets: List<SetRecord>, exerciseId: String): List<Pair<LocalDate, Double>> =
        sets.filter { it.exerciseId == exerciseId }
            .mapNotNull { s -> OneRepMax.estimate(s.weightKg, s.reps)?.let { s.date to it } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
            .toSortedMap().map { it.key to it.value }
}
