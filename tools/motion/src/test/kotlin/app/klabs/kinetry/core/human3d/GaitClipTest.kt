package app.klabs.kinetry.core.human3d

import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.assertTrue

/** The bundled walk and jog cycles (Carter et al. 2024, CC BY 4.0): credit, timing and the plan's gait checks. */
class GaitClipTest {
    private val walk = GaitClip.load("walk")
    private val jog = GaitClip.load("jog")

    @Test
    fun creditAndTiming() {
        for (c in listOf(walk, jog)) {
            assertTrue(c.credit.contains("CC BY 4.0") && c.credit.startsWith(GaitClip.CREDIT_PREFIX))
            assertTrue(c.runners >= 5, "${c.id}: ${c.runners} runners")
        }
        // walking at 5 km/h: 100-125 steps a minute, stance 58-68 % (Perry); an easy jog: 150-180, stance 30-45 %
        assertTrue(walk.cadence in 100.0..125.0 && walk.stanceFraction in 0.58..0.68, "walk ${walk.cadence} ${walk.stanceFraction}")
        assertTrue(jog.cadence in 150.0..185.0 && jog.stanceFraction in 0.28..0.48, "jog ${jog.cadence} ${jog.stanceFraction}")
        // the left foot strikes about half a stride after the right (±10 %)
        for (c in listOf(walk, jog)) assertTrue(abs(c.strikeL - 0.5) < 0.1, "${c.id}: left strike at ${c.strikeL}")
        // walking has double support, jogging a flight phase
        assertTrue(walk.toeOffL > 0.0 && walk.toeOffL < walk.toeOffR, "walk: left toe-off ${walk.toeOffL} inside right stance")
        assertTrue(jog.toeOffR < jog.strikeL, "jog: flight between right toe-off ${jog.toeOffR} and left strike ${jog.strikeL}")
    }

    @Test
    fun armsSwingAgainstTheLegsAndLoopsAreSmooth() {
        for (c in listOf(walk, jog)) {
            val n = 200
            var corr = 0.0; var a2 = 0.0; var b2 = 0.0
            val am = (0 until n).sumOf { c.at("shoulder_flex_r", it * c.stride / n) } / n
            val hm = (0 until n).sumOf { c.at("hip_flex_r", it * c.stride / n) } / n
            for (i in 0 until n) {
                val t = i * c.stride / n
                val a = c.at("shoulder_flex_r", t) - am; val h = c.at("hip_flex_r", t) - hm
                corr += a * h; a2 += a * a; b2 += h * h
            }
            val r = corr / sqrt(a2 * b2)
            assertTrue(r < -0.5, "${c.id}: right arm vs right hip correlation $r (should swing opposite)")
            // C1 across the loop: no jump or kink at the wrap (central difference vs one-sided)
            for (ch in c.channels) {
                val h = c.stride / 1000
                val v0 = c.at(ch, -1e-9); val v1 = c.at(ch, 1e-9)
                val range = (0 until 100).map { c.at(ch, it * c.stride / 100) }.let { it.max() - it.min() }.coerceAtLeast(1e-6)
                assertTrue(abs(v1 - v0) < 1e-6 * range + 1e-9, "${c.id} $ch jumps at the wrap")
                val dl = (c.at(ch, 0.0) - c.at(ch, -h)) / h; val dr = (c.at(ch, h) - c.at(ch, 0.0)) / h
                assertTrue(abs(dl - dr) <= 0.05 * range / c.stride * 100 + 1e-6, "${c.id} $ch kinks at the wrap ($dl vs $dr)")
            }
        }
    }

    @Test
    fun kneesAndFeetLookLikeGait() {
        fun span(c: GaitClip, ch: String) = (0 until 100).map { c.at(ch, it * c.stride / 100) }.let { it.min() to it.max() }
        val wk = span(walk, "knee_flex_r"); val jk = span(jog, "knee_flex_r")
        assertTrue(wk.second in 55.0..75.0 && wk.first < 15.0, "walk knee $wk")
        assertTrue(jk.second in 80.0..120.0, "jog knee $jk")
        assertTrue(span(jog, "elbow_flex_r").first > 70.0, "jog elbows stay bent")
    }
}
