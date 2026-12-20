package app.klabs.kinetry.ui.player

import androidx.lifecycle.SavedStateHandle
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.RestAlerts
import app.klabs.kinetry.data.RestInfo
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** The player's ViewModel with a fake clock, an in-memory log and recorded rest alerts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerViewModelTest {
    private val t0 = TestData.wednesday.atTime(18, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private var now = t0
    private var settings = TestData.fresh
    private lateinit var db: KinetryDatabase
    private lateinit var log: TrainingRepository
    private val alerts = mutableListOf<String>()

    private val recorder = object : RestAlerts {
        override fun restStarted(info: RestInfo) { alerts += "start:${info.nextName}:${info.nextSet}:${info.endsAt - now}" }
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

    private val squatDay = PlayerLaunch.PlanDay("beginner_barbell_linear", 0)

    @Test fun logSetRestNextSetFinishAndSave() {
        val vm = vm(squatDay)
        val s0 = vm.state.value!!
        assertEquals("back_squat", s0.current!!.exerciseId)
        assertEquals(WorkKind.STRENGTH, s0.current!!.kind)
        // No history: an empty bar to start.
        assertEquals(20.0, s0.input(s0.current!!).weightKg!!, 1e-9)
        vm.setWeight(60.0)
        vm.setReps(5)
        now += 40_000
        vm.logSet()
        val rest = vm.state.value!!.phase as Phase.Resting
        assertEquals(now + 180_000, rest.endsAt)
        assertTrue(alerts.last().startsWith("start:Barbell back squat:2:180000"))
        // −15 s and +15 s, then the rest runs out.
        vm.adjustRest(-15); vm.adjustRest(-15); vm.adjustRest(15)
        assertEquals(now + 165_000, (vm.state.value!!.phase as Phase.Resting).endsAt)
        now += 165_000
        vm.tick()
        assertEquals(Phase.Ready, vm.state.value!!.phase)
        assertEquals("end", alerts.last())
        assertEquals(1, vm.state.value!!.setIndex)
        assertEquals(60.0, vm.state.value!!.input(vm.state.value!!.current!!).weightKg!!, 1e-9)
        now += 30_000
        vm.logSet()
        vm.skipRest()
        assertEquals(2, vm.state.value!!.setIndex)
        vm.finish()
        assertTrue(vm.state.value!!.phase is Phase.Done)
        val summary = vm.summary()!!
        assertEquals(2, summary.sets)
        assertEquals(60.0 * 5 * 2, summary.volumeKg, 1e-9)
        val id = runBlocking { vm.save(feel = 4) }
        assertNotNull(id)
        val saved: List<LogSession> = runBlocking { log.historyNow() }
        assertEquals(1, saved.size)
        assertEquals("beginner_barbell_linear", saved[0].planId)
        assertEquals(4, saved[0].feel)
        assertEquals(listOf(5, 5), saved[0].sets.map { it.reps })
        assertTrue(vm.closed.value)
        assertNull(runBlocking { log.draftNow() })
    }

    @Test fun editAndDeleteWithUndo() {
        val vm = vm(squatDay)
        vm.setWeight(60.0); vm.setReps(5)
        vm.logSet(); vm.skipRest()
        vm.logSet(); vm.skipRest()
        val first = vm.state.value!!.sets.first()
        vm.editSet(first.id, 62.5, 4, null, null)
        assertEquals(62.5, vm.state.value!!.sets.first().weightKg!!, 0.0)
        val gone = vm.deleteSet(first.id)!!
        assertEquals(1, vm.state.value!!.sets.size)
        assertEquals(0, vm.state.value!!.sets.single().setIndex)
        vm.restoreSet(gone)
        assertEquals(listOf(62.5, 60.0), vm.state.value!!.setsOf(vm.state.value!!.entries[0].key).map { it.weightKg })
    }

    @Test fun survivesProcessDeathThroughSavedState() {
        val handle = SavedStateHandle()
        val a = vm(squatDay, handle)
        a.setWeight(70.0); a.setReps(5)
        now += 10_000
        a.logSet()
        val before = a.state.value!!
        // A new ViewModel (the process came back) with the same saved state, the clock moved on.
        now += 200_000
        val b = vm(squatDay, handle)
        assertEquals(before, b.state.value)
        b.tick()
        assertEquals(Phase.Ready, b.state.value!!.phase)
        assertEquals(1, b.state.value!!.setIndex)
    }

    @Test fun resumesTheDraftAfterTheAppWasClosed() {
        val draft = Player.logSet(
            Player.start(app.klabs.kinetry.core.log.PlayerSource("Flow"), listOf(
                app.klabs.kinetry.core.log.PlayerEntry(1, "tree_pose", WorkKind.HOLD, 2, holdSec = 30, perSide = true, restSec = 10),
            ), t0),
            t0 + 5_000,
        )
        runBlocking { log.saveDraft(draft.toJson(), t0) }
        val vm = vm(PlayerLaunch.Resume)
        assertEquals(draft, vm.state.value)
        assertEquals("Flow", vm.state.value!!.source.title)
    }

    @Test fun nextSessionListIsClearedOnceSaved() {
        settings = settings.copy(nextSession = listOf("goblet_squat", "plank"))
        val vm = vm(PlayerLaunch.Next)
        assertEquals(listOf("goblet_squat", "plank"), vm.state.value!!.entries.map { it.exerciseId })
        vm.logSet()
        vm.finish()
        runBlocking { vm.save(null) }
        assertTrue(settings.nextSession.isEmpty())
    }

    @Test fun discardSavesNothing() {
        val vm = vm(PlayerLaunch.Single("tree_pose"))
        assertEquals(WorkKind.HOLD, vm.state.value!!.current!!.kind)
        vm.startTimer()
        now += 30_000
        vm.tick()
        runBlocking { vm.discard() }
        assertTrue(runBlocking { log.historyNow() }.isEmpty())
        assertNull(runBlocking { log.draftNow() })
        assertTrue(vm.closed.value)
    }

    @Test fun previousValuesAndProgressionComeFromHistory() {
        runBlocking { TestData.history.forEach { log.save(it.copy(id = 0, sets = it.sets.map { s -> s.copy(id = 0) })) } }
        val vm = vm(squatDay)
        val prev = vm.previous("back_squat")
        assertEquals(3, prev.size)
        val e = vm.state.value!!.current!!
        // Every set reached 5 last time: one plate increment more.
        assertEquals(prev.first().weightKg!! + 2.5, e.startWeightKg!!, 1e-9)
    }
}
