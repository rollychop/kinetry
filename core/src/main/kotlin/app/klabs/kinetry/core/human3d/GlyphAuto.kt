package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.glyph.GlyphArchetype
import app.klabs.kinetry.core.glyph.GlyphView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The automatic glyph -> 3D path (R7.5): a standing, side-view, two-footed archetype becomes a [Clip3d] for the
 * ground-up motion layer (its torso lean, knee, arm and elbow angles as channels), and is shown in 3D only if the
 * same checks as the hero clips pass. Everything else keeps the 2D glyph until it gets a hero clip (M3).
 */
object GlyphAuto {
    /** The measured trunk lean (mid-hip to neck) is about this share of the lean channel (pelvis 50/spine 30/chest 20). */
    private const val LEAN_SHARE = 0.69
    private const val KEY_SECONDS = 1.4
    private const val HOLD_SECONDS = 0.3

    class Result(val id: String, val clip: Clip3d?, val failures: List<String>) {
        val passes get() = clip != null && failures.isEmpty()
    }

    /** The clip for [a], or why there is none. */
    fun clipFor(a: GlyphArchetype): Pair<Clip3d?, String?> {
        if (!a.standing) return null to "floor move: needs a hero clip (M3)"
        if (a.view != GlyphView.SIDE) return null to "front-view move: needs a hero clip (M3)"
        val poses = a.keyframes.map { it.pose }
        if (a.keyframes.any { it.pins.isNotEmpty() || it.level != null }) return null to "contacts/pins: needs a hero clip (M3)"
        if (poses.any { it.lift != 0.0 }) return null to "leaves the floor: needs a hero clip (M3)"
        if (poses.any { abs(it.lKnee - it.rKnee) > 6 || abs(it.lHip - it.rHip) > 8 }) return null to "legs differ (split/single leg): needs a hero clip (M3)"
        val n = poses.size
        val period = n * (KEY_SECONDS + HOLD_SECONDS)
        fun channel(f: (Int) -> Double): Curve {
            val t = DoubleArray(2 * n); val v = DoubleArray(2 * n)
            for (i in 0 until n) {
                t[2 * i] = i * (KEY_SECONDS + HOLD_SECONDS); t[2 * i + 1] = t[2 * i] + HOLD_SECONDS
                v[2 * i] = f(i); v[2 * i + 1] = f(i)
            }
            return Curve(t, v, period)
        }
        val lean = { i: Int -> poses[i].torso / LEAN_SHARE }
        val clip = Clip3d(
            "auto:${a.id}", period, stance = 1.0, toeOut = 12.0,
            knee = channel { (poses[it].lKnee + poses[it].rKnee) / 2 },
            lean = channel(lean),
            // glyph shoulder is from the trunk line; ours from the chest, which leans the whole channel
            armFlex = channel { ((poses[it].lShoulder + poses[it].rShoulder) / 2 - poses[it].torso + lean(it)).coerceIn(0.0, 180.0) },
            armAbd = channel { 4.0 },
            elbow = channel { ((poses[it].lElbow + poses[it].rElbow) / 2).coerceIn(0.0, 150.0) },
            limits = FormLimits(thighBelowParallel = -90.0..15.0, leanAtBottom = 0.0..90.0),
        )
        clip.keyTimesOf = DoubleArray(2 * n) { (it / 2) * (KEY_SECONDS + HOLD_SECONDS) + (it % 2) * HOLD_SECONDS }
        return clip to null
    }

    /**
     * Runs [a] through the motion layer on [frame] and the R12 checks: balance margin, joint limits, left/right
     * symmetry, and agreement with the glyph's own hip angle at every key (else the 3D would show another move).
     */
    fun evaluate(a: GlyphArchetype, frame: BodyFrame): Result {
        val (clip, why) = clipFor(a)
        if (clip == null) return Result(a.id, null, listOf(why!!))
        val fails = ArrayList<String>()
        val mo = Motion3d(frame)
        val pose = Pose3d()
        var minMargin = 1e9; var maxDorsi = 0.0; var maxHip = 0.0; var maxKnee = 0.0
        val n = 300
        for (i in 0 until n) {
            mo.evaluate(clip, clip.period * i / n, pose)
            minMargin = min(minMargin, mo.comMargin)
            for (sd in 0..1) { maxDorsi = max(maxDorsi, mo.dorsiflexion(sd)); maxHip = max(maxHip, mo.hipFlexion(sd)); maxKnee = max(maxKnee, mo.kneeAngle(sd)) }
        }
        if (minMargin < 0.02) fails += "balance: CoM ${"%.1f".format(minMargin * 100)} cm inside the feet"
        if (maxDorsi > clip.limits.maxDorsiflexion) fails += "ankle dorsiflexion ${"%.0f".format(maxDorsi)} deg"
        if (maxHip > clip.limits.maxHipFlexion) fails += "hip flexion ${"%.0f".format(maxHip)} deg"
        if (maxKnee > clip.limits.maxKnee) fails += "knee ${"%.0f".format(maxKnee)} deg"
        val poses = a.keyframes.map { it.pose }
        for ((i, t) in clip.keyTimesOf.withIndex()) {
            if (i % 2 == 1) continue
            mo.evaluate(clip, t, pose)
            val g = poses[i / 2]
            val hip3d = (mo.hipFlexion(0) + mo.hipFlexion(1)) / 2
            // the glyph's hip angle is from the trunk line; ours is from the pelvis, which carries half the lean channel
            val glyphHip = (g.lHip + g.rHip) / 2 - g.torso + 0.5 * g.torso / LEAN_SHARE
            if (abs(hip3d - glyphHip) > 15) fails += "key ${i / 2}: hip ${"%.0f".format(hip3d)} deg in 3D vs ${"%.0f".format(glyphHip)} in the glyph"
        }
        return Result(a.id, clip, fails)
    }
}
