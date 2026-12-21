package app.klabs.kinetry.core.pose

import app.klabs.kinetry.core.geom.Side

/**
 * Landmark gating: a landmark is usable when it is visible enough and not at the image edge.
 * Defaults follow research-pose.md §3: visibility ≥ 0.5 (0.6 for form cues), 0.02 < x, y < 0.98.
 */
object VisibilityGate {
    const val MIN_VISIBILITY = 0.5f
    const val MIN_VISIBILITY_FOR_CUES = 0.6f
    const val EDGE_MARGIN = 0.02f

    /** True if [lm] is visible and inside the frame margins. */
    fun usable(lm: Landmark, minVisibility: Float = MIN_VISIBILITY, margin: Float = EDGE_MARGIN): Boolean =
        lm.visibility >= minVisibility && lm.x > margin && lm.x < 1 - margin && lm.y > margin && lm.y < 1 - margin

    /** True if every landmark in [indices] of [frame] is usable (false for an empty frame). */
    fun allUsable(frame: PoseFrame, indices: IntArray, minVisibility: Float = MIN_VISIBILITY): Boolean =
        !frame.isEmpty && indices.all { usable(frame[it], minVisibility) }

    /** [allUsable] for two landmarks, without allocating. */
    fun allUsable(frame: PoseFrame, a: Int, b: Int, minVisibility: Float = MIN_VISIBILITY): Boolean =
        !frame.isEmpty && usable(frame[a], minVisibility) && usable(frame[b], minVisibility)

    /** [allUsable] for three landmarks, without allocating. */
    fun allUsable(frame: PoseFrame, a: Int, b: Int, c: Int, minVisibility: Float = MIN_VISIBILITY): Boolean =
        !frame.isEmpty && usable(frame[a], minVisibility) && usable(frame[b], minVisibility) && usable(frame[c], minVisibility)

    /**
     * Visibility for a landmark's *position* only (e.g. which ankle is in front), not for angles or
     * cues. MediaPipe still estimates an occluded far-side joint with visibility 0.3–0.5.
     */
    const val MIN_VISIBILITY_FOR_POSITION = 0.25f

    /** Mean visibility of [indices] (0 for an empty frame). */
    fun meanVisibility(frame: PoseFrame, indices: IntArray): Double =
        if (frame.isEmpty || indices.isEmpty()) 0.0 else indices.sumOf { frame[it].visibility.toDouble() } / indices.size

    /** Mean presence of [indices] (0 for an empty frame). */
    fun meanPresence(frame: PoseFrame, indices: IntArray): Double =
        if (frame.isEmpty || indices.isEmpty()) 0.0 else indices.sumOf { frame[it].presence.toDouble() } / indices.size
}

/**
 * Picks the body side nearer the camera for side-view exercises, with hysteresis so it doesn't flip
 * every frame: it switches only when the other side's mean visibility is at least [margin] higher
 * for at least [holdMs] (research-pose.md §5.2: 0.15 for 0.5 s).
 *
 * Score = mean visibility of shoulder, elbow, wrist, hip, knee and ankle.
 */
class SideSelector(
    private val margin: Double = 0.15,
    private val holdMs: Long = 500,
    private val landmarks: (PoseLandmark.SideIndex) -> IntArray = { it.main },
) {
    /** The current side, or null before the first non-empty frame. */
    var side: Side? = null
        private set

    private var challengerSince: Long? = null

    /** Updates with [frame] and returns the chosen side (null until a person is seen). */
    fun update(frame: PoseFrame): Side? {
        if (frame.isEmpty) return side
        val l = score(frame, Side.LEFT, landmarks)
        val r = score(frame, Side.RIGHT, landmarks)
        val current = side
        if (current == null) {
            side = if (r > l) Side.RIGHT else Side.LEFT
            return side
        }
        val mine = if (current == Side.LEFT) l else r
        val other = if (current == Side.LEFT) r else l
        if (other >= mine + margin) {
            val since = challengerSince ?: frame.timestampMs.also { challengerSince = it }
            if (frame.timestampMs - since >= holdMs) {
                side = current.other
                challengerSince = null
            }
        } else {
            challengerSince = null
        }
        return side
    }

    /** Forgets the current side. */
    fun reset() {
        side = null; challengerSince = null
    }

    companion object {
        /** Hip, knee and ankle indices for leg-focused side-view exercises (e.g. squats). */
        val LEG: (PoseLandmark.SideIndex) -> IntArray = { intArrayOf(it.hip, it.knee, it.ankle) }

        /** Visibility score of one side. */
        fun score(
            frame: PoseFrame,
            side: Side,
            landmarks: (PoseLandmark.SideIndex) -> IntArray = { it.main },
        ): Double {
            if (frame.isEmpty) return 0.0
            val indices = landmarks(PoseLandmark.of(side))
            var sum = 0.0
            for (i in indices) sum += frame[i].visibility.toDouble()
            return sum / indices.size
        }
    }
}
