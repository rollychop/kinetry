package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CoachState
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.RepEvent
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.FrameTime
import app.klabs.kinetry.core.pose.PoseFrame
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Turns a camera set into `.krec` chunk bodies (see [ReplayFormat]): every frame the coach judged, with
 * its coach state, and the set's rep, cue, side-switch and camera events. No I/O and no deflate, so it is
 * cheap enough for the coach thread (a few µs a frame, no allocation once its buffers have grown) and
 * testable on the JVM. Not thread-safe: call it from the coach thread only.
 *
 * Feed it each frame with the [CoachState] the coach returned for it ([frame]); take cut chunk bodies with
 * [takeChunk] and the last ones with [finish]. It only ever sees landmarks and numbers: it has no way to
 * take a picture.
 */
class ReplayEncoder(val header: RecordingHeader) {
    private val n = ReplayFormat.N
    private val body = ByteSink(8 * 1024)
    private val rec = ByteSink(512)
    private val cur = IntArray(4 * n)
    private val prev = IntArray(4 * n)
    private var havePrev = false
    private val ready = ArrayDeque<ByteArray>()

    private var chunkStartT = NONE
    private var chunkLastT = NONE
    private var lastT = NONE
    private var elapsedMs = 0L

    private var lastCue: String? = null
    private var cueWritten = false
    private var camW = -1
    private var camH = -1
    private var camFront: Boolean? = null
    private var lastRepsBySide: Map<Side, Int> = emptyMap()

    // Key angle of the frames since the last attempt, for its range and its bottom time.
    private var winT = LongArray(256)
    private var winK = FloatArray(256)
    private var winN = 0

    /** Front camera in use now; a change writes a CAMERA record before the next frame. */
    @Volatile var front: Boolean = header.front

    /** Frames written. */
    var frames = 0
        private set

    /** Counted reps and no-reps written. */
    var reps = 0
        private set
    var noReps = 0
        private set
    private var attempts = 0

    /** Frame time covered, gaps over 2 s counted as 2 s (as the coach counts active time). */
    val durationMs: Long get() = elapsedMs

    /** Why recording stopped early (a [ReplayFormat] TRUNC_ code), or 0. */
    var truncated = 0
        private set
    private var finished = false

    /** False once truncated or finished: frames and events are no longer written. */
    val recording: Boolean get() = truncated == 0 && !finished

    /** The file's first bytes (magic, version, header). */
    fun preamble(): ByteArray = ReplayFormat.preamble(header)

    /**
     * Records [frame] and what the coach made of it ([state]). Returns false when it wasn't written: a stale
     * frame (as [app.klabs.kinetry.core.coach.CoachSession] ignores it), or recording has stopped.
     */
    fun frame(frame: PoseFrame, state: CoachState): Boolean {
        if (!recording) return false
        val t = frame.timestampMs
        if (lastT != NONE && FrameTime.isStale(t, lastT)) return false
        val add = if (lastT != NONE && t > lastT) minOf(t - lastT, MAX_GAP_MS) else 0L
        if (elapsedMs + add > ReplayFormat.MAX_SET_MS || frames >= ReplayFormat.MAX_FRAMES) {
            truncate(t, ReplayFormat.TRUNC_CAP)
            return false
        }
        elapsedMs += add
        if (chunkStartT != NONE && (t - chunkStartT >= ReplayFormat.CHUNK_MS || t < chunkStartT || body.size >= ReplayFormat.CHUNK_MAX_BODY)) cut()
        if (chunkStartT == NONE) chunkStartT = t
        val f = front
        if (frame.width != camW || frame.height != camH || f != camFront) {
            camW = frame.width; camH = frame.height; camFront = f
            rec.reset(); rec.zz(t); rec.varint(camW); rec.varint(camH); rec.u8(if (f) 1 else 0)
            put(ReplayFormat.CAMERA)
        }
        writeFrame(frame, state, t)
        lastT = t
        frames++
        events(state, t)
        return true
    }

    private fun writeFrame(frame: PoseFrame, state: CoachState, t: Long) {
        rec.reset()
        if (chunkLastT == NONE) rec.zz(t) else rec.zz(t - chunkLastT)
        chunkLastT = t
        val pose = !frame.isEmpty
        var bits = 0
        if (pose) bits = bits or ReplayFormat.B_POSE
        if (state.tracking) bits = bits or ReplayFormat.B_TRACKING
        if (state.ready) bits = bits or ReplayFormat.B_READY
        if (state.framing == FramingStatus.OK) bits = bits or ReplayFormat.B_FRAMED
        bits = bits or (sideCode(state.side) shl 4) or (sideCode(state.workingSide) shl 6)
        val key = state.keyAngle?.takeIf { it.isFinite() }
        val hold = state.holdPhase
        var flags = 0
        if (key != null) flags = flags or ReplayFormat.F_KEY
        if (hold != null) flags = flags or ReplayFormat.F_HOLD or ((hold.ordinal + 1) shl 2)
        val keyframe = pose && !havePrev
        if (keyframe) flags = flags or ReplayFormat.F_KEYFRAME
        rec.u8(bits)
        rec.u8(flags)
        if (key != null) rec.zz((key * 10).roundToLong())
        if (hold != null) rec.varint((state.holdSeconds.coerceAtLeast(0.0) * 10).roundToLong())
        if (pose) {
            quantise(frame)
            for (i in cur.indices) rec.zz(if (keyframe) cur[i] else cur[i] - prev[i])
            System.arraycopy(cur, 0, prev, 0, cur.size)
            havePrev = true
        }
        put(ReplayFormat.FRAME)
        if (key != null) window(t, key.toFloat()) else window(t, Float.NaN)
    }

    private fun quantise(frame: PoseFrame) {
        for (j in 0 until n) {
            val l = frame[ReplayFormat.LANDMARKS[j]]
            cur[j] = coord(l.x)
            cur[n + j] = coord(l.y)
            cur[2 * n + j] = prob(l.visibility)
            cur[3 * n + j] = prob(l.presence)
        }
    }

    private fun window(t: Long, k: Float) {
        if (winN == winT.size) {
            if (winN >= MAX_WINDOW) {
                // A very long window: keep its later half.
                val half = winN / 2
                System.arraycopy(winT, half, winT, 0, winN - half)
                System.arraycopy(winK, half, winK, 0, winN - half)
                winN -= half
            } else {
                winT = winT.copyOf(winN * 2); winK = winK.copyOf(winN * 2)
            }
        }
        winT[winN] = t; winK[winN] = k; winN++
    }

    private fun events(state: CoachState, t: Long) {
        when (val e = state.event) {
            is RepEvent.Rep, is RepEvent.NoRep -> rep(e, state, t)
            else -> Unit
        }
        if (state.repsBySide != lastRepsBySide) lastRepsBySide = state.repsBySide
        val shown = state.cue?.key.orEmpty()
        if (!cueWritten || shown != lastCue) {
            cueWritten = true
            lastCue = shown
            cue(t, false, state.cue?.priority?.ordinal, shown)
        }
        state.spoken?.let { cue(t, true, it.priority.ordinal, it.key) }
    }

    private fun rep(e: RepEvent, state: CoachState, t: Long) {
        val counted = e is RepEvent.Rep
        attempts++
        if (counted) reps++ else noReps++
        // The side whose count went up on this frame (lunge front leg); none for no-reps.
        val side = if (counted) state.repsBySide.entries.firstOrNull { (s, c) -> c > (lastRepsBySide[s] ?: 0) }?.key else null
        var lo = Float.NaN
        var hi = Float.NaN
        var loT = e.endMs
        var hiT = e.endMs
        var startK = Float.NaN
        for (i in 0 until winN) {
            val ti = winT[i]
            val k = winK[i]
            if (ti < e.startMs || ti > e.endMs || k.isNaN()) continue
            if (startK.isNaN()) startK = k
            if (lo.isNaN() || k < lo) { lo = k; loT = ti }
            if (hi.isNaN() || k > hi) { hi = k; hiT = ti }
        }
        // The bottom is the extreme farther from where the attempt started (min for a squat, max for a bridge).
        val bottom = if (startK.isNaN() || abs(startK - lo) >= abs(startK - hi)) loT else hiT
        rec.reset()
        rec.zz(t); rec.varint(attempts); rec.u8(if (counted) 1 else 0)
        rec.u8((e as? RepEvent.NoRep)?.reason?.ordinal?.plus(1) ?: 0)
        rec.zz(e.startMs); rec.zz(e.endMs); rec.zz(bottom)
        rec.f32(e.min.toFloat()); rec.f32(e.max.toFloat())
        rec.f32(lo); rec.f32(hi)
        rec.u8(sideCode(side))
        put(ReplayFormat.REP)
        winN = 0
    }

    private fun cue(t: Long, spoken: Boolean, priority: Int?, key: String) {
        val k = key.toByteArray(Charsets.UTF_8).let { if (it.size > 255) it.copyOf(255) else it }
        rec.reset()
        rec.zz(t); rec.u8(if (spoken) 1 else 0); rec.u8(priority?.plus(1) ?: 0); rec.u8(k.size); rec.write(k)
        put(ReplayFormat.CUE)
    }

    /** The one-sided hold's first side is done ("Switch sides" showed). */
    fun switchSides(t: Long) {
        if (!recording) return
        rec.reset(); rec.zz(t)
        put(ReplayFormat.SWITCH_SIDES)
    }

    /**
     * Stops recording early for [reason] (a [ReplayFormat] TRUNC_ code): a TRUNCATED record ends the frames.
     * The chunk holding it can be taken with [takeChunk] at once.
     */
    fun truncate(t: Long, reason: Int) {
        if (!recording) return
        rec.reset(); rec.zz(t); rec.u8(reason)
        put(ReplayFormat.TRUNCATED)
        truncated = reason
        cut()
    }

    /** A chunk body that is complete (cut), or null. */
    fun takeChunk(): ByteArray? = ready.removeFirstOrNull()

    /** Ends the replay with an END record; returns every chunk body not yet taken. Later calls return nothing. */
    fun finish(): List<ByteArray> {
        if (!finished) {
            finished = true
            rec.reset(); rec.varint(frames); rec.varint(elapsedMs); rec.varint(reps); rec.varint(noReps)
            put(ReplayFormat.END)
            cut()
        }
        return buildList { while (true) add(ready.removeFirstOrNull() ?: break) }
    }

    private fun put(tag: Int) {
        body.u8(tag)
        body.varint(rec.size)
        body.write(rec.bytes, 0, rec.size)
    }

    private fun cut() {
        if (body.size > 0) ready.addLast(body.toByteArray())
        body.reset()
        chunkStartT = NONE
        chunkLastT = NONE
        havePrev = false
        // Every chunk names its camera and restates the shown cue, so it reads alone.
        camW = -1
        cueWritten = false
    }

    companion object {
        private const val NONE = Long.MIN_VALUE

        /** Frame gaps count at most this much toward the 30-minute cap (the app was away). */
        private const val MAX_GAP_MS = 2_000L

        private const val MAX_WINDOW = 4096

        fun sideCode(s: Side?): Int = when (s) { null -> 0; Side.LEFT -> 1; Side.RIGHT -> 2 }

        fun sideOf(code: Int): Side? = when (code) { 1 -> Side.LEFT; 2 -> Side.RIGHT; else -> null }

        /** A coordinate as stored: round(v × 10 000) of v clamped to [-1, 2]; NaN reads as -1. */
        fun coord(v: Float): Int {
            val c = if (v.isNaN()) ReplayFormat.COORD_MIN else v.coerceIn(ReplayFormat.COORD_MIN, ReplayFormat.COORD_MAX)
            return (c * ReplayFormat.COORD_SCALE).roundToInt()
        }

        /**
         * A probability as stored: the largest k in 0..100 with k / 100f ≤ v, so any gate at a multiple of
         * 0.01 (0.25, 0.5, 0.6) gives the same answer on the replay as it did live.
         */
        fun prob(v: Float): Int {
            if (v.isNaN() || v <= 0f) return 0
            if (v >= 1f) return ReplayFormat.PROB_SCALE
            var k = floor(v * ReplayFormat.PROB_SCALE).toInt().coerceIn(0, ReplayFormat.PROB_SCALE)
            while (k < ReplayFormat.PROB_SCALE && (k + 1) / ReplayFormat.PROB_SCALE.toFloat() <= v) k++
            while (k > 0 && k / ReplayFormat.PROB_SCALE.toFloat() > v) k--
            return k
        }
    }
}
