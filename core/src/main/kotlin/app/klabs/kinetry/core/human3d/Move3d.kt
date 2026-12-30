package app.klabs.kinetry.core.human3d

/**
 * Anything the 3D view plays (M3): a looping move the motion layer ([Motion3d]) turns into a pose for any time.
 * Kinds: [Clip3d] (both feet planted: the squat family, curls, raises), [SplitClip] (the lunge family),
 * [PlankClip] (the push-up family and planks) and [GaitMove] (walk and jog from the Bath averages).
 */
abstract class Move3d(val id: String, val period: Double) {
    /** Times (seconds) of every key, for the continuity checks. */
    abstract val keyTimes: DoubleArray

    /** The time a still frame (Reduce motion) shows: the bottom of the move. */
    abstract fun stillTime(): Double

    /** What the hands hold; the renderer draws it ([Prop]). */
    open val prop: Prop get() = Prop.NONE

    /** A credit that must show wherever this move plays (CC BY data), or null. */
    open val credit: String? get() = null

    /** Fraction of the hand's finger curl around a handle (0 = the pack's relaxed hand, 1 = a fist on the grip). */
    open val grip: Double get() = 0.0

    /** What is planted on the floor at [time] (the [FOOT_L]... bits), for the contact checks and shading. */
    open fun contacts(time: Double): Int = FOOT_L or FOOT_R

    /** The angular acceleration bound (deg/s^2) of the smoothness check: brisk moves (a jog) need more. */
    open val maxAccel: Double get() = 800.0

    /** False for moves whose centre of mass leaves the support by design (a walk's or a jog's steps). */
    open val staticBalance: Boolean get() = true

    companion object {
        /** A foot flat on the floor (heel and toes). */
        const val FOOT_L = 1; const val FOOT_R = 2
        /** A foot on the ball and toes (heel up). */
        const val BALL_L = 4; const val BALL_R = 8
        /** A hand flat on the floor. */
        const val HAND_L = 16; const val HAND_R = 32
        /** A knee on the floor (kneeling). */
        const val KNEE_L = 64; const val KNEE_R = 128
    }
}

/** Our dumbbell's measures (m), shared by the motion layer (where the hands go), the deformer and the mesh. */
object Dumbbell {
    /** Half the handle's length between the heads. */
    const val HALF_HANDLE = 0.074
    const val HANDLE_RADIUS = 0.0165
    /** Each head's width along the handle and its corner radius (a 9-10 kg hex dumbbell's proportions). */
    const val PLATE_WIDTH = 0.052
    const val PLATE_RADIUS = 0.060
    /** A head's flat side's distance from the handle's axis (the hexagon's apothem). */
    const val PLATE_APOTHEM = PLATE_RADIUS * 0.8660254037844386
}

/** Props the renderer draws with our own mesh (never a downloaded file). */
enum class Prop {
    NONE,
    /** One dumbbell in each hand, the handle across the palm. */
    DUMBBELLS,
    /** One dumbbell held upright by its top head in both hands ([BellHold]: at the chest, or hanging). */
    GOBLET,
}
