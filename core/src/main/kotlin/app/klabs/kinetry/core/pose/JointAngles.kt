package app.klabs.kinetry.core.pose

import app.klabs.kinetry.core.geom.Side

/**
 * Joints the camera coach can measure. [key] is the name used in exercises.json camera targets.
 * Interior angles: knee = hip–knee–ankle, hip = shoulder–hip–knee, elbow = shoulder–elbow–wrist,
 * shoulder = hip–shoulder–elbow (0 = arm by the side, 90 = level, 180 = overhead).
 */
enum class JointId(val key: String, val side: Side?) {
    LEFT_KNEE("left_knee", Side.LEFT),
    RIGHT_KNEE("right_knee", Side.RIGHT),
    LEFT_HIP("left_hip", Side.LEFT),
    RIGHT_HIP("right_hip", Side.RIGHT),
    LEFT_ELBOW("left_elbow", Side.LEFT),
    RIGHT_ELBOW("right_elbow", Side.RIGHT),
    LEFT_SHOULDER("left_shoulder", Side.LEFT),
    RIGHT_SHOULDER("right_shoulder", Side.RIGHT),

    /** Torso lean from upright, 0–180 (see [Angles.torsoLean]). */
    TORSO_LEAN("torso_lean", null);

    /** The same joint on the other side (torso lean maps to itself). */
    val mirrored: JointId
        get() = when (this) {
            LEFT_KNEE -> RIGHT_KNEE; RIGHT_KNEE -> LEFT_KNEE
            LEFT_HIP -> RIGHT_HIP; RIGHT_HIP -> LEFT_HIP
            LEFT_ELBOW -> RIGHT_ELBOW; RIGHT_ELBOW -> LEFT_ELBOW
            LEFT_SHOULDER -> RIGHT_SHOULDER; RIGHT_SHOULDER -> LEFT_SHOULDER
            TORSO_LEAN -> TORSO_LEAN
        }

    /** An elbow joint (needs the wrist in view). */
    val isElbow: Boolean get() = this == LEFT_ELBOW || this == RIGHT_ELBOW

    /** A shoulder joint (needs the elbow in view). */
    val isShoulder: Boolean get() = this == LEFT_SHOULDER || this == RIGHT_SHOULDER

    companion object {
        /** Parses a key such as `left_knee`; null if unknown. */
        fun fromKey(key: String): JointId? = entries.firstOrNull { it.key == key }
    }
}

/** Interior angles (degrees) of one side; null where a landmark wasn't usable. */
data class SideAngles(
    val knee: Double? = null,
    val hip: Double? = null,
    val elbow: Double? = null,
    val shoulder: Double? = null,
    /** Shoulder–hip–ankle straightness (plank, push-up). */
    val bodyLine: BodyLine? = null,
)

/**
 * All angles of one frame.
 * @property side the side chosen for side-view measurements (nearer the camera); null if no person.
 */
data class JointAngles(
    val timestampMs: Long,
    val left: SideAngles,
    val right: SideAngles,
    val side: Side?,
    val torsoLean: Double?,
) {
    /** Angles of the chosen side (empty if no person). */
    val chosen: SideAngles get() = when (side) { Side.LEFT -> left; Side.RIGHT -> right; null -> SideAngles() }

    /** Angles of [s]. */
    fun of(s: Side): SideAngles = if (s == Side.LEFT) left else right

    /** The value of [joint], or null if not measurable this frame. */
    operator fun get(joint: JointId): Double? = when (joint) {
        JointId.LEFT_KNEE -> left.knee
        JointId.RIGHT_KNEE -> right.knee
        JointId.LEFT_HIP -> left.hip
        JointId.RIGHT_HIP -> right.hip
        JointId.LEFT_ELBOW -> left.elbow
        JointId.RIGHT_ELBOW -> right.elbow
        JointId.LEFT_SHOULDER -> left.shoulder
        JointId.RIGHT_SHOULDER -> right.shoulder
        JointId.TORSO_LEAN -> torsoLean
    }
}

/**
 * Turns a [PoseFrame] into [JointAngles]: pixel-space interior angles for both sides, gated on
 * visibility, plus the chosen near side (with [SideSelector] hysteresis). Angles are raw;
 * the coaches smooth the features they use.
 */
class JointAngleExtractor(
    private val minVisibility: Float = VisibilityGate.MIN_VISIBILITY,
    private val sideSelector: SideSelector = SideSelector(),
) {
    /** Extracts angles from [frame]. */
    fun extract(frame: PoseFrame): JointAngles {
        if (frame.isEmpty) return JointAngles(frame.timestampMs, SideAngles(), SideAngles(), sideSelector.side, null)
        val side = sideSelector.update(frame)
        val torso = if (VisibilityGate.allUsable(frame, TORSO, minVisibility)) {
            Angles.torsoLean(frame)
        } else {
            // Side view often hides the far side; fall back to the near side alone.
            val s = PoseLandmark.of(side ?: Side.LEFT)
            if (ok(frame, s.shoulder, s.hip)) Angles.torsoLean(frame.point(s.shoulder), frame.point(s.hip)) else null
        }
        return JointAngles(frame.timestampMs, sideAngles(frame, Side.LEFT), sideAngles(frame, Side.RIGHT), side, torso)
    }

    /** Forgets the chosen side. */
    fun reset() = sideSelector.reset()

    private fun ok(frame: PoseFrame, a: Int, b: Int) = VisibilityGate.allUsable(frame, a, b, minVisibility)
    private fun ok(frame: PoseFrame, a: Int, b: Int, c: Int) = VisibilityGate.allUsable(frame, a, b, c, minVisibility)

    private fun angle(frame: PoseFrame, a: Int, b: Int, c: Int): Double? =
        if (ok(frame, a, b, c)) Angles.at(frame, a, b, c).takeUnless { it.isNaN() } else null

    private companion object {
        val TORSO = intArrayOf(PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER, PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP)
    }

    private fun sideAngles(frame: PoseFrame, side: Side): SideAngles {
        val s = PoseLandmark.of(side)
        return SideAngles(
            knee = angle(frame, s.hip, s.knee, s.ankle),
            hip = angle(frame, s.shoulder, s.hip, s.knee),
            elbow = angle(frame, s.shoulder, s.elbow, s.wrist),
            shoulder = angle(frame, s.hip, s.shoulder, s.elbow),
            bodyLine = if (ok(frame, s.shoulder, s.hip, s.ankle)) {
                Angles.bodyLine(frame.point(s.shoulder), frame.point(s.hip), frame.point(s.ankle))
            } else null,
        )
    }
}
