package app.klabs.kinetry.ui.kit

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.designsystem.R
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.forScript
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The tick-mark ruler that replaces sliders (B4): minor ticks 1×8dp hairline, major 1.5×16dp
 * ink-muted with a mono label, the chosen value a 3×28dp accent tick, and a numeralM readout above
 * between − and + buttons. Drag or tap the ruler; TalkBack can set it as a range.
 */
@Composable
fun TickRuler(
    value: Int,
    range: IntRange,
    step: Int,
    isMajor: (Int) -> Boolean,
    onValueChange: (Int) -> Unit,
    readout: String,
    description: String,
    tickLabel: (Int) -> String,
    modifier: Modifier = Modifier,
    /** Unit after the step on the − and + buttons (`−15 s`). */
    stepUnit: String = "",
    /** Words for the − and + buttons in place of the step ("Slower", "Faster"). */
    stepLabels: Pair<String, String>? = null,
    /** Ticks that keep their label at any text size (a reference value, the ends); others make way. */
    alwaysLabel: (Int) -> Boolean = { false },
    /** What TalkBack says for the value ("0.9 times"), when the readout's symbols would read badly. */
    spokenValue: String = readout,
) {
    val c = Kt.colors
    val count = (range.last - range.first) / step + 1
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    fun snap(v: Float): Int = (range.first + (((v - range.first) / step).roundToInt() * step)).coerceIn(range.first, range.last)
    val measurer = rememberTextMeasurer()
    val labelStyle = Kt.type.annotation.copy(color = c.inkMuted)
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            val less = stringResource(R.string.common_decrease)
            val more = stringResource(R.string.common_increase)
            KtButton(stepLabels?.first ?: "−$step$stepUnit", { change((current - step).coerceAtLeast(range.first)) }, style = KtButtonStyle.Outlined,
                modifier = Modifier.semantics { contentDescription = less })
            Text(readout, style = Kt.type.numeralM, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).clearAndSetSemantics { })
            KtButton(stepLabels?.second ?: "+$step$stepUnit", { change((current + step).coerceAtMost(range.last)) }, style = KtButtonStyle.Outlined,
                modifier = Modifier.semantics { contentDescription = more })
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 24.dp)
                .semantics {
                    contentDescription = description
                    stateDescription = spokenValue
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat(), count - 2)
                    setProgress { target -> change(snap(target)); true }
                }
                .pointerInput(range, step) {
                    detectTapGestures { p -> change(snap(range.first + p.x / size.width * (range.last - range.first))) }
                }
                .pointerInput(range, step) {
                    detectHorizontalDragGestures { ch, _ ->
                        change(snap(range.first + ch.position.x / size.width * (range.last - range.first)))
                    }
                },
        ) {
            val rtl = layoutDirection == LayoutDirection.Rtl
            val base = 36.dp.toPx()
            fun xOf(i: Int): Float {
                val x = if (count <= 1) 0f else i * size.width / (count - 1)
                return if (rtl) size.width - x else x
            }
            drawLine(c.hairline, Offset(0f, base), Offset(size.width, base), strokeWidth = 1.dp.toPx())
            // Labels: every k-th major tick, k chosen by measurement so labels keep at least 8dp between them at
            // any text size. The set is counted from the start of the range, so it never shifts with the value,
            // and the selected tick keeps its label (only its tick mark is replaced by the selection).
            val majors = (0 until count).filter { isMajor(range.first + it * step) }
            val gap = if (majors.size >= 2) kotlin.math.abs(xOf(majors[1]) - xOf(majors[0])) else size.width
            val widest = majors.maxOfOrNull { i -> tickLabel(range.first + i * step).let { t -> measurer.measure(t, labelStyle.forScript(t)).size.width } } ?: 0
            // A label wider than twice the side padding is kept 8dp inside it at the ends; count that shift too,
            // so a shifted end label still keeps its gap.
            val endPad = 16.dp.toPx()
            val need = widest + 8.dp.toPx() + maxOf(0f, widest / 2f - endPad)
            val every = generateSequence(1) { it + 1 }.first { k -> k * gap >= need || k >= majors.size.coerceAtLeast(1) }
            val forced = majors.filter { alwaysLabel(range.first + it * step) }
            for (i in 0 until count) {
                val v = range.first + i * step
                val x = xOf(i)
                if (isMajor(v)) {
                    if (v != value) drawLine(c.inkMuted, Offset(x, base), Offset(x, base - 16.dp.toPx()), strokeWidth = 1.5.dp.toPx())
                    val nth = majors.indexOf(i)
                    val keep = i in forced || (nth % every == 0 && forced.none { f -> kotlin.math.abs(xOf(f) - x) < need })
                    if (!keep) continue
                    val layout = tickLabel(v).let { t -> measurer.measure(t, labelStyle.forScript(t)) }
                    // Centred under its tick; the 24dp side padding leaves room, so labels stay evenly spaced. A label
                    // wider than that (big text) is kept 8dp inside the padding instead of reaching or passing its edge.
                    val left = (x - layout.size.width / 2f).coerceIn(-endPad, maxOf(-endPad, size.width + endPad - layout.size.width))
                    drawText(layout, topLeft = Offset(left, base + 6.dp.toPx()))
                } else if (v != value) {
                    drawLine(c.hairline, Offset(x, base), Offset(x, base - 8.dp.toPx()), strokeWidth = 1.dp.toPx())
                }
            }
            val sel = ((value - range.first) / step).coerceIn(0, count - 1)
            val sx = xOf(sel)
            // Ink, not accent: the sheet's accent belongs to its action (M1 minor 9).
            drawLine(c.ink, Offset(sx, base + 2.dp.toPx()), Offset(sx, base - 28.dp.toPx()), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Butt)
        }
    }
}

/**
 * Angle-arc progress (B4, B7): a protractor quadrant swept from a vertex, not a ring. The baseline
 * and tick marks are construction lines; the swept arc and its ray are ink (or [color]). The sweep
 * animates with dataSpring and never overshoots; reduced motion makes it a short fade.
 *
 * @param fraction 0..1 of [sweepDegrees].
 */
@Composable
fun AngleArc(
    fraction: Float,
    modifier: Modifier = Modifier,
    sweepDegrees: Float = 90f,
    color: Color = Kt.colors.ink,
) {
    val c = Kt.colors
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), Kt.dataSpec(), label = "arc")
    Canvas(modifier) {
        val pad = 4.dp.toPx()
        val rtl = layoutDirection == LayoutDirection.Rtl
        val flip = if (rtl) -1f else 1f
        // Quadrant arcs sit in the corner; wider sweeps centre the vertex.
        val vertex = if (sweepDegrees <= 90f) {
            Offset(if (rtl) size.width - pad else pad, size.height - pad)
        } else {
            Offset(size.width / 2, size.height / 2)
        }
        val r = if (sweepDegrees <= 90f) minOf(size.width, size.height) - 2 * pad else minOf(size.width, size.height) / 2 - pad
        val start = if (sweepDegrees <= 90f) 0f else -(sweepDegrees - 180f) / 2
        fun point(deg: Float, radius: Float): Offset {
            val a = Math.toRadians(deg.toDouble())
            // 0° = along the baseline; positive sweeps up (counter-clockwise on screen).
            return Offset(vertex.x + flip * radius * cos(a).toFloat(), vertex.y - radius * sin(a).toFloat())
        }
        val hair = 1.dp.toPx()
        if (sweepDegrees <= 90f) {
            drawLine(c.outline, vertex, point(0f, r + pad), strokeWidth = hair)
            drawLine(c.hairline, vertex, point(90f, r + pad), strokeWidth = hair)
        }
        // Ticks every tenth of the sweep.
        for (i in 0..10) {
            val d = start + sweepDegrees * i / 10f
            val len = if (i % 5 == 0) 7.dp.toPx() else 4.dp.toPx()
            drawLine(if (i % 5 == 0) c.outline else c.hairline, point(d, r - len), point(d, r), strokeWidth = hair)
        }
        val stroke = 3.dp.toPx()
        val tl = Offset(vertex.x - r, vertex.y - r)
        // Track then progress. drawArc angles run clockwise from 3 o'clock.
        val trackStart = if (rtl) 180f + start else -start
        val sign = if (rtl) 1f else -1f
        drawArc(c.hairline, trackStart, sign * sweepDegrees, false, tl, Size(2 * r, 2 * r), style = Stroke(hair))
        if (animated > 0f) {
            drawArc(color, trackStart, sign * sweepDegrees * animated, false, tl, Size(2 * r, 2 * r), style = Stroke(stroke, cap = StrokeCap.Round))
        }
        val end = point(start + sweepDegrees * animated, r)
        drawLine(color, vertex, end, strokeWidth = 1.5.dp.toPx())
        drawCircle(color, 3.dp.toPx(), end)
        drawCircle(color, 2.dp.toPx(), vertex)
    }
}

/** An [AngleArc] with a mono caption under it, e.g. `WEEK 3 OF 8`, read as one item. */
@Composable
fun AngleArcStat(fraction: Float, caption: String, modifier: Modifier = Modifier, color: Color = Kt.colors.ink) {
    val progress = stringResource(R.string.a11y_progress_percent, (fraction * 100).roundToInt())
    Column(
        modifier.semantics(mergeDescendants = true) { stateDescription = progress },
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AngleArc(fraction, Modifier.height(56.dp).fillMaxWidth(), color = color)
        AnnotationText(caption)
    }
}
