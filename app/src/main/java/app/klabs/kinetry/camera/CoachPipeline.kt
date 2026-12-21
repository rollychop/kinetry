package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.CoachSession
import app.klabs.kinetry.core.coach.CoachState
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.FramingCheck
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.coach.RepEvent
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.Landmark
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * A pose detector that answers later (MediaPipe's LIVE_STREAM mode). [I] is its input: a bitmap in the
 * app, a prepared frame in tests. Results go to the [CoachPipeline] it was made for.
 */
interface Landmarker<I> : Closeable {
    /** Starts detecting [input]; the result (or error) is reported later, on any thread. */
    fun detectAsync(input: I, timestampMs: Long)
}

/**
 * One detection: landmarks in the upright, UNMIRRORED image ([width] × [height] pixels), empty when
 * nobody was found. [inferenceMs] is the time from handing the frame over to the result.
 */
class PoseResult(
    val timestampMs: Long,
    val landmarks: List<Landmark>,
    val width: Int,
    val height: Int,
    val inferenceMs: Long,
)

/** Where a camera set is. */
enum class CoachPhase {
    /** Getting into frame; nothing is counted. */
    SETUP,

    /** Framed for a moment: 3, 2, 1. */
    COUNTDOWN,

    /** Counting and cueing. */
    LIVE,

    /** Ended; the summary is shown. */
    ENDED,
}

/**
 * What the camera screen draws, published at most ~30 times a second.
 *
 * @property countdown 3, 2 or 1 during the countdown.
 * @property framing during setup, the (lightly debounced) framing check; when live, the coach's.
 * @property segments 0–5: head, shoulders, hips, knees and feet in frame (the framing meter).
 * @property state the coach's state, once live.
 * @property pose the latest landmarks.
 * @property switchSides true for a moment when a one-sided hold has done its first side.
 */
data class CoachFeed(
    val phase: CoachPhase = CoachPhase.SETUP,
    val countdown: Int? = null,
    val framing: FramingStatus = FramingStatus.NO_PERSON,
    val segments: Int = 0,
    val state: CoachState? = null,
    val pose: PoseFrame? = null,
    val switchSides: Boolean = false,
    val fps: Float = 0f,
    val inferenceMs: Float = 0f,
)

/** Moments the screen reacts to once each (haptics, voice, TalkBack, motion). */
sealed interface CoachEvent {
    data class Countdown(val n: Int) : CoachEvent
    object Started : CoachEvent
    data class Rep(val reps: Int, val side: Side?) : CoachEvent
    data class NoRep(val reason: NoRepReason) : CoachEvent

    /** The shown cue changed (null: nothing shown). */
    data class CueChanged(val cue: Cue?) : CoachEvent

    /** Say this now (voice cues), or tick when voice is off. Same words as the screen. */
    data class Speak(val cue: Cue) : CoachEvent
    object SwitchSides : CoachEvent
}

/**
 * The frame path of the camera coach: a busy gate in front of the detector (frames that arrive while a
 * detection is running are dropped, so nothing queues up on a slow phone), then — on [executor], the
 * one thread that ever touches the [CoachSession] — setup, a 3-2-1 countdown, coaching, and publishing
 * to [feed] (throttled to [minPublishMs]) and [events] (every moment, never throttled).
 *
 * @param clock a monotonic clock in ms (the busy timeout and the throttle).
 * @param holdTargetSec for one-sided holds, the time per side after which "Switch sides" shows.
 */
class CoachPipeline<I>(
    private val session: CoachSession,
    private val executor: Executor,
    private val clock: () -> Long,
    private val oneSided: Boolean = false,
    private val holdTargetSec: Int = 30,
    private val minPublishMs: Long = 33,
    private val busyTimeoutMs: Long = 600,
) {
    private var landmarker: Landmarker<I>? = null
    private val _feed = MutableStateFlow(CoachFeed())
    val feed: StateFlow<CoachFeed> = _feed.asStateFlow()
    private val _events = MutableSharedFlow<CoachEvent>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<CoachEvent> = _events.asSharedFlow()
    private val _error = MutableStateFlow<Throwable?>(null)

    /** A detector error (the screen offers to log by hand). */
    val error: StateFlow<Throwable?> = _error.asStateFlow()

    @Volatile private var busySince = NONE
    @Volatile private var stopped = false

    // Only touched on the executor.
    private val gate = SetupGate()
    private val stats = FrameStats()
    private var shownFraming = FramingStatus.NO_PERSON
    private var framingCandidate: FramingStatus? = null
    private var candidateSince = NONE
    private var lastPublish = NONE
    private var lastCueKey: String? = null
    private var lastCountdown: Int? = null
    private var switchShownAt = NONE
    private var switchDone = false
    private var phase = CoachPhase.SETUP

    /** Frames handed to the detector, and dropped because it was busy (for tests and the overlay). */
    @Volatile var offered = 0
        private set
    @Volatile var dropped = 0
        private set

    fun attach(l: Landmarker<I>) {
        landmarker = l
    }

    /**
     * A camera frame at [timestampMs]. [make] builds the detector input (e.g. converts the camera
     * buffer) and is called only when the frame will be used. Returns false when the frame was dropped.
     * Call from the camera's analysis thread.
     */
    fun offer(timestampMs: Long, make: () -> I?): Boolean {
        val l = landmarker
        if (stopped || l == null) return false
        val now = clock()
        val b = busySince
        if (b != NONE && now - b < busyTimeoutMs) {
            dropped++
            return false
        }
        val input = make() ?: return false
        busySince = now
        offered++
        try {
            l.detectAsync(input, timestampMs)
        } catch (e: Exception) {
            busySince = NONE
            onError(e)
            return false
        }
        return true
    }

    /** The detector's answer; may come on any thread. */
    fun onResult(r: PoseResult) {
        busySince = NONE
        if (stopped) return
        onThread { process(r) }
    }

    /** Runs [block] on the pipeline's thread; nothing once that thread has been shut down. */
    private fun onThread(block: () -> Unit) {
        try {
            executor.execute(block)
        } catch (_: RejectedExecutionException) {
            // Closed while a result was on its way.
        }
    }

    /** The detector failed. A failure on one frame isn't fatal; the screen shows it if no frames come. */
    fun onError(t: Throwable) {
        busySince = NONE
        _error.value = t
    }

    private fun process(r: PoseResult) {
        // Frames handed over before end() still count; end() itself runs after them on this thread.
        if (phase == CoachPhase.ENDED) return
        val frame = runCatching {
            PoseFrame(r.timestampMs, r.landmarks.takeIf { it.size == PoseLandmark.COUNT }.orEmpty(), r.width, r.height)
        }.getOrNull() ?: return
        val now = clock()
        stats.record(now, r.inferenceMs)
        var important = false
        var state: CoachState? = _feed.value.state
        var countdown: Int? = null
        var framing: FramingStatus
        when (phase) {
            CoachPhase.SETUP, CoachPhase.COUNTDOWN -> {
                val raw = FramingCheck.check(frame, session.coach.view, required = session.coach.requiredLandmarks)
                framing = debounceFraming(raw, frame.timestampMs)
                val g = gate.update(frame.timestampMs, raw == FramingStatus.OK)
                countdown = g.countdown
                if (g.phase != phase) important = true
                if (countdown != lastCountdown) {
                    countdown?.let { emit(CoachEvent.Countdown(it)) }
                    lastCountdown = countdown
                    important = true
                }
                phase = g.phase
                if (phase == CoachPhase.LIVE) {
                    session.reset()
                    emit(CoachEvent.Started)
                }
            }
            CoachPhase.LIVE -> {
                val s = session.update(frame)
                state = s
                framing = s.framing
                when (val ev = s.event) {
                    is RepEvent.Rep -> { emit(CoachEvent.Rep(s.reps, s.side)); important = true }
                    is RepEvent.NoRep -> { emit(CoachEvent.NoRep(ev.reason)); important = true }
                    else -> Unit
                }
                val key = s.cue?.key
                if (key != lastCueKey) {
                    lastCueKey = key
                    emit(CoachEvent.CueChanged(s.cue))
                    important = true
                }
                s.spoken?.let { emit(CoachEvent.Speak(it)) }
                if (oneSided && !switchDone) {
                    val first = s.holdSeconds
                    if (first >= holdTargetSec) {
                        switchDone = true
                        switchShownAt = now
                        emit(CoachEvent.SwitchSides)
                        emit(CoachEvent.Speak(SWITCH_SIDES))
                        important = true
                    }
                }
            }
            CoachPhase.ENDED -> return
        }
        val switching = switchShownAt != NONE && now - switchShownAt < SWITCH_SHOW_MS
        if (!important && lastPublish != NONE && now - lastPublish < minPublishMs) return
        lastPublish = now
        _feed.value = CoachFeed(
            phase = phase, countdown = countdown, framing = framing, segments = FramingMeter.segments(frame, session.coach.view),
            state = state, pose = frame, switchSides = switching, fps = stats.fps, inferenceMs = stats.inferenceMs,
        )
    }

    private fun debounceFraming(raw: FramingStatus, t: Long): FramingStatus {
        if (raw == shownFraming) {
            framingCandidate = null
        } else if (framingCandidate != raw) {
            framingCandidate = raw; candidateSince = t
        } else if (t - candidateSince >= SETUP_DEBOUNCE_MS) {
            shownFraming = raw; framingCandidate = null
        }
        return shownFraming
    }

    private fun emit(e: CoachEvent) {
        _events.tryEmit(e)
    }

    /** Skips the countdown and starts counting now (tests; a long-press on the countdown). */
    fun startNow() = onThread {
        if (phase == CoachPhase.SETUP || phase == CoachPhase.COUNTDOWN) {
            phase = CoachPhase.LIVE
            gate.forceLive()
            session.reset()
            emit(CoachEvent.Started)
            _feed.value = _feed.value.copy(phase = CoachPhase.LIVE, countdown = null)
        }
    }

    /**
     * Ends the set: no more frames are used, and [done] gets the summary on the pipeline's thread,
     * after every frame already handed over.
     */
    fun end(done: (SessionSummary) -> Unit) {
        stopped = true
        onThread {
            phase = CoachPhase.ENDED
            _feed.value = _feed.value.copy(phase = CoachPhase.ENDED)
            done(session.summary())
        }
    }

    /** True once [end] was called. */
    val isEnded: Boolean get() = stopped

    /** Closes the detector. */
    fun close() {
        stopped = true
        runCatching { landmarker?.close() }
        landmarker = null
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        private const val SETUP_DEBOUNCE_MS = 300L

        /** How long "Switch sides" stays up. */
        const val SWITCH_SHOW_MS = 2500L

        /** The cue spoken and shown when a one-sided hold has done its first side. */
        val SWITCH_SIDES = Cue("hold.switch_sides", "Switch sides", CuePriority.INFO)
    }
}

/**
 * Setup → 3-2-1 → live. The countdown starts once the whole body has been in frame for [holdMs], and
 * goes back to setup if the user leaves the frame for [loseMs] during it. Driven by frame time.
 */
class SetupGate(
    private val holdMs: Long = 1000,
    private val countdownMs: Long = 3000,
    private val loseMs: Long = 600,
) {
    data class Status(val phase: CoachPhase, val countdown: Int?)

    private var phase = CoachPhase.SETUP
    private var framedSince = NONE
    private var unframedSince = NONE
    private var countdownAt = NONE

    fun update(t: Long, framed: Boolean): Status {
        when (phase) {
            CoachPhase.SETUP -> {
                if (!framed) framedSince = NONE
                else if (framedSince == NONE) framedSince = t
                if (framed && t - framedSince >= holdMs) {
                    phase = CoachPhase.COUNTDOWN; countdownAt = t; unframedSince = NONE
                }
            }
            CoachPhase.COUNTDOWN -> {
                if (framed) unframedSince = NONE else if (unframedSince == NONE) unframedSince = t
                if (unframedSince != NONE && t - unframedSince >= loseMs) {
                    phase = CoachPhase.SETUP; framedSince = NONE; countdownAt = NONE
                } else if (t - countdownAt >= countdownMs) {
                    phase = CoachPhase.LIVE
                }
            }
            else -> Unit
        }
        val left = if (phase == CoachPhase.COUNTDOWN) ((countdownMs - (t - countdownAt) + 999) / 1000).toInt().coerceIn(1, 3) else null
        return Status(phase, left)
    }

    fun forceLive() {
        phase = CoachPhase.LIVE
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}

/** The framing meter's five segments: head, shoulders, hips, knees, feet. */
object FramingMeter {
    private val groups = listOf(
        intArrayOf(PoseLandmark.NOSE, PoseLandmark.NOSE),
        intArrayOf(PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER),
        intArrayOf(PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP),
        intArrayOf(PoseLandmark.LEFT_KNEE, PoseLandmark.RIGHT_KNEE),
        intArrayOf(PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE),
    )

    /** How many of the five parts are in frame (side view: either side; front view: both). */
    fun segments(frame: PoseFrame, view: app.klabs.kinetry.core.content.CameraView): Int {
        if (frame.isEmpty) return 0
        fun ok(i: Int): Boolean {
            val l = frame[i]
            return l.presence >= 0.5f && l.x in 0.02f..0.98f && l.y in 0.02f..0.98f
        }
        return groups.count { (a, b) ->
            if (view == app.klabs.kinetry.core.content.CameraView.FRONT) ok(a) && ok(b) else ok(a) || ok(b)
        }
    }
}
