package app.klabs.kinetry.core.human3d

/** Walk / jog (M3 batch 5): placeholder until the solver lands. */
class GaitMove(val gait: GaitClip) : Move3d(gait.id, gait.stride) {
    override val keyTimes: DoubleArray = DoubleArray(0)
    override fun stillTime(): Double = 0.0
    override val credit: String get() = gait.credit
}

internal class GaitSolver(private val mo: Motion3d) {
    fun evaluate(c: GaitMove, t: Double, out: Pose3d) { TODO() }
}
