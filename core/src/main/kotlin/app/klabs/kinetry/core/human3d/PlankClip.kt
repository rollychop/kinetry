package app.klabs.kinetry.core.human3d

/** The push-up family (M3 batch 1): placeholder until the solver lands. */
class PlankClip(id: String, period: Double) : Move3d(id, period) {
    override val keyTimes: DoubleArray = DoubleArray(0)
    override fun stillTime(): Double = 0.0
}

internal class PlankSolver(private val mo: Motion3d) {
    fun evaluate(c: PlankClip, t: Double, out: Pose3d) { TODO() }
}
