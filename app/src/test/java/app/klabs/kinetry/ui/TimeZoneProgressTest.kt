package app.klabs.kinetry.ui

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.log.Exporter
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.log.ProgressModel
import app.klabs.kinetry.core.log.ProgressRange
import app.klabs.kinetry.core.log.Summaries
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** Progress and export with the phone's own time zone set to India and to California. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimeZoneProgressTest {
    private val saved = TimeZone.getDefault()
    private lateinit var db: KinetryDatabase
    private val disciplineOf = { id: String -> TestData.repo.exercise(id)?.discipline }

    @Before fun open() { db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication()) }

    @After fun close() {
        TimeZone.setDefault(saved)
        db.close()
    }

    /** Sunday 13 Dec 2026 at 23:30 in Los Angeles, the same instant everywhere. */
    private val lateSundayLa = LocalDateTime.of(2026, 12, 13, 23, 30).atZone(ZoneId.of("America/Los_Angeles")).toInstant().toEpochMilli()

    private fun session(uid: String, start: Long, kg: Double) = LogSession(
        uid = uid, startedAt = start, endedAt = start + 45 * 60_000L, title = "Lower",
        sets = List(3) { LogSet(exerciseId = "back_squat", order = 0, setIndex = it, weightKg = kg, reps = 5, completedAt = start + (it + 1) * 60_000L) },
    )

    private fun inZone(id: String, block: (ZoneId) -> Unit) {
        TimeZone.setDefault(TimeZone.getTimeZone(id))
        block(ZoneId.systemDefault())
    }

    @Test fun weeksFollowThePhonesZone() {
        val repo = TrainingRepository(db)
        runBlocking {
            repo.save(session("prev", lateSundayLa - 7 * 86_400_000L, 60.0))
            repo.save(session("late", lateSundayLa, 65.0))
        }
        val history = runBlocking { repo.historyNow() }
        inZone("America/Los_Angeles") { z ->
            assertEquals("America/Los_Angeles", z.id)
            val p = ProgressModel.build(history, ProgressRange.W4, null, LocalDate.of(2026, 12, 16), z, disciplineOf)
            assertEquals(15 * 65.0, p.volume.first { it.first == LocalDate.of(2026, 12, 7) }.second, 1e-9)
            assertEquals(0.0, p.volume.last().second, 1e-9)
            assertTrue(p.prs.all { it.date == LocalDate.of(2026, 12, 13) })
            val sum = Summaries.of(history.first { it.uid == "late" }, history, z)
            assertTrue(sum.prs.isNotEmpty())
            assertTrue(p.days.containsKey(LocalDate.of(2026, 12, 13)))
        }
        inZone("Asia/Kolkata") { z ->
            val p = ProgressModel.build(history, ProgressRange.W4, null, LocalDate.of(2026, 12, 16), z, disciplineOf)
            assertEquals(15 * 65.0, p.volume.last().second, 1e-9)
            assertTrue(p.prs.all { it.date == LocalDate.of(2026, 12, 14) })
            assertTrue(p.days.containsKey(LocalDate.of(2026, 12, 14)))
            assertEquals(45, p.minutes.last().minutes[Discipline.STRENGTH])
        }
    }

    @Test fun csvIsTheSameInEveryZone() {
        val sessions = listOf(session("late", lateSundayLa, 65.0))
        var la = ""
        var india = ""
        inZone("America/Los_Angeles") { la = Exporter.toCsv(sessions) { "Back squat" } }
        inZone("Asia/Kolkata") { india = Exporter.toCsv(sessions) { "Back squat" } }
        assertEquals(la, india)
        assertTrue(la.contains("2026-12-14T07:30:00Z"))
    }

    @Test fun startTimesSurviveTheDatabaseInEveryZone() {
        val repo = TrainingRepository(db)
        inZone("Asia/Kolkata") { runBlocking { repo.save(session("a", lateSundayLa, 60.0)) } }
        inZone("America/Los_Angeles") {
            val s = runBlocking { repo.historyNow() }.single()
            assertEquals(lateSundayLa, s.startedAt)
            assertEquals(LocalDate.of(2026, 12, 13), s.date(it))
        }
    }

    @Test fun poundNumbersShowAsTyped() {
        for (lb in listOf(45.0, 95.0, 135.0, 137.5, 142.5, 225.0, 315.0)) {
            val kg = Units.toKg(lb, WeightUnit.LB)
            val shown = weightNumber(kg, WeightUnit.LB)
            assertEquals(lb.toString().removeSuffix(".0"), shown)
            assertEquals(lb.toString().removeSuffix(".0"), weightNumber(Units.toKg(shown.toDouble(), WeightUnit.LB), WeightUnit.LB))
        }
        assertEquals("61.23", weightNumber(Units.toKg(135.0, WeightUnit.LB), WeightUnit.KG))
        assertEquals("62.5", weightNumber(62.5, WeightUnit.KG))
        assertEquals("1.25", weightNumber(1.25, WeightUnit.KG))
        assertEquals("135", estimateNumber(Units.toKg(135.4, WeightUnit.LB), WeightUnit.LB))
        assertEquals("81.5", estimateNumber(81.4, WeightUnit.KG))
    }
}
