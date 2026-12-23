package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.Exporter
import app.klabs.kinetry.core.log.ImportResult
import app.klabs.kinetry.core.log.Importer
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.log.SetSource
import app.klabs.kinetry.core.log.WorkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Tester pass on guided mode G-A (wip/guided-tests): tries to break Auto/Ask/Manual across every kind of set,
 * the lead-in after process death or Home, pause/skip/+15 s, hands-free Done and GUIDED sets, the breath
 * pace and sound, and the EN/HI strings. A known bug is `@Ignore("BUG: …")`; each was run once un-ignored
 * and failed.
 */
class GuidedModeBreakTest {
    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Morning flow")

    private fun pose(key: Int, sec: Int = 30, rest: Int = 0, perSide: Boolean = false) =
        PlayerEntry(key, "tree_pose_$key", WorkKind.HOLD, sets = 1, holdSec = sec, perSide = perSide, restSec = rest, breathe = true)

    private fun plank(key: Int, sec: Int = 30, rest: Int = 0) =
        PlayerEntry(key, "plank_$key", WorkKind.HOLD, sets = 1, holdSec = sec, restSec = rest)

    private fun block(key: Int, sets: Int = 3, sec: Int = 20, rest: Int = 0) =
        PlayerEntry(key, "jumping_jack_$key", WorkKind.INTERVAL, sets = sets, holdSec = sec, restSec = rest)

    private fun reps(key: Int = 1, sets: Int = 3, weighted: Boolean = false, rest: Int = 60) = PlayerEntry(
        key, if (weighted) "bench_press_$key" else "push_up_$key", WorkKind.STRENGTH, sets = sets, repsMin = 8, repsMax = 10,
        restSec = rest, weighted = weighted, startWeightKg = if (weighted) 40.0 else null, startReps = 10,
    )

    /** Runs the player by the clock in 100 ms ticks from [from] until [until] or Done. */
    private fun run(s0: PlayerState, from: Long, until: Long): PlayerState {
        var s = s0
        var now = from
        while (now < until && s.phase != Phase.Done) {
            now += 100
            s = Player.tick(s, now)
        }
        return s
    }

    private fun run(s0: PlayerState, until: Long) = run(s0, s0.startedAt, until)

    // ---- Auto / Ask / Manual across kinds ----

    @Test fun bodyweightRepSetsWaitForDoneInEveryModeAndNeverLogByTimeout() {
        for (mode in SetAdvance.entries) {
            val s = Player.start(src, listOf(reps(rest = 0)), t0, advance = mode)
            val later = run(s, t0 + 60 * 60_000L)
            assertTrue("$mode: no rep set logs by itself (D2 b)", later.sets.isEmpty())
            assertEquals(Phase.Ready, later.phase)
        }
    }

    @Test fun intervalBlocksWithNoRestAutoStartInAutoOnlyAndRunToTheEnd() {
        val auto = Player.start(src, listOf(block(1, sets = 3, rest = 0)), t0, advance = SetAdvance.AUTO)
        assertNotNull(auto.readyAt)
        val end = run(auto, t0 + 10 * 60_000L)
        assertEquals("all three blocks ran with no touch", Phase.Done, end.phase)
        assertEquals(3, end.sets.size)
        assertTrue(end.sets.all { it.durationSec == 20 && it.source == SetSource.MANUAL })

        for (mode in listOf(SetAdvance.ASK, SetAdvance.MANUAL)) {
            val s = Player.start(src, listOf(block(1, sets = 3, rest = 0)), t0, advance = mode)
            assertEquals("$mode waits", Phase.Ready, run(s, t0 + 10 * 60_000L).phase)
        }
    }

    @Test fun eachBlockAfterTheFirstGetsItsOwnLeadInWhenThereIsNoRest() {
        var s = Player.start(src, listOf(block(1, sets = 2, sec = 20, rest = 0)), t0, advance = SetAdvance.AUTO)
        val first = s.readyAt!!
        s = run(s, first + 20_000 + 50)
        assertEquals(1, s.sets.size)
        assertEquals(Phase.Ready, s.phase)
        // The second block starts after a fresh lead-in from the first's end, never at once.
        assertEquals(first + 20_000 + Player.LEAD_IN_MS, s.readyAt)
    }

    @Test fun askNeedsOneDonePerPoseAndEachDoneGivesALeadIn() {
        val flow = (1..3).map { pose(it) }
        var s = Player.start(src, flow, t0, advance = SetAdvance.ASK)
        var now = t0
        for (i in 0 until 3) {
            assertNull("pose $i waits for Done", s.readyAt)
            now += 2_000
            s = Player.done(s, now)
            assertEquals(now + Player.LEAD_IN_MS, s.readyAt)
            // A second Done during the lead-in changes nothing.
            assertEquals(s, Player.done(s, now + 1_000))
            now += Player.LEAD_IN_MS + 30_000 + 200
            s = run(s, now - Player.LEAD_IN_MS - 30_000 - 200, now)
        }
        assertEquals(Phase.Done, s.phase)
        assertEquals(3, s.sets.size)
    }

    @Test fun manualIsTodaysPlayerForEveryKind() {
        val all = listOf(pose(1), plank(2), block(3), reps(4))
        val s = Player.start(src, all, t0)
        assertNull(s.guide)
        assertNull(s.readyAt)
        assertEquals(Phase.Ready, run(s, t0 + 30 * 60_000L).phase)
        assertTrue(run(s, t0 + 30 * 60_000L).sets.isEmpty())
    }

    @Test fun aMixedWorkoutInAutoNeedsADoneOnlyForTheRepSet() {
        val w = listOf(pose(1), reps(2, sets = 1, rest = 30), plank(3))
        var s = Player.start(src, w, t0, advance = SetAdvance.AUTO)
        s = run(s, t0 + Player.FIRST_LEAD_IN_MS + 30_000 + 100)
        assertEquals(1, s.cursor)
        assertEquals("the rep set waits", Phase.Ready, run(s, t0 + 5 * 60_000L).phase)
        val doneAt = s.readyAt!! + 20_000
        s = Player.done(s, doneAt)
        assertEquals(SetSource.GUIDED, s.sets.last().source)
        assertTrue("its rest runs", s.phase is Phase.Resting)
        // The plank starts by itself when the rest ends (the rest's countdown is its lead-in).
        s = run(s, doneAt, doneAt + 30_000 + 100)
        assertTrue(s.phase is Phase.Timing)
        assertEquals(2, s.cursor)
        s = run(s, doneAt + 30_000 + 100, doneAt + 30_000 + 30_000 + 200)
        assertEquals(Phase.Done, s.phase)
        assertEquals(listOf(SetSource.MANUAL, SetSource.GUIDED, SetSource.MANUAL), s.sets.map { it.source })
    }

    @Test fun aCameraSetIsLoggedAsCameraNotGuidedInAutoAndTheNextMoveStillGetsItsLeadIn() {
        val w = listOf(reps(1, sets = 1, rest = 0), pose(2))
        var s = Player.start(src, w, t0, advance = SetAdvance.AUTO)
        val at = s.readyAt!! + 25_000
        s = Player.logCameraSet(s, at, CameraSet(reps = 7, flaggedReps = 1))
        assertEquals(SetSource.CAMERA, s.sets.single().source)
        assertEquals(7, s.sets.single().reps)
        assertEquals(at + Player.LEAD_IN_MS, s.readyAt)
    }

    @Ignore("BUG: a camera set logged after the coach closes (ON_STOP held the guide) leaves it held, so in Auto the next move never starts by itself")
    @Test fun aCameraSetHandedBackResumesTheGuide() {
        val w = listOf(reps(1, sets = 1, rest = 0), pose(2))
        var s = Player.start(src, w, t0, advance = SetAdvance.AUTO)
        // Opening the camera coach stops the player's screen: PlayerRoute calls vm.background() = Player.hold.
        s = Player.hold(s)
        val at = s.readyAt ?: (t0 + 30_000)
        s = Player.logCameraSet(s, at, CameraSet(reps = 10, flaggedReps = 0))
        assertFalse("the user just finished a set at the phone, like a tap on Log set", s.guide!!.held)
        assertEquals(at + Player.LEAD_IN_MS, s.readyAt)
    }

    // ---- Auto-start with restSec 0 ----

    @Test fun aHoldAfterARepSetWithNoRestGetsALeadInAndItsTimerStartsExactlyAtItsEnd() {
        val w = listOf(reps(1, sets = 1, rest = 0), plank(2, sec = 40))
        var s = Player.start(src, w, t0, advance = SetAdvance.AUTO)
        val doneAt = s.readyAt!! + 20_000
        s = Player.done(s, doneAt)
        assertEquals(1, s.cursor)
        assertEquals(doneAt + Player.LEAD_IN_MS, s.readyAt)
        // A tick that comes late (a slow frame) still starts the timer on the clock, at the lead-in's end.
        s = Player.tick(s, doneAt + Player.LEAD_IN_MS + 700)
        val p = s.phase as Phase.Timing
        assertEquals(doneAt + Player.LEAD_IN_MS, p.startedAt)
        assertEquals(700L, Player.timerElapsed(s, doneAt + Player.LEAD_IN_MS + 700))
    }

    @Test fun noLeadInIsShorterThanTheCountdown() {
        for (k in listOf(pose(1), block(1), reps(1))) {
            val s = Player.start(src, listOf(k, pose(2)), t0, advance = SetAdvance.AUTO)
            val g = s.guide!!
            if (s.readyAt != null && k.kind != WorkKind.STRENGTH) assertTrue("${k.kind}", g.leadIn && s.readyAt!! - g.since!! >= Player.COUNTDOWN_MS)
        }
    }

    // ---- Process death / Home mid-lead-in ----

    @Test fun homeMidLeadInStartsNothingEvenHoursLaterAndSurvivesTheDraft() {
        val s = Player.start(src, listOf(pose(1), pose(2)), t0, advance = SetAdvance.AUTO)
        val home = Player.hold(s)
        assertNull(home.readyAt)
        val back = Player.fromJson(home.toJson())!!
        assertEquals(home, back)
        assertTrue(back.guide!!.held)
        val later = run(back, t0 + 3 * 3_600_000L)
        assertEquals(Phase.Ready, later.phase)
        assertTrue(later.sets.isEmpty())
        assertEquals("restored twice is the same", Player.restored(back), Player.restored(Player.restored(back)))
        assertTrue(PlayerCuePlan.plan(later, t0 + 3 * 3_600_000L, VoiceDetail.GUIDED, guide = GuideOptions()).none { it.sound == CueSound.GO })
    }

    @Test fun aDraftRestoredDuringARestNeverStartsTheNextHold() {
        var s = Player.start(src, listOf(pose(1, rest = 20), pose(2)), t0, advance = SetAdvance.AUTO)
        s = run(s, t0 + Player.FIRST_LEAD_IN_MS + 30_000 + 100)
        assertTrue(s.phase is Phase.Resting)
        val restored = Player.restored(Player.fromJson(s.toJson())!!)
        val later = run(restored, t0 + Player.FIRST_LEAD_IN_MS + 30_000 + 100, t0 + 30 * 60_000L)
        assertEquals(Phase.Ready, later.phase)
        assertEquals(1, later.cursor)
        assertNull(later.readyAt)
        assertEquals(1, later.sets.size)
    }

    @Test fun aDraftRestoredDuringAHoldFinishesThatHoldButStartsNothingAfter() {
        var s = Player.start(src, listOf(pose(1), pose(2)), t0, advance = SetAdvance.AUTO)
        s = run(s, t0 + Player.FIRST_LEAD_IN_MS + 5_000)
        assertTrue(s.phase is Phase.Timing)
        val restored = Player.restored(Player.fromJson(s.toJson())!!)
        val later = run(restored, t0 + Player.FIRST_LEAD_IN_MS + 5_000, t0 + 30 * 60_000L)
        assertEquals(1, later.sets.size)
        assertEquals(Phase.Ready, later.phase)
        assertNull(later.readyAt)
    }

    @Test fun theFirstDoneAfterARestoreResumesAndLogsNothing() {
        val s = Player.restored(Player.start(src, listOf(reps(weighted = true)), t0, advance = SetAdvance.ASK))
        val d = Player.done(s, t0 + 60_000)
        assertTrue(d.sets.isEmpty())
        assertFalse(d.guide!!.held)
        // Then a Done within the 2 s guard of the fresh anchor is still a stray tap.
        assertTrue(Player.done(d, t0 + 60_500).sets.isEmpty())
    }

    // ---- Pause / skip / +15 s ----

    @Test fun pauseDuringALeadInHoldsAndResumeGivesAFullFreshLeadIn() {
        val s = Player.start(src, listOf(pose(1), pose(2)), t0, advance = SetAdvance.AUTO)
        val paused = Player.togglePause(s, t0 + 10_000)
        assertTrue(paused.guide!!.held)
        assertNull(paused.readyAt)
        assertEquals(Phase.Ready, run(paused, t0 + 10 * 60_000L).phase)
        val resumed = Player.togglePause(paused, t0 + 60_000)
        assertEquals(t0 + 60_000 + Player.LEAD_IN_MS, resumed.readyAt)
    }

    @Ignore("BUG: in Ask, the 1 s hold meant as Pause starts the waiting hold's lead-in (togglePause calls resumeGuide when readyAt is null)")
    @Test fun inAskALongPressOnAWaitingHoldDoesNotStartIt() {
        val s = Player.start(src, listOf(pose(1)), t0, advance = SetAdvance.ASK)
        assertNull(s.readyAt)
        val pressed = Player.togglePause(s, t0 + 5_000)
        assertNull("Pause must not start a countdown; Done does", pressed.readyAt)
        assertEquals(Phase.Ready, run(pressed, t0 + 5 * 60_000L).phase)
    }

    @Ignore("BUG: in Auto, Skip rest before a hold starts the hold's timer at once, with no 3-2-1 lead-in to get into the pose")
    @Test fun skippingARestBeforeAHoldInAutoStillGivesALeadIn() {
        var s = Player.start(src, listOf(pose(1, rest = 60), pose(2)), t0, advance = SetAdvance.AUTO)
        s = run(s, t0 + Player.FIRST_LEAD_IN_MS + 30_000 + 100)
        assertTrue(s.phase is Phase.Resting)
        val skipAt = t0 + Player.FIRST_LEAD_IN_MS + 30_000 + 5_000
        val skipped = Player.skipRest(s, skipAt)
        assertEquals(Phase.Ready, skipped.phase)
        assertTrue((skipped.readyAt ?: 0) >= skipAt + Player.COUNTDOWN_MS)
    }

    @Test fun plusFifteenOnARestMovesTheAutoStartWithIt() {
        var s = Player.start(src, listOf(pose(1, rest = 20), pose(2)), t0, advance = SetAdvance.AUTO)
        val restAt = t0 + Player.FIRST_LEAD_IN_MS + 30_000 + 100
        s = run(s, restAt)
        val r = s.phase as Phase.Resting
        s = Player.adjustRest(s, 15, restAt)
        assertEquals("not at the old end", Phase.Resting::class, run(s, restAt, r.endsAt + 500).phase::class)
        val started = run(s, restAt, r.endsAt + 15_000 + 200)
        assertTrue(started.phase is Phase.Timing)
        assertEquals(r.endsAt + 15_000, (started.phase as Phase.Timing).startedAt)
    }

    @Test fun aPausedRestDoesNotRunOutAndTheHoldStartsAfterItResumes() {
        var s = Player.start(src, listOf(pose(1, rest = 20), pose(2)), t0, advance = SetAdvance.AUTO)
        val restAt = t0 + Player.FIRST_LEAD_IN_MS + 30_000 + 100
        s = run(s, restAt)
        s = Player.pauseRest(s, restAt + 5_000)
        s = run(s, restAt + 5_000, restAt + 10 * 60_000L)
        assertTrue("still resting while paused", s.phase is Phase.Resting)
        val back = restAt + 10 * 60_000L
        s = Player.resumeRest(s, back)
        val started = run(s, back, back + 15_000 + 200)
        assertTrue(started.phase is Phase.Timing)
    }

    @Test fun aPausedHoldGetsNoBedAndTheBedComesBackOnResume() {
        var s = Player.start(src, listOf(pose(1, sec = 120)), t0, advance = SetAdvance.AUTO)
        s = run(s, t0 + Player.FIRST_LEAD_IN_MS + 20_000)
        assertNotNull(PlayerCuePlan.bed(s, BreathStyle.AIR, BreathPace.DEFAULT, spoken = true))
        val paused = Player.togglePause(s, t0 + Player.FIRST_LEAD_IN_MS + 20_000)
        assertNull(PlayerCuePlan.bed(paused, BreathStyle.AIR, BreathPace.DEFAULT, spoken = true))
        val resumed = Player.togglePause(paused, t0 + Player.FIRST_LEAD_IN_MS + 50_000)
        val bed = PlayerCuePlan.bed(resumed, BreathStyle.AIR, BreathPace.DEFAULT, spoken = true)!!
        // The hold's clock didn't run while paused: the bed's zero moved by the 30 s pause.
        assertEquals(t0 + Player.FIRST_LEAD_IN_MS + 30_000, bed.zeroMs)
    }

    // ---- Hands-free Done and GUIDED sets ----

    @Test fun theEarlyTapGuardIsExactlyTwoSecondsAfterTheAnchor() {
        val s = Player.start(src, listOf(reps(weighted = true)), t0, advance = SetAdvance.AUTO)
        val a = s.readyAt!!
        assertTrue(Player.done(s, a + Player.EARLY_DONE_MS - 1).sets.isEmpty())
        assertEquals(1, Player.done(s, a + Player.EARLY_DONE_MS).sets.size)
        // After a rest the anchor is the rest's end.
        var r = Player.done(s, a + 30_000)
        val rest = r.phase as Phase.Resting
        r = Player.tick(r, rest.endsAt)
        assertEquals(rest.endsAt, r.readyAt)
        assertTrue(Player.done(r, rest.endsAt + 500).sets.size == 1)
    }

    @Test fun doneLogsWhatTheStepperShowsNotThePlan() {
        var s = Player.start(src, listOf(reps(weighted = true)), t0, advance = SetAdvance.ASK)
        s = Player.setReps(s, 7)
        s = Player.setWeight(s, 37.5)
        val logged = Player.done(s, s.readyAt!! + 30_000).sets.single()
        assertEquals(7, logged.reps)
        assertEquals(37.5, logged.weightKg!!, 0.0)
        assertEquals(SetSource.GUIDED, logged.source)
    }

    @Test fun doneDuringARunningHoldOrInAutoRestIsIgnored() {
        var s = Player.start(src, listOf(pose(1, rest = 30), pose(2)), t0, advance = SetAdvance.AUTO)
        s = run(s, t0 + Player.FIRST_LEAD_IN_MS + 5_000)
        assertEquals(s, Player.done(s, t0 + Player.FIRST_LEAD_IN_MS + 5_000))
        s = run(s, t0 + Player.FIRST_LEAD_IN_MS + 5_000, t0 + Player.FIRST_LEAD_IN_MS + 31_000)
        assertTrue(s.phase is Phase.Resting)
        assertEquals(s, Player.done(s, t0 + Player.FIRST_LEAD_IN_MS + 31_000))
    }

    @Test fun inAskDoneInASideSwitchIsNotASkip() {
        var s = Player.start(src, listOf(pose(1, perSide = true)), t0, advance = SetAdvance.ASK)
        s = Player.done(s, t0 + 1_000)
        s = run(s, t0 + 1_000 + Player.LEAD_IN_MS + 30_000 + 100)
        val p = s.phase as Phase.Resting
        assertTrue(p.switchSide)
        assertEquals(s, Player.done(s, t0 + 1_000 + Player.LEAD_IN_MS + 30_000 + 200))
    }

    @Test fun editedAndDeletedGuidedSetsKeepTheirPlaceAndSource() {
        var s = Player.start(src, listOf(reps(sets = 3, weighted = true, rest = 0)), t0, advance = SetAdvance.ASK)
        repeat(3) { s = Player.done(s, s.readyAt!! + 30_000) }
        assertEquals(Phase.Done, s.phase)
        val second = s.sets[1]
        val edited = Player.editSet(s, second.id, 35.0, 6, null, null)
        assertEquals(6, edited.sets[1].reps)
        assertEquals(SetSource.GUIDED, edited.sets[1].source)
        val deleted = Player.deleteSet(edited, second.id)
        assertEquals(listOf(0, 1), deleted.sets.map { it.setIndex })
        val undone = Player.restoreSet(deleted, edited.sets[1])
        // Back in its place by set number (the list order is the log order; screens sort by set number).
        assertEquals(edited.sets.map { Triple(it.id, it.setIndex, it.source) }, undone.sets.sortedBy { it.setIndex }.map { Triple(it.id, it.setIndex, it.source) })
    }

    @Test fun guidedSetsSurviveTheSessionAndTheBackupRoundTrip() {
        var s = Player.start(src, listOf(reps(sets = 2, weighted = true, rest = 0), pose(2)), t0, advance = SetAdvance.AUTO)
        repeat(2) { s = Player.done(s, s.readyAt!! + 30_000) }
        s = run(s, s.readyAt!! + 30_000 + 200)
        assertEquals(Phase.Done, s.phase)
        val session = Player.toSession(s, "u1", now = s.endedAt!!)
        assertEquals(listOf(SetSource.GUIDED, SetSource.GUIDED, SetSource.MANUAL), session.sets.map { it.source })
        val text = Exporter.toJson(ExportFile(exportedAt = 1, sessions = listOf(session)))
        val back = (Importer.parse(text, now = s.endedAt!!) as ImportResult.Ok).file.sessions.single()
        assertEquals(session.sets.map { it.source }, back.sets.map { it.source })
        // Older files without a source still read as manual.
        val noSource = text.replace(Regex("""\s*"source"\s*:\s*"(manual|guided|camera)"\s*,"""), "")
            .replace(Regex(""",\s*"source"\s*:\s*"(manual|guided|camera)""""), "")
        assertFalse(noSource, noSource.contains("\"guided\""))
        val old = Importer.parse(noSource, now = s.endedAt!!)
        assertTrue("$old", old is ImportResult.Ok)
        assertTrue((old as ImportResult.Ok).file.sessions.single().sets.all { it.source == SetSource.MANUAL })
    }

    @Test fun switchingToManualMidLeadInStopsTheCountdownAndAutoAgainWaitsForResume() {
        val s = Player.start(src, listOf(pose(1)), t0, advance = SetAdvance.AUTO)
        val manual = Player.withAdvance(s, SetAdvance.MANUAL)
        assertNull(manual.readyAt)
        assertEquals(Phase.Ready, run(manual, t0 + 5 * 60_000L).phase)
        val auto = Player.withAdvance(manual, SetAdvance.AUTO)
        assertNull("held until the user resumes", auto.readyAt)
        val ask = Player.withAdvance(s, SetAdvance.ASK)
        assertEquals(SetAdvance.ASK, ask.advance)
    }

    // ---- Breath pace, bed and sound ----

    @Test fun customPacesClampSnapAndNeverPassTheCycleCap() {
        assertEquals(BreathPace(3_000, 3_000), BreathPace.of(0, 0))
        assertEquals(BreathPace(3_000, 3_000), BreathPace.of(-5_000, -1))
        assertEquals(BreathPace(8_000, 8_000), BreathPace.of(Long.MAX_VALUE / 4, Long.MAX_VALUE / 4))
        assertEquals(BreathPace(3_000, 10_000), BreathPace.of(3_000, 99_000))
        assertEquals(BreathPace(4_500, 6_000), BreathPace.of(4_300, 6_200))
        for (bad in listOf(null, "", "/", "4000", "4000/", "a/b", "4000/6000/1", "-1/-1", "99999999999999999999/1")) {
            val p = BreathPace.decode(bad)
            assertTrue("$bad → $p", p.inMs in BreathPace.MIN_IN_MS..BreathPace.MAX_IN_MS && p.cycleMs <= BreathPace.MAX_CYCLE_MS)
        }
        for (i in 0L..20_000L step 250) for (o in 0L..20_000L step 250) {
            val p = BreathPace.of(i, o)
            assertTrue(p.cycleMs <= BreathPace.MAX_CYCLE_MS && p.outMs >= BreathPace.MIN_OUT_MS && p.inMs % 500 == 0L && p.outMs % 500 == 0L)
        }
    }

    @Test fun aVeryShortHoldGetsNoBedAndALongOneStopsThreeSecondsBeforeTheEnd() {
        for (sec in listOf(1, 3, 5, 8)) {
            var s = Player.start(src, listOf(pose(1, sec = sec)), t0, advance = SetAdvance.AUTO)
            s = run(s, s.readyAt!! + 50)
            val bed = PlayerCuePlan.bed(s, BreathStyle.AIR, BreathPace.DEFAULT, spoken = true) ?: continue
            for (at in bed.zeroMs until bed.zeroMs + sec * 1000L step 50) {
                assertNull("$sec s hold at ${at - bed.zeroMs}", bed.phaseAt(at))
            }
        }
        var s = Player.start(src, listOf(pose(1, sec = 60)), t0, advance = SetAdvance.AUTO)
        s = run(s, s.readyAt!! + 50)
        val bed = PlayerCuePlan.bed(s, BreathStyle.AIR, BreathPace.DEFAULT, spoken = true)!!
        assertNull(bed.phaseAt(bed.zeroMs + 57_000))
        assertNotNull(bed.phaseAt(bed.zeroMs + 56_900))
    }

    @Test fun aPaceChangeMidHoldGivesANewBedOnTheSameHoldClock() {
        var s = Player.start(src, listOf(pose(1, sec = 120)), t0, advance = SetAdvance.AUTO)
        s = run(s, s.readyAt!! + 30_000)
        val a = PlayerCuePlan.bed(s, BreathStyle.AIR, BreathPace.DEFAULT, spoken = true)!!
        val b = PlayerCuePlan.bed(s, BreathStyle.AIR, BreathPace(5_000, 5_000), spoken = true)!!
        assertEquals(a.zeroMs, b.zeroMs)
        assertEquals(a.startMs, b.startMs)
        val at = a.zeroMs + a.startMs + 23_000
        assertEquals(3_000L, a.phaseAt(at))
        assertEquals(3_000L, b.phaseAt(at))
        assertEquals(3_000L, b.phaseAt(at + 10_000))
        // Bell and Off never make a bed; Auto resolves before it gets here.
        assertNull(PlayerCuePlan.bed(s, BreathStyle.BELL, BreathPace.DEFAULT, spoken = true))
        assertNull(PlayerCuePlan.bed(s, BreathStyle.OFF, BreathPace.DEFAULT, spoken = true))
    }

    @Test fun plankAndRepSetsNeverGetABed() {
        var s = Player.start(src, listOf(plank(1, sec = 60)), t0, advance = SetAdvance.AUTO)
        s = run(s, s.readyAt!! + 20_000)
        assertTrue(s.phase is Phase.Timing)
        assertNull(PlayerCuePlan.bed(s, BreathStyle.AIR, BreathPace.DEFAULT, spoken = true))
    }

    @Test fun everyRateAndExtremePaceRendersCleanly() {
        for (rate in listOf(8_000, 16_000, 22_050, 44_100, 48_000, 96_000)) {
            for (p in listOf(BreathPace(3_000, 3_000), BreathPace(8_000, 8_000), BreathPace(3_000, 10_000))) {
                for (style in listOf(BreathStyle.AIR, BreathStyle.AIR_TONE)) {
                    val pcm = BreathSynth.render(p, style, rate)
                    assertEquals("$rate $p", BreathSynth.samples(p.cycleMs, rate), pcm.size)
                    val x = BreathSynth.toDouble(pcm)
                    assertTrue("$rate $p $style no NaN/silence", x.any { it != 0.0 })
                    val peak = x.maxOf { kotlin.math.abs(it) }
                    assertTrue("$rate $p $style peak", peak <= 0.892)
                    val turn = BreathSynth.samples(p.inMs, rate)
                    assertTrue("$rate $p $style turn", kotlin.math.abs(x[turn]) < 0.001 && kotlin.math.abs(x[0]) < 0.001)
                }
            }
        }
    }

    @Test fun aSeedChangesTheNoiseButNotTheLevel() {
        val a = BreathSynth.toDouble(BreathSynth.render(BreathPace.DEFAULT, BreathStyle.AIR, 48_000, seed = 1))
        val b = BreathSynth.toDouble(BreathSynth.render(BreathPace.DEFAULT, BreathStyle.AIR, 48_000, seed = 7))
        assertFalse(a.contentEquals(b))
        val la = 20 * kotlin.math.log10(BreathSynth.loudestRms(a, 48_000))
        val lb = 20 * kotlin.math.log10(BreathSynth.loudestRms(b, 48_000))
        assertEquals(la, lb, 0.5)
    }

    /** Share of the power in [lo, hi] Hz of [x] from [from], over [n] samples (a plain DFT, Hann window). */
    private fun bandShare(x: DoubleArray, from: Int, n: Int, rate: Int, lo: Double, hi: Double): Double {
        val w = DoubleArray(n) { x[from + it] * (0.5 - 0.5 * cos(2 * PI * it / (n - 1))) }
        var band = 0.0
        var total = 0.0
        for (k in 1 until n / 2) {
            val f = k.toDouble() * rate / n
            if (f > 4_000) break
            var re = 0.0
            var im = 0.0
            for (i in 0 until n) { val a = 2 * PI * k * i / n; re += w[i] * cos(a); im -= w[i] * sin(a) }
            val pw = re * re + im * im
            total += pw
            if (f in lo..hi) band += pw
        }
        return band / total
    }

    @Ignore("BUG: Air + tone's tone is about +1 dB above the noise, not the documented −12 dB under it (a whistle on every phone speaker)")
    @Test fun airPlusToneHasTheToneWellUnderTheAir() {
        val rate = 8_000 // the tone (≈ 830 Hz at 80 % of the inhale) and the noise both sit well under 4 kHz
        val pace = BreathPace.DEFAULT
        val x = BreathSynth.toDouble(BreathSynth.render(pace, BreathStyle.AIR_TONE, rate))
        // 80–85 % of the inhale: the level is flat and the tone sits near 659.26 × (4/3)^0.82 ≈ 835 Hz.
        val from = (pace.inMs * 0.80 * rate / 1000).toInt()
        val share = bandShare(x, from, 400, rate, 800.0, 870.0)
        assertTrue("tone band holds ${"%.0f".format(share * 100)} % of the power", share < 0.15)
    }

    @Ignore("BUG: one 16 s cycle takes ~75–110 ms on a desktop JVM, ~0.4–1 s on a low-end phone, and it is rendered on the audio thread")
    @Test fun theLongestCycleRendersWithinALowEndPhoneBudget() {
        repeat(3) { BreathSynth.render(BreathPace.DEFAULT, BreathStyle.AIR_TONE, 48_000, seed = it.toLong() + 2) }
        val best = (1..3).minOf {
            val t = System.nanoTime()
            BreathSynth.render(BreathPace.of(8_000, 8_000), BreathStyle.AIR_TONE, 48_000)
            (System.nanoTime() - t) / 1_000_000
        }
        // 150 ms on the 2 GB reference phone (critique acceptance 4) is about 30 ms on a desktop JVM.
        assertTrue("best of 3: $best ms", best <= 30)
    }

    // ---- EN/HI strings ----

    private fun guideStrings(dir: String): Map<String, String> {
        val f = File(System.getProperty("kinetry.res"), "$dir/strings_guide.xml")
        val re = Regex("""<string name="([a-z0-9_]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        return re.findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2] }
    }

    private fun allStrings(dir: String): Map<String, String> {
        val d = File(System.getProperty("kinetry.res"), dir)
        val re = Regex("""<string name="([a-z0-9_]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        return d.listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }!!
            .flatMap { re.findAll(it.readText()).map { m -> m.groupValues[1] to m.groupValues[2] }.toList() }.toMap()
    }

    @Test fun everyGuidedModeStringHasAHindiTwinWithTheSameArguments() {
        val en = guideStrings("values")
        val hi = guideStrings("values-hi")
        assertEquals(en.keys, hi.keys)
        val args = Regex("""%(\d\$)?[sd]""")
        for ((k, v) in en) {
            assertEquals(k, args.findAll(v).map { it.value }.toList().sorted(), args.findAll(hi[k]!!).map { it.value }.toList().sorted())
            assertTrue("$k is blank in Hindi", hi[k]!!.isNotBlank())
            assertFalse("$k is untranslated", hi[k] == v && v.any { it.isLetter() } && k !in setOf("breath_pace_value"))
        }
    }

    @Test fun hindiGuidedModeStringsUseNoFirstPersonVerbs() {
        val bad = listOf("मैं", "हूँ", "हूं", "ूँगा", "ूँगी", "ूंगा", "ूंगी")
        for ((k, v) in guideStrings("values-hi")) for (w in bad) assertFalse("$k has $w: $v", v.contains(w))
    }

    @Ignore("BUG: finish_guided_reps is a plain \"%d reps\" string: a 1-rep set reads \"1 reps\" on the finish sheet")
    @Test fun theFinishSheetRepCountIsAPlural() {
        val xml = File(System.getProperty("kinetry.res"), "values/strings_guide.xml").readText()
        assertTrue(Regex("""<plurals name="finish_guided_reps"""").containsMatchIn(xml))
    }

    @Ignore("BUG: the picker's \"Change it in Settings…\" path doesn't name the real screens (HI reads \"सेटिंग्स, आवाज़, और\" = \"settings, voice, and\")")
    @Test fun thePickerPointsToTheSettingsAsTheyAreNamed() {
        for (dir in listOf("values", "values-hi")) {
            val s = allStrings(dir)
            val path = s.getValue("hf_pick_sub")
            val more = s.entries.firstOrNull { it.key == "settings_sound_more" || it.key == "sound_more_title" }?.value
            assertNotNull("$dir: the More sheet's title string", more)
            assertTrue("$dir: \"$path\" names \"$more\"", path.contains(more!!))
        }
    }

    @Ignore("BUG: Hindi pace steppers show \"%s से.\", an abbreviation that reads as \"from\"; use सेकंड")
    @Test fun hindiPaceSecondsAreSpelledOut() {
        assertFalse(guideStrings("values-hi").getValue("breath_pace_secs").contains("से."))
    }
}
