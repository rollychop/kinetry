package app.klabs.kinetry.core.training

import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.content.RepRange
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntries
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.Records
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.core.testing.TestContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Tester's M2 cases for pounds, plate snapping and progression from history. */
class UnitsProgressionEdgeTest {
    private val lb = WeightUnit.LB
    private fun kgOf(lbs: Double) = Units.toKg(lbs, lb)
    private fun lbOf(kg: Double) = Units.fromKg(kg, lb)

    // ---- stored kg, shown lb ----

    @Test fun commonPoundLoadsRoundTripWithoutDrift() {
        for (w in listOf(45.0, 95.0, 135.0, 137.5, 185.0, 225.0, 315.0, 405.0, 2.5, 1000.0)) {
            var kg = kgOf(w)
            // The edit sheet and the ruler convert back and forth many times.
            repeat(1000) { kg = kgOf(lbOf(kg)) }
            assertEquals("$w lb", w, lbOf(kg), 1e-9)
            // Snapped to the plate step, it is exactly the number typed.
            assertEquals(w, Plates.round(lbOf(kg), 2.5), 0.0)
        }
    }

    @Test fun loggingTwentySetsAt135LbKeepsTheExactSameKg() {
        val e = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 20, repsMin = 5, repsMax = 5, restSec = 0, weighted = true, startWeightKg = kgOf(45.0))
        var s = Player.start(PlayerSource("Lb"), listOf(e), 0)
        s = Player.setWeight(s, kgOf(135.0))
        var t = 0L
        while (s.phase !is Phase.Done) s = Player.logSet(s, ++t)
        assertEquals(1, s.sets.map { it.weightKg }.distinct().size)
        assertEquals(135.0, lbOf(s.sets.last().weightKg!!), 1e-9)
    }

    @Test fun platesForPoundLoadsAfterAConversion() {
        val total = lbOf(kgOf(135.0))
        val load = Plates.load(total, 45.0, Plates.LB_PLATES)
        assertEquals(listOf(45.0), load.perSide)
        assertEquals(0.0, load.remainder, 1e-6)
        val l2 = Plates.load(lbOf(kgOf(185.0)), 45.0, Plates.LB_PLATES)
        assertEquals(listOf(45.0, 25.0), l2.perSide)
        // 137.5 lb can't be made with 2.5 lb as the smallest plate pair: 1.25 lb per side is missing.
        val l3 = Plates.load(137.5, 45.0, Plates.LB_PLATES)
        assertEquals(135.0, l3.total, 1e-9)
        assertEquals(2.5, l3.remainder, 1e-9)
        // Below the bar.
        assertTrue(Plates.load(30.0, 45.0, Plates.LB_PLATES).belowBar)
    }

    @Test fun plateSnappingHalvesUpAndSmallIncrements() {
        assertEquals(62.5, Plates.round(61.25, 2.5), 0.0) // halfway rounds up
        assertEquals(60.0, Plates.round(61.24, 2.5), 0.0)
        assertEquals(61.25, Plates.round(61.3, 1.25), 0.0)
        assertEquals(0.1 + 0.2, Plates.round(0.1 + 0.2, 0.0), 0.0) // no increment: unchanged
        assertEquals(135.0, Plates.round(lbOf(kgOf(135.0)), 5.0), 0.0)
        assertEquals(60.0, Plates.roundDown(62.49999, 2.5), 0.0)
        assertEquals(62.5, Plates.roundDown(62.5 - 1e-12, 2.5), 0.0)
    }

    // ---- progression from history ----

    private val range = RepRange(5, 5)

    @Test fun poundUserGetsExactlyFiveMorePounds() {
        val sets = List(3) { SetResult(kgOf(135.0), 5) }
        val s = Progression.doubleProgression(range, sets, 3, lb, 5.0)
        assertEquals(ProgressionKind.ADD_WEIGHT, s.kind)
        assertEquals(140.0, lbOf(s.weightKg!!), 1e-9)
        val small = Progression.doubleProgression(range, sets, 3, lb, 2.5)
        assertEquals(137.5, lbOf(small.weightKg!!), 1e-9)
    }

    @Test fun switchingFromKgToLbProgressesToTheNextPoundStep() {
        // 60 kg is 132.28 lb: the next 5 lb step at most one increment up is 135 lb.
        val s = Progression.doubleProgression(range, List(3) { SetResult(60.0, 5) }, 3, lb, 5.0)
        assertEquals(135.0, lbOf(s.weightKg!!), 1e-9)
    }

    @Test fun missedRepKeepsTheLoadAndTooFewSetsKeepsIt() {
        val miss = Progression.doubleProgression(range, listOf(SetResult(60.0, 5), SetResult(60.0, 5), SetResult(60.0, 4)), 3, WeightUnit.KG)
        assertEquals(ProgressionKind.SAME, miss.kind)
        assertEquals(60.0, miss.weightKg!!, 0.0)
        val short = Progression.doubleProgression(range, listOf(SetResult(60.0, 5), SetResult(60.0, 5)), 3, WeightUnit.KG)
        assertEquals(ProgressionKind.SAME, short.kind)
        val none = Progression.doubleProgression(range, emptyList(), 3, WeightUnit.KG)
        assertEquals(ProgressionKind.SAME, none.kind)
    }

    @Test fun bodyweightTopOfRangeAddsReps() {
        val s = Progression.doubleProgression(RepRange(8, 12), List(3) { SetResult(null, 12) }, 3, WeightUnit.KG)
        assertEquals(ProgressionKind.ADD_REPS, s.kind)
        assertEquals(RepRange(10, 14), s.reps)
    }

    @Test fun holdsAddTimeUpToTheirMax() {
        val item = ProgramItem("plank", 2, holdSec = 30, holdSecMax = 40, restSec = 30)
        val a = Progression.forItem(item, List(2) { SetResult(holdSec = 30) }, WeightUnit.KG)
        assertEquals(35, a.holdSec)
        val b = Progression.forItem(item, List(2) { SetResult(holdSec = 38) }, WeightUnit.KG)
        assertEquals(40, b.holdSec)
        val c = Progression.forItem(item, List(2) { SetResult(holdSec = 40) }, WeightUnit.KG)
        assertEquals(ProgressionKind.SAME, c.kind)
        assertEquals(40, c.holdSec)
        // Done early on one set: same target.
        val d = Progression.forItem(item, listOf(SetResult(holdSec = 30), SetResult(holdSec = 22)), WeightUnit.KG)
        assertEquals(ProgressionKind.SAME, d.kind)
        assertEquals(30, d.holdSec)
    }

    @Test fun buildStartsAPoundUserOnTheirNextLoad() {
        val repo = TestContent.repo
        val item = ProgramItem("back_squat", 3, reps = "5", restSec = 180)
        val e = PlayerEntries.build(listOf(item to repo.exercise("back_squat")!!), { List(3) { SetResult(kgOf(135.0), 5) } }, lb, 5.0).single()
        assertEquals(140.0, lbOf(e.startWeightKg!!), 1e-9)
        assertEquals(5, e.startReps)
        val missed = PlayerEntries.build(listOf(item to repo.exercise("back_squat")!!), { listOf(SetResult(kgOf(135.0), 5), SetResult(kgOf(135.0), 3)) }, lb, 5.0).single()
        assertEquals(135.0, lbOf(missed.startWeightKg!!), 1e-9)
    }

    /**
     * Doing better should never lead to a lighter suggestion. With a back-off set at the top of the range
     * (60, 60, 50 kg × 5), progression starts from the lightest set and suggests 52.5 kg; the same session
     * with one rep missed keeps the heaviest, 60 kg.
     */
    @Ignore("BUG: hitting every rep with a lighter back-off set suggests less weight (52.5) than missing a rep would (60)")
    @Test fun successNeverSuggestsLessThanAMiss() {
        val hit = listOf(SetResult(60.0, 5), SetResult(60.0, 5), SetResult(50.0, 5))
        val miss = listOf(SetResult(60.0, 5), SetResult(60.0, 4), SetResult(50.0, 5))
        val up = Progression.doubleProgression(range, hit, 3, WeightUnit.KG)
        val same = Progression.doubleProgression(range, miss, 3, WeightUnit.KG)
        assertTrue("hit ${up.weightKg} < miss ${same.weightKg}", up.weightKg!! >= same.weightKg!!)
    }

    // ---- records in pounds ----

    @Test fun repsAtWeightRecordMatchesTheSamePoundLoadThroughConversions() {
        val d1 = LocalDate.of(2026, 12, 1)
        val d2 = d1.plusDays(3)
        val before = listOf(SetRecord("back_squat", d1, kgOf(135.0), 5))
        val now = listOf(SetRecord("back_squat", d2, kgOf(lbOf(kgOf(135.0))), 6))
        val prs = PrDetector.detect(before, now)
        val atWeight = prs.single { it.type == PrType.MOST_REPS_AT_WEIGHT }
        assertEquals(6.0, atWeight.value, 0.0)
        assertEquals(5.0, atWeight.previous, 0.0)
    }

    @Test fun editingAPrSetDownRemovesTheRecord() {
        val z = ZoneOffset.UTC
        fun session(uid: String, day: Int, kg: Double) = LogSession(
            uid = uid, startedAt = LocalDate.of(2026, 12, day).atStartOfDay(z).toInstant().toEpochMilli(), title = "S",
            sets = listOf(LogSet(exerciseId = "back_squat", order = 0, setIndex = 0, weightKg = kg, reps = 5, completedAt = 0)),
        )
        val a = session("a", 1, 60.0)
        val b = session("b", 3, 70.0)
        assertTrue(Records.all(listOf(a, b), z).any { it.type == PrType.BEST_E1RM })
        val edited = b.copy(sets = b.sets.map { it.copy(weightKg = 55.0) })
        assertTrue(Records.all(listOf(a, edited), z).isEmpty())
    }
}
