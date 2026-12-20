package app.klabs.kinetry.ui.player

import androidx.lifecycle.SavedStateHandle
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.log.CustomPlanData
import app.klabs.kinetry.core.log.CustomPlans
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.data.RestAlerts
import app.klabs.kinetry.data.RestInfo
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** Tester's M2 cases for the player's ViewModel: taps, rest alerts, background, restore and saving. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerViewModelEdgeTest {
    private val t0 = TestData.wednesday.atTime(18, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private var now = t0
    private var settings = TestData.fresh
    private lateinit var db: KinetryDatabase
    private lateinit var log: TrainingRepository
    private val alerts = mutableListOf<String>()

    private val recorder = object : RestAlerts {
        override fun restStarted(info: RestInfo) { alerts += "start:${info.nextName}:${info.nextSet}/${info.nextSets}:${info.endsAt - now}" }
        override fun restEnded() { alerts += "end" }
    }

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        log = TrainingRepository(db)
    }

    @After fun close() = db.close()

    private fun vm(launch: PlayerLaunch, handle: SavedStateHandle = SavedStateHandle()): PlayerViewModel {
        val deps = PlayerDeps(
            TestData.repo, log, settings = { settings }, updateSettings = { f -> settings = f(settings) },
            alerts = recorder, clock = { now }, zone = ZoneOffset.UTC, autoTick = false,
        )
        return PlayerViewModel(handle, launch, deps, autoLoad = false).also { runBlocking { it.load() } }
    }

    /** Waits for the background draft writer. */
    private fun eventually(timeoutMs: Long = 3_000, check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (check()) return true
            Thread.sleep(20)
        }
        return check()
    }

    private val squatDay = PlayerLaunch.PlanDay("beginner_barbell_linear", 0)

    private fun customLaunch(vararg items: ProgramItem): PlayerLaunch {
        val id = runBlocking { log.saveCustomPlan(CustomPlanData(name = "Custom", days = listOf(ProgramDay("Day A", items = items.toList()))), 1) }
        return PlayerLaunch.PlanDay(CustomPlans.programId(id), 0)
    }

    // ---- taps ----

    @Test fun doubleTapOnLogSetLogsOnceWhenARestFollows() {
        val vm = vm(squatDay)
        vm.logSet()
        now += 150
        vm.logSet()
        assertEquals(1, vm.state.value!!.sets.size)
    }

    @Test fun customPlanDayRunsFromTheDatabase() {
        val vm = vm(customLaunch(ProgramItem("back_squat", 2, reps = "5", restSec = 60), ProgramItem("plank", 1, holdSec = 20, restSec = 0)))
        val s = vm.state.value!!
        assertEquals(listOf("back_squat", "plank"), s.entries.map { it.exerciseId })
        assertEquals("Custom · Day A", s.source.title)
        assertTrue(s.source.planId!!.startsWith(CustomPlans.PREFIX))
    }

    /** With no rest after a set the Log set button stays where it was, so a quick second tap logs again. */
    @Ignore("BUG: a second tap on Log set 150 ms later logs another set when the move has no rest (custom plans allow rest 0)")
    @Test fun doubleTapOnLogSetWithNoRestLogsOnce() {
        val vm = vm(customLaunch(ProgramItem("back_squat", 3, reps = "5", restSec = 0)))
        vm.logSet()
        now += 150
        vm.logSet()
        assertEquals(1, vm.state.value!!.sets.size)
    }

    // ---- rest timer and alerts ----

    @Test fun restPlusMinusSkipAndFinishDuringRestTellTheNotification() {
        val vm = vm(squatDay)
        vm.setWeight(60.0); vm.setReps(5)
        vm.logSet()
        assertEquals("start:Barbell back squat:2/3:180000", alerts.last())
        vm.adjustRest(15)
        assertEquals("start:Barbell back squat:2/3:195000", alerts.last())
        vm.adjustRest(-15); vm.adjustRest(-15)
        assertEquals("start:Barbell back squat:2/3:165000", alerts.last())
        vm.skipRest()
        assertEquals("end", alerts.last())
        assertEquals(Phase.Ready, vm.state.value!!.phase)
        // −15 past the end ends the rest too.
        vm.logSet()
        repeat(20) { vm.adjustRest(-15) }
        assertEquals("end", alerts.last())
        assertEquals(Phase.Ready, vm.state.value!!.phase)
        // Finish in the middle of a rest.
        vm.logSet()
        assertTrue(alerts.last().startsWith("start:"))
        vm.finish()
        assertEquals("end", alerts.last())
        assertTrue(vm.state.value!!.phase is Phase.Done)
    }

    @Test fun skipMoveAndJumpDuringRestEndTheAlert() {
        val vm = vm(squatDay)
        vm.logSet()
        vm.skipExercise()
        assertEquals("end", alerts.last())
        vm.logSet()
        assertTrue(alerts.last().startsWith("start:"))
        vm.jumpTo(0)
        assertEquals("end", alerts.last())
    }

    @Ignore("BUG: Add set during a rest leaves the notification on the old count (set 2 of 3, not of 4)")
    @Test fun addSetDuringRestUpdatesTheSetCountInTheNotification() {
        val vm = vm(squatDay)
        vm.logSet()
        assertTrue(alerts.last().contains(":2/3:"))
        vm.addSet()
        assertEquals(4, vm.state.value!!.current!!.sets)
        assertTrue("last alert ${alerts.last()}", alerts.last().contains(":2/4:"))
    }

    @Test fun sideSwitchDoesNotPostARestAlert() {
        val vm = vm(PlayerLaunch.Single("tree_pose"))
        assertTrue(vm.state.value!!.current!!.perSide)
        vm.startTimer()
        now += 30_000
        vm.tick()
        assertTrue((vm.state.value!!.phase as Phase.Resting).switchSide)
        assertTrue(alerts.none { it.startsWith("start:") })
    }

    // ---- background and foreground ----

    @Test fun backInTheForegroundAfterTheRestRanOut() {
        val vm = vm(squatDay)
        vm.logSet()
        // The app sat in the background for ten minutes without ticks.
        now += 600_000
        vm.tick()
        assertEquals(Phase.Ready, vm.state.value!!.phase)
        assertEquals("end", alerts.last())
        assertEquals(1, vm.state.value!!.setIndex)
    }

    @Test fun intervalsRunOnWhileInTheBackground() {
        val vm = vm(PlayerLaunch.Single("jumping_jack"))
        val e = vm.state.value!!.current!!
        assertEquals(WorkKind.INTERVAL, e.kind)
        vm.startTimer()
        now += 3_600_000
        vm.tick()
        assertTrue(vm.state.value!!.phase is Phase.Done)
        assertEquals(e.sets, vm.state.value!!.sets.size)
    }

    // ---- process death and the draft ----

    @Test fun savedStateWinsOverTheDraftAndTheDraftFollowsTheState() {
        val handle = SavedStateHandle()
        val a = vm(squatDay, handle)
        a.setWeight(72.5); a.setReps(5)
        a.logSet()
        val json = a.state.value!!.toJson()
        assertTrue(eventually { runBlocking { log.draftNow() } == json })
        // A stale draft on disk; the process comes back with its saved state.
        runBlocking { log.saveDraft("{\"stale\":true}", 1) }
        val b = vm(PlayerLaunch.Resume, handle)
        assertEquals(a.state.value, b.state.value)
        assertTrue(eventually { runBlocking { log.draftNow() } == json })
    }

    @Test fun resumeWithABrokenDraftStartsCleanInsteadOfCrashing() {
        runBlocking { log.saveDraft("{\"phase\":{\"type\":\"warp\"}", 1) }
        settings = settings.copy(nextSession = listOf("goblet_squat"))
        val vm = vm(PlayerLaunch.Resume)
        assertEquals(listOf("goblet_squat"), vm.state.value!!.entries.map { it.exerciseId })
    }

    @Test fun restoredMidHoldCarriesOnTiming() {
        val handle = SavedStateHandle()
        val a = vm(PlayerLaunch.Single("plank"), handle)
        a.startTimer()
        now += 10_000
        a.pauseTimer()
        now += 60_000
        val b = vm(PlayerLaunch.Single("plank"), handle)
        assertEquals(10_000L, Player.timerElapsed(b.state.value!!, now))
        b.startTimer()
        now += 20_000
        b.tick()
        assertEquals(30, b.state.value!!.sets.single().holdSec)
    }

    /** Restored after the rest ran out, the player posts a rest notification for a rest that is over. */
    @Ignore("BUG: restoring after process death posts a rest notification for a rest that already ended")
    @Test fun restoringAfterTheRestRanOutPostsNoRestAlert() {
        val handle = SavedStateHandle()
        val a = vm(squatDay, handle)
        a.logSet()
        now += 400_000
        alerts.clear()
        val b = vm(squatDay, handle)
        assertTrue("alerts after restore: $alerts", alerts.none { it.startsWith("start:") })
        b.tick()
        assertEquals(Phase.Ready, b.state.value!!.phase)
    }

    /** Starting another workout while one with logged sets waits to be resumed replaces it without a word. */
    @Ignore("BUG: starting another workout overwrites the unfinished draft (with logged sets) without asking")
    @Test fun startingANewWorkoutKeepsTheUnfinishedOne() {
        val old = Player.logSet(
            Player.start(PlayerSource("Unfinished"), listOf(PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 3, repsMin = 5, repsMax = 5, restSec = 90, weighted = true, startWeightKg = 80.0, startReps = 5)), t0),
            t0 + 60_000,
        )
        runBlocking { log.saveDraft(old.toJson(), t0) }
        vm(PlayerLaunch.Single("plank"))
        eventually(1_500) { runBlocking { log.draftNow() } != old.toJson() }
        assertEquals(old.toJson(), runBlocking { log.draftNow() })
    }

    // ---- saving ----

    @Test fun skippingEverythingSavesNothingAndClearsTheDraft() {
        val vm = vm(squatDay)
        repeat(vm.state.value!!.entries.size) { vm.skipExercise() }
        assertTrue(vm.state.value!!.phase is Phase.Done)
        assertNull(runBlocking { vm.save(3) })
        assertTrue(runBlocking { log.historyNow() }.isEmpty())
        assertNull(runBlocking { log.draftNow() })
        assertTrue(vm.closed.value)
    }

    /** Save on the finish sheet has no guard: a second tap saves the session again under a new uid. */
    @Ignore("BUG: save() has no guard: a second tap on Save stores the session twice under a new uid")
    @Test fun savingTwiceSavesOneSession() {
        val vm = vm(squatDay)
        vm.logSet()
        vm.finish()
        runBlocking { vm.save(4); vm.save(4) }
        assertEquals(1, runBlocking { log.historyNow() }.size)
    }

    @Test fun poundUserSavesTheExactKgOfWhatTheySaw() {
        settings = settings.copy(unit = WeightUnit.LB, plateIncrement = 5.0)
        val vm = vm(squatDay)
        // The first load is an empty 45 lb bar.
        assertEquals(45.0, Units.fromKg(vm.state.value!!.input(vm.state.value!!.current!!).weightKg!!, WeightUnit.LB), 1e-9)
        vm.setWeight(Units.toKg(135.0, WeightUnit.LB)); vm.setReps(5)
        repeat(3) { vm.logSet(); vm.skipRest() }
        runBlocking { vm.save(null) }
        val saved = runBlocking { log.historyNow() }.single()
        assertTrue(saved.sets.filter { it.exerciseId == "back_squat" }.all { Units.fromKg(it.weightKg!!, WeightUnit.LB) == Units.fromKg(Units.toKg(135.0, WeightUnit.LB), WeightUnit.LB) })
        assertEquals("135", app.klabs.kinetry.ui.weightNumber(saved.sets.first().weightKg!!, WeightUnit.LB))
        // Next time: 140 lb.
        val next = vm(squatDay)
        assertEquals(140.0, Units.fromKg(next.state.value!!.current!!.startWeightKg!!, WeightUnit.LB), 1e-9)
        assertFalse(next.closed.value)
    }
}
