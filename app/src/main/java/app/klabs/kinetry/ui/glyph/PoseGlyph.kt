package app.klabs.kinetry.ui.glyph

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.geom.Vec2
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.FittedFigure
import app.klabs.kinetry.core.glyph.GlyphAnimation
import app.klabs.kinetry.core.glyph.GlyphArchetype
import app.klabs.kinetry.core.glyph.GlyphJoint
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.KeyAngle
import app.klabs.kinetry.core.glyph.PropShape
import app.klabs.kinetry.core.glyph.PropStyle
import app.klabs.kinetry.core.glyph.Segment
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtMotion
import app.klabs.kinetry.ui.theme.KtShape
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.geometry.Rect
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * When true, looping glyphs hold their start pose. Screenshot tests set it so pictures are repeatable;
 * the app never does (reduced motion has its own side-by-side form).
 */
val LocalFreezeGlyphs = staticCompositionLocalOf { false }

/** How a [PoseGlyph] moves. */
sealed interface GlyphMotion {
    /** One keyframe, still. Negative indexes count from the end. */
    data class Still(val frame: Int = 1) : GlyphMotion

    /** Loops through every keyframe; with reduced motion, first and last keyframes side by side. */
    data class Loop(val playing: Boolean = true, val startPhase: Double = 0.0) : GlyphMotion
}

/** The animation for an exercise's glyph, remembered per exercise. Falls back to a standing figure. */
@Composable
fun rememberGlyph(exercise: Exercise): GlyphAnimation = remember(exercise.id) {
    Archetypes.forRef(exercise.glyph) ?: Archetypes.byId("stand")!!.animation()
}

/** Figures for empty states, the rest day and the welcome screen, built from core's archetypes. */
object Vignettes {
    private fun of(id: String) = Archetypes.byId(id)!!

    /** Arms out, palms up: "nothing here". */
    val shrug: GlyphAnimation by lazy { Archetypes.vignette("shrug")!!.animation() }

    /** Lying flat in savasana, arms resting by the body: empty history. */
    val rest: GlyphAnimation by lazy { of("savasana").animation() }

    /** Standing at ease with a water bottle: rest day. Frame 1 is the sip. */
    val restDay: GlyphAnimation by lazy { Archetypes.vignette("stand_bottle")!!.animation() }

    /** Welcome: squat → forward fold → lunge. */
    val welcome: GlyphAnimation by lazy { Archetypes.vignette("welcome")!!.animation() }

    /** Side-on squat for the camera setup diagram and the form-check card. */
    val squat: GlyphAnimation by lazy { of("squat").animation() }

    /** One representative figure per discipline, for quick-start tiles: (animation, keyframe). */
    fun forDiscipline(d: Discipline): Pair<GlyphAnimation, Int> = when (d) {
        Discipline.STRENGTH -> of("squat_back").animation() to 1
        Discipline.YOGA -> of("warrior_2").animation() to 1
        Discipline.MOBILITY -> of("low_lunge").animation() to 1
        Discipline.CARDIO -> of("run").animation() to 0
    }
}

/** Localised stem for an annotated angle (`KNEE`). */
@Composable
fun angleStem(joint: GlyphJoint): String = stringResource(
    when (joint) {
        GlyphJoint.KNEE -> R.string.angle_knee
        GlyphJoint.HIP -> R.string.angle_hip
        GlyphJoint.ELBOW -> R.string.angle_elbow
        GlyphJoint.SHOULDER -> R.string.angle_shoulder
    },
)

/** A TalkBack description of an exercise's glyph. */
@Composable
fun glyphDescription(exercise: Exercise, animation: GlyphAnimation): String {
    val key = animation.archetype.keyAngle
    val deg = animation.keyframe(animation.poses.size - 1).angle(key).degrees.roundToInt()
    return stringResource(R.string.a11y_glyph, exercise.name, angleStem(key.joint).lowercase(), deg)
}

/**
 * The pose glyph (B6): a stick figure computed from joint angles, on a ruled grid tile.
 * Ink limbs; working segments in the discipline colour; far-side limbs at 45%; hairline ground;
 * optional key-angle arc with a mono label. [contentDescription] null makes it decorative.
 */
@Composable
fun PoseGlyph(
    animation: GlyphAnimation,
    modifier: Modifier = Modifier,
    discipline: Discipline? = null,
    motion: GlyphMotion = GlyphMotion.Still(),
    stroke: Dp = 3.dp,
    showAngle: Boolean = false,
    grid: Boolean = true,
    tile: Color? = Kt.colors.surfaceSunk,
    ink: Color = Kt.colors.ink,
    working: Color? = null,
    padding: Dp = 12.dp,
    contentDescription: String? = null,
    /** Fill behind the head and joints; defaults to the tile (or the background). Transparent for an outline. */
    plateColor: Color? = null,
) {
    val c = Kt.colors
    val reduce = Kt.reduceMotion
    val loop = motion as? GlyphMotion.Loop
    var phase by remember(animation) { mutableDoubleStateOf(loop?.startPhase ?: 0.0) }
    val legs = animation.poses.size
    val frozen = LocalFreezeGlyphs.current
    LaunchedEffect(animation, loop?.playing, reduce, frozen) {
        if (loop == null || !loop.playing || reduce || frozen) return@LaunchedEffect
        var last = -1L
        while (true) {
            withInfiniteAnimationFrameNanos { t ->
                if (last >= 0) phase += (t - last) / 1e9 / (legs * KtMotion.GLYPH_LEG_MS / 1000.0)
                last = t
            }
        }
    }
    val measurer = rememberTextMeasurer()
    val stem = angleStem(animation.archetype.keyAngle.joint).uppercase()
    val labelStyle = Kt.type.annotation.copy(color = c.inkMuted)
    val workColor = working ?: discipline?.let { c.of(it).line } ?: ink
    val semantics = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription; role = Role.Image }
    } else {
        Modifier.clearAndSetSemantics { }
    }
    Canvas(
        modifier
            .then(if (tile != null) Modifier.clip(KtShape.plate) else Modifier)
            .then(semantics),
    ) {
        val plate = plateColor ?: tile ?: c.bg
        if (tile != null) drawRect(tile)
        val pad = padding.toPx()
        val strokePx = stroke.toPx()
        val side = loop != null && reduce
        val figures: List<Pair<FittedFigure, Float>> = if (side) {
            // Reduced motion: first and last keyframes side by side, an arrow between.
            val half = (size.width - 24.dp.toPx()) / 2
            val first = animation.keyframe(0).fit(half.toDouble(), size.height.toDouble(), pad.toDouble(), animation.bounds)
            val last = animation.keyframe(legs - 1).fit(half.toDouble(), size.height.toDouble(), pad.toDouble(), animation.bounds)
            listOf(first to 0f, last to half + 24.dp.toPx())
        } else {
            // A still fills its plate; a loop keeps one scale for every phase so it doesn't pump.
            val (figure, frame) = when (motion) {
                is GlyphMotion.Still -> animation.keyframe(Math.floorMod(motion.frame, legs).coerceIn(0, legs - 1)).let { f ->
                    f to animation.props(f).fold(f.bounds) { acc, sh -> acc.union(sh.box) }
                }
                is GlyphMotion.Loop -> animation.figureAt(phase) to animation.bounds
            }
            listOf(figure.fit(size.width.toDouble(), size.height.toDouble(), pad.toDouble(), frame) to 0f)
        }
        val ground = figures.first().first.groundY.toFloat()
        if (grid) drawGrid(c.hairline, ground)
        drawLine(c.outline.copy(alpha = 0.7f), Offset(pad * 0.5f, ground), Offset(size.width - pad * 0.5f, ground), strokeWidth = 1.dp.toPx())
        figures.forEachIndexed { i, (fitted, dx) ->
            translate(left = dx) {
                if (animation.mat) drawMat(fitted, animation, c.outline.copy(alpha = 0.55f), strokePx)
                val props = animation.props(fitted.figure)
                props.filter { !it.front }.forEach { drawProp(fitted, it, ink, workColor, c.inkMuted, plate, strokePx) }
                drawFigure(fitted, animation.archetype, ink, workColor, strokePx, plate)
                props.filter { it.front }.forEach { drawProp(fitted, it, ink, workColor, c.inkMuted, plate, strokePx) }
                val annotate = showAngle && (!side || i == figures.size - 1)
                if (annotate) drawAngle(fitted, animation.archetype.keyAngle, c.ink, c.inkMuted, stem, measurer, labelStyle, c.surfaceSunk, plate, dx, props, strokePx)
            }
        }
        if (side) {
            val y = size.height / 2
            val x0 = size.width / 2 - 8.dp.toPx()
            val x1 = size.width / 2 + 8.dp.toPx()
            val w = 1.5.dp.toPx()
            drawLine(c.inkMuted, Offset(x0, y), Offset(x1, y), strokeWidth = w, cap = StrokeCap.Round)
            drawLine(c.inkMuted, Offset(x1, y), Offset(x1 - 5.dp.toPx(), y - 4.dp.toPx()), strokeWidth = w, cap = StrokeCap.Round)
            drawLine(c.inkMuted, Offset(x1, y), Offset(x1 - 5.dp.toPx(), y + 4.dp.toPx()), strokeWidth = w, cap = StrokeCap.Round)
        }
    }
}

/** A sunk plate with the 16dp ruled grid, for collages and setup diagrams. */
fun Modifier.ruledPlate(): Modifier = composed {
    val c = Kt.colors
    drawBehind {
        drawRect(c.surfaceSunk)
        drawGrid(c.hairline, size.height - 16.dp.toPx())
    }
}

/** 16dp ruled grid, aligned so one line is the ground. */
private fun DrawScope.drawGrid(color: Color, ground: Float) {
    val step = 16.dp.toPx()
    val w = 1.dp.toPx()
    var y = ground % step
    while (y < size.height) {
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = w)
        y += step
    }
    var x = (size.width / 2) % step
    while (x < size.width) {
        drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = w)
        x += step
    }
}

private fun Vec2.o() = Offset(x.toFloat(), y.toFloat())

/** A mat under a floor move: a short thick band on the ground line, just wider than the figure. */
private fun DrawScope.drawMat(f: FittedFigure, anim: GlyphAnimation, color: Color, stroke: Float) {
    val b = anim.bounds
    val l = f.map(Vec2(b.left - 0.03, 1.0)).o()
    val r = f.map(Vec2(b.right + 0.03, 1.0)).o()
    val h = (stroke * 0.8f).coerceAtLeast(2.dp.toPx())
    drawLine(color, Offset(l.x, l.y + h / 2), Offset(r.x, r.y + h / 2), strokeWidth = h, cap = StrokeCap.Round)
}

/** Draws one prop shape: bars in ink, plates outlined and filled with the plate colour, furniture muted. */
private fun DrawScope.drawProp(f: FittedFigure, sh: PropShape, ink: Color, work: Color, muted: Color, plate: Color, stroke: Float) {
    val thin = 1.5.dp.toPx()
    when (sh) {
        is PropShape.Line -> {
            val (color, w) = when (sh.style) {
                PropStyle.BAR -> ink to stroke * 0.75f
                PropStyle.BAND -> work to thin
                else -> muted to thin
            }
            drawLine(color, f.map(sh.a).o(), f.map(sh.b).o(), strokeWidth = w, cap = StrokeCap.Round)
        }
        is PropShape.Circle -> {
            val c = f.map(sh.c).o()
            val r = (sh.r * f.scale).toFloat()
            if (sh.style == PropStyle.BAR) {
                drawCircle(ink, r, c)
            } else if (sh.style == PropStyle.PLATE) {
                // A weight reads as solid kit, never as a second head: a toned disc with an inner rim.
                drawCircle(plate, r, c)
                drawCircle(muted.copy(alpha = 0.45f), r, c)
                drawCircle(ink, r, c, style = Stroke(stroke * 0.45f))
                if (r > 6.dp.toPx()) drawCircle(ink.copy(alpha = 0.5f), r * 0.62f, c, style = Stroke(thin * 0.8f))
            } else {
                drawCircle(plate, r, c)
                drawCircle(muted, r, c, style = Stroke(thin))
            }
        }
        is PropShape.Box -> {
            val tl = f.map(Vec2(sh.rect.left, sh.rect.top)).o()
            val br = f.map(Vec2(sh.rect.right, sh.rect.bottom)).o()
            val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            val sz = Size(br.x - tl.x, br.y - tl.y)
            if (sh.style == PropStyle.PLATE) {
                drawRoundRect(plate, tl, sz, corner)
                drawRoundRect(muted.copy(alpha = 0.45f), tl, sz, corner)
                drawRoundRect(ink, tl, sz, corner, style = Stroke(stroke * 0.45f))
            } else {
                drawRoundRect(muted, tl, sz, corner, style = Stroke(thin))
            }
        }
    }
}

private fun DrawScope.drawFigure(f: FittedFigure, a: GlyphArchetype, ink: Color, work: Color, stroke: Float, plate: Color) {
    val fig = f.figure
    val head = f[GlyphPoint.HEAD].o()
    val r = f.headRadius.toFloat()
    // Feet first (under the shins), then the far side, so the near side draws over it.
    for (ft in f.feet.sortedBy { if (fig.isNear(it.side)) 1 else 0 }) {
        val color = if (fig.isNear(ft.side)) ink else ink.copy(alpha = 0.45f)
        drawLine(color, ft.ankle.o(), ft.toe.o(), strokeWidth = stroke, cap = StrokeCap.Round)
    }
    val ordered = fig.segments.sortedBy { if (fig.isNear(it.side)) 1 else 0 }
    for (s in ordered) {
        val (p, q) = f.endpoints(s)
        val a0 = p.o()
        var b0 = q.o()
        if (s == Segment.NECK) {
            // Stop the neck at the head circle.
            val dx = b0.x - a0.x
            val dy = b0.y - a0.y
            val len = hypot(dx, dy)
            if (len > r) b0 = Offset(b0.x - dx / len * r, b0.y - dy / len * r) else continue
        }
        val base = if (s in a.working) work else ink
        val color = if (fig.isNear(s.side)) base else base.copy(alpha = 0.45f)
        drawLine(color, a0, b0, strokeWidth = stroke, cap = StrokeCap.Round)
    }
    // The head is filled with the plate colour, so a bar or plate behind it never shows through.
    drawCircle(plate, r, head)
    drawCircle(ink, r, head, style = Stroke(stroke))
}

/**
 * The key-angle annotation (B6) in ink: a 1.5dp arc and vertex ring, and a muted mono label on a
 * sunk plate. The label stays within 40dp of its vertex; if the tile edge pushes it further than
 * 24dp from where it wants to be, a 1dp leader line joins it to the vertex.
 */
private fun DrawScope.drawAngle(
    f: FittedFigure, key: KeyAngle, ink: Color, muted: Color, stem: String,
    measurer: TextMeasurer, style: TextStyle, labelPlate: Color, pin: Color, dx: Float,
    props: List<PropShape>, stroke: Float,
) {
    val m = f.angle(key)
    if (m.degrees.isNaN()) return
    val v = m.vertex.o()
    val a = m.a.o()
    val cc = m.c.o()
    val r = 18.dp.toPx()
    val ta = Math.toDegrees(atan2((a.y - v.y).toDouble(), (a.x - v.x).toDouble())).toFloat()
    val tc = Math.toDegrees(atan2((cc.y - v.y).toDouble(), (cc.x - v.x).toDouble())).toFloat()
    var sweep = tc - ta
    while (sweep > 180f) sweep -= 360f
    while (sweep <= -180f) sweep += 360f
    drawArc(ink, ta, sweep, false, Offset(v.x - r, v.y - r), Size(2 * r, 2 * r), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
    drawCircle(pin, 3.5.dp.toPx(), v)
    drawCircle(ink, 3.5.dp.toPx(), v, style = Stroke(1.5.dp.toPx()))
    // The label goes at the first spot, in order, whose plate (inflated 4dp) misses every limb, the
    // head and any prop (M1 major B): outside the angle on the bisector, the bisector turned ±45°,
    // below the vertex, then beside the ground line. A spot far from the bisector gets a leader.
    val ua = unit(a - v)
    val uc = unit(cc - v)
    var b = unit(ua + uc)
    if (b == Offset.Zero) b = Offset(-ua.y, ua.x)
    val text = "$stem ${m.degrees.roundToInt()}°"
    val layout = measurer.measure(text, style)
    val w = layout.size.width.toFloat()
    val h = layout.size.height.toFloat()
    val m4 = 4.dp.toPx()
    // Distance from the vertex that leaves the plate 6dp clear of the arc along direction u.
    fun gapFor(u: Offset) = r + 6.dp.toPx() + kotlin.math.abs(u.x) * (w / 2 + m4) + kotlin.math.abs(u.y) * (h / 2 + 2.dp.toPx())
    val out = Offset(-b.x, -b.y)
    fun turned(o: Offset, deg: Float): Offset {
        val t = Math.toRadians(deg.toDouble())
        val cs = cos(t).toFloat(); val sn = sin(t).toFloat()
        return Offset(o.x * cs - o.y * sn, o.x * sn + o.y * cs)
    }
    val ground = f.groundY.toFloat()
    val gap = gapFor(out)
    val candidates = listOf(
        v + out * gap,
        turned(out, 45f).let { v + it * gapFor(it) },
        turned(out, -45f).let { v + it * gapFor(it) },
        Offset(v.x, v.y + gapFor(Offset(0f, 1f))),
        Offset(v.x + r + w / 2 + 8.dp.toPx(), ground - h / 2 - m4),
        Offset(v.x - r - w / 2 - 8.dp.toPx(), ground - h / 2 - m4),
    )
    // What the label must not cover, in canvas pixels.
    val segs = f.figure.segments.map { sg -> f.endpoints(sg).let { (p, q) -> p.o() to q.o() } } +
        props.flatMap { sh ->
            when (sh) {
                is PropShape.Line -> listOf(f.map(sh.a).o() to f.map(sh.b).o())
                else -> {
                    val bx = sh.box
                    val tl = f.map(Vec2(bx.left, bx.top)).o(); val br = f.map(Vec2(bx.right, bx.bottom)).o()
                    listOf(tl to Offset(br.x, tl.y), Offset(br.x, tl.y) to br, br to Offset(tl.x, br.y), Offset(tl.x, br.y) to tl, tl to br)
                }
            }
        }
    val head = f[app.klabs.kinetry.core.glyph.GlyphPoint.HEAD].o()
    val headR = (f.headRadius).toFloat() + stroke / 2
    fun place(c0: Offset): Rect {
        val l = (c0.x - w / 2).coerceIn(m4 - dx, size.width - dx - w - m4)
        val t = (c0.y - h / 2).coerceIn(m4, size.height - h - m4)
        return Rect(l, t, l + w, t + h)
    }
    fun clear(rect: Rect): Boolean {
        val inflate = m4 + stroke / 2
        val big = Rect(rect.left - m4 - inflate, rect.top - 2.dp.toPx() - inflate, rect.right + m4 + inflate, rect.bottom + 2.dp.toPx() + inflate)
        if (segs.any { (p, q) -> segmentHitsRect(p, q, big) }) return false
        val nx = head.x.coerceIn(big.left, big.right); val ny = head.y.coerceIn(big.top, big.bottom)
        return (Offset(nx, ny) - head).getDistance() > headR
    }
    val want = v + out * gap
    val spot = candidates.map(::place).firstOrNull(::clear) ?: place(want)
    val lx = spot.left
    val ly = spot.top
    // A leader whenever the plate isn't on the bisector, or sits well away from the arc.
    val pushed = (spot.center - want).getDistance() > 24.dp.toPx() || (spot.center - v).getDistance() > r + 30.dp.toPx() + maxOf(w, h) / 2
    if (pushed) {
        // Leader from the arc to the nearest edge of the label plate.
        val px = (v.x).coerceIn(lx - m4, lx + w + m4)
        val py = (v.y).coerceIn(ly - 2.dp.toPx(), ly + h + 2.dp.toPx())
        val u = unit(Offset(px, py) - v)
        drawLine(muted, Offset(v.x + u.x * r, v.y + u.y * r), Offset(px, py), strokeWidth = 1.dp.toPx())
    }
    drawRoundRect(labelPlate, Offset(lx - m4, ly - 2.dp.toPx()), Size(w + 2 * m4, h + 4.dp.toPx()), CornerRadius(m4, m4))
    drawText(layout, topLeft = Offset(lx, ly))
}

/** True when the segment [p]–[q] touches [r] (Liang–Barsky clip). */
private fun segmentHitsRect(p: Offset, q: Offset, r: Rect): Boolean {
    var t0 = 0f
    var t1 = 1f
    val dx = q.x - p.x
    val dy = q.y - p.y
    fun clip(den: Float, num: Float): Boolean {
        if (den == 0f) return num <= 0f
        val t = num / den
        if (den < 0f) { if (t > t1) return false; if (t > t0) t0 = t } else { if (t < t0) return false; if (t < t1) t1 = t }
        return true
    }
    return clip(-dx, p.x - r.left) && clip(dx, r.right - p.x) && clip(-dy, p.y - r.top) && clip(dy, r.bottom - p.y) && t0 <= t1
}

private fun unit(o: Offset): Offset {
    val l = o.getDistance()
    return if (l < 1e-3f) Offset.Zero else Offset(o.x / l, o.y / l)
}
