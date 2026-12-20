package app.klabs.kinetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.ui.DisciplineOrder
import app.klabs.kinetry.ui.SessionInfo
import app.klabs.kinetry.ui.SessionMath
import app.klabs.kinetry.ui.TodayState
import app.klabs.kinetry.ui.WeekDay
import app.klabs.kinetry.ui.disciplineLabel
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.glyph.rememberGlyph
import app.klabs.kinetry.ui.kit.AngleArc
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.DisciplineMarker
import app.klabs.kinetry.ui.kit.DisciplineTag
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.PlumbCard
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.disciplinePattern
import app.klabs.kinetry.ui.kit.drawMarker
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.regionLabel
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** "SUN 20 DEC" in the current locale. */
@Composable
fun shortDate(date: LocalDate): String {
    val locale = Locale.getDefault()
    return date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))
}

/** The headline for a session ("Legs + core", "Standing foundations"). */
@Composable
fun sessionHeadline(info: SessionInfo): String {
    val names = app.klabs.kinetry.core.content.BodyRegion.entries.associateWith { regionLabel(it) }
    val full = stringResource(R.string.session_full_body)
    return SessionMath.headline(info, { names.getValue(it) }, full)
}

@Composable
fun TodayScreen(
    state: TodayState,
    week: List<WeekDay>,
    today: LocalDate,
    onStartSession: (SessionInfo) -> Unit,
    onQuickStart: (Discipline) -> Unit,
    onFormCheck: () -> Unit,
    onOpenPlan: (String) -> Unit,
    onSettings: () -> Unit,
) {
    val margin = screenMargin()
    val info = state.session
    val context = when (state) {
        is TodayState.PlanSession -> stringResource(R.string.today_context_week, state.week, info.program.name)
        is TodayState.PlanRest -> stringResource(R.string.today_context_rest, state.week, info.program.name)
        is TodayState.PlanUpcoming -> stringResource(R.string.today_context_upcoming, shortDate(state.start))
        is TodayState.Suggested -> stringResource(R.string.today_context_suggested)
    }
    KtScreen(
        navBarInset = false,
        topBar = {
            KtTopBar(annotation = "${shortDate(today)} · $context") {
                KtIconButton(Icons.Filled.Settings, stringResource(R.string.settings_title), onSettings)
            }
        },
    ) {
        LazyColumn(
            Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = margin, end = margin, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state is TodayState.PlanRest) {
                        Headline(stringResource(R.string.today_rest_headline))
                        Text(
                            stringResource(R.string.today_rest_body, sessionHeadline(info), shortDate(state.nextDate)),
                            style = Kt.type.body, color = Kt.colors.inkMuted,
                        )
                    } else {
                        Headline(sessionHeadline(info))
                        Text(info.program.name + " · " + info.day.name, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
                    }
                }
            }
            item { SessionCard(state, onStartSession) }
            item { Spacer(Modifier.height(20.dp)) }
            item { WeekStrip(week, plan = state !is TodayState.Suggested) }
            if (state is TodayState.PlanSession || state is TodayState.PlanRest) {
                val (w, ws) = when (state) {
                    is TodayState.PlanSession -> state.week to state.weeks
                    is TodayState.PlanRest -> state.week to state.weeks
                    else -> 1 to 1
                }
                item { PlanProgressCard(info, w, ws) { onOpenPlan(info.program.id) } }
            }
            item { Spacer(Modifier.height(20.dp)) }
            item { SectionHeader(stringResource(R.string.today_quick_start)) }
            item { QuickStart(onQuickStart) }
            item { Spacer(Modifier.height(20.dp)) }
            item { FormCheckCard(onFormCheck) }
        }
    }
}

@Composable
private fun SessionCard(state: TodayState, onStart: (SessionInfo) -> Unit) {
    val info = state.session
    val c = Kt.colors
    val first = info.disciplines.firstOrNull() ?: Discipline.STRENGTH
    val big = largeText()
    val caption = when (state) {
        is TodayState.PlanSession -> stringResource(R.string.today_card_session, state.number, info.day.name)
        is TodayState.PlanRest -> stringResource(R.string.today_card_next, shortDate(state.nextDate))
        is TodayState.PlanUpcoming -> stringResource(R.string.today_card_next, shortDate(state.start))
        is TodayState.Suggested -> stringResource(R.string.today_card_from, info.program.name)
    }
    PlumbCard(rule = c.of(first).line) {
        AnnotationText(caption, maxLines = 2)
        Spacer(Modifier.height(12.dp))
        val glyph: @Composable () -> Unit = {
            info.first?.let { ex ->
                PoseGlyph(
                    rememberGlyph(ex),
                    Modifier.size(if (big) 96.dp else 120.dp),
                    discipline = ex.discipline,
                    motion = GlyphMotion.Still(1),
                )
            }
        }
        val facts: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val minutes = info.minutes
                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Text("$minutes", style = Kt.type.numeralM, color = c.ink)
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.unit_min), style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.padding(bottom = 4.dp))
                }
                AnnotationText(pluralStringResource(R.plurals.exercise_count, info.lines.size, info.lines.size))
                info.disciplines.forEach { DisciplineTag(it) }
            }
        }
        if (big) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { glyph(); facts() }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { glyph(); facts() }
        }
        Spacer(Modifier.height(16.dp))
        KtButton(
            stringResource(R.string.today_start_session),
            { onStart(info) },
            Modifier.fillMaxWidth(),
            tall = true,
        )
    }
}

/**
 * Seven days, Monday first. Planned days show a hollow marker; past planned days a hollow hairline
 * tick (never red, no streak count); today hangs on the plumb line.
 */
@Composable
private fun WeekStrip(days: List<WeekDay>, plan: Boolean) {
    val c = Kt.colors
    val planned = days.count { it.planned != null }
    val locale = Locale.getDefault()
    SectionHeader(
        stringResource(R.string.today_this_week),
        trailing = if (plan) pluralStringResource(R.plurals.today_planned, planned, planned) else null,
    )
    Spacer(Modifier.height(8.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(KtShape.card)
            .background(c.surface)
            .padding(horizontal = 6.dp, vertical = 12.dp),
    ) {
        days.forEach { d ->
            val dayName = d.date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
            val letter = d.date.dayOfWeek.getDisplayName(TextStyle.NARROW, locale)
            val status = when {
                d.planned != null && d.isPast -> stringResource(R.string.a11y_day_was_planned, disciplineLabel(d.planned))
                d.planned != null -> stringResource(R.string.a11y_day_planned, disciplineLabel(d.planned))
                else -> stringResource(R.string.a11y_day_free)
            }
            val todayLabel = stringResource(R.string.a11y_today)
            Column(
                Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) {
                        contentDescription = listOfNotNull(if (d.isToday) todayLabel else null, "$dayName ${d.date.dayOfMonth}", status).joinToString(", ")
                    }
                    .drawBehind {
                        if (d.isToday) {
                            val x = size.width / 2
                            drawLine(c.ink, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val bg = if (d.isToday) c.ink else c.surface
                AnnotationText(
                    letter,
                    color = if (d.isToday) c.surface else c.inkMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.background(bg).padding(horizontal = 4.dp, vertical = 1.dp),
                )
                Text(
                    "${d.date.dayOfMonth}",
                    style = if (d.isToday) Kt.type.titleS else Kt.type.bodyS,
                    color = if (d.isPast) c.inkMuted else c.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.background(c.surface).padding(horizontal = 2.dp),
                )
                Box(Modifier.size(16.dp).background(c.surface), contentAlignment = Alignment.Center) {
                    val p = d.planned
                    if (p != null) {
                        if (d.isPast) {
                            androidx.compose.foundation.Canvas(Modifier.size(12.dp)) {
                                val w = 1.5.dp.toPx()
                                drawLine(c.outline, Offset(size.width * 0.15f, size.height * 0.55f), Offset(size.width * 0.42f, size.height * 0.8f), strokeWidth = w)
                                drawLine(c.outline, Offset(size.width * 0.42f, size.height * 0.8f), Offset(size.width * 0.88f, size.height * 0.2f), strokeWidth = w)
                            }
                        } else {
                            androidx.compose.foundation.Canvas(Modifier.size(12.dp)) {
                                drawMarker(p, c.of(p).line, center, 10.dp.toPx(), filled = false)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanProgressCard(info: SessionInfo, week: Int, weeks: Int, onOpen: () -> Unit) {
    val c = Kt.colors
    val rule = c.of(info.program.disciplines.firstOrNull() ?: Discipline.STRENGTH).line
    PlumbCard(rule = rule, onClick = onOpen, onClickLabel = stringResource(R.string.today_open_plan)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AngleArc((week - 1).toFloat() / weeks, Modifier.size(64.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AnnotationText(stringResource(R.string.plan_week_of, week, weeks))
                Text(info.program.name, style = Kt.type.titleS, color = c.ink)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.inkMuted)
        }
    }
}

@Composable
private fun QuickStart(onPick: (Discipline) -> Unit) {
    if (largeText()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DisciplineOrder.forEach { DisciplineRowTile(it) { onPick(it) } }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DisciplineOrder.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { d -> DisciplineTile(d, Modifier.weight(1f)) { onPick(d) } }
                }
            }
        }
    }
}

/** A discipline tile: container fill with the discipline's pattern, a figure, marker and label. */
@Composable
fun DisciplineTile(
    d: Discipline,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    onClick: () -> Unit,
) {
    val c = Kt.colors
    val dc = c.of(d)
    val (anim, frame) = Vignettes.forDiscipline(d)
    Column(
        modifier
            .focusRing(KtShape.card)
            .clip(KtShape.card)
            .background(dc.container)
            .then(
                if (selected != null) {
                    Modifier.androidxToggle(selected, onClick)
                } else Modifier.clickable(role = Role.Button, onClick = onClick),
            )
            .then(if (selected == true) Modifier.drawBehind {
                drawRoundRect(dc.onContainer, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()), cornerRadius = androidx.compose.ui.geometry.CornerRadius(20.dp.toPx()))
            } else Modifier)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(84.dp)
                .clip(KtShape.plate)
                .disciplinePattern(d, dc.line.copy(alpha = 0.22f)),
        ) {
            PoseGlyph(
                anim, Modifier.fillMaxWidth().height(84.dp), motion = GlyphMotion.Still(frame),
                tile = null, grid = false, ink = dc.onContainer, working = dc.line, padding = 8.dp,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DisciplineMarker(d, color = dc.onContainer)
            Text(disciplineLabel(d), style = Kt.type.titleS, color = dc.onContainer, modifier = Modifier.weight(1f))
            if (selected == true) {
                Icon(androidx.compose.material.icons.Icons.Filled.Check, null, tint = dc.onContainer, modifier = Modifier.size(20.dp))
            }
        }
    }
}

private fun Modifier.androidxToggle(selected: Boolean, onClick: () -> Unit): Modifier =
    this.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onClick() })

/** The row form of a discipline tile, used at large text sizes. */
@Composable
fun DisciplineRowTile(d: Discipline, selected: Boolean? = null, onClick: () -> Unit) {
    val c = Kt.colors
    val dc = c.of(d)
    val (anim, frame) = Vignettes.forDiscipline(d)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .focusRing(KtShape.card)
            .clip(KtShape.card)
            .background(dc.container)
            .then(
                if (selected != null) Modifier.androidxToggle(selected, onClick)
                else Modifier.clickable(role = Role.Button, onClick = onClick),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(56.dp).clip(KtShape.plate).disciplinePattern(d, dc.line.copy(alpha = 0.22f))) {
            PoseGlyph(anim, Modifier.size(56.dp), motion = GlyphMotion.Still(frame), tile = null, grid = false, ink = dc.onContainer, working = dc.line, padding = 6.dp, stroke = 2.5.dp)
        }
        DisciplineMarker(d, color = dc.onContainer)
        Text(disciplineLabel(d), style = Kt.type.titleS, color = dc.onContainer, modifier = Modifier.weight(1f))
        if (selected == true) Icon(androidx.compose.material.icons.Icons.Filled.Check, null, tint = dc.onContainer)
    }
}

@Composable
private fun FormCheckCard(onClick: () -> Unit) {
    val c = Kt.colors
    val squat = remember { app.klabs.kinetry.core.glyph.Archetypes.byId("squat")!!.animation() }
    KtCard(onClick = onClick) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            PoseGlyph(squat, Modifier.size(72.dp), discipline = Discipline.STRENGTH, motion = GlyphMotion.Still(1), stroke = 2.5.dp, padding = 8.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.today_form_check_title), style = Kt.type.titleS, color = c.ink)
                Text(stringResource(R.string.today_form_check_body), style = Kt.type.bodyS, color = c.inkMuted)
                AnnotationText(stringResource(R.string.camera_stays_on_phone))
            }
            Icon(KtIcons.Camera, null, tint = c.ink, modifier = Modifier.size(28.dp))
        }
    }
}
