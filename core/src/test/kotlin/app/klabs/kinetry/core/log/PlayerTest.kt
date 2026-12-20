package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.training.SetResult
import app.klabs.kinetry.core.training.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTest {
    private val t0 = 1_766_000_000_000L
    private fun sec(n: Int) = t0 + n * 1000L

    private fun strength(key: Int = 1, sets: Int = 3, rest: Int = 90, weight: Double? = 60.0) = PlayerEntry(
        key, "back_squat", WorkKind.STRENGTH, sets, repsMin = 5, repsMax = 8, restSec = rest,
        weighted = weight != null, startWeightKg = weight, startReps = 5,
    )

    private fun hold(key: Int, perSide: Boolean = false, rest: Int = 0, sec: Int = 30) =
        PlayerEntry(key, "tree_pose", WorkKind.HOLD, 1, holdSec = sec, perSide = perSide, restSec = rest)

    private fun interval(key: Int, sets: Int = 3, work: Int = 30, rest: Int = 30) =
        PlayerEntry(key, "jumping_jack", WorkKind.INTERVAL, sets, holdSec = work, restSec = rest)

    private val src = PlayerSource("Lower body", "beginner_barbell_linear", 0)

    @Test fun logSetRestsThenNextSetThenFinishes() {
        var s = Player.start(src, listOf(strength(sets = 2), strength(key = 2, sets = 1, rest = 60)), t0)
        assertEquals(Phase.Ready, s.phase)
        s = Player.setReps(s, 8)
        s = Player.logSet(s, sec(30))
        assertEquals(1, s.sets.size)
        assertEquals(60.0, s.sets[0].weightKg!!, 0.0)
        assertEquals(8, s.sets[0].reps)
        val rest = s.phase as Phase.Resting
        assertEquals(sec(120), rest.endsAt)
        assertEquals(90_000L, Player.restRemaining(s, sec(30)))
        // Rest runs out on its own.
        s = Player.tick(s, sec(119))
        assertTrue(s.phase is Phase.Resting)
        s = Player.tick(s, sec(120))
        assertEquals(Phase.Ready, s.phase)
        assertEquals(1, s.setIndex)
        // The second set keeps the last set's weight and reps.
        assertEquals(8, s.input(s.current!!).reps)
        s = Player.logSet(s, sec(150))
        // Entry 1 done: on to entry 2 after its rest.
        assertEquals(1, s.cursor)
        assertTrue(s.phase is Phase.Resting)
        s = Player.skipRest(s, sec(151))
        assertEquals(Phase.Ready, s.phase)
        s = Player.logSet(s, sec(200))
        assertEquals(Phase.Done, s.phase)
        assertEquals(sec(200), s.endedAt)
        assertTrue(s.allDone)
        val session = Player.toSession(s, "u1", feel = 3, now = sec(210))
        assertEquals(3, session.sets.size)
        assertEquals(listOf(0, 0, 1), session.sets.map { it.order })
        assertEquals(listOf(0, 1, 0), session.sets.map { it.setIndex })
        assertEquals("beginner_barbell_linear", session.planId)
        assertEquals(200, session.durationSec)
    }

    @Test fun restPlusMinusAndSkip() {
        var s = Player.start(src, listOf(strength()), t0)
        s = Player.logSet(s, t0)
        s = Player.adjustRest(s, 15, sec(10))
        assertEquals(sec(105), (s.phase as Phase.Resting).endsAt)
        s = Player.adjustRest(s, -15, sec(10))
        s = Player.adjustRest(s, -15, sec(10))
        assertEquals(sec(75), (s.phase as Phase.Resting).endsAt)
        // −15 past the end ends the rest.
        repeat(5) { s = Player.adjustRest(s, -15, sec(10)) }
        assertEquals(Phase.Ready, s.phase)
        s = Player.logSet(s, sec(20))
        s = Player.skipRest(s, sec(21))
        assertEquals(Phase.Ready, s.phase)
        assertEquals(2, s.setIndex)
        s = Player.logSet(s, sec(30))
        assertEquals(Phase.Done, s.phase)
    }

    @Test fun restIsCapped() {
        var s = Player.logSet(Player.start(src, listOf(strength(rest = 60)), t0), t0)
        repeat(100) { s = Player.adjustRest(s, 15, t0) }
        assertEquals(t0 + Player.MAX_REST_SEC * 1000L, (s.phase as Phase.Resting).endsAt)
    }

    @Test fun editDeleteAndUndo() {
        var s = Player.start(src, listOf(strength(sets = 3)), t0)
        s = Player.logSet(s, sec(1)); s = Player.skipRest(s, sec(2))
        s = Player.setWeight(s, 62.5)
        s = Player.logSet(s, sec(3)); s = Player.skipRest(s, sec(4))
        assertEquals(listOf(60.0, 62.5), s.sets.map { it.weightKg })
        val first = s.sets.first()
        s = Player.editSet(s, first.id, 57.5, 6, null, null)
        assertEquals(57.5, s.sets.first().weightKg!!, 0.0)
        assertEquals(6, s.sets.first().reps)
        // Delete the first set: the second becomes set 1.
        val deleted = s.sets.first()
        s = Player.deleteSet(s, deleted.id)
        assertEquals(1, s.sets.size)
        assertEquals(0, s.sets[0].setIndex)
        assertEquals(1, s.setIndex)
        // Undo puts it back in its place.
        s = Player.restoreSet(s, deleted)
        assertEquals(listOf(0, 1), s.setsOf(1).map { it.setIndex })
        assertEquals(57.5, s.setsOf(1)[0].weightKg!!, 0.0)
        assertEquals(2, s.setIndex)
    }

    @Test fun deletingFromAFinishedSessionReopensIt() {
        var s = Player.start(src, listOf(strength(sets = 1)), t0)
        s = Player.logSet(s, sec(5))
        assertEquals(Phase.Done, s.phase)
        s = Player.deleteSet(s, s.sets[0].id)
        assertEquals(Phase.Ready, s.phase)
        assertNull(s.endedAt)
    }

    @Test fun oneSidedHoldTimesBothSidesWithASwitch() {
        var s = Player.start(src, listOf(hold(1, perSide = true), hold(2)), t0)
        s = Player.startTimer(s, t0)
        s = Player.tick(s, sec(29))
        assertEquals(29_000L, Player.timerElapsed(s, sec(29)))
        s = Player.tick(s, sec(30))
        val sw = s.phase as Phase.Resting
        assertTrue(sw.switchSide)
        assertEquals(sec(35), sw.endsAt)
        // Side 2 starts by itself after the switch and is logged at its target.
        s = Player.tick(s, sec(36))
        assertEquals(1, (s.phase as Phase.Timing).side)
        s = Player.tick(s, sec(65))
        assertEquals(1, s.sets.size)
        assertEquals(30, s.sets[0].holdSec)
        // No rest in a flow: the next pose waits for Start.
        assertEquals(1, s.cursor)
        assertEquals(Phase.Ready, s.phase)
    }

    @Test fun holdPauseAndDoneEarly() {
        var s = Player.start(src, listOf(hold(1, sec = 60)), t0)
        s = Player.startTimer(s, t0)
        s = Player.pauseTimer(s, sec(20))
        s = Player.tick(s, sec(500))
        assertEquals(20_000L, Player.timerElapsed(s, sec(500)))
        s = Player.startTimer(s, sec(600))
        s = Player.logSet(s, sec(615))
        assertEquals(35, s.sets.single().holdSec)
        assertEquals(Phase.Done, s.phase)
    }

    @Test fun intervalsRunWorkThenRestThenWorkByThemselves() {
        var s = Player.start(src, listOf(interval(1, sets = 3)), t0)
        s = Player.startTimer(s, t0)
        // All three rounds pass while the phone is in a pocket: tick catches up.
        s = Player.tick(s, sec(30 + 30 + 30 + 30 + 30))
        assertEquals(3, s.sets.size)
        assertTrue(s.sets.all { it.durationSec == 30 })
        assertEquals(listOf(sec(30), sec(90), sec(150)), s.sets.map { it.completedAt })
        assertEquals(Phase.Done, s.phase)
    }

    @Test fun skipReorderJumpAndAddSet() {
        var s = Player.start(src, listOf(strength(1), strength(2), strength(3)), t0)
        s = Player.skipExercise(s, sec(1))
        assertEquals(1, s.cursor)
        assertTrue(s.entries[0].skipped)
        s = Player.move(s, 2, 0)
        assertEquals(listOf(3, 1, 2), s.entries.map { it.key })
        assertEquals(2, s.current!!.key)
        s = Player.jumpTo(s, 1)
        assertEquals(1, s.current!!.key)
        assertTrue(!s.current!!.skipped)
        s = Player.addSet(s)
        assertEquals(4, s.current!!.sets)
    }

    @Test fun finishAnytimeAndResume() {
        var s = Player.start(src, listOf(strength(sets = 3)), t0)
        s = Player.logSet(s, sec(5))
        s = Player.finish(s, sec(10))
        assertEquals(Phase.Done, s.phase)
        s = Player.resume(s)
        assertEquals(Phase.Ready, s.phase)
        assertNull(s.endedAt)
    }

    @Test fun stateSurvivesJson() {
        var s = Player.start(src, listOf(strength(), hold(2, perSide = true), interval(3)), t0)
        s = Player.setWeight(s, 70.0)
        s = Player.logSet(s, sec(3))
        val back = Player.fromJson(s.toJson())
        assertNotNull(back)
        assertEquals(s, back)
        assertNull(Player.fromJson("{nonsense"))
    }

    @Test fun entriesFromAPlanUseProgression() {
        val repo = TestContent.repo
        val p = repo.program("beginner_barbell_linear")!!
        val items = p.days[0].items.map { it to repo.exercise(it.exerciseId)!! }
        val last = mapOf("back_squat" to List(3) { SetResult(60.0, 5) })
        val entries = PlayerEntries.build(items, { last[it].orEmpty() }, WeightUnit.KG, 2.5)
        val squat = entries.first { it.exerciseId == "back_squat" }
        assertEquals(WorkKind.STRENGTH, squat.kind)
        assertTrue(squat.weighted)
        assertEquals(62.5, squat.startWeightKg!!, 1e-9)
        val bench = entries.first { it.exerciseId == "bench_press" }
        assertEquals(20.0, bench.startWeightKg!!, 1e-9)
        val plank = entries.first { it.exerciseId == "plank" }
        assertEquals(WorkKind.HOLD, plank.kind)
        val hiit = repo.program("hiit_20min")!!.days[0].items.map { it to repo.exercise(it.exerciseId)!! }
        val kinds = PlayerEntries.build(hiit, { emptyList() }, WeightUnit.KG, 2.5).map { it.exerciseId to it.kind }.toMap()
        assertEquals(WorkKind.INTERVAL, kinds["jumping_jack"])
        assertEquals(WorkKind.INTERVAL, kinds["squat"])
        assertEquals(1, PlayerEntries.build(listOf(ProgramItem("x", 1, reps = "8", restSec = 0) to repo.exercise("squat")!!), { emptyList() }, WeightUnit.KG, 2.5).size)
    }

    @Test fun poundsStartOnTheBar() {
        val e = TestContent.repo.exercise("back_squat")!!
        val kg = PlayerEntries.firstWeightKg(e, WeightUnit.LB, 5.0)
        assertEquals(45.0, kg / 0.45359237, 1e-6)
    }
}
