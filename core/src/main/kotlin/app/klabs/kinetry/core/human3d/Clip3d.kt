package app.klabs.kinetry.core.human3d

/**
 * A looping 3D clip for a standing move with both feet planted (the squat family, R7.5): tunable keys as Kotlin
 * data. Angles in degrees, times in seconds. The motion layer places the feet first, gets the pelvis from the leg
 * chain and the balance, and the knees from two-bone IK toward the toes.
 *
 * @property stance ankle-to-ankle width as a multiple of the shoulder joints' distance.
 * @property toeOut foot angle from straight ahead (outward positive), both feet.
 * @property knee anatomical knee flexion (0 = straight).
 * @property lean trunk lean from upright, spread pelvis 50 % / spine 30 % / chest 20 %.
 * @property armFlex shoulder flexion relative to the chest (0 = arm along the trunk, 90 = forward, 180 = overhead).
 * @property armAbd shoulder abduction relative to the chest.
 * @property elbow elbow flexion (0 = straight).
 * @property hold if set, the hands hold a load at the chest (goblet): wrists locked to a point in the chest frame,
 *   instead of [armFlex]/[armAbd]/[elbow].
 * @property load extra mass held, as a fraction of body mass (at the hands), for the balance.
 * @property limits the R12 form checks this clip must pass.
 */
class Clip3d(
    val id: String,
    val period: Double,
    val stance: Double,
    val toeOut: Double,
    val knee: Curve,
    val lean: Curve,
    val armFlex: Curve,
    val armAbd: Curve,
    val elbow: Curve,
    val hold: ChestHold? = null,
    val load: Double = 0.0,
    val limits: FormLimits,
) {
    /** Times (seconds) of every key in this clip, for the continuity checks. */
    val keyTimes: DoubleArray get() = keyTimesOf.copyOf()
    internal var keyTimesOf: DoubleArray = DoubleArray(0)
}

/** Wrists held at a point in front of the chest (chest frame offsets, metres; x is outward for each hand). */
class ChestHold(val forward: Double, val up: Double, val apart: Double)

/**
 * R12 form limits for a clip. Depth and lean are checked at the clip's deepest frame.
 * @property thighBelowParallel allowed range of the thigh's angle below horizontal at the bottom (negative = above).
 * @property leanAtBottom allowed trunk lean (mid-hip to neck from vertical) at the bottom.
 */
class FormLimits(
    val thighBelowParallel: ClosedFloatingPointRange<Double>,
    val leanAtBottom: ClosedFloatingPointRange<Double>,
    val maxKnee: Double = 150.0,
    val maxDorsiflexion: Double = 38.0,
    val maxHipFlexion: Double = 130.0,
)
