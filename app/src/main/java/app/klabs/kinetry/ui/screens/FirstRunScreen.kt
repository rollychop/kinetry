package app.klabs.kinetry.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.navigationBarsPadding
import app.klabs.kinetry.ui.kit.stickyBarPadding
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.designsystem.R as DsR
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.training.TrainingDays
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.Experience
import app.klabs.kinetry.ui.DisciplineOrder
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.glyph.ruledPlate
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Hairline
import androidx.compose.foundation.layout.aspectRatio
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSegmented
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.StepTicks
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.camera.PlacementDiagram
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.forScript
import app.klabs.kinetry.ui.theme.KtMotion
import app.klabs.kinetry.ui.theme.KtShape

/**
 * First run: a welcome and three skippable steps (what you practise; experience, units and days;
 * the camera coach and safety). Never asks for the camera permission.
 */
@Composable
fun FirstRunScreen(
    settings: AppSettings,
    onFinish: (AppSettings) -> Unit,
    initialStep: Int = 0,
) {
    var step by rememberSaveable { mutableIntStateOf(initialStep) }
    var picked by rememberSaveable { mutableStateOf(settings.disciplines.map { it.name }) }
    var experience by rememberSaveable { mutableStateOf(settings.experience) }
    var unit by rememberSaveable { mutableStateOf(settings.unit) }
    var days by rememberSaveable { mutableIntStateOf(if (settings.preferredDaysMask != 0) settings.preferredDaysMask else TrainingDays.defaultFor(3).mask) }
    fun result() = settings.copy(
        onboarded = true,
        disciplines = picked.mapNotNull { n -> Discipline.entries.firstOrNull { it.name == n } }.toSet(),
        experience = experience,
        unit = unit,
        plateIncrement = if (unit == settings.unit) settings.plateIncrement else if (unit == WeightUnit.LB) 5.0 else 2.5,
        preferredDaysMask = days,
    )
    val finish = { onFinish(result()) }
    val reduce = Kt.reduceMotion
    AnimatedContent(
        step,
        transitionSpec = {
            fadeIn(tween(if (reduce) 120 else 210, easing = KtMotion.standard)) togetherWith fadeOut(tween(if (reduce) 120 else 90))
        },
        label = "first-run",
    ) { s ->
        when (s) {
            0 -> Welcome(onStart = { step = 1 }, onSkip = finish)
            else -> StepFrame(
                step = s,
                onBack = { step = s - 1 },
                onSkip = finish,
                next = if (s == 3) stringResource(R.string.common_got_it) else stringResource(R.string.common_next),
                onNext = {
                    if (s == 3) {
                        finish()
                    } else {
                        step = s + 1
                    }
                },
            ) {
                when (s) {
                    1 -> PractiseStep(picked) { d -> picked = if (d.name in picked) picked - d.name else picked + d.name }
                    2 -> BasicsStep(experience, { experience = it }, unit, { unit = it }, days, { days = it })
                    else -> CameraStep()
                }
            }
        }
    }
}

@Composable
private fun Welcome(onStart: () -> Unit, onSkip: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    KtScreen(
        topBar = {
            Row(Modifier.fillMaxWidth().padding(start = margin, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                KtButton(stringResource(R.string.common_skip), onSkip, style = KtButtonStyle.Ghost)
            }
        },
        stickyBar = {
            Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 12.dp)) {
                KtButton(stringResource(R.string.welcome_start), onStart, Modifier.fillMaxWidth(), tall = true)
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            // The figure and words sit in the middle of the screen, not at the top with a gap below.
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).stickyBarPadding(),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                PoseGlyph(
                    Vignettes.welcome,
                    Modifier.fillMaxWidth().aspectRatio(4f / 3f),
                    discipline = Discipline.STRENGTH,
                    motion = GlyphMotion.Loop(),
                    stroke = 5.dp,
                    showAngle = true,
                    padding = 24.dp,
                    contentDescription = stringResource(R.string.a11y_welcome_glyph),
                )
                Text(stringResource(R.string.app_name), style = Kt.type.displayS, color = c.ink, modifier = Modifier.padding(top = 8.dp))
                AnnotationText(stringResource(R.string.welcome_kicker))
                Text(stringResource(R.string.welcome_body), style = Kt.type.body, color = c.ink)
            }
        }
    }
}

@Composable
private fun StepFrame(
    step: Int,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    next: String,
    onNext: () -> Unit,
    content: @Composable () -> Unit,
) {
    val margin = screenMargin()
    KtScreen(
        topBar = {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                KtIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(DsR.string.common_back), onBack)
                Spacer(Modifier.width(4.dp))
                StepTicks(step - 1, 3)
                Spacer(Modifier.width(10.dp))
                AnnotationText(stringResource(R.string.first_run_step, step, 3), Modifier.weight(1f))
                KtButton(stringResource(R.string.common_skip), onSkip, style = KtButtonStyle.Ghost)
            }
        },
        stickyBar = {
            Column(Modifier.fillMaxWidth().background(Kt.colors.bg)) {
                Hairline()
                Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 12.dp)) {
                    KtButton(next, onNext, Modifier.fillMaxWidth(), tall = true)
                }
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = margin, end = margin, top = 8.dp).stickyBarPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { content() }
    }
}

@Composable
private fun PractiseStep(picked: List<String>, onToggle: (Discipline) -> Unit) {
    Headline(stringResource(R.string.first_run_practise_title))
    Text(stringResource(R.string.first_run_practise_body), style = Kt.type.body, color = Kt.colors.inkMuted)
    if (largeText()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DisciplineOrder.forEach { d -> DisciplineRowTile(d, selected = d.name in picked) { onToggle(d) } }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DisciplineOrder.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { d -> DisciplineTile(d, Modifier.weight(1f), selected = d.name in picked) { onToggle(d) } }
                }
            }
        }
    }
}

@Composable
private fun BasicsStep(
    experience: Experience, onExperience: (Experience) -> Unit,
    unit: WeightUnit, onUnit: (WeightUnit) -> Unit,
    days: Int, onDays: (Int) -> Unit,
) {
    Headline(stringResource(R.string.first_run_basics_title))
    SectionHeader(stringResource(R.string.first_run_experience))
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Triple(Experience.NEW, R.string.experience_new, R.string.experience_new_sub),
            Triple(Experience.SOME, R.string.experience_some, R.string.experience_some_sub),
            Triple(Experience.REGULAR, R.string.experience_regular, R.string.experience_regular_sub),
        ).forEach { (value, title, sub) -> OptionCard(stringResource(title), stringResource(sub), experience == value) { onExperience(value) } }
    }
    val units = listOf(WeightUnit.KG to stringResource(R.string.unit_kg), WeightUnit.LB to stringResource(R.string.unit_lb))
    if (largeText()) {
        SectionHeader(stringResource(R.string.settings_units))
        KtSegmented(units, unit, onUnit)
    } else {
        // At 1.0x the units sit beside their label, so the week's day toggles stay above the Next bar.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AnnotationText(stringResource(R.string.settings_units), Modifier.weight(1f).semantics { heading() })
            KtSegmented(units, unit, onUnit, Modifier.width(184.dp))
        }
    }
    SectionHeader(stringResource(R.string.first_run_days))
    WeekdayToggles(days, onDays)
    Text(stringResource(R.string.first_run_days_note), style = Kt.type.bodyS, color = Kt.colors.inkMuted)
}

/** A selectable card with a drawn radio mark (ring, then ring + dot), title and one line. */
@Composable
private fun OptionCard(title: String, sub: String, selected: Boolean, onClick: () -> Unit) {
    val c = Kt.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .focusRing(KtShape.control)
            .clip(KtShape.control)
            .background(c.surface)
            .then(if (selected) Modifier.border(2.dp, c.ink, KtShape.control) else Modifier.border(1.dp, c.hairline, KtShape.control))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (selected) c.ink else c.outline, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(c.ink))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Kt.type.titleS, color = c.ink)
            Text(sub, style = Kt.type.bodyS, color = c.inkMuted)
        }
    }
}

@Composable
private fun CameraStep() {
    val c = Kt.colors
    Headline(stringResource(R.string.first_run_camera_title))
    SetupDiagram(Modifier.fillMaxWidth())
    Text(stringResource(R.string.first_run_camera_body), style = Kt.type.body, color = c.ink)
    Row(
        Modifier.clip(KtShape.control).background(c.surfaceSunk).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(app.klabs.kinetry.ui.kit.KtIcons.Camera, null, tint = c.ink, modifier = Modifier.size(18.dp))
        AnnotationText(stringResource(R.string.camera_stays_on_phone), color = c.ink)
    }
    Text(stringResource(R.string.first_run_camera_permission), style = Kt.type.bodyS, color = c.inkMuted)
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
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AnnotationText(stringResource(R.string.settings_safety_title))
            Text(stringResource(R.string.safety_note), style = Kt.type.bodyS, color = c.ink)
        }
    }
}

/**
 * The setup diagram: the same top-down plan as the camera explainer (phone, ≈ 2 m, footprints facing
 * along the phone's plane), so the two never disagree (UI recheck minor 5), with the hip-height note
 * the plan can't show from above.
 */
@Composable
fun SetupDiagram(modifier: Modifier = Modifier) {
    val c = Kt.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PlacementDiagram(SIDE_ON_SQUAT, Modifier.fillMaxWidth().height(180.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // A level mark: the phone's height, as a short rule with a tick.
            Canvas(Modifier.size(18.dp)) {
                val y = size.height / 2
                drawLine(c.inkMuted, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx())
                drawLine(c.inkMuted, Offset(size.width / 2, y - 5.dp.toPx()), Offset(size.width / 2, y + 5.dp.toPx()), strokeWidth = 1.5.dp.toPx())
            }
            AnnotationText(stringResource(R.string.setup_hip_note))
        }
    }
}

/** A side-on rep coach, for the first-run plan. */
private val SIDE_ON_SQUAT = app.klabs.kinetry.core.content.CameraSpec(
    id = "squat",
    kind = app.klabs.kinetry.core.content.CameraKind.REPS,
    view = app.klabs.kinetry.core.content.CameraView.SIDE,
)
