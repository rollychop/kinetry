@file:OptIn(ExperimentalLayoutApi::class)

package app.klabs.kinetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.stickyBarContentPadding
import app.klabs.kinetry.ui.kit.stickyBarPadding
import app.klabs.kinetry.ui.kit.DisciplineMarker
import app.klabs.kinetry.ui.kit.KtSegmented
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.pluralStringResource
import app.klabs.kinetry.ui.player.PrStamp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.designsystem.R as DsR
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.content.Measure
import app.klabs.kinetry.ui.equipmentLabel
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.glyph.glyphDescription
import app.klabs.kinetry.ui.glyph.rememberGlyph
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.DisciplineTag
import app.klabs.kinetry.ui.kit.EmptyState
import app.klabs.kinetry.ui.kit.Fact
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.levelLabel
import app.klabs.kinetry.ui.muscleLabel
import app.klabs.kinetry.ui.disciplineLabel
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.ProgressModel
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.ui.DisciplineOrder
import app.klabs.kinetry.ui.kit.Sparkline
import java.time.ZoneId

enum class DetailTab { HOW, CUES, HISTORY }

/**
 * What the camera coach checks for this exercise, as cues (shown through [app.klabs.kinetry.ui.CueText],
 * so they read in the app's language: [app.klabs.kinetry.ui.camera.cameraCheckWords]).
 */
fun cameraChecks(e: Exercise): List<Cue> {
    val cam = e.camera ?: return emptyList()
    if (cam.targets.isNotEmpty()) {
        return cam.targets.flatMap { t ->
            listOf(
                Cue("pose.${cam.id}.${t.joint}.low", t.cueIfLow, CuePriority.ALIGNMENT, t.cueShortIfLow),
                Cue("pose.${cam.id}.${t.joint}.high", t.cueIfHigh, CuePriority.ALIGNMENT, t.cueShortIfHigh),
            )
        }.distinctBy { it.text }
    }
    val keys = app.klabs.kinetry.core.coach.Coaches.checks(cam)
    return keys.map { it.cue }
}

@Composable
fun ExerciseDetailScreen(
    exercise: Exercise,
    alternative: Exercise?,
    onBack: () -> Unit,
    inNextSession: Boolean,
    onToggleNext: () -> Unit,
    onOpenExercise: (Exercise) -> Unit,
    initialTab: DetailTab = DetailTab.HOW,
    listState: LazyListState = rememberLazyListState(),
    history: List<LogSession> = emptyList(),
    unit: WeightUnit = WeightUnit.KG,
    onLogNow: () -> Unit = {},
    zone: ZoneId = ZoneId.systemDefault(),
    /** Opens the camera coach; null for moves the coach doesn't support (no button then). */
    onCheckForm: (() -> Unit)? = null,
    /** The user's own form video (Settings → Form videos); null when that is off (nothing shows). */
    video: app.klabs.kinetry.ui.video.FormVideoUi? = null,
    /** Tests: open with a form-video sheet showing. */
    videoSheet: app.klabs.kinetry.ui.video.VideoSheet? = null,
    /** Tests: open the 3D view full screen (squat family, 3D downloaded). */
    h3dFullScreen: Boolean = false,
) {
    val c = Kt.colors
    val margin = screenMargin()
    var tab by rememberSaveable(exercise.id) { mutableStateOf(initialTab) }
    var playing by rememberSaveable(exercise.id) { mutableStateOf(true) }
    val anim = rememberGlyph(exercise)
    // The title row is item 1; once it has scrolled away, the bar shows the name instead.
    val titleGone by remember { derivedStateOf { listState.firstVisibleItemIndex >= 2 } }
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 } }
    KtScreen(
        topBar = { DetailTopBar(exercise, titleGone, scrolled, onBack) },
        stickyBar = { DetailBar(inNextSession, onToggleNext, onCheckForm) },
    ) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = stickyBarContentPadding()) {
            item {
              // Exercises with a 3D move (squats, lunges, push-ups, planks, curls and raises, walk, jog) can also show the
              // 3D person: a Drawing | 3D switch over this tile.
              app.klabs.kinetry.human3d.Human3dHeader(
                exercise.name, exercise.glyph.archetype,
                withoutWeight = exercise.equipment.any { it == app.klabs.kinetry.core.content.Equipment.DUMBBELL || it == app.klabs.kinetry.core.content.Equipment.KETTLEBELL || it == app.klabs.kinetry.core.content.Equipment.BARBELL },
                fullScreenOpen = h3dFullScreen,
                exerciseId = exercise.id,
                // Muscles mode's legend (M4): the exercise's own tags, in the app's plain names
                primaryMuscles = exercise.primaryMuscles.map { it to app.klabs.kinetry.ui.muscleLabel(it) },
                secondaryMuscles = exercise.secondaryMuscles.map { it to app.klabs.kinetry.ui.muscleLabel(it) },
              ) { tileModifier ->
                Box(tileModifier.padding(horizontal = margin).fillMaxWidth().aspectRatio(4f / 3f)) {
                    PoseGlyph(
                        anim,
                        Modifier.fillMaxSize(),
                        discipline = exercise.discipline,
                        motion = GlyphMotion.Loop(playing = playing, startPhase = 1.0 / anim.poses.size),
                        stroke = 5.dp,
                        showAngle = true,
                        padding = 20.dp,
                        // Less room over the head, so the figure fills more of the tile (M1 minor 15).
                        topPadding = 8.dp,
                        contentDescription = glyphDescription(exercise, anim),
                        // The pause button's 48dp disc, 8dp in from the corner, plus 8dp: the label keeps out.
                        avoidBottomEnd = if (Kt.reduceMotion) null else DpSize(64.dp, 64.dp),
                    )
                    if (!Kt.reduceMotion) {
                        KtIconButton(
                            if (playing) KtIcons.Pause else KtIcons.Play,
                            stringResource(if (playing) R.string.detail_pause else R.string.detail_play),
                            { playing = !playing },
                            Modifier.align(Alignment.BottomEnd).padding(8.dp),
                            background = c.surface,
                        )
                    }
                }
              }
            }
            item {
                Column(Modifier.padding(start = margin, end = margin, top = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(exercise.name, style = Kt.type.title, color = c.ink, modifier = Modifier.semantics { heading() })
                    exercise.sanskrit?.let { Text(it, style = Kt.type.bodyS, color = c.inkMuted) }
                    AnnotationText(measureLine(exercise))
                }
            }
            item {
                FlowRow(
                    Modifier.padding(start = margin, end = margin, top = 20.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Fact(stringResource(R.string.detail_fact_discipline)) { DisciplineTag(exercise.discipline) }
                    Fact(stringResource(R.string.detail_fact_equipment)) {
                        Text(exercise.equipment.map { equipmentLabel(it) }.joinToString(", "), style = Kt.type.bodyS, color = c.ink)
                    }
                    Fact(stringResource(R.string.detail_fact_works), Modifier.widthIn(max = 260.dp)) {
                        Text(exercise.primaryMuscles.map { muscleLabel(it) }.joinToString(", "), style = Kt.type.bodyS, color = c.ink)
                    }
                }
            }
            // A saved form video leads into the tabs; with none, a quiet "+ Add" row sits under the tab's
            // content (an optional third-party extra, not the page's lead: UI critique #17).
            if (video != null && video.id != null) {
                item {
                    app.klabs.kinetry.ui.video.FormVideoSection(
                        exercise.name, video, Modifier.padding(start = margin, end = margin, top = 24.dp), initialSheet = videoSheet,
                    )
                }
            }
            item {
                KtSegmented(
                    listOf(
                        DetailTab.HOW to stringResource(R.string.detail_tab_how),
                        DetailTab.CUES to stringResource(R.string.detail_tab_cues),
                        DetailTab.HISTORY to stringResource(R.string.detail_tab_history),
                    ),
                    tab, { tab = it },
                    Modifier.padding(start = margin, end = margin, top = 24.dp, bottom = 8.dp),
                    role = Role.Tab,
                )
            }
            when (tab) {
                DetailTab.HOW -> item { HowTab(exercise, alternative, onOpenExercise) }
                DetailTab.CUES -> item { CuesTab(exercise) }
                DetailTab.HISTORY -> item {
                    val recent = remember(history, exercise.id) { ProgressModel.exerciseHistory(history, exercise.id, n = Int.MAX_VALUE) }
                    if (recent.isEmpty()) {
                        // The sticky bar holds the one accent; this empty state's action stays outlined (B8, B10).
                        EmptyState(
                            Vignettes.rest, stringResource(R.string.detail_history_empty), Modifier.padding(horizontal = margin),
                            action = stringResource(R.string.detail_log_now), onAction = onLogNow,
                            actionStyle = KtButtonStyle.Outlined,
                        )
                    } else {
                        HistoryTab(recent, unit, zone, onLogNow)
                    }
                }
            }
            if (video != null && video.id == null) {
                item {
                    app.klabs.kinetry.ui.video.FormVideoSection(
                        exercise.name, video, Modifier.padding(start = margin - 8.dp, end = margin, top = 16.dp), initialSheet = videoSheet,
                    )
                }
            }
        }
    }
}

/**
 * A solid bar: back, then the discipline, which cross-fades to the exercise's name once the title
 * has scrolled away. A hairline appears under it while the content is scrolled.
 */
@Composable
private fun DetailTopBar(exercise: Exercise, titleGone: Boolean, scrolled: Boolean, onBack: () -> Unit) {
    val c = Kt.colors
    val reduce = Kt.reduceMotion
    Column(Modifier.fillMaxWidth().background(c.bg)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KtIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(DsR.string.common_back), onBack)
            Spacer(Modifier.width(4.dp))
            Crossfade(titleGone, Modifier.weight(1f), animationSpec = tween(if (reduce) 120 else 180), label = "bar-title") { gone ->
                if (gone) {
                    Text(exercise.name, style = Kt.type.titleS, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DisciplineMarker(exercise.discipline)
                        AnnotationText(disciplineLabel(exercise.discipline), maxLines = 1)
                    }
                }
            }
        }
        Hairline(color = if (scrolled) c.hairline else Color.Transparent)
    }
}

@Composable
private fun measureLine(e: Exercise): String {
    val level = levelLabel(e.level)
    val m = when (e.measure) {
        Measure.REPS -> stringResource(R.string.detail_measure_reps)
        Measure.TIME -> stringResource(R.string.detail_measure_hold, e.defaultHoldSec ?: 30)
    }
    val sides = if (e.sides) ANNOTATION_SEP + stringResource(R.string.detail_each_side) else ""
    return level + ANNOTATION_SEP + m + sides
}

/**
 * The sticky bar: one full-width action that works today, adding the move to the next-session
 * list (accent), or showing that it is already there (outlined, with a tick; tap to remove).
 */
@Composable
private fun DetailBar(added: Boolean, onToggle: () -> Unit, onCheckForm: (() -> Unit)?) {
    val c = Kt.colors
    val margin = screenMargin()
    val stacked = largeText()
    Column(Modifier.fillMaxWidth().background(c.bg)) {
        Hairline()
        // Beside Check form the row is too narrow for "+ Add to my next workout" on one line, and a
        // wrapped label leaves its icon floating (minor 15): there the words go alone.
        val shared = onCheckForm != null && !stacked
        val addNext: @Composable (Modifier) -> Unit = { m ->
            if (added) {
                val remove = stringResource(R.string.next_remove)
                KtButton(
                    stringResource(R.string.next_added), onToggle,
                    m.semantics { stateDescription = remove },
                    style = KtButtonStyle.Outlined, icon = if (shared) null else Icons.Filled.Check, tall = true,
                )
            } else {
                KtButton(stringResource(R.string.next_add), onToggle, m, icon = if (shared) null else Icons.Filled.Add, tall = true)
            }
        }
        val checkForm: @Composable (Modifier) -> Unit = { m ->
            if (onCheckForm != null) {
                KtButton(stringResource(R.string.detail_check_form), onCheckForm, m, style = KtButtonStyle.Outlined, icon = KtIcons.Camera, tall = true)
            }
        }
        val pad = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .navigationBarsPadding()
            .padding(horizontal = margin, vertical = 8.dp)
        when {
            onCheckForm == null -> Box(pad, contentAlignment = Alignment.Center) { addNext(Modifier.fillMaxWidth()) }
            stacked -> Column(pad, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                addNext(Modifier.fillMaxWidth())
                checkForm(Modifier.fillMaxWidth())
            }
            // B8: outlined Check form, then the accent Add.
            else -> Row(pad, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                checkForm(Modifier)
                addNext(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HowTab(e: Exercise, alternative: Exercise?, onOpen: (Exercise) -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    Column(Modifier.padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        e.steps.forEachIndexed { i, step ->
            Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("%02d".format(i + 1), style = Kt.type.annotation.copy(fontSize = Kt.type.bodyS.fontSize, lineHeight = Kt.type.body.lineHeight), color = c.inkMuted)
                Text(step, style = Kt.type.body, color = c.ink, modifier = Modifier.weight(1f))
            }
        }
        e.breath?.let { breath ->
            Spacer(Modifier.height(4.dp))
            SectionHeader(stringResource(R.string.detail_breath))
            Text(breath, style = Kt.type.body, color = c.ink)
        }
        if (e.mistakes.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            SectionHeader(stringResource(R.string.detail_mistakes))
            e.mistakes.forEach { MarkLine(it, crossed = true) }
        }
        if (e.modifications.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            SectionHeader(stringResource(R.string.detail_modifications))
            e.modifications.forEach { MarkLine(it, crossed = false) }
        }
        if (alternative != null) {
            Spacer(Modifier.height(4.dp))
            SectionHeader(stringResource(R.string.detail_alternative))
            ExerciseRow(alternative) { onOpen(alternative) }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(KtShape.control)
                .border(1.dp, c.outline, KtShape.control)
                .padding(14.dp)
                .semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Filled.Info, null, tint = c.ink, modifier = Modifier.size(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AnnotationText(stringResource(R.string.detail_safety))
                Text(e.safety, style = Kt.type.bodyS, color = c.ink)
            }
        }
    }
}

/** A line with a drawn mark: a small cross for mistakes, an open tick for alternatives. */
@Composable
private fun MarkLine(text: String, crossed: Boolean) {
    val c = Kt.colors
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(12.dp)
                .drawBehind {
                    val w = 1.5.dp.toPx()
                    if (crossed) {
                        drawLine(c.inkMuted, Offset(0f, 0f), Offset(size.width, size.height), strokeWidth = w)
                        drawLine(c.inkMuted, Offset(size.width, 0f), Offset(0f, size.height), strokeWidth = w)
                    } else {
                        drawLine(c.inkMuted, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = w)
                        drawLine(c.inkMuted, Offset(size.width * 0.6f, size.height * 0.15f), Offset(size.width, size.height / 2), strokeWidth = w)
                        drawLine(c.inkMuted, Offset(size.width * 0.6f, size.height * 0.85f), Offset(size.width, size.height / 2), strokeWidth = w)
                    }
                },
        )
        Text(text, style = Kt.type.body, color = c.ink, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CuesTab(e: Exercise) {
    val c = Kt.colors
    val margin = screenMargin()
    val checks = app.klabs.kinetry.ui.camera.cameraCheckWords(e)
    Column(Modifier.padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        e.cues.forEach { cue ->
            // The plumb rule runs the card's full height, inset from the corners.
            val rule = c.of(e.discipline).line
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(KtShape.control)
                    .background(c.surface)
                    .drawBehind {
                        val w = 3.dp.toPx()
                        val x = 12.dp.toPx() + w / 2
                        val inset = 10.dp.toPx()
                        drawLine(rule, Offset(x, inset), Offset(x, size.height - inset), strokeWidth = w, cap = StrokeCap.Round)
                    }
                    .padding(start = 28.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)
                    .semantics(mergeDescendants = true) {},
            ) {
                Text(cue, style = Kt.type.titleS, color = c.ink)
            }
        }
        if (checks.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SectionHeader(stringResource(R.string.detail_camera_checks))
            checks.forEach { cue ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(KtShape.control)
                        .border(1.dp, c.hairline, KtShape.control)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(KtIcons.Camera, null, tint = c.ink, modifier = Modifier.size(22.dp))
                    Text(cue, style = Kt.type.titleS, color = c.ink, modifier = Modifier.weight(1f))
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.detail_no_camera), style = Kt.type.bodyS, color = c.inkMuted)
        }
        Spacer(Modifier.width(1.dp))
    }
}


/** How many sessions the History tab shows before "View all". */
private const val HISTORY_SHOWN = 6

/**
 * The History tab (B8). The headline is the latest session's number, labelled LATEST, with the best
 * of the shown sessions beside it (the best row is circled), one sentence that interprets them, the
 * sparkline, then each session. "View all" opens the rest in place.
 */
@Composable
private fun HistoryTab(all: List<LogSession>, unit: WeightUnit, zone: ZoneId, onLogNow: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val recent = all.take(HISTORY_SHOWN)
    // One metric for every point, so e1RM (kg) and reps are never drawn on one line.
    val kind = remember(recent) { ProgressModel.metricOf(recent) }
    val metric = when (kind) {
        ProgressModel.Metric.E1RM -> stringResource(R.string.detail_metric_e1rm)
        ProgressModel.Metric.HOLD -> stringResource(R.string.pr_hold)
        ProgressModel.Metric.TIME -> stringResource(R.string.detail_metric_time)
        ProgressModel.Metric.REPS -> stringResource(R.string.pr_reps)
    }
    val weighted = kind == ProgressModel.Metric.E1RM
    val timed = kind == ProgressModel.Metric.HOLD || kind == ProgressModel.Metric.TIME
    @Composable
    fun shown(v: Double): String = when {
        weighted -> app.klabs.kinetry.ui.estimateText(v, unit)
        timed -> app.klabs.kinetry.ui.player.clock(v.toLong() * 1000)
        else -> v.toInt().toString()
    }
    // Newest first, as listed. Values stay in kg (or seconds, reps) until shown.
    val bests = remember(recent, kind) { recent.map { ProgressModel.bestOf(it.sets, kind) } }
    val latest = bests.firstOrNull()
    val bestIndex = bests.indices.filter { bests[it] != null }.maxByOrNull { bests[it]!! }
    val best = bestIndex?.let { bests[it] }
    val oldest = bests.lastOrNull { it != null }
    val values = bests.asReversed().mapNotNull { v -> v?.let { if (weighted) Units.fromKg(it, unit) else it } }
    val description = stringResource(
        R.string.a11y_sparkline, metric, values.size,
        oldest?.let { shown(it) }.orEmpty(), latest?.let { shown(it) }.orEmpty(),
    )
    // Within half a step (0.5 kg, 1 lb, 1 s, 1 rep) counts as the same.
    val step = if (weighted) (if (unit == WeightUnit.KG) 0.5 else Units.toKg(1.0, unit)) else 1.0
    val insight = when {
        latest == null || best == null -> null
        recent.size == 1 -> stringResource(R.string.detail_insight_first)
        latest >= best - step / 2 -> pluralStringResource(R.plurals.detail_insight_best, recent.size, recent.size)
        oldest != null && latest - oldest >= step -> stringResource(
            R.string.detail_insight_below_up, shown(best - latest), shortDate(recent[bestIndex].date(zone)), shown(latest - oldest), recent.size,
        )
        else -> stringResource(R.string.detail_insight_below, shown(best - latest), shortDate(recent[bestIndex].date(zone)))
    }
    Column(Modifier.padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().clip(KtShape.card).background(c.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AnnotationText(stringResource(R.string.detail_last_n, recent.size) + ANNOTATION_SEP + metric)
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    AnnotationText(stringResource(R.string.detail_latest))
                    Text(latest?.let { shown(it) }.orEmpty(), style = Kt.type.numeralM, color = c.ink)
                }
                if (best != null && bestIndex != 0) {
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        AnnotationText(stringResource(R.string.detail_best))
                        Text(shown(best), style = Kt.type.title, color = c.ink, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            Sparkline(values.map { it.toFloat() }, description, Modifier.fillMaxWidth().height(56.dp), dot = c.ink)
            if (insight != null) Text(insight, style = Kt.type.body, color = c.ink)
        }
        val list = if (expanded) all else recent
        list.forEachIndexed { i, s ->
            val value = ProgressModel.bestOf(s.sets, kind)
            val setsText = s.sets.sortedBy { it.setIndex }.joinToString("  ") { set ->
                when {
                    set.weightKg != null && set.reps != null -> app.klabs.kinetry.ui.weightNumber(set.weightKg!!, unit) + "×" + set.reps
                    set.holdSec != null -> app.klabs.kinetry.ui.player.clock(set.holdSec!! * 1000L)
                    set.durationSec != null -> app.klabs.kinetry.ui.player.clock(set.durationSec!! * 1000L)
                    else -> (set.reps ?: 0).toString()
                }
            }
            val isBest = i == bestIndex && recent.size > 1
            val bestSpoken = if (isBest) stringResource(R.string.detail_best) else ""
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics(mergeDescendants = true) { if (isBest) stateDescription = bestSpoken },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    AnnotationText(shortDate(s.date(zone)))
                    Text(setsText, style = Kt.type.bodyS, color = c.ink)
                }
                if (value != null) {
                    // The best of the shown sessions gets the hand-drawn ring, in ink: the accent stays on the bar.
                    if (isBest) PrStamp(shown(value), Kt.type.titleS, animate = false, color = c.ink)
                    else Text(shown(value), style = Kt.type.titleS, color = c.ink)
                }
            }
            Hairline()
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            KtButton(stringResource(R.string.detail_log_now), onLogNow, style = KtButtonStyle.Outlined, icon = KtIcons.Play)
            if (all.size > HISTORY_SHOWN) {
                KtButton(
                    if (expanded) stringResource(R.string.detail_show_fewer) else stringResource(R.string.detail_view_all, all.size),
                    { expanded = !expanded }, style = KtButtonStyle.Ghost,
                )
            }
        }
    }
}
