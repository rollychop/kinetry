package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.training.OneRepMax
import app.klabs.kinetry.core.training.PersonalRecord
import app.klabs.kinetry.core.training.PrDetector
import app.klabs.kinetry.core.training.PrType
import app.klabs.kinetry.core.training.SetRecord
import app.klabs.kinetry.core.training.TrainingStats
import java.time.LocalDate
import java.time.ZoneId

/** What the finish summary shows. */
data class SessionSummary(
    val durationSec: Int,
    val sets: Int,
    val exercises: Int,
    val volumeKg: Double,
    /** One record per move, the most telling kind first ([Records.display]). */
    val prs: List<PersonalRecord>,
)

object Records {
    private val priority = listOf(PrType.BEST_E1RM, PrType.HEAVIEST_WEIGHT, PrType.MOST_REPS_AT_WEIGHT, PrType.MOST_REPS, PrType.LONGEST_HOLD)

    /** One record per exercise (e1RM before heaviest before reps-at-weight…), in first-found order. */
    fun display(prs: List<PersonalRecord>): List<PersonalRecord> =
        prs.groupBy { it.exerciseId }.values.map { list -> list.minBy { priority.indexOf(it.type) } }

    /** Records [session] set against every other session in [history]. */
    fun of(session: LogSession, history: List<LogSession>, zone: ZoneId): List<PersonalRecord> {
        val before = history.filter { it.uid != session.uid && it.startedAt <= session.startedAt }.records(zone)
        return PrDetector.detect(before, session.records(zone))
    }

    /**
     * Every record in [history], newest first: each session against the ones before it. One pass with
     * running bests per exercise, O(n log n) for the sort and linear after it.
     */
    fun all(history: List<LogSession>, zone: ZoneId): List<PersonalRecord> {
        val tracker = PrDetector.Tracker()
        val out = ArrayList<PersonalRecord>()
        for (s in history.sortedBy { it.startedAt }) {
            val recs = s.records(zone)
            out += display(tracker.check(recs))
            tracker.addAll(recs)
        }
        return out.asReversed().toList()
    }
}

object Summaries {
    fun of(session: LogSession, history: List<LogSession>, zone: ZoneId): SessionSummary = SessionSummary(
        durationSec = session.durationSec,
        sets = session.sets.size,
        exercises = session.exerciseIds.size,
        volumeKg = session.volumeKg,
        prs = Records.display(Records.of(session, history, zone)),
    )
}

/** The Progress screen's time range. */
enum class ProgressRange(val weeks: Int) { W4(4), M3(13), Y1(52) }

/** Minutes per discipline in one week. */
data class WeekMinutes(val weekStart: LocalDate, val minutes: Map<Discipline, Int>) {
    val total: Int get() = minutes.values.sum()
}

/**
 * Everything the Progress screen draws for a range and discipline filter, from the log alone.
 * Weeks start on Monday. Charts are oldest first; lists newest first.
 */
data class ProgressData(
    val from: LocalDate,
    val to: LocalDate,
    /** Disciplines trained each day in range (for the calendar). */
    val days: Map<LocalDate, List<Discipline>>,
    /** Week starts in range, oldest first. */
    val weeks: List<LocalDate>,
    /** Lifts with an e1RM in range, most logged first. */
    val lifts: List<String>,
    /** Best e1RM per day per lift (kg), in range, oldest first. */
    val e1rm: Map<String, List<Pair<LocalDate, Double>>>,
    /** Every e1RM point per lift (kg) up to [to], for insight bests. */
    val e1rmAll: Map<String, List<Pair<LocalDate, Double>>>,
    /** Tonnage (kg) per week in [weeks], 0 for a week without weighted sets. */
    val volume: List<Pair<LocalDate, Double>>,
    val minutes: List<WeekMinutes>,
    /** Records set in range, newest first. */
    val prs: List<PersonalRecord>,
    /** Sessions in range (with a set in the filter's discipline), newest first. */
    val sessions: List<LogSession>,
) {
    val isEmpty: Boolean get() = sessions.isEmpty()
}

object ProgressModel {
    /**
     * @param disciplineOf an exercise's discipline (null for unknown ids, which only count in "All").
     * @param filter null for all disciplines.
     */
    fun build(
        history: List<LogSession>,
        range: ProgressRange,
        filter: Discipline?,
        today: LocalDate,
        zone: ZoneId,
        disciplineOf: (String) -> Discipline?,
    ): ProgressData {
        val thisWeek = TrainingStats.weekStart(today)
        val from = thisWeek.minusWeeks(range.weeks - 1L)
        val weeks = (0 until range.weeks).map { from.plusWeeks(it.toLong()) }
        fun keep(set: LogSet) = filter == null || disciplineOf(set.exerciseId) == filter
        val upToToday = history.filter { !it.date(zone).isAfter(today) }
        val filtered = upToToday.map { s -> s.copy(sets = s.sets.filter(::keep)) }.filter { it.sets.isNotEmpty() }
        val inRange = filtered.filter { !it.date(zone).isBefore(from) }.sortedByDescending { it.startedAt }

        val days = LinkedHashMap<LocalDate, List<Discipline>>()
        inRange.sortedBy { it.startedAt }.forEach { s ->
            val d = s.date(zone)
            val ds = s.sets.mapNotNull { disciplineOf(it.exerciseId) }
            days[d] = (days[d].orEmpty() + ds).distinct().sortedBy { it.ordinal }
        }

        val allRecords = filtered.records(zone)
        val rangeRecords = allRecords.filter { !it.date.isBefore(from) }
        val strength = { r: SetRecord -> disciplineOf(r.exerciseId) == Discipline.STRENGTH }
        val liftCounts = rangeRecords.filter { strength(it) && OneRepMax.estimate(it.weightKg, it.reps) != null }
            .groupingBy { it.exerciseId }.eachCount()
        val lifts = liftCounts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }
        val e1rmAll = lifts.associateWith { TrainingStats.e1rmByDay(allRecords, it) }
        val e1rm = e1rmAll.mapValues { (_, pts) -> pts.filter { !it.first.isBefore(from) } }

        val vol = TrainingStats.weeklyVolume(rangeRecords)
        val volume = weeks.map { it to (vol[it] ?: 0.0) }

        val minutes = weeks.map { w ->
            val end = w.plusDays(6)
            val m = HashMap<Discipline, Int>()
            inRange.filter { val d = it.date(zone); !d.isBefore(w) && !d.isAfter(end) }.forEach { s ->
                minutesOf(s, disciplineOf).forEach { (k, v) -> m[k] = (m[k] ?: 0) + v }
            }
            WeekMinutes(w, m.filterValues { it > 0 })
        }

        val prs = Records.all(filtered, zone).filter { !it.date.isBefore(from) }
        return ProgressData(from, today, days, weeks, lifts, e1rm, e1rmAll, volume, minutes, prs, inRange)
    }

    /**
     * A session's minutes split by discipline. The session's wall time is shared in proportion to each
     * discipline's active time (timed work, holds, about 3 s a rep), so rest counts with the work it
     * follows. A session with no end time counts its active time only, and a workout left open for
     * hours counts the gap as a long rest only ([LogSession.durationSec]).
     */
    fun minutesOf(s: LogSession, disciplineOf: (String) -> Discipline?): Map<Discipline, Int> {
        val active = HashMap<Discipline, Int>()
        s.sets.forEach { set -> disciplineOf(set.exerciseId)?.let { d -> active[d] = (active[d] ?: 0) + set.activeSec.coerceAtLeast(1) } }
        val total = active.values.sum()
        if (total == 0) return emptyMap()
        val wall = maxOf(s.durationSec, total)
        return active.mapValues { (_, a) -> Math.round(wall * a.toDouble() / total / 60.0).toInt() }.filterValues { it > 0 }
    }

    /** Which number an exercise's sparkline plots, so every point is in the same unit. */
    enum class Metric { E1RM, HOLD, TIME, REPS }

    /** The metric for [sessions] of one move: e1RM when any set has one, else hold, time, then reps. */
    fun metricOf(sessions: List<LogSession>): Metric {
        val all = sessions.flatMap { it.sets }
        return when {
            all.any { OneRepMax.estimate(it.weightKg, it.reps) != null } -> Metric.E1RM
            all.any { it.holdSec != null } -> Metric.HOLD
            all.any { it.durationSec != null } -> Metric.TIME
            else -> Metric.REPS
        }
    }

    /** A session's best [metric] value (kg, seconds or reps), or null when it has none of that kind. */
    fun bestOf(sets: List<LogSet>, metric: Metric): Double? = when (metric) {
        Metric.E1RM -> sets.mapNotNull { OneRepMax.estimate(it.weightKg, it.reps) }.maxOrNull()
        Metric.HOLD -> sets.mapNotNull { it.holdSec }.maxOrNull()?.toDouble()
        Metric.TIME -> sets.mapNotNull { it.durationSec }.maxOrNull()?.toDouble()
        Metric.REPS -> sets.mapNotNull { it.reps }.maxOrNull()?.toDouble()
    }

    /**
     * The sparkline of [recent] sessions (newest first) as one metric, oldest point first. Sessions
     * without that metric (a bodyweight set of a weighted move) are left out rather than mixed in.
     */
    fun sparkline(recent: List<LogSession>): Pair<Metric, List<Double>> {
        val m = metricOf(recent)
        return m to recent.asReversed().mapNotNull { bestOf(it.sets, m) }
    }

    /** The best number of a set for an exercise's history sparkline: e1RM, else reps, else hold or time. */
    fun bestOf(sets: List<LogSet>): Double? {
        val e = sets.mapNotNull { OneRepMax.estimate(it.weightKg, it.reps) }.maxOrNull()
        if (e != null) return e
        sets.mapNotNull { it.holdSec }.maxOrNull()?.let { return it.toDouble() }
        sets.mapNotNull { it.durationSec }.maxOrNull()?.let { return it.toDouble() }
        return sets.mapNotNull { it.reps }.maxOrNull()?.toDouble()
    }

    /** The last [n] sessions with [exerciseId], newest first, with that move's sets only. */
    fun exerciseHistory(history: List<LogSession>, exerciseId: String, n: Int = 6): List<LogSession> =
        history.sortedByDescending { it.startedAt }
            .mapNotNull { s -> s.sets.filter { it.exerciseId == exerciseId }.takeIf { it.isNotEmpty() }?.let { s.copy(sets = it) } }
            .take(n)

    /** The sets of [exerciseId] from its most recent session before [before] (for PREV and progression). */
    fun lastSets(history: List<LogSession>, exerciseId: String, before: Long = Long.MAX_VALUE): List<LogSet> =
        history.filter { it.startedAt < before }.sortedByDescending { it.startedAt }
            .firstNotNullOfOrNull { s -> s.sets.filter { it.exerciseId == exerciseId }.sortedBy { it.setIndex }.takeIf { it.isNotEmpty() } }
            .orEmpty()
}
