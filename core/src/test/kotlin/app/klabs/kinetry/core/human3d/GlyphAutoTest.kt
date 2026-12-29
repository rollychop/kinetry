package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.glyph.Archetypes
import org.junit.Test
import kotlin.test.assertTrue

/** Glyph -> 3D for every archetype: which pass the automatic path (M1 report list). */
class GlyphAutoTest {
    @Test
    fun everyArchetypeIsTriedAndTheReportListsTheResult() {
        val frame = BodyFrameTest.load("f")
        val results = Archetypes.all.map { GlyphAuto.evaluate(it, frame) }
        val pass = results.filter { it.passes }
        val fail = results.filter { !it.passes }
        println("glyph-auto: ${pass.size} of ${results.size} archetypes pass the automatic 3D path")
        println("glyph-auto pass: " + pass.joinToString { it.id })
        fail.groupBy { it.failures.first().substringBefore(":") }.forEach { (why, rs) ->
            println("glyph-auto fail [$why]: " + rs.joinToString { r -> r.id + (if (r.clip != null) " (" + r.failures.joinToString("; ") + ")" else "") })
        }
        // the squat archetype is the hero family's own glyph: its auto path must pass too
        assertTrue(results.first { it.id == "squat" }.passes, results.first { it.id == "squat" }.failures.joinToString())
        val male = BodyFrameTest.load("m")
        val malePass = Archetypes.all.filter { GlyphAuto.evaluate(it, male).passes }.map { it.id }
        println("glyph-auto male: ${malePass.size} pass" + (if (malePass.toSet() != pass.map { it.id }.toSet()) ": " + malePass.joinToString() else " (same as female)"))
        // every hero clip is mapped from its archetype
        for ((id, clip) in SquatClips.BY_ARCHETYPE) assertTrue(Archetypes.byId(id) != null && clip in SquatClips.ALL, id)
    }
}
