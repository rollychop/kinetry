package app.klabs.kinetry.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.forScript

/*
 * Kit pieces for the Body tab (docs/diet-plan.md §2.8). Construction lines and ink, like the rest of the kit:
 * a time-true trend chart that never draws a solid line across a stretch with no weigh-ins, and a small
 * draughting scale for waist-to-height with a plumb line at one half.
 */

/** One point of [TrendChart]: its day, the weigh-in (dim dot) and the trend (line); [gapBefore] breaks the line. */
data class TrendDot(val day: Long, val raw: Float, val trend: Float, val gapBefore: Boolean = false)

/**
 * The weight trend (§2.8 item 2): x is time (days, not point index, so uneven weigh-ins sit where they happened),
 * raw weigh-ins as dim dots, the trend as an ink line, and the last trend point as the one accent dot with its
 * value. A gap of more than two weeks with no weigh-ins is a dashed hairline, not a solid line: the chart doesn't
 * pretend to know. [carriedIn] is the trend carried into the range from before [fromDay], drawn from the left edge
 * as a dashed hairline (it is not a weigh-in in the range, so it mustn't read as a real drop). The axis is padded to
 * the data, [unit] ("KG") sits over the top label, and the last value's plate never covers its own weigh-in dot.
 * One TalkBack node with [description].
 */
@Composable
fun TrendChart(
    dots: List<TrendDot>,
    fromDay: Long,
    toDay: Long,
    description: String,
    valueLabel: (Float) -> String,
    xFirst: String,
    xLast: String,
    modifier: Modifier = Modifier,
    carriedIn: Float? = null,
    unit: String? = null,
    height: Dp = 184.dp,
) {
    val c = Kt.colors
    val measurer = rememberTextMeasurer()
    val style = Kt.type.annotation.copy(color = c.inkMuted)
    val strong = Kt.type.annotation.copy(color = c.ink)
    Canvas(modifier.fillMaxWidth().height(height).clearAndSetSemantics { contentDescription = description; role = Role.Image }) {
        if (dots.isEmpty()) return@Canvas
        val values = dots.flatMap { listOf(it.raw, it.trend) } + listOfNotNull(carriedIn)
        val span = (values.max() - values.min()).coerceAtLeast(1f)
        // Padded to the data (not out to the next round guide), with the round guides that fall inside.
        val lo = values.min() - span * 0.12f
        val hi = values.max() + span * 0.12f
        val gs = guides(lo, hi, zeroBased = false).filter { it in lo..hi }.ifEmpty { listOf(lo, hi) }
        val labels = gs.map { valueLabel(it).let { t -> measurer.measure(t, style.forScript(t)) } }
        val left = (labels.maxOfOrNull { it.size.width } ?: 0) + 8.dp.toPx()
        val xh = measurer.measure("0", style).size.height + 6.dp.toPx()
        val unitText = unit?.let { measurer.measure(it, style.forScript(it)) }
        val top = 22.dp.toPx() + (unitText?.size?.height ?: 0)
        val bottom = size.height - xh
        val right = size.width - 12.dp.toPx()
        val rtl = layoutDirection == LayoutDirection.Rtl
        fun y(v: Float) = bottom - (v - lo) / (hi - lo).coerceAtLeast(1e-6f) * (bottom - top)
        fun x(day: Long): Float {
            val t = if (toDay <= fromDay) 1f else ((day - fromDay).toFloat() / (toDay - fromDay)).coerceIn(0f, 1f)
            val pos = left + 6.dp.toPx() + t * (right - left - 12.dp.toPx())
            return if (rtl) size.width - pos else pos
        }
        // Guides and their labels (at most three over the axis), baseline and left axis.
        gs.forEachIndexed { i, g ->
            val gy = y(g)
            val lx = if (rtl) size.width - left + 6.dp.toPx() else left - labels[i].size.width - 6.dp.toPx()
            drawLine(c.hairline, Offset(if (rtl) size.width - right else left, gy), Offset(if (rtl) size.width - left else right, gy), strokeWidth = 1.dp.toPx())
            drawText(labels[i], topLeft = Offset(lx, gy - labels[i].size.height / 2f))
        }
        // The unit over the axis labels.
        unitText?.let { u -> drawText(u, topLeft = Offset(if (rtl) size.width - u.size.width.toFloat() else 0f, 0f)) }
        drawLine(c.outline, Offset(if (rtl) size.width - right else left, bottom), Offset(if (rtl) size.width - left else right, bottom), strokeWidth = 1.dp.toPx())
        val first = measurer.measure(xFirst, style.forScript(xFirst))
        val last = measurer.measure(xLast, style.forScript(xLast))
        val firstX = if (rtl) size.width - left - first.size.width else left
        val lastX = if (rtl) size.width - right else right - last.size.width
        drawText(first, topLeft = Offset(firstX, bottom + 4.dp.toPx()))
        if (kotlin.math.abs(lastX - firstX) > first.size.width + 8.dp.toPx()) drawText(last, topLeft = Offset(lastX, bottom + 4.dp.toPx()))

        // Raw weigh-ins: dim dots (day-to-day water changes).
        dots.forEach { d -> drawCircle(c.inkMuted.copy(alpha = 0.45f), 2.5.dp.toPx(), Offset(x(d.day), y(d.raw))) }
        // The trend: solid between weigh-ins, a dashed hairline across a gap.
        val solid = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        var path = Path()
        var started = false
        if (carriedIn != null) {
            // The trend carried in from before the range: a dashed hairline to the first weigh-in in it.
            val f = dots.first()
            drawLine(c.inkMuted, Offset(x(fromDay), y(carriedIn)), Offset(x(f.day), y(f.trend)), strokeWidth = 1.dp.toPx(), pathEffect = dash)
        }
        for ((i, d) in dots.withIndex()) {
            val p = Offset(x(d.day), y(d.trend))
            if (!started) {
                path.moveTo(p.x, p.y)
                started = true
                continue
            }
            if (d.gapBefore) {
                drawPath(path, c.ink, style = solid)
                val prev = dots.getOrNull(i - 1)
                val from = prev?.let { Offset(x(it.day), y(it.trend)) }
                if (from != null) drawLine(c.inkMuted, from, p, strokeWidth = 1.dp.toPx(), pathEffect = dash)
                path = Path().apply { moveTo(p.x, p.y) }
            } else {
                path.lineTo(p.x, p.y)
            }
        }
        drawPath(path, c.ink, style = solid)
        // The last trend point: the one accent mark, with its value above (kept inside the chart).
        val end = dots.last()
        val p = Offset(x(end.day), y(end.trend))
        drawCircle(c.surface, 6.dp.toPx(), p)
        drawCircle(c.accent, 4.5.dp.toPx(), p)
        val l = measurer.measure(valueLabel(end.trend), strong)
        val lx = (p.x - l.size.width / 2f).coerceIn(0f, size.width - l.size.width)
        // Above both the trend point and its own weigh-in dot; below them when there is no room above.
        val upper = minOf(p.y, y(end.raw))
        val lower = maxOf(p.y, y(end.raw))
        val above = upper - l.size.height - 8.dp.toPx()
        val ly = if (above >= 0f) above else (lower + 8.dp.toPx()).coerceAtMost(bottom - l.size.height)
        // A small surface plate behind the value, so a raw dot under it never reads as part of the digits.
        drawRoundRect(
            c.surface, topLeft = Offset(lx - 3.dp.toPx(), ly), size = androidx.compose.ui.geometry.Size(l.size.width + 6.dp.toPx(), l.size.height.toFloat()),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
        )
        drawText(l, topLeft = Offset(lx, ly))
    }
}

/**
 * A small draughting scale for waist-to-height (§2.8 item 1): 0.35–0.70 with ticks every 0.05, the 0.5 mark as a
 * taller plumb line labelled [halfLabel], and the user's value as a 3dp ink tick with a cap. Decorative: the
 * number and its words beside it carry the meaning.
 */
@Composable
fun WhtrScale(value: Float, halfLabel: String, modifier: Modifier = Modifier) {
    val c = Kt.colors
    val measurer = rememberTextMeasurer()
    val style = Kt.type.annotation.copy(color = c.inkMuted)
    Canvas(modifier.fillMaxWidth().height(48.dp).clearAndSetSemantics { }) {
        val lo = 0.35f
        val hi = 0.70f
        val pad = 8.dp.toPx()
        val base = 30.dp.toPx()
        val rtl = layoutDirection == LayoutDirection.Rtl
        fun x(v: Float): Float {
            val t = ((v - lo) / (hi - lo)).coerceIn(0f, 1f)
            val pos = pad + t * (size.width - 2 * pad)
            return if (rtl) size.width - pos else pos
        }
        drawLine(c.hairline, Offset(x(lo), base), Offset(x(hi), base), strokeWidth = 1.dp.toPx())
        for (i in 0..7) {
            val v = lo + i * 0.05f
            if (kotlin.math.abs(v - 0.5f) < 1e-4f) continue
            val len = if (i % 2 == 1) 10.dp.toPx() else 6.dp.toPx()
            drawLine(c.outline, Offset(x(v), base), Offset(x(v), base - len), strokeWidth = 1.dp.toPx())
        }
        // The plumb line at one half: a dashed hairline, so the value's solid tick never reads as part of it.
        val hx = x(0.5f)
        drawLine(
            c.inkMuted, Offset(hx, base + 4.dp.toPx()), Offset(hx, 4.dp.toPx()), strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
        )
        val half = measurer.measure(halfLabel, style.forScript(halfLabel))
        drawText(half, topLeft = Offset(hx - half.size.width / 2f, base + 4.dp.toPx()))
        // The value: a solid ink tick under a filled pointer; past the scale's ends it sits on the end.
        val vx = x(value)
        drawLine(c.ink, Offset(vx, base + 2.dp.toPx()), Offset(vx, base - 18.dp.toPx()), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Butt)
        val tri = Path().apply {
            moveTo(vx - 6.dp.toPx(), base - 26.dp.toPx())
            lineTo(vx + 6.dp.toPx(), base - 26.dp.toPx())
            lineTo(vx, base - 17.dp.toPx())
            close()
        }
        drawPath(tri, c.ink)
    }
}
