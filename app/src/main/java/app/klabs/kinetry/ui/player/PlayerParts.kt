package app.klabs.kinetry.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.kit.drawPatternRect
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** `1:30`, `12:04`, `1:02:10`. */
fun clock(ms: Long): String {
    val total = ((ms + 999) / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(java.util.Locale.ROOT, h, m, s) else "%d:%02d".format(java.util.Locale.ROOT, m, s)
}

/** Elapsed time, rounded down (`0:00` at the start). */
fun elapsedClock(ms: Long): String = clock((ms / 1000) * 1000 - 999)

/**
 * The rest timer's 240° angle arc (B7): it depletes linearly in real time from the start of the sweep,
 * a ray from the vertex marks where it is, and ticks divide it into tenths.
 */
@Composable
fun RestArc(fraction: Float, modifier: Modifier = Modifier, color: Color = Kt.colors.ink) {
    val c = Kt.colors
    Canvas(modifier) {
        val stroke = 4.dp.toPx()
        val r = minOf(size.width / 2, size.height / 1.75f) - stroke
        val center = Offset(size.width / 2, r + stroke)
        val start = 150f
        val sweep = 240f
        val rtl = layoutDirection == LayoutDirection.Rtl
        fun at(deg: Float, radius: Float): Offset {
            val a = Math.toRadians(deg.toDouble())
            return Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
        }
        for (i in 0..10) {
            val d = start + sweep * i / 10f
            val len = if (i % 5 == 0) 9.dp.toPx() else 5.dp.toPx()
            drawLine(if (i % 5 == 0) c.outline else c.hairline, at(d, r - stroke - len), at(d, r - stroke), strokeWidth = 1.dp.toPx())
        }
        val tl = Offset(center.x - r, center.y - r)
        drawArc(c.hairline, start, sweep, false, tl, Size(2 * r, 2 * r), style = Stroke(1.dp.toPx()))
        val f = fraction.coerceIn(0f, 1f)
        // Depletes towards the start: what is left is drawn from the start of the sweep.
        val left = sweep * f
        val from = if (rtl) start + sweep - left else start
        if (f > 0f) drawArc(color, from, left, false, tl, Size(2 * r, 2 * r), style = Stroke(stroke, cap = StrokeCap.Round))
        // The ray marks where the rest stands, from inside the ticks to the arc, clear of the numerals.
        val tipDeg = if (rtl) start + sweep - left else start + left
        drawLine(color, at(tipDeg, r * 0.74f), at(tipDeg, r + stroke), strokeWidth = 1.5.dp.toPx())
        drawCircle(color, 3.5.dp.toPx(), at(tipDeg, r))
    }
}

/**
 * One tick per set across the whole session (B8 top): done sets in the discipline colour, the current
 * set in the accent and taller, sets to come as short outline ticks, a gap between moves.
 */
@Composable
fun SessionTicks(state: PlayerState, disciplineOf: (PlayerEntry) -> Discipline, description: String, modifier: Modifier = Modifier) {
    val c = Kt.colors
    Canvas(modifier.fillMaxWidth().height(22.dp).clearAndSetSemantics { contentDescription = description }) {
        val groups = state.entries.map { e -> e to maxOf(e.sets, state.doneCount(e.key)) }
        val ticks = groups.sumOf { it.second }
        val gaps = (groups.size - 1).coerceAtLeast(0)
        if (ticks == 0) return@Canvas
        val unit = (size.width / (ticks + gaps * 1.5f)).coerceAtMost(14.dp.toPx())
        val rtl = layoutDirection == LayoutDirection.Rtl
        var x = unit / 2
        val bottom = size.height
        drawLine(c.hairline, Offset(0f, bottom - 0.5.dp.toPx()), Offset(size.width, bottom - 0.5.dp.toPx()), strokeWidth = 1.dp.toPx())
        groups.forEachIndexed { gi, (e, n) ->
            val done = state.doneCount(e.key)
            val line = c.of(disciplineOf(e)).line
            for (i in 0 until n) {
                val px = if (rtl) size.width - x else x
                val current = gi == state.cursor && i == done && state.phase !is app.klabs.kinetry.core.log.Phase.Done
                val (col, h, w) = when {
                    current -> Triple(c.accent, size.height, 3.dp.toPx())
                    i < done -> Triple(line, size.height * 0.7f, 2.dp.toPx())
                    e.skipped -> Triple(c.hairline, size.height * 0.35f, 1.dp.toPx())
                    else -> Triple(c.outline, size.height * 0.4f, 1.dp.toPx())
                }
                drawLine(col, Offset(px, bottom), Offset(px, bottom - h), strokeWidth = w)
                x += unit
            }
            x += unit * 1.5f
        }
    }
}

/**
 * The cardio block bar (B8, B9.4). Status never rests on colour or alpha alone:
 * - done work blocks keep the cardio pattern and carry an ink check;
 * - the block in progress has a 2dp ink outline, fills as it runs, and an ink marker points at it;
 * - work to come is an empty outline in the discipline line;
 * - done rests are a hairline fill, the current rest an ink outline that fills, rests to come dashed.
 * Widths are in proportion to their seconds.
 */
@Composable
fun BlockBar(
    entry: PlayerEntry,
    done: Int,
    /** 0..1 through the current work block, or through the current rest when [resting]. */
    progress: Float,
    resting: Boolean,
    discipline: Discipline,
    description: String,
    modifier: Modifier = Modifier,
) {
    val c = Kt.colors
    val dc = c.of(discipline)
    Canvas(modifier.fillMaxWidth().height(52.dp).clearAndSetSemantics { contentDescription = description }) {
        val work = (entry.holdSec ?: 30).toFloat() * entry.sides
        val rest = entry.restSec.toFloat()
        val rounds = entry.sets
        val total = rounds * work + (rounds - 1).coerceAtLeast(0) * rest
        if (total <= 0f) return@Canvas
        val gap = 3.dp.toPx()
        val usable = size.width - gap * (rounds * 2 - 1).coerceAtLeast(0)
        val rtl = layoutDirection == LayoutDirection.Rtl
        val top = 12.dp.toPx()
        val h = size.height - top
        var x = 0f
        fun place(w: Float): Rect {
            val left = if (rtl) size.width - x - w else x
            x += w + gap
            return Rect(left, top, left + w, top + h)
        }
        fun marker(r: Rect) {
            val m = Path().apply {
                moveTo(r.center.x - 6.dp.toPx(), 0f)
                lineTo(r.center.x + 6.dp.toPx(), 0f)
                lineTo(r.center.x, top - 3.dp.toPx())
                close()
            }
            drawPath(m, c.ink)
        }
        fun check(center: Offset, small: Boolean) {
            val u = (if (small) 4 else 6).dp.toPx()
            drawCircle(c.surface, (if (small) 6 else 9).dp.toPx(), center)
            val p = Path().apply {
                moveTo(center.x - u * 0.75f, center.y)
                lineTo(center.x - u * 0.2f, center.y + u * 0.55f)
                lineTo(center.x + u * 0.8f, center.y - u * 0.5f)
            }
            drawPath(p, c.ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
        val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
        for (i in 0 until rounds) {
            val wr = place(usable * work / total)
            val isCurrent = i == done && !resting
            when {
                i < done -> {
                    drawPatternRect(discipline, dc.container, dc.line, wr.topLeft, wr.size)
                    if (wr.width >= 11.dp.toPx()) check(wr.center, small = wr.width < 20.dp.toPx())
                    else drawLine(c.ink, Offset(wr.left, wr.bottom - 1.dp.toPx()), Offset(wr.right, wr.bottom - 1.dp.toPx()), strokeWidth = 2.dp.toPx())
                }
                isCurrent -> {
                    val doneW = wr.width * progress.coerceIn(0f, 1f)
                    val l = if (rtl) wr.right - doneW else wr.left
                    if (doneW > 0f) drawPatternRect(discipline, dc.container, dc.line, Offset(l, wr.top), Size(doneW, wr.height))
                    drawRect(c.ink, wr.topLeft, wr.size, style = Stroke(2.dp.toPx()))
                    marker(wr)
                }
                else -> {
                    val inset = 0.75.dp.toPx()
                    drawRect(dc.line, Offset(wr.left + inset, wr.top + inset), Size(wr.width - 2 * inset, wr.height - 2 * inset), style = Stroke(1.5.dp.toPx()))
                }
            }
            if (i < rounds - 1 && rest > 0f) {
                val rr = place(usable * rest / total)
                val restCurrent = resting && i == done - 1
                val restDone = i < done - 1 || (i == done - 1 && !resting)
                when {
                    restCurrent -> {
                        val fillW = rr.width * progress.coerceIn(0f, 1f)
                        val l = if (rtl) rr.right - fillW else rr.left
                        drawRect(c.hairline, Offset(l, rr.top), Size(fillW, rr.height))
                        drawRect(c.ink, rr.topLeft, rr.size, style = Stroke(2.dp.toPx()))
                        marker(rr)
                    }
                    restDone -> {
                        drawRect(c.hairline, rr.topLeft, rr.size)
                        drawRect(c.outline, rr.topLeft, rr.size, style = Stroke(1.dp.toPx()))
                    }
                    else -> drawRect(c.outline, rr.topLeft, rr.size, style = Stroke(1.dp.toPx(), pathEffect = dash))
                }
            }
        }
    }
}

/** Breath position 0 (empty) to 1 (full) at [ms] into a cycle of [inMs] in, [outMs] out (4 s, 6 s by default). */
fun breathAt(ms: Float, inMs: Float = 4_000f, outMs: Float = 6_000f): Float {
    val cycle = inMs + outMs
    val t = ((ms % cycle) + cycle) % cycle
    return if (t < inMs) (0.5f - 0.5f * cos(PI.toFloat() * t / inMs)) else (0.5f + 0.5f * cos(PI.toFloat() * (t - inMs) / outMs))
}

/**
 * The breathing guide (B7): a hairline wave of the breath scrolls under the pose and a dot rides it,
 * rising for 4 s and falling for 6 s. With reduced motion the wave stands still with the dot at the top.
 */
@Composable
fun BreathGuide(
    modifier: Modifier = Modifier,
    color: Color = Kt.colors.ink,
    /** The hold timer's elapsed ms: the dot then follows the timer (and the breath tones), stopping when it pauses. */
    timerMs: (() -> Long)? = null,
    /** The voice is on: the cycle starts after the opening line, as the breath cues do. */
    spoken: Boolean = false,
    /** Settings → Breath guide → Pace: the dot, the bed and the bell follow the same pace (R12). */
    pace: app.klabs.kinetry.core.cue.BreathPace = app.klabs.kinetry.core.cue.BreathPace.DEFAULT,
) {
    val inMs = pace.inMs.toFloat()
    val outMs = pace.outMs.toFloat()
    val c = Kt.colors
    val still = Kt.reduceMotion || LocalFreezeGlyphs.current
    val t = when {
        still -> inMs
        timerMs != null -> {
            // Redrawn every frame, read from the timer (not from when the guide was first drawn).
            val frame by produceState(0L) { while (true) withFrameMillis { value = it } }
            // The cycle starts once go has rung (the first breath heard is an inhale), as the tones do.
            frame.let { app.klabs.kinetry.core.cue.PlayerCuePlan.breathPhaseMs(timerMs(), spoken, pace).toFloat() }
        }
        else -> {
            val inf = rememberInfiniteTransition(label = "breath")
            val cycle = pace.cycleMs.toInt()
            val v by inf.animateFloat(0f, cycle.toFloat(), infiniteRepeatable(tween(cycle, easing = LinearEasing), RepeatMode.Restart), label = "breath-t")
            v
        }
    }
    Canvas(modifier.fillMaxWidth().height(48.dp)) {
        val pxPerSec = 22.dp.toPx()
        val mid = size.width / 2
        val top = 6.dp.toPx()
        val h = size.height - 2 * top
        fun y(b: Float) = top + (1f - b) * h
        val path = Path()
        var px = 0f
        val step = 2.dp.toPx()
        while (px <= size.width) {
            val ms = t + (px - mid) / pxPerSec * 1000f
            val yy = y(breathAt(ms, inMs, outMs))
            if (px == 0f) path.moveTo(px, yy) else path.lineTo(px, yy)
            px += step
        }
        drawLine(c.hairline, Offset(0f, y(0f)), Offset(size.width, y(0f)), strokeWidth = 1.dp.toPx())
        drawPath(path, c.outline, style = Stroke(1.dp.toPx()))
        drawLine(c.hairline, Offset(mid, 0f), Offset(mid, size.height), strokeWidth = 1.dp.toPx())
        drawCircle(color, 5.dp.toPx(), Offset(mid, y(breathAt(t, inMs, outMs))))
    }
}

/** True while the breath is rising at [ms] into the cycle. */
fun inhaling(ms: Float): Boolean = ((ms % 10_000f) + 10_000f) % 10_000f < 4_000f

/**
 * A value circled by a hand-drawn vermilion ellipse (B7 PR achieved): the ellipse draws itself with
 * PathMeasure over 500 ms; reduced motion shows it complete.
 */
@Composable
fun PrStamp(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
    color: Color = Kt.colors.accent,
    onDrawn: () -> Unit = {},
) {
    val c = Kt.colors
    val reduce = Kt.reduceMotion || !animate || LocalFreezeGlyphs.current
    val progress = remember(text) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(text, reduce) {
        if (!reduce) progress.animateTo(1f, tween(500, easing = KtMotion.emphasizedDecelerate))
        onDrawn()
    }
    Box(
        modifier
            .drawWithContent {
                drawContent()
                val w = size.width + 12.dp.toPx()
                val h = size.height + 12.dp.toPx()
                val cx = size.width / 2 - 3.dp.toPx()
                val cy = size.height / 2
                // A loose ellipse: starts top-left, goes round once and a little past, slightly tilted.
                val path = Path()
                val n = 64
                for (i in 0..n + 8) {
                    val a = -2.4 + i * 2 * PI / n
                    val wobble = 1 + 0.035 * sin(3 * a)
                    val x = cx + (w / 2 * cos(a) * wobble).toFloat()
                    val y = cy + (h / 2 * sin(a) * wobble).toFloat() - (i.toFloat() / n) * 3.dp.toPx()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                val pm = PathMeasure()
                pm.setPath(path, false)
                val seg = Path()
                pm.getSegment(0f, pm.length * progress.value, seg, true)
                drawPath(seg, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
            .padding(start = 6.dp, end = 12.dp, top = 2.dp, bottom = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = style, color = c.ink)
    }
}

/** A short rule under the rep count that flashes in the accent when a set is logged. */
@Composable
fun FlashRule(key: Any, modifier: Modifier = Modifier, width: Dp = 56.dp) {
    val c = Kt.colors
    val reduce = Kt.reduceMotion
    val a = remember { Animatable(0f) }
    LaunchedEffect(key) {
        if (key == 0 || reduce) return@LaunchedEffect
        a.snapTo(1f)
        a.animateTo(0f, tween(300))
    }
    Canvas(modifier.height(3.dp).padding(horizontal = 0.dp)) {
        val w = width.toPx().coerceAtMost(size.width)
        drawLine(c.accent.copy(alpha = a.value), Offset((size.width - w) / 2, size.height / 2), Offset((size.width + w) / 2, size.height / 2), strokeWidth = 3.dp.toPx())
    }
}
