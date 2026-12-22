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
 * - [ProcessingChoice.GPU]: the GPU; the CPU when the GPU can't be created or its first [failLimit]
 *   detections all fail. Nothing is remembered (the user chose).
 * - [ProcessingChoice.AUTO] with a choice remembered for this phone: that one, with the same fallbacks.
 * - [ProcessingChoice.AUTO] the first time: the GPU for [probeMs] (at least [minSamples] answers). If it
 *   fails, or its median inference time is above [budgetMs], the CPU. If it is fast (median at most
 *   [fastMs]), the GPU. Otherwise the CPU is timed the same way and the faster one is kept (the GPU on a
 *   tie). The result is remembered ([Step.Use.remember]).
 */
class DelegateChooser(
    private val choice: ProcessingChoice,
    private val remembered: Processor? = null,
    private val budgetMs: Long = 60,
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
    private var successes = 0
    private var gpuMedian = Long.MAX_VALUE

    /** True once the choice is final (no more timing). */
    val settled: Boolean get() = stage == Stage.SETTLED

    /** The processor to start on. */
    fun first(): Processor = when (choice) {
        ProcessingChoice.CPU -> Processor.CPU
        ProcessingChoice.GPU -> Processor.GPU
        ProcessingChoice.AUTO -> remembered ?: Processor.GPU
    }

    /** Creating a detector on [p] threw. */
    fun createFailed(p: Processor): Step {
        if (p == Processor.CPU) return Step.GiveUp
        stage = Stage.SETTLED
        return Step.Use(Processor.CPU, remember = choice == ProcessingChoice.AUTO)
    }

    /** A detection on [p] answered after [inferenceMs], at [nowMs]. */
    fun result(p: Processor, inferenceMs: Long, nowMs: Long): Step {
        successes++
        if (stage == Stage.SETTLED) return Step.Stay
        if (since == NONE) since = nowMs
        samples += inferenceMs
        if (nowMs - since < probeMs || samples.size < minSamples) return Step.Stay
        val median = median(samples)
        return when (stage) {
            Stage.GPU_PROBE -> when {
                p != Processor.GPU -> Step.Stay
                median > budgetMs -> settle(Processor.CPU)
                median <= fastMs -> settle(Processor.GPU)
                else -> {
                    gpuMedian = median
                    stage = Stage.CPU_PROBE
                    restart()
                    Step.Use(Processor.CPU)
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

    /** A detection on [p] failed. Only the GPU's first answers can send it back to the CPU. */
    fun error(p: Processor): Step {
        if (p != Processor.GPU || successes > 0) return Step.Stay
        failures++
        if (failures < failLimit) return Step.Stay
        stage = Stage.SETTLED
        return Step.Use(Processor.CPU, remember = choice == ProcessingChoice.AUTO)
    }

    /** Final: use [p] (switching to it if it isn't running) and remember it for this phone. */
    private fun settle(p: Processor): Step {
        stage = Stage.SETTLED
        return Step.Use(p, remember = true)
    }

    private fun restart() {
        samples.clear(); since = NONE; successes = 0; failures = 0
    }

    companion object {
        private const val NONE = Long.MIN_VALUE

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
) {
    /** The processor of the detector attached now (null before the first, or after a failure). */
    @Volatile var active: Processor? = null
        private set

    /** True once a detector is running. */
    val running: Boolean get() = active != null

    init {
        pipeline.onDetection = { ok, ms -> post { judge(ok, ms) } }
    }

    /** Creates the first detector (again, after Retry: the old one is closed first). */
    fun start() = post { open(active ?: chooser.first()) }

    private fun post(block: () -> Unit) {
        try {
            executor.execute(block)
        } catch (_: RejectedExecutionException) {
            // The coach thread has shut down.
        }
    }

    private fun judge(ok: Boolean, ms: Long) {
        val p = active ?: return
        if (pipeline.isEnded) return
        handle(if (ok) chooser.result(p, ms, clock()) else chooser.error(p))
    }

    private fun handle(step: DelegateChooser.Step) {
        when (step) {
            DelegateChooser.Step.Stay -> Unit
            DelegateChooser.Step.GiveUp -> { active = null; failed() }
            is DelegateChooser.Step.Use -> {
                if (step.to != active) open(step.to)
                if (step.remember && active == step.to) remember(step.to)
            }
        }
    }

    /** On [executor]: close the current detector, then make one on [p] (or follow the chooser if that throws). */
    private fun open(p: Processor) {
        pipeline.detach()?.let { runCatching { it.close() } }
        active = null
        val l = try {
            create(p)
        } catch (e: Throwable) {
            null
        }
        if (l == null) {
            handle(chooser.createFailed(p))
            return
        }
        active = p
        pipeline.processor = p.name
        pipeline.attach(l)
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
