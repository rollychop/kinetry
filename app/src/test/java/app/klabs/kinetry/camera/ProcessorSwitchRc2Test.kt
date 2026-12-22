package app.klabs.kinetry.camera

import app.klabs.kinetry.camera.DelegateChooser.Step
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.ui.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.util.ArrayDeque
import java.util.concurrent.Executor

/** rc2 tester: GPU/CPU choice edges (borderline medians, ties, manual override, memory) and the switch. */
class ProcessorSwitchRc2Test {
    private fun DelegateChooser.answers(p: Processor, ms: Long, n: Int = 30, t0: Long = 0): Step {
        for (i in 0 until n) {
            val s = result(p, ms, t0 + i * 100L)
            if (s != Step.Stay) return s
        }
        return Step.Stay
    }

    @Test fun aMedianExactlyAtTheBudgetIsTimedAgainstTheCpu() {
        assertEquals(Step.Use(Processor.CPU), DelegateChooser(ProcessingChoice.AUTO).answers(Processor.GPU, 60))
        assertEquals(Step.Use(Processor.CPU, remember = true), DelegateChooser(ProcessingChoice.AUTO).answers(Processor.GPU, 61))
    }

    @Test fun aMedianExactlyAtFastIsKept() {
        assertEquals(Step.Use(Processor.GPU, remember = true), DelegateChooser(ProcessingChoice.AUTO).answers(Processor.GPU, 30))
        assertEquals(Step.Use(Processor.CPU), DelegateChooser(ProcessingChoice.AUTO).answers(Processor.GPU, 31))
    }

    @Test fun aTieBetweenGpuAndCpuKeepsTheGpu() {
        val c = DelegateChooser(ProcessingChoice.AUTO)
        assertEquals(Step.Use(Processor.CPU), c.answers(Processor.GPU, 45))
        assertEquals(Step.Use(Processor.GPU, remember = true), c.answers(Processor.CPU, 45, t0 = 10_000))
        assertTrue(c.settled)
    }

    @Test fun twoSecondsWithTooFewAnswersIsNotEnough() {
        val c = DelegateChooser(ProcessingChoice.AUTO)
        // 7 answers spread over 3 s: still waiting for the 8th.
        for (i in 0 until 7) assertEquals(Step.Stay, c.result(Processor.GPU, 90, i * 500L))
        assertEquals(Step.Use(Processor.CPU, remember = true), c.result(Processor.GPU, 90, 3500))
    }

    @Test fun theMedianOfAnEvenCountAveragesTheMiddleTwo() {
        assertEquals(25L, DelegateChooser.median(listOf(10, 20, 30, 40)))
        assertEquals(20L, DelegateChooser.median(listOf(40, 20, 10)))
    }

    @Test fun aRememberedGpuThatNoLongerStartsMovesTheMemoryToTheCpu() {
        val c = DelegateChooser(ProcessingChoice.AUTO, remembered = Processor.GPU)
        assertEquals(Step.Use(Processor.CPU, remember = true), c.createFailed(Processor.GPU))
        val f = DelegateChooser(ProcessingChoice.AUTO, remembered = Processor.GPU)
        repeat(4) { assertEquals(Step.Stay, f.error(Processor.GPU)) }
        assertEquals(Step.Use(Processor.CPU, remember = true), f.error(Processor.GPU))
    }

    @Test fun aManualChoiceIgnoresMemoryAndIsNeverRemembered() {
        val cpu = DelegateChooser(ProcessingChoice.CPU, remembered = Processor.GPU)
        assertEquals(Processor.CPU, cpu.first())
        val gpu = DelegateChooser(ProcessingChoice.GPU, remembered = Processor.CPU)
        assertEquals(Processor.GPU, gpu.first())
        assertTrue(gpu.settled)
        assertEquals("a fast manual GPU is not timed or remembered", Step.Stay, gpu.answers(Processor.GPU, 5))
        assertEquals(Step.Stay, gpu.answers(Processor.GPU, 500, t0 = 10_000))
    }

    @Test fun fourFailuresThenAnAnswerKeepsTheGpu() {
        val c = DelegateChooser(ProcessingChoice.GPU)
        repeat(4) { assertEquals(Step.Stay, c.error(Processor.GPU)) }
        assertEquals(Step.Stay, c.result(Processor.GPU, 20, 0))
        repeat(10) { assertEquals(Step.Stay, c.error(Processor.GPU)) }
    }

    @Test fun aDeviceNameWithTheSeparatorStillRoundTrips() {
        val odd = "Maker/A|B/35"
        assertEquals(Processor.CPU, ProcessorMemory.decode(ProcessorMemory.encode(Processor.CPU, odd), odd))
        assertEquals(null, ProcessorMemory.decode(ProcessorMemory.encode(Processor.CPU, odd), "Maker/A"))
    }

    // --- The switch -------------------------------------------------------------------------------

    private var now = 0L
    private val direct = Executor { it.run() }

    private class Fake(val processor: Processor, private val pipeline: CoachPipeline<PoseFrame>, private val ms: Long, var hold: Boolean = false) : Landmarker<PoseFrame> {
        var closed = false
        val held = ArrayList<Long>()
        override fun detectAsync(input: PoseFrame, timestampMs: Long) {
            if (hold) held += timestampMs else pipeline.onResult(PoseResult(timestampMs, emptyList(), 640, 480, ms))
        }
        fun answerHeld() { held.forEach { pipeline.onResult(PoseResult(it, emptyList(), 640, 480, ms)) }; held.clear() }
        override fun close() { closed = true }
    }

    private class Factory(val pipeline: CoachPipeline<PoseFrame>, val gpuMs: Long, val cpuMs: Long, var gpuThrows: Boolean = false) : (Processor) -> Landmarker<PoseFrame> {
        val made = ArrayList<Fake>()
        override fun invoke(p: Processor): Landmarker<PoseFrame> {
            if (p == Processor.GPU && gpuThrows) throw IllegalStateException("no GPU")
            return Fake(p, pipeline, if (p == Processor.GPU) gpuMs else cpuMs).also { made += it }
        }
    }

    private fun pipeline(exec: Executor = direct) = CoachPipeline<PoseFrame>(Coaches.session(TestData.repo.exercise("squat")!!.camera!!), exec, { now })
    private val empty = PoseFrame(0, emptyList(), 640, 480)

    private fun run(p: CoachPipeline<PoseFrame>, ms: Long, drain: () -> Unit = {}) {
        val end = now + ms
        while (now < end) {
            now += 100
            p.offer(now) { empty.copy(timestampMs = now) }
            drain()
        }
    }

    @Test fun aMiddlingGpuThatBeatsTheCpuIsSwitchedBackToAndRemembered() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 45, cpuMs = 80)
        val remembered = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), f, { now }, remember = { remembered += it })
        s.start()
        run(p, 8000)
        assertEquals(Processor.GPU, s.active)
        assertEquals(listOf(Processor.GPU, Processor.CPU, Processor.GPU), f.made.map { it.processor })
        assertTrue(f.made[0].closed && f.made[1].closed)
        assertFalse(f.made[2].closed)
        assertEquals(listOf(Processor.GPU), remembered)
        assertEquals("GPU", p.processor)
    }

    @Test fun aGpuThatStopsStartingWhenSwitchedBackFallsToTheCpu() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 45, cpuMs = 80)
        val remembered = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), f, { now }, remember = { remembered += it })
        s.start()
        run(p, 2500) // GPU timed; now on the CPU
        assertEquals(Processor.CPU, s.active)
        f.gpuThrows = true
        run(p, 5000)
        assertEquals(Processor.CPU, s.active)
        assertEquals(listOf(Processor.CPU), remembered)
    }

    @Test fun aRememberedSlowGpuIsNotTimedAgain() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 95, cpuMs = 30)
        val remembered = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO, remembered = Processor.GPU), f, { now }, remember = { remembered += it })
        s.start()
        run(p, 5000)
        assertEquals(Processor.GPU, s.active)
        assertEquals(1, f.made.size)
        assertEquals(emptyList<Processor>(), remembered)
    }

    // TEMP-UNIGNORE @Ignore("BUG: an answer from the GPU detector that arrives after the switch to the CPU is timed as a CPU answer")
    @Test fun aLateGpuAnswerIsNotCountedForTheCpu() {
        // Real threads: the camera hands the next frame to the GPU before the coach thread acts on the
        // answer that decides the switch. Modelled with a queued coach executor.
        val queue = ArrayDeque<Runnable>()
        val exec = Executor { queue.add(it) }
        fun drain() { while (queue.isNotEmpty()) queue.poll().run() }
        val p = pipeline(exec)
        val f = Factory(p, gpuMs = 45, cpuMs = 10)
        // probeMs 0 / minSamples 1: the CPU probe decides on its first answer, so one stray answer shows.
        val chooser = DelegateChooser(ProcessingChoice.AUTO, probeMs = 0, minSamples = 1)
        val s = ProcessorSwitch(p, exec, chooser, f, { now })
        s.start(); drain()
        val gpu = f.made.single()
        gpu.hold = true
        now += 100; p.offer(now) { empty.copy(timestampMs = now) }
        gpu.answerHeld() // the deciding answer: its judge waits on the coach thread
        now += 100; p.offer(now) { empty.copy(timestampMs = now) } // handed to the GPU before the switch
        drain() // switch to the CPU
        assertEquals(Processor.CPU, s.active)
        gpu.answerHeld(); drain() // the late GPU answer (45 ms)
        run(p, 1000) { drain() } // real CPU answers (10 ms)
        assertEquals("the CPU (10 ms) is faster than the GPU (45 ms)", Processor.CPU, s.active)
    }

    // TEMP-UNIGNORE @Ignore("BUG?: a GPU over the 60 ms budget is dropped for the CPU without timing the CPU, even when the CPU is slower (low-end phones)")
    @Test fun aSlowGpuIsKeptWhenTheCpuIsSlowerStill() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 70, cpuMs = 160)
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), f, { now })
        s.start()
        run(p, 8000)
        assertEquals(Processor.GPU, s.active)
    }
}
