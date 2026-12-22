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
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Why `CoachViewModelSaveTest.aModelThatCannotStartIsReportedSoTheScreenOffersManualLogging` is flaky.
 *
 * The view model's init posts task A to the coach thread: `switch().start()`. But `ProcessorSwitch.start()`
 * doesn't open the detector itself: it *posts* task B (`open(...)`), which creates the detector and, when
 * that fails, sets `startFailed`. The test's `drain()` posts one latch task L and waits for it. If L is
 * queued before A has run (the usual case when the test thread is quicker than the coach thread), the
 * queue is A, L, B: drain returns after L, while B (two failed MediaPipe creates) may not have finished,
 * and `startFailed` is still false. When A has already run, the queue is B, L and the test passes.
 *
 * These tests hold A until L is queued (through [GpuMarks], which A reads first), so the order is always
 * A, L, B, and hold B in the detector factory, so the timing never hides it.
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

    @Ignore("BUG (test race): one drain() doesn't cover ProcessorSwitch.start()'s second post; flaky aModelThatCannotStart…")
    @Test fun oneDrainDoesNotWaitForTheModelStartThatFails() {
        val marks = HeldMarks()
        val creating = CountDownLatch(1)
        val vm = vm(marks) { _, _ -> creating.await(10, TimeUnit.SECONDS); error("no MediaPipe on the JVM") }
        assertTrue(marks.reached.await(10, TimeUnit.SECONDS))
        // Task A is running: queue L now, so B lands after it.
        val drained = Thread { drainOnce(vm) }.apply { start() }
        Thread.sleep(50)
        marks.release.countDown()
        drained.join(10_000)
        try {
            // What the flaky test asserts right after its drain.
            assertTrue("startFailed after one drain", vm.startFailed.value)
        } finally {
            creating.countDown()
        }
    }

    @Test fun theOrderIsDeterministicOnceTheTestDrainsTwice() {
        val marks = HeldMarks()
        val creating = CountDownLatch(1)
        val vm = vm(marks) { _, _ -> creating.await(10, TimeUnit.SECONDS); error("no MediaPipe on the JVM") }
        assertTrue(marks.reached.await(10, TimeUnit.SECONDS))
        val drained = Thread { drainOnce(vm) }.apply { start() }
        Thread.sleep(50)
        marks.release.countDown()
        drained.join(10_000)
        // Shown: after one drain the failing start (task B) is still to come.
        assertFalse("B hasn't run yet", vm.startFailed.value)
        creating.countDown()
        drainAll(vm)
        assertTrue("after B: the screen offers manual logging", vm.startFailed.value)
        assertFalse(vm.pipeline.offer(1) { error("must not convert") })
    }
}
