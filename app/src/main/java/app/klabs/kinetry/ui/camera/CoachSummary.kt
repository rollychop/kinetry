package app.klabs.kinetry.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.camera.RepTarget
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.ui.CueText
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import kotlin.math.roundToInt

/** The end summary's inputs. [fromPlayer]: Save adds the set to the workout in progress. */
data class SummaryUi(
    val exercise: Exercise,
    val spec: CameraSpec,
    val summary: SessionSummary,
    val fromPlayer: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val confirmDiscard: Boolean = false,
) {
    val isHold: Boolean get() = spec.kind == CameraKind.HOLD
    val hasWork: Boolean get() = CameraLog.hasWork(CameraLog.fromSummary(summary, isHold))
}

/**
 * The end summary sheet (B8) over the stopped preview: reps counted against flagged, a per-rep bar
 * chart of the key angle (shallow attempts hatched and labelled), the most frequent cue, the hold by
 * side, then Save to log (or Add to this workout) and Discard with a confirm step.
 */
@Composable
fun CoachSummarySheet(
    s: SummaryUi,
    cueText: CueText,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onConfirmDiscard: (Boolean) -> Unit,
) {
    val c = Kt.colors
    val sum = s.summary
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            // Taps on the dim area do nothing (the set must be saved or discarded).
            .clickable(remember { MutableInteractionSource() }, null) { },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(top = 24.dp)
                .clip(KtShape.sheet)
                .background(c.surfaceSunk)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 40.dp, height = 4.dp).clip(CircleShape).background(c.outline))
            }
            AnnotationText(
                listOf(stringResource(R.string.coach_summary_annotation), clock(sum.totalSeconds.toInt())).joinToString(ANNOTATION_SEP),
            )
            Spacer(Modifier.height(6.dp))
            Text(s.exercise.name, style = Kt.type.title, color = c.ink, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(20.dp))
            if (s.isHold) HoldStats(sum) else RepStats(sum)
            Spacer(Modifier.height(16.dp))
            Text(insight(s), style = Kt.type.body, color = c.ink)
            val target = RepTarget.of(sum.coachId)
            if (!s.isHold && target != null && sum.traces.isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                AnnotationText(stringResource(R.string.coach_chart_header))
                Spacer(Modifier.height(10.dp))
                RepChart(sum, target)
                Spacer(Modifier.height(8.dp))
                Legend()
            }
            Spacer(Modifier.height(24.dp))
            AnnotationText(stringResource(R.string.coach_top_cue))
            Spacer(Modifier.height(8.dp))
            val top = sum.mostFrequentCue
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(KtShape.control)
                    .background(c.surface)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .semantics(mergeDescendants = true) { },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (top != null) {
                    Canvas(Modifier.size(12.dp)) {
                        val d = size.width / 2
                        drawPath(Path().apply { moveTo(d, 0f); lineTo(2 * d, d); lineTo(d, 2 * d); lineTo(0f, d); close() }, c.ink)
                    }
                    Text(cueWords(top, cueText), style = Kt.type.titleS, color = c.ink)
                } else {
                    Text(stringResource(R.string.coach_no_cue), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
            Spacer(Modifier.height(24.dp))
            Actions(s, onSave, onDiscard, onConfirmDiscard)
        }
    }
}

@Composable
private fun Stat(value: String, caption: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = Kt.type.numeralM, color = Kt.colors.ink, maxLines = 1)
        AnnotationText(caption)
    }
}

@Composable
private fun RepStats(sum: SessionSummary) {
    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Stat(sum.reps.toString(), stringResource(R.string.coach_counted))
        Stat(sum.noReps.toString(), stringResource(R.string.coach_flagged))
        if (sum.repsBySide.size == 2) {
            Stat(
                "${sum.repsBySide[Side.LEFT] ?: 0}·${sum.repsBySide[Side.RIGHT] ?: 0}",
                stringResource(R.string.coach_left_right),
            )
        }
    }
}

@Composable
private fun HoldStats(sum: SessionSummary) {
    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Stat(clock(sum.holdSeconds.toInt()), stringResource(R.string.coach_held))
        val left = sum.holdSecondsBySide[Side.LEFT]
        val right = sum.holdSecondsBySide[Side.RIGHT]
        if (left != null || right != null) {
            Stat(clock((left ?: 0.0).toInt()), stringResource(R.string.coach_side_left))
            Stat(clock((right ?: 0.0).toInt()), stringResource(R.string.coach_side_right))
        }
    }
}

/** One plain sentence that reads the numbers (B1). */
@Composable
private fun insight(s: SummaryUi): String {
    val sum = s.summary
    if (s.isHold) {
        val sec = sum.holdSeconds.toInt()
        return if (sec <= 0) stringResource(R.string.coach_insight_no_hold) else stringResource(R.string.coach_insight_hold, sec)
    }
    val attempts = sum.reps + sum.noReps
    return when {
        attempts == 0 -> stringResource(R.string.coach_insight_none)
        sum.noReps == 0 -> stringResource(R.string.coach_insight_all, sum.reps)
        else -> stringResource(R.string.coach_insight_some, sum.reps, attempts)
    }
}

/**
 * Per-attempt bars of how far the key angle got toward the target depth, with the target as a dashed
 * line. Counted reps are solid; flagged ones are hatched and labelled (`SHALLOW`, `FAST`…).
 */
@Composable
private fun RepChart(sum: SessionSummary, target: RepTarget) {
    val c = Kt.colors
    val measurer = rememberTextMeasurer()
    val small = Kt.type.annotation.copy(color = c.inkMuted)
    val label = Kt.type.annotation.copy(color = c.ink)
    val traces = sum.traces.takeLast(MAX_BARS)
    val shallow = stringResource(R.string.coach_shallow).uppercase()
    val reasons = NoRepReason.entries.associateWith { r ->
        if (r == NoRepReason.DEPTH || r == NoRepReason.RANGE) shallow else stringResource(noRepReason(r)).uppercase()
    }
    val targetText = stringResource(R.string.coach_chart_target, target.target.roundToInt()).uppercase()
    val counted = traces.count { it.counted }
    val a11y = stringResource(R.string.coach_chart_a11y, traces.size, counted)
    val big = largeText()
    val height = if (big) 240.dp else 200.dp
    Canvas(Modifier.fillMaxWidth().height(height).clearAndSetSemantics { contentDescription = a11y }) {
        val labelH = measurer.measure("0°", small).size.height.toFloat()
        val bottom = size.height - labelH - 6.dp.toPx()
        val tl = measurer.measure(targetText, small)
        // A band at the top keys the dashed target line: never hidden behind a bar.
        val topPad = tl.size.height + 14.dp.toPx()
        val values = traces.map { target.progress(it).coerceIn(0.06, 1.6) }
        val maxV = maxOf(1.2, values.maxOrNull() ?: 1.0)
        fun y(v: Double) = (bottom - (bottom - topPad) * (v / maxV)).toFloat()
        val n = traces.size
        val slot = size.width / n
        val barW = (slot * 0.62f).coerceIn(6.dp.toPx(), 28.dp.toPx())
        // Baseline and the target line with its label.
        drawLine(c.hairline, Offset(0f, bottom), Offset(size.width, bottom), strokeWidth = 1.dp.toPx())
        val ty = y(1.0)
        drawLine(c.ink.copy(alpha = 0.7f), Offset(0f, ty), Offset(size.width, ty), strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        val keyY = tl.size.height / 2f
        val keyX = size.width - tl.size.width - 28.dp.toPx()
        drawLine(c.ink.copy(alpha = 0.7f), Offset(keyX, keyY), Offset(keyX + 20.dp.toPx(), keyY), strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        drawText(tl, topLeft = Offset(size.width - tl.size.width.toFloat(), 0f))
        val showAngles = slot >= measurer.measure("188°", small).size.width + 4.dp.toPx()
        traces.forEachIndexed { i, t ->
            val cx = slot * i + slot / 2
            val top = y(values[i])
            val left = cx - barW / 2
            val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            if (t.counted) {
                drawRoundRect(c.ink, Offset(left, top), Size(barW, bottom - top), r)
            } else {
                drawRoundRect(c.ink, Offset(left, top), Size(barW, bottom - top), r, style = Stroke(1.5.dp.toPx()))
                clipRect(left, top, left + barW, bottom) {
                    val step = 5.dp.toPx()
                    var x = left - (bottom - top)
                    while (x < left + barW) {
                        drawLine(c.ink.copy(alpha = 0.7f), Offset(x, bottom), Offset(x + (bottom - top), top), strokeWidth = 1.dp.toPx())
                        x += step
                    }
                }
                val why = reasons[t.reason ?: NoRepReason.DEPTH] ?: shallow
                val text = measurer.measure(why, label)
                // Upright text above the bar when it fits the slot, else turned on its side.
                if (text.size.width <= slot) {
                    drawText(text, topLeft = Offset(cx - text.size.width / 2f, (top - text.size.height - 4.dp.toPx()).coerceAtLeast(0f)))
                } else {
                    val px = cx
                    val py = (top - 4.dp.toPx() - text.size.width / 2f).coerceAtLeast(text.size.width / 2f)
                    rotate(-90f, Offset(px, py)) {
                        drawText(text, topLeft = Offset(px - text.size.width / 2f, py - text.size.height / 2f))
                    }
                }
            }
            if (showAngles) {
                val a = measurer.measure("${target.reached(t).roundToInt()}°", small)
                drawText(a, topLeft = Offset(cx - a.size.width / 2f, bottom + 4.dp.toPx()))
            }
        }
    }
}

/** Solid = counted, hatched = flagged: shape as well as tone. */
@Composable
private fun Legend() {
    val c = Kt.colors
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.size(12.dp)) { drawRoundRect(c.ink, cornerRadius = CornerRadius(2.dp.toPx())) }
            AnnotationText(stringResource(R.string.coach_counted))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.size(12.dp)) {
                drawRoundRect(c.ink, cornerRadius = CornerRadius(2.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                clipRect {
                    var x = -size.width
                    while (x < size.width) {
                        drawLine(c.ink.copy(alpha = 0.7f), Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 1.dp.toPx())
                        x += 4.dp.toPx()
                    }
                }
            }
            AnnotationText(stringResource(R.string.coach_flagged))
        }
    }
}

@Composable
private fun Actions(s: SummaryUi, onSave: () -> Unit, onDiscard: () -> Unit, onConfirmDiscard: (Boolean) -> Unit) {
    val c = Kt.colors
    if (s.confirmDiscard) {
        Text(stringResource(R.string.coach_discard_q), style = Kt.type.body, color = c.ink)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KtButton(stringResource(R.string.coach_keep), { onConfirmDiscard(false) }, Modifier.weight(1f), style = KtButtonStyle.Outlined, tall = true)
            KtButton(stringResource(R.string.coach_discard), onDiscard, Modifier.weight(1f), style = KtButtonStyle.Ink, tall = true)
        }
        return
    }
    if (!s.hasWork) {
        Text(stringResource(R.string.coach_nothing), style = Kt.type.bodyS, color = c.inkMuted)
        Spacer(Modifier.height(12.dp))
    }
    if (s.saveFailed) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Info, null, tint = c.error, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.coach_save_failed), style = Kt.type.bodyS, color = c.error)
        }
        Spacer(Modifier.height(12.dp))
    }
    KtButton(
        stringResource(if (s.fromPlayer) R.string.coach_add_to_workout else R.string.coach_save),
        onSave, Modifier.fillMaxWidth(), tall = true, enabled = s.hasWork && !s.saving,
    )
    Spacer(Modifier.height(8.dp))
    KtButton(
        stringResource(R.string.coach_discard), { if (s.hasWork) onConfirmDiscard(true) else onDiscard() },
        Modifier.fillMaxWidth().heightIn(min = 48.dp), style = KtButtonStyle.Ghost,
    )
}

/** At most this many bars; earlier attempts drop off the left. */
private const val MAX_BARS = 30
