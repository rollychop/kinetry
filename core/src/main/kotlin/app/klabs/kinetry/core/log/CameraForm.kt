package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.training.Insight
import app.klabs.kinetry.core.training.InsightKind
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** One camera coach set as the form trend reads it: when, which move, reps counted and not counted. */
data class CameraFormRow(
    val sessionUid: String,
    val startedAt: Long,
    val exerciseId: String,
    val reps: Int,
    val flaggedReps: Int,
)

/** One session's form for a move: reps counted out of every attempt the coach saw. */
data class CameraFormPoint(val date: LocalDate, val good: Int, val attempts: Int) {
    /** Counted reps as a whole percentage of attempts. */
    val percent: Int get() = if (attempts == 0) 0 else (good * 100.0 / attempts).roundToInt()
}

/** A move's form over a range, oldest session first. */
data class CameraFormSeries(val exerciseId: String, val points: List<CameraFormPoint>)

/**
 * Progress → Camera form: per camera rep coach, the share of attempts that counted in each session.
 * Holds have no attempts and are left out. Like every Progress sentence it compares only with the
 * user's own past, and a lower share is never framed as a drop.
 */
object CameraForm {
    /** How many sessions at each end are averaged when the trend is told. */
    const val ENDS = 3

    /** An improvement smaller than this (percentage points) is told as steady. */
    const val MIN_RISE = 5

    /**
     * The series for sessions from the Monday [weeks] - 1 weeks before [today]'s week up to [today],
     * per move, ordered by the most recent session first (the move practised last leads).
     */
    fun series(rows: List<CameraFormRow>, today: LocalDate, weeks: Int, zone: ZoneId): List<CameraFormSeries> {
        val from = today.with(DayOfWeek.MONDAY).minusWeeks(weeks - 1L)
        fun date(r: CameraFormRow) = Instant.ofEpochMilli(r.startedAt).atZone(zone).toLocalDate()
        return rows.asSequence()
            .filter { it.reps + it.flaggedReps > 0 }
            .filter { val d = date(it); !d.isBefore(from) && !d.isAfter(today) }
            .groupBy { it.exerciseId }
            .map { (id, list) ->
                val points = list.groupBy { it.sessionUid }.values
                    .map { s -> Triple(s.minOf { it.startedAt }, s.sumOf { it.reps }, s.sumOf { it.reps + it.flaggedReps }) }
                    .sortedBy { it.first }
                    .map { (at, good, all) -> CameraFormPoint(Instant.ofEpochMilli(at).atZone(zone).toLocalDate(), good, all) }
                CameraFormSeries(id, points) to list.maxOf { it.startedAt }
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /**
     * The sentence over the chart: the first session's share; the recent sessions' share up from the
     * earliest ones; or the share across all sessions in the range.
     */
    fun insight(name: String, s: CameraFormSeries): Insight {
        val p = s.points
        if (p.size <= 1) return Insight(InsightKind.FORM_FIRST, listOf(name, (p.firstOrNull()?.percent ?: 0).toString()))
        val n = minOf(ENDS, p.size / 2)
        fun share(list: List<CameraFormPoint>) = (list.sumOf { it.good } * 100.0 / list.sumOf { it.attempts }.coerceAtLeast(1)).roundToInt()
        val before = share(p.take(n))
        val now = share(p.takeLast(n))
        return if (now - before >= MIN_RISE) {
            Insight(InsightKind.FORM_UP, listOf(name, now.toString(), before.toString()))
        } else {
            Insight(InsightKind.FORM_STEADY, listOf(name, share(p).toString(), p.size.toString()), p.size)
        }
    }
}
