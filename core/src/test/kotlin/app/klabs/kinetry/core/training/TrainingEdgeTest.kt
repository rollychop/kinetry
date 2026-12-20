package app.klabs.kinetry.core.training

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Program
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.content.RepRange
import app.klabs.kinetry.core.content.Level
import app.klabs.kinetry.core.testing.TestContent
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** e1RM, records, schedules across calendar edges, units and plates, and insight wording. */
class TrainingEdgeTest {
    // --- e1RM ------------------------------------------------------------------------------------

    @Test
    fun e1rmIsMonotonicAndNeverBelowTheLift() {
        for (w in listOf(2.5, 20.0, 61.25, 100.0, 227.5)) {
            var prev = 0.0
            for (r in 1..40) {
                val e = OneRepMax.estimate(w, r)!!
                assertTrue(e >= w && e >= prev - 1e-9 && e.isFinite(), "w=$w r=$r e=$e")
                prev = e
            }
            assertEquals(OneRepMax.estimate(w, 12), OneRepMax.estimate(w, 40), "capped at 12 reps")
        }
        // The Epley → Brzycki hand-over at 10 → 11 reps doesn't step down.
        assertTrue(OneRepMax.estimate(100.0, 11)!! > OneRepMax.estimate(100.0, 10)!!)
        for (bad in listOf<Pair<Double?, Int?>>(null to 5, 100.0 to null, 0.0 to 5, -20.0 to 5, 100.0 to 0, 100.0 to -3)) {
            assertNull(OneRepMax.estimate(bad.first, bad.second), "$bad")
        }
    }

    // --- Personal records --------------------------------------------------------------------------

    private val d0 = LocalDate.of(2026, 12, 1)

    @Test
    fun recordsDoNotDependOnHistoryOrder() {
        val r = Random(9)
        val history = (0 until 60).map { SetRecord(listOf("squat", "bench", "plank").random(r), d0.plusDays(r.nextLong(0, 30)), weightKg = 40.0 + r.nextInt(0, 20) * 2.5, reps = r.nextInt(1, 13), holdSec = r.nextInt(20, 90)) }
        val session = listOf(SetRecord("squat", d0.plusDays(40), 92.5, 5), SetRecord("bench", d0.plusDays(40), 50.0, 13), SetRecord("plank", d0.plusDays(40), holdSec = 120))
        val a = PrDetector.detect(history, session)
        repeat(5) { assertEquals(a.toSet(), PrDetector.detect(history.shuffled(Random(it)), session).toSet()) }
        assertTrue(a.any { it.type == PrType.LONGEST_HOLD && it.value == 120.0 })
    }

    @Test
    fun aClimbingSessionReportsOnlyTheBestPerKind() {
        val history = listOf(SetRecord("squat", d0, 60.0, 5))
        val session = (1..5).map { SetRecord("squat", d0.plusDays(7), 60.0 + it * 2.5, 5) }
        val prs = PrDetector.detect(history, session)
        assertEquals(1, prs.count { it.type == PrType.HEAVIEST_WEIGHT })
        assertEquals(72.5, prs.single { it.type == PrType.HEAVIEST_WEIGHT }.value)
        assertEquals(60.0, prs.single { it.type == PrType.HEAVIEST_WEIGHT }.previous)
        // New weights have no baseline, so no reps-at-weight record.
        assertTrue(prs.none { it.type == PrType.MOST_REPS_AT_WEIGHT })
    }

    @Test
    fun poundWeightsMatchTheSameWeightLoggedEarlier() {
        val lb135 = Units.lbToKg(135.0)
        val history = listOf(SetRecord("bench", d0, Units.lbToKg(135.0), 8))
        val prs = PrDetector.detect(history, listOf(SetRecord("bench", d0.plusDays(3), lb135, 9)))
        assertEquals(listOf(PrType.MOST_REPS_AT_WEIGHT, PrType.BEST_E1RM).toSet(), prs.map { it.type }.toSet())
    }

    @Test
    fun zeroRepSetsAndEmptyInputAreHarmless() {
        assertTrue(PrDetector.detect(emptyList(), emptyList()).isEmpty())
        val history = listOf(SetRecord("squat", d0, 100.0, 5))
        // A failed attempt (0 reps) at a heavier weight is not a heaviest-weight record.
        assertTrue(PrDetector.detect(history, listOf(SetRecord("squat", d0.plusDays(1), 120.0, 0))).none { it.type == PrType.HEAVIEST_WEIGHT })
        // A brand-new exercise sets a baseline only.
        assertTrue(PrDetector.detect(history, listOf(SetRecord("deadlift", d0.plusDays(1), 140.0, 5), SetRecord("deadlift", d0.plusDays(1), 150.0, 5))).isEmpty())
    }

    @Test
    fun bodyweightRepsCanBeARecord() {
        val history = listOf(SetRecord("push_up", d0, reps = 10))
        val prs = PrDetector.detect(history, listOf(SetRecord("push_up", d0.plusDays(2), reps = 15)))
        assertTrue(prs.isNotEmpty(), "15 push-ups after a best of 10 is a record")
    }

    // --- Plan schedule ---------------------------------------------------------------------------

    /** Naive reference: walks every day from the start. */
    private fun naive(p: Program, start: LocalDate, days: TrainingDays): List<Pair<LocalDate, PlanDay>> {
        val out = mutableListOf<Pair<LocalDate, PlanDay>>()
        var n = 0
        var d = start
        val end = start.plusDays(p.weeks * 7L - 1)
        while (!d.isAfter(end)) {
            val week = (ChronoUnit.DAYS.between(start, d) / 7).toInt() + 1
            if (d.dayOfWeek in days) {
                val eligible = p.days.indices.filter { p.days[it].activeInWeek(week) }.ifEmpty { p.days.indices.toList() }
                val idx = eligible[n % eligible.size]
                n++
                out += d to PlanDay.Session(idx, p.days[idx], week, p.weeks, n)
            } else out += d to PlanDay.Rest(week, p.weeks)
            d = d.plusDays(1)
        }
        return out
    }

    @Test
    fun scheduleMatchesADayByDayWalkAcrossMonthYearAndLeapBoundaries() {
        val starts = listOf(
            LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1),
            LocalDate.of(2027, 2, 26), LocalDate.of(2028, 2, 26), LocalDate.of(2028, 2, 29), LocalDate.of(2028, 3, 1),
            LocalDate.of(2027, 3, 26), LocalDate.of(2027, 10, 29), LocalDate.of(2099, 12, 30),
        )
        val programs = TestContent.repo.programs
        val masks = listOf(1, 0b10101, 0b1010101, 0b0101010, 0b1100000, 0x3F, 0x7F, 0b1000001)
        for (p in programs) for (s in starts) for (m in masks) {
            val days = TrainingDays(m)
            val plan = PlanSchedule(p, s, days)
            val ref = naive(p, s, days)
            for ((d, expect) in ref) assertEquals(expect, plan.dayOn(d), "${p.id} from $s mask $m on $d")
            assertEquals(ref.count { it.second is PlanDay.Session }, plan.totalSessions, "${p.id} $s $m total")
            assertEquals(PlanDay.NotStarted, plan.dayOn(s.minusDays(1)))
            assertEquals(PlanDay.Finished, plan.dayOn(plan.end.plusDays(1)))
            assertEquals(ref.last().first, plan.end)
            // nextSession from every day returns the next reference session.
            for (i in ref.indices step 3) {
                val next = ref.drop(i).firstOrNull { it.second is PlanDay.Session }?.second
                assertEquals(next, plan.nextSession(ref[i].first), "${p.id} next from ${ref[i].first}")
            }
        }
    }

    @Test
    fun weekCountingAroundTheStart() {
        val p = TestContent.repo.program("beginner_bodyweight_3day")!!
        val start = LocalDate.of(2027, 12, 29) // Wednesday, spans the new year
        val plan = PlanSchedule(p, start, TrainingDays(0b10101))
        assertEquals(1, plan.weekOf(start))
        assertEquals(1, plan.weekOf(start.plusDays(6)))
        assertEquals(2, plan.weekOf(start.plusDays(7)))
        assertEquals(0, plan.weekOf(start.minusDays(1)))
        assertEquals(0, plan.weekOf(start.minusDays(7)))
        assertEquals(-1, plan.weekOf(start.minusDays(8)))
        assertEquals(p.weeks, plan.weekOf(plan.end))
        assertEquals(p.weeks + 1, plan.weekOf(plan.end.plusDays(1)))
        // First session is the first Wednesday/Friday/Monday on or after the start.
        assertEquals(1, plan.nextSession(start)!!.session)
        assertTrue(plan.dayOn(start) is PlanDay.Session)
    }

    @Test
    fun phasedPlanNeverSchedulesADayOutsideItsWeeks() {
        val p = Program("x", "X", listOf(Discipline.CARDIO), Level.BEGINNER, "g", 3, 6, "s", "p", listOf(
            ProgramDay("P1", 1, 2, emptyList()), ProgramDay("P2a", 3, 6, emptyList()), ProgramDay("P2b", 3, 6, emptyList()),
        ))
        val plan = PlanSchedule(p, LocalDate.of(2027, 12, 27), TrainingDays.defaultFor(3))
        var d = plan.start
        while (!d.isAfter(plan.end)) {
            (plan.dayOn(d) as? PlanDay.Session)?.let { assertTrue(it.day.activeInWeek(it.week), "${it.day.name} in week ${it.week}") }
            d = d.plusDays(1)
        }
    }

    @Test
    fun everyBitmaskRoundTrips() {
        for (m in 1..0x7F) {
            val t = TrainingDays(m)
            assertEquals(Integer.bitCount(m), t.count)
            assertEquals(t, TrainingDays.of(*t.days.toTypedArray()))
            assertEquals(t.days.sorted(), t.days)
            for (d in DayOfWeek.entries) assertEquals(m and (1 shl (d.value - 1)) != 0, d in t)
        }
        for (bad in listOf(0, -1, 0x80, 0xFF, Int.MIN_VALUE)) assertFailsWith<IllegalArgumentException> { TrainingDays(bad) }
        assertEquals(1, TrainingDays.defaultFor(0).count)
        assertEquals(7, TrainingDays.defaultFor(99).count)
    }

    // --- Units and plates ------------------------------------------------------------------------

    @Test
    fun kgLbRoundTripIsLossless() {
        var w = 0.0
        while (w <= 500.0) {
            assertEquals(w, Units.lbToKg(Units.kgToLb(w)), 1e-9)
            assertEquals(w, Units.fromKg(Units.toKg(w, WeightUnit.LB), WeightUnit.LB), 1e-9)
            w += 0.25
        }
        assertEquals(45.0, Units.kgToLb(20.41165665), 1e-6)
    }

    @Test
    fun roundingToOddIncrementsLandsOnMultiples() {
        val r = Random(2)
        for (inc in listOf(0.25, 0.5, 1.0, 1.25, 2.0, 2.27, 2.5, 4.54, 5.0, 10.0)) repeat(500) {
            val w = r.nextDouble(0.0, 300.0)
            val x = Plates.round(w, inc)
            val k = x / inc
            assertEquals(Math.round(k).toDouble(), k, 1e-6, "inc $inc w $w → $x")
            assertTrue(abs(x - w) <= inc / 2 + 1e-9, "inc $inc w $w → $x")
            val down = Plates.roundDown(w, inc)
            assertTrue(down <= w + 1e-9 && w - down < inc + 1e-9, "down inc $inc w $w → $down")
        }
        // Halves round up; exact multiples stay put despite floating-point error.
        assertEquals(62.5, Plates.round(61.25, 2.5))
        assertEquals(0.3, Plates.round(0.1 + 0.2, 0.1), 1e-12)
        assertEquals(102.5, Plates.round(102.5, 2.5))
        assertEquals(7.0, Plates.round(7.0, 0.0))
    }

    @Test
    fun plateLoadNeverOverloadsAndAccountsForEveryKilo() {
        for ((plates, bar) in listOf(Plates.KG_PLATES to 20.0, Plates.LB_PLATES to 45.0, Plates.KG_PLATES to 15.0)) {
            var total = bar
            while (total <= bar + 300) {
                val l = Plates.load(total, bar, plates)
                assertTrue(l.total <= total + 1e-9, "$total → $l")
                assertEquals(total, l.total + l.remainder, 1e-6)
                assertTrue(l.remainder >= -1e-9 && l.remainder < 2 * plates.min() + 1e-9, "$total → $l")
                assertEquals(l.perSide.sortedDescending(), l.perSide)
                total += 1.25
            }
        }
    }

    @Test
    fun plateLoadBelowTheBarReportsTheShortfall() {
        val l = Plates.load(15.0, 20.0, Plates.KG_PLATES)
        assertEquals(15.0, l.total + l.remainder, 1e-9)
    }

    // --- Progression -----------------------------------------------------------------------------

    @Test
    fun poundSuggestionsAreWholeFivePoundSteps() {
        val range = RepRange(8, 12)
        for (lb in listOf(45.0, 95.0, 135.0, 137.5, 185.0, 225.0, 315.0)) {
            val s = Progression.doubleProgression(range, List(3) { SetResult(Units.lbToKg(lb), 12) }, 3, WeightUnit.LB)
            val next = Units.kgToLb(s.weightKg!!)
            assertEquals(Math.round(next / 5.0) * 5.0, next, 1e-6, "$lb lb → $next lb")
            assertTrue(next > lb && next - lb <= 7.5 + 1e-9, "$lb lb → $next lb")
        }
    }

    @Test
    fun progressionNeverAddsMoreThanOneStep() {
        for (w in listOf(61.25, 63.75, 41.25, 101.25)) {
            val s = Progression.doubleProgression(RepRange(8, 12), List(3) { SetResult(w, 12) }, 3, WeightUnit.KG)
            assertTrue(s.weightKg!! - w in 0.0..2.5 + 1e-9, "$w kg → ${s.weightKg} kg")
        }
    }

    @Test
    fun progressionWithMissingOrExtraSets() {
        val range = RepRange(8, 12)
        // Planned 3, did 4 at the top: progress. Did 2: no change. One set without reps: no change.
        assertEquals(ProgressionKind.ADD_WEIGHT, Progression.doubleProgression(range, List(4) { SetResult(60.0, 12) }, 3, WeightUnit.KG).kind)
        assertEquals(ProgressionKind.SAME, Progression.doubleProgression(range, List(2) { SetResult(60.0, 12) }, 3, WeightUnit.KG).kind)
        assertEquals(ProgressionKind.SAME, Progression.doubleProgression(range, List(2) { SetResult(60.0, 12) } + SetResult(60.0, null), 3, WeightUnit.KG).kind)
        assertEquals(ProgressionKind.SAME, Progression.doubleProgression(range, emptyList(), 0, WeightUnit.KG).kind)
        // A hold already at its cap stays the same.
        val item = ProgramItem("plank", sets = 2, holdSec = 30, holdSecMax = 40, restSec = 30)
        assertEquals(40, Progression.forItem(item, List(2) { SetResult(holdSec = 45) }, WeightUnit.KG).holdSec)
        assertEquals(ProgressionKind.SAME, Progression.forItem(item, List(2) { SetResult(holdSec = 45) }, WeightUnit.KG).kind)
    }

    // --- Stats across calendar edges -------------------------------------------------------------

    @Test
    fun weeklyTotalsAcrossTheNewYear() {
        val sets = listOf(
            SetRecord("squat", LocalDate.of(2026, 12, 28), 100.0, 5), // Monday
            SetRecord("squat", LocalDate.of(2027, 1, 3), 100.0, 5),   // Sunday, same Monday-week
            SetRecord("squat", LocalDate.of(2027, 1, 4), 100.0, 5),
        )
        assertEquals(mapOf(LocalDate.of(2026, 12, 28) to 1000.0, LocalDate.of(2027, 1, 4) to 500.0), TrainingStats.weeklyVolume(sets))
        val sundayWeeks = TrainingStats.weeklyVolume(sets, DayOfWeek.SUNDAY)
        assertEquals(listOf(LocalDate.of(2026, 12, 27), LocalDate.of(2027, 1, 3)), sundayWeeks.keys.toList())
        assertEquals(LocalDate.of(2028, 2, 28), TrainingStats.weekStart(LocalDate.of(2028, 3, 1)))
        assertEquals(LocalDate.of(2028, 2, 26), TrainingStats.weekStart(LocalDate.of(2028, 2, 29), DayOfWeek.SATURDAY))
    }

    @Test
    fun minutesAreInclusiveAndDropSeconds() {
        val e = listOf(
            ActivityEntry(LocalDate.of(2027, 1, 1), Discipline.YOGA, 59),
            ActivityEntry(LocalDate.of(2027, 1, 7), Discipline.YOGA, 61),
            ActivityEntry(LocalDate.of(2027, 1, 8), Discipline.YOGA, 600),
        )
        assertEquals(mapOf(Discipline.YOGA to 2), TrainingStats.minutesByDiscipline(e, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 7)))
        assertTrue(TrainingStats.minutesByDiscipline(e.take(1), LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 1)).isEmpty())
    }

    // --- Insights --------------------------------------------------------------------------------

    private val shaming = Regex("(?i)\\b(only|fail\\w*|lost|los(e|ing)|worse|drop\\w*|down|behind|miss\\w*|lazy|should|must|declin\\w*|fell|weak\\w*|bad|poor|disappoint\\w*)\\b|!")
    private val nonsense = Regex("NaN|Infinity|null|-\\d|\\b0 weeks|\\b1 weeks|\\b1 minutes")

    private fun clean(i: Insight) {
        assertFalse(shaming.containsMatchIn(i.text), "shaming: ${i.text}")
        assertFalse(nonsense.containsMatchIn(i.text), "nonsense: ${i.text}")
        assertTrue(i.text.isNotBlank() && i.text == i.text.trim() && "  " !in i.text, "format: '${i.text}'")
        i.args.forEach { assertTrue(it in i.text || it.isEmpty(), "arg $it not in '${i.text}'") }
    }

    @Test
    fun insightsWithNoOrOneDataPointAreCalm() {
        val today = LocalDate.of(2027, 1, 2)
        for (u in WeightUnit.entries) {
            clean(Insights.e1rmTrend("Squat", emptyList(), today, u).also { assertEquals(InsightKind.NO_DATA, it.kind) })
            clean(Insights.e1rmTrend("Squat", listOf(today.plusDays(1) to 100.0), today, u).also { assertEquals(InsightKind.NO_DATA, it.kind) })
            clean(Insights.e1rmTrend("Squat", listOf(today to 100.0), today, u))
            clean(Insights.e1rmTrend("Squat", listOf(today.minusDays(400) to 100.0), today, u))
            clean(Insights.volume("Squat", 0.0, emptyList(), u))
            clean(Insights.volume("Squat", 0.0, listOf(0.0, 0.0), u))
            clean(Insights.volume("Squat", 500.0, listOf(1000.0), u))
        }
        clean(Insights.minutes("yoga", 0, 0))
        clean(Insights.minutes("yoga", 0, 45))
        clean(Insights.minutes("yoga", 30, 0))
    }

    @Test
    fun randomHistoriesNeverProduceShamingOrBrokenText() {
        val r = Random(17)
        val today = LocalDate.of(2027, 3, 1)
        repeat(400) {
            val n = r.nextInt(0, 8)
            val pts = (0 until n).map { today.minusDays(r.nextLong(0, 80)) to r.nextDouble(20.0, 250.0) }
            val unit = WeightUnit.entries.random(r)
            clean(Insights.e1rmTrend("Bench press", pts, today, unit))
            clean(Insights.volume("Bench press", r.nextDouble(0.0, 9000.0), List(r.nextInt(0, 5)) { r.nextDouble(0.0, 9000.0) }, unit))
            clean(Insights.minutes("mobility", r.nextInt(2, 300), r.nextInt(0, 300)))
        }
    }

    @Test
    fun aDropIsStatedNextToTheBestNotAsALoss() {
        val today = LocalDate.of(2027, 3, 1)
        val i = Insights.e1rmTrend("Squat", listOf(today.minusDays(60) to 120.0, today.minusDays(14) to 110.0, today to 100.0), today, WeightUnit.KG)
        assertEquals(InsightKind.E1RM_BELOW_BEST, i.kind)
        clean(i)
        assertTrue("120" in i.text && "100" in i.text)
    }

    @Test
    fun oneMinuteIsSingular() {
        assertEquals("1 minute of yoga this week", Insights.minutes("yoga", 1, 0).text)
        assertFalse(Insights.minutes("yoga", 2, 1).text.contains("1 more minutes"))
    }

    @Test
    fun oneDataPointIsNotCalledSteady() {
        val today = LocalDate.of(2027, 3, 1)
        val i = Insights.e1rmTrend("Squat", listOf(today to 100.0), today, WeightUnit.KG)
        assertFalse(i.kind == InsightKind.E1RM_STEADY, i.text)
    }
}

/** Training findings of the :core review: progression increments, bodyweight records, insights and plates. */
class TrainingFixesTest {
    private val d0 = LocalDate.of(2027, 3, 1)

    @Test
    fun progressionUsesThePlateIncrementAndTheHeaviestSet() {
        val range = RepRange(8, 12)
        // 1.25 kg plates: 60 → 61.25.
        assertEquals(61.25, Progression.doubleProgression(range, List(3) { SetResult(60.0, 12) }, 3, WeightUnit.KG, increment = 1.25).weightKg!!, 1e-9)
        // Mixed weights, all at the top: progress from the heaviest (a back-off set never pulls the load down).
        val mixed = Progression.doubleProgression(range, listOf(SetResult(60.0, 12), SetResult(60.0, 12), SetResult(40.0, 12)), 3, WeightUnit.KG)
        assertEquals(62.5, mixed.weightKg!!, 1e-9)
        // An odd load is rounded up to the next loadable step, never more than one increment above it.
        for (w in listOf(61.25, 63.75, 100.0)) for (inc in listOf(1.0, 2.5, 5.0)) {
            val next = Progression.doubleProgression(range, List(3) { SetResult(w, 12) }, 3, WeightUnit.KG, inc).weightKg!!
            assertTrue(next > w && next - w <= inc + 1e-9, "$w +$inc → $next")
            assertEquals(0.0, Math.IEEEremainder(next, inc), 1e-9)
        }
        // Pounds with a 2.5 lb increment.
        val lb = Progression.doubleProgression(range, List(3) { SetResult(Units.lbToKg(135.0), 12) }, 3, WeightUnit.LB, 2.5)
        assertEquals(137.5, Units.kgToLb(lb.weightKg!!), 1e-6)
        // forItem passes the increment on.
        val item = ProgramItem("squat", sets = 3, reps = "8-12", restSec = 90)
        assertEquals(61.0, Progression.forItem(item, List(3) { SetResult(60.0, 12) }, WeightUnit.KG, 1.0).weightKg!!, 1e-9)
    }

    @Test
    fun bodyweightRecordsAreMostReps() {
        val prs = PrDetector.detect(listOf(SetRecord("push_up", d0, reps = 10)), listOf(SetRecord("push_up", d0.plusDays(2), reps = 12), SetRecord("push_up", d0.plusDays(2), reps = 15)))
        assertEquals(1, prs.size)
        assertEquals(PrType.MOST_REPS, prs[0].type)
        assertEquals(15.0, prs[0].value)
        assertEquals(10.0, prs[0].previous)
        assertEquals(null, prs[0].weightKg)
        // Weighted sets don't count toward the bodyweight record, and the first bodyweight set is a baseline.
        assertTrue(PrDetector.detect(listOf(SetRecord("dip", d0, 20.0, 8)), listOf(SetRecord("dip", d0.plusDays(1), reps = 12))).isEmpty())
    }

    @Test
    fun insightsCarryKeysArgsAndPluralCounts() {
        val one = Insights.minutes("yoga", 1, 0)
        assertEquals("insight.minutes_total", one.key)
        assertEquals(1, one.quantity)
        assertEquals(listOf("1", "yoga"), one.args)
        assertEquals("1 minute of yoga this week", one.text)
        assertEquals("2 minutes of yoga this week, 1 more than last week", Insights.minutes("yoga", 2, 1).text)
        val e = Insights.e1rmTrend("Squat", listOf(d0.minusDays(3) to 100.0, d0 to 105.0), d0, WeightUnit.KG)
        assertEquals(InsightKind.E1RM_UP, e.kind)
        assertEquals(1, e.quantity)
        assertEquals("Squat estimate up 5 kg in 1 week", e.text)
        val first = Insights.e1rmTrend("Squat", listOf(d0 to 100.0), d0, WeightUnit.KG)
        assertEquals(InsightKind.E1RM_FIRST, first.kind)
        assertEquals("Squat estimate 100 kg", first.text)
        InsightKind.entries.forEach { assertTrue(it.key.startsWith("insight.")) }
    }

    @Test
    fun aTinyEarlierWeekIsNotASillyPercentage() {
        val i = Insights.volume("Squat", 4000.0, listOf(10.0, 0.0), WeightUnit.KG)
        assertEquals(InsightKind.VOLUME_UP_BY, i.kind)
        assertEquals("Squat volume up 3990 kg on your 1-week average", i.text)
        assertFalse(i.text.contains("%"))
        assertEquals(InsightKind.VOLUME_UP, Insights.volume("Squat", 1900.0, listOf(1000.0), WeightUnit.KG).kind)
        assertEquals("Squat volume up 100% on your 1-week average", Insights.volume("Squat", 2000.0, listOf(1000.0), WeightUnit.KG).text)
    }

    @Test
    fun plateLoadFlagsATargetBelowTheBar() {
        val l = Plates.load(15.0, 20.0, Plates.KG_PLATES)
        assertTrue(l.belowBar)
        assertEquals(-5.0, l.remainder, 1e-9)
        assertEquals(20.0, l.total)
        assertFalse(Plates.load(20.0, 20.0, Plates.KG_PLATES).belowBar)
        assertFalse(Plates.load(61.0, 20.0, Plates.KG_PLATES).belowBar)
    }
}
