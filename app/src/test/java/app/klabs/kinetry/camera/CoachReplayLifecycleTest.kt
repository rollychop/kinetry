package app.klabs.kinetry.camera

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.replay.ReplayReadResult
import app.klabs.kinetry.core.replay.ReplayReader
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import app.klabs.kinetry.data.ReplayStore
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.camera.CoachOrigin
import app.klabs.kinetry.ui.camera.CoachViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A camera set's replay from End to the log: Save keeps it, Discard drops it, the app being killed keeps it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoachReplayLifecycleTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: KinetryDatabase
    private lateinit var log: TrainingRepository
    private lateinit var store: ReplayStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vms = mutableListOf<CoachViewModel>()

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        store = ReplayStore(tmp.newFolder("recordings"))
        log = TrainingRepository(db, replays = store)
    }

    @After fun close() {
        vms.forEach { it.pipeline.close(); it.executor.shutdownNow() }
        db.close()
    }

    private fun vm(origin: CoachOrigin = CoachOrigin.STANDALONE, record: Boolean = true, saved: SavedStateHandle? = null): CoachViewModel {
        val ex = TestData.repo.exercise("squat")!!
        return CoachViewModel(
            RuntimeEnvironment.getApplication(), ex, ex.camera!!, origin, log, 30, saved = saved,
            replayStore = store, recordReplay = record, background = scope,
            recorderFactory = { s, h -> ReplayRecorder(s, h, freeSpace = { Long.MAX_VALUE }) },
        ).also { vms += it }
    }

    private fun drain(vm: CoachViewModel) {
        val done = CountDownLatch(1)
        vm.executor.execute { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
    }

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("timed out waiting for $what", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun doSet(vm: CoachViewModel, reps: Int = 3) {
        val (a, b) = archetypePoses("squat")
        vm.pipeline.startNow()
        val frames = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0).run(0, 1000 + reps * 1500L + 1000, { t ->
            val local = t - 1000
            if (local < 0 || local >= reps * 1500) a else GlyphPose.lerp(a, b, 0.95 * cycle(local, 1500))
        })
        for (f in frames) vm.pipeline.onResult(PoseResult(f.timestampMs, f.landmarks, f.width, f.height, 20))
        vm.end()
        drain(vm)
        until("the replay") { vm.replay.value != null }
    }

    private fun clear(vm: CoachViewModel) {
        val owner = ViewModelStore()
        @Suppress("UNCHECKED_CAST")
        ViewModelProvider(owner, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
        })[CoachViewModel::class.java]
        owner.clear()
    }

    @Test fun saveKeepsTheReplayAndLinksIt() = runBlocking {
        val vm = vm()
        assertTrue(vm.savingMotion)
        doSet(vm)
        val id = vm.replay.value!!.id
        assertEquals(id, vm.cameraSet()!!.recordingId)
        assertTrue(vm.saveStandalone("Bodyweight squat"))
        assertTrue(store.file(id).isFile)
        assertFalse(store.partFile(id).exists())
        assertEquals(setOf(id), log.recordingIds())
        val replay = (ReplayReader.read(store.file(id).readBytes()) as ReplayReadResult.Ok).replay
        assertEquals(3, replay.reps.count { it.counted })
        assertEquals("squat", replay.header.exerciseId)
        // Leaving after the save keeps it.
        clear(vm)
        Thread.sleep(100)
        assertTrue(store.file(id).isFile)
    }

    @Test fun discardDeletesTheReplay() {
        val vm = vm()
        doSet(vm)
        val id = vm.replay.value!!.id
        assertTrue(store.exists(id))
        clear(vm)
        until("the file to go") { !store.exists(id) }
    }

    @Test fun leavingMidSetDeletesTheReplay() {
        val vm = vm()
        vm.pipeline.startNow()
        drain(vm)
        clear(vm)
        until("nothing left") { store.dir.listFiles().orEmpty().isEmpty() }
    }

    @Test fun aWorkoutsSetCarriesItsReplayAndSavesIt() {
        val vm = vm(CoachOrigin.PLAYER)
        doSet(vm)
        val id = vm.replay.value!!.id
        val set = vm.handBack()!!
        assertEquals(id, set.recordingId)
        until("the rename") { store.file(id).isFile }
    }

    @Test fun theReplayOutlivesTheAppBeingKilledWithTheSummaryUp() = runBlocking {
        val handle = SavedStateHandle()
        val first = vm(saved = handle)
        doSet(first)
        val id = first.replay.value!!.id
        until("the saved id") { handle.get<String>("coach_recording_id") == id }
        // A new view model from the same saved state, as after the process was killed.
        val second = vm(saved = handle)
        assertFalse("a set that is over isn't recorded again", second.savingMotion)
        until("the restored replay") { second.replay.value != null }
        assertEquals(id, second.replay.value!!.id)
        assertTrue(second.saveStandalone("Bodyweight squat"))
        assertTrue(store.file(id).isFile)
        assertEquals(setOf(id), log.recordingIds())
    }

    @Test fun replaysOffRecordsNothing() {
        val vm = vm(record = false)
        assertFalse(vm.savingMotion)
        vm.pipeline.startNow()
        val (a, _) = archetypePoses("squat")
        for (f in SyntheticPose(GlyphView.SIDE).run(0, 1000, { a })) vm.pipeline.onResult(PoseResult(f.timestampMs, f.landmarks, f.width, f.height, 20))
        vm.end()
        drain(vm)
        assertNull(vm.replay.value)
        assertNull(vm.cameraSet()!!.recordingId)
        assertTrue(store.dir.listFiles().orEmpty().isEmpty())
        assertNotNull(vm.summary.value)
    }
}
