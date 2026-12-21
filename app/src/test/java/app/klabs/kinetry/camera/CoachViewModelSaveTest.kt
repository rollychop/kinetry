package app.klabs.kinetry.camera

import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.core.log.SetSource
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.camera.CameraSetCodec
import app.klabs.kinetry.ui.camera.CoachOrigin
import app.klabs.kinetry.ui.camera.CoachViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * M3 tester: the coach's view model from End to the log. The MediaPipe landmarker can't start on the
 * test JVM (no native library), which is also the "phone can't run the model" path; detection results
 * are then handed to the pipeline directly, as MediaPipe's callback would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoachViewModelSaveTest {
    private lateinit var db: KinetryDatabase
    private lateinit var log: TrainingRepository
    private val vms = mutableListOf<CoachViewModel>()
    private var wall = 1_766_000_000_000L

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        log = TrainingRepository(db)
    }

    @After fun close() {
        vms.forEach { it.pipeline.close(); it.executor.shutdownNow() }
        db.close()
    }

    private fun vm(exerciseId: String, origin: CoachOrigin = CoachOrigin.STANDALONE): CoachViewModel {
        val ex = TestData.repo.exercise(exerciseId)!!
        return CoachViewModel(RuntimeEnvironment.getApplication(), ex, ex.camera!!, origin, log, 30, wallClock = { wall }).also { vms += it }
    }

    /** Waits for the coach thread to finish what was handed to it. */
    private fun drain(vm: CoachViewModel) {
        val done = java.util.concurrent.CountDownLatch(1)
        vm.executor.execute { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
    }

    private val squat = archetypePoses("squat").let { p -> { t: Double -> GlyphPose.lerp(p[0], p[1], t) } }

    /** [reps] squats (or shallow ones) straight into the pipeline, counting started at once, then End. */
    private fun doSet(vm: CoachViewModel, reps: Int, depth: Double = 0.95) {
        vm.pipeline.startNow()
        val frames = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0).run(0, 1000 + reps * 1500L + 1000, { t ->
            val local = t - 1000
            if (local < 0 || local >= reps * 1500) squat(0.0) else squat(depth * cycle(local, 1500))
        })
        for (f in frames) vm.pipeline.onResult(PoseResult(f.timestampMs, f.landmarks, f.width, f.height, 20))
        vm.end()
        drain(vm)
    }

    @Test fun aModelThatCannotStartIsReportedSoTheScreenOffersManualLogging() {
        val vm = vm("squat")
        drain(vm)
        assertTrue(vm.startFailed.value)
        // With no detector, camera frames are dropped without being converted.
        assertFalse(vm.pipeline.offer(1) { error("must not convert") })
    }

    @Test fun nothingToSaveBeforeEndOrForAnEmptySet() = runBlocking {
        val vm = vm("squat")
        assertNull(vm.cameraSet())
        assertFalse(vm.saveStandalone("Bodyweight squat"))
        vm.pipeline.startNow()
        vm.end()
        drain(vm)
        assertNotNull(vm.summary.value)
        assertFalse("an empty set is not logged", vm.saveStandalone("Bodyweight squat"))
        assertTrue(log.historyNow().isEmpty())
    }

    @Test fun endTwiceGivesOneSummary() {
        val vm = vm("squat")
        doSet(vm, 2)
        val first = vm.summary.value
        vm.end()
        drain(vm)
        assertEquals(first, vm.summary.value)
        assertEquals(2, first!!.reps)
    }

    @Test fun doubleTapOnSaveSavesOneSessionWithTheCameraResult() = runBlocking {
        val vm = vm("squat")
        doSet(vm, 3)
        val set = vm.cameraSet()!!
        assertEquals(3, set.reps)
        wall += 60_000
        // Two taps before the first save finishes.
        val a = async { vm.saveStandalone("Bodyweight squat") }
        val b = async { vm.saveStandalone("Bodyweight squat") }
        assertEquals(1, listOf(a.await(), b.await()).count { it })
        val sessions = log.historyNow()
        assertEquals(1, sessions.size)
        val s = sessions.single().sets.single()
        assertEquals("squat", s.exerciseId)
        assertEquals(3, s.reps)
        assertNull(s.holdSec)
        assertEquals(SetSource.CAMERA, s.source)
        val r = log.cameraResults(s.id).single()
        assertEquals(3, r.reps)
        assertEquals(set.angleTraceJson, r.angleTraceJson)
        assertEquals(3, CameraLog.parseTrace(r.angleTraceJson).count { it.ok })
        // The session's length is the set's, ending now.
        val session = sessions.single()
        assertEquals(wall, session.endedAt)
        assertEquals(set.activeSec * 1000L, session.endedAt!! - session.startedAt)
        assertFalse(vm.saving.value)
        assertFalse(vm.saveFailed.value)
    }

    @Test fun aSecondSaveAfterTheFirstAddsNothing() = runBlocking {
        val vm = vm("squat")
        doSet(vm, 2)
        assertTrue(vm.saveStandalone("Bodyweight squat"))
        vm.saveStandalone("Bodyweight squat")
        assertEquals(1, log.historyNow().size)
        assertEquals(1, log.historyNow().single().sets.size)
    }

    @Ignore("BUG: saveStandalone returns true again for a second tap after the first save finished, so the screen calls onClose (nav.popBackStack) twice and pops the screen under the coach too")
    @Test fun aSecondSaveAfterTheFirstDoesNotCloseAgain() = runBlocking {
        val vm = vm("squat")
        doSet(vm, 2)
        assertTrue(vm.saveStandalone("Bodyweight squat"))
        assertFalse("second Save must not report another save (it would close the screen again)", vm.saveStandalone("Bodyweight squat"))
    }

    @Test fun fromAWorkoutTheSetIsHandedBackNotSaved() = runBlocking {
        val vm = vm("squat", CoachOrigin.PLAYER)
        doSet(vm, 4, depth = 0.6)
        assertFalse(vm.saveStandalone("Bodyweight squat"))
        assertTrue(log.historyNow().isEmpty())
        // The hand-back carries flagged reps and the trace through the back stack's JSON.
        val set = vm.cameraSet()!!
        assertEquals(0, set.reps)
        assertEquals(4, set.flaggedReps)
        assertEquals("cue.go_lower", set.topCue)
        assertEquals(set, CameraSetCodec.decode(CameraSetCodec.encode(set)))
        assertTrue(CameraLog.hasWork(set))
    }

    @Test fun aHoldIsSavedAsSecondsNotReps() = runBlocking {
        val vm = vm("plank")
        vm.pipeline.startNow()
        val plank = GlyphPose.sym(torso = 77.0, shoulder = 77.0, elbow = 90.0)
        val level = app.klabs.kinetry.core.glyph.GlyphPoint.L_ELBOW to app.klabs.kinetry.core.glyph.GlyphPoint.L_ANKLE
        val frames = SyntheticPose(GlyphView.SIDE).run(0, 6000, { plank }, level)
        for (f in frames) vm.pipeline.onResult(PoseResult(f.timestampMs, f.landmarks, f.width, f.height, 20))
        vm.end()
        drain(vm)
        assertTrue(vm.saveStandalone("Plank"))
        val s = log.historyNow().single().sets.single()
        assertNull(s.reps)
        assertTrue("held ${s.holdSec}", (s.holdSec ?: 0) in 4..6)
        assertEquals(SetSource.CAMERA, s.source)
    }

    @Test fun oldHandBackJsonStillReads() {
        // A set handed back by an older build (fewer fields) or with extra fields still decodes.
        val old = CameraSetCodec.decode("""{"reps":5,"flaggedReps":1}""")!!
        assertEquals(5, old.reps)
        assertEquals("[]", old.angleTraceJson)
        val newer = CameraSetCodec.decode("""{"reps":5,"flaggedReps":1,"holdSec":null,"futureField":"x"}""")
        assertEquals(5, newer!!.reps)
    }
}
