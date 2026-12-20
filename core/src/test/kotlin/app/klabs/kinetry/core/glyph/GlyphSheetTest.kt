package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.ContentSource
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Developer aid, skipped by default: renders contact sheets of every archetype and every exercise
 * glyph so the drawings can be checked by eye. Run with `KINETRY_GLYPH_SHEET=/some/dir`.
 */
class GlyphSheetTest {
    private val outDir = System.getenv("KINETRY_GLYPH_SHEET")

    @Test
    fun renderSheets() {
        assumeTrue(outDir != null)
        val dir = File(outDir!!).apply { mkdirs() }
        val archetypeCells = Archetypes.all.flatMap { a ->
            val anim = a.animation()
            anim.poses.indices.map { i -> Triple("${a.id}#$i", anim, i) }
        }
        sheet(File(dir, "archetypes.png"), archetypeCells)
        val content = System.getProperty("kinetry.content")?.let { File(it) }
        if (content != null && File(content, "exercises.json").exists()) {
            val repo = ContentRepository.load(
                ContentSource(File(content, "exercises.json").readText(), File(content, "programs.json").readText()),
            )
            val cells = repo.exercises.map { e -> Triple(e.id, Archetypes.forRef(e.glyph)!!, -1) }
            cells.chunked(80).forEachIndexed { n, chunk -> sheet(File(dir, "exercises-$n.png"), chunk) }
        }
    }

    private fun sheet(file: File, cells: List<Triple<String, GlyphAnimation, Int>>) {
        val cw = 200
        val ch = 200
        val cols = 8
        val rows = (cells.size + cols - 1) / cols
        val img = BufferedImage(cols * cw, rows * ch, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0xF4F0E6); g.fillRect(0, 0, img.width, img.height)
        cells.forEachIndexed { idx, (label, anim, frame) ->
            val ox = (idx % cols) * cw
            val oy = (idx / cols) * ch
            g.color = Color(0xD8D2C4); g.drawRect(ox, oy, cw - 1, ch - 1)
            val frames = if (frame >= 0) listOf(frame) else anim.poses.indices.toList()
            frames.forEachIndexed { j, f ->
                val fig = anim.keyframe(f).fit(cw.toDouble(), (ch - 20).toDouble(), 14.0, anim.bounds)
                draw(g, fig, anim.archetype, ox, oy + 16, alpha = if (j == frames.lastIndex) 255 else 90)
            }
            g.color = Color.BLACK
            g.drawString(label, ox + 4, oy + 13)
        }
        g.dispose()
        ImageIO.write(img, "png", file)
    }

    private fun draw(g: Graphics2D, f: FittedFigure, a: GlyphArchetype, ox: Int, oy: Int, alpha: Int) {
        g.color = Color(150, 150, 150, alpha)
        g.stroke = BasicStroke(1f)
        g.draw(Line2D.Double(ox + 4.0, oy + f.groundY, ox + 196.0, oy + f.groundY))
        for (s in f.figure.segments) {
            val (p, q) = f.endpoints(s)
            val near = f.figure.isNear(s.side)
            val base = if (s in a.working) Color(0xC8, 0x3A, 0x1E) else Color(0x22, 0x22, 0x22)
            g.color = Color(base.red, base.green, base.blue, if (near) alpha else alpha * 45 / 100)
            g.stroke = BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(Line2D.Double(ox + p.x, oy + p.y, ox + q.x, oy + q.y))
        }
        val h = f[GlyphPoint.HEAD]
        g.color = Color(0x22, 0x22, 0x22, alpha)
        g.draw(Ellipse2D.Double(ox + h.x - f.headRadius, oy + h.y - f.headRadius, 2 * f.headRadius, 2 * f.headRadius))
        if (alpha == 255) {
            val m = f.angle(a.keyAngle)
            g.color = Color(0x1E, 0x5A, 0xC8)
            g.fill(Ellipse2D.Double(ox + m.vertex.x - 4, oy + m.vertex.y - 4, 8.0, 8.0))
            g.drawString("${a.keyAngle.label} ${m.degrees.toInt()}°", ox + 120, oy + 180)
        }
    }
}
