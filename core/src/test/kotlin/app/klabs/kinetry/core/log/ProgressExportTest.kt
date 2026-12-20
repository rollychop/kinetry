package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.training.PrType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class ProgressExportTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val today: LocalDate = LocalDate.of(2026, 12, 16) // a Wednesday
    private val repo = TestContent.repo
    private val disciplineOf = { id: String -> repo.exercise(id)?.discipline }

    private fun at(d: LocalDate, hour: Int = 7) = d.atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun squatSession(d: LocalDate, kg: Double, reps: Int = 5, uid: String = "s$d") = LogSession(
        uid = uid, startedAt = at(d), endedAt = at(d) + 45 * 60_000L, title = "Lower",
        sets = List(3) { LogSet(exerciseId = "back_squat", order = 0, setIndex = it, weightKg = kg, reps = reps, completedAt = at(d)) },
    )

    private fun yogaSession(d: LocalDate) = LogSession(
        uid = "y$d", startedAt = at(d, 18), endedAt = at(d, 18) + 20 * 60_000L, title = "Flow",
        sets = listOf(
            LogSet(exerciseId = "tree_pose", order = 0, setIndex = 0, holdSec = 30, completedAt = at(d, 18)),
            LogSet(exerciseId = "warrior_2", order = 1, setIndex = 0, holdSec = 30, completedAt = at(d, 18)),
        ),
    )

    private val history: List<LogSession> = buildList {
        // Six weeks of squats, 2.5 kg a week, and yoga on Saturdays.
        for (w in 0..5) {
            val monday = today.minusWeeks(5L - w).with(java.time.DayOfWeek.MONDAY)
            add(squatSession(monday, 60.0 + w * 2.5))
            add(yogaSession(monday.plusDays(5).takeIf { !it.isAfter(today) } ?: monday.plusDays(1)))
        }
    }

    @Test fun aggregatesARange() {
        val p = ProgressModel.build(history, ProgressRange.W4, null, today, zone, disciplineOf)
        assertEquals(4, p.weeks.size)
        assertEquals(today.with(java.time.DayOfWeek.MONDAY).minusWeeks(3), p.from)
        assertEquals(listOf("back_squat"), p.lifts)
        assertEquals(4, p.e1rm.getValue("back_squat").size)
        assertEquals(6, p.e1rmAll.getValue("back_squat").size)
        // Volume: 3 × 5 × weight per week.
        assertEquals(3 * 5 * 67.5, p.volume[1].second, 1e-9)
        assertEquals(3 * 5 * 72.5, p.volume.last().second, 1e-9)
        assertTrue(p.minutes.last().minutes.getValue(Discipline.STRENGTH) in 40..50)
        assertEquals(8, p.sessions.size)
        assertTrue(p.sessions.first().startedAt >= p.sessions.last().startedAt)
        // Each week's squat beat the last: a heavier e1RM every time after the first.
        assertTrue(p.prs.isNotEmpty())
        assertTrue(p.prs.all { it.exerciseId == "back_squat" && it.type == PrType.BEST_E1RM })
        assertTrue(p.days.values.any { Discipline.YOGA in it })
    }

    @Test fun filtersByDiscipline() {
        val p = ProgressModel.build(history, ProgressRange.M3, Discipline.YOGA, today, zone, disciplineOf)
        assertTrue(p.lifts.isEmpty())
        assertTrue(p.volume.all { it.second == 0.0 })
        assertTrue(p.sessions.all { s -> s.sets.all { it.exerciseId != "back_squat" } })
        assertTrue(p.minutes.all { Discipline.STRENGTH !in it.minutes })
        assertEquals(13, p.weeks.size)
    }

    @Test fun emptyHistoryIsEmpty() {
        val p = ProgressModel.build(emptyList(), ProgressRange.Y1, null, today, zone, disciplineOf)
        assertTrue(p.isEmpty)
        assertEquals(52, p.volume.size)
    }

    @Test fun summaryFindsRecords() {
        val next = squatSession(today, 75.0, uid = "new")
        val sum = Summaries.of(next, history, zone)
        assertEquals(3, sum.sets)
        assertEquals(1, sum.exercises)
        assertEquals(3 * 5 * 75.0, sum.volumeKg, 1e-9)
        assertEquals(45 * 60, sum.durationSec)
        assertEquals(1, sum.prs.size)
        assertEquals(PrType.BEST_E1RM, sum.prs[0].type)
    }

    @Test fun exerciseHistoryAndLastSets() {
        val h = ProgressModel.exerciseHistory(history, "back_squat")
        assertEquals(6, h.size)
        assertTrue(h.all { s -> s.sets.all { it.exerciseId == "back_squat" } })
        assertEquals(72.5, ProgressModel.lastSets(history, "back_squat").first().weightKg!!, 0.0)
        assertEquals(30.0, ProgressModel.bestOf(h.first().sets.map { it.copy(weightKg = null, reps = null, holdSec = 30) })!!, 0.0)
    }

    @Test fun exportImportRoundTrip() {
        val plan = CustomPlanData(3, "My mornings", 6, listOf(ProgramDay("Day A", items = listOf(ProgramItem("squat", 3, reps = "10", restSec = 60)))), 5)
        val file = ExportFile(exportedAt = 99, sessions = history, customPlans = listOf(plan), activePlan = ActivePlanData("beginner_yoga_4wk", 20_000, 0b101))
        val text = Exporter.toJson(file)
        val back = Importer.parse(text)
        assertTrue(back is ImportResult.Ok)
        back as ImportResult.Ok
        assertEquals(file, back.file)
        assertEquals(history.sumOf { it.sets.size }, back.sets)
        val merge = Importer.merge(back.file, existingUids = history.take(4).map { it.uid }.toSet(), existingPlanNames = setOf("My mornings"))
        assertEquals(history.size - 4, merge.sessions.size)
        assertEquals(4, merge.skipped)
        assertTrue(merge.customPlans.isEmpty())
    }

    @Test fun importRefusesBadFiles() {
        assertEquals(ImportError.NOT_JSON, (Importer.parse("not json") as ImportResult.Failed).error)
        assertEquals(ImportError.NOT_KINETRY, (Importer.parse("{\"app\":\"other\"}") as ImportResult.Failed).error)
        assertEquals(ImportError.NEWER_SCHEMA, (Importer.parse("{\"app\":\"kinetry\",\"schema\":99,\"exportedAt\":1,\"sessions\":[]}") as ImportResult.Failed).error)
        val bad = Exporter.toJson(ExportFile(exportedAt = 1, sessions = listOf(squatSession(today, -5.0))))
        assertEquals(ImportError.BAD_VALUES, (Importer.parse(bad) as ImportResult.Failed).error)
        val dup = Exporter.toJson(ExportFile(exportedAt = 1, sessions = listOf(squatSession(today, 50.0), squatSession(today, 50.0))))
        assertEquals(ImportError.BAD_VALUES, (Importer.parse(dup) as ImportResult.Failed).error)
    }

    @Test fun csvQuotesAndDefusesCells() {
        val s = squatSession(today, 62.5).copy(title = "Legs, \"heavy\"")
        val csv = Exporter.toCsv(listOf(s)) { if (it == "back_squat") "=SUM(A1)" else it }
        val lines = csv.trim().lines()
        assertEquals(4, lines.size)
        assertTrue(lines[1].contains("\"Legs, \"\"heavy\"\"\""))
        assertTrue(lines[1].contains("'=SUM(A1)"))
        assertTrue(lines[1].contains(",62.5,5,"))
        assertFalse(Exporter.csvCell("-3").startsWith("'"))
    }

    @Test fun customPlansBecomePrograms() {
        val day = ProgramDay("Day A", items = listOf(ProgramItem("tree_pose", 1, holdSec = 30, restSec = 0), ProgramItem("squat", 3, reps = "10", restSec = 60)))
        val p = CustomPlanData(7, "Mine", 4, listOf(day, day.copy(name = "Day B")))
        assertTrue(CustomPlans.isValid(p))
        assertFalse(CustomPlans.isValid(p.copy(name = " ")))
        assertFalse(CustomPlans.isValid(p.copy(days = listOf(ProgramDay("Day A", items = emptyList())))))
        val prog = p.toProgram(disciplineOf)
        assertEquals("custom-7", prog.id)
        assertEquals(7L, CustomPlans.idOf(prog.id))
        assertEquals(2, prog.daysPerWeek)
        assertEquals(setOf(Discipline.YOGA, Discipline.STRENGTH), prog.disciplines.toSet())
        assertEquals(listOf("b", "a", "c"), CustomPlans.moved(listOf("a", "b", "c"), 1, 0))
        assertEquals(listOf("a", "b", "c"), CustomPlans.moved(listOf("a", "b", "c"), 0, 5))
    }
}
