package app.klabs.kinetry.camera

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.core.log.CameraSet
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
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Tester pass on the coach's replay lifecycle: process death mid-set and with the summary up (file there or
 * swept), the summary never waiting on a slow disk, an empty set, and the 50 MB prune after Save and after a
 * workout's hand-back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoachReplayEdgeTest {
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

    private fun vm(
        origin: CoachOrigin = CoachOrigin.STANDALONE,
        saved: SavedStateHandle? = null,
        factory: ((ReplayStore, (String) -> app.klabs.kinetry.core.replay.RecordingHeader) -> ReplayRecorder)? = null,
    ): CoachViewModel {
        val ex = TestData.repo.exercise("squat")!!
        return CoachViewModel(
            RuntimeEnvironment.getApplication(), ex, ex.camera!!, origin, log, 30, saved = saved,
            replayStore = store, recordReplay = true, background = scope,
            recorderFactory = factory ?: { s, h -> ReplayRecorder(s, h, freeSpace = { Long.MAX_VALUE }) },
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

    private fun frames(reps: Int) = archetypePoses("squat").let { (a, b) ->
        SyntheticPose(GlyphView.SIDE, jitterPx = 1.0).run(0, 1000 + reps * 1500L + 1000, { t ->
            val local = t - 1000
            if (local < 0 || local >= reps * 1500) a else GlyphPose.lerp(a, b, 0.95 * cycle(local, 1500))
        })
    }

    private fun feed(vm: CoachViewModel, reps: Int) {
        vm.pipeline.startNow()
        for (f in frames(reps)) vm.pipeline.onResult(PoseResult(f.timestampMs, f.landmarks, f.width, f.height, 20))
    }

    private fun doSet(vm: CoachViewModel, reps: Int = 3) {
        feed(vm, reps)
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

    @Test fun killedMidSetLeavesAReadablePartThatTheSweepRemovesAfterADay() {
        val vm = vm()
        feed(vm, 3)
        drain(vm)
        // The process dies here: no End, no onCleared. The .part holds whole chunks so far.
        val part = until("a chunk on disk") { store.dir.listFiles().orEmpty().any { it.name.endsWith(ReplayStore.PART) && it.length() > 200 } }
            .let { store.dir.listFiles()!!.single { it.name.endsWith(ReplayStore.PART) } }
        val replay = (ReplayReader.read(part.readBytes()) as ReplayReadResult.Ok).replay
        assertFalse(replay.complete)
        assertTrue(replay.frameCount > 0)
        val id = ReplayStore.idOf(part.name)!!
        val day = 24 * 60 * 60 * 1000L
        assertTrue(ReplayStore(store.dir) { part.lastModified() + day - 60_000 }.sweep(emptySet()).isEmpty())
        assertEquals(setOf(id), ReplayStore(store.dir) { part.lastModified() + day + 60_000 }.sweep(emptySet()))
    }

    @Test fun restoredWithTheSummaryUpButTheReplaySweptSavesTheSetWithoutALink() = runBlocking {
        val handle = SavedStateHandle()
        val first = vm(saved = handle)
        doSet(first)
        val id = first.replay.value!!.id
        until("the saved id") { handle.get<String>("coach_recording_id") == id }
        store.delete(id) // the sweep (or Delete motion replays) ran while the app was away
        val second = vm(saved = handle)
        Thread.sleep(200); shadowOf(Looper.getMainLooper()).idle()
        assertNull("no Watch replay for a missing file", second.replay.value)
        assertTrue(second.saveStandalone("Bodyweight squat"))
        val set = log.historyNow().single().sets.single()
        assertNull("the log never points at a missing file", log.cameraResults(set.id).single().recordingId)
        assertTrue(log.recordingIds().isEmpty())
    }

    @Test fun restoredWithTheSummaryUpThenDiscardedDeletesTheReplay() {
        val handle = SavedStateHandle()
        val first = vm(saved = handle)
        doSet(first)
        val id = first.replay.value!!.id
        until("the saved id") { handle.get<String>("coach_recording_id") == id }
        val second = vm(saved = handle)
        until("the restored replay") { second.replay.value != null }
        clear(second)
        until("the file to go") { !store.exists(id) }
    }

    @Test fun theSummaryShowsAtOnceWhileTheDiskIsHeldAndSaveWaitsForTheReplay() = runBlocking {
        val io = Executors.newSingleThreadExecutor()
        val hold = CountDownLatch(1)
        io.execute { hold.await() }
        val vm = vm(factory = { s, h -> ReplayRecorder(s, h, io, freeSpace = { Long.MAX_VALUE }) })
        feed(vm, 3)
        vm.end()
        drain(vm)
        until("the summary") { vm.summary.value != null }
        assertEquals(3, vm.summary.value!!.reps)
        assertNull("the replay is still being written", vm.replay.value)
        hold.countDown()
        until("the replay") { vm.replay.value != null }
        assertTrue(vm.saveStandalone("Bodyweight squat"))
        val id = vm.replay.value!!.id
        assertTrue(store.file(id).isFile)
        val replay = (ReplayReader.read(store.file(id).readBytes()) as ReplayReadResult.Ok).replay
        assertTrue(replay.complete)
        assertEquals(3, replay.reps.count { it.counted })
        io.shutdown()
    }

    @Test fun aReplayThatHitAWriteErrorIsNeverLinkedAndItsFileGoes() = runBlocking {
        val broken = ReplayStore(tmp.newFile("not-a-folder"))
        var rec: ReplayRecorder? = null
        val vm = vm(factory = { _, h -> ReplayRecorder(broken, h, freeSpace = { Long.MAX_VALUE }).also { rec = it } })
        feed(vm, 3)
        vm.end()
        drain(vm)
        assertNull(rec!!.finished.await())
        assertNull("no link to a replay that couldn't be written", vm.cameraSet()!!.recordingId)
        assertTrue(vm.saveStandalone("Bodyweight squat"))
        assertTrue(log.recordingIds().isEmpty())
        assertFalse(broken.exists(rec!!.id!!))
    }

    @Test fun anEmptySetIsNotSavedAndItsReplayGoesWhenTheScreenIsLeft() {
        val vm = vm()
        vm.pipeline.startNow()
        vm.end()
        drain(vm)
        until("the summary") { vm.summary.value != null }
        assertFalse(runBlocking { vm.saveStandalone("Bodyweight squat") })
        clear(vm)
        until("nothing left") { store.dir.listFiles().orEmpty().isEmpty() }
        assertTrue(runBlocking { log.historyNow() }.isEmpty())
    }

    /** Old replays (sparse files) linked to old sets, filling [mb] MB. */
    private suspend fun oldReplays(count: Int, mbEach: Long): List<String> {
        val ids = (1..count).map { "00000000-0000-4000-8000-%012d".format(it) }
        val now = System.currentTimeMillis()
        ids.forEachIndexed { i, id ->
            val f = store.file(id)
            RandomAccessFile(f, "rw").use { it.setLength(mbEach * 1024 * 1024) }
            f.setLastModified(now - (100 - i) * 60_000L)
            val (s, r) = CameraLog.standaloneSession("old-$i", "Squat", "squat", CameraSet(reps = 5, flaggedReps = 0, recordingId = id), i * 1000L, i * 1000L + 500)
            log.save(s, listOf(r))
        }
        return ids
    }

    @Test fun saveKeepsTheReplaysUnderFiftyMegabytesOldestFirstAndTheirSetsForgetThem() = runBlocking {
        val old = oldReplays(count = 11, mbEach = 5) // 55 MB
        val vm = vm()
        doSet(vm)
        val id = vm.replay.value!!.id
        assertTrue(vm.saveStandalone("Bodyweight squat"))
        until("the prune") { !store.file(old[0]).exists() && !store.file(old[1]).exists() }
        until("the sets forget them") { runBlocking { log.recordingIds() } == (old.drop(2) + id).toSet() }
        assertTrue(store.file(id).isFile)
        assertTrue(store.usage().bytes <= ReplayStore.CAP_BYTES)
        assertEquals(12, log.historyNow().size)
    }

    @Test fun aWorkoutsHandBackCommitsAndPrunesTooButNeverItsOwnReplay() = runBlocking {
        val old = oldReplays(count = 3, mbEach = 20) // 60 MB
        val vm = vm(CoachOrigin.PLAYER)
        doSet(vm)
        val id = vm.replay.value!!.id
        val set = vm.handBack()!!
        assertEquals(id, set.recordingId)
        assertNull("a second hand-back gives nothing", vm.handBack())
        until("the rename") { store.file(id).isFile }
        until("the prune") { !store.file(old[0]).exists() }
        assertTrue(store.file(old[1]).exists() && store.file(old[2]).exists())
        until("the set forgets it") { old[0] !in runBlocking { log.recordingIds() } }
        // Leaving after the hand-back keeps the replay: the workout's draft refers to it.
        clear(vm)
        Thread.sleep(150)
        assertTrue(store.file(id).isFile)
        assertNotNull(set.recordingId)
    }
}
