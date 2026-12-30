package app.klabs.kinetry.core.human3d

/**
 * Standing dumbbell moves (M3 batch 4): the squat family's standing solver with the legs nearly straight, a dumbbell
 * in each closed hand ([Prop.DUMBBELLS], drawn by the renderer; its mass counts in the balance).
 */
object ArmClips {
    /** Up, squeeze, down, rest: a channel's loop from [a] to [b] and back. */
    private fun rep(p: Double, up: Double, hold: Double, down: Double, a: Double, b: Double): Curve =
        Curve(doubleArrayOf(0.0, up, up + hold, up + hold + down), doubleArrayOf(a, b, b, a), p)

    private val STANDING = FormLimits(thighBelowParallel = -95.0..-60.0, leanAtBottom = 0.0..15.0)

    private fun clip(id: String, up: Double, hold: Double, down: Double, rest: Double, flex: Pair<Double, Double>,
        abd: Pair<Double, Double>, elbow: Pair<Double, Double>, supination: Double, load: Double): Clip3d {
        val p = up + hold + down + rest
        val c = Clip3d(
            id, p, stance = 0.82, toeOut = 8.0,
            knee = Curve.constant(p, 6.0), lean = Curve.constant(p, 2.0),
            armFlex = rep(p, up, hold, down, flex.first, flex.second),
            armAbd = rep(p, up, hold, down, abd.first, abd.second),
            elbow = rep(p, up, hold, down, elbow.first, elbow.second),
            load = load, limits = STANDING, supination = supination, prop = Prop.DUMBBELLS, grip = 1.0,
        )
        c.keyTimesOf = doubleArrayOf(0.0, up, up + hold, up + hold + down)
        return c
    }

    /** Dumbbell curl: elbows by the sides (arms a little out so the bells clear the thighs and each other at the top), palms forward, up in 1.2 s to about 130 deg (air between the bells and the chin), squeeze, down slowly in 2 s. */
    val CURL = clip("curl", 1.2, 0.4, 2.0, 0.6, flex = 2.0 to 12.0, abd = 17.0 to 14.5, elbow = 12.0 to 132.0, supination = 80.0, load = 0.10)

    /** Front raise: straight arms (elbows soft) up to shoulder height in front, palms down. */
    val FRONT_RAISE = clip("front_raise", 1.3, 0.3, 1.8, 0.6, flex = 14.0 to 88.0, abd = 14.0 to 10.0, elbow = 12.0 to 12.0, supination = -80.0, load = 0.06)

    /** Lateral raise: arms out to the sides to shoulder height, elbows a little bent, palms down. */
    val LATERAL_RAISE = clip("lateral_raise", 1.3, 0.3, 1.8, 0.6, flex = 8.0 to 10.0, abd = 18.0 to 84.0, elbow = 16.0 to 16.0, supination = 0.0, load = 0.06)

    val ALL: List<Clip3d> get() = listOf(CURL, FRONT_RAISE, LATERAL_RAISE)
}
