package app.klabs.kinetry.ui.player

import androidx.lifecycle.SavedStateHandle
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.data.RestAlerts
import app.klabs.kinetry.data.RestInfo
import app.klabs.kinetry.data.TimerInfo
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** The player's ViewModel after the M2 fixes: the unfinished workout, safe saves, timers and alerts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerFixesTest {
    private val t0 = TestData.wednesday.atTime(18, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private var now = t0
    private var settings = TestData.fresh
    private lateinit var db: KinetryDatabase
    private lateinit var log: TrainingRepository
    private val events = mutableListOf<String>()

    private val recorder = object : RestAlerts {
        override fun restStarted(info: RestInfo) { events += "start:${info.nextSet}/${info.nextSets}:${info.remainingMs}:${info.alertWhenOver}" }
        override fun restEnded() { events += "end" }
        override fun restRanOut(info: RestInfo) { events += "over:${info.nextSet}" }
        override fun timerShown(info: TimerInfo) { events += "timer:${info.kind}:${info.running}" }
        override fun timerHidden() { events += "timer-off" }
    }

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        log = TrainingRepository(db)
    }

    @After fun close() = runCatching { db.close() }.let { }

    private fun eventually(timeoutMs: Long = 3_000, check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (check()) return true
            Thread.sleep(20)
        }
        return check()
    }

    private fun vm(launch: PlayerLaunch, repo: TrainingRepository = log, settingsFlow: MutableStateFlow<app.klabs.kinetry.data.AppSettings>? = null): PlayerViewModel {
        val deps = PlayerDeps(
            TestData.repo, repo, settings = { settings }, updateSettings = { f -> settings = f(settings) },
            alerts = recorder, clock = { now }, zone = ZoneOffset.UTC, autoTick = false, settingsFlow = settingsFlow,
        )
        return PlayerViewModel(SavedStateHandle(), launch, deps, autoLoad = false).also { runBlocking { it.load() } }
    }

    private val squatDay = PlayerLaunch.PlanDay("beginner_barbell_linear", 0)

    private fun unfinishedDraft(): String {
        val old = Player.logSet(
            Player.start(PlayerSource("Unfinished"), listOf(PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 3, repsMin = 5, repsMax = 5, restSec = 90, weighted = true, startWeightKg = 80.0, startReps = 5)), t0),
            t0 + 60_000,
        )
        runBlocking { log.saveDraft(old.toJson(), t0) }
        return old.toJson()
    }

    @Test fun aNewWorkoutAsksAboutTheUnfinishedOneAndResumeTakesItUp() {
        val old = unfinishedDraft()
        val vm = vm(PlayerLaunch.Single("plank"))
        assertNotNull(vm.unfinished.value)
        // Logging in the new one doesn't touch the draft until the user decides.
        vm.logSet()
        Thread.sleep(200)
        assertEquals(old, runBlocking { log.draftNow() })
        vm.resumeUnfinished()
        assertNull(vm.unfinished.value)
        assertEquals("Unfinished", vm.state.value!!.source.title)
        vm.setReps(6)
        assertTrue(eventually { runBlocking { log.draftNow() } == vm.state.value!!.toJson() })
    }

    @Test fun discardingTheUnfinishedOneLetsTheNewOneBeSaved() {
        unfinishedDraft()
        val vm = vm(squatDay)
        vm.discardUnfinished()
        vm.setWeight(60.0); vm.setReps(5)
        vm.logSet()
        assertTrue(eventually { runBlocking { log.draftNow() } == vm.state.value!!.toJson() })
        assertEquals("beginner_barbell_linear", vm.state.value!!.source.planId)
    }

    @Test fun openingAndLeavingWithoutASetWritesNoDraft() {
        val vm = vm(squatDay)
        Thread.sleep(200)
        assertNull(runBlocking { log.draftNow() })
        runBlocking { vm.discard() }
        assertTrue(vm.closed.value)
    }

    @Test fun aFailedSaveKeepsTheWorkoutAndDoesNotThrow() {
        val (brokenDb, broken) = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication()).let { it to TrainingRepository(it) }
        val vm = vm(squatDay, repo = broken)
        vm.logSet()
        vm.finish()
        // The disk "fails": the sets table is gone, so the insert throws.
        brokenDb.openHelper.writableDatabase.execSQL("DROP TABLE logged_set")
        assertNull(runBlocking { vm.save(3) })
        assertTrue(vm.saveFailed.value)
        assertFalse(vm.closed.value)
        assertFalse(vm.saving.value)
        assertEquals(1, vm.state.value!!.sets.size)
        // The uid was fixed on the first try, so a retry can't add a second copy.
        assertTrue(vm.state.value!!.uid.isNotEmpty())
        brokenDb.close()
    }

    @Test fun twoSavesAtOnceStoreOneSession() {
        val vm = vm(squatDay)
        vm.logSet()
        vm.finish()
        runBlocking {
            val a = async(Dispatchers.Default) { vm.save(4) }
            val b = async(Dispatchers.Default) { vm.save(4) }
            assertEquals(a.await(), b.await())
        }
        assertEquals(1, runBlocking { log.historyNow() }.size)
    }

    @Test fun aRestThatRunsOutSaysSoAndSkippingDoesNot() {
        val flow = MutableStateFlow(settings)
        val vm = vm(squatDay, settingsFlow = flow)
        vm.logSet()
        assertEquals("start:2/3:180000:true", events.last())
        now += 180_000
        vm.tick()
        assertEquals("over:2", events.last())
        vm.logSet()
        vm.skipRest()
        assertEquals("end", events.last())
    }

    @Test fun holdsAndSideSwitchesShowATimerNotification() {
        val vm = vm(PlayerLaunch.Single("tree_pose"))
        vm.startTimer()
        assertEquals("timer:HOLD:true", events.last())
        vm.pauseTimer()
        assertEquals("timer:HOLD:false", events.last())
        vm.startTimer()
        now += 32_000
        vm.tick()
        assertTrue((vm.state.value!!.phase as Phase.Resting).switchSide)
        assertEquals("timer:SWITCH:true", events.last())
        runBlocking { vm.discard() }
        assertEquals("timer-off", events.last())
    }

    @Test fun summaryIsWorkedOutOffTheMainThreadWhenDone() {
        val vm = vm(squatDay)
        vm.setWeight(60.0); vm.setReps(5)
        vm.logSet()
        assertNull(vm.summaryState.value)
        vm.finish()
        assertTrue(eventually { vm.summaryState.value?.sets == 1 })
    }
}
