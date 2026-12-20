package app.klabs.kinetry.core.testing

import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.pose.Landmark
import app.klabs.kinetry.core.pose.PoseFrame
import kotlin.random.Random

/**
 * Adversarial transforms on synthetic frames: frame rates, drops, timestamp glitches, turning
 * round, walking toward the camera, partial occlusion and corrupt landmarks.
 */
object FrameOps {
    /** Anatomical left ↔ right landmark index pairs (face, arms, hands, legs, feet). */
    private val pairs = listOf(1 to 4, 2 to 5, 3 to 6, 7 to 8, 9 to 10, 11 to 12, 13 to 14, 15 to 16, 17 to 18, 19 to 20, 21 to 22, 23 to 24, 25 to 26, 27 to 28, 29 to 30, 31 to 32)
    private val swap: IntArray = IntArray(33) { it }.also { a -> pairs.forEach { (l, r) -> a[l] = r; a[r] = l } }

    /** Left-side landmark indices of the main joints (shoulder, elbow, wrist, hip, knee, ankle, heel, toe). */
    val LEFT_BODY = intArrayOf(11, 13, 15, 23, 25, 27, 29, 31)
    val RIGHT_BODY = intArrayOf(12, 14, 16, 24, 26, 28, 30, 32)

    /**
     * The same movement filmed with the user turned round: the image is mirrored and the anatomical
     * sides swap, so the right side is now nearer the camera (side view) or on screen-left (front view).
     */
    fun turnAround(f: PoseFrame): PoseFrame {
        if (f.isEmpty) return f
        val out = List(33) { i -> f.landmarks[swap[i]].let { it.copy(x = 1f - it.x) } }
        return f.copy(landmarks = out)
    }

    /** Scales the figure about the bottom-centre of the image (walking toward the camera when [k] > 1). */
    fun scale(f: PoseFrame, k: Double, cx: Double = 0.5, cy: Double = 0.93): PoseFrame {
        if (f.isEmpty) return f
        return f.copy(landmarks = f.landmarks.map {
            it.copy(x = (cx + (it.x - cx) * k).toFloat(), y = (cy + (it.y - cy) * k).toFloat())
        })
    }

    /** Shifts every landmark by ([dx], [dy]) in normalised units. */
    fun shift(f: PoseFrame, dx: Double, dy: Double): PoseFrame =
        if (f.isEmpty) f else f.copy(landmarks = f.landmarks.map { it.copy(x = (it.x + dx).toFloat(), y = (it.y + dy).toFloat()) })

    /** Replaces landmarks [idx] with [change]. */
    fun edit(f: PoseFrame, idx: IntArray, change: (Landmark) -> Landmark): PoseFrame {
        if (f.isEmpty) return f
        val set = idx.toSet()
        return f.copy(landmarks = f.landmarks.mapIndexed { i, l -> if (i in set) change(l) else l })
    }

    /** Sets the visibility of [idx]. */
    fun visibility(f: PoseFrame, idx: IntArray, v: Float) = edit(f, idx) { it.copy(visibility = v) }

    /** Gives the frame a new timestamp. */
    fun at(f: PoseFrame, t: Long) = f.copy(timestampMs = t)

    /** Drops each frame with probability [p] (frames are lost, not replaced by empty ones). */
    fun drop(frames: List<PoseFrame>, p: Double, seed: Int = 3): List<PoseFrame> {
        val r = Random(seed)
        return frames.filter { r.nextDouble() >= p }
    }
}

/**
 * Frames at [fps] from [startMs] for [durationMs]. [pose] returns null for "no person".
 * [jitterFrac] is the landmark noise standard deviation as a fraction of the image height.
 */
fun SyntheticPose.at(
    fps: Int, startMs: Long, durationMs: Long, jitterFrac: Double = 0.0,
    level: Pair<GlyphPoint, GlyphPoint>? = null, visibility: (Long) -> Float = { 0.95f }, pose: (Long) -> GlyphPose?,
): List<app.klabs.kinetry.core.pose.PoseFrame> {
    jitterPx = jitterFrac * height
    val out = mutableListOf<app.klabs.kinetry.core.pose.PoseFrame>()
    var i = 0L
    while (true) {
        val t = startMs + i * 1000 / fps
        if (t >= startMs + durationMs) break
        val p = pose(t)
        out += if (p == null) empty(t) else frame(t, p, level, visibility(t))
        i++
    }
    return out
}
