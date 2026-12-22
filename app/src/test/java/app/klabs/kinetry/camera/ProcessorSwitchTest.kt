package app.klabs.kinetry.camera

import app.klabs.kinetry.camera.DelegateChooser.Step
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.ui.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/**
 * GPU offload: the chooser's decisions (Automatic, CPU, GPU; create failures, failing first answers,
 * slow and fast medians) and the switch that acts on them with a fake landmarker factory.
 */
class ProcessorSwitchTest {
    // --- DelegateChooser ------------------------------------------------------------------------------

    /** Feeds [n] answers of [ms] each, 100 ms apart from [t0], on [p]; returns the first non-Stay step. */
    private fun DelegateChooser.answers(p: Processor, ms: Long, n: Int = 30, t0: Long = 0): Step {
        for (i in 0 until n) {
            val s = result(p, ms, t0 + i * 100L)
            if (s != Step.Stay) return s
        }
        return Step.Stay
    }

    @Test fun cpuChoiceIsAlwaysTheCpu() {
        val c = DelegateChooser(ProcessingChoice.CPU)
        assertEquals(Processor.CPU, c.first())
        assertTrue(c.settled)
        assertEquals(Step.Stay, c.answers(Processor.CPU, 200))
        assertEquals(Step.GiveUp, c.createFailed(Processor.CPU))
    }

    @Test fun automaticKeepsAFastGraphicsChip() {
        val c = DelegateChooser(ProcessingChoice.AUTO)
        assertEquals(Processor.GPU, c.first())
        assertFalse(c.settled)
        assertEquals(Step.Use(Processor.GPU, remember = true), c.answers(Processor.GPU, 12))
        assertTrue(c.settled)
    }

    @Test fun automaticDropsASlowGraphicsChipForAFasterCpu() {
        // A slow GPU (85 ms) is timed against the CPU before it is dropped.
        val c = DelegateChooser(ProcessingChoice.AUTO)
        assertEquals(Step.Use(Processor.CPU), c.answers(Processor.GPU, 85))
        assertEquals(Step.Use(Processor.CPU, remember = true), c.answers(Processor.CPU, 40, t0 = 5000))
    }

    @Test fun automaticWaitsForTwoSecondsAndEnoughAnswers() {
        val c = DelegateChooser(ProcessingChoice.AUTO)
        // 1.9 s of answers is not enough to judge.
        for (i in 0 until 20) assertEquals(Step.Stay, c.result(Processor.GPU, 90, i * 100L))
        assertEquals(Step.Use(Processor.CPU), c.result(Processor.GPU, 90, 2000))
    }

    @Test fun automaticComparesAMiddlingGraphicsChipWithTheCpu() {
        // GPU 45 ms: time the CPU too, and keep whichever is faster.
        val cpuWins = DelegateChooser(ProcessingChoice.AUTO)
        assertEquals(Step.Use(Processor.CPU), cpuWins.answers(Processor.GPU, 45))
        assertFalse(cpuWins.settled)
        assertEquals(Step.Use(Processor.CPU, remember = true), cpuWins.answers(Processor.CPU, 32, t0 = 5000))
        val gpuWins = DelegateChooser(ProcessingChoice.AUTO)
        gpuWins.answers(Processor.GPU, 45)
        assertEquals(Step.Use(Processor.GPU, remember = true), gpuWins.answers(Processor.CPU, 70, t0 = 5000))
    }

    @Test fun oneSlowSpikeDoesNotDecide() {
        val c = DelegateChooser(ProcessingChoice.AUTO)
        var step: Step = Step.Stay
        for (i in 0 until 30) {
            step = c.result(Processor.GPU, if (i % 10 == 3) 400 else 14, i * 100L)
            if (step != Step.Stay) break
        }
        assertEquals("the median ignores a spike", Step.Use(Processor.GPU, remember = true), step)
    }

    @Test fun aGraphicsChipThatCannotStartFallsBackToTheCpu() {
        val auto = DelegateChooser(ProcessingChoice.AUTO)
        assertEquals(Step.Use(Processor.CPU, remember = true), auto.createFailed(Processor.GPU))
        // Chosen by the user: fall back, but don't remember anything.
        val forced = DelegateChooser(ProcessingChoice.GPU)
        assertEquals(Processor.GPU, forced.first())
        assertEquals(Step.Use(Processor.CPU, remember = false), forced.createFailed(Processor.GPU))
    }

    @Test fun aGraphicsChipWhoseFirstAnswersAllFailFallsBackToTheCpu() {
        val c = DelegateChooser(ProcessingChoice.GPU, failLimit = 5)
        repeat(4) { assertEquals(Step.Stay, c.error(Processor.GPU)) }
        assertEquals(Step.Use(Processor.CPU, remember = false), c.error(Processor.GPU))
        // Once it has answered, a later error is just a bad frame.
        val ok = DelegateChooser(ProcessingChoice.GPU, failLimit = 2)
        ok.result(Processor.GPU, 10, 0)
        repeat(5) { assertEquals(Step.Stay, ok.error(Processor.GPU)) }
        // CPU errors never switch anything.
        val cpu = DelegateChooser(ProcessingChoice.AUTO, remembered = Processor.CPU, failLimit = 1)
        assertEquals(Step.Stay, cpu.error(Processor.CPU))
    }

    @Test fun aRememberedChoiceIsUsedWithoutTimingAgain() {
        val c = DelegateChooser(ProcessingChoice.AUTO, remembered = Processor.GPU)
        assertEquals(Processor.GPU, c.first())
        assertTrue(c.settled)
        assertEquals(Step.Stay, c.answers(Processor.GPU, 90))
        assertEquals(Processor.CPU, DelegateChooser(ProcessingChoice.AUTO, remembered = Processor.CPU).first())
    }

    @Test fun theChoiceIsRememberedPerPhone() {
        val here = "Maker/Phone/35"
        val saved = ProcessorMemory.encode(Processor.GPU, here)
        assertEquals(Processor.GPU, ProcessorMemory.decode(saved, here))
        assertNull("another phone (a restored backup) times its own chip", ProcessorMemory.decode(saved, "Maker/Other/35"))
        assertNull("after a system update too", ProcessorMemory.decode(saved, "Maker/Phone/36"))
        assertNull(ProcessorMemory.decode(null, here))
        assertNull(ProcessorMemory.decode("garbage", here))
        assertNull(ProcessorMemory.decode("$here|TPU", here))
    }

    // --- ProcessorSwitch with a fake factory ----------------------------------------------------------

    private var now = 0L
    private val direct = Executor { it.run() }

    private class Fake(val processor: Processor, private val pipeline: CoachPipeline<PoseFrame>, private val ms: Long, private val fail: Boolean) : Landmarker<PoseFrame> {
        var closed = false
        var detections = 0
        override fun detectAsync(input: PoseFrame, timestampMs: Long) {
            check(!closed) { "detectAsync after close" }
            detections++
            if (fail) pipeline.onError(IllegalStateException("gpu")) else pipeline.onResult(PoseResult(timestampMs, emptyList(), 640, 480, ms))
        }
        override fun close() { closed = true }
    }

    private class Factory(
        val pipeline: CoachPipeline<PoseFrame>,
        val gpuThrows: Boolean = false,
        val cpuThrows: Boolean = false,
        val gpuMs: Long = 15,
        val cpuMs: Long = 30,
        val gpuFails: Boolean = false,
    ) : (Processor) -> Landmarker<PoseFrame> {
        val made = ArrayList<Fake>()
        override fun invoke(p: Processor): Landmarker<PoseFrame> {
            if (p == Processor.GPU && gpuThrows) throw UnsatisfiedLinkError("no GPU delegate")
            if (p == Processor.CPU && cpuThrows) throw IllegalStateException("broken model")
            return Fake(p, pipeline, if (p == Processor.GPU) gpuMs else cpuMs, p == Processor.GPU && gpuFails).also { made += it }
        }
    }

    private fun pipeline() = CoachPipeline<PoseFrame>(Coaches.session(TestData.repo.exercise("squat")!!.camera!!), direct, { now })

    private val empty = PoseFrame(0, emptyList(), 640, 480)

    /** Offers a frame every 100 ms for [ms]. */
    private fun run(p: CoachPipeline<PoseFrame>, ms: Long) {
        val end = now + ms
        while (now < end) {
            now += 100
            p.offer(now) { empty.copy(timestampMs = now) }
        }
    }

    @Test fun switchFallsBackToTheCpuWhenTheGraphicsChipCannotStart() {
        val p = pipeline()
        val f = Factory(p, gpuThrows = true)
        val remembered = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), f, { now }, remember = { remembered += it })
        s.start()
        assertEquals(Processor.CPU, s.active)
        assertEquals("CPU", p.processor)
        assertEquals(listOf(Processor.CPU), remembered)
        run(p, 500)
        assertTrue(f.made.single().detections > 0)
    }

    @Test fun switchKeepsAFastGraphicsChipAndShowsIt() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 12)
        val remembered = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), f, { now }, remember = { remembered += it })
        s.start()
        assertEquals("GPU", p.processor)
        run(p, 3000)
        assertEquals(Processor.GPU, s.active)
        assertEquals(listOf(Processor.GPU), remembered)
        assertEquals(1, f.made.size)
    }

    @Test fun switchMovesASlowGraphicsChipToTheCpuAndClosesIt() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 95, cpuMs = 30)
        val remembered = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), f, { now }, remember = { remembered += it })
        s.start()
        run(p, 5000) // the GPU timed, then the CPU
        assertEquals(Processor.CPU, s.active)
        assertEquals("CPU", p.processor)
        assertEquals(listOf(Processor.GPU, Processor.CPU), f.made.map { it.processor })
        assertTrue("the GPU detector is closed", f.made[0].closed)
        assertFalse(f.made[1].closed)
        assertEquals(listOf(Processor.CPU), remembered)
    }

    @Test fun switchMovesToTheCpuWhenTheGraphicsChipOnlyFails() {
        val p = pipeline()
        val f = Factory(p, gpuFails = true)
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.GPU), f, { now })
        s.start()
        run(p, 2000)
        assertEquals(Processor.CPU, s.active)
        assertTrue(f.made[0].closed)
        assertTrue(f.made[1].detections > 0)
    }

    @Test fun switchGivesUpWhenNothingCanRunTheDetector() {
        val p = pipeline()
        var failed = 0
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), Factory(p, gpuThrows = true, cpuThrows = true), { now }, failed = { failed++ })
        s.start()
        assertEquals(1, failed)
        assertNull(s.active)
        assertFalse(s.running)
        assertFalse(p.hasDetector)
    }

    @Test fun startingAgainClosesTheFirstDetectorFirst() {
        // X4: Retry while (or after) the model loaded must never leave a second graph running.
        val p = pipeline()
        val f = Factory(p)
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.CPU), f, { now })
        s.start()
        s.start()
        assertEquals(2, f.made.size)
        assertTrue(f.made[0].closed)
        assertFalse(f.made[1].closed)
        run(p, 300)
        assertEquals(0, f.made[0].detections)
    }

    @Test fun attachingASecondDetectorClosesTheFirst() {
        val p = pipeline()
        val a = Fake(Processor.CPU, p, 20, false)
        val b = Fake(Processor.CPU, p, 20, false)
        p.attach(a)
        p.attach(b)
        assertTrue(a.closed)
        assertFalse(b.closed)
    }

    @Test fun noSwitchingAfterTheSetEnded() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 95)
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), f, { now })
        s.start()
        run(p, 1000)
        p.end { }
        repeat(30) { p.onResult(PoseResult(now + it, emptyList(), 640, 480, 95)) }
        assertEquals(Processor.GPU, s.active)
        assertEquals(1, f.made.size)
    }
}
