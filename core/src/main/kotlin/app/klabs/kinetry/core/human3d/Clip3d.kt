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
 * @property hold if set, both hands hold one dumbbell upright by its top head ([BellHold]: at the chest for a goblet
 *   squat, hanging between the legs for a dumbbell sumo squat), instead of [armFlex]/[armAbd]/[elbow].
 * @property load extra mass held, as a fraction of body mass (at the hands), for the balance.
 * @property limits the R12 form checks this clip must pass.
 * @property supination forearm turn (degrees, palms forward/up +) carried by the hand bone, so the forearm's twist
 *   helpers share it (a curl's palms-up grip).
 * @property prop what the hands hold (drawn by the renderer; the CoM counts [load] there).
 * @property grip finger curl round a handle, 0..1.
 */
class Clip3d(
    id: String,
    period: Double,
    val stance: Double,
    val toeOut: Double,
    val knee: Curve,
    val lean: Curve,
    val armFlex: Curve,
    val armAbd: Curve,
    val elbow: Curve,
    val hold: BellHold? = null,
    val load: Double = 0.0,
    val limits: FormLimits,
    val supination: Double = 0.0,
    override val prop: Prop = Prop.NONE,
    override val grip: Double = 0.0,
) : Move3d(id, period) {
    /** Times (seconds) of every key in this clip, for the continuity checks. */
    override val keyTimes: DoubleArray get() = keyTimesOf.copyOf()
    internal var keyTimesOf: DoubleArray = DoubleArray(0)

    /** The deepest point: the knee's largest value (a curl or a raise: the elbow's or the arm's). */
    override fun stillTime(): Double {
        var best = 0.0; var bk = -1e9
        val n = 200
        val useKnee = (0 until n).any { knee.at(period * it / n) - knee.at(0.0) > 10 }
        for (i in 0 until n) {
            val t = period * i / n
            val k = if (useKnee) knee.at(t) else elbow.at(t) + armFlex.at(t) + armAbd.at(t)
            if (k > bk) { bk = k; best = t }
        }
        return best
    }
}

/**
 * One dumbbell held upright by its top head in both hands ([Prop.GOBLET]); the motion layer places the bell, then the
 * palms on it, then reaches the wrists by IK ([Motion3d.bell]).
 * - [Kind.CHEST] (goblet squat): the bell against the sternum. Its top head's underside sits [up] above and [forward]
 *   ahead of the chest joint in a frame that turns with [follow] of the chest's lean (0 upright: the bell stays at the
 *   sternum's height through the rep; the bell tilts by the same share, pressed to the chest). Both palms cup the
 *   head's front half from below, [apart] each side of the handle, fingers curled up round its front; elbows down.
 * - [Kind.HANG] (dumbbell sumo squat): arms long, the bell hanging between the legs [forward] ahead of the chest joint;
 *   the palms press on the top head's sides, the fingers hooked under it; the arms reach with elbows at [elbow] deg.
 */
class BellHold(
    val kind: Kind,
    val forward: Double,
    val up: Double = 0.0,
    val apart: Double = 0.0,
    val follow: Double = 0.0,
    val elbow: Double = 8.0,
) {
    enum class Kind { CHEST, HANG }
}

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
