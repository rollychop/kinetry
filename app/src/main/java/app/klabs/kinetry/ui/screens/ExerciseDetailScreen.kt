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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.coach.CueKey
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
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTabs
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.levelLabel
import app.klabs.kinetry.ui.muscleLabel
import app.klabs.kinetry.ui.disciplineLabel
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

enum class DetailTab { HOW, CUES, HISTORY }

/** What the camera coach checks for this exercise, in the coach's own words. */
fun cameraChecks(e: Exercise): List<String> {
    val cam = e.camera ?: return emptyList()
    if (cam.targets.isNotEmpty()) return cam.targets.flatMap { listOf(it.cueIfLow, it.cueIfHigh) }.distinct()
    val keys = when (cam.id) {
        "squat" -> listOf(CueKey.GO_LOWER, CueKey.STAND_TALL, CueKey.CHEST_UP, CueKey.HEELS_DOWN, CueKey.SLOW_DOWN)
        "push_up" -> listOf(CueKey.HIPS_SAG, CueKey.HIPS_HIGH, CueKey.CHEST_LOWER, CueKey.STRAIGHTEN_ARMS, CueKey.SLOW_DOWN)
        "lunge" -> listOf(CueKey.GO_LOWER, CueKey.STAND_TALL, CueKey.STAY_TALL, CueKey.BACK_KNEE_LOWER, CueKey.LONGER_STEP)
        "glute_bridge" -> listOf(CueKey.DONT_ARCH, CueKey.HIPS_HIGHER, CueKey.FEET_FURTHER, CueKey.HEELS_CLOSER)
        "jumping_jack" -> if (cam.variant == "arms_only") listOf(CueKey.HANDS_OVERHEAD, CueKey.SLOW_DOWN)
        else listOf(CueKey.HANDS_OVERHEAD, CueKey.FEET_WIDER, CueKey.SLOW_DOWN)
        "plank" -> if (cam.variant == "high") listOf(CueKey.HIPS_SAG, CueKey.HIPS_HIGH, CueKey.STRAIGHTEN_ARMS)
        else listOf(CueKey.HIPS_SAG, CueKey.HIPS_HIGH, CueKey.STACK_SHOULDERS)
        else -> emptyList()
    }
    return keys.map { it.text }
}

@Composable
fun ExerciseDetailScreen(
    exercise: Exercise,
    alternative: Exercise?,
    onBack: () -> Unit,
    onCheckForm: () -> Unit,
    onAddToWorkout: () -> Unit,
    onOpenExercise: (Exercise) -> Unit,
    initialTab: DetailTab = DetailTab.HOW,
) {
    val c = Kt.colors
    val margin = screenMargin()
    var tab by rememberSaveable(exercise.id) { mutableStateOf(initialTab) }
    var playing by rememberSaveable(exercise.id) { mutableStateOf(true) }
    val anim = rememberGlyph(exercise)
    KtScreen(
        topBar = {
            KtTopBar(onBack = onBack, annotation = disciplineLabel(exercise.discipline) + " · " + levelLabel(exercise.level))
        },
        bottomBar = { DetailBar(exercise, onCheckForm, onAddToWorkout) },
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Box(Modifier.padding(horizontal = margin).fillMaxWidth().aspectRatio(4f / 3f)) {
                    PoseGlyph(
                        anim,
                        Modifier.fillMaxSize(),
                        discipline = exercise.discipline,
                        motion = GlyphMotion.Loop(playing = playing, startPhase = 1.0 / anim.poses.size),
                        stroke = 5.dp,
                        showAngle = true,
                        padding = 24.dp,
                        contentDescription = glyphDescription(exercise, anim),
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
            item {
                KtTabs(
                    listOf(
                        DetailTab.HOW to stringResource(R.string.detail_tab_how),
                        DetailTab.CUES to stringResource(R.string.detail_tab_cues),
                        DetailTab.HISTORY to stringResource(R.string.detail_tab_history),
                    ),
                    tab, { tab = it },
                    Modifier.padding(start = margin, end = margin, top = 24.dp, bottom = 8.dp),
                )
            }
            when (tab) {
                DetailTab.HOW -> item { HowTab(exercise, alternative, onOpenExercise) }
                DetailTab.CUES -> item { CuesTab(exercise) }
                DetailTab.HISTORY -> item {
                    EmptyState(Vignettes.rest, stringResource(R.string.detail_history_empty), Modifier.padding(horizontal = margin))
                }
            }
        }
    }
}

@Composable
private fun measureLine(e: Exercise): String {
    val level = levelLabel(e.level)
    val m = when (e.measure) {
        Measure.REPS -> stringResource(R.string.detail_measure_reps)
        Measure.TIME -> stringResource(R.string.detail_measure_hold, e.defaultHoldSec ?: 30)
    }
    val sides = if (e.sides) " · " + stringResource(R.string.detail_each_side) else ""
    return "$level · $m$sides"
}

@Composable
private fun DetailBar(e: Exercise, onCheckForm: () -> Unit, onAdd: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    Column(Modifier.fillMaxWidth().background(c.bg)) {
        Hairline()
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .navigationBarsPadding()
                .padding(horizontal = margin, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (e.hasCamera) {
                KtButton(stringResource(R.string.detail_check_form), onCheckForm, Modifier.weight(1f), style = KtButtonStyle.Outlined, icon = KtIcons.Camera, tall = true)
            }
            KtButton(stringResource(R.string.detail_add_to_workout), onAdd, Modifier.weight(1f), tall = true)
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
    val checks = cameraChecks(e)
    Column(Modifier.padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        e.cues.forEach { cue ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(KtShape.control)
                    .background(c.surface)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(width = 3.dp, height = 20.dp).background(c.of(e.discipline).line))
                Text(cue, style = Kt.type.titleS, color = c.ink, modifier = Modifier.weight(1f))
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
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(cue, style = Kt.type.titleS, color = c.ink)
                        AnnotationText(stringResource(R.string.detail_camera_checks_this))
                    }
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.detail_no_camera), style = Kt.type.bodyS, color = c.inkMuted)
        }
        Spacer(Modifier.width(1.dp))
    }
}
