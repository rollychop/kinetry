package app.klabs.kinetry.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import kotlin.math.roundToInt

/** What the summary says about the weight a loaded move (goblet squat) is saved with on its own. */
enum class WeightNote { LAST, NONE }

/** The set's motion replay as the summary shows it: `MOTION REPLAY · 0:58 · 64 KB` and Watch replay. */
data class ReplayRow(val id: String, val seconds: Int, val bytes: Long, val truncated: Boolean = false)

/**
 * The end summary's inputs. [fromPlayer]: Save adds the set to the workout in progress. [replay]: the set's
 * motion replay, once written. [replayHint]: the one-time line offering motion replays (while they're off).
 */
data class SummaryUi(
    val exercise: Exercise,
    val spec: CameraSpec,
    val summary: SessionSummary,
    val fromPlayer: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val confirmDiscard: Boolean = false,
    val weightNote: WeightNote? = null,
    val replay: ReplayRow? = null,
    val replayHint: Boolean = false,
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
    onWatchReplay: (String) -> Unit = {},
    onReplayHint: () -> Unit = {},
    onDismissReplayHint: () -> Unit = {},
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
                // Large text: a table, so no number is lost (B9.3); otherwise bars against the target line.
                if (largeText()) {
                    RepTable(sum, target)
                } else {
                    RepChart(sum, target)
                    Spacer(Modifier.height(8.dp))
                    Legend()
                }
            }
            s.replay?.let { r ->
                Spacer(Modifier.height(20.dp))
                app.klabs.kinetry.ui.replay.ReplaySummaryRow(r, onWatch = { onWatchReplay(r.id) })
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
                    Text(cueText.long(top), style = Kt.type.titleS, color = c.ink)
                } else {
                    Text(stringResource(R.string.coach_no_cue), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
            if (s.replayHint && s.replay == null) {
                Spacer(Modifier.height(16.dp))
                app.klabs.kinetry.ui.replay.ReplayHint(onTurnOn = onReplayHint, onDismiss = onDismissReplayHint)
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

/** The short upright word for why an attempt didn't count (`SHALLOW` for depth and range). */
@Composable
private fun reasonWords(): Map<NoRepReason, String> {
    val shallow = stringResource(R.string.coach_shallow).uppercase()
    return NoRepReason.entries.associateWith { r ->
        if (r == NoRepReason.DEPTH || r == NoRepReason.RANGE) shallow else stringResource(noRepReason(r)).uppercase()
    }
}

/** `TARGET ≤100°` for a bend (lower is deeper), `TARGET ≥165°` for a lift. */
@Composable
private fun targetWords(target: RepTarget): String = stringResource(
    if (target.target < target.top) R.string.coach_chart_target_le else R.string.coach_chart_target_ge,
    target.target.roundToInt(),
).uppercase()

/**
 * Per-attempt bars of how far each rep went toward the target (bar height is depth reached, so a deeper
 * rep is a taller bar), with the target as a dashed line keyed `TARGET ≤100°` and a `DEEPER ↑` axis tag.
 * Rep numbers sit under the bars and each bar's angle above it, where it fits. Counted reps are solid;
 * flagged ones are hatched and carry an upright `SHALLOW` (or a footnote letter when the word doesn't
 * fit the bar, explained under the chart). No label is ever turned on its side.
 */
@Composable
private fun RepChart(sum: SessionSummary, target: RepTarget) {
    val c = Kt.colors
    val measurer = rememberTextMeasurer()
    val small = Kt.type.annotation.copy(color = c.inkMuted)
    val label = Kt.type.annotation.copy(color = c.ink)
    val traces = sum.traces.takeLast(MAX_BARS)
    val reasons = reasonWords()
    val targetText = targetWords(target)
    val axisText = stringResource(if (target.target < target.top) R.string.coach_chart_deeper else R.string.coach_chart_higher).uppercase()
    val counted = traces.count { it.counted }
    val a11y = stringResource(R.string.coach_chart_a11y, traces.size, counted)
    val first = sum.traces.size - traces.size
    // Upright reason words above the flagged bars when every one fits its bar's slot; else footnote letters.
    val widest = traces.filter { !it.counted }.maxOfOrNull { measurer.measure(reasons[it.reason ?: NoRepReason.DEPTH].orEmpty(), label).size.width } ?: 0
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val letters = traces.isNotEmpty() && widest > constraints.maxWidth / traces.size
        Column {
            Canvas(Modifier.fillMaxWidth().height(220.dp).clearAndSetSemantics { contentDescription = a11y }) {
                val numH = measurer.measure("0", small).size.height.toFloat()
                val bottom = size.height - numH - 6.dp.toPx()
                val tl = measurer.measure(targetText, small)
                val axis = measurer.measure(axisText, small)
                // A band at the top for the axis tag and the target key: never hidden behind a bar.
                val topPad = maxOf(tl.size.height, axis.size.height) + 30.dp.toPx()
                val values = traces.map { target.progress(it).coerceIn(0.06, 1.6) }
                val maxV = maxOf(1.2, values.maxOrNull() ?: 1.0)
                fun y(v: Double) = (bottom - (bottom - topPad) * (v / maxV)).toFloat()
                val n = traces.size
                val slot = size.width / n
                val barW = (slot * 0.62f).coerceIn(6.dp.toPx(), 28.dp.toPx())
                drawText(axis, topLeft = Offset(0f, 0f))
                // Baseline and the target line with its key.
                drawLine(c.hairline, Offset(0f, bottom), Offset(size.width, bottom), strokeWidth = 1.dp.toPx())
                val ty = y(1.0)
                val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                drawLine(c.ink.copy(alpha = 0.7f), Offset(0f, ty), Offset(size.width, ty), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                val keyY = tl.size.height / 2f
                val keyX = size.width - tl.size.width - 28.dp.toPx()
                drawLine(c.ink.copy(alpha = 0.7f), Offset(keyX, keyY), Offset(keyX + 20.dp.toPx(), keyY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                drawText(tl, topLeft = Offset(size.width - tl.size.width.toFloat(), 0f))
                val angleFits = slot >= measurer.measure("188°", small).size.width + 4.dp.toPx()
                var footnote = 0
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
                    }
                    // Above the bar: the reason for a flagged one (upright, or its footnote letter), else the angle.
                    val above = when {
                        !t.counted -> if (letters) footnoteLetter(footnote++) else reasons[t.reason ?: NoRepReason.DEPTH].orEmpty()
                        angleFits -> "${target.reached(t).roundToInt()}°"
                        else -> null
                    }
                    if (above != null) {
                        val a = measurer.measure(above, if (t.counted) small else label)
                        drawText(a, topLeft = Offset(cx - a.size.width / 2f, (top - a.size.height - 4.dp.toPx()).coerceAtLeast(topPad - a.size.height)))
                    }
                    // Under the bar: the rep's number.
                    val num = measurer.measure("${first + i + 1}", small)
                    if (num.size.width <= slot || (first + i + 1) % 5 == 0) {
                        drawText(num, topLeft = Offset(cx - num.size.width / 2f, bottom + 4.dp.toPx()))
                    }
                }
            }
            // The footnote letters, when a reason didn't fit its bar.
            if (letters) {
                val notes = traces.filter { !it.counted }.mapIndexed { k, t -> "${footnoteLetter(k)} ${reasons[t.reason ?: NoRepReason.DEPTH]}" }
                if (notes.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    AnnotationText(notes.joinToString(ANNOTATION_SEP))
                }
            }
        }
    }
}

private fun footnoteLetter(i: Int): String = ('A' + (i % 26)).toString()

/**
 * The chart as a table, for large text (B9.3: nothing lost): one row per attempt, `REP 3 · 121° · SHALLOW`,
 * with the target above it.
 */
@Composable
private fun RepTable(sum: SessionSummary, target: RepTarget) {
    val c = Kt.colors
    val reasons = reasonWords()
    val first = sum.traces.size - minOf(sum.traces.size, MAX_BARS)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        AnnotationText(targetWords(target))
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            AnnotationText(stringResource(R.string.coach_chart_col_rep), Modifier.weight(0.8f))
            AnnotationText(stringResource(R.string.coach_chart_col_angle), Modifier.weight(1f))
            AnnotationText(stringResource(R.string.coach_chart_col_result), Modifier.weight(1.6f))
        }
        Hairline()
        val counted = stringResource(R.string.coach_counted)
        sum.traces.takeLast(MAX_BARS).forEachIndexed { i, t ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) { },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${first + i + 1}", style = Kt.type.body, color = c.ink, modifier = Modifier.weight(0.8f))
                Text("${target.reached(t).roundToInt()}°", style = Kt.type.body, color = c.ink, modifier = Modifier.weight(1f))
                Text(
                    if (t.counted) counted else reasons[t.reason ?: NoRepReason.DEPTH].orEmpty(),
                    style = if (t.counted) Kt.type.body else Kt.type.titleS, color = if (t.counted) c.inkMuted else c.ink,
                    modifier = Modifier.weight(1.6f),
                )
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

/** The weight a loaded move was saved with when filmed on its own (goblet squat). */
@Composable
private fun WeightLine(note: WeightNote) {
    Text(
        stringResource(if (note == WeightNote.LAST) R.string.coach_weight_last else R.string.coach_weight_none),
        style = Kt.type.bodyS, color = Kt.colors.inkMuted,
    )
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun Actions(s: SummaryUi, onSave: () -> Unit, onDiscard: () -> Unit, onConfirmDiscard: (Boolean) -> Unit) {
    val c = Kt.colors
    if (s.confirmDiscard) {
        Text(stringResource(if (s.replay != null) R.string.coach_discard_q_replay else R.string.coach_discard_q), style = Kt.type.body, color = c.ink)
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
    if (s.hasWork && s.weightNote != null) WeightLine(s.weightNote)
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
