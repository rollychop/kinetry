package app.klabs.kinetry.core.human3d

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A walk or jog cycle derived from Carter et al. 2024 (University of Bath research data 1341, CC BY 4.0;
 * tools/human3d/gait.py): per-stride mean joint angles and foot paths over one stride from the right foot strike,
 * averaged over runners. Only these derived averages are kept; the credit ([credit]) must be shown with any view
 * that uses a clip. Angles in degrees; lengths in leg lengths (multiply by the body's own); pelvis/thorax angles
 * and the pelvis position are deviations from their mean, so the rig keeps its own neutral posture.
 *
 * Channels (side suffix _l/_r where it applies): hip_flex, hip_abd, knee_flex, foot_pitch (toe up +), heel_z,
 * toe_z, heel_fore, heel_side, shoulder_flex, shoulder_abd, elbow_flex; pelvis_tilt (anterior +), pelvis_obliquity
 * (left up +), pelvis_rotation (left forward +), pelvis_height, pelvis_sway, pelvis_fore, thorax_rotation, trunk_lean
 * (forward +), trunk_side.
 */
class GaitClip private constructor(
    val id: String,
    val credit: String,
    /** Seconds per stride (two steps). */
    val stride: Double,
    val cadence: Double,
    /** Right stance as a fraction of the stride. */
    val stanceFraction: Double,
    /** Stride fractions of the right toe-off, left strike and left toe-off (right strike = 0). */
    val toeOffR: Double, val strikeL: Double, val toeOffL: Double,
    val legLength: Double,
    val runners: Int,
    private val curves: Map<String, Curve>,
) {
    val channels: Set<String> get() = curves.keys

    /** Channel [name] at [time] seconds (loops every [stride]). */
    fun at(name: String, time: Double): Double =
        (curves[name] ?: throw IllegalArgumentException("no gait channel $name")).at(time)

    /** True when the right foot is on the ground at [time]. */
    fun rightContact(time: Double): Boolean = phase(time) < toeOffR

    /** True when the left foot is on the ground at [time]. */
    fun leftContact(time: Double): Boolean {
        val p = phase(time)
        return if (toeOffL < strikeL) p >= strikeL || p < toeOffL else p in strikeL..toeOffL
    }

    fun phase(time: Double): Double {
        val p = (time / stride) % 1.0
        return if (p < 0) p + 1 else p
    }

    @Serializable
    private class J(
        val id: String, val credit: String, @kotlinx.serialization.SerialName("stride_s") val stride: Double,
        @kotlinx.serialization.SerialName("cadence_spm") val cadence: Double,
        @kotlinx.serialization.SerialName("stance_fraction") val stance: Double,
        @kotlinx.serialization.SerialName("leg_length_m") val leg: Double,
        @kotlinx.serialization.SerialName("n_runners") val runners: Int,
        val events: Map<String, Double>,
        val curves: Map<String, List<Double>>,
    )

    companion object {
        /** The credit every gait clip must carry (CC BY 4.0 attribution). */
        const val CREDIT_PREFIX = "Carter J, et al. (2024)"
        /** Both clips' credit, as their data carries it ([load] checks it): known before the data is read. */
        const val CREDIT = "Carter J, et al. (2024). University of Bath research data 1341. CC BY 4.0."
        private val JSON = Json { ignoreUnknownKeys = true }

        fun parse(text: String): GaitClip {
            val j = try { JSON.decodeFromString(J.serializer(), text) } catch (e: Exception) {
                throw IllegalArgumentException("gait clip: ${e.javaClass.simpleName}")
            }
            require(j.credit.startsWith(CREDIT_PREFIX) && "CC BY 4.0" in j.credit) { "gait clip without its credit" }
            require(j.credit == CREDIT) { "gait clip credit differs from GaitClip.CREDIT" }
            require(j.stride in 0.4..2.0 && j.stance in 0.2..0.8) { "gait clip timing" }
            val curves = j.curves.mapValues { (k, v) ->
                require(v.size == 101 && v.all { it.isFinite() }) { "gait channel $k" }
                // 101 samples from strike to strike: the two ends are the same instant; their mean closes the loop
                val vals = DoubleArray(100) { if (it == 0) 0.5 * (v[0] + v[100]) else v[it] }
                Curve(DoubleArray(100) { it * j.stride / 100 }, vals, j.stride)
            }
            val e = j.events
            // the three events the clip uses, each inside the stride (T3: a missing one was a NoSuchElementException)
            for (k in listOf("to_r", "hs_l", "to_l")) {
                val v = e[k]
                require(v != null && v.isFinite() && v >= 0.0 && v < 1.0) { "gait event $k" }
            }
            return GaitClip(j.id, j.credit, j.stride, j.cadence, j.stance, e.getValue("to_r"), e.getValue("hs_l"),
                e.getValue("to_l"), j.leg, j.runners, curves)
        }

        /**
         * The clips on the classpath (the app's resources human3d/gait-<id>.json, about 16 KB together; the credit is
         * shown wherever a clip plays): "walk" (5 km/h) and "jog" (90 % of own pace). Reads and parses about 20 KB:
         * call it off the main thread ([Move3dRef.load]). Throws [IllegalArgumentException] when the data is missing.
         */
        fun load(id: String): GaitClip {
            val s = GaitClip::class.java.getResourceAsStream("/human3d/gait-$id.json")
                ?: throw IllegalArgumentException("no gait clip $id")
            return parse(s.use { it.readBytes().decodeToString() })
        }
    }
}
