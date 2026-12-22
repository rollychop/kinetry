package app.klabs.kinetry.camera

import android.graphics.Bitmap
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.camera.CoachOrigin
import app.klabs.kinetry.ui.camera.CoachViewModel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The race that made `CoachViewModelSaveTest.aModelThatCannotStartIsReportedSoTheScreenOffersManualLogging`
 * flaky, now closed.
 *
 * The view model's init posts task A to the coach thread. A used to call `ProcessorSwitch.start()`, which
 * *posted* task B (`open(...)`): a test's one drain (latch task L) queued before A had run gave the order
 * A, L, B, so drain returned before B set `startFailed`. A now calls `startNow()`, which opens the detector
 * inside A, so one drain always covers the start's outcome.
 *
 * These tests hold A until L is queued (through [GpuMarks], which A reads first), so L is always behind A.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoachViewModelStartRaceTest {
    private lateinit var db: KinetryDatabase
    private val vms = mutableListOf<CoachViewModel>()

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
    }

    @After fun close() {
        vms.forEach { it.pipeline.close(); it.executor.shutdownNow() }
        db.close()
    }

    /** Holds task A (the first read of the GPU marks) until [release]. */
    private class HeldMarks : GpuMarks {
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile private var first = true
        override var trying: Boolean
            get() {
                if (first) { first = false; reached.countDown(); release.await(10, TimeUnit.SECONDS) }
                return false
            }
            set(_) = Unit
        override var crashed: Boolean = false
    }

    private fun vm(marks: GpuMarks, create: (CoachPipeline<Bitmap>, Processor) -> Landmarker<Bitmap>): CoachViewModel {
        val ex = TestData.repo.exercise("squat")!!
        return CoachViewModel(
            RuntimeEnvironment.getApplication(), ex, ex.camera!!, CoachOrigin.STANDALONE, TrainingRepository(db), 30,
            detectorFactory = create, gpuMarks = marks,
        ).also { vms += it }
    }

    /** The flaky test's drain: one latch task on the coach thread. */
    private fun drainOnce(vm: CoachViewModel) {
        val done = CountDownLatch(1)
        vm.executor.execute { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
    }

    /** A drain that also covers tasks posted by the tasks it waits for (until a round finds nothing new). */
    private fun drainAll(vm: CoachViewModel) {
        repeat(5) { drainOnce(vm) }
    }

    @Test fun oneDrainCoversTheModelStartThatFails() {
        val marks = HeldMarks()
        val vm = vm(marks) { _, _ -> error("no MediaPipe on the JVM") }
        assertTrue(marks.reached.await(10, TimeUnit.SECONDS))
        // Task A is running: queue L now, so it lands behind A.
        val drained = Thread { drainOnce(vm) }.apply { start() }
        Thread.sleep(50)
        marks.release.countDown()
        drained.join(10_000)
        // What the flaky test asserts right after its drain.
        assertTrue("startFailed after one drain", vm.startFailed.value)
        assertFalse(vm.pipeline.offer(1) { error("must not convert") })
    }

    @Test fun theDetectorIsOpenedInsideTheStartTaskNotInASecondOne() {
        val marks = HeldMarks()
        val opened = CountDownLatch(1)
        val vm = vm(marks) { _, _ -> opened.countDown(); error("no MediaPipe on the JVM") }
        assertTrue(marks.reached.await(10, TimeUnit.SECONDS))
        val drained = Thread { drainOnce(vm) }.apply { start() }
        Thread.sleep(50)
        marks.release.countDown()
        drained.join(10_000)
        assertFalse("L ran", drained.isAlive)
        // The factory ran before L, so inside A.
        assertTrue(opened.await(0, TimeUnit.MILLISECONDS))
        drainAll(vm)
        assertTrue(vm.startFailed.value)
    }
}
