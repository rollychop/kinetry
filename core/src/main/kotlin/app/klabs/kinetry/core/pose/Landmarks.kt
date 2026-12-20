package app.klabs.kinetry.core.pose

import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.geom.Vec2

/**
 * One MediaPipe pose landmark in normalised image coordinates (0..1, +y down).
 * @property visibility probability the point is in frame and not occluded.
 * @property presence probability the point is in frame (occluded or not).
 */
data class Landmark(
    val x: Float,
    val y: Float,
    val z: Float = 0f,
    val visibility: Float = 1f,
    val presence: Float = 1f,
)

/** BlazePose 33-landmark indices. Left/right are the subject's anatomical sides. */
object PoseLandmark {
    const val COUNT = 33
    const val NOSE = 0
    const val LEFT_EYE_INNER = 1
    const val LEFT_EYE = 2
    const val LEFT_EYE_OUTER = 3
    const val RIGHT_EYE_INNER = 4
    const val RIGHT_EYE = 5
    const val RIGHT_EYE_OUTER = 6
    const val LEFT_EAR = 7
    const val RIGHT_EAR = 8
    const val MOUTH_LEFT = 9
    const val MOUTH_RIGHT = 10
    const val LEFT_SHOULDER = 11
    const val RIGHT_SHOULDER = 12
    const val LEFT_ELBOW = 13
    const val RIGHT_ELBOW = 14
    const val LEFT_WRIST = 15
    const val RIGHT_WRIST = 16
    const val LEFT_PINKY = 17
    const val RIGHT_PINKY = 18
    const val LEFT_INDEX = 19
    const val RIGHT_INDEX = 20
    const val LEFT_THUMB = 21
    const val RIGHT_THUMB = 22
    const val LEFT_HIP = 23
    const val RIGHT_HIP = 24
    const val LEFT_KNEE = 25
    const val RIGHT_KNEE = 26
    const val LEFT_ANKLE = 27
    const val RIGHT_ANKLE = 28
    const val LEFT_HEEL = 29
    const val RIGHT_HEEL = 30
    const val LEFT_FOOT_INDEX = 31
    const val RIGHT_FOOT_INDEX = 32

    /** Landmark indices of one side's main joints. */
    class SideIndex(
        val shoulder: Int, val elbow: Int, val wrist: Int, val hip: Int,
        val knee: Int, val ankle: Int, val heel: Int, val footIndex: Int,
    )

    val LEFT = SideIndex(LEFT_SHOULDER, LEFT_ELBOW, LEFT_WRIST, LEFT_HIP, LEFT_KNEE, LEFT_ANKLE, LEFT_HEEL, LEFT_FOOT_INDEX)
    val RIGHT = SideIndex(RIGHT_SHOULDER, RIGHT_ELBOW, RIGHT_WRIST, RIGHT_HIP, RIGHT_KNEE, RIGHT_ANKLE, RIGHT_HEEL, RIGHT_FOOT_INDEX)

    /** Indices for [side]. */
    fun of(side: Side): SideIndex = if (side == Side.LEFT) LEFT else RIGHT
}

/**
 * One frame of pose landmarks.
 *
 * @property landmarks 33 landmarks, or empty when no person was found.
 * @property width image width in pixels; angles are computed in pixel space so a 16:9 frame isn't skewed.
 * @property height image height in pixels.
 */
data class PoseFrame(
    val timestampMs: Long,
    val landmarks: List<Landmark>,
    val width: Int = 1,
    val height: Int = 1,
) {
    init {
        require(landmarks.isEmpty() || landmarks.size == PoseLandmark.COUNT) { "expected 0 or 33 landmarks" }
        require(width > 0 && height > 0) { "bad image size" }
    }

    /** True when no person was detected. */
    val isEmpty: Boolean get() = landmarks.isEmpty()

    /** Landmark [i]. */
    operator fun get(i: Int): Landmark = landmarks[i]

    /** Landmark [i] in pixel space. */
    fun point(i: Int): Vec2 = landmarks[i].let { Vec2(it.x.toDouble() * width, it.y.toDouble() * height) }

    /** Midpoint of two landmarks in pixel space. */
    fun mid(i: Int, j: Int): Vec2 = Vec2.mid(point(i), point(j))
}
