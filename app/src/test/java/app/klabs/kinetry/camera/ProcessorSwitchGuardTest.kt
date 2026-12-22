package app.klabs.kinetry.camera

import app.klabs.kinetry.camera.DelegateChooser.Step
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.ui.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.Executor

/**
 * rc2 review fixes: the GPU crash guard (a mark left by a native crash means the CPU from then on), a GPU
 * that breaks after working, Retry after the detector stalls, no timing swaps mid-set, and answers from
 * a detector already replaced.
 */
class ProcessorSwitchGuardTest {
    private class Marks(override var trying: Boolean = false, override var crashed: Boolean = false) : GpuMarks

    // --- GpuCrashGuard ------------------------------------------------------------------------------

    @Test fun noMarkChangesNothing() {
        val m = Marks()
        assertEquals(GpuCrashGuard.Start(ProcessingChoice.AUTO, null), GpuCrashGuard.start(ProcessingChoice.AUTO, null, m))
        assertEquals(GpuCrashGuard.Start(ProcessingChoice.GPU, null), GpuCrashGuard.start(ProcessingChoice.GPU, null, m))
        assertFalse(m.crashed)
    }

    @Test fun aLeftoverMarkMeansTheCpuForAutomaticFromThenOn() {
        val m = Marks(trying = true)
        val first = GpuCrashGuard.start(ProcessingChoice.AUTO, null, m)
        assertEquals(GpuCrashGuard.Start(ProcessingChoice.AUTO, Processor.CPU, saveCpu = true), first)
        assertFalse("the mark is used up", m.trying)
        assertTrue(m.crashed)
        assertEquals(Processor.CPU, DelegateChooser(first.choice, first.remembered).first())
        // Next start, even with Automatic's memory cleared (a manual pick and back): still the CPU.
        val later = GpuCrashGuard.start(ProcessingChoice.AUTO, null, m)
        assertEquals(Processor.CPU, later.remembered)
        // A remembered GPU from before the crash is overruled too; a saved CPU isn't saved again.
        assertEquals(Processor.CPU, GpuCrashGuard.start(ProcessingChoice.AUTO, Processor.GPU, m).remembered)
        assertFalse(GpuCrashGuard.start(ProcessingChoice.AUTO, Processor.CPU, m).saveCpu)
    }

    @Test fun aGpuPickedByHandThatCrashedGoesBackToTheCpuButCanBePickedAgain() {
        val m = Marks(trying = true)
        assertEquals(GpuCrashGuard.Start(ProcessingChoice.CPU, null, manualToCpu = true), GpuCrashGuard.start(ProcessingChoice.GPU, null, m))
        // Picked again by hand: allowed, under the same mark.
        assertEquals(GpuCrashGuard.Start(ProcessingChoice.GPU, null), GpuCrashGuard.start(ProcessingChoice.GPU, null, m))
        assertEquals(ProcessingChoice.CPU, GpuCrashGuard.start(ProcessingChoice.CPU, null, m).choice)
    }

    @Test fun fileMarksLiveOnDisk() {
        val dir = Files.createTempDirectory("marks").toFile()
        val a = FileGpuMarks(dir)
        a.trying = true
        assertTrue(FileGpuMarks(dir).trying)
        a.trying = false
        a.crashed = true
        val b = FileGpuMarks(dir)
        assertFalse(b.trying)
        assertTrue(b.crashed)
        dir.deleteRecursively()
    }

    // --- The switch ---------------------------------------------------------------------------------

    private var now = 0L
    private val direct = Executor { it.run() }

    private class Fake(val processor: Processor, private val p: CoachPipeline<PoseFrame>, private val ms: Long) : Landmarker<PoseFrame> {
        var closed = false
        var fail = false
        override fun detectAsync(input: PoseFrame, timestampMs: Long) {
            if (fail) p.onError(IllegalStateException("lost")) else p.onResult(PoseResult(timestampMs, emptyList(), 640, 480, ms))
        }
        override fun close() { closed = true }
    }

    private class Factory(val p: CoachPipeline<PoseFrame>, val gpuMs: Long, val cpuMs: Long, val gpuThrows: Boolean = false) : (Processor) -> Landmarker<PoseFrame> {
        val made = ArrayList<Fake>()
        override fun invoke(pr: Processor): Landmarker<PoseFrame> {
            if (pr == Processor.GPU && gpuThrows) throw IllegalStateException("no GPU")
            return Fake(pr, p, if (pr == Processor.GPU) gpuMs else cpuMs).also { made += it }
        }
    }

    private fun pipeline() = CoachPipeline<PoseFrame>(Coaches.session(TestData.repo.exercise("squat")!!.camera!!), direct, { now })
    private val empty = PoseFrame(0, emptyList(), 640, 480)

    private fun run(p: CoachPipeline<PoseFrame>, ms: Long) {
        val end = now + ms
        while (now < end) {
            now += 100
            p.offer(now) { empty.copy(timestampMs = now) }
        }
    }

    @Test fun theGpuMarkIsSetBeforeTheGpuAndClearedOnceItIsChosenAndSaved() {
        val p = pipeline()
        val marks = ArrayList<Boolean>()
        val saved = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), Factory(p, gpuMs = 12, cpuMs = 40), { now },
            remember = { saved += it; assertEquals("saved while still marked", listOf(true), marks) }, gpuTrying = { marks += it })
        s.start()
        assertEquals(listOf(true), marks)
        run(p, 3000)
        assertEquals(listOf(Processor.GPU), saved)
        assertEquals(listOf(true, false), marks)
    }

    @Test fun aGpuThatCannotStartClearsItsMark() {
        val p = pipeline()
        val marks = ArrayList<Boolean>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), Factory(p, 12, 40, gpuThrows = true), { now }, gpuTrying = { marks += it })
        s.start()
        assertEquals(Processor.CPU, s.active)
        assertEquals(listOf(true, false), marks)
    }

    @Test fun aGpuTimedAndClosedForTheCpuClearsItsMarkAndAClosedSwitchToo() {
        val p = pipeline()
        val marks = ArrayList<Boolean>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), Factory(p, gpuMs = 45, cpuMs = 80), { now }, gpuTrying = { marks += it })
        s.start()
        run(p, 2500) // GPU timed, now on the CPU
        assertEquals(Processor.CPU, s.active)
        assertEquals(listOf(true, false), marks)
        run(p, 3000) // the CPU is slower: back to the GPU, marked again until it has proved itself
        assertEquals(Processor.GPU, s.active)
        run(p, 1000)
        assertEquals(listOf(true, false, true, false), marks)
        // A manual GPU, closed before it proved itself: the clean close clears the mark.
        val q = pipeline()
        val m2 = ArrayList<Boolean>()
        val t = ProcessorSwitch(q, direct, DelegateChooser(ProcessingChoice.GPU), Factory(q, 20, 40), { now }, gpuTrying = { m2 += it })
        t.start()
        t.close()
        assertEquals(listOf(true, false), m2)
        assertFalse(q.hasDetector)
    }

    @Test fun aGpuThatBreaksAfterWorkingFallsBackToTheCpu() {
        val c = DelegateChooser(ProcessingChoice.AUTO, remembered = Processor.GPU, failLimit = 5)
        c.result(Processor.GPU, 20, 0)
        repeat(14) { assertEquals(Step.Stay, c.error(Processor.GPU)) }
        assertEquals(Step.Use(Processor.CPU, remember = true), c.error(Processor.GPU))
        assertEquals(Processor.CPU, c.current)
        // An answer between bad frames starts the count again.
        val g = DelegateChooser(ProcessingChoice.GPU, failLimit = 2)
        g.result(Processor.GPU, 20, 0)
        repeat(5) { g.error(Processor.GPU) }
        g.result(Processor.GPU, 20, 100)
        repeat(5) { assertEquals(Step.Stay, g.error(Processor.GPU)) }
        assertEquals(Step.Use(Processor.CPU), g.error(Processor.GPU))

        // In the switch, with a fake that starts failing.
        val p = pipeline()
        val f = Factory(p, gpuMs = 12, cpuMs = 40)
        val saved = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO, remembered = Processor.GPU), f, { now }, remember = { saved += it })
        s.start()
        run(p, 1000)
        f.made.single().fail = true
        run(p, 2000)
        assertEquals(Processor.CPU, s.active)
        assertEquals(listOf(Processor.CPU), saved)
    }

    @Test fun retryAfterAStallMovesAGpuToTheCpuAndRebuildsACpu() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 12, cpuMs = 40)
        val saved = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO, remembered = Processor.GPU), f, { now }, remember = { saved += it })
        s.start()
        s.recover()
        assertEquals(Processor.CPU, s.active)
        assertEquals(listOf(Processor.CPU), saved)
        assertTrue(f.made[0].closed)
        s.recover()
        assertEquals(listOf(Processor.GPU, Processor.CPU, Processor.CPU), f.made.map { it.processor })
        assertTrue(f.made[1].closed)
        assertFalse(f.made[2].closed)
    }

    @Test fun retryAfterGivingUpBuildsTheChoiceSoFar() {
        val c = DelegateChooser(ProcessingChoice.AUTO)
        assertEquals(Processor.GPU, c.current)
        c.createFailed(Processor.GPU)
        assertEquals("Retry tries the CPU, not the GPU that couldn't start", Processor.CPU, c.current)
    }

    @Test fun automaticNeverSwapsDetectorsOnceCounting() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 45, cpuMs = 10)
        val saved = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), f, { now }, remember = { saved += it })
        s.start()
        p.startNow()
        run(p, 6000)
        assertEquals("the set finishes on the detector it started with", Processor.GPU, s.active)
        assertEquals(1, f.made.size)
        assertEquals(emptyList<Processor>(), saved)
    }

    @Test fun aResultFoundMidSetIsRememberedForTheNextSet() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 45, cpuMs = 80)
        val saved = ArrayList<Processor>()
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.AUTO), f, { now }, remember = { saved += it })
        s.start()
        run(p, 2500) // during setup: GPU timed, now timing the CPU
        assertEquals(Processor.CPU, s.active)
        p.startNow()
        run(p, 3000) // the CPU is slower; the GPU is remembered but not loaded mid-set
        assertEquals(Processor.CPU, s.active)
        assertEquals(listOf(Processor.GPU), saved)
        assertEquals(2, f.made.size)
    }

    @Test fun aGpuFailingMidSetStillFallsBack() {
        val p = pipeline()
        val f = Factory(p, gpuMs = 45, cpuMs = 10)
        val s = ProcessorSwitch(p, direct, DelegateChooser(ProcessingChoice.GPU), f, { now })
        s.start()
        p.startNow()
        f.made.single().fail = true
        run(p, 1000)
        assertEquals(Processor.CPU, s.active)
    }

    @Test fun anAnswerFromAReplacedDetectorIsIgnored() {
        val p = pipeline()
        val a = Fake(Processor.GPU, p, 45)
        p.attach(a)
        val seen = ArrayList<Int>()
        p.onDetection = { _, _, gen -> seen += gen }
        now = 100; p.offer(now) { empty.copy(timestampMs = now) }
        val g = p.generation
        val b = Fake(Processor.CPU, p, 10)
        p.detach()
        p.attach(b)
        // a's late answers: by frame time, and by naming itself.
        p.onResult(PoseResult(100, emptyList(), 640, 480, 45))
        p.onResult(PoseResult(150, emptyList(), 640, 480, 45), source = a)
        p.onError(IllegalStateException("late"), source = a)
        assertEquals(listOf(g), seen)
        assertEquals(null, p.error.value)
        now = 200; p.offer(now) { empty.copy(timestampMs = now) }
        assertEquals(listOf(g, p.generation), seen)
    }
}
