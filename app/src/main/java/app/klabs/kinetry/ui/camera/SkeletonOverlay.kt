package app.klabs.kinetry.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.camera.CoachFeed
import app.klabs.kinetry.camera.CoachJoints
import app.klabs.kinetry.camera.CoachPhase
import app.klabs.kinetry.camera.ViewMapper
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.replay.NormRect
import app.klabs.kinetry.ui.theme.Kt
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Camera chrome colours (B2): always dark, whatever the theme. */
object CameraChrome {
    /** Scrim behind chrome text: black at 72%. */
    val scrim = Color(0xB8000000)

    /** Scrim behind the cue card: black at 88%, so bones behind it never cross the words. */
    val card = Color(0xE0000000)
    val white = Color.White

    /** 2dp halo under white strokes: black at 40%. */
    val halo = Color(0x66000000)

    /**
     * The soft halo under the big numerals and the skeleton: black at 60% (B8 amendment), so white still
     * reads in front of a white wall or a window (screenshot 58).
     */
    val numeralHalo = Color(0x99000000)
    val muted = Color.White.copy(alpha = 0.7f)
    val dim = Color.White.copy(alpha = 0.6f)

    /** Graphite (B1/B2) behind the coach's own pages (the error screen). */
    val graphite = Color(0xFF121211)
}

/** Bones drawn for the camera skeleton (BlazePose indices), the face left out. */
val SKELETON_BONES: List<Pair<Int, Int>> = listOf(
    11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16, 11 to 23, 12 to 24, 23 to 24,
    23 to 25, 25 to 27, 27 to 29, 29 to 31, 27 to 31, 24 to 26, 26 to 28, 28 to 30, 30 to 32, 28 to 32,
)

private val JOINTS = intArrayOf(11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28)

/** Landmark visibility above which a bone is drawn solid; between the two it is drawn faint. */
private const val SOLID = 0.5f
private const val FAINT = 0.25f

/** Room the camera chrome takes at each edge (the count, the cue card, a landscape side rail): labels keep out of it. */
data class ChromeInsets(val top: Dp = 0.dp, val bottom: Dp = 0.dp, val end: Dp = 0.dp, val start: Dp = 0.dp)

/**
 * The live skeleton over the preview (B8): white 4dp strokes with a 2dp black halo and 6dp joint dots,
 * the key angle's arc with a `KNEE 87°` pill, and the joint behind the current cue as an accent double
 * ring with a diamond. Tracking lost (or not framed in setup) draws the strokes dashed. Decorative for
 * TalkBack: the count and the cue say the same in words.
 *
 * [frame] is read while drawing, never while composing, so a new camera frame only redraws this layer.
 * [stem] is the key angle's name (`KNEE`); [stems] names the other angles by label (`HIP` → `HIP`), for a
 * cue about another joint ("Chest up" during squats), whose angle the pill then shows instead. The pill
 * keeps clear of [insets]. [clip], when given, keeps the whole skeleton out of those edges (the setup
 * chrome's translucent scrims), so no bone shows through them. [fit] (motion replay) maps that region of
 * the image to fit the view instead of covering it like the camera preview ([ViewMapper]).
 */
@Composable
fun SkeletonOverlay(
    frame: () -> CoachFeed?,
    mirror: Boolean,
    modifier: Modifier = Modifier,
    stem: String? = null,
    insets: ChromeInsets = ChromeInsets(),
    stems: Map<String, String> = emptyMap(),
    clip: ChromeInsets? = null,
    fit: NormRect? = null,
) {
    val measurer = rememberTextMeasurer()
    val accent = Kt.colors.accent
    val labelStyle = Kt.type.annotation.copy(color = CameraChrome.white)
    val draw = remember { OverlayCache() }
    val clipped = if (clip == null) modifier else modifier.drawWithContent {
        val left = clip.start.toPx()
        val top = clip.top.toPx()
        val right = (size.width - clip.end.toPx()).coerceAtLeast(left)
        val bottom = (size.height - clip.bottom.toPx()).coerceAtLeast(top)
        clipRect(left, top, right, bottom) { this@drawWithContent.drawContent() }
    }
    Canvas(clipped.clearAndSetSemantics { }) {
        val feed = frame() ?: return@Canvas
        val f = feed.pose ?: return@Canvas
        if (f.isEmpty) return@Canvas
        val live = feed.phase == CoachPhase.LIVE || feed.phase == CoachPhase.ENDED
        val state = feed.state
        val paused = live && state != null && (!state.tracking || state.framing != FramingStatus.OK)
        val dashed = paused || (!live && feed.framing != FramingStatus.OK)
        val map = draw.mapper(f.width, f.height, size.width, size.height, mirror, fit)
        val pts = draw.points
        for (i in 0 until PoseLandmark.COUNT) pts[i] = map.map(f[i].x, f[i].y)
        val stroke = 4.dp.toPx()
        val haloW = stroke + 4.dp.toPx()
        val dash = if (dashed) draw.dash(10.dp.toPx(), 8.dp.toPx()) else null
        fun vis(i: Int) = f[i].visibility
        // Halo first, then the white strokes, so crossings stay clean.
        for (pass in 0..1) {
            for ((a, b) in SKELETON_BONES) {
                val v = minOf(vis(a), vis(b))
                if (v < FAINT) continue
                val alpha = if (v >= SOLID) 1f else 0.45f
                if (pass == 0) {
                    drawLine(CameraChrome.halo.copy(alpha = 0.6f * alpha), pts[a], pts[b], haloW, StrokeCap.Round, dash)
                } else {
                    drawLine(CameraChrome.white.copy(alpha = alpha), pts[a], pts[b], stroke, StrokeCap.Round, dash)
                }
            }
        }
        // The head: a ring round the nose, and a neck from the shoulders to it.
        val nose = vis(PoseLandmark.NOSE)
        if (nose >= FAINT) {
            val alpha = if (nose >= SOLID) 1f else 0.45f
            val ls = vis(11); val rs = vis(12)
            val shoulder = when {
                ls >= SOLID && rs >= SOLID -> (pts[11] + pts[12]) / 2f
                ls >= rs -> pts[11]
                else -> pts[12]
            }
            val torso = (shoulder - (pts[23] + pts[24]) / 2f).getDistance()
            val r = (torso * 0.16f).coerceIn(9.dp.toPx(), 26.dp.toPx())
            val toHead = pts[0] - shoulder
            val d = toHead.getDistance()
            if (maxOf(ls, rs) >= FAINT && d > r) {
                val end = shoulder + toHead * ((d - r) / d)
                drawLine(CameraChrome.halo.copy(alpha = 0.6f * alpha), shoulder, end, haloW, StrokeCap.Round, dash)
                drawLine(CameraChrome.white.copy(alpha = alpha), shoulder, end, stroke, StrokeCap.Round, dash)
            }
            drawCircle(CameraChrome.halo.copy(alpha = 0.6f * alpha), r, pts[0], style = Stroke(haloW, pathEffect = dash))
            drawCircle(CameraChrome.white.copy(alpha = alpha), r, pts[0], style = Stroke(stroke, pathEffect = dash))
        }
        for (i in JOINTS) {
            if (vis(i) < SOLID) continue
            drawCircle(CameraChrome.halo, 5.dp.toPx(), pts[i])
            drawCircle(CameraChrome.white, 3.dp.toPx(), pts[i])
        }
        val marks = feed.marks ?: return@Canvas
        if (!live || dashed) return@Canvas
        val key = marks.key
        val cueAngle = marks.cueAngle?.takeIf { stems[it.label] != null }
        if (cueAngle != null) {
            // The cue is about another joint: its angle, so the number matches the words.
            val label = angleLabel(stems.getValue(cueAngle.label), cueAngle.degrees)
            drawKeyAngle(pts, cueAngle.triple, label, measurer, labelStyle, map, draw, f.timestampMs, insets)
        } else if (key != null) {
            val label = stem?.let { angleLabel(it, marks.keyAngle) }
            drawKeyAngle(pts, key, label, measurer, labelStyle, map, draw, f.timestampMs, insets)
        }
        for (i in marks.flagged) {
            if (vis(i) < FAINT) continue
            drawFlag(pts[i], accent)
        }
    }
}

/**
 * What the overlay keeps between frames instead of allocating it each time: the mapper, the points,
 * the dash effect, the last angle label's layout, and which side of the joint the pill sits on.
 */
private class OverlayCache {
    val points = Array(PoseLandmark.COUNT) { Offset.Zero }
    private var mapper: ViewMapper? = null
    private var dash: PathEffect? = null
    private var dashOn = 0f
    var label: String? = null
    var layout: TextLayoutResult? = null

    /** -1 or 1: the pill's side of the joint, and since when the other side has been wanted. */
    var pillSide = 0f
    var flipWantedSince = Long.MIN_VALUE

    fun mapper(w: Int, h: Int, vw: Float, vh: Float, mirror: Boolean, fit: NormRect?): ViewMapper {
        val m = mapper
        if (m != null && m.matches(w, h, vw, vh, mirror, fit)) return m
        return ViewMapper(w, h, 0, vw, vh, mirror, fit).also { mapper = it }
    }

    fun dash(on: Float, off: Float): PathEffect {
        val d = dash
        if (d != null && dashOn == on) return d
        dashOn = on
        return PathEffect.dashPathEffect(floatArrayOf(on, off)).also { dash = it }
    }
}

/**
 * The key angle: a 2dp arc at the vertex, then the angle pill outside the angle. The pill changes side
 * only after the other side has been wanted for [PILL_FLIP_MS], so it doesn't hop as the limbs cross, and
 * it stays clear of the chrome ([insets]).
 */
private fun DrawScope.drawKeyAngle(
    pts: Array<Offset>, t: CoachJoints.Triple, label: String?, measurer: TextMeasurer,
    style: androidx.compose.ui.text.TextStyle, map: ViewMapper, cache: OverlayCache, now: Long, insets: ChromeInsets,
) {
    val v = pts[t.vertex]
    val u1 = unit(pts[t.a] - v)
    val u2 = unit(pts[t.c] - v)
    if (u1 == Offset.Zero || u2 == Offset.Zero) return
    val r = 30.dp.toPx()
    val a1 = Math.toDegrees(atan2(u1.y, u1.x).toDouble()).toFloat()
    val a2 = Math.toDegrees(atan2(u2.y, u2.x).toDouble()).toFloat()
    var sweep = a2 - a1
    while (sweep > 180f) sweep -= 360f
    while (sweep < -180f) sweep += 360f
    val box = Rect(v.x - r, v.y - r, v.x + r, v.y + r)
    drawArc(CameraChrome.halo, a1, sweep, false, box.topLeft, box.size, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
    drawArc(CameraChrome.white, a1, sweep, false, box.topLeft, box.size, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    if (label == null) return
    // Whole degrees, so the layout is measured again only when the number changes.
    val text = if (label == cache.label && cache.layout != null) cache.layout!! else measurer.measure(label, style).also { cache.label = label; cache.layout = it }
    val padH = 8.dp.toPx()
    val padV = 4.dp.toPx()
    val w = text.size.width + 2 * padH
    val h = text.size.height + 2 * padV
    // Outside the angle: opposite the bisector, clear of the arc, on a side that changes only after a while.
    val bis = unit(u1 + u2).let { if (it == Offset.Zero) Offset(0f, -1f) else it }
    var out = Offset(-bis.x, -bis.y)
    val wanted = if (out.x >= 0f) 1f else -1f
    if (cache.pillSide == 0f) cache.pillSide = wanted
    if (wanted != cache.pillSide) {
        if (cache.flipWantedSince == Long.MIN_VALUE) cache.flipWantedSince = now
        if (now - cache.flipWantedSince >= PILL_FLIP_MS) { cache.pillSide = wanted; cache.flipWantedSince = Long.MIN_VALUE }
    } else {
        cache.flipWantedSince = Long.MIN_VALUE
    }
    if (out.x * cache.pillSide < 0f) out = Offset(-out.x, out.y)
    val m = 8.dp.toPx()
    val minX = insets.start.toPx() + w / 2 + m
    val maxX = (map.viewWidth - insets.end.toPx() - w / 2 - m).coerceAtLeast(minX)
    val minY = insets.top.toPx() + h / 2 + m
    val maxY = (map.viewHeight - insets.bottom.toPx() - h / 2 - m).coerceAtLeast(minY)
    fun place(dir: Offset): Offset {
        val gap = r + 10.dp.toPx() + abs(dir.x) * w / 2 + abs(dir.y) * h / 2
        val p = v + dir * gap
        return Offset(p.x.coerceIn(minX, maxX), p.y.coerceIn(minY, maxY))
    }
    // Clear of the arc and of a flag ring on the same joint, after being pushed in from the screen edge.
    val clear = r + 4.dp.toPx()
    fun clearOfJoint(p: Offset): Boolean {
        val dx = maxOf(abs(v.x - p.x) - w / 2, 0f)
        val dy = maxOf(abs(v.y - p.y) - h / 2, 0f)
        return hypot(dx, dy) >= clear
    }
    var c = place(out)
    if (!clearOfJoint(c)) {
        // Pushed back onto the joint by an edge: the other side, then above, then below.
        c = listOf(Offset(-out.x, out.y), Offset(0f, -1f), Offset(0f, 1f)).map(::place).firstOrNull(::clearOfJoint) ?: c
    }
    val tl = Offset(c.x - w / 2, c.y - h / 2)
    drawRoundRect(CameraChrome.scrim, tl, Size(w, h), CornerRadius(h / 2, h / 2))
    drawText(text, topLeft = Offset(tl.x + padH, tl.y + padV))
}

/**
 * The flagged joint: a 22dp accent ring (4dp) with a white inner hairline, so it reads as a double ring
 * without hue, and a diamond at its upper right (two cues beyond colour).
 */
private fun DrawScope.drawFlag(p: Offset, accent: Color) {
    val r = 22.dp.toPx()
    drawCircle(CameraChrome.halo, r, p, style = Stroke(7.dp.toPx()))
    drawCircle(accent, r, p, style = Stroke(4.dp.toPx()))
    drawCircle(CameraChrome.white, r - 3.dp.toPx(), p, style = Stroke(2.dp.toPx()))
    val d = 10.dp.toPx()
    val c = p + Offset(r * 0.72f + d * 0.6f, -(r * 0.72f + d * 0.6f))
    val diamond = Path().apply {
        moveTo(c.x, c.y - d); lineTo(c.x + d, c.y); lineTo(c.x, c.y + d); lineTo(c.x - d, c.y); close()
    }
    drawPath(diamond, CameraChrome.halo, style = Stroke(3.dp.toPx()))
    drawPath(diamond, accent)
}

/** How long the angle pill waits before moving to the other side of its joint. */
private const val PILL_FLIP_MS = 500L

private fun unit(o: Offset): Offset {
    val l = hypot(o.x, o.y)
    return if (l < 1e-3f) Offset.Zero else Offset(o.x / l, o.y / l)
}

/** `KNEE 87°`: the coach's label and the angle, rounded. */
fun angleLabel(stem: String, degrees: Double?): String? = degrees?.takeIf { it.isFinite() }?.let { "$stem ${it.roundToInt()}°" }
