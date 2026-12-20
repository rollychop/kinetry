package app.klabs.kinetry.core.glyph

/**
 * Joint angles (degrees) that define a stick-figure pose. Points come from [GlyphKinematics].
 *
 * Conventions (side view faces +x; in front view "forward" means "away from the midline"):
 * - [torso]: lean of pelvis→neck from vertical. + leans forward (side) or to screen-right (front).
 *   0 = upright, 90 = face down (prone, head to +x), -90 = face up (supine, head to -x).
 * - [neck]: head tilt from the torso line, + forward.
 * - shoulder: upper arm from "hanging along the torso", + forward/outward (90 = level, 180 = overhead).
 * - elbow: forearm flexion, rotating the same way as the shoulder (0 = straight).
 * - hip: thigh from "in line with the torso", + flexion/abduction (90 = thigh level when upright).
 * - knee: shin flexion, rotating backward/inward (0 = straight, 90 = right angle).
 * - [lift]: extra gap (figure heights) between the lowest point and the ground, e.g. a jump or a hang.
 */
data class GlyphPose(
    val torso: Double = 0.0,
    val neck: Double = 0.0,
    val lShoulder: Double = 0.0,
    val lElbow: Double = 0.0,
    val lHip: Double = 0.0,
    val lKnee: Double = 0.0,
    val rShoulder: Double = 0.0,
    val rElbow: Double = 0.0,
    val rHip: Double = 0.0,
    val rKnee: Double = 0.0,
    val lift: Double = 0.0,
) {
    /** True if every value is finite. */
    val isFinite: Boolean get() = values().all { it.isFinite() }

    /** Returns a copy with the named angles replaced (keys from [KEYS]; unknown keys are ignored). */
    fun with(angles: Map<String, Double>): GlyphPose {
        if (angles.isEmpty()) return this
        val v = values().toMutableList()
        angles.forEach { (k, a) -> KEYS.indexOf(k).takeIf { it >= 0 }?.let { v[it] = a } }
        return fromValues(v)
    }

    /** Mirror image: swaps left and right limbs (front view) and negates the lean. */
    fun mirrored(): GlyphPose = GlyphPose(
        torso = -torso, neck = -neck,
        lShoulder = rShoulder, lElbow = rElbow, lHip = rHip, lKnee = rKnee,
        rShoulder = lShoulder, rElbow = lElbow, rHip = lHip, rKnee = lKnee,
        lift = lift,
    )

    private fun values() = listOf(torso, neck, lShoulder, lElbow, lHip, lKnee, rShoulder, rElbow, rHip, rKnee, lift)

    companion object {
        /** Override keys, in field order (used by `glyph.overrides` in exercises.json). */
        val KEYS = listOf(
            "torso", "neck", "l_shoulder", "l_elbow", "l_hip", "l_knee",
            "r_shoulder", "r_elbow", "r_hip", "r_knee", "lift",
        )

        private fun fromValues(v: List<Double>) =
            GlyphPose(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10])

        /** A pose with both sides the same. */
        fun sym(
            torso: Double = 0.0, shoulder: Double = 0.0, elbow: Double = 0.0, hip: Double = 0.0,
            knee: Double = 0.0, neck: Double = 0.0, lift: Double = 0.0,
        ) = GlyphPose(torso, neck, shoulder, elbow, hip, knee, shoulder, elbow, hip, knee, lift)

        /**
         * Linear interpolation of the angles (not the points), so limbs swing instead of shrinking.
         * [t] is clamped to 0..1.
         */
        fun lerp(a: GlyphPose, b: GlyphPose, t: Double): GlyphPose {
            val k = t.coerceIn(0.0, 1.0)
            val va = a.values()
            val vb = b.values()
            return fromValues(va.indices.map { va[it] + (vb[it] - va[it]) * k })
        }
    }
}
