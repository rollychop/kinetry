package app.klabs.kinetry.core.training

import app.klabs.kinetry.core.content.Program
import app.klabs.kinetry.core.content.ProgramDay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Training weekdays as a bitmask: bit 0 = Monday … bit 6 = Sunday (stored in `ActivePlan.trainingDays`).
 */
@JvmInline
value class TrainingDays(val mask: Int) {
    init {
        require(mask in 1..0x7F) { "pick at least one training day" }
    }

    operator fun contains(day: DayOfWeek): Boolean = mask and (1 shl (day.value - 1)) != 0

    /** Number of training days per week. */
    val count: Int get() = Integer.bitCount(mask)

    /** The chosen days, Monday first. */
    val days: List<DayOfWeek> get() = DayOfWeek.entries.filter { it in this }

    companion object {
        fun of(vararg days: DayOfWeek) = TrainingDays(days.fold(0) { m, d -> m or (1 shl (d.value - 1)) })

        /** A spread-out default for [perWeek] days (e.g. 3 → Mon, Wed, Fri). */
        fun defaultFor(perWeek: Int): TrainingDays = when (perWeek.coerceIn(1, 7)) {
            1 -> of(DayOfWeek.WEDNESDAY)
            2 -> of(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)
            3 -> of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
            4 -> of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
            5 -> of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
            6 -> TrainingDays(0x3F)
            else -> TrainingDays(0x7F)
        }
    }
}

/** What the plan says for a date. */
sealed interface PlanDay {
    /** Before the start date. */
    data object NotStarted : PlanDay

    /** After the last week. */
    data object Finished : PlanDay

    /** Not a training day; [week] is 1-based. */
    data class Rest(val week: Int, val weeks: Int) : PlanDay

    /**
     * A session.
     * @property dayIndex index into [Program.days].
     * @property week 1-based week ("week [week] of [weeks]").
     * @property session 1-based session number since the start.
     */
    data class Session(val dayIndex: Int, val day: ProgramDay, val week: Int, val weeks: Int, val session: Int) : PlanDay
}

/**
 * Maps dates to plan days. Week 1 starts on [start]; sessions fall on [days]. Plan days rotate in order
 * across sessions (A, B, A, B…), restricted to those active in the current week (phased plans).
 */
class PlanSchedule(val program: Program, val start: LocalDate, val days: TrainingDays) {
    init {
        require(program.days.isNotEmpty()) { "program has no days" }
    }

    /** Last date of the plan. */
    val end: LocalDate get() = start.plusDays(program.weeks * 7L - 1)

    /** 1-based week of [date] (may be ≤ 0 or beyond [Program.weeks]). */
    fun weekOf(date: LocalDate): Int = Math.floorDiv(ChronoUnit.DAYS.between(start, date), 7L).toInt() + 1

    /** Training days in [start, date). */
    private fun sessionsBefore(date: LocalDate): Int {
        val n = ChronoUnit.DAYS.between(start, date).toInt()
        if (n <= 0) return 0
        var count = (n / 7) * days.count
        var d = start.plusDays((n / 7) * 7L)
        while (d.isBefore(date)) {
            if (d.dayOfWeek in days) count++
            d = d.plusDays(1)
        }
        return count
    }

    /** What the plan says for [date]. */
    fun dayOn(date: LocalDate): PlanDay {
        if (date.isBefore(start)) return PlanDay.NotStarted
        val week = weekOf(date)
        if (week > program.weeks) return PlanDay.Finished
        if (date.dayOfWeek !in days) return PlanDay.Rest(week, program.weeks)
        val before = sessionsBefore(date)
        val eligible = program.days.indices.filter { program.days[it].activeInWeek(week) }
            .ifEmpty { program.days.indices.toList() }
        val idx = eligible[before % eligible.size]
        return PlanDay.Session(idx, program.days[idx], week, program.weeks, before + 1)
    }

    /** The first session on or after [from], or null if the plan has ended. */
    fun nextSession(from: LocalDate): PlanDay.Session? {
        var d = if (from.isBefore(start)) start else from
        while (!d.isAfter(end)) {
            (dayOn(d) as? PlanDay.Session)?.let { return it }
            d = d.plusDays(1)
        }
        return null
    }

    /** Total sessions in the plan. */
    val totalSessions: Int get() = sessionsBefore(end.plusDays(1))
}
