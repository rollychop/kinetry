package app.klabs.kinetry.core.human3d

/**
 * Hero clips for the squat family (R7.5), as reviewable data. Tempo: down, hold, up, hold. The trunk lean (the
 * hips) leads the knees by about 3 % of the loop on the way down. Each clip lists its own form limits.
 */
object SquatClips {
    /** Builds a down-hold-up-hold loop for one channel: top value, bottom value, and when the descent starts. */
    private fun rep(period: Double, down: Double, hold: Double, up: Double, top: Double, bottom: Double, lead: Double = 0.0): Curve {
        val s = -lead
        val keys = doubleArrayOf(s, s + down, s + down + hold, s + down + hold + up).map { ((it % period) + period) % period }
        val vals = doubleArrayOf(top, bottom, bottom, top)
        val order = keys.indices.sortedBy { keys[it] }
        return Curve(DoubleArray(4) { keys[order[it]] }, DoubleArray(4) { vals[order[it]] }, period)
    }

    private fun clip(
        id: String, down: Double, hold: Double, up: Double, rest: Double, stance: Double, toeOut: Double,
        knee: Pair<Double, Double>, lean: Pair<Double, Double>, flex: Pair<Double, Double>, abd: Pair<Double, Double>,
        elbow: Pair<Double, Double>, limits: FormLimits, bell: BellHold? = null, load: Double = 0.0, prop: Prop = Prop.NONE, grip: Double = 0.0,
    ): Clip3d {
        val p = down + hold + up + rest
        val lead = 0.03 * p
        val c = Clip3d(
            id, p, stance, toeOut,
            knee = rep(p, down, hold, up, knee.first, knee.second),
            lean = rep(p, down, hold, up, lean.first, lean.second, lead),
            armFlex = rep(p, down, hold, up, flex.first, flex.second),
            armAbd = rep(p, down, hold, up, abd.first, abd.second),
            elbow = rep(p, down, hold, up, elbow.first, elbow.second),
            hold = bell, load = load, limits = limits, prop = prop, grip = grip,
        )
        c.keyTimesOf = doubleArrayOf(0.0, down, down + hold, down + hold + up, p - lead, down - lead, down + hold - lead, down + hold + up - lead)
            .map { ((it % p) + p) % p }.distinct().sorted().toDoubleArray()
        return c
    }

    /** Bodyweight squat: shoulder-width stance, toes out 17°, thigh just below parallel, arms reach forward. */
    val BODYWEIGHT = clip(
        "squat", down = 2.0, hold = 0.3, up = 1.5, rest = 0.5, stance = 1.05, toeOut = 17.0,
        knee = 6.0 to 128.0, lean = 4.0 to 58.0, flex = 0.0 to 140.0, abd = 4.0 to 6.0, elbow = 6.0 to 4.0,
        limits = FormLimits(thighBelowParallel = 0.0..10.0, leanAtBottom = 30.0..45.0),
    )

    /** Box squat: sits back to a box with vertical-ish shins, thigh at parallel, longer pause on the box. */
    val BOX = clip(
        "squat_box", down = 2.0, hold = 0.8, up = 1.5, rest = 0.5, stance = 1.15, toeOut = 15.0,
        knee = 6.0 to 117.0, lean = 4.0 to 64.0, flex = 0.0 to 145.0, abd = 4.0 to 6.0, elbow = 6.0 to 4.0,
        limits = FormLimits(thighBelowParallel = -7.5..3.0, leanAtBottom = 35.0..50.0),
    )

    /**
     * Goblet squat: a dumbbell held upright against the sternum through the whole rep (12 % of body mass), both palms
     * cupped under its top head, elbows down and inside the knees; a more upright trunk.
     */
    val GOBLET = clip(
        "squat_goblet", down = 2.0, hold = 0.3, up = 1.5, rest = 0.5, stance = 1.1, toeOut = 20.0,
        knee = 6.0 to 133.0, lean = 3.0 to 48.0, flex = 0.0 to 0.0, abd = 0.0 to 0.0, elbow = 0.0 to 0.0,
        limits = FormLimits(thighBelowParallel = 0.0..12.0, leanAtBottom = 18.0..35.0),
        bell = BellHold(BellHold.Kind.CHEST, forward = 0.21, up = -0.005, apart = 0.056, follow = 0.35), load = 0.12,
        prop = Prop.GOBLET, grip = 0.4,
    )

    /**
     * Dumbbell sumo squat: wide stance, toes out 38 deg, upright trunk, one dumbbell held by its top head in both
     * hands, arms hanging between the legs (the exercise's steps).
     */
    val SUMO = clip(
        "squat_sumo", down = 2.0, hold = 0.3, up = 1.5, rest = 0.5, stance = 1.75, toeOut = 38.0,
        knee = 5.0 to 119.0, lean = 3.0 to 32.0, flex = 0.0 to 0.0, abd = 0.0 to 0.0, elbow = 0.0 to 0.0,
        limits = FormLimits(thighBelowParallel = -9.5..6.0, leanAtBottom = 12.0..30.0),
        bell = BellHold(BellHold.Kind.HANG, forward = 0.19, elbow = 10.0), load = 0.10, prop = Prop.GOBLET, grip = 0.4,
    )

    /** Chair pose (utkatasana): feet together, knees bent, arms overhead in line with the trunk; a long hold. */
    val CHAIR = clip(
        "chair_pose", down = 2.5, hold = 5.0, up = 2.0, rest = 1.5, stance = 0.42, toeOut = 4.0,
        knee = 5.0 to 85.0, lean = 3.0 to 50.0, flex = 0.0 to 172.0, abd = 3.0 to 4.0, elbow = 4.0 to 2.0,
        limits = FormLimits(thighBelowParallel = -40.0..-20.0, leanAtBottom = 25.0..45.0),
    )

    val ALL = listOf(BODYWEIGHT, BOX, GOBLET, SUMO, CHAIR)

    /** Glyph archetype id -> hero clip (the box squat has no archetype of its own yet; exercises pick it by id). */
    val BY_ARCHETYPE = mapOf("squat" to BODYWEIGHT, "squat_goblet" to GOBLET, "squat_sumo" to SUMO, "chair" to CHAIR)
}
