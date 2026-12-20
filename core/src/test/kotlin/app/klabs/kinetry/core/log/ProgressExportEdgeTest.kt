package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.testing.TestContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Tester's M2 cases for progress across week, month, year and zone boundaries, and for export/import. */
class ProgressExportEdgeTest {
    private val repo = TestContent.repo
    private val disciplineOf = { id: String -> repo.exercise(id)?.discipline }
    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val la = ZoneId.of("America/Los_Angeles")
    private val utc = ZoneId.of("UTC")

    private fun squat(uid: String, startMs: Long, kg: Double = 60.0, minutes: Int = 40) = LogSession(
        uid = uid, startedAt = startMs, endedAt = startMs + minutes * 60_000L, title = "Lower",
        sets = List(3) { LogSet(exerciseId = "back_squat", order = 0, setIndex = it, weightKg = kg, reps = 5, completedAt = startMs + (it + 1) * 60_000L) },
    )

    private fun ms(dt: LocalDateTime, zone: ZoneId) = dt.atZone(zone).toInstant().toEpochMilli()

    // ---- zones ----

    @Test fun lateSundayInLosAngelesStaysInItsOwnWeek() {
        // Sunday 13 Dec 2026, 23:30 in Los Angeles = Monday 07:30 UTC = Monday 13:00 in Kolkata.
        val start = ms(LocalDateTime.of(2026, 12, 13, 23, 30), la)
        val h = listOf(squat("sun-late", start))
        val today = LocalDate.of(2026, 12, 16)
        val inLa = ProgressModel.build(h, ProgressRange.W4, null, today, la, disciplineOf)
        val inIndia = ProgressModel.build(h, ProgressRange.W4, null, today, kolkata, disciplineOf)
        assertEquals(setOf(LocalDate.of(2026, 12, 13)), inLa.days.keys)
        assertEquals(setOf(LocalDate.of(2026, 12, 14)), inIndia.days.keys)
        // Volume lands in the week each zone's calendar says.
        assertEquals(900.0, inLa.volume.first { it.first == LocalDate.of(2026, 12, 7) }.second, 1e-9)
        assertEquals(0.0, inLa.volume.first { it.first == LocalDate.of(2026, 12, 14) }.second, 1e-9)
        assertEquals(900.0, inIndia.volume.first { it.first == LocalDate.of(2026, 12, 14) }.second, 1e-9)
        assertEquals(40, inLa.minutes.first { it.weekStart == LocalDate.of(2026, 12, 7) }.minutes[Discipline.STRENGTH])
    }

    @Test fun earlyMondayInKolkataIsMondayNotSunday() {
        // Monday 00:15 IST is still Sunday in UTC.
        val start = ms(LocalDateTime.of(2026, 12, 14, 0, 15), kolkata)
        val s = squat("mon-early", start)
        assertEquals(LocalDate.of(2026, 12, 14), s.date(kolkata))
        assertEquals(LocalDate.of(2026, 12, 13), s.date(utc))
        val p = ProgressModel.build(listOf(s), ProgressRange.W4, null, LocalDate.of(2026, 12, 14), kolkata, disciplineOf)
        assertEquals(1, p.sessions.size)
        assertEquals(LocalDate.of(2026, 12, 14), p.weeks.last())
        assertEquals(900.0, p.volume.last().second, 1e-9)
    }

    @Test fun sessionLaterTodayInAnotherZoneIsNotDroppedAsFuture() {
        // 20:00 on 16 Dec in Los Angeles is 17 Dec in UTC; with today = 16 Dec in LA it counts.
        val start = ms(LocalDateTime.of(2026, 12, 16, 20, 0), la)
        val p = ProgressModel.build(listOf(squat("eve", start)), ProgressRange.W4, null, LocalDate.of(2026, 12, 16), la, disciplineOf)
        assertEquals(1, p.sessions.size)
    }

    @Test fun recordsAreDatedByTheLocalDay() {
        val a = squat("a", ms(LocalDateTime.of(2026, 12, 10, 18, 0), la), kg = 60.0)
        val b = squat("b", ms(LocalDateTime.of(2026, 12, 13, 22, 0), la), kg = 65.0)
        val prs = Records.all(listOf(a, b), la)
        assertTrue(prs.isNotEmpty())
        assertTrue(prs.all { it.date == LocalDate.of(2026, 12, 13) })
        assertTrue(Records.all(listOf(a, b), kolkata).all { it.date == LocalDate.of(2026, 12, 14) })
    }

    // ---- week, month and year boundaries ----

    @Test fun yearRangeCrossesNewYearOnMondayWeeks() {
        val today = LocalDate.of(2027, 1, 6) // Wednesday
        val z = kolkata
        val h = listOf(
            squat("dec31", ms(LocalDateTime.of(2026, 12, 31, 7, 0), z), 70.0),
            squat("jan3", ms(LocalDateTime.of(2027, 1, 3, 7, 0), z), 72.5),
            squat("jan4", ms(LocalDateTime.of(2027, 1, 4, 7, 0), z), 75.0),
            squat("old", ms(LocalDateTime.of(2026, 1, 12, 7, 0), z), 50.0), // the first Monday 52 weeks back
            squat("older", ms(LocalDateTime.of(2026, 1, 11, 7, 0), z), 40.0), // a day before the range
        )
        val p = ProgressModel.build(h, ProgressRange.Y1, null, today, z, disciplineOf)
        assertEquals(52, p.weeks.size)
        assertEquals(LocalDate.of(2026, 1, 12), p.from)
        assertEquals(LocalDate.of(2027, 1, 4), p.weeks.last())
        // 31 Dec and 3 Jan are in the same Monday week (28 Dec).
        assertEquals(15 * 70.0 + 15 * 72.5, p.volume.first { it.first == LocalDate.of(2026, 12, 28) }.second, 1e-9)
        assertEquals(15 * 75.0, p.volume.last().second, 1e-9)
        assertEquals(4, p.sessions.size)
        assertFalse(p.sessions.any { it.uid == "older" })
        // But the older session still counts as history for the e1RM bests.
        assertEquals(5, p.e1rmAll.getValue("back_squat").size)
    }

    @Test fun threeMonthRangeCrossesMonthEnds() {
        val today = LocalDate.of(2026, 12, 16)
        val z = utc
        val h = (0 until 20).map { i ->
            val d = today.minusDays(i * 7L)
            squat("w$i", ms(d.atTime(7, 0), z), 50.0 + i)
        }
        val p = ProgressModel.build(h, ProgressRange.M3, null, today, z, disciplineOf)
        assertEquals(13, p.weeks.size)
        assertEquals(13, p.sessions.size)
        assertTrue(p.volume.all { it.second > 0 })
        assertEquals(p.weeks, p.volume.map { it.first })
        assertTrue(p.weeks.all { it.dayOfWeek == java.time.DayOfWeek.MONDAY })
    }

    @Test fun dstChangeWeekStillHasSevenDays() {
        // US clocks went back on 1 Nov 2026; a Sunday-night and a Monday-morning session in LA.
        val sun = squat("sun", ms(LocalDateTime.of(2026, 11, 1, 23, 0), la))
        val mon = squat("mon", ms(LocalDateTime.of(2026, 11, 2, 6, 0), la))
        val p = ProgressModel.build(listOf(sun, mon), ProgressRange.W4, null, LocalDate.of(2026, 11, 4), la, disciplineOf)
        assertEquals(900.0, p.volume.first { it.first == LocalDate.of(2026, 10, 26) }.second, 1e-9)
        assertEquals(900.0, p.volume.first { it.first == LocalDate.of(2026, 11, 2) }.second, 1e-9)
    }

    /**
     * A draft resumed hours later ends hours after it started, and its wall time is shared out as
     * training minutes: a 3-set workout paused over a working day shows as 12 hours of strength.
     */
    @Ignore("BUG: minutes per discipline use the whole wall time, so a workout resumed hours later counts as hours of training")
    @Test fun aResumedWorkoutDoesNotCountTheGapAsTraining() {
        val start = ms(LocalDateTime.of(2026, 12, 16, 8, 0), utc)
        val s = squat("gap", start).copy(endedAt = start + 12 * 3_600_000L)
        val m = ProgressModel.minutesOf(s, disciplineOf).getValue(Discipline.STRENGTH)
        assertTrue("counted $m min for 3 sets", m <= 60)
    }

    // ---- export, import ----

    private val today = LocalDate.of(2026, 12, 16)

    @Test fun unicodeAndHindiSurviveJsonAndCsv() {
        val s = squat("हिंदी-1", ms(today.atTime(7, 0), utc)).copy(title = "सुबह का वर्कआउट 💪", notes = "घुटने ठीक\nline two, \"quoted\"")
        val plan = CustomPlanData(name = "योग · सुबह", days = listOf(ProgramDay("दिन A", items = listOf(ProgramItem("tree_pose", 1, holdSec = 30, restSec = 0)))))
        val file = ExportFile(exportedAt = 1, sessions = listOf(s), customPlans = listOf(plan))
        val back = Importer.parse(Exporter.toJson(file)) as ImportResult.Ok
        assertEquals(file, back.file)
        val csv = Exporter.toCsv(listOf(s)) { "पीठ स्क्वाट" }
        assertTrue(csv.contains("सुबह का वर्कआउट 💪"))
        assertTrue(csv.contains("पीठ स्क्वाट"))
    }

    @Test fun csvEscapesCommasQuotesNewlinesAndFormulas() {
        assertEquals("\"a,b\"", Exporter.csvCell("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", Exporter.csvCell("say \"hi\""))
        assertEquals("\"line1\nline2\"", Exporter.csvCell("line1\nline2"))
        assertEquals("\"cr\rhere\"", Exporter.csvCell("cr\rhere"))
        for (f in listOf("=1+2", "+1+2", "-1+2", "@SUM(A1)", "=HYPERLINK(\"http://x\",\"y\")")) {
            assertTrue(f, Exporter.csvCell(f).trimStart('"').startsWith("'"))
        }
        // Plain negative numbers stay numbers.
        assertEquals("-3.5", Exporter.csvCell("-3.5"))
        assertEquals("", Exporter.csvCell(""))
        // A formula with a comma is both defused and quoted.
        assertEquals("\"'=SUM(A1,B1)\"", Exporter.csvCell("=SUM(A1,B1)"))
    }

    @Ignore("BUG: CSV cells that start with a tab or carriage return before a formula are not defused (OWASP CSV injection list)")
    @Test fun csvDefusesTabAndCarriageReturnLeadingCells() {
        assertTrue(Exporter.csvCell("\t=1+2").trimStart('"').startsWith("'"))
        assertTrue(Exporter.csvCell("\r=1+2").trimStart('"').startsWith("'"))
    }

    @Test fun csvParsesBackToTheSameCellsWithNastyTitles() {
        val title = "Legs, \"heavy\"\n=cmd|' /C calc'!A0"
        val s = squat("u1", ms(today.atTime(7, 0), utc)).copy(title = title)
        val csv = Exporter.toCsv(listOf(s)) { "Back squat, barbell" }
        val rows = parseCsv(csv)
        assertEquals(4, rows.size)
        assertTrue(rows.all { it.size == 18 })
        assertEquals("Legs, \"heavy\"\n=cmd|' /C calc'!A0", rows[1][1])
        assertEquals("Back squat, barbell", rows[1][8])
        assertEquals(listOf("1", "2", "3"), rows.drop(1).map { it[10] })
    }

    /** A minimal RFC 4180 reader for the test. */
    private fun parseCsv(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var i = 0
        var quoted = false
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c == '"' && i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ }
                else if (c == '"') quoted = false
                else cell.append(c)
            } else when (c) {
                '"' -> quoted = true
                ',' -> { row.add(cell.toString()); cell.clear() }
                '\n' -> { row.add(cell.toString()); cell.clear(); rows.add(row); row = ArrayList() }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows
    }

    @Test fun malformedFilesAreRefusedNotThrown() {
        val good = Exporter.toJson(ExportFile(exportedAt = 1, sessions = listOf(squat("a", ms(today.atTime(7, 0), utc)))))
        fun err(t: String) = (Importer.parse(t) as ImportResult.Failed).error
        assertEquals(ImportError.NOT_JSON, err(good.take(good.length / 2)))
        assertEquals(ImportError.NOT_JSON, err(""))
        assertEquals(ImportError.NOT_KINETRY, err("[]"))
        assertEquals(ImportError.NOT_KINETRY, err("{\"app\":\"kinetry\"}"))
        assertEquals(ImportError.NOT_KINETRY, err("{\"app\":\"kinetry\",\"schema\":\"one\"}"))
        assertEquals(ImportError.NEWER_SCHEMA, err(good.replace("\"schema\": 1", "\"schema\": 2")))
        assertEquals(ImportError.BAD_VALUES, err(good.replace("\"reps\": 5", "\"reps\": \"five\"")))
        assertEquals(ImportError.BAD_VALUES, err(good.replace("\"manual\"", "\"voice\"")))
        assertEquals(ImportError.BAD_VALUES, err(good.replace("\"reps\": 5", "\"reps\": 5000")))
        assertEquals(ImportError.BAD_VALUES, err(good.replace("\"weightKg\": 60.0", "\"weightKg\": 1.0E308")))
        // Very deep nesting doesn't blow the stack.
        val deep = "[".repeat(100_000) + "]".repeat(100_000)
        assertTrue(Importer.parse(deep) is ImportResult.Failed)
    }

    @Test fun olderSchemaWithMissingOptionalFieldsImports() {
        val text = """{"app":"kinetry","schema":0,"exportedAt":5,"sessions":[{"uid":"x","startedAt":1000,"title":"Old","sets":[{"exerciseId":"back_squat","order":0,"setIndex":0,"weightKg":60,"reps":5,"completedAt":1000}]}]}"""
        val ok = Importer.parse(text) as ImportResult.Ok
        assertEquals(1, ok.sets)
        assertEquals(SetSource.MANUAL, ok.file.sessions.single().sets.single().source)
        assertTrue(ok.file.customPlans.isEmpty())
    }

    @Ignore("BUG: an export saved with a UTF-8 byte-order mark (e.g. after editing in Notepad) is refused as not JSON")
    @Test fun byteOrderMarkIsAccepted() {
        val good = Exporter.toJson(ExportFile(exportedAt = 1, sessions = listOf(squat("a", ms(today.atTime(7, 0), utc)))))
        assertTrue(Importer.parse("\uFEFF" + good) is ImportResult.Ok)
    }

    @Ignore("BUG: import accepts a custom plan with no days (or an empty day), which the plan builder calls invalid")
    @Test fun importRefusesPlansTheBuilderWouldRefuse() {
        val empty = CustomPlanData(name = "Empty", days = emptyList())
        val emptyDay = CustomPlanData(name = "Hollow", days = listOf(ProgramDay("Day A", items = emptyList())))
        assertTrue(Importer.parse(Exporter.toJson(ExportFile(exportedAt = 1, sessions = emptyList(), customPlans = listOf(empty)))) is ImportResult.Failed)
        assertTrue(Importer.parse(Exporter.toJson(ExportFile(exportedAt = 1, sessions = emptyList(), customPlans = listOf(emptyDay)))) is ImportResult.Failed)
    }

    @Test fun bigExportParsesQuickly() {
        val base = ms(LocalDate.of(2020, 1, 1).atTime(7, 0), utc)
        val sessions = (0 until 2000).map { i ->
            LogSession(
                uid = "s$i", startedAt = base + i * 86_400_000L, endedAt = base + i * 86_400_000L + 3_600_000L, title = "Day $i",
                sets = List(20) { j -> LogSet(exerciseId = "back_squat", order = j / 5, setIndex = j % 5, weightKg = 60.0 + j, reps = 5, completedAt = base + i * 86_400_000L + j) },
            )
        }
        val text = Exporter.toJson(ExportFile(exportedAt = 1, sessions = sessions))
        val t = System.nanoTime()
        val ok = Importer.parse(text) as ImportResult.Ok
        val secs = (System.nanoTime() - t) / 1e9
        assertEquals(40_000, ok.sets)
        assertTrue("parse took $secs s for ${text.length / 1024} KB", secs < 15)
        assertTrue("export is ${text.length / 1024 / 1024} MB, over the 20 MB import cap", text.length < 20 * 1024 * 1024)
    }

    @Test fun mergeSkipsDuplicateUidsAndKeepsNewOnes() {
        val a = squat("a", ms(today.atTime(7, 0), utc))
        val b = squat("b", ms(today.minusDays(2).atTime(7, 0), utc))
        val file = ExportFile(exportedAt = 1, sessions = listOf(a, b), customPlans = listOf(CustomPlanData(name = "P", days = emptyList())))
        val m = Importer.merge(file, existingUids = setOf("a", "zzz"), existingPlanNames = setOf("P"))
        assertEquals(listOf("b"), m.sessions.map { it.uid })
        assertEquals(1, m.skipped)
        assertTrue(m.customPlans.isEmpty())
    }
}
