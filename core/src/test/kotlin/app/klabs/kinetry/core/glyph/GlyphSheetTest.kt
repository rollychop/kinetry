package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.ContentSource
import org.junit.Assume.assumeTrue
import org.junit.Test
import app.klabs.kinetry.core.geom.Vec2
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
        // KINETRY_GLYPH_ONLY=id,id,…: a large sheet of just those archetypes, every keyframe, for close checks.
        System.getenv("KINETRY_GLYPH_ONLY")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.let { ids ->
            val cells = ids.mapNotNull { Archetypes.byId(it) }.flatMap { a ->
                val anim = a.animation()
                anim.poses.indices.map { i -> Triple("${a.id}#$i", anim, i) }
            }
            sheet(File(dir, "focus.png"), cells, cw = 260, ch = 260, cols = 6)
            sheet(File(dir, "focus-big.png"), cells.take(4), cw = 420, ch = 420, cols = 4)
            sheet(File(dir, "focus-thumbs.png"), cells, cw = 90, ch = 90, cols = 12, labels = false)
        }
        val archetypeCells = Archetypes.all.flatMap { a ->
            val anim = a.animation()
            anim.poses.indices.map { i -> Triple("${a.id}#$i", anim, i) }
        }
        archetypeCells.chunked(96).forEachIndexed { n, chunk -> sheet(File(dir, "archetypes-$n.png"), chunk) }
        sheet(File(dir, "vignettes.png"), Archetypes.vignettes.flatMap { a ->
            val anim = a.animation()
            anim.poses.indices.map { i -> Triple("${a.id}#$i", anim, i) }
        })
        val content = System.getProperty("kinetry.content")?.let { File(it) }
        if (content != null && File(content, "exercises.json").exists()) {
            val repo = ContentRepository.load(
                ContentSource(File(content, "exercises.json").readText(), File(content, "programs.json").readText()),
            )
            val cells = repo.exercises.map { e -> Triple(e.id, Archetypes.forRef(e.glyph)!!, 1) }
            cells.chunked(80).forEachIndexed { n, chunk -> sheet(File(dir, "exercises-$n.png"), chunk) }
            // Thumbnail size (72dp tiles): small cells.
            cells.chunked(160).forEachIndexed { n, chunk -> sheet(File(dir, "thumbs-$n.png"), chunk, cw = 90, ch = 90, cols = 16, labels = false) }
        }
    }

    private fun sheet(
        file: File, cells: List<Triple<String, GlyphAnimation, Int>>,
        cw: Int = 200, ch: Int = 200, cols: Int = 8, labels: Boolean = true,
    ) {
        val rows = (cells.size + cols - 1) / cols
        val img = BufferedImage(cols * cw, rows * ch, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0xF4F0E6); g.fillRect(0, 0, img.width, img.height)
        cells.forEachIndexed { idx, (label, anim, frame) ->
            val ox = (idx % cols) * cw
            val oy = (idx / cols) * ch
            g.color = Color(0xD8D2C4); g.drawRect(ox, oy, cw - 1, ch - 1)
            val top = if (labels) 16 else 0
            val f = frame.coerceAtMost(anim.poses.size - 1)
            val figure = anim.keyframe(f)
            val fig = figure.fit(cw.toDouble(), (ch - top).toDouble(), cw * 0.07, anim.bounds)
            draw(g, fig, anim, ox, oy + top, cw, stroke = if (labels) 4f else 2.5f, annotate = labels)
            if (labels) {
                g.color = Color.BLACK
                g.drawString(label, ox + 4, oy + 13)
            }
        }
        g.dispose()
        ImageIO.write(img, "png", file)
    }

    private fun draw(g: Graphics2D, f: FittedFigure, anim: GlyphAnimation, ox: Int, oy: Int, cw: Int, stroke: Float, annotate: Boolean) {
        val a = anim.archetype
        val alpha = 255
        g.color = Color(150, 150, 150, alpha)
        g.stroke = BasicStroke(1f)
        g.draw(Line2D.Double(ox + 4.0, oy + f.groundY, ox + cw - 4.0, oy + f.groundY))
        val props = anim.props(f.figure)
        fun prop(sh: PropShape) {
            val bg = Color(0xF4F0E6)
            when (sh) {
                is PropShape.Line -> {
                    val p = f.map(sh.a); val q = f.map(sh.b)
                    g.color = when (sh.style) { PropStyle.BAR -> Color(0x22, 0x22, 0x22); PropStyle.BAND -> Color(0xC8, 0x3A, 0x1E); else -> Color(0x85, 0x7D, 0x6E) }
                    g.stroke = BasicStroke(if (sh.style == PropStyle.BAR) stroke * 0.8f else 1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    g.draw(Line2D.Double(ox + p.x, oy + p.y, ox + q.x, oy + q.y))
                }
                is PropShape.Circle -> {
                    val c = f.map(sh.c); val r = sh.r * f.scale
                    val e = Ellipse2D.Double(ox + c.x - r, oy + c.y - r, 2 * r, 2 * r)
                    if (sh.style == PropStyle.BAR) { g.color = Color(0x22, 0x22, 0x22); g.fill(e) } else {
                        g.color = bg; g.fill(e); g.color = Color(0x22, 0x22, 0x22); g.stroke = BasicStroke(stroke * 0.6f); g.draw(e)
                    }
                }
                is PropShape.Box -> {
                    val p = f.map(Vec2(sh.rect.left, sh.rect.top)); val q = f.map(Vec2(sh.rect.right, sh.rect.bottom))
                    val r = java.awt.geom.RoundRectangle2D.Double(ox + p.x, oy + p.y, q.x - p.x, q.y - p.y, 4.0, 4.0)
                    if (sh.style == PropStyle.PLATE) { g.color = bg; g.fill(r); g.color = Color(0x22, 0x22, 0x22); g.stroke = BasicStroke(stroke * 0.6f) } else {
                        g.color = Color(0x85, 0x7D, 0x6E); g.stroke = BasicStroke(1.5f)
                    }
                    g.draw(r)
                }
            }
        }
        if (anim.mat) {
            val b = anim.bounds
            val l = f.map(Vec2(b.left - 0.04, 1.0)); val r = f.map(Vec2(b.right + 0.04, 1.0))
            g.color = Color(0xB8, 0xB0, 0xA0); g.stroke = BasicStroke(stroke * 0.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(Line2D.Double(ox + l.x, oy + l.y + stroke / 2, ox + r.x, oy + r.y + stroke / 2))
        }
        props.filter { !it.front }.forEach(::prop)
        for (ft in f.feet) {
            val near = f.figure.isNear(ft.side)
            g.color = Color(0x22, 0x22, 0x22, if (near) alpha else alpha * 45 / 100)
            g.stroke = BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(Line2D.Double(ox + ft.ankle.x, oy + ft.ankle.y, ox + ft.toe.x, oy + ft.toe.y))
        }
        for (s in f.figure.segments.sortedBy { if (f.figure.isNear(it.side)) 1 else 0 }) {
            val (p, q) = f.endpoints(s)
            val near = f.figure.isNear(s.side)
            val base = if (s in a.working) Color(0xC8, 0x3A, 0x1E) else Color(0x22, 0x22, 0x22)
            g.color = Color(base.red, base.green, base.blue, if (near) alpha else alpha * 45 / 100)
            g.stroke = BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(Line2D.Double(ox + p.x, oy + p.y, ox + q.x, oy + q.y))
        }
        val h = f[GlyphPoint.HEAD]
        val head = Ellipse2D.Double(ox + h.x - f.headRadius, oy + h.y - f.headRadius, 2 * f.headRadius, 2 * f.headRadius)
        g.color = Color(0xF4F0E6); g.fill(head)
        g.color = Color(0x22, 0x22, 0x22, alpha)
        g.draw(head)
        props.filter { it.front }.forEach(::prop)
        if (annotate) {
            val m = f.angle(a.keyAngle)
            g.color = Color(0x1E, 0x5A, 0xC8)
            g.fill(Ellipse2D.Double(ox + m.vertex.x - 4, oy + m.vertex.y - 4, 8.0, 8.0))
            g.drawString("${a.keyAngle.label} ${m.degrees.toInt()}°", ox + cw - 80, oy + 180)
        }
    }
}
