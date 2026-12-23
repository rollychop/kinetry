package app.klabs.kinetry.ui.kit

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.designsystem.R
import app.klabs.kinetry.ui.theme.Kt
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Kit pieces for the diet screens (docs/diet-plan.md §4.2). Same tokens as the rest of the kit: ink and
 * construction lines, no discipline colours (those stay for disciplines), no accent, no red.
 */

/** Where the target sits on the energy arc and nutrient bars: 80% of the scale, so "above target" has room. */
const val DIET_TARGET_AT = 0.8f

/** The share of the scale [amount] fills when [target] sits at [DIET_TARGET_AT]. */
fun dietScale(amount: Float, target: Float): Float =
    if (target <= 0f) 0f else (amount / target * DIET_TARGET_AT).coerceIn(0f, 1f)

/**
 * The energy arc (§4.2): a 240° protractor sweep in `ink` on a `hairline` track, a 3dp `inkMuted` target tick,
 * the value in `numeralM` at the centre over a mono caption ("OF ≈2,100 KCAL"). Above target the sweep simply
 * passes the tick: same colour, no extra words. Read as one item ([description]).
 */
@Composable
fun EnergyArc(
    eaten: Float,
    target: Float,
    value: String,
    caption: String,
    description: String,
    modifier: Modifier = Modifier,
    diameter: Dp = 208.dp,
    compact: Boolean = false,
    /** The caption at 1.3× text and up, on one line ("OF ≈2,150", without the unit): never cut with "…". */
    shortCaption: String = caption,
) {
    val c = Kt.colors
    val animated by animateFloatAsState(dietScale(eaten, target), Kt.dataSpec(), label = "energy")
    Box(
        modifier
            .size(width = diameter, height = diameter * 0.82f)
            .clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = (if (compact) 6.dp else 8.dp).toPx()
            val r = size.width / 2 - stroke
            val centre = Offset(size.width / 2, size.width / 2)
            val rtl = layoutDirection == LayoutDirection.Rtl
            val start = 150f
            val sweep = 240f
            fun at(frac: Float, radius: Float): Offset {
                val f = if (rtl) 1f - frac else frac
                val a = Math.toRadians((start + sweep * f).toDouble())
                return Offset(centre.x + radius * cos(a).toFloat(), centre.y + radius * sin(a).toFloat())
            }
            val hair = 1.dp.toPx()
            // Protractor ticks every twentieth of the scale, longer every fifth (construction lines).
            for (i in 0..20) {
                val len = (if (i % 5 == 0) 7.dp else 4.dp).toPx()
                drawLine(if (i % 5 == 0) c.outline else c.hairline, at(i / 20f, r - stroke - len), at(i / 20f, r - stroke), strokeWidth = hair)
            }
            val tl = Offset(centre.x - r, centre.y - r)
            val box = Size(2 * r, 2 * r)
            drawArc(c.hairline, start, sweep, false, tl, box, style = Stroke(stroke, cap = StrokeCap.Round))
            if (animated > 0f) {
                val s = if (rtl) start + sweep else start
                val d = if (rtl) -sweep * animated else sweep * animated
                drawArc(c.ink, s, d, false, tl, box, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            // The target: a plumb tick across the track.
            drawLine(c.inkMuted, at(DIET_TARGET_AT, r - stroke * 1.6f), at(DIET_TARGET_AT, r + stroke * 1.6f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Butt)
        }
        Column(
            Modifier.padding(top = if (compact) 8.dp else 12.dp, start = if (compact) 12.dp else 24.dp, end = if (compact) 12.dp else 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val base = if (compact) Kt.type.title else Kt.type.numeralM
            val big = largeText()
            androidx.compose.foundation.layout.BoxWithConstraints(contentAlignment = Alignment.Center) {
                // Big text in a small arc: shrink the number to fit rather than cut it ("≈1,0").
                // The compact arc, and the full arc at big text, keep the number inside the inner ticks (D2 UI R1).
                val room = if (compact || big) (constraints.maxWidth * 0.78f).toInt() else constraints.maxWidth
                Text(value, style = fitToWidth(value, base, room), color = c.ink, maxLines = 1, softWrap = false, textAlign = TextAlign.Center)
            }
            // The compact arc (Today card) has its words beside it; the caption would be cut inside a small arc.
            if (!compact && !big) AnnotationText(caption, textAlign = TextAlign.Center, maxLines = 2)
            if (!compact && big) {
                // One line, fitted to the arc's inner width: a value is never ellipsized.
                androidx.compose.foundation.layout.BoxWithConstraints(contentAlignment = Alignment.Center) {
                    val upper = shortCaption.uppercase(java.util.Locale.forLanguageTag(androidx.compose.ui.text.intl.Locale.current.toLanguageTag()))
                    val st = annotationStyleFor(upper, Kt.type.annotation).let {
                        // Devanagari in the text face, as AnnotationText sets it.
                        if (upper.any { ch -> ch in '\u0900'..'\u097F' }) it.copy(fontFamily = Kt.type.label.fontFamily) else it
                    }
                    Text(
                        upper.replace(' ', '\u00A0'), style = fitToWidth(upper, st, (constraints.maxWidth * 0.9f).toInt()), color = c.inkMuted,
                        maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * [style] shrunk (never grown) so that [text] on one line is at most [room] pixels wide. Measured again after
 * each step, because big font scales turn sp into pixels non-linearly (Android 14+), so one ratio isn't enough.
 */
@Composable
fun fitToWidth(text: String, style: androidx.compose.ui.text.TextStyle, room: Int): androidx.compose.ui.text.TextStyle {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    if (room <= 0 || !style.fontSize.isSp) return style
    var st = style
    repeat(6) {
        val w = measurer.measure(text, st, softWrap = false, maxLines = 1).size.width
        if (w <= room || w <= 0) return st
        val f = room.toFloat() / w * 0.98f
        st = st.copy(
            fontSize = st.fontSize * f,
            lineHeight = if (st.lineHeight.isSp) st.lineHeight * f else st.lineHeight,
            letterSpacing = if (st.letterSpacing.isSp) st.letterSpacing * f else st.letterSpacing,
        )
    }
    return st
}

/** The fill pattern that tells nutrient bars apart without colour (§4.2). */
enum class NutrientPattern { SOLID, DOTS }

/**
 * A nutrient with a target (protein, fibre): label and mono value on one line, then a 6dp bar in `ink` with
 * the nutrient's pattern and the target as a plumb tick. Nutrients without a target never get a bar.
 */
@Composable
fun NutrientBar(
    label: String,
    value: String,
    amount: Float,
    target: Float,
    pattern: NutrientPattern,
    description: String,
    modifier: Modifier = Modifier,
) {
    val c = Kt.colors
    val animated by animateFloatAsState(dietScale(amount, target), Kt.dataSpec(), label = "nutrient")
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (largeText()) {
            // 1.6× text: label over value over bar.
            Text(label, style = Kt.type.titleS, color = c.ink)
            AnnotationText(value)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = Kt.type.titleS, color = c.ink, modifier = Modifier.weight(1f))
                AnnotationText(value)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            val h = 6.dp.toPx()
            val top = (size.height - h) / 2
            val rtl = layoutDirection == LayoutDirection.Rtl
            drawRoundRect(c.hairline, Offset(0f, top), Size(size.width, h), CornerRadius(h / 2))
            val w = size.width * animated
            if (w > 0f) {
                val left = if (rtl) size.width - w else 0f
                when (pattern) {
                    NutrientPattern.SOLID -> drawRoundRect(c.ink, Offset(left, top), Size(w, h), CornerRadius(h / 2))
                    NutrientPattern.DOTS -> {
                        drawRoundRect(c.ink, Offset(left, top), Size(w, h), CornerRadius(h / 2), style = Stroke(1.dp.toPx()))
                        clipRect(left, top, left + w, top + h) {
                            val step = 5.dp.toPx()
                            var x = left + step / 2
                            while (x < left + w) {
                                drawCircle(c.ink, 1.4.dp.toPx(), Offset(x, top + h / 2))
                                x += step
                            }
                        }
                    }
                }
            }
            val tx = size.width * DIET_TARGET_AT
            val x = if (rtl) size.width - tx else tx
            drawLine(c.inkMuted, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
        }
    }
}

/**
 * Water as glasses (§4.2): 24dp glass glyphs in 48dp targets, two rows of 5 with 8dp gaps. Tapping glass k sets
 * the count to k; tapping the last filled glass sets k − 1. TalkBack sees one adjustable node ([description],
 * "5 of 10 glasses") with increase and decrease actions; the glasses themselves are hidden from it.
 */
@Composable
fun GlassRow(
    filled: Int,
    total: Int,
    onSet: (Int) -> Unit,
    label: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val c = Kt.colors
    val current by rememberUpdatedState(filled)
    val set by rememberUpdatedState(onSet)
    val more = stringResource(R.string.common_increase)
    val less = stringResource(R.string.common_decrease)
    val perRow = 5
    Column(
        modifier.clearAndSetSemantics {
            contentDescription = label
            stateDescription = description
            progressBarRangeInfo = ProgressBarRangeInfo(filled.toFloat(), 0f..total.toFloat(), (total - 1).coerceAtLeast(0))
            setProgress { v -> set(v.roundToInt().coerceIn(0, total)); true }
            customActions = listOf(
                CustomAccessibilityAction(more) { set((current + 1).coerceAtMost(total)); true },
                CustomAccessibilityAction(less) { set((current - 1).coerceAtLeast(0)); true },
            )
        },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        (0 until total).chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { i ->
                    val k = i + 1
                    Box(
                        Modifier
                            .size(48.dp)
                            .pointerInput(k, total) {
                                detectTapGestures { set((if (k == current) k - 1 else k).coerceIn(0, total)) }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(24.dp)) { drawGlass(k <= filled, c.ink) }
                    }
                }
            }
        }
    }
}

/** A tumbler on a 24dp grid: tapered outline, 1.75dp stroke; filled glasses are ink-filled below the rim. */
private fun DrawScope.drawGlass(full: Boolean, ink: Color) {
    val u = size.width / 24f
    val outline = Path().apply {
        moveTo(5f * u, 3.5f * u)
        lineTo(19f * u, 3.5f * u)
        lineTo(17.2f * u, 20.5f * u)
        lineTo(6.8f * u, 20.5f * u)
        close()
    }
    if (full) {
        val water = Path().apply {
            moveTo(5.8f * u, 8f * u)
            lineTo(18.2f * u, 8f * u)
            lineTo(17.2f * u, 20.5f * u)
            lineTo(6.8f * u, 20.5f * u)
            close()
        }
        drawPath(water, ink)
    } else {
        drawLine(ink.copy(alpha = 0.35f), Offset(5.8f * u, 8f * u), Offset(18.2f * u, 8f * u), strokeWidth = 1f * u)
    }
    drawPath(outline, ink, style = Stroke(1.75f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun glyph(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
        .build()

private fun PathBuilder.ring(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx + r, y1 = cy)
    arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx - r, y1 = cy)
    close()
}

/**
 * Household-unit glyphs (§4.2): katori, roti, cup, glass, plate, bowl, piece, spoon, slice and scale, drawn on
 * a 24dp grid with a 1.75dp stroke like the rest of the domain icons. Food itself never gets a picture.
 */
object UnitGlyphs {
    val Katori: ImageVector by lazy {
        glyph("Katori") {
            moveTo(3.5f, 10f); lineTo(20.5f, 10f)
            moveTo(4.2f, 10f)
            arcTo(7.8f, 7.8f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 19.8f, y1 = 10f)
            moveTo(9f, 18.4f); lineTo(15f, 18.4f)
        }
    }
    val Roti: ImageVector by lazy {
        glyph("Roti") {
            ring(12f, 12f, 8.5f)
            moveTo(8f, 10f); lineTo(9f, 10.5f)
            moveTo(14f, 8.5f); lineTo(15f, 9.5f)
            moveTo(12f, 14.5f); lineTo(13.2f, 15f)
        }
    }
    val Cup: ImageVector by lazy {
        glyph("Cup") {
            moveTo(5f, 7f); lineTo(16f, 7f); lineTo(15f, 19f); lineTo(6f, 19f); close()
            moveTo(15.8f, 9.5f)
            arcTo(2.8f, 2.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15.3f, y1 = 15f)
            moveTo(8.5f, 3.5f); lineTo(8.5f, 5f)
            moveTo(11.5f, 3f); lineTo(11.5f, 5f)
        }
    }
    val Glass: ImageVector by lazy {
        glyph("Glass") {
            moveTo(6f, 3.5f); lineTo(18f, 3.5f); lineTo(16.5f, 20.5f); lineTo(7.5f, 20.5f); close()
            moveTo(6.6f, 9f); lineTo(17.4f, 9f)
        }
    }
    val Plate: ImageVector by lazy {
        glyph("Plate") {
            ring(12f, 12f, 9f)
            ring(12f, 12f, 5.5f)
        }
    }
    val Bowl: ImageVector by lazy {
        glyph("Bowl") {
            moveTo(2.5f, 9f); lineTo(21.5f, 9f)
            moveTo(3.2f, 9f)
            arcTo(8.8f, 9.5f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 20.8f, y1 = 9f)
            moveTo(9.5f, 6.5f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 14.5f, y1 = 6.5f)
        }
    }
    val Piece: ImageVector by lazy {
        glyph("Piece") {
            moveTo(12f, 4f); lineTo(20f, 18.5f); lineTo(4f, 18.5f); close()
        }
    }
    val Spoon: ImageVector by lazy {
        glyph("Spoon") {
            moveTo(12f, 3.5f)
            arcTo(3.2f, 4.2f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 12.01f, y1 = 3.5f)
            moveTo(12f, 11.9f); lineTo(12f, 20.5f)
        }
    }
    val Slice: ImageVector by lazy {
        glyph("Slice") {
            moveTo(6f, 20f); lineTo(6f, 10f)
            arcTo(6f, 5.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 18f, y1 = 10f)
            lineTo(18f, 20f); close()
        }
    }
    val Scale: ImageVector by lazy {
        glyph("Scale") {
            moveTo(4f, 9f); lineTo(20f, 9f); lineTo(18.5f, 20f); lineTo(5.5f, 20f); close()
            moveTo(12f, 15.5f); lineTo(14.5f, 12.5f)
            moveTo(9f, 5f); lineTo(15f, 5f)
            moveTo(12f, 5f); lineTo(12f, 9f)
        }
    }

    /** The glyph for a portion unit ("katori", "roti", "tbsp"…); grams and anything unknown get the scale. */
    fun of(unit: String?): ImageVector = when (unit) {
        "katori" -> Katori
        "roti", "paratha", "puri", "dosa" -> Roti
        "cup" -> Cup
        "glass", "ml" -> Glass
        "plate" -> Plate
        "bowl" -> Bowl
        "piece", "idli", "egg", "serving" -> Piece
        "tbsp", "tsp" -> Spoon
        "slice" -> Slice
        else -> Scale
    }
}
