package app.klabs.kinetry.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.ui.disciplineLabel
import app.klabs.kinetry.ui.theme.Kt

/*
 * Discipline markers (■ ● ◆ ▲) and chart patterns, drawn in code (B2, B4). A marker always sits
 * beside a text label, so colour is never the only signal.
 */

/** Draws [d]'s marker centred on [center], [extent] across. Hollow markers use a 1.5dp stroke. */
fun DrawScope.drawMarker(d: Discipline, color: Color, center: Offset, extent: Float, filled: Boolean = true) {
    val style = if (filled) Fill else Stroke(width = 1.5.dp.toPx())
    val inset = if (filled) 0f else 0.75.dp.toPx()
    when (d) {
        Discipline.STRENGTH -> {
            val s = extent * 0.9f - 2 * inset
            drawRect(color, Offset(center.x - s / 2, center.y - s / 2), Size(s, s), style = style)
        }
        Discipline.YOGA -> drawCircle(color, radius = extent / 2 - inset, center = center, style = style)
        Discipline.MOBILITY -> {
            val r = extent * 0.58f - inset
            val p = Path().apply {
                moveTo(center.x, center.y - r)
                lineTo(center.x + r, center.y)
                lineTo(center.x, center.y + r)
                lineTo(center.x - r, center.y)
                close()
            }
            drawPath(p, color, style = style)
        }
        Discipline.CARDIO -> {
            val w = extent * 1.1f - 2 * inset
            val h = w * 0.88f
            val p = Path().apply {
                moveTo(center.x, center.y - h / 2)
                lineTo(center.x + w / 2, center.y + h / 2)
                lineTo(center.x - w / 2, center.y + h / 2)
                close()
            }
            drawPath(p, color, style = style)
        }
    }
}

/** A discipline's marker shape, 10dp by default, in its line colour. Decorative. */
@Composable
fun DisciplineMarker(
    discipline: Discipline,
    modifier: Modifier = Modifier,
    size: Dp = 10.dp,
    color: Color = Kt.colors.of(discipline).line,
    filled: Boolean = true,
) {
    Canvas(modifier.size(size + 2.dp)) {
        drawMarker(discipline, color, center, size.toPx(), filled)
    }
}

/** Marker + label, e.g. "■ Strength". */
@Composable
fun DisciplineTag(
    discipline: Discipline,
    modifier: Modifier = Modifier,
    style: TextStyle = Kt.type.bodyS,
    color: Color = Kt.colors.ink,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DisciplineMarker(discipline)
        Text(disciplineLabel(discipline), style = style, color = color, maxLines = 1)
    }
}

/**
 * Fills the background with [d]'s chart pattern (solid, dots, diagonal hatch, horizontal stripes)
 * in [color]. Used on discipline tiles and, later, stacked charts.
 */
fun Modifier.disciplinePattern(d: Discipline, color: Color): Modifier = drawBehind {
    clipRect {
        when (d) {
            Discipline.STRENGTH -> drawRect(color.copy(alpha = color.alpha * 0.55f))
            Discipline.YOGA -> {
                val step = 9.dp.toPx()
                val r = 1.3.dp.toPx()
                var y = step / 2
                var row = 0
                while (y < size.height + step) {
                    var x = if (row % 2 == 0) step / 2 else step
                    while (x < size.width + step) {
                        drawCircle(color, r, Offset(x, y))
                        x += step
                    }
                    y += step * 0.866f
                    row++
                }
            }
            Discipline.MOBILITY -> {
                val step = 8.dp.toPx()
                val w = 1.2.dp.toPx()
                var x = -size.height
                while (x < size.width) {
                    drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = w)
                    x += step
                }
            }
            Discipline.CARDIO -> {
                val step = 7.dp.toPx()
                val w = 1.5.dp.toPx()
                var y = step / 2
                while (y < size.height) {
                    drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = w)
                    y += step
                }
            }
        }
    }
}
