package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.training.PrDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Fixes from the M2 code review and tester report: double taps, clocks, records, minutes, export and import. */
class M2FixesTest {
    private val t0 = 1_766_000_000_000L
    private fun sec(n: Int) = t0 + n * 1000L
    private val src = PlayerSource("Fix")
    private val utc = ZoneOffset.UTC
    private val repo = TestContent.repo
    private val disciplineOf = { id: String -> repo.exercise(id)?.discipline }

    private fun strength(key: Int, sets: Int = 3, rest: Int = 0) = PlayerEntry(
        key, "back_squat", WorkKind.STRENGTH, sets, repsMin = 5, repsMax = 5, restSec = rest, weighted = true, startWeightKg = 60.0, startReps = 5,
    )

    // ---- double taps ----

    @Test fun logSetWithADebounceDropsASecondTapAfterARestZeroSet() {
        var s = Player.start(src, listOf(strength(1, sets = 3, rest = 0)), t0)
        s = Player.logSet(s, sec(1), Player.LOG_DEBOUNCE_MS)
        val again = Player.logSet(s, sec(1) + 150, Player.LOG_DEBOUNCE_MS)
        assertEquals(1, again.sets.size)
        // A real second set, a moment later, logs.
        assertEquals(2, Player.logSet(s, sec(5), Player.LOG_DEBOUNCE_MS).sets.size)
        // Without a debounce (tests, imports) every call logs.
        assertEquals(2, Player.logSet(s, sec(1), 0).sets.size)
    }

    // ---- clocks ----

    @Test fun aClockSetBackCannotStretchARest() {
        var s = Player.start(src, listOf(strength(1, rest = 90)), t0)
        s = Player.logSet(s, sec(10))
        // The phone's clock goes back an hour mid-rest.
        val back = sec(40) - 3_600_000L
        assertEquals(90_000L, Player.restRemaining(s, back))
        // The next tick restarts the rest from now, keeping its length, so it still ends.
        s = Player.tick(s, back)
        val r = s.phase as Phase.Resting
        assertEquals(90_000L, r.endsAt - r.startedAt)
        s = Player.tick(s, back + 90_000)
        assertEquals(Phase.Ready, s.phase)
    }

    @Test fun aClockSetBackDuringAHoldDoesNotCountNegativeTime() {
        val hold = PlayerEntry(1, "plank", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        var s = Player.startTimer(Player.start(src, listOf(hold), t0), t0)
        s = Player.tick(s, t0 - 600_000)
        assertEquals(0L, Player.timerElapsed(s, t0 - 600_000))
        s = Player.tick(s, t0 - 600_000 + 30_000)
        assertEquals(30, s.sets.single().holdSec)
    }

    // ---- records ----

    @Test fun recordsInOnePassMatchTheSessionBySessionCheck() {
        val sessions = (0 until 60).map { i ->
            LogSession(
                uid = "s$i", startedAt = sec(i * 86_400), endedAt = sec(i * 86_400 + 3600), title = "S",
                sets = List(4) { j ->
                    LogSet(exerciseId = if (j % 2 == 0) "back_squat" else "plank", order = j % 2, setIndex = j / 2,
                        weightKg = if (j % 2 == 0) 40.0 + (i * 7 % 23) else null, reps = if (j % 2 == 0) 3 + (i * 5 % 7) else null,
                        holdSec = if (j % 2 == 1) 20 + (i * 3 % 17) else null, completedAt = sec(i * 86_400 + j))
                },
            )
        }
        val slow = ArrayList<app.klabs.kinetry.core.training.PersonalRecord>()
        val before = ArrayList<app.klabs.kinetry.core.training.SetRecord>()
        for (s in sessions) {
            val r = s.records(utc)
            slow += Records.display(PrDetector.detect(before, r))
            before += r
        }
        assertEquals(slow.asReversed(), Records.all(sessions.shuffled(java.util.Random(4)), utc))
    }

    @Test fun recordsOverYearsOfDailyTrainingStayFast() {
        val sessions = (0 until 900).map { i ->
            LogSession(
                uid = "s$i", startedAt = sec(i * 86_400), endedAt = sec(i * 86_400 + 3600), title = "S",
                sets = List(20) { j -> LogSet(exerciseId = "lift${j % 5}", order = j % 5, setIndex = j / 5, weightKg = 40.0 + (i % 50) + j, reps = 5 + i % 4, completedAt = sec(i * 86_400 + j)) },
            )
        }
        Records.all(sessions, utc)
        val t = System.nanoTime()
        Records.all(sessions, utc)
        val ms = (System.nanoTime() - t) / 1e6
        assertTrue("records over 18,000 sets took $ms ms", ms < 150)
    }

    // ---- minutes ----

    @Test fun aWorkoutLeftOpenCountsTheGapAsALongRest() {
        val start = sec(0)
        val sets = listOf(sec(60), sec(120), sec(5 * 3600), sec(5 * 3600 + 60)).mapIndexed { i, t ->
            LogSet(exerciseId = "back_squat", order = 0, setIndex = i, weightKg = 60.0, reps = 5, completedAt = t)
        }
        val s = LogSession(uid = "gap", startedAt = start, endedAt = sec(5 * 3600 + 120), title = "Gap", sets = sets)
        // 2 min, one gap of nearly 5 h counted as 10 min, then 2 min.
        assertEquals(14 * 60, s.durationSec)
        assertEquals(5 * 3600 + 120, s.wallSec)
        assertEquals(14, ProgressModel.minutesOf(s, disciplineOf).getValue(Discipline.STRENGTH))
    }

    // ---- sparkline ----

    @Test fun sparklineKeepsOneUnit() {
        fun session(i: Int, kg: Double?, reps: Int) = LogSession(
            uid = "x$i", startedAt = sec(i * 86_400), endedAt = sec(i * 86_400 + 60), title = "X",
            sets = listOf(LogSet(exerciseId = "back_squat", order = 0, setIndex = 0, weightKg = kg, reps = reps, completedAt = sec(i * 86_400))),
        )
        val recent = listOf(session(3, 100.0, 1), session(2, null, 20), session(1, 80.0, 1))
        val (metric, points) = ProgressModel.sparkline(recent)
        assertEquals(ProgressModel.Metric.E1RM, metric)
        // The bodyweight session (20 reps) is left out, not drawn as 20 kg.
        assertEquals(listOf(80.0, 100.0), points)
    }

    // ---- CSV ----

    @Test fun csvDefusesSpacedAndTabbedFormulas() {
        for (v in listOf(" =cmd", "  +1+2", "\t=1+2", "\r=1+2", " @x")) {
            assertTrue(v, Exporter.csvCell(v).trimStart('"').startsWith("'"))
        }
        assertEquals(" 5", Exporter.csvCell(" 5"))
        // A tab inside a cell is quoted.
        assertEquals("\"a\tb\"", Exporter.csvCell("a\tb"))
    }

    // ---- import ----

    private val day = ProgramDay("", items = listOf(ProgramItem("back_squat", 3, reps = "5", restSec = 90)))
    private fun session(uid: String, at: Long, planId: String? = null, notes: String? = null) = LogSession(
        uid = uid, startedAt = at, endedAt = at + 60_000, title = "T", planId = planId, notes = notes,
        sets = listOf(LogSet(exerciseId = "back_squat", order = 0, setIndex = 0, weightKg = 60.0, reps = 5, completedAt = at + 1000)),
    )
    private fun parse(f: ExportFile, now: Long = sec(0)) = Importer.parse(Exporter.toJson(f), now)

    @Test fun importRefusesStartsInTheFutureAndLongNotes() {
        assertTrue(parse(ExportFile(exportedAt = 1, sessions = listOf(session("a", sec(0) + 2 * 86_400_000L)))) is ImportResult.Failed)
        assertTrue(parse(ExportFile(exportedAt = 1, sessions = listOf(session("a", sec(0) + 3_600_000L)))) is ImportResult.Ok)
        assertTrue(parse(ExportFile(exportedAt = 1, sessions = listOf(session("a", sec(0), notes = "n".repeat(LogSession.MAX_NOTES + 1))))) is ImportResult.Failed)
    }

    @Test fun importRefusesBadPlanItemsAndRepeatedPlanIds() {
        val badReps = CustomPlanData(id = 1, name = "Bad", days = listOf(ProgramDay("", items = listOf(ProgramItem("back_squat", 3, reps = "x", restSec = 90)))))
        assertTrue(parse(ExportFile(exportedAt = 1, sessions = emptyList(), customPlans = listOf(badReps))) is ImportResult.Failed)
        val twice = listOf(CustomPlanData(id = 4, name = "A", days = listOf(day)), CustomPlanData(id = 4, name = "B", days = listOf(day)))
        assertTrue(parse(ExportFile(exportedAt = 1, sessions = emptyList(), customPlans = twice)) is ImportResult.Failed)
    }

    @Test fun mergeKeepsTheFirstOfRepeatedPlanNamesAndMapsLinks() {
        val plans = listOf(
            CustomPlanData(id = 3, name = "Mine", days = listOf(day)),
            CustomPlanData(id = 5, name = "Mine", days = listOf(day)),
            CustomPlanData(id = 7, name = "Here", days = listOf(day)),
        )
        val m = Importer.merge(ExportFile(exportedAt = 1, sessions = emptyList(), customPlans = plans), emptySet(), mapOf("Here" to 42L))
        assertEquals(listOf(3L), m.customPlans.map { it.id })
        assertEquals(mapOf(5L to 3L), m.duplicateOf)
        assertEquals(mapOf(7L to 42L), m.samePlan)
    }

    @Test fun cameraResultsRoundTripAndMustPointAtASet() {
        val s = session("a", sec(0))
        val ok = ExportFile(exportedAt = 1, sessions = listOf(s), cameraResults = listOf(CameraResultData("a", 0, 0, "back_squat", 5, 1, "Go lower", "[1,2]")))
        assertEquals(ok, (parse(ok) as ImportResult.Ok).file)
        val stray = ok.copy(cameraResults = listOf(CameraResultData("a", 0, 3, "back_squat", 5, 1)))
        assertTrue(parse(stray) is ImportResult.Failed)
        val tooMany = ok.copy(cameraResults = listOf(CameraResultData("a", 0, 0, "back_squat", 2, 3)))
        assertTrue(parse(tooMany) is ImportResult.Failed)
    }

    @Test fun customPlanDaysAreLabelledByPosition() {
        val p = CustomPlanData(id = 2, name = "P", days = listOf(day, day))
        assertEquals(listOf("Day A", "Day B"), p.toProgram({ Discipline.STRENGTH }).days.map { it.name })
        assertEquals(listOf("दिन A", "दिन B"), p.toProgram({ Discipline.STRENGTH }) { "दिन " + CustomPlans.dayLetter(it) }.days.map { it.name })
    }
}
