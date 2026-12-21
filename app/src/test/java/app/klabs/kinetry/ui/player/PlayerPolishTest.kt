package app.klabs.kinetry.ui.player

import androidx.lifecycle.SavedStateHandle
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.RestAlerts
import app.klabs.kinetry.data.RestInfo
import app.klabs.kinetry.data.TimerInfo
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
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

/** The polish round's player fixes: N1–N6 from the integration re-check. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerPolishTest {
    private val t0 = TestData.wednesday.atTime(18, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private var now = t0
    private var settings: AppSettings = TestData.fresh
    private lateinit var db: KinetryDatabase
    private lateinit var log: TrainingRepository
    private val events = mutableListOf<String>()

    private val recorder = object : RestAlerts {
        override fun restStarted(info: RestInfo) { events += "start:${info.nextName}" }
        override fun restEnded() { events += "end" }
        override fun restRanOut(info: RestInfo) { events += "over" }
        override fun restPaused(info: RestInfo) { events += "paused:${info.nextName}" }
        override fun timerShown(info: TimerInfo) { events += "timer:${info.kind}:${info.running}:${info.targetMs - info.elapsedMs}" }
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

    private fun deps(content: ContentRepository = TestData.repo, saveScope: CoroutineScope? = null) = PlayerDeps(
        content, log, settings = { settings }, updateSettings = { f -> settings = f(settings) },
        alerts = recorder, clock = { now }, zone = ZoneOffset.UTC, autoTick = false, saveScope = saveScope,
    )

    private fun vm(launch: PlayerLaunch, handle: SavedStateHandle = SavedStateHandle(), deps: PlayerDeps = deps()): PlayerViewModel =
        PlayerViewModel(handle, launch, deps, autoLoad = false).also { runBlocking { it.load() } }

    private fun waitingWorkout(): String {
        val old = Player.logSet(
            Player.start(
                PlayerSource("Waiting"),
                listOf(PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 3, repsMin = 5, repsMax = 5, restSec = 90, weighted = true, startWeightKg = 80.0, startReps = 5)),
                t0 - 3_600_000,
            ),
            t0 - 3_500_000,
        )
        runBlocking { log.saveDraft(old.toJson(), t0) }
        return old.toJson()
    }

    // ---- N1 ----

    @Test fun theResumeOrDiscardPromptComesBackAfterProcessDeath() {
        val waiting = waitingWorkout()
        val handle = SavedStateHandle()
        val first = vm(PlayerLaunch.Single("plank"), handle)
        assertNotNull(first.unfinished.value)
        // The process dies with the prompt open: the new workout is in the handle, the waiting one on disk.
        now += 60_000
        val again = vm(PlayerLaunch.Single("plank"), handle)
        assertEquals("Waiting", again.unfinished.value?.source?.title)
        // Logging a set in the new workout doesn't overwrite the waiting one.
        again.startTimer()
        now += 10_000
        again.logSet()
        Thread.sleep(200)
        assertEquals(waiting, runBlocking { log.draftNow() })
        // Leave (discard the new one) doesn't delete it either.
        runBlocking { again.discard() }
        assertTrue(again.closed.value)
        assertEquals(waiting, runBlocking { log.draftNow() })
    }

    @Test fun theSameWorkoutAfterProcessDeathIsNotAskedAbout() {
        val handle = SavedStateHandle()
        val first = vm(PlayerLaunch.Single("back_squat"), handle)
        first.logSet()
        assertTrue(eventually { runBlocking { log.draftNow() } == first.state.value!!.toJson() })
        val again = vm(PlayerLaunch.Single("back_squat"), handle)
        assertNull(again.unfinished.value)
        assertEquals(first.state.value, again.state.value)
    }

    // ---- N2 ----

    @Test fun aDraftAlreadySavedIsDroppedNotResumed() {
        val vm = vm(PlayerLaunch.Single("back_squat"))
        vm.logSet()
        vm.finish()
        runBlocking { vm.save(null) }
        val saved = vm.state.value!!
        // Save went through but the clear never landed: the draft is still on disk.
        runBlocking { log.saveDraft(saved.toJson(), now) }
        val next = vm(PlayerLaunch.Single("plank"))
        assertNull(next.unfinished.value)
        assertNull(runBlocking { log.draftNow() })
    }

    @Test fun savingAgainWithMoreSetsKeepsTheNewSets() {
        val vm = vm(PlayerLaunch.Single("back_squat"))
        vm.logSet()
        vm.finish()
        val first = runBlocking { vm.save(null) }!!
        val saved = vm.state.value!!
        // The same workout (same uid) taken up again and two more sets logged.
        var more = Player.resume(saved)
        more = Player.skipRest(more, now + 1_000)
        more = Player.logSet(more, now + 120_000)
        more = Player.skipRest(more, now + 121_000)
        more = Player.logSet(more, now + 240_000)
        more = Player.finish(more, now + 241_000)
        val again = runBlocking { log.save(Player.toSession(more, more.uid, null, now + 241_000)) }
        assertEquals(first, again)
        val sets = runBlocking { log.historyNow() }.single().sets
        assertEquals(3, sets.size)
        assertEquals(listOf(0, 1, 2), sets.map { it.setIndex })
        // A plain second Save adds nothing.
        runBlocking { log.save(Player.toSession(more, more.uid, null, now + 241_000)) }
        assertEquals(3, runBlocking { log.historyNow() }.single().sets.size)
    }

    @Test fun saveRunsInTheAppScope() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val vm = vm(PlayerLaunch.Single("back_squat"), deps = deps(saveScope = scope))
        vm.logSet()
        vm.finish()
        vm.requestSave(4)
        assertTrue(eventually { vm.closed.value })
        assertEquals(4, runBlocking { log.historyNow() }.single().feel)
    }

    // ---- N3, N4 ----

    @Test fun pausingASideSwitchPausesItsNotification() {
        val vm = vm(PlayerLaunch.Single("tree_pose"))
        vm.startTimer()
        now += 31_000
        vm.tick()
        assertTrue((vm.state.value!!.phase as Phase.Resting).switchSide)
        vm.pauseRest()
        assertEquals("timer:SWITCH:false:4000", events.last())
        now += 60_000
        vm.resumeRest()
        assertEquals("timer:SWITCH:true:4000", events.last())
    }

    @Test fun aPausedRestKeepsAPausedNotification() {
        val vm = vm(PlayerLaunch.Single("back_squat"))
        vm.logSet()
        val name = TestData.repo.exercise("back_squat")!!.name
        assertEquals("start:$name", events.last())
        vm.pauseRest()
        assertEquals("paused:$name", events.last())
        vm.resumeRest()
        assertEquals("start:$name", events.last())
        vm.skipRest()
        assertEquals("end", events.last())
    }

    // ---- N5 ----

    @Test fun aResumedNextWorkoutStillEmptiesTheNextList() {
        settings = settings.copy(nextSession = listOf("goblet_squat", "plank"))
        val vm = vm(PlayerLaunch.Next)
        assertTrue(vm.state.value!!.source.includesNext)
        vm.logSet()
        assertTrue(eventually { runBlocking { log.draftNow() } == vm.state.value!!.toJson() })
        // The app closed; the workout is taken up again from Today.
        val resumed = vm(PlayerLaunch.Resume)
        assertTrue(resumed.state.value!!.source.includesNext)
        resumed.finish()
        runBlocking { resumed.save(null) }
        assertTrue(settings.nextSession.isEmpty())
    }

    @Test fun aSingleMoveLeavesTheNextListAlone() {
        settings = settings.copy(nextSession = listOf("goblet_squat"))
        val vm = vm(PlayerLaunch.Single("plank"))
        assertFalse(vm.state.value!!.source.includesNext)
        vm.logSet()
        vm.finish()
        runBlocking { vm.save(null) }
        assertEquals(listOf("goblet_squat"), settings.nextSession)
    }

    // ---- N6 ----

    @Test fun notificationsUseTheContentTheScreenHandsIn() {
        val vm = vm(PlayerLaunch.Single("back_squat"))
        vm.logSet()
        assertEquals("start:${TestData.repo.exercise("back_squat")!!.name}", events.last())
        vm.useContent(TestData.repoHi)
        val hindi = TestData.repoHi.exercise("back_squat")!!.name
        assertEquals("start:$hindi", events.last())
        assertTrue(hindi != TestData.repo.exercise("back_squat")!!.name)
    }
}
