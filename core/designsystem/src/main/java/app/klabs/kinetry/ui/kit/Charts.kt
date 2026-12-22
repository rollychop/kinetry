package app.klabs.kinetry.ui.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.forScript
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/*
 * Charts drawn in Canvas (B8 History/progress): hairline axes, mono ticks, at most three light guides,
 * the last point marked with an accent dot and its value. Data animates in with dataSpring (never
 * overshoots); reduced motion draws it at once. Each chart is one TalkBack node with a sentence.
 */

/**
 * Round guide values from the baseline to a "nice" top just above [hi]: at most three intervals, so at
 * most three guides over the axis (B8). Data around 5,500 tops out at 6,000, not 10,000.
 */
fun guides(lo: Float, hi: Float, zeroBased: Boolean): List<Float> {
    val min = if (zeroBased) 0f else lo
    val top = if (hi > min) hi else min + max(kotlin.math.abs(min) * 0.1f, 1f)
    val raw = (top - min) / 3f
    val mag = 10.0.pow(floor(log10(raw.toDouble()))).toFloat()
    for (m in listOf(1f, 2f, 2.5f, 5f, 10f, 20f)) {
        val step = m * mag
        val start = floor(min / step) * step
        val n = ceil((top - start) / step - 1e-4f).toInt().coerceAtLeast(1)
        if (n <= 3) return (0..n).map { start + it * step }
    }
    return listOf(min, top)
}

/** Indic text in a chart label is set in the text face: mono spaces leave wide gaps in Devanagari. */
private val indic = Regex("[\\u0900-\\u0DFF]")

private fun TextStyle.forText(t: String, textFace: TextStyle = this): TextStyle =
    if (indic.containsMatchIn(t)) copy(fontFamily = textFace.fontFamily).forScript(t) else this

/** The plot area left after the y labels, and the y mapping. */
private class Frame(val left: Float, val top: Float, val right: Float, val bottom: Float, val lo: Float, val hi: Float) {
    fun y(v: Float): Float = bottom - (v - lo) / (hi - lo).coerceAtLeast(1e-6f) * (bottom - top)
    val width get() = right - left
}

private fun DrawScope.frame(
    gs: List<Float>, label: (Float) -> String, measurer: TextMeasurer, style: TextStyle,
    hairline: Color, outline: Color, xFirst: String?, xLast: String?, xRow: Boolean = false,
    /** Room above the plot, for a label that must sit above the tallest bar. */
    headroom: Float = 14.dp.toPx(),
): Frame {
    val labels = gs.map { label(it).let { t -> measurer.measure(t, style.forText(t)) } }
    val labelW = (labels.maxOfOrNull { it.size.width } ?: 0) + 8.dp.toPx()
    val xh = if (xFirst != null || xRow) measurer.measure("0", style).size.height + 6.dp.toPx() else 0f
    val top = headroom
    val bottom = size.height - xh
    val f = Frame(labelW, top, size.width - 12.dp.toPx(), bottom, gs.first(), gs.last())
    gs.forEachIndexed { i, g ->
        val y = f.y(g)
        if (i > 0) drawLine(hairline, Offset(f.left, y), Offset(f.right, y), strokeWidth = 1.dp.toPx())
        val l = labels[i]
        drawText(l, topLeft = Offset(f.left - l.size.width - 6.dp.toPx(), y - l.size.height / 2f))
    }
    drawLine(outline, Offset(f.left, f.bottom), Offset(f.right, f.bottom), strokeWidth = 1.dp.toPx())
    drawLine(hairline, Offset(f.left, f.top), Offset(f.left, f.bottom), strokeWidth = 1.dp.toPx())
    if (xFirst != null) {
        val a = measurer.measure(xFirst, style.forText(xFirst))
        drawText(a, topLeft = Offset(f.left, f.bottom + 4.dp.toPx()))
    }
    if (xLast != null) {
        val b = measurer.measure(xLast, style.forText(xLast))
        drawText(b, topLeft = Offset(f.right - b.size.width, f.bottom + 4.dp.toPx()))
    }
    return f
}

/**
 * The emphasised last point: accent dot with its value above in mono, kept inside the chart. A
 * [caption] (SO FAR on a week still running) sits on a line above the value.
 */
private fun DrawScope.lastPoint(
    p: Offset, text: String, accent: Color, measurer: TextMeasurer, style: TextStyle, surface: Color, caption: String? = null,
    textFace: TextStyle = style,
) {
    drawCircle(surface, 6.dp.toPx(), p)
    drawCircle(accent, 4.5.dp.toPx(), p)
    val l = measurer.measure(text, style)
    val x = (p.x - l.size.width / 2f).coerceIn(0f, size.width - l.size.width)
    val y = (p.y - l.size.height - 8.dp.toPx()).coerceAtLeast(0f)
    drawText(l, topLeft = Offset(x, y))
    if (caption != null) {
        // The caption stacks above the value, so the pair stays about one bar wide.
        val cl = measurer.measure(caption, style.forText(caption, textFace))
        val cx = (p.x - cl.size.width / 2f).coerceIn(0f, size.width - cl.size.width)
        drawText(cl, topLeft = Offset(cx, (y - cl.size.height).coerceAtLeast(0f)))
    }
}

/** The last bar's value label (and its SO FAR caption): measured once for the headroom, then drawn. */
private class BarLabel(val value: TextLayoutResult, val caption: TextLayoutResult?) {
    val width: Float get() = max(value.size.width, caption?.size?.width ?: 0).toFloat()
    val height: Float get() = (value.size.height + (caption?.size?.height ?: 0)).toFloat()
}

private fun DrawScope.measureBarLabel(text: String, caption: String?, measurer: TextMeasurer, style: TextStyle, textFace: TextStyle) =
    BarLabel(measurer.measure(text, style), caption?.let { measurer.measure(it, style.forText(it, textFace)) })

/** Headroom above the plot so [label] always fits above the tallest bar (gap, plate and dot included). */
private fun DrawScope.headroomFor(label: BarLabel): Float = label.height + BAR_LABEL_GAP.toPx() + 2 * PLATE_INSET.toPx() + 2.dp.toPx()

private val BAR_LABEL_GAP = 8.dp
private val PLATE_INSET = 2.dp

/**
 * The current bar's dot and its value (with the SO FAR caption above it) on a surface plate (M2 major 2):
 * end-aligned to the bar's end edge, never reaching past the chart, and lifted above every bar the
 * plate spans, so ink digits never sit on a neighbour's fill or pattern.
 */
private fun DrawScope.barLabel(bar: Rect, bars: List<Rect>, label: BarLabel, accent: Color, plate: Color, rtl: Boolean) {
    val dot = Offset(bar.center.x, bar.top)
    drawCircle(plate, 6.dp.toPx(), dot)
    drawCircle(accent, 4.5.dp.toPx(), dot)
    val inset = PLATE_INSET.toPx()
    val w = label.width
    val h = label.height
    val left = (if (rtl) bar.left else bar.right - w).coerceIn(inset, (size.width - w - inset).coerceAtLeast(inset))
    val spanL = left - inset
    val spanR = left + w + inset
    val clear = bars.filter { it.right >= spanL && it.left <= spanR }.minOfOrNull { it.top } ?: bar.top
    val top = (minOf(clear, bar.top) - BAR_LABEL_GAP.toPx() - h - inset).coerceAtLeast(inset)
    drawRoundRect(plate, Offset(left - inset, top - inset), Size(w + 2 * inset, h + 2 * inset), CornerRadius(2 * inset, 2 * inset))
    fun xOf(t: TextLayoutResult) = if (rtl) left else left + w - t.size.width
    label.caption?.let { drawText(it, topLeft = Offset(xOf(it), top)) }
    drawText(label.value, topLeft = Offset(xOf(label.value), top + (label.caption?.size?.height ?: 0)))
}

/** Labels under points: the last always, the others from the end back where they don't touch the next one drawn. */
private fun DrawScope.pointLabels(f: Frame, xs: List<Float>, labels: List<String?>, measurer: TextMeasurer, style: TextStyle) {
    val gap = 6.dp.toPx()
    var edge = Float.POSITIVE_INFINITY // left edge of the label drawn last (we walk from the end)
    var edgeR = Float.NEGATIVE_INFINITY // its right edge (for RTL, where x falls as i rises)
    for (i in labels.indices.reversed()) {
        val t = labels[i] ?: continue
        val m = measurer.measure(t, style.forText(t))
        // Never left of the plot: the first date would run under the lowest y label ("40%" / "9 NOV").
        val x = (xs[i] - m.size.width / 2f).coerceIn(f.left, (size.width - m.size.width).coerceAtLeast(f.left))
        val r = x + m.size.width
        val clear = i == labels.lastIndex || r + gap <= edge || x >= edgeR + gap
        if (!clear) continue
        drawText(m, topLeft = Offset(x, f.bottom + 4.dp.toPx()))
        edge = minOf(edge, x)
        edgeR = maxOf(edgeR, r)
    }
}

/**
 * One label under each bar slot, left out where it would touch its neighbour; the last slot's label
 * always shows. [centers] are in drawing order (already mirrored for RTL).
 */
private fun DrawScope.slotLabels(f: Frame, centers: List<Float>, labels: List<String>, measurer: TextMeasurer, style: TextStyle, textFace: TextStyle = style) {
    if (labels.isEmpty()) return
    val ms = labels.map { measurer.measure(it, style.forText(it, textFace)) }
    val gap = 6.dp.toPx()
    val widest = ms.maxOf { it.size.width } + gap
    val slot = if (centers.size > 1) kotlin.math.abs(centers[1] - centers[0]) else widest
    val stride = ceil(widest / slot.coerceAtLeast(1f)).toInt().coerceAtLeast(1)
    val last = labels.lastIndex
    labels.indices.forEach { i ->
        val show = (last - i) % stride == 0
        if (!show) return@forEach
        val m = ms[i]
        val x = (centers[i] - m.size.width / 2f).coerceIn(0f, size.width - m.size.width)
        drawText(m, topLeft = Offset(x, f.bottom + 4.dp.toPx()))
    }
}

/** A week (or month) still running: the pattern at half strength inside a dashed ink outline. */
private fun DrawScope.partialRect(d: Discipline, container: Color, line: Color, ink: Color, topLeft: Offset, size: Size) {
    drawPatternRect(d, container.copy(alpha = container.alpha * 0.5f), line.copy(alpha = 0.5f), topLeft, size)
    drawRect(
        ink, topLeft, size,
        style = Stroke(1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
    )
}

@Composable
private fun rememberReveal(key: Any): Float {
    val reduce = Kt.reduceMotion
    val a = remember(key) { Animatable(if (reduce) 1f else 0f) }
    val spec = Kt.dataSpec<Float>()
    LaunchedEffect(key, reduce) { if (reduce) a.snapTo(1f) else a.animateTo(1f, spec) }
    return a.value
}

/** A line of values (e.g. best e1RM per day), oldest first. One point draws as a dot. */
@Composable
fun LineChart(
    values: List<Float>,
    description: String,
    valueLabel: (Float) -> String,
    modifier: Modifier = Modifier,
    color: Color = Kt.colors.strength.line,
    xFirst: String? = null,
    xLast: String? = null,
    height: Dp = 168.dp,
    /**
     * A label per point (null for none), instead of [xFirst] / [xLast]: each is drawn where it doesn't
     * touch the one before it, and the last always shows (a week mark under each week's first point).
     */
    xLabels: List<String?>? = null,
) {
    val c = Kt.colors
    val measurer = rememberTextMeasurer()
    val style = Kt.type.annotation.copy(color = c.inkMuted)
    val strong = Kt.type.annotation.copy(color = c.ink)
    val reveal = rememberReveal(values)
    Canvas(modifier.fillMaxWidth().height(height).chartSemantics(description)) {
        if (values.isEmpty()) return@Canvas
        val lo = values.min() * 0.97f
        val hi = values.max() * 1.02f
        val gs = guides(lo, hi, zeroBased = false)
        val f = if (xLabels != null) frame(gs, valueLabel, measurer, style, c.hairline, c.outline, null, null, xRow = true)
        else frame(gs, valueLabel, measurer, style, c.hairline, c.outline, xFirst, xLast)
        val rtl = layoutDirection == LayoutDirection.Rtl
        fun x(i: Int): Float {
            val t = if (values.size == 1) 1f else i / (values.size - 1f)
            val pos = f.left + 8.dp.toPx() + t * (f.width - 16.dp.toPx())
            return if (rtl) size.width - pos else pos
        }
        val pts = values.mapIndexed { i, v -> Offset(x(i), f.y(f.lo + (v - f.lo) * reveal)) }
        if (pts.size > 1) {
            val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        pts.dropLast(1).forEach { drawCircle(color, 2.5.dp.toPx(), it) }
        if (xLabels != null) pointLabels(f, pts.map { it.x }, xLabels, measurer, style)
        lastPoint(pts.last(), valueLabel(values.last()), c.accent, measurer, strong, c.surface)
    }
}

/** Bars from zero (e.g. weekly volume), oldest first; empty weeks keep their slot. */
@Composable
fun BarChart(
    values: List<Float>,
    description: String,
    valueLabel: (Float) -> String,
    modifier: Modifier = Modifier,
    discipline: Discipline = Discipline.STRENGTH,
    xFirst: String? = null,
    xLast: String? = null,
    height: Dp = 168.dp,
    /** A label per bar (every one that fits is drawn), instead of [xFirst] / [xLast]. */
    xLabels: List<String>? = null,
    /** The last bar is a period still running ("so far"): drawn half-strength and dashed, captioned. */
    partialLast: String? = null,
) {
    val c = Kt.colors
    val dc = c.of(discipline)
    val face = Kt.type.label
    val measurer = rememberTextMeasurer()
    val style = Kt.type.annotation.copy(color = c.inkMuted)
    val strong = Kt.type.annotation.copy(color = c.ink)
    val reveal = rememberReveal(values)
    Canvas(modifier.fillMaxWidth().height(height).chartSemantics(description)) {
        if (values.isEmpty()) return@Canvas
        val gs = guides(0f, max(values.max(), 1f), zeroBased = true)
        val label = measureBarLabel(valueLabel(values.last()), partialLast, measurer, strong, face)
        val room = headroomFor(label)
        val f = if (xLabels != null) frame(gs, valueLabel, measurer, style, c.hairline, c.outline, null, null, xRow = true, headroom = room)
        else frame(gs, valueLabel, measurer, style, c.hairline, c.outline, xFirst, xLast, headroom = room)
        val rtl = layoutDirection == LayoutDirection.Rtl
        val slot = f.width / values.size
        val w = (slot * 0.62f).coerceAtMost(28.dp.toPx())
        val centers = values.indices.map { i -> (f.left + slot * (i + 0.5f)).let { if (rtl) size.width - it else it } }
        val bars = values.mapIndexed { i, v -> Rect(centers[i] - w / 2, f.y(v * reveal), centers[i] + w / 2, f.bottom) }
        values.forEachIndexed { i, v ->
            val b = bars[i]
            if (v > 0f) {
                if (i == values.lastIndex && partialLast != null) {
                    partialRect(discipline, dc.container, dc.line, c.ink, b.topLeft, b.size)
                } else {
                    drawPatternRect(discipline, dc.container, dc.line, b.topLeft, b.size)
                }
            }
        }
        if (xLabels != null) slotLabels(f, centers, xLabels, measurer, style, face)
        if (values.last() > 0f) barLabel(bars.last(), bars, label, c.accent, c.surface, rtl)
    }
}

/** Stacked bars per week, one segment per discipline in its colour and pattern. */
@Composable
fun StackedBarChart(
    stacks: List<List<Pair<Discipline, Float>>>,
    description: String,
    valueLabel: (Float) -> String,
    modifier: Modifier = Modifier,
    xFirst: String? = null,
    xLast: String? = null,
    height: Dp = 168.dp,
    xLabels: List<String>? = null,
    partialLast: String? = null,
) {
    val c = Kt.colors
    val face = Kt.type.label
    val measurer = rememberTextMeasurer()
    val style = Kt.type.annotation.copy(color = c.inkMuted)
    val strong = Kt.type.annotation.copy(color = c.ink)
    val reveal = rememberReveal(stacks)
    Canvas(modifier.fillMaxWidth().height(height).chartSemantics(description)) {
        if (stacks.isEmpty()) return@Canvas
        val totals = stacks.map { s -> s.sumOf { it.second.toDouble() }.toFloat() }
        val gs = guides(0f, max(totals.max(), 1f), zeroBased = true)
        val label = measureBarLabel(valueLabel(totals.last()), partialLast, measurer, strong, face)
        val room = headroomFor(label)
        val f = if (xLabels != null) frame(gs, valueLabel, measurer, style, c.hairline, c.outline, null, null, xRow = true, headroom = room)
        else frame(gs, valueLabel, measurer, style, c.hairline, c.outline, xFirst, xLast, headroom = room)
        val rtl = layoutDirection == LayoutDirection.Rtl
        val slot = f.width / stacks.size
        val w = (slot * 0.62f).coerceAtMost(28.dp.toPx())
        val gap = 1.5.dp.toPx()
        val centers = stacks.indices.map { i -> (f.left + slot * (i + 0.5f)).let { if (rtl) size.width - it else it } }
        val bars = ArrayList<Rect>(stacks.size)
        stacks.forEachIndexed { i, segs ->
            val cx = centers[i]
            val partial = i == stacks.lastIndex && partialLast != null
            var base = f.bottom
            segs.forEach { (d, v) ->
                if (v <= 0f) return@forEach
                val h = (f.bottom - f.y(v * reveal))
                val dc = c.of(d)
                val tl = Offset(cx - w / 2, base - h)
                val sz = Size(w, (h - gap).coerceAtLeast(1f))
                if (partial) partialRect(d, dc.container, dc.line, c.ink, tl, sz) else drawPatternRect(d, dc.container, dc.line, tl, sz)
                base -= h
            }
            bars += Rect(cx - w / 2, base, cx + w / 2, f.bottom)
        }
        if (xLabels != null) slotLabels(f, centers, xLabels, measurer, style, face)
        if (totals.last() > 0f) barLabel(bars.last(), bars, label, c.accent, c.surface, rtl)
    }
}

/** A small line with no axes, for a move's last sessions. The last point gets the accent. */
@Composable
fun Sparkline(
    values: List<Float>,
    description: String,
    modifier: Modifier = Modifier,
    color: Color = Kt.colors.ink,
    /** The last point's colour: ink where the screen's one accent is elsewhere (exercise detail). */
    dot: Color = Kt.colors.accent,
) {
    val c = Kt.colors
    val reveal = rememberReveal(values)
    Canvas(modifier.chartSemantics(description)) {
        if (values.isEmpty()) return@Canvas
        val lo = values.min()
        val hi = values.max()
        val pad = 6.dp.toPx()
        val rtl = layoutDirection == LayoutDirection.Rtl
        fun x(i: Int): Float {
            val t = if (values.size == 1) 1f else i / (values.size - 1f)
            val pos = pad + t * (size.width - 2 * pad)
            return if (rtl) size.width - pos else pos
        }
        fun y(v: Float) = if (hi - lo < 1e-6f) size.height / 2 else size.height - pad - (v - lo) / (hi - lo) * (size.height - 2 * pad)
        val mid = size.height / 2
        val pts = values.mapIndexed { i, v -> Offset(x(i), mid + (y(v) - mid) * reveal) }
        drawLine(c.hairline, Offset(0f, size.height - 1.dp.toPx()), Offset(size.width, size.height - 1.dp.toPx()), strokeWidth = 1.dp.toPx())
        if (pts.size > 1) {
            val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
            drawPath(path, color, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        pts.dropLast(1).forEach { drawCircle(color, 2.dp.toPx(), it) }
        drawCircle(dot, 3.5.dp.toPx(), pts.last())
    }
}

private fun Modifier.chartSemantics(description: String): Modifier =
    clearAndSetSemantics { contentDescription = description; role = Role.Image }

/** Fills a rectangle with a discipline's container and its pattern in the line colour (B2). */
fun DrawScope.drawPatternRect(d: Discipline, container: Color, line: Color, topLeft: Offset, size: Size) {
    drawRect(container, topLeft, size)
    clipRect(topLeft.x, topLeft.y, topLeft.x + size.width, topLeft.y + size.height) {
        when (d) {
            Discipline.STRENGTH -> drawRect(line.copy(alpha = 0.78f), topLeft, size)
            Discipline.YOGA -> {
                val step = 6.dp.toPx()
                var y = topLeft.y + step / 2
                var row = 0
                while (y < topLeft.y + size.height + step) {
                    var x = topLeft.x + if (row % 2 == 0) step / 2 else step
                    while (x < topLeft.x + size.width + step) {
                        drawCircle(line, 1.2.dp.toPx(), Offset(x, y))
                        x += step
                    }
                    y += step * 0.866f
                    row++
                }
            }
            Discipline.MOBILITY -> {
                val step = 5.dp.toPx()
                var x = topLeft.x - size.height
                while (x < topLeft.x + size.width) {
                    drawLine(line, Offset(x, topLeft.y + size.height), Offset(x + size.height, topLeft.y), strokeWidth = 1.2.dp.toPx())
                    x += step
                }
            }
            Discipline.CARDIO -> {
                val step = 4.5.dp.toPx()
                var y = topLeft.y + step / 2
                while (y < topLeft.y + size.height) {
                    drawLine(line, Offset(topLeft.x, y), Offset(topLeft.x + size.width, y), strokeWidth = 1.4.dp.toPx())
                    y += step
                }
            }
        }
    }
    drawRect(line, topLeft, size, style = Stroke(1.dp.toPx()))
}
