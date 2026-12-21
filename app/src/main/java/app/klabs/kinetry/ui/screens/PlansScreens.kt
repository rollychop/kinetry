@file:OptIn(ExperimentalLayoutApi::class)

package app.klabs.kinetry.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.content.Program
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.training.PlanSchedule
import app.klabs.kinetry.core.training.TrainingDays
import app.klabs.kinetry.core.log.CustomPlans
import app.klabs.kinetry.data.ActivePlan
import app.klabs.kinetry.ui.SessionInfo
import app.klabs.kinetry.ui.SessionMath
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.rememberGlyph
import app.klabs.kinetry.ui.dayLabel
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.stickyBarContentPadding
import app.klabs.kinetry.ui.kit.stickyBarBottom
import app.klabs.kinetry.ui.kit.AngleArc
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.largeText
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.DayToggle
import app.klabs.kinetry.ui.kit.DisciplineMarker
import app.klabs.kinetry.ui.kit.DisciplineTag
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.PlumbCard
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.levelLabel
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * `8 WEEKS · 3×/WEEK · BEGINNER`. A plan you built has day templates, not a frequency (you pick the
 * training days when you start it), so it reads `6 WEEKS · 2 DAYS · A/B`, or with [perWeek] (the
 * active plan's chosen days) `6 WEEKS · 3×/WEEK`, matching its "6 of 18 sessions".
 */
@Composable
fun planMeta(p: Program, perWeek: Int? = null): String {
    val weeks = pluralStringResource(R.plurals.plan_weeks, p.weeks, p.weeks)
    val custom = CustomPlans.idOf(p.id) != null
    return when {
        perWeek != null -> weeks + ANNOTATION_SEP + stringResource(R.string.plan_per_week, perWeek)
        custom -> {
            val letters = p.days.map { it.name.substringAfterLast(' ') }.takeIf { l -> l.all { it.length <= 2 } }?.joinToString("/")
            weeks + ANNOTATION_SEP + pluralStringResource(R.plurals.plan_day_templates, p.days.size, p.days.size) +
                (letters?.let { ANNOTATION_SEP + it } ?: "")
        }
        else -> weeks + ANNOTATION_SEP + stringResource(R.string.plan_per_week, p.daysPerWeek) + ANNOTATION_SEP + levelLabel(p.level)
    }
}

/**
 * Three figures from a plan, each on its own small ruled tile side by side (no overlap), sharing a
 * ground line. [vertical] stacks nothing: tiles always sit in a row.
 */
@Composable
fun PlanCollage(repo: ContentRepository, program: Program, modifier: Modifier = Modifier, gap: Dp = 4.dp) {
    val picks = remember(program.id) {
        repo.exercisesIn(program).distinctBy { it.glyph.archetype }.take(3)
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
        picks.forEach { e ->
            PoseGlyph(
                rememberGlyph(e),
                Modifier.weight(1f).fillMaxHeight(),
                discipline = e.discipline, motion = GlyphMotion.Still(1),
                stroke = 2.dp, padding = 5.dp,
            )
        }
    }
}

@Composable
fun PlansScreen(
    repo: ContentRepository,
    active: ActivePlan?,
    today: LocalDate,
    custom: List<Program> = emptyList(),
    onBuild: () -> Unit = {},
    /** Sessions logged against the active plan since it started. */
    doneInPlan: Int = 0,
    onOpen: (Program) -> Unit,
) {
    val margin = screenMargin()
    val activeProgram = active?.let { a -> repo.program(a.programId) ?: custom.firstOrNull { it.id == a.programId } }
    KtScreen(navBarInset = false) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = margin, end = margin, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
                    Headline(stringResource(R.string.plans_title), Modifier.weight(1f))
                    AnnotationText(pluralStringResource(R.plurals.plan_count, repo.programs.size, repo.programs.size), Modifier.padding(bottom = 6.dp))
                }
            }
            if (activeProgram != null && active != null) {
                item { SectionHeader(stringResource(R.string.plans_active)) }
                item { ActivePlanCard(repo, activeProgram, active, today, doneInPlan) { onOpen(activeProgram) } }
                item { Spacer(Modifier.height(12.dp)) }
            } else {
                item {
                    Text(stringResource(R.string.plans_none_yet), style = Kt.type.body, color = Kt.colors.inkMuted, modifier = Modifier.padding(bottom = 8.dp))
                }
            }
            // The active plan is shown once, at the top; the count is what is listed here.
            val others = custom.filter { it.id != active?.programId }
            item { SectionHeader(stringResource(R.string.plans_yours), trailing = others.size.takeIf { it > 0 }?.toString()) }
            items(others, key = { it.id }) { p -> PlanCard(repo, p, active = false) { onOpen(p) } }
            item { BuildCard(empty = custom.isEmpty(), onBuild) }
            item { Spacer(Modifier.height(12.dp)) }
            item { SectionHeader(stringResource(R.string.plans_all)) }
            items(repo.programs, key = { it.id }) { p -> PlanCard(repo, p, active = p.id == active?.programId) { onOpen(p) } }
        }
    }
}

/** Build your own: a quiet card with one outlined action (the accent stays on plans themselves). */
@Composable
private fun BuildCard(empty: Boolean, onBuild: () -> Unit) {
    val c = Kt.colors
    // No border round the outlined button: one edge, not two.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (empty) Text(stringResource(R.string.plans_build_body), style = Kt.type.bodyS, color = c.inkMuted)
        KtButton(stringResource(R.string.plans_build), onBuild, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, icon = androidx.compose.material.icons.Icons.Filled.Add)
    }
}

@Composable
private fun PlanCard(repo: ContentRepository, p: Program, active: Boolean, onClick: () -> Unit) {
    val c = Kt.colors
    val big = largeText()
    PlumbCard(rule = c.of(p.disciplines.firstOrNull() ?: Discipline.STRENGTH).line, onClick = onClick) {
        val words: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (active) AnnotationText(stringResource(R.string.plans_active_tag), color = c.ink)
                Text(p.name, style = Kt.type.title, color = c.ink)
                AnnotationText(planMeta(p))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    p.disciplines.forEach { DisciplineTag(it) }
                }
                if (p.summary.isNotBlank()) Text(p.summary, style = Kt.type.bodyS, color = c.inkMuted, maxLines = if (big) 6 else 5, overflow = TextOverflow.Ellipsis)
            }
        }
        if (big) {
            // Large text: the figures go above at full width, so the words keep the card's width.
            PlanCollage(repo, p, Modifier.fillMaxWidth().aspectRatio(16f / 7f))
            Spacer(Modifier.height(12.dp))
            words()
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.weight(1f)) { words() }
                PlanCollage(repo, p, Modifier.size(width = 108.dp, height = 56.dp), gap = 3.dp)
            }
        }
    }
}

@Composable
private fun ActivePlanCard(repo: ContentRepository, p: Program, active: ActivePlan, today: LocalDate, done: Int, onClick: () -> Unit) {
    val c = Kt.colors
    val schedule = remember(active) { PlanSchedule(p, active.start, TrainingDays(active.daysMask)) }
    val week = schedule.weekOf(today).coerceIn(1, p.weeks)
    val next = remember(active, today) { schedule.nextSession(today) }
    PlumbCard(rule = c.of(p.disciplines.firstOrNull() ?: Discipline.STRENGTH).line, onClick = onClick) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            AngleArc((week - 1).toFloat() / p.weeks, Modifier.size(72.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AnnotationText(stringResource(R.string.plan_week_of, week, p.weeks) + ANNOTATION_SEP + stringResource(R.string.plan_per_week, TrainingDays(active.daysMask).count))
                Text(p.name, style = Kt.type.title, color = c.ink)
                Text(stringResource(R.string.plan_sessions_done, done, schedule.totalSessions), style = Kt.type.bodyS, color = c.ink)
                if (next != null) {
                    val info = SessionInfo.of(repo, p, next.dayIndex)
                    Text(stringResource(R.string.plans_next, sessionHeadline(info)), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        KtButton(stringResource(R.string.plans_continue), onClick, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined)
    }
}

/** `3 × 8-12 · each side` or `3 × 30 s`. */
@Composable
fun itemPrescription(item: ProgramItem): String {
    val amount = when {
        item.reps != null -> stringResource(R.string.item_sets_reps, item.sets, item.reps!!)
        item.holdSecMax != null -> stringResource(R.string.item_sets_hold_range, item.sets, item.holdSec ?: 0, item.holdSecMax!!)
        else -> stringResource(R.string.item_sets_hold, item.sets, item.holdSec ?: 0)
    }
    val side = if (item.perSide) ANNOTATION_SEP + stringResource(R.string.detail_each_side) else ""
    return amount + side + ANNOTATION_SEP + stringResource(R.string.item_rest, item.restSec)
}

@Composable
fun PlanDetailScreen(
    repo: ContentRepository,
    program: Program,
    active: ActivePlan?,
    today: LocalDate,
    defaultDaysMask: Int,
    onBack: () -> Unit,
    onStart: (ActivePlan) -> Unit,
    onStop: () -> Unit,
    onOpenSession: (Int) -> Unit,
    startSheetOpen: Boolean = false,
    /** For a custom plan: edit and delete sit in the overflow menu. */
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    /** Sessions logged against this plan since it started (when active). */
    doneInPlan: Int = 0,
) {
    val c = Kt.colors
    val margin = screenMargin()
    val isActive = active?.programId == program.id
    val currentWeek = if (isActive && active != null) {
        PlanSchedule(program, active.start, TrainingDays(active.daysMask)).weekOf(today).coerceIn(1, program.weeks)
    } else 1
    var open by rememberSaveable(program.id) { mutableIntStateOf(currentWeek) }
    var sheet by rememberSaveable { mutableStateOf(startSheetOpen) }
    var menu by rememberSaveable { mutableStateOf(false) }
    KtScreen(
        topBar = {
            KtTopBar(onBack = onBack, annotation = stringResource(R.string.plan_detail_label)) {
                if (isActive || onEdit != null) KtIconButton(Icons.Filled.MoreVert, stringResource(R.string.plan_more), { menu = true })
            }
        },
        stickyBar = {
            Column(Modifier.fillMaxWidth().background(c.bg)) {
                Hairline()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isActive) {
                        KtButton(stringResource(R.string.plan_change_days), { sheet = true }, Modifier.weight(1f), style = KtButtonStyle.Outlined, tall = true)
                    } else {
                        KtButton(stringResource(R.string.plan_start), { sheet = true }, Modifier.weight(1f), tall = true)
                    }
                }
            }
        },
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, bottom = stickyBarBottom()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { PlanCollage(repo, program, Modifier.fillMaxWidth().height(132.dp), gap = 8.dp) }
            item {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(program.name, style = Kt.type.displayS, color = c.ink, modifier = Modifier.semantics { heading() })
                    AnnotationText(planMeta(program))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) { program.disciplines.forEach { DisciplineTag(it) } }
                    if (program.summary.isNotBlank()) Text(program.summary, style = Kt.type.body, color = c.ink)
                }
            }
            if (isActive) {
                item {
                    Row(
                        Modifier.fillMaxWidth().clip(KtShape.card).background(c.surface).padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AngleArc((currentWeek - 1).toFloat() / program.weeks, Modifier.size(64.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AnnotationText(stringResource(R.string.plan_week_of, currentWeek, program.weeks))
                            Text(stringResource(R.string.plan_active_since, shortDate(active!!.start)), style = Kt.type.bodyS, color = c.inkMuted)
                            val total = PlanSchedule(program, active.start, TrainingDays(active.daysMask)).totalSessions
                            AnnotationText(stringResource(R.string.plan_sessions_done, doneInPlan, total))
                        }
                    }
                }
            }
            if (program.progression.isNotBlank()) {
                item {
                    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionHeader(stringResource(R.string.plan_progression))
                        Text(program.progression, style = Kt.type.bodyS, color = c.inkMuted)
                    }
                }
            }
            item { SectionHeader(stringResource(R.string.plan_weeks_header), Modifier.padding(top = 8.dp)) }
            items((1..program.weeks).toList(), key = { "w$it" }) { w ->
                WeekRow(
                    repo, program, w, expanded = open == w, current = isActive && w == currentWeek, past = isActive && w < currentWeek,
                    onToggle = { open = if (open == w) 0 else w }, onOpenSession = onOpenSession,
                )
            }
        }
    }
    if (menu) {
        PlanMenuSheet(
            program,
            onStop = if (isActive) ({ menu = false; onStop() }) else null,
            onEdit = onEdit?.let { e -> { menu = false; e() } },
            onDelete = onDelete?.let { d -> { menu = false; d() } },
            onDismiss = { menu = false },
        )
    }
    if (sheet) {
        StartPlanSheet(
            program,
            initialDays = if (isActive && active != null) active.daysMask else defaultDaysMask,
            today = today,
            onDismiss = { sheet = false },
            onConfirm = { onStart(it); sheet = false },
        )
    }
}

@Composable
private fun WeekRow(
    repo: ContentRepository, program: Program, week: Int, expanded: Boolean, current: Boolean, past: Boolean,
    onToggle: () -> Unit, onOpenSession: (Int) -> Unit,
) {
    val c = Kt.colors
    val reduce = Kt.reduceMotion
    val turn by animateFloatAsState(if (expanded) 180f else 0f, Kt.calmSpec(), label = "chevron")
    val sessions = remember(program.id, week) {
        (0 until program.daysPerWeek).map { slot -> SessionInfo.of(repo, program, SessionMath.dayForSlot(program, week, slot)) }
    }
    val expandedLabel = stringResource(if (expanded) R.string.a11y_expanded else R.string.a11y_collapsed)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(KtShape.card)
            .background(c.surface)
            .then(
                // The current week hangs on the plumb line: a 3dp ink rule inset 12dp.
                if (current) Modifier.drawBehind {
                    val w = 3.dp.toPx()
                    val x = 12.dp.toPx() + w / 2
                    val inset = 14.dp.toPx()
                    drawLine(c.ink, Offset(x, inset), Offset(x, size.height - inset), strokeWidth = w, cap = StrokeCap.Round)
                } else Modifier,
            ),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .focusRing(KtShape.card)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics(mergeDescendants = true) { stateDescription = expandedLabel }
                .padding(start = if (current) 28.dp else 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.plan_week_n, week), style = Kt.type.titleS, color = if (past) c.inkMuted else c.ink)
                val count = pluralStringResource(R.plurals.plan_sessions, sessions.size, sessions.size)
                val note = when {
                    current -> stringResource(R.string.plan_this_week) + ANNOTATION_SEP + count
                    past -> stringResource(R.string.plan_past_week) + ANNOTATION_SEP + count
                    else -> count
                }
                AnnotationText(note, color = if (current) c.ink else c.inkMuted)
            }
            // A past week carries a check (its done state is a shape, not only the muted words).
            if (past) Icon(Icons.Filled.Check, null, tint = c.ink, modifier = Modifier.size(20.dp))
            Icon(Icons.Filled.KeyboardArrowDown, null, tint = c.inkMuted, modifier = Modifier.rotate(turn))
        }
        AnimatedVisibility(
            expanded,
            enter = if (reduce) fadeIn(tween(120)) else expandVertically() + fadeIn(),
            exit = if (reduce) fadeOut(tween(120)) else shrinkVertically() + fadeOut(),
        ) {
            Column(Modifier.padding(bottom = 8.dp)) {
                // Under the current week's plumb rule the rows start past it, so 01, 02… never touch it.
                val start = if (current) 28.dp else 16.dp
                sessions.forEachIndexed { i, s ->
                    Hairline(Modifier.padding(start = start))
                    SessionRow(i + 1, s, start) { onOpenSession(s.dayIndex) }
                }
            }
        }
    }
}

@Composable
private fun SessionRow(number: Int, info: SessionInfo, start: androidx.compose.ui.unit.Dp = 16.dp, onClick: () -> Unit) {
    val c = Kt.colors
    val headline = sessionHeadline(info)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(start = start, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("%02d".format(number), style = Kt.type.annotation, color = c.inkMuted)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(headline, style = Kt.type.titleS, color = c.ink)
            AnnotationText(dayLabel(info.day.name) + ANNOTATION_SEP + stringResource(R.string.unit_minutes_short, info.minutes))
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.inkMuted)
    }
}

/**
 * The plan's overflow: edit (custom plans), stop (the active plan) and delete (custom plans, asked
 * once more). Stopping asks once, with a calm way out.
 */
@Composable
private fun PlanMenuSheet(program: Program, onStop: (() -> Unit)?, onEdit: (() -> Unit)?, onDelete: (() -> Unit)?, onDismiss: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    if (onStop == null || confirmDelete) {
        KtSheet(onDismiss) {
            if (confirmDelete && onDelete != null) {
                SheetTitle(stringResource(R.string.builder_delete_title, program.name), stringResource(R.string.builder_delete_body))
                app.klabs.kinetry.ui.player.DangerButton(stringResource(R.string.builder_delete), onDelete)
                Spacer(Modifier.height(8.dp))
                KtButton(stringResource(R.string.finish_keep), onDismiss, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
            } else {
                SheetTitle(program.name)
                if (onEdit != null) KtButton(stringResource(R.string.builder_edit_plan), onEdit, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true)
                if (onDelete != null) {
                    Spacer(Modifier.height(8.dp))
                    KtButton(stringResource(R.string.builder_delete), { confirmDelete = true }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
                }
            }
        }
        return
    }
    StopPlanSheet(program, onStop, onEdit, onDismiss)
}

/** Stopping a plan sits behind the overflow menu and asks once, with a calm way out. */
@Composable
private fun StopPlanSheet(program: Program, onStop: () -> Unit, onEdit: (() -> Unit)?, onDismiss: () -> Unit) {
    val c = Kt.colors
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.plan_stop_title, program.name), subtitle = stringResource(R.string.plan_stop_body))
        if (onEdit != null) {
            KtButton(stringResource(R.string.builder_edit_plan), onEdit, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true)
            Spacer(Modifier.height(8.dp))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .focusRing(KtShape.pill)
                .clip(KtShape.pill)
                .border(1.5.dp, c.error, KtShape.pill)
                .clickable(role = Role.Button, onClick = onStop)
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Info, null, tint = c.error, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.plan_stop), style = Kt.type.label, color = c.error)
        }
        Spacer(Modifier.height(8.dp))
        KtButton(stringResource(R.string.plan_keep), onDismiss, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
    }
}

/** Start plan: a start date from the next two weeks and the training days (weekdays and weekend). */
@Composable
fun StartPlanSheet(
    program: Program,
    initialDays: Int,
    today: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (ActivePlan) -> Unit,
) {
    val c = Kt.colors
    val locale = Locale.getDefault()
    var start by remember { mutableStateOf(today) }
    var mask by remember { mutableIntStateOf(if (initialDays in 1..0x7F) initialDays else TrainingDays.defaultFor(program.daysPerWeek).mask) }
    val count = Integer.bitCount(mask)
    KtSheet(onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            SheetTitle(stringResource(R.string.start_title, program.name), subtitle = stringResource(R.string.start_subtitle))
            SectionHeader(stringResource(R.string.start_date))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (0L until 14L).map { today.plusDays(it) }.forEach { d ->
                    val on = d == start
                    val full = d.dayOfWeek.getDisplayName(TextStyle.FULL, locale) + " " + d.dayOfMonth
                    Column(
                        Modifier
                            .size(width = 52.dp, height = 68.dp)
                            .focusRing(KtShape.control)
                            .clip(KtShape.control)
                            .background(if (on) c.ink else c.bg)
                            .selectable(on, role = Role.RadioButton) { start = d }
                            .clearAndSetSemantics { contentDescription = full },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        AnnotationText(d.dayOfWeek.getDisplayName(TextStyle.SHORT, locale), color = if (on) c.bg else c.inkMuted)
                        Text("${d.dayOfMonth}", style = Kt.type.title, color = if (on) c.bg else c.ink, textAlign = TextAlign.Center)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            SectionHeader(stringResource(R.string.start_days))
            AnnotationText(stringResource(R.string.start_days_count, count, program.daysPerWeek), Modifier.padding(top = 2.dp))
            Spacer(Modifier.height(12.dp))
            WeekdayToggles(mask) { mask = it }
        }
        Spacer(Modifier.height(16.dp))
        KtButton(
            stringResource(R.string.plan_start),
            { onConfirm(ActivePlan(program.id, start, mask)) },
            Modifier.fillMaxWidth(),
            tall = true,
            enabled = mask != 0,
        )
    }
}

/**
 * Seven day toggles in two labelled groups (weekdays, weekend), so 48dp targets with room between
 * them fit on a phone; the groups wrap under each other at large text.
 */
@Composable
fun WeekdayToggles(mask: Int, onChange: (Int) -> Unit) {
    val locale = Locale.getDefault()
    val groups = listOf(
        R.string.start_weekdays to listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
        R.string.start_weekend to listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        groups.forEach { (label, days) ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AnnotationText(stringResource(label))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    days.forEach { d ->
                        val bit = 1 shl (d.value - 1)
                        DayToggle(
                            letter = d.getDisplayName(TextStyle.NARROW, locale),
                            fullName = d.getDisplayName(TextStyle.FULL, locale),
                            on = mask and bit != 0,
                            onToggle = { on -> onChange(if (on) mask or bit else mask and bit.inv()) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * A plan day's overview: what it is, how long, every move with its sets, reps or holds, in order.
 * The primary action opens the first move, so the session can be followed now; logging sets comes
 * with the workout player.
 */
@Composable
fun SessionScreen(
    info: SessionInfo,
    onBack: () -> Unit,
    onOpenExercise: (Exercise) -> Unit,
    onStart: (() -> Unit)? = null,
    /** Moves added to "my next workout"; the player adds them after the plan's own moves. */
    added: List<Exercise> = emptyList(),
    onRemoveAdded: (Exercise) -> Unit = {},
) {
    val c = Kt.colors
    val margin = screenMargin()
    val extra = if (onStart != null) added.filter { a -> info.lines.none { it.exercise.id == a.id } } else emptyList()
    KtScreen(
        topBar = { KtTopBar(onBack = onBack, annotation = stringResource(R.string.session_overview) + ANNOTATION_SEP + dayLabel(info.day.name)) },
        stickyBar = info.first?.let { first ->
            @Composable {
                Column(Modifier.fillMaxWidth().background(c.bg)) {
                    Hairline()
                    Box(Modifier.fillMaxWidth().heightIn(min = 64.dp).navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp)) {
                        if (onStart != null) {
                            KtButton(stringResource(R.string.session_start), onStart, Modifier.fillMaxWidth(), icon = KtIcons.Play, tall = true)
                        } else {
                            KtButton(stringResource(R.string.session_begin, first.name), { onOpenExercise(first) }, Modifier.fillMaxWidth(), tall = true)
                        }
                    }
                }
            }
        },
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, bottom = stickyBarBottom()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column(Modifier.padding(top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Headline(sessionHeadline(info))
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                            Text("${info.minutes}", style = Kt.type.numeralM, color = c.ink)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.unit_min), style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.padding(bottom = 4.dp))
                        }
                        AnnotationText(
                            if (extra.isNotEmpty()) pluralStringResource(R.plurals.exercise_count_added, info.lines.size + extra.size, info.lines.size, extra.size)
                            else pluralStringResource(R.plurals.exercise_count, info.lines.size, info.lines.size),
                            Modifier.padding(bottom = 6.dp),
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) { info.disciplines.forEach { DisciplineTag(it) } }
                    Text(stringResource(if (onStart != null) R.string.session_how_to_log else R.string.session_how_to), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
            item { SectionHeader(stringResource(R.string.session_order)) }
            items(info.lines.size) { i ->
                val line = info.lines[i]
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("%02d".format(i + 1), style = Kt.type.annotation, color = c.inkMuted)
                    Box(Modifier.weight(1f)) {
                        ExerciseRow(line.exercise, trailing = itemPrescription(line.item), showMarker = false) { onOpenExercise(line.exercise) }
                    }
                }
            }
            if (extra.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.session_added_by_you)) }
                items(extra.size) { i ->
                    val ex = extra[i]
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("%02d".format(info.lines.size + i + 1), style = Kt.type.annotation, color = c.inkMuted)
                        Box(Modifier.weight(1f)) {
                            ExerciseRow(ex, showMarker = false) { onOpenExercise(ex) }
                        }
                        KtIconButton(Icons.Filled.Close, stringResource(R.string.next_remove_named, ex.name), { onRemoveAdded(ex) })
                    }
                }
            }
        }
    }
}
