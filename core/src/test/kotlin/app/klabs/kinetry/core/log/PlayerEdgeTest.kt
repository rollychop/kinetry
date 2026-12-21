package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.training.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tester's M2 edge cases for the player's state machine: changes mid-rest, sides, intervals, size. */
class PlayerEdgeTest {
    private val t0 = 1_766_000_000_000L
    private fun sec(n: Int) = t0 + n * 1000L
    private val src = PlayerSource("Edge", "beginner_barbell_linear", 0)

    private fun strength(key: Int, sets: Int = 3, rest: Int = 90, kg: Double? = 60.0, id: String = "back_squat") = PlayerEntry(
        key, id, WorkKind.STRENGTH, sets, repsMin = 5, repsMax = 8, restSec = rest,
        weighted = kg != null, startWeightKg = kg, startReps = 5,
    )

    private fun hold(key: Int, perSide: Boolean = false, sets: Int = 1, rest: Int = 0, sec: Int = 30) =
        PlayerEntry(key, "tree_pose", WorkKind.HOLD, sets, holdSec = sec, perSide = perSide, restSec = rest)

    private fun interval(key: Int, sets: Int = 3, work: Int = 30, rest: Int = 30, perSide: Boolean = false) =
        PlayerEntry(key, "jumping_jack", WorkKind.INTERVAL, sets, holdSec = work, perSide = perSide, restSec = rest)

    // ---- changes while resting ----

    @Test fun skipExerciseMidRestEndsTheRestAndGoesOn() {
        var s = Player.start(src, listOf(strength(1, sets = 1), strength(2), strength(3)), t0)
        s = Player.logSet(s, sec(10))
        // Entry 1 done: resting before entry 2.
        assertTrue(s.phase is Phase.Resting)
        assertEquals(2, s.current!!.key)
        s = Player.skipExercise(s, sec(20))
        assertEquals(Phase.Ready, s.phase)
        assertEquals(3, s.current!!.key)
        assertTrue(s.entries.first { it.key == 2 }.skipped)
        assertEquals(1, s.sets.size)
    }

    @Test fun reorderMidRestKeepsTheRestAndTheCurrentMove() {
        var s = Player.start(src, listOf(strength(1), strength(2), strength(3)), t0)
        s = Player.logSet(s, sec(10))
        val rest = s.phase as Phase.Resting
        s = Player.move(s, 0, 2)
        assertEquals(listOf(2, 3, 1), s.entries.map { it.key })
        assertEquals(1, s.current!!.key)
        assertEquals(rest, s.phase)
        s = Player.tick(s, rest.endsAt)
        assertEquals(Phase.Ready, s.phase)
        assertEquals(1, s.current!!.key)
        assertEquals(1, s.setIndex)
    }

    @Test fun addSetMidRestAddsToTheCurrentMoveAndKeepsResting() {
        var s = Player.start(src, listOf(strength(1, sets = 2), strength(2)), t0)
        s = Player.logSet(s, sec(5))
        val rest = s.phase as Phase.Resting
        s = Player.addSet(s)
        assertEquals(3, s.entries[0].sets)
        assertEquals(rest, s.phase)
        // Three sets of the first move before the second.
        s = Player.skipRest(s, sec(6)); s = Player.logSet(s, sec(7))
        s = Player.skipRest(s, sec(8)); s = Player.logSet(s, sec(9))
        assertEquals(3, s.setsOf(1).size)
        assertEquals(2, s.current!!.key)
    }

    @Test fun deletingTheLastSetMidRestReopensThatMoveLater() {
        var s = Player.start(src, listOf(strength(1, sets = 1), strength(2, sets = 1)), t0)
        s = Player.logSet(s, sec(5))
        assertEquals(2, s.current!!.key)
        val gone = s.sets.single()
        s = Player.deleteSet(s, gone.id)
        // The rest goes on; entry 1 is open again and comes back after entry 2.
        assertTrue(s.phase is Phase.Resting)
        s = Player.skipRest(s, sec(6))
        s = Player.logSet(s, sec(7))
        assertFalse(s.phase is Phase.Done)
        assertEquals(1, s.current!!.key)
        s = Player.skipRest(s, sec(8))
        s = Player.logSet(s, sec(9))
        assertEquals(Phase.Done, s.phase)
        assertEquals(2, s.sets.size)
    }

    @Test fun jumpMidRestStopsTheRest() {
        var s = Player.start(src, listOf(strength(1), strength(2)), t0)
        s = Player.logSet(s, sec(5))
        s = Player.jumpTo(s, 1)
        assertEquals(Phase.Ready, s.phase)
        assertEquals(2, s.current!!.key)
        assertEquals(0L, Player.restRemaining(s, sec(6)))
        // Out of range does nothing.
        assertEquals(s, Player.jumpTo(s, 7))
        assertEquals(s, Player.jumpTo(s, -1))
    }

    @Test fun finishingDuringRestEndsAtThatTimeAndResumeComesBackReady() {
        var s = Player.start(src, listOf(strength(1)), t0)
        s = Player.logSet(s, sec(10))
        s = Player.finish(s, sec(40))
        assertEquals(Phase.Done, s.phase)
        assertEquals(sec(40), s.endedAt)
        // A tick after Finish changes nothing.
        assertEquals(s, Player.tick(s, sec(4000)))
        assertEquals(40, Player.toSession(s, "u", now = sec(9999)).durationSec)
        s = Player.resume(s)
        assertEquals(Phase.Ready, s.phase)
        assertEquals(1, s.setIndex)
    }

    @Test fun logSetIsIgnoredWhileRestingSoADoubleTapLogsOnce() {
        var s = Player.start(src, listOf(strength(1)), t0)
        s = Player.logSet(s, sec(10))
        val again = Player.logSet(s, sec(10))
        assertEquals(s, again)
        assertEquals(1, again.sets.size)
    }

    @Test fun minusFifteenOnASideSwitchStartsTheSecondSide() {
        var s = Player.start(src, listOf(hold(1, perSide = true)), t0)
        s = Player.startTimer(s, t0)
        s = Player.tick(s, sec(30))
        assertTrue((s.phase as Phase.Resting).switchSide)
        s = Player.adjustRest(s, -15, sec(31))
        assertEquals(Phase.Timing(side = 1, startedAt = sec(31)), s.phase)
    }

    // ---- holds per side ----

    @Test fun oneSidedHoldDoneEarlyOnSideTwoLogsTheShorterSide() {
        var s = Player.start(src, listOf(hold(1, perSide = true, sec = 40)), t0)
        s = Player.startTimer(s, t0)
        s = Player.tick(s, sec(40))
        assertEquals(40, s.firstSideSec)
        s = Player.skipRest(s, sec(41))
        // Side 2 held 25 s then Done early.
        s = Player.logSet(s, sec(66))
        assertEquals(25, s.sets.single().holdSec)
        assertNull(s.firstSideSec)
        assertEquals(Phase.Done, s.phase)
    }

    @Test fun logSetDuringTheSideSwitchIsIgnored() {
        var s = Player.start(src, listOf(hold(1, perSide = true)), t0)
        s = Player.logSet(s, sec(1)) // never timed: side 1 counts as the full target
        assertTrue((s.phase as Phase.Resting).switchSide)
        assertEquals(30, s.firstSideSec)
        assertEquals(s, Player.logSet(s, sec(2)))
        assertTrue(s.sets.isEmpty())
    }

    @Test fun pausingSideTwoKeepsSideOneAndTheBankedTime() {
        var s = Player.start(src, listOf(hold(1, perSide = true)), t0)
        s = Player.startTimer(s, t0)
        s = Player.tick(s, sec(36)) // side 1 done at 30, switch to 35, side 2 running 1 s
        s = Player.pauseTimer(s, sec(46))
        assertEquals(11_000L, Player.timerElapsed(s, sec(500)))
        // Restored from JSON while paused (app closed), then resumed.
        s = Player.fromJson(s.toJson())!!
        s = Player.startTimer(s, sec(600))
        s = Player.tick(s, sec(618))
        assertTrue(s.sets.isEmpty())
        s = Player.tick(s, sec(620))
        assertEquals(30, s.sets.single().holdSec)
        assertEquals(sec(619), s.sets.single().completedAt)
    }

    @Test fun backgroundCatchUpStopsAtTheSideInProgress() {
        var s = Player.start(src, listOf(hold(1, perSide = true, sets = 2, rest = 20)), t0)
        s = Player.startTimer(s, t0)
        // An hour away (M13): side 1 ran to its 30 s, but side 2 was never seen to start, so it isn't
        // logged as held: it waits at 0:00, paused, and no set is logged yet.
        s = Player.tick(s, sec(3600))
        assertTrue(s.sets.isEmpty())
        assertEquals(30, s.firstSideSec)
        val t = s.phase as Phase.Timing
        assertEquals(1, t.side)
        assertNull(t.startedAt)
        assertEquals(0L, Player.timerElapsed(s, sec(3600)))
        // Start side 2 on return and hold 20 s: the set is the shorter side, as actually done.
        s = Player.startTimer(s, sec(3700))
        s = Player.logSet(s, sec(3720))
        assertEquals(20, s.sets.single().holdSec)
        assertTrue((s.phase as Phase.Resting).endsAt == sec(3740))
    }

    @Test fun aSwitchSeenOnTimeStillStartsSideTwoByItself() {
        var s = Player.start(src, listOf(hold(1, perSide = true)), t0)
        s = Player.startTimer(s, t0)
        s = Player.tick(s, sec(30))
        // The foreground ticks see the switch end within a moment: side 2 runs from the switch's end.
        s = Player.tick(s, sec(35) + 250)
        assertEquals(sec(35), (s.phase as Phase.Timing).startedAt)
        s = Player.tick(s, sec(65))
        assertEquals(30, s.sets.single().holdSec)
    }

    @Test fun aPausedSwitchIsNotCaughtUp() {
        var s = Player.start(src, listOf(hold(1, perSide = true)), t0)
        s = Player.startTimer(s, t0)
        s = Player.tick(s, sec(30))
        s = Player.pauseRest(s, sec(32))
        s = Player.tick(s, sec(3600))
        assertEquals(3_000L, Player.restRemaining(s, sec(3600)))
        assertTrue(s.sets.isEmpty())
    }

    // ---- intervals ----

    @Test fun oneSidedIntervalAddsBothSides() {
        var s = Player.start(src, listOf(interval(1, sets = 1, work = 20, perSide = true)), t0)
        s = Player.startTimer(s, t0)
        s = Player.tick(s, sec(1000))
        assertEquals(40, s.sets.single().durationSec)
        assertEquals(Phase.Done, s.phase)
        assertEquals(sec(45), s.endedAt)
    }

    @Test fun pausedIntervalDoesNotRunInTheBackground() {
        var s = Player.start(src, listOf(interval(1, sets = 2)), t0)
        s = Player.startTimer(s, t0)
        s = Player.pauseTimer(s, sec(10))
        s = Player.tick(s, sec(5000))
        assertTrue(s.sets.isEmpty())
        s = Player.startTimer(s, sec(5000))
        s = Player.tick(s, sec(5020))
        assertEquals(30, s.sets.single().durationSec)
        assertEquals(sec(5020), s.sets.single().completedAt)
        // The rest before round 2 starts round 2 by itself.
        s = Player.tick(s, sec(5050))
        assertEquals(Phase.Timing(side = 0, startedAt = sec(5050)), s.phase)
    }

    @Test fun intervalWithNoRestRunsRoundsBackToBack() {
        var s = Player.start(src, listOf(interval(1, sets = 3, rest = 0)), t0)
        s = Player.startTimer(s, t0)
        s = Player.tick(s, sec(30))
        // No rest: the next round waits for Start (rest 0 means Ready, not auto-start).
        assertEquals(1, s.sets.size)
        assertEquals(Phase.Ready, s.phase)
    }

    @Test fun intervalFollowedByAnotherIntervalStartsItAfterTheRest() {
        var s = Player.start(src, listOf(interval(1, sets = 1), interval(2, sets = 1)), t0)
        s = Player.startTimer(s, t0)
        s = Player.tick(s, sec(200))
        assertEquals(2, s.sets.size)
        assertEquals(listOf(sec(30), sec(90)), s.sets.map { it.completedAt })
        assertEquals(Phase.Done, s.phase)
    }

    // ---- empty and huge ----

    @Test fun emptyQueueIsDoneAndSavesNoSets() {
        val s = Player.start(src, emptyList(), t0)
        assertEquals(Phase.Done, s.phase)
        assertNull(s.current)
        assertEquals(s, Player.logSet(s, sec(1)))
        assertEquals(s, Player.addSet(s))
        assertTrue(Player.toSession(s, "u", now = sec(1)).sets.isEmpty())
    }

    @Test fun skippingEveryMoveEndsWithNothingToSave() {
        var s = Player.start(src, listOf(strength(1), hold(2), interval(3)), t0)
        repeat(3) { s = Player.skipExercise(s, sec(it)) }
        assertEquals(Phase.Done, s.phase)
        assertTrue(s.allDone)
        assertEquals(0, s.totalSets)
        assertTrue(Player.toSession(s, "u", now = sec(9)).sets.isEmpty())
    }

    @Test fun buildCoercesZeroSetsAndNegativeRest() {
        val repo = TestContent.repo
        val item = ProgramItem("back_squat", sets = 0, reps = "5", restSec = -30)
        val e = PlayerEntries.build(listOf(item to repo.exercise("back_squat")!!), { emptyList() }, WeightUnit.KG, 2.5).single()
        assertEquals(1, e.sets)
        assertEquals(0, e.restSec)
    }

    @Test fun fiftyExerciseSessionRunsToTheEndInOrder() {
        val entries = (1..50).map { strength(it, sets = 3, rest = 60, kg = 20.0 + it) }
        var s = Player.start(src, entries, t0)
        var t = 0
        while (s.phase !is Phase.Done) {
            s = Player.logSet(s, sec(++t))
            s = Player.skipRest(s, sec(++t))
            require(t < 1000)
        }
        assertEquals(150, s.sets.size)
        assertEquals(150, s.totalSets)
        val session = Player.toSession(s, "big", now = sec(t))
        assertEquals((0 until 50).toList(), session.sets.map { it.order }.distinct())
        assertTrue(session.sets.groupBy { it.order }.values.all { sets -> sets.map { it.setIndex } == listOf(0, 1, 2) })
        // Saved state stays small enough for a SavedStateHandle bundle.
        val json = s.toJson()
        assertTrue("state JSON is ${json.length} chars", json.length < 100_000)
        assertEquals(s, Player.fromJson(json))
    }

    @Test fun fiftyIntervalsCatchUpAcrossSeveralTicksToTheSameEnd() {
        val entries = (1..50).map { interval(it, sets = 3, work = 20, rest = 10) }
        var s = Player.start(src, entries, t0)
        s = Player.startTimer(s, t0)
        val far = sec(100_000)
        // One tick has a step limit; ticks four times a second get there, and land on the same times.
        var ticks = 0
        while (s.phase !is Phase.Done && ticks < 10) { s = Player.tick(s, far); ticks++ }
        assertEquals(Phase.Done, s.phase)
        assertEquals(150, s.sets.size)
        // 150 blocks of 20 s with 149 rests of 10 s between them.
        assertEquals(sec(150 * 20 + 149 * 10), s.endedAt)
    }

    @Test fun moveAndAddSetOnFinishedSessionReopenOnlyWithAddSet() {
        var s = Player.start(src, listOf(strength(1, sets = 1), strength(2, sets = 1)), t0)
        s = Player.logSet(s, sec(1)); s = Player.skipRest(s, sec(2)); s = Player.logSet(s, sec(3))
        assertEquals(Phase.Done, s.phase)
        s = Player.move(s, 1, 0)
        assertEquals(Phase.Done, s.phase)
        s = Player.addSet(s, key = 1)
        assertEquals(Phase.Ready, s.phase)
        assertEquals(1, s.current!!.key)
        assertNull(s.endedAt)
    }

    @Test fun restoreAfterJsonWithUnknownFieldsAndRejectsGarbage() {
        val s = Player.logSet(Player.start(src, listOf(strength(1)), t0), sec(1))
        val withExtra = s.toJson().replaceFirst("{", "{\"futureField\":42,")
        assertEquals(s, Player.fromJson(withExtra))
        assertNull(Player.fromJson(""))
        assertNull(Player.fromJson("{\"phase\":{\"type\":\"warp\"}}"))
        assertNotNull(Player.fromJson(Player.start(src, emptyList(), t0).toJson()))
    }
}
