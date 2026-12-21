package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.geom.Rect
import app.klabs.kinetry.core.geom.Vec2
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Where a key-angle label goes: [box] is the text's box (the plate is drawn [AngleLabelPlacer.Metrics.margin]
 * wider and [AngleLabelPlacer.Metrics.vInset] taller), [leader] asks for a line from the arc to it.
 */
data class AngleLabelSpot(val box: Rect, val leader: Boolean)

/**
 * Places the key-angle label (B6) in canvas pixels, so the drawing code (Compose in the app, the
 * contact sheets in tests) and the tests share one rule. The label goes at the first spot, in order,
 * whose plate (inflated by [Metrics.margin]) misses every limb, the head, any prop and every [avoid]
 * box (a control drawn over the tile, like the hero's pause button): outside the angle on the bisector,
 * the bisector turned ±45°, below the vertex, beside the ground line, then a ring of spots round the
 * vertex (nearest the bisector first, then a wider ring), then anywhere on the tile, nearest first. If none is clear, the first spot that at least misses the [avoid] boxes wins: a label may
 * touch a limb, but is never covered by a control.
 */
object AngleLabelPlacer {
    /** Sizes in pixels: arc radius, plate margin, arc gap, plate vertical inset, side gap and leader thresholds. */
    data class Metrics(
        val arcR: Double,
        val margin: Double,
        val gap: Double,
        val vInset: Double,
        val side: Double,
        val pushFar: Double,
        val pushNear: Double,
    ) {
        companion object {
            /** The app's values (18dp arc, 4dp margin, 6dp gap, 2dp inset, 8dp side, 24/30dp leader) at [density] px per dp. */
            fun forDensity(density: Double) = Metrics(18 * density, 4 * density, 6 * density, 2 * density, 8 * density, 24 * density, 30 * density)
        }
    }

    /**
     * @param w label text width, [h] its height.
     * @param canvasW the tile's size; [dx] this figure's offset in it (side-by-side reduced motion), so the
     *   returned box is in the figure's own coordinates (canvas x − [dx]).
     * @param avoid boxes in canvas coordinates the label's plate must not touch.
     */
    fun place(
        f: FittedFigure, key: KeyAngle, props: List<PropShape>,
        w: Double, h: Double, canvasW: Double, canvasH: Double, dx: Double, stroke: Double,
        m: Metrics, avoid: List<Rect> = emptyList(),
    ): AngleLabelSpot? {
        val mark = f.angle(key)
        if (mark.degrees.isNaN()) return null
        val v = mark.vertex
        val ua = unit(mark.a - v)
        val uc = unit(mark.c - v)
        var b = unit(ua + uc)
        if (b == Vec2.ZERO) b = Vec2(-ua.y, ua.x)
        val m4 = m.margin
        fun gapFor(u: Vec2) = m.arcR + m.gap + abs(u.x) * (w / 2 + m4) + abs(u.y) * (h / 2 + m.vInset)
        val out = Vec2(-b.x, -b.y)
        fun turned(o: Vec2, deg: Double): Vec2 {
            val t = Math.toRadians(deg)
            val cs = cos(t); val sn = sin(t)
            return Vec2(o.x * cs - o.y * sn, o.x * sn + o.y * cs)
        }
        val ground = f.groundY
        val gap = gapFor(out)
        val want = v + out * gap
        val first = listOf(
            want,
            turned(out, 45.0).let { v + it * gapFor(it) },
            turned(out, -45.0).let { v + it * gapFor(it) },
            Vec2(v.x, v.y + gapFor(Vec2(0.0, 1.0))),
            Vec2(v.x + m.arcR + w / 2 + m.side, ground - h / 2 - m4),
            Vec2(v.x - m.arcR - w / 2 - m.side, ground - h / 2 - m4),
        )
        // Then a ring round the vertex, nearest the bisector first, and a wider ring (with a leader).
        val ring = listOf(0.0, 0.0 + 16 * m.margin / 4).flatMap { extra ->
            (0 until 12).map { it * 30.0 }.sortedBy { minOf(it, 360 - it) }.map { a ->
                turned(out, a).let { u -> v + u * (gapFor(u) + extra) }
            }
        }
        // Last, every spot on an 8dp grid over the tile, nearest the vertex first (with a leader).
        val step = 2 * m.margin
        val grid = buildList {
            var y = m4 + h / 2
            while (y <= canvasH - m4 - h / 2) {
                var x = m4 - dx + w / 2
                while (x <= canvasW - dx - m4 - w / 2) { add(Vec2(x, y)); x += step }
                y += step
            }
        }.sortedBy { (it - v).length }
        val candidates = first + ring + grid
        val segs = f.figure.segments.map { sg -> f.endpoints(sg) } +
            props.flatMap { sh ->
                when (sh) {
                    is PropShape.Line -> listOf(f.map(sh.a) to f.map(sh.b))
                    else -> {
                        val bx = sh.box
                        val tl = f.map(Vec2(bx.left, bx.top)); val br = f.map(Vec2(bx.right, bx.bottom))
                        val tr = Vec2(br.x, tl.y); val bl = Vec2(tl.x, br.y)
                        listOf(tl to tr, tr to br, br to bl, bl to tl, tl to br)
                    }
                }
            }
        val head = f[GlyphPoint.HEAD]
        val headR = f.headRadius + stroke / 2
        val local = avoid.map { Rect(it.left - dx, it.top, it.right - dx, it.bottom) }
        fun place(c0: Vec2): Rect {
            val l = c0.x - w / 2
            val lo = m4 - dx
            val hi = canvasW - dx - w - m4
            val left = if (hi < lo) lo else l.coerceIn(lo, hi)
            val t = (c0.y - h / 2).coerceIn(m4, maxOf(m4, canvasH - h - m4))
            return Rect(left, t, left + w, t + h)
        }
        fun plate(r: Rect, extra: Double) = Rect(r.left - m4 - extra, r.top - m.vInset - extra, r.right + m4 + extra, r.bottom + m.vInset + extra)
        fun missesAvoid(r: Rect): Boolean {
            val p = plate(r, 0.0)
            return local.none { overlaps(p, it) }
        }
        fun clear(r: Rect): Boolean {
            if (!missesAvoid(r)) return false
            val big = plate(r, m4 + stroke / 2)
            if (segs.any { (p, q) -> segmentHitsRect(p, q, big) }) return false
            val nx = head.x.coerceIn(big.left, big.right); val ny = head.y.coerceIn(big.top, big.bottom)
            return hypot(nx - head.x, ny - head.y) > headR
        }
        val spots = candidates.map(::place)
        val spot = spots.firstOrNull(::clear) ?: spots.firstOrNull(::missesAvoid) ?: place(want)
        val center = Vec2((spot.left + spot.right) / 2, (spot.top + spot.bottom) / 2)
        val pushed = (center - want).length > m.pushFar || (center - v).length > m.arcR + m.pushNear + maxOf(w, h) / 2
        return AngleLabelSpot(spot, pushed)
    }

    /** True when the plates of two boxes share any area. */
    fun overlaps(a: Rect, b: Rect): Boolean = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** True when the segment [p]–[q] touches [r] (Liang–Barsky clip). */
    fun segmentHitsRect(p: Vec2, q: Vec2, r: Rect): Boolean {
        var t0 = 0.0
        var t1 = 1.0
        val dx = q.x - p.x
        val dy = q.y - p.y
        fun clip(den: Double, num: Double): Boolean {
            if (den == 0.0) return num <= 0.0
            val t = num / den
            if (den < 0.0) { if (t > t1) return false; if (t > t0) t0 = t } else { if (t < t0) return false; if (t < t1) t1 = t }
            return true
        }
        return clip(-dx, p.x - r.left) && clip(dx, r.right - p.x) && clip(-dy, p.y - r.top) && clip(dy, r.bottom - p.y) && t0 <= t1
    }

    private fun unit(o: Vec2): Vec2 {
        val l = o.length
        return if (l < 1e-3) Vec2.ZERO else Vec2(o.x / l, o.y / l)
    }
}
