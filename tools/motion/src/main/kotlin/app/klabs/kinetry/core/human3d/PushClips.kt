package app.klabs.kinetry.core.human3d

/** Hero clips for the push-up family and planks (M3 batch 1). */
object PushClips {
    private fun rep(p: Double, top: Double, down: Double, hold: Double, up: Double): Pair<Curve, DoubleArray> {
        val k = doubleArrayOf(top, top + down, top + down + hold, top + down + hold + up)
        return Curve(k, doubleArrayOf(0.0, 1.0, 1.0, 0.0), p) to k
    }

    /** Push-up: hands a little wider than the shoulders, elbows about 40 deg out, chest to about a fist off the floor. */
    val PUSH_UP: PlankClip = run {
        val p = 3.2
        val (d, k) = rep(p, 0.4, 1.2, 0.2, 1.0)
        PlankClip("push_up", p, depth = d, keys = k)
    }

    /** Knee push-up: the same line from the knees, shins up behind. */
    val KNEE_PUSH_UP: PlankClip = run {
        val p = 3.2
        val (d, k) = rep(p, 0.4, 1.2, 0.2, 1.0)
        PlankClip("push_up_knees", p, knees = true, depth = d, keys = k)
    }

    /**
     * Close-grip push-up (the catalog's "diamond_push_up"): hands just inside the shoulders (0.8 of the shoulder joints'
     * width), fingers forward, elbows tucked close to the sides on the way down.
     */
    val CLOSE_GRIP: PlankClip = run {
        val p = 3.4
        val (d, k) = rep(p, 0.4, 1.3, 0.2, 1.1)
        PlankClip("close_grip_push_up", p, handWidth = 0.8, handTurn = 3.0, elbowFlare = 18.0, bottomElbow = 90.0, depth = d, keys = k)
    }

    /** High plank: the push-up's top held, with a slow breath (a 2 % dip every 4 s). */
    val HIGH_PLANK: PlankClip = PlankClip("plank_high", 4.0, depth = Curve.of(4.0, 0.0, 0.0, 2.0, 0.02), keys = doubleArrayOf(0.0, 2.0))

    /** Forearm plank: elbows under the shoulders on the floor, forearms flat forward and parallel, a slow breath (as the high plank). */
    val FOREARM_PLANK: PlankClip = PlankClip("plank", 4.0, forearms = true, handTurn = -6.0, depth = Curve.of(4.0, 0.0, 0.0, 2.0, 0.02), keys = doubleArrayOf(0.0, 2.0))

    val ALL: List<PlankClip> get() = listOf(PUSH_UP, KNEE_PUSH_UP, CLOSE_GRIP, HIGH_PLANK, FOREARM_PLANK)
}
