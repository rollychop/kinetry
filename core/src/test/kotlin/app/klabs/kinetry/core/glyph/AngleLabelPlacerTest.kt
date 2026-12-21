package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.ContentSource
import app.klabs.kinetry.core.geom.Rect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The key-angle label keeps out of controls over the tile (M2 major 1) for every exercise, at 1.0x and 1.6x. */
class AngleLabelPlacerTest {
    private val d = 3.0 // xxhdpi, as the screenshots
    private val metrics = AngleLabelPlacer.Metrics.forDensity(d)

    private fun repo(): ContentRepository {
        val dir = File(System.getProperty("kinetry.content") ?: "../../app/src/main/assets/content")
        return ContentRepository.load(ContentSource(File(dir, "exercises.json").readText(), File(dir, "programs.json").readText()))
    }

    /** "KNEE 158°" in the 12sp mono annotation face: about 7.6dp a character with tracking, 16dp tall. */
    private fun label(scale: Double) = 9 * 7.6 * scale * d to 16 * scale * d

    @Test fun theHeroLabelNeverGoesUnderThePauseButton() {
        val tileW = 320 * d
        val tileH = 240 * d
        val avoid = listOf(Rect(tileW - 64 * d, tileH - 64 * d, tileW, tileH))
        var checked = 0
        for (e in repo().exercises) {
            val anim = Archetypes.forRef(e.glyph) ?: continue
            for (scale in listOf(1.0, 1.6)) {
                val (w, h) = label(scale)
                // Every phase of the loop, as the label follows the moving figure.
                for (i in 0 until 24) {
                    val fig = anim.figureAt(i / 24.0).fit(tileW, tileH, 20 * d, anim.bounds, top = 8 * d)
                    val spot = AngleLabelPlacer.place(fig, anim.archetype.keyAngle, anim.props(fig.figure), w, h, tileW, tileH, 0.0, 5 * d, metrics, avoid)
                        ?: continue
                    val plate = Rect(spot.box.left - metrics.margin, spot.box.top - metrics.vInset, spot.box.right + metrics.margin, spot.box.bottom + metrics.vInset)
                    assertFalse("${e.id} at ${scale}x, phase $i: label under the pause button", AngleLabelPlacer.overlaps(plate, avoid[0]))
                    assertTrue("${e.id}: label outside the tile", spot.box.left >= 0 && spot.box.right <= tileW && spot.box.top >= 0 && spot.box.bottom <= tileH)
                    checked++
                }
            }
        }
        assertTrue(checked > 151 * 40)
    }

    @Test fun withoutObstaclesTheLabelStaysOnTheBisectorWhenItIsClear() {
        val anim = Archetypes.byId("squat")!!.animation()
        val fig = anim.keyframe(1).fit(960.0, 720.0, 60.0, anim.bounds)
        val (w, h) = label(1.0)
        val free = AngleLabelPlacer.place(fig, anim.archetype.keyAngle, anim.props(fig.figure), w, h, 960.0, 720.0, 0.0, 15.0, metrics)!!
        // Blocking exactly that spot moves the label elsewhere, clear of the block.
        val block = Rect(free.box.left - 2, free.box.top - 2, free.box.right + 2, free.box.bottom + 2)
        val moved = AngleLabelPlacer.place(fig, anim.archetype.keyAngle, anim.props(fig.figure), w, h, 960.0, 720.0, 0.0, 15.0, metrics, listOf(block))!!
        assertFalse(AngleLabelPlacer.overlaps(moved.box, block))
    }
}
