package app.klabs.kinetry.ui

import app.klabs.kinetry.core.content.BodyRegion
import app.klabs.kinetry.core.content.ContentFilter
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.content.Program
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.training.PlanDay
import app.klabs.kinetry.core.training.PlanSchedule
import app.klabs.kinetry.core.training.TrainingDays
import app.klabs.kinetry.data.ActivePlan
import app.klabs.kinetry.data.AppSettings
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.roundToInt

/*
 * Plain logic behind the screens, kept out of composables so it can be unit-tested.
 */

/** Library groups, in display order. Section headers only show when the search box is empty. */
enum class LibrarySection {
    SQUAT_LUNGE, HINGE, PUSH, PULL, ARMS, CORE,
    CARDIO_RUN, CARDIO_CONDITIONING,
    YOGA_STANDING, YOGA_FLOOR, YOGA_SEATED,
    MOBILITY_LOWER, MOBILITY_SPINE, MOBILITY_UPPER,
}

/** What the Library shows: the search text and the facet filter. */
data class LibraryQuery(val text: String = "", val filter: ContentFilter = ContentFilter()) {
    /** The one discipline chosen in the chip row, or null for All. */
    val discipline: Discipline? get() = filter.disciplines.singleOrNull()

    /** Facets other than discipline (they show as removable chips and count on the Filters chip). */
    val sheetFilterCount: Int
        get() = filter.equipment.size + filter.regions.size + filter.levels.size + if (filter.cameraOnly) 1 else 0

    fun withDiscipline(d: Discipline?): LibraryQuery =
        copy(filter = filter.copy(disciplines = if (d == null) emptySet() else setOf(d)))

    /** Clears every facet and the search text. */
    fun cleared(): LibraryQuery = LibraryQuery()
}

/** A group of results under a header; [section] is null for ranked search results. */
data class LibraryGroup(val section: LibrarySection?, val exercises: List<Exercise>)

object LibraryModel {
    private val yogaStanding = setOf(
        "stand", "chair", "warrior_1", "warrior_2", "tree", "triangle", "goddess", "balance_t",
        "forward_fold", "side_bend", "squat", "lunge", "hinge", "quad_stretch", "split_squat",
    )
    private val yogaSeated = setOf(
        "seated", "seated_fold", "lying_stretch", "supine_twist", "bridge", "child", "boat",
        "dead_bug", "leg_raise", "crunch",
    )

    fun sectionOf(e: Exercise): LibrarySection {
        val a = e.glyph.archetype
        return when (e.discipline) {
            Discipline.STRENGTH -> when (a) {
                "squat", "lunge", "split_squat", "chair" -> LibrarySection.SQUAT_LUNGE
                "hinge", "bridge" -> LibrarySection.HINGE
                "push_up", "push_up_knees", "bench_press", "overhead_press" -> LibrarySection.PUSH
                "row_bent", "pull_up" -> LibrarySection.PULL
                "curl", "lateral_raise" -> LibrarySection.ARMS
                else -> LibrarySection.CORE
            }
            Discipline.CARDIO -> if (a == "run") LibrarySection.CARDIO_RUN else LibrarySection.CARDIO_CONDITIONING
            Discipline.YOGA -> when (a) {
                in yogaStanding -> LibrarySection.YOGA_STANDING
                in yogaSeated -> LibrarySection.YOGA_SEATED
                else -> LibrarySection.YOGA_FLOOR
            }
            Discipline.MOBILITY -> when (e.regions.firstOrNull()) {
                BodyRegion.LEGS, BodyRegion.HIPS -> LibrarySection.MOBILITY_LOWER
                BodyRegion.SHOULDERS, BodyRegion.CHEST, BodyRegion.ARMS -> LibrarySection.MOBILITY_UPPER
                else -> LibrarySection.MOBILITY_SPINE
            }
        }
    }

    /** Matching exercises: ranked by the search when there is text, else in file order. */
    fun results(repo: ContentRepository, q: LibraryQuery): List<Exercise> = repo.search(q.text, q.filter)

    /**
     * Results as display groups. With search text, one ranked group with no header; otherwise
     * grouped by [LibrarySection] in section order, file order within each.
     */
    fun groups(repo: ContentRepository, q: LibraryQuery): List<LibraryGroup> {
        val list = results(repo, q)
        if (list.isEmpty()) return emptyList()
        if (q.text.isNotBlank()) return listOf(LibraryGroup(null, list))
        return list.groupBy(::sectionOf).toSortedMap()
            .map { (s, items) -> LibraryGroup(s, items) }
    }
}

/** An exercise in a session, with what the plan asks for. */
data class SessionLine(val item: ProgramItem, val exercise: Exercise)

/** One plan day ready to show: its lines, estimated minutes and disciplines (most used first). */
data class SessionInfo(val program: Program, val dayIndex: Int, val day: ProgramDay, val lines: List<SessionLine>) {
    val minutes: Int get() = SessionMath.estimateMinutes(lines)
    val disciplines: List<Discipline>
        get() = lines.groupingBy { it.exercise.discipline }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<Discipline, Int>> { it.value }.thenBy { it.key.ordinal })
            .map { it.key }
    val first: Exercise? get() = lines.firstOrNull()?.exercise

    companion object {
        fun of(repo: ContentRepository, program: Program, dayIndex: Int): SessionInfo {
            val day = program.days[dayIndex.coerceIn(0, program.days.size - 1)]
            val lines = day.items.mapNotNull { i -> repo.exercise(i.exerciseId)?.let { SessionLine(i, it) } }
            return SessionInfo(program, dayIndex, day, lines)
        }
    }
}

object SessionMath {
    /** Seconds per rep used for estimates. */
    private const val SEC_PER_REP = 3

    /** Setup and walking between exercises. */
    private const val CHANGEOVER_SEC = 45

    /**
     * A rough session length in minutes, rounded to 5 (at least 5): work (mid reps × 3 s or the
     * mid hold, doubled for per-side work), rest between sets, and a changeover per exercise.
     */
    fun estimateMinutes(lines: List<SessionLine>): Int {
        var sec = 0
        for ((item, ex) in lines) {
            val sides = if (item.perSide || ex.sides) 2 else 1
            val work = item.holdSec?.let { (it + (item.holdSecMax ?: it)) / 2 }
                ?: ((item.repRange?.let { (it.min + it.max) / 2 } ?: 10) * SEC_PER_REP)
            sec += item.sets * work * sides + (item.sets - 1).coerceAtLeast(0) * item.restSec + CHANGEOVER_SEC
        }
        val minutes = sec / 60.0
        return maxOf(5, (minutes / 5).roundToInt() * 5)
    }

    private val generic = Regex("^(Day [A-Z0-9]|Circuit [A-Z0-9]|Upper \\d|Lower \\d|Phase .*)$")
    private val prefixed = Regex("^Day [A-Z0-9]: ")

    /**
     * A headline for a plan day. Descriptive day names are used as they are ("Standing foundations",
     * "Day B: hip opening" → "Hip opening"). Generic names ("Day A") become the trained regions
     * ("Legs + core", or "Full body" for four or more), falling back to the plan's name.
     */
    fun headline(info: SessionInfo, region: (BodyRegion) -> String, fullBody: String): String {
        val name = info.day.name.trim()
        if (!generic.matches(name)) {
            val stripped = name.replace(prefixed, "")
            return stripped.replaceFirstChar { it.uppercaseChar() }
        }
        val counts = info.lines.flatMap { it.exercise.regions }.filter { it != BodyRegion.FULL_BODY }
            .groupingBy { it }.eachCount()
        if (counts.isEmpty()) return info.program.name
        if (counts.size >= 4) return fullBody
        val top = counts.entries.sortedWith(compareByDescending<Map.Entry<BodyRegion, Int>> { it.value }.thenBy { it.key.ordinal })
            .take(2).map { region(it.key) }
        return top.joinToString(" + ")
    }

    /**
     * The plan day used for week [week] (1-based) session [slot] (0-based), following the same
     * rotation as [PlanSchedule]: days rotate across sessions, limited to those active that week.
     */
    fun dayForSlot(program: Program, week: Int, slot: Int): Int {
        val eligible = program.days.indices.filter { program.days[it].activeInWeek(week) }
            .ifEmpty { program.days.indices.toList() }
        val before = (week - 1) * program.daysPerWeek + slot
        return eligible[before % eligible.size]
    }
}

/** What Today shows. */
sealed interface TodayState {
    val session: SessionInfo

    /** A plan session today. */
    data class PlanSession(override val session: SessionInfo, val week: Int, val weeks: Int, val number: Int) : TodayState

    /** A rest day in the plan; [session] is the next one, on [nextDate]. */
    data class PlanRest(override val session: SessionInfo, val week: Int, val weeks: Int, val nextDate: LocalDate) : TodayState

    /** The plan starts later; [session] is its first. */
    data class PlanUpcoming(override val session: SessionInfo, val start: LocalDate) : TodayState

    /** No plan (or it finished): a starter session from a plan that fits what they practise. */
    data class Suggested(override val session: SessionInfo, val finishedPlan: Program?) : TodayState
}

/** A column of the week strip. [planned] is the discipline of a planned session that day. */
data class WeekDay(val date: LocalDate, val planned: Discipline?, val isToday: Boolean, val isPast: Boolean)

object TodayModel {
    /** Starter plans per discipline, for people with no plan. */
    private val starters = mapOf(
        Discipline.STRENGTH to "beginner_bodyweight_3day",
        Discipline.YOGA to "beginner_yoga_4wk",
        Discipline.MOBILITY to "desk_mobility",
        Discipline.CARDIO to "couch_to_active",
    )

    fun schedule(repo: ContentRepository, plan: ActivePlan?): PlanSchedule? {
        val p = plan ?: return null
        val program = repo.program(p.programId) ?: return null
        return PlanSchedule(program, p.start, TrainingDays(p.daysMask))
    }

    fun suggestedProgram(repo: ContentRepository, settings: AppSettings): Program {
        val first = DisciplineOrder.firstOrNull { it in settings.disciplines } ?: Discipline.STRENGTH
        return repo.program(starters.getValue(first)) ?: repo.programs.first()
    }

    fun state(repo: ContentRepository, settings: AppSettings, today: LocalDate): TodayState {
        val schedule = schedule(repo, settings.activePlan)
        if (schedule != null) {
            val program = schedule.program
            when (val d = schedule.dayOn(today)) {
                is PlanDay.Session -> return TodayState.PlanSession(SessionInfo.of(repo, program, d.dayIndex), d.week, d.weeks, d.session)
                is PlanDay.Rest -> {
                    val next = schedule.nextSession(today.plusDays(1))
                    if (next != null) {
                        val date = (1L..14L).map { today.plusDays(it) }.firstOrNull { schedule.dayOn(it) is PlanDay.Session } ?: today.plusDays(1)
                        return TodayState.PlanRest(SessionInfo.of(repo, program, next.dayIndex), d.week, d.weeks, date)
                    }
                }
                PlanDay.NotStarted -> {
                    val first = schedule.nextSession(schedule.start)
                    if (first != null) return TodayState.PlanUpcoming(SessionInfo.of(repo, program, first.dayIndex), schedule.start)
                }
                PlanDay.Finished -> {
                    val p = suggestedProgram(repo, settings)
                    return TodayState.Suggested(SessionInfo.of(repo, p, 0), program)
                }
            }
        }
        val p = suggestedProgram(repo, settings)
        return TodayState.Suggested(SessionInfo.of(repo, p, 0), null)
    }

    /** Monday-to-Sunday strip for the week holding [today]. */
    fun week(repo: ContentRepository, settings: AppSettings, today: LocalDate): List<WeekDay> {
        val monday = today.with(DayOfWeek.MONDAY)
        val schedule = schedule(repo, settings.activePlan)
        return (0L..6L).map { i ->
            val date = monday.plusDays(i)
            val planned = (schedule?.dayOn(date) as? PlanDay.Session)?.let { s ->
                SessionInfo.of(repo, schedule.program, s.dayIndex).disciplines.firstOrNull()
            }
            WeekDay(date, planned, date == today, date.isBefore(today))
        }
    }
}
