package app.klabs.kinetry.camera

import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/** What runs the pose detector: the phone's CPU, or its graphics chip through MediaPipe's GPU delegate. */
enum class Processor { CPU, GPU }

/** Settings → Camera coach → Processing. [AUTO] tries the graphics chip and keeps the faster one. */
enum class ProcessingChoice { AUTO, CPU, GPU }

/**
 * Decides which [Processor] runs the detector, from how it starts and how it answers. Pure logic (the
 * [ProcessorSwitch] acts on its steps), so it is tested without a phone.
 *
 * - [ProcessingChoice.CPU]: the CPU, always.
 * - [ProcessingChoice.GPU]: the GPU; the CPU when the GPU can't be created, its first [failLimit]
 *   detections all fail, or later [failLimit] × [LATE_FAILS] detections in a row fail. Nothing is
 *   remembered (the user chose).
 * - [ProcessingChoice.AUTO] with a choice remembered for this phone: that one, with the same fallbacks
 *   (a fallback to the CPU is remembered).
 * - [ProcessingChoice.AUTO] the first time: the GPU for [probeMs] (at least [minSamples] answers). If it
 *   fails, the CPU. If it is fast (median at most [fastMs]), the GPU. Otherwise the CPU is timed the same
 *   way and the faster one is kept (the GPU on a tie), so a slow GPU is still kept on a phone whose CPU
 *   is slower. The result is remembered ([Step.Use.remember]).
 */
class DelegateChooser(
    private val choice: ProcessingChoice,
    private val remembered: Processor? = null,
    private val fastMs: Long = 30,
    private val probeMs: Long = 2000,
    private val minSamples: Int = 8,
    private val failLimit: Int = 5,
) {
    /** What to do after an event. */
    sealed interface Step {
        /** Keep going as is. */
        data object Stay : Step

        /** Close the current detector and create one on [to]; [remember] the choice for this phone when true. */
        data class Use(val to: Processor, val remember: Boolean = false) : Step

        /** Nothing can run the detector (even the CPU failed to start). */
        data object GiveUp : Step
    }

    private enum class Stage { GPU_PROBE, CPU_PROBE, SETTLED }

    private var stage = if (choice == ProcessingChoice.AUTO && remembered == null) Stage.GPU_PROBE else Stage.SETTLED
    private val samples = ArrayList<Long>()
    private var since = NONE
    private var failures = 0
    private var gpuSuccesses = 0
    private var gpuMedian = Long.MAX_VALUE

    /** True once the choice is final (no more timing). */
    val settled: Boolean get() = stage == Stage.SETTLED

    /** The processor to start on. */
    fun first(): Processor = when (choice) {
        ProcessingChoice.CPU -> Processor.CPU
        ProcessingChoice.GPU -> Processor.GPU
        ProcessingChoice.AUTO -> remembered ?: Processor.GPU
    }

    /** The processor chosen so far: [first], then the last one a step moved to (what Retry builds again). */
    var current: Processor = first()
        private set

    /** Creating a detector on [p] threw. */
    fun createFailed(p: Processor): Step {
        if (p == Processor.CPU) return Step.GiveUp
        return toCpu()
    }

    /** The GPU detector stopped answering (Retry after it gave no results): the CPU from now on. */
    fun gpuBroken(): Step = toCpu()

    /** A detection on [p] answered after [inferenceMs], at [nowMs]. */
    fun result(p: Processor, inferenceMs: Long, nowMs: Long): Step {
        if (p == Processor.GPU) {
            gpuSuccesses++
            failures = 0
        }
        if (stage == Stage.SETTLED) return Step.Stay
        if (since == NONE) since = nowMs
        samples += inferenceMs
        if (nowMs - since < probeMs || samples.size < minSamples) return Step.Stay
        val median = median(samples)
        return when (stage) {
            Stage.GPU_PROBE -> when {
                p != Processor.GPU -> Step.Stay
                median <= fastMs -> settle(Processor.GPU)
                else -> {
                    // Not clearly fast: time the CPU too, and keep the faster (a slow GPU still beats a slower CPU).
                    gpuMedian = median
                    stage = Stage.CPU_PROBE
                    samples.clear(); since = NONE
                    use(Step.Use(Processor.CPU))
                }
            }
            Stage.CPU_PROBE -> when {
                p != Processor.CPU -> Step.Stay
                median < gpuMedian -> settle(Processor.CPU)
                else -> settle(Processor.GPU)
            }
            Stage.SETTLED -> Step.Stay
        }
    }

    /**
     * A detection on [p] failed. A GPU whose first [failLimit] answers all fail goes to the CPU; once it has
     * answered, a bad frame is nothing, but [failLimit] × [LATE_FAILS] failures in a row still are.
     */
    fun error(p: Processor): Step {
        if (p != Processor.GPU) return Step.Stay
        failures++
        val limit = if (gpuSuccesses > 0) failLimit * LATE_FAILS else failLimit
        if (failures < limit) return Step.Stay
        return toCpu()
    }

    /** The CPU from now on; remembered under Automatic. */
    private fun toCpu(): Step {
        stage = Stage.SETTLED
        return use(Step.Use(Processor.CPU, remember = choice == ProcessingChoice.AUTO))
    }

    /** Final: use [p] (switching to it if it isn't running) and remember it for this phone. */
    private fun settle(p: Processor): Step {
        stage = Stage.SETTLED
        return use(Step.Use(p, remember = true))
    }

    private fun use(step: Step.Use): Step.Use {
        current = step.to
        return step
    }

    companion object {
        private const val NONE = Long.MIN_VALUE

        /** After the GPU has answered, this many times [failLimit] failures in a row send it to the CPU. */
        const val LATE_FAILS = 3

        fun median(xs: List<Long>): Long {
            val s = xs.sorted()
            return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
        }
    }
}

/**
 * Runs the [DelegateChooser]'s steps: creates the detector on the chosen processor, judges its answers
 * (through [CoachPipeline.onDetection]) and swaps it, all on [executor] (the coach thread, where frames
 * are handed over), so the old detector is always closed before the new one is made and never while a
 * frame is being handed to it.
 *
 * Automatic's timing swaps happen only before counting starts (setup and countdown): once reps are
 * counted the set finishes on the detector it has (a result found then is still remembered for next
 * time). A detector that fails is swapped at any time.
 *
 * A GPU driver can crash the whole app natively, which no catch survives. So while a GPU detector has
 * not yet proved itself, [gpuTrying] keeps a mark on disk (true before the GPU is tried; false once it
 * answered [PROVEN] times with the choice final and saved, or was closed cleanly); a mark still there at
 * the next start means it crashed ([GpuCrashGuard]).
 *
 * @param create makes a detector on a processor (MediaPipe in the app, a fake in tests); may throw.
 * @param remember saves the chosen processor for this phone (Automatic only).
 * @param failed nothing can run the detector: the screen offers to log by hand.
 */
class ProcessorSwitch<I>(
    private val pipeline: CoachPipeline<I>,
    private val executor: Executor,
    private val chooser: DelegateChooser,
    private val create: (Processor) -> Landmarker<I>,
    private val clock: () -> Long,
    private val remember: (Processor) -> Unit = {},
    private val failed: () -> Unit = {},
    private val gpuTrying: (Boolean) -> Unit = {},
) {
    /** The processor of the detector attached now (null before the first, or after a failure). */
    @Volatile var active: Processor? = null
        private set

    /** True once a detector is running. */
    val running: Boolean get() = active != null

    // Only touched on the executor.
    private var gpuAnswers = 0
    private var marked = false

    init {
        pipeline.onDetection = { ok, ms, gen -> post { judge(ok, ms, gen) } }
    }

    /** Creates the first detector (again, after Retry: the old one is closed first), on the choice so far. */
    fun start() = post { open(active ?: chooser.current) }

    /** [start], already on [executor]: opens at once, with no second hop through the queue. */
    fun startNow() = open(active ?: chooser.current)

    /**
     * Retry after the detector stopped answering: a GPU detector gives way to the CPU (remembered under
     * Automatic); any other is made again on the choice so far.
     */
    fun recover() = post {
        if (active == Processor.GPU) handle(chooser.gpuBroken(), timing = false) else open(active ?: chooser.current)
    }

    /** Closes the detector on [executor] (after any frame being handed over); the GPU mark goes with it. */
    fun close() {
        try {
            executor.execute { closeNow() }
        } catch (_: RejectedExecutionException) {
            closeNow()
        }
    }

    /** [close], already on [executor]. */
    fun closeNow() {
        pipeline.close()
        if (active == Processor.GPU) mark(false)
        active = null
    }

    private fun post(block: () -> Unit) {
        try {
            executor.execute(block)
        } catch (_: RejectedExecutionException) {
            // The coach thread has shut down.
        }
    }

    private fun judge(ok: Boolean, ms: Long, gen: Int) {
        // An answer from a detector since replaced (queued before the swap) says nothing about this one.
        if (gen != pipeline.generation) return
        val p = active ?: return
        if (pipeline.isEnded) return
        if (ok && p == Processor.GPU) gpuAnswers++
        handle(if (ok) chooser.result(p, ms, clock()) else chooser.error(p), timing = ok)
        if (p == Processor.GPU && active == Processor.GPU && chooser.settled && gpuAnswers >= PROVEN) mark(false)
    }

    /** [timing]: the step comes from timing answers (Automatic's probe), not from a failure. */
    private fun handle(step: DelegateChooser.Step, timing: Boolean) {
        when (step) {
            DelegateChooser.Step.Stay -> Unit
            DelegateChooser.Step.GiveUp -> { active = null; failed() }
            is DelegateChooser.Step.Use -> {
                if (step.to != active && timing && pipeline.counting) {
                    // Mid-set: no model reload under the person; the next set starts on the result.
                    if (step.remember) remember(step.to)
                    return
                }
                if (step.to != active) open(step.to)
                if (step.remember && active == step.to) remember(step.to)
            }
        }
    }

    /** On [executor]: close the current detector, then make one on [p] (or follow the chooser if that throws). */
    private fun open(p: Processor) {
        val wasGpu = active == Processor.GPU
        val old = pipeline.detach()
        active = null
        if (old != null) {
            runCatching { old.close() }
            // Closed without taking the app down: it didn't crash.
            if (wasGpu) mark(false)
        }
        if (p == Processor.GPU) {
            gpuAnswers = 0
            mark(true)
        }
        val l = try {
            create(p)
        } catch (e: Throwable) {
            null
        }
        if (l == null) {
            if (p == Processor.GPU) mark(false)
            handle(chooser.createFailed(p), timing = false)
            return
        }
        active = p
        pipeline.processor = p.name
        pipeline.attach(l)
    }

    private fun mark(on: Boolean) {
        if (on == marked) return
        marked = on
        runCatching { gpuTrying(on) }
    }

    companion object {
        /** GPU answers (with the choice final) after which the GPU is trusted not to crash this phone. */
        const val PROVEN = 5
    }
}

/** Marks kept on this phone only (`no_backup/`) for the [GpuCrashGuard]. */
interface GpuMarks {
    /** A GPU detector is being tried and hasn't proved itself yet. */
    var trying: Boolean

    /** A GPU try once ended with the app gone: Automatic never tries the GPU here again. */
    var crashed: Boolean
}

/** [GpuMarks] as empty files in [dir] (the app's `noBackupFilesDir`). Read and written on the coach thread. */
class FileGpuMarks(private val dir: java.io.File) : GpuMarks {
    override var trying: Boolean
        get() = file(TRYING).exists()
        set(v) = write(TRYING, v)
    override var crashed: Boolean
        get() = file(CRASHED).exists()
        set(v) = write(CRASHED, v)

    private fun file(name: String) = java.io.File(dir, name)

    private fun write(name: String, on: Boolean) {
        runCatching { if (on) { dir.mkdirs(); file(name).createNewFile() } else file(name).delete() }
    }

    private companion object {
        const val TRYING = "gpu_trying"
        const val CRASHED = "gpu_crashed"
    }
}

/**
 * Keeps a GPU driver crash from becoming a crash loop. A "trying" mark left from the last run means the
 * app died while the GPU was being tried: from then on Automatic uses the CPU on this phone (saved, so
 * Settings shows it); a GPU picked by hand that crashed goes back to the CPU in Settings. The user may
 * pick the GPU by hand again, and it is tried under the same mark.
 */
object GpuCrashGuard {
    /**
     * What to start with. [saveCpu]: save the CPU as Automatic's choice for this phone. [manualToCpu]: set
     * Settings → Processing to CPU (the GPU picked by hand crashed).
     */
    data class Start(
        val choice: ProcessingChoice,
        val remembered: Processor?,
        val saveCpu: Boolean = false,
        val manualToCpu: Boolean = false,
    )

    fun start(choice: ProcessingChoice, remembered: Processor?, marks: GpuMarks): Start {
        val crashedNow = marks.trying
        if (crashedNow) {
            marks.crashed = true
            marks.trying = false
        }
        if (!crashedNow && !marks.crashed) return Start(choice, remembered)
        return when (choice) {
            ProcessingChoice.AUTO -> Start(ProcessingChoice.AUTO, Processor.CPU, saveCpu = remembered != Processor.CPU)
            ProcessingChoice.GPU -> if (crashedNow) Start(ProcessingChoice.CPU, null, manualToCpu = true) else Start(choice, remembered)
            ProcessingChoice.CPU -> Start(choice, remembered)
        }
    }
}

/**
 * Automatic processing's choice, remembered per phone in the settings as `phone|GPU`, so a backup
 * restored on another phone times its graphics chip again instead of trusting this one's result.
 */
object ProcessorMemory {
    /** This phone: maker, model and Android version (a system update can change the GPU driver). */
    fun deviceKey(): String = "${android.os.Build.MANUFACTURER}/${android.os.Build.MODEL}/${android.os.Build.VERSION.SDK_INT}"

    fun encode(p: Processor, device: String): String = "$device|${p.name}"

    /** The processor saved for [device], or null when none was saved, or it was saved on another phone. */
    fun decode(stored: String?, device: String): Processor? {
        if (stored == null) return null
        val cut = stored.lastIndexOf('|')
        if (cut < 0 || stored.substring(0, cut) != device) return null
        return Processor.entries.firstOrNull { it.name == stored.substring(cut + 1) }
    }
}
