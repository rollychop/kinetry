package app.klabs.kinetry.core.training

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.content.RepRange
import app.klabs.kinetry.core.testing.TestContent
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OneRepMaxTest {
    @Test
    fun formulas() {
        assertEquals(100.0 * (1 + 5 / 30.0), OneRepMax.epley(100.0, 5), 1e-9)
        assertEquals(100.0 * 36 / 27, OneRepMax.brzycki(100.0, 10), 1e-9)
    }

    @Test
    fun estimateChoosesFormulaAndCaps() {
        assertEquals(100.0, OneRepMax.estimate(100.0, 1))
        assertEquals(OneRepMax.epley(80.0, 10), OneRepMax.estimate(80.0, 10)!!, 1e-9)
        assertEquals(OneRepMax.brzycki(80.0, 11), OneRepMax.estimate(80.0, 11)!!, 1e-9)
        assertEquals(OneRepMax.brzycki(80.0, 12), OneRepMax.estimate(80.0, 20)!!, 1e-9, "capped at 12 reps")
        assertNull(OneRepMax.estimate(null, 5))
        assertNull(OneRepMax.estimate(80.0, null))
        assertNull(OneRepMax.estimate(80.0, 0))
        assertNull(OneRepMax.estimate(0.0, 5))
        // Estimates never decrease with more reps at the same weight.
        val seq = (1..15).map { OneRepMax.estimate(60.0, it)!! }
        assertEquals(seq, seq.sorted())
    }
}

class UnitsTest {
    @Test
    fun conversion() {
        assertEquals(220.462, Units.kgToLb(100.0), 1e-3)
        assertEquals(45.359237, Units.lbToKg(100.0), 1e-9)
        assertEquals(60.0, Units.toKg(Units.fromKg(60.0, WeightUnit.LB), WeightUnit.LB), 1e-9)
        assertEquals(60.0, Units.fromKg(60.0, WeightUnit.KG))
        assertEquals(2.5, WeightUnit.KG.progressionStep)
        assertEquals(5.0, WeightUnit.LB.progressionStep)
        assertEquals("lb", WeightUnit.LB.symbol)
    }

    @Test
    fun plateRounding() {
        assertEquals(62.5, Plates.round(61.3, 2.5))
        assertEquals(60.0, Plates.round(61.2, 2.5))
        assertEquals(62.5, Plates.round(61.25, 2.5), "halves round up")
        assertEquals(135.0, Plates.round(Units.kgToLb(61.235), 5.0))
        assertEquals(60.0, Plates.roundDown(62.4, 2.5))
        assertEquals(61.3, Plates.round(61.3, 0.0))
    }

    @Test
    fun plateLoading() {
        val l = Plates.load(100.0, 20.0, Plates.KG_PLATES)
        assertEquals(listOf(25.0, 15.0), l.perSide)
        assertEquals(100.0, l.total)
        assertEquals(0.0, l.remainder)
        val odd = Plates.load(101.0, 20.0, Plates.KG_PLATES)
        assertEquals(100.0, odd.total)
        assertEquals(1.0, odd.remainder, 1e-9)
        assertEquals(listOf(45.0), Plates.load(135.0, 45.0, Plates.LB_PLATES).perSide)
        assertTrue(Plates.load(15.0, 20.0, Plates.KG_PLATES).perSide.isEmpty())
    }
}

class PrDetectorTest {
    private val d0 = LocalDate.of(2026, 1, 5)
    private fun set(day: Int, w: Double?, r: Int?, hold: Int? = null, id: String = "squat") =
        SetRecord(id, d0.plusDays(day.toLong()), w, r, hold)

    @Test
    fun firstSessionSetsBaselineOnly() {
        assertTrue(PrDetector.detect(emptyList(), listOf(set(0, 60.0, 5))).isEmpty())
    }

    @Test
    fun detectsEachKindOnce() {
        val history = listOf(set(0, 60.0, 5), set(0, 60.0, 6), set(3, 62.5, 3), set(3, null, null, hold = 30, id = "plank"))
        val session = listOf(set(7, 60.0, 8), set(7, 65.0, 2), set(7, 60.0, 7), set(7, null, null, hold = 45, id = "plank"))
        val prs = PrDetector.detect(history, session)
        val byType = prs.associateBy { it.type to it.exerciseId }
        assertEquals(65.0, byType[PrType.HEAVIEST_WEIGHT to "squat"]!!.value)
        assertEquals(62.5, byType[PrType.HEAVIEST_WEIGHT to "squat"]!!.previous)
        val e1 = byType[PrType.BEST_E1RM to "squat"]!!
        assertEquals(OneRepMax.estimate(60.0, 8)!!, e1.value, 1e-9)
        val reps = prs.single { it.type == PrType.MOST_REPS_AT_WEIGHT }
        assertEquals(8.0, reps.value)
        assertEquals(6.0, reps.previous)
        assertEquals(60.0, reps.weightKg)
        val hold = byType[PrType.LONGEST_HOLD to "plank"]!!
        assertEquals(45.0, hold.value)
        assertEquals(30.0, hold.previous)
        assertEquals(d0.plusDays(7), hold.date)
        assertEquals(4, prs.size, "65 kg is a new weight, so its reps are a baseline")
    }

    @Test
    fun equalingABestIsNotARecord() {
        val history = listOf(set(0, 60.0, 5))
        assertTrue(PrDetector.detect(history, listOf(set(7, 60.0, 5))).isEmpty())
        assertTrue(PrDetector.detect(history, listOf(set(7, 50.0, 5))).isEmpty())
    }
}

class TrainingStatsTest {
    private val mon = LocalDate.of(2026, 12, 14) // a Monday

    @Test
    fun weekStart() {
        assertEquals(mon, TrainingStats.weekStart(mon.plusDays(6)))
        assertEquals(mon, TrainingStats.weekStart(mon))
        assertEquals(mon.minusDays(1), TrainingStats.weekStart(mon.plusDays(3), DayOfWeek.SUNDAY))
    }

    @Test
    fun weeklyVolumeAndSets() {
        val sets = listOf(
            SetRecord("squat", mon, 60.0, 5), SetRecord("squat", mon.plusDays(2), 60.0, 5),
            SetRecord("plank", mon, holdSec = 30), SetRecord("squat", mon.plusDays(7), 65.0, 5),
        )
        assertEquals(mapOf(mon to 600.0, mon.plusDays(7) to 325.0), TrainingStats.weeklyVolume(sets))
        assertEquals(mapOf(mon to 3, mon.plusDays(7) to 1), TrainingStats.weeklySets(sets))
        assertNull(TrainingStats.volumeKg(sets[2]))
    }

    @Test
    fun minutesPerDiscipline() {
        val e = listOf(
            ActivityEntry(mon, Discipline.YOGA, 600), ActivityEntry(mon.plusDays(1), Discipline.YOGA, 330),
            ActivityEntry(mon, Discipline.CARDIO, 30), ActivityEntry(mon.plusDays(8), Discipline.STRENGTH, 1200),
        )
        assertEquals(mapOf(Discipline.YOGA to 15), TrainingStats.minutesByDiscipline(e, mon, mon.plusDays(6)))
    }

    @Test
    fun e1rmByDayKeepsTheBest() {
        val sets = listOf(SetRecord("squat", mon, 60.0, 5), SetRecord("squat", mon, 70.0, 1), SetRecord("bench", mon, 50.0, 5),
            SetRecord("squat", mon.minusDays(7), 55.0, 5))
        val pts = TrainingStats.e1rmByDay(sets, "squat")
        assertEquals(listOf(mon.minusDays(7), mon), pts.map { it.first })
        assertEquals(70.0, pts[1].second)
    }
}

class PlanScheduleTest {
    private val repo = TestContent.repo
    private val mon = LocalDate.of(2027, 1, 4)
    private val mwf = TrainingDays.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)

    @Test
    fun trainingDaysMask() {
        assertEquals(0b10101, mwf.mask)
        assertTrue(DayOfWeek.WEDNESDAY in mwf)
        assertFalse(DayOfWeek.TUESDAY in mwf)
        assertEquals(3, mwf.count)
        assertEquals(listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), mwf.days)
        assertEquals(mwf, TrainingDays.defaultFor(3))
        (1..7).forEach { assertEquals(it, TrainingDays.defaultFor(it).count) }
        assertFailsWith<IllegalArgumentException> { TrainingDays(0) }
        assertFailsWith<IllegalArgumentException> { TrainingDays(0x80) }
    }

    @Test
    fun alternatesDaysAcrossWeeks() {
        val plan = PlanSchedule(repo.program("beginner_bodyweight_3day")!!, mon, mwf)
        val sessions = (0 until 14).map { plan.dayOn(mon.plusDays(it.toLong())) }.filterIsInstance<PlanDay.Session>()
        assertEquals(listOf(0, 1, 0, 1, 0, 1), sessions.map { it.dayIndex })
        assertEquals(listOf(1, 2, 3, 4, 5, 6), sessions.map { it.session })
        assertEquals(listOf(1, 1, 1, 2, 2, 2), sessions.map { it.week })
        assertEquals(8, sessions.first().weeks)
        assertIs<PlanDay.Rest>(plan.dayOn(mon.plusDays(1)))
        assertEquals(PlanDay.NotStarted, plan.dayOn(mon.minusDays(1)))
        assertEquals(mon.plusDays(8 * 7 - 1), plan.end)
        assertEquals(PlanDay.Finished, plan.dayOn(plan.end.plusDays(1)))
        assertEquals(24, plan.totalSessions)
    }

    @Test
    fun startMidWeekAndCountsCorrectlyLater() {
        val wed = mon.plusDays(2)
        val plan = PlanSchedule(repo.program("upper_lower_4day")!!, wed, TrainingDays.defaultFor(4))
        val first = plan.nextSession(wed)!!
        assertEquals(1, first.session)
        assertEquals(0, first.dayIndex)
        // Brute-force check of the session numbering for the whole plan.
        var n = 0
        var d = wed
        while (!d.isAfter(plan.end)) {
            val pd = plan.dayOn(d)
            if (pd is PlanDay.Session) {
                n++
                assertEquals(n, pd.session)
                assertEquals((n - 1) % 4, pd.dayIndex)
            }
            d = d.plusDays(1)
        }
        assertEquals(n, plan.totalSessions)
        assertEquals(1, plan.weekOf(wed.plusDays(6)))
        assertEquals(2, plan.weekOf(wed.plusDays(7)))
    }

    @Test
    fun phasedPlanUsesTheDayForTheWeek() {
        val plan = PlanSchedule(repo.program("couch_to_active")!!, mon, mwf)
        assertEquals(0, (plan.dayOn(mon) as PlanDay.Session).dayIndex)
        assertEquals(0, (plan.dayOn(mon.plusWeeks(2).plusDays(4)) as PlanDay.Session).dayIndex)
        assertEquals(1, (plan.dayOn(mon.plusWeeks(3)) as PlanDay.Session).dayIndex)
        assertEquals(2, (plan.dayOn(mon.plusWeeks(8).plusDays(2)) as PlanDay.Session).dayIndex)
    }

    @Test
    fun nextSession() {
        val plan = PlanSchedule(repo.program("beginner_bodyweight_3day")!!, mon, mwf)
        assertEquals(2, plan.nextSession(mon.plusDays(1))!!.session)
        assertEquals(1, plan.nextSession(mon.minusDays(10))!!.session)
        assertNull(plan.nextSession(plan.end.plusDays(1)))
    }
}

class ProgressionTest {
    private val range = RepRange(8, 12)

    @Test
    fun addsWeightWhenAllSetsHitTheTop() {
        val s = Progression.doubleProgression(range, List(3) { SetResult(60.0, 12) }, 3, WeightUnit.KG)
        assertEquals(ProgressionKind.ADD_WEIGHT, s.kind)
        assertEquals(62.5, s.weightKg)
        assertEquals(range, s.reps)
    }

    @Test
    fun keepsWeightOtherwise() {
        val s = Progression.doubleProgression(range, listOf(SetResult(60.0, 12), SetResult(60.0, 12), SetResult(60.0, 10)), 3, WeightUnit.KG)
        assertEquals(ProgressionKind.SAME, s.kind)
        assertEquals(60.0, s.weightKg)
        // Fewer sets than planned: no change.
        assertEquals(ProgressionKind.SAME, Progression.doubleProgression(range, List(2) { SetResult(60.0, 12) }, 3, WeightUnit.KG).kind)
        assertEquals(ProgressionKind.SAME, Progression.doubleProgression(range, emptyList(), 0, WeightUnit.KG).kind)
    }

    @Test
    fun poundStep() {
        val w = Units.lbToKg(135.0)
        val s = Progression.doubleProgression(range, List(3) { SetResult(w, 12) }, 3, WeightUnit.LB)
        assertEquals(140.0, Units.kgToLb(s.weightKg!!), 1e-9)
    }

    @Test
    fun bodyweightAddsReps() {
        val s = Progression.doubleProgression(RepRange(6, 12), List(3) { SetResult(reps = 12) }, 3, WeightUnit.KG)
        assertEquals(ProgressionKind.ADD_REPS, s.kind)
        assertNull(s.weightKg)
        assertEquals(RepRange(8, 14), s.reps)
    }

    @Test
    fun holds() {
        assertEquals(35, Progression.hold(30, List(2) { SetResult(holdSec = 30) }, 2).holdSec)
        assertEquals(ProgressionKind.SAME, Progression.hold(30, listOf(SetResult(holdSec = 20)), 1).kind)
        val capped = Progression.hold(40, listOf(SetResult(holdSec = 40)), 1, maxSec = 40)
        assertEquals(ProgressionKind.SAME, capped.kind)
        assertEquals(40, capped.holdSec)
    }

    @Test
    fun forPlanItems() {
        val reps = ProgramItem("squat", sets = 2, reps = "8-10", restSec = 60)
        assertEquals(ProgressionKind.ADD_WEIGHT, Progression.forItem(reps, List(2) { SetResult(40.0, 10) }, WeightUnit.KG).kind)
        val hold = ProgramItem("plank", sets = 2, holdSec = 20, holdSecMax = 40, restSec = 45)
        val s = Progression.forItem(hold, listOf(SetResult(holdSec = 25), SetResult(holdSec = 30)), WeightUnit.KG)
        assertEquals(ProgressionKind.ADD_TIME, s.kind)
        assertEquals(30, s.holdSec)
    }
}

class InsightsTest {
    private val today = LocalDate.of(2027, 2, 15)

    @Test
    fun e1rmUp() {
        val pts = listOf(today.minusWeeks(6) to 100.0, today.minusWeeks(3) to 102.0, today to 105.0)
        val i = Insights.e1rmTrend("Squat", pts, today, WeightUnit.KG)
        assertEquals(InsightKind.E1RM_UP, i.kind)
        assertEquals("Squat estimate up 5 kg in 6 weeks", i.text)
        assertEquals(listOf("Squat", "5", "kg", "6"), i.args)
    }

    @Test
    fun e1rmInPounds() {
        val pts = listOf(today.minusWeeks(1) to Units.lbToKg(200.0), today to Units.lbToKg(210.0))
        assertEquals("Bench estimate up 10 lb in 1 week", Insights.e1rmTrend("Bench", pts, today, WeightUnit.LB).text)
    }

    @Test
    fun dropsAreNeverFramedAsFailure() {
        val pts = listOf(today.minusWeeks(10) to 110.0, today.minusWeeks(4) to 104.0, today to 100.0)
        val i = Insights.e1rmTrend("Squat", pts, today, WeightUnit.KG)
        assertEquals(InsightKind.E1RM_BELOW_BEST, i.kind)
        assertEquals("Squat estimate 100 kg. Your best so far is 110 kg.", i.text)
        val banned = listOf("down", "lost", "drop", "fell", "missed", "worse", "only", "failed")
        banned.forEach { assertFalse(i.text.lowercase().contains(it), "contains '$it'") }
    }

    @Test
    fun steadyAndNoData() {
        val steady = Insights.e1rmTrend("Squat", listOf(today.minusWeeks(2) to 100.0, today to 100.2), today, WeightUnit.KG)
        assertEquals(InsightKind.E1RM_STEADY, steady.kind)
        assertEquals("Squat estimate steady at 100 kg", steady.text)
        assertEquals(InsightKind.NO_DATA, Insights.e1rmTrend("Squat", emptyList(), today, WeightUnit.KG).kind)
        assertEquals(InsightKind.NO_DATA, Insights.e1rmTrend("Squat", listOf(today.minusWeeks(20) to 90.0), today, WeightUnit.KG).kind)
    }

    @Test
    fun volume() {
        val up = Insights.volume("Squat", 1080.0, listOf(1000.0, 1000.0, 1000.0, 1000.0), WeightUnit.KG)
        assertEquals("Squat volume up 8% on your 4-week average", up.text)
        val lower = Insights.volume("Squat", 800.0, listOf(1000.0), WeightUnit.KG)
        assertEquals(InsightKind.VOLUME_TOTAL, lower.kind)
        assertEquals("Squat volume this week: 800 kg", lower.text)
        assertEquals(InsightKind.VOLUME_TOTAL, Insights.volume("Squat", 500.0, emptyList(), WeightUnit.KG).kind)
    }

    @Test
    fun minutes() {
        assertEquals("45 minutes of yoga this week, 15 more than last week", Insights.minutes("yoga", 45, 30).text)
        assertEquals("20 minutes of yoga this week", Insights.minutes("yoga", 20, 30).text)
        assertEquals(InsightKind.MINUTES_TOTAL, Insights.minutes("yoga", 20, 0).kind)
    }

    @Test fun sessionInsightTalksAboutTheSessionItself() {
        val first = Insights.session("cardio", 26, emptyList())
        assertEquals(InsightKind.SESSION_COUNT, first.kind)
        assertEquals("Your first cardio session", first.text)
        // A shorter session counts sessions instead of repeating the minutes the card shows.
        assertEquals("3 cardio sessions logged so far", Insights.session("cardio", 20, listOf(30, 40)).text)
        val longer = Insights.session("cardio", 26, listOf(30, 22))
        assertEquals(InsightKind.SESSION_LONGER, longer.kind)
        assertEquals("4 minutes longer than your last cardio session", longer.text)
        assertEquals("Your longest cardio session so far: 31 minutes", Insights.session("cardio", 31, listOf(30, 22)).text)
        // Shorter than last time: no drop is mentioned.
        assertEquals("3 cardio sessions logged so far", Insights.session("cardio", 20, listOf(30, 22)).text)
    }
}
