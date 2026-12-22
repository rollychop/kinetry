package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.HoldPhase
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.Landmark
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark

/** A rectangle in normalised image coordinates. */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    companion object {
        val FULL = NormRect(0f, 0f, 1f, 1f)
    }
}

/**
 * Playback maths for a [Replay], in *play time*: ms from the first frame, with any gap between frames
 * counted as at most [MAX_GAP_MS] (the app was away) and a clock restart as no time, so the scrubber is
 * monotonic and short. Pure, so it is tested on the JVM.
 */
class ReplayTimeline(val replay: Replay) {
    /** An attempt, placed in play time. */
    data class Attempt(
        val index: Int, val counted: Boolean, val reason: NoRepReason?, val startMs: Long, val endMs: Long, val bottomMs: Long,
        val min: Float, val max: Float, val side: Side?,
        /** The key angle at the bottom (the extreme farther from where it started); NaN when not seen. */
        val bottomAngle: Float = Float.NaN,
    )

    /** A shown cue from [atMs] on ([key] empty: none). */
    data class CueMark(val atMs: Long, val key: String, val priority: CuePriority?)

    /** What the scrubber marks. */
    sealed interface Marker {
        val atMs: Long
        data class Rep(override val atMs: Long, val attempt: Attempt) : Marker
        data class Fault(override val atMs: Long, val key: String) : Marker
        data class SwitchSides(override val atMs: Long) : Marker
    }

    private val count = replay.frameCount

    /** Play time of each frame. */
    val play: LongArray = LongArray(count).also { p ->
        for (i in 1 until count) {
            val d = replay.time(i) - replay.time(i - 1)
            p[i] = p[i - 1] + d.coerceIn(0, MAX_GAP_MS)
        }
    }

    val durationMs: Long = if (count == 0) 0 else play[count - 1]

    /** Play time of raw frame time [t], placed by searching back from frame [near] (where its event was written). */
    private fun playOf(t: Long, near: Int): Long {
        if (count == 0) return 0
        var j = near.coerceIn(0, count - 1)
        while (j > 0 && replay.time(j) > t && replay.time(j - 1) <= replay.time(j)) j--
        val extra = (t - replay.time(j)).coerceIn(0, MAX_GAP_MS)
        return (play[j] + extra).coerceAtMost(durationMs)
    }

    val attempts: List<Attempt> = replay.reps.map { r ->
        val at = r.frameIndex
        val bottom = playOf(r.bottomMs, at)
        val key = indexAt(bottom).takeIf { it >= 0 }?.let { replay.keyAngle(it) }?.toFloat() ?: Float.NaN
        Attempt(r.index, r.counted, r.reason, playOf(r.startMs, at), playOf(r.endMs, at), bottom, r.min, r.max, r.side, key)
    }

    /** The shown cue over time (a cue each chunk restates is not a new mark). */
    val cues: List<CueMark> = replay.events.filterIsInstance<ReplayEvent.CueEvent>().filter { !it.spoken }
        .map { CueMark(if (it.frameIndex < 0) 0 else play[it.frameIndex], it.key, it.priority) }
        .fold(mutableListOf<CueMark>()) { acc, m -> if (acc.lastOrNull()?.key != m.key) acc += m; acc }

    val switches: List<Long> = replay.events.filterIsInstance<ReplayEvent.SwitchSides>().map { if (it.frameIndex < 0) 0 else play[it.frameIndex] }

    /** Hold spans out of form after the hold had started (GRACE or PAUSED), as [start, end) play times. */
    val lostForm: List<LongRange> = buildList {
        var started = false
        var from = -1L
        for (i in 0 until count) {
            val ph = replay.holdPhase(i)
            if (ph == HoldPhase.HOLDING) started = true
            val out = started && (ph == HoldPhase.GRACE || ph == HoldPhase.PAUSED)
            if (out && from < 0) from = play[i]
            if (!out && from >= 0) { add(from until play[i]); from = -1 }
        }
        if (from >= 0) add(from until durationMs + 1)
    }

    /** Scrubber marks: every attempt at its bottom, fault cues where they start, side switches. */
    fun markers(): List<Marker> = buildList {
        attempts.forEach { add(Marker.Rep(it.bottomMs, it)) }
        cues.filter { it.key.isNotEmpty() && it.priority != null && it.priority != CuePriority.INFO }.forEach { add(Marker.Fault(it.atMs, it.key)) }
        switches.forEach { add(Marker.SwitchSides(it)) }
    }.sortedBy { it.atMs }

    /** The last frame at or before [t] (0 before the start). */
    fun indexAt(t: Long): Int {
        if (count == 0) return -1
        var lo = 0
        var hi = count - 1
        if (t <= play[0]) return 0
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (play[mid] <= t) lo = mid else hi = mid - 1
        }
        return lo
    }

    /**
     * The pose to draw at [t]: between two frames at most [INTERPOLATE_MS] apart, each point both frames see
     * (visibility ≥ 0.25) is interpolated; otherwise the earlier frame is held. Null when there are no frames.
     */
    fun frameAt(t: Long, interpolate: Boolean = true): PoseFrame? {
        val i = indexAt(t)
        if (i < 0) return null
        val a = replay.frame(i)
        if (!interpolate || i + 1 >= count || a.isEmpty) return a
        val gap = play[i + 1] - play[i]
        if (gap <= 0 || gap > INTERPOLATE_MS || !replay.hasPose(i + 1)) return a
        val k = ((t - play[i]).toFloat() / gap).coerceIn(0f, 1f)
        if (k == 0f) return a
        val b = replay.frame(i + 1)
        val out = ArrayList<Landmark>(PoseLandmark.COUNT)
        for (j in 0 until PoseLandmark.COUNT) {
            val la = a[j]
            val lb = b[j]
            out += if (la.visibility >= MIN_VIS && lb.visibility >= MIN_VIS) {
                la.copy(x = la.x + (lb.x - la.x) * k, y = la.y + (lb.y - la.y) * k)
            } else {
                la
            }
        }
        return a.copy(landmarks = out)
    }

    /** Counted reps finished by [t]. */
    fun repCountAt(t: Long): Int = attempts.count { it.counted && it.endMs <= t }

    fun noRepCountAt(t: Long): Int = attempts.count { !it.counted && it.endMs <= t }

    /** The cue shown at [t], or null. */
    fun cueAt(t: Long): CueMark? = cues.lastOrNull { it.atMs <= t }?.takeIf { it.key.isNotEmpty() }

    /** The attempt in progress or last finished at [t] (for the rep number in announcements). */
    fun attemptAt(t: Long): Attempt? = attempts.lastOrNull { it.startMs <= t }

    /** The next attempt starting after [t] (one starting within [NEXT_SLACK_MS] counts as already reached). */
    fun nextAttempt(t: Long): Attempt? = attempts.firstOrNull { it.startMs > t + NEXT_SLACK_MS }

    /** The attempt to jump back to: the one in progress, or the one before when already at its start. */
    fun prevAttempt(t: Long): Attempt? = attempts.lastOrNull { it.startMs < t - JUMP_SLACK_MS }

    /** The attempt to open on (reduced motion): the first one's bottom, so the still frame means something. */
    fun openingMs(): Long = attempts.firstOrNull()?.bottomMs ?: 0L

    /**
     * The part of the image to show: the box round every point seen clearly (visibility ≥ 0.5) over the
     * whole replay, padded 12%, at least 0.4 of the image high, in the image's pixel aspect. Fixed for the
     * whole replay, so the figure doesn't pump. Worked out once.
     */
    val frame: NormRect by lazy { autoFrame() }

    /** Computes [frame]; O(frames × 23), so read [frame] off the main thread first. */
    fun autoFrame(): NormRect {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in 0 until count) {
            if (!replay.hasPose(i)) continue
            for (s in 0 until ReplayFormat.N) {
                if (replay.visibility(i, s) < 0.5f) continue
                val x = replay.x(i, s); val y = replay.y(i, s)
                if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y
            }
        }
        if (l > r || t > b) return NormRect.FULL
        val padX = (r - l) * PAD
        val padY = (b - t) * PAD
        l -= padX; r += padX; t -= padY; b += padY
        if (b - t < MIN_HEIGHT) {
            val c = (t + b) / 2
            t = c - MIN_HEIGHT / 2; b = c + MIN_HEIGHT / 2
        }
        // Keep a sensible width too: at least as wide, in pixels, as a third of its height.
        val cam = replay.cameraAt(0)
        val aspect = cam.height.toFloat() / cam.width
        val minW = (b - t) * aspect / 3f
        if (r - l < minW) {
            val c = (l + r) / 2
            l = c - minW / 2; r = c + minW / 2
        }
        return NormRect(l, t, r, b)
    }

    companion object {
        /** Gaps longer than this count as this much play time. */
        const val MAX_GAP_MS = 2_000L

        /** Frames further apart than this are not interpolated. */
        const val INTERPOLATE_MS = 150L
        private const val MIN_VIS = 0.25f
        private const val PAD = 0.12f
        private const val MIN_HEIGHT = 0.4f
        private const val JUMP_SLACK_MS = 300L

        /** Small, so Next never skips an attempt that hasn't started yet. */
        private const val NEXT_SLACK_MS = 30L

        /** The playhead after [wallMs] of real time at [speed] (0.5, 1 or 2), stopping at [durationMs]. */
        fun advance(playheadMs: Long, wallMs: Long, speed: Float, durationMs: Long): Long =
            (playheadMs + (wallMs * speed).toLong()).coerceIn(0, durationMs)

        /**
         * The playhead [elapsedNanos] of real time after it was at [baseMs], at [speed]: worked out from the
         * base each frame, so no rounding piles up (whole-ms steps at 60 Hz ran 4 % slow).
         */
        fun advanceNanos(baseMs: Long, elapsedNanos: Long, speed: Float, durationMs: Long): Long =
            (baseMs + (elapsedNanos * speed.toDouble() / 1_000_000.0).toLong()).coerceIn(0, durationMs)
    }
}
