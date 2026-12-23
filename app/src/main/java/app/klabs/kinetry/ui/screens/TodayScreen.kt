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
import androidx.compose.material.icons.filled.Check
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
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.ui.TodayLog
import app.klabs.kinetry.ui.insightText
import app.klabs.kinetry.ui.glyph.glyphDescription
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AngleArc
import app.klabs.kinetry.ui.kit.KtButtonStyle
import androidx.compose.ui.semantics.heading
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
    return SessionMath.headline(info, { names.getValue(it) }, full, stringResource(R.string.session_upper), stringResource(R.string.session_lower))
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
    nextSession: List<Exercise> = emptyList(),
    onOpenExercise: (Exercise) -> Unit = {},
    onClearNext: () -> Unit = {},
    onPickPlan: () -> Unit = {},
    /** The session's move list (the card's quiet second action). */
    onOverview: (SessionInfo) -> Unit = onStartSession,
    onStartNext: () -> Unit = {},
    log: TodayLog = TodayLog(),
    /** The diet module's Food today card (docs/diet-plan.md §2.9), shown before Quick start; null hides it. */
    foodCard: (@Composable () -> Unit)? = null,
) {
    val margin = screenMargin()
    val info = state.session
    // One mono line: the date and where you are in the plan. The plan's name lives on its card.
    val context = when (state) {
        is TodayState.PlanSession -> stringResource(R.string.today_context_week, state.week, state.weeks)
        is TodayState.PlanRest -> stringResource(R.string.today_context_rest, state.week, state.weeks)
        is TodayState.PlanUpcoming -> stringResource(R.string.today_context_upcoming, shortDate(state.start))
        is TodayState.Suggested -> null
    }
    val annotation = listOfNotNull(shortDate(today), context).joinToString(ANNOTATION_SEP)
    // The in-app update card (docs/release-checklist.md "In-app updates"); null outside the app.
    val update = app.klabs.kinetry.update.LocalUpdateState.current
    KtScreen(
        navBarInset = false,
        topBar = {
            KtTopBar(annotation = annotation) {
                val dot = update?.ui?.dot == true
                Box {
                    KtIconButton(
                        KtIcons.Gear,
                        stringResource(if (dot) R.string.update_a11y_settings_dot else R.string.settings_title),
                        onSettings,
                    )
                    // A small ink dot from day 0 of an update: the quietest surface there is (not the accent: a
                    // red-looking badge is the most naggy idiom). It leads to the row at the top of Settings.
                    if (dot) Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp).size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Kt.colors.ink))
                }
            }
        },
    ) {
        LazyColumn(
            Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = margin, end = margin, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Headline(if (state is TodayState.PlanRest) stringResource(R.string.today_rest_headline) else sessionHeadline(info))
                }
            }
            log.draft?.let { d -> item { ResumeCard(d, log, onResume = log.onResume, onDiscard = log.onDiscardDraft) } }
            if (state is TodayState.PlanRest) {
                item { RestDayCard(state, onTrain = { onStartSession(info) }, onMobility = { onQuickStart(Discipline.MOBILITY) }) }
            } else {
                item {
                    // Which of this week's planned sessions today is, counted on the week strip.
                    val planned = week.filter { it.planned != null }
                    val n = planned.indexOfFirst { it.isToday } + 1
                    SessionCard(
                        state, n.takeIf { it > 0 } to planned.size, onStartSession, onOverview, log.doneToday,
                        quiet = log.draft != null,
                        added = nextSession.count { a -> info.lines.none { it.exercise.id == a.id } },
                    )
                }
            }
            // The update card sits under the day's session: training stays the first thing on Home.
            update?.takeIf { app.klabs.kinetry.update.homeCardShown(it.ui) }?.let { u ->
                item { app.klabs.kinetry.update.UpdateHomeCard(u) }
            }
            // Moves added from the Library join the next workout started. With a session card here they are
            // counted on it ("6 + 2 exercises") and listed in its overview; on a rest day they keep a card.
            if (nextSession.isNotEmpty() && state is TodayState.PlanRest) {
                item { NextSessionCard(nextSession, onOpenExercise, onClearNext, onStartNext) }
            }
            item { Spacer(Modifier.height(12.dp)) }
            val planned = state is TodayState.PlanSession || state is TodayState.PlanRest
            item { WeekStrip(week, plan = planned, onPickPlan = onPickPlan) }
            if (planned) {
                val (w, ws) = when (state) {
                    is TodayState.PlanSession -> state.week to state.weeks
                    is TodayState.PlanRest -> state.week to state.weeks
                    else -> 1 to 1
                }
                item { PlanProgressCard(info, w, ws) { onOpenPlan(info.program.id) } }
            }
            item { LastSessionCard(log) }
            if (foodCard != null) item { foodCard() }
            item { Spacer(Modifier.height(12.dp)) }
            item { SectionHeader(stringResource(R.string.today_quick_start)) }
            item { QuickStart(onQuickStart) }
            item { Spacer(Modifier.height(12.dp)) }
            item { FormCheckCard(onFormCheck) }
        }
    }
}

@Composable
private fun SessionCard(
    state: TodayState, ofWeek: Pair<Int?, Int>, onStart: (SessionInfo) -> Unit, onOverview: (SessionInfo) -> Unit,
    doneToday: LogSession?, quiet: Boolean,
    added: Int = 0,
) {
    val info = state.session
    val c = Kt.colors
    val first = info.disciplines.firstOrNull() ?: Discipline.STRENGTH
    val big = largeText()
    val caption = if (doneToday != null) stringResource(R.string.today_done_caption, (doneToday.durationSec / 60).coerceAtLeast(1)) else when (state) {
        is TodayState.PlanSession -> ofWeek.first?.let { stringResource(R.string.today_card_session, it, ofWeek.second) }
            ?: stringResource(R.string.today_context_week, state.week, state.weeks)
        is TodayState.PlanRest -> stringResource(R.string.today_card_next, shortDate(state.nextDate))
        is TodayState.PlanUpcoming -> stringResource(R.string.today_card_next, shortDate(state.start))
        is TodayState.Suggested -> stringResource(R.string.today_context_suggested)
    }
    PlumbCard(rule = c.of(first).line) {
        AnnotationText(caption)
        Spacer(Modifier.height(12.dp))
        val glyph: @Composable () -> Unit = {
            info.first?.let { ex ->
                PoseGlyph(
                    rememberGlyph(ex),
                    if (big) Modifier.fillMaxWidth().height(140.dp) else Modifier.size(120.dp),
                    discipline = ex.discipline,
                    motion = GlyphMotion.Still(1),
                    contentDescription = glyphDescription(ex, rememberGlyph(ex)),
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
                AnnotationText(
                    if (added > 0) pluralStringResource(R.plurals.exercise_count_added, info.lines.size + added, info.lines.size, added)
                    else pluralStringResource(R.plurals.exercise_count, info.lines.size, info.lines.size),
                )
                info.disciplines.forEach { DisciplineTag(it) }
            }
        }
        if (big) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { glyph(); facts() }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { glyph(); facts() }
        }
        Spacer(Modifier.height(16.dp))
        // Done already (or a workout waits to be resumed): the card steps back from the accent.
        val again = doneToday != null
        KtButton(
            stringResource(if (again) R.string.today_start_again else R.string.today_start_session),
            { onStart(info) },
            Modifier.fillMaxWidth(),
            style = if (again || quiet) KtButtonStyle.Outlined else KtButtonStyle.Primary,
            icon = KtIcons.Play,
            tall = true,
        )
        KtButton(stringResource(R.string.today_see_moves), { onOverview(info) }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
    }
}

/**
 * The rest day leads calmly: a figure with a water bottle, one sentence, when the next session is,
 * and two quiet ways to move anyway. No accent here: nothing on a rest day is the main action.
 */
@Composable
private fun RestDayCard(state: TodayState.PlanRest, onTrain: () -> Unit, onMobility: () -> Unit) {
    val c = Kt.colors
    val big = largeText()
    KtCard {
        val figure: @Composable () -> Unit = {
            PoseGlyph(
                Vignettes.restDay,
                if (big) Modifier.fillMaxWidth().height(120.dp) else Modifier.size(width = 96.dp, height = 120.dp),
                motion = GlyphMotion.Still(1),
                padding = 10.dp,
            )
        }
        val words: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.today_rest_body),
                    style = Kt.type.body, color = c.ink,
                )
                AnnotationText(stringResource(R.string.today_next_on, shortDate(state.nextDate), sessionHeadline(state.session)))
            }
        }
        if (big) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { figure(); words() }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                figure()
                Box(Modifier.weight(1f)) { words() }
            }
        }
        Spacer(Modifier.height(16.dp))
        KtButton(stringResource(R.string.today_rest_mobility), onMobility, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined)
        Spacer(Modifier.height(4.dp))
        KtButton(stringResource(R.string.today_rest_train), onTrain, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
    }
}

/** Moves added from the Library for next time. */
@Composable
private fun NextSessionCard(list: List<Exercise>, onOpen: (Exercise) -> Unit, onClear: () -> Unit, onStart: () -> Unit) {
    val c = Kt.colors
    PlumbCard(rule = c.ink) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.next_title), style = Kt.type.titleS, color = c.ink, modifier = Modifier.semantics { heading() })
                AnnotationText(pluralStringResource(R.plurals.exercise_count, list.size, list.size))
            }
            KtButton(stringResource(R.string.next_clear), onClear, style = KtButtonStyle.Ghost)
        }
        Spacer(Modifier.height(4.dp))
        list.forEach { e -> ExerciseRow(e, showMarker = false) { onOpen(e) } }
        Spacer(Modifier.height(8.dp))
        KtButton(stringResource(R.string.next_start), onStart, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, icon = KtIcons.Play)
    }
}

/** The last-session card: one interpretive sentence once there is a log (B8 Today 7). */
@Composable
private fun LastSessionCard(log: TodayLog) {
    val c = Kt.colors
    val last = log.last
    if (last == null) {
        PlumbCard(rule = c.hairline) {
            AnnotationText(stringResource(R.string.today_last_session))
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.today_last_empty), style = Kt.type.bodyS, color = c.inkMuted)
        }
        return
    }
    val ds = log.disciplines(last)
    PlumbCard(
        rule = c.of(ds.firstOrNull() ?: Discipline.STRENGTH).line,
        onClick = { log.onOpenSession(last.id) },
        onClickLabel = stringResource(R.string.progress_open_session),
    ) {
        AnnotationText(stringResource(R.string.today_last_session) + ANNOTATION_SEP + shortDate(last.date(log.zone)))
        Spacer(Modifier.height(4.dp))
        Text(log.title(last), style = Kt.type.titleS, color = c.ink)
        log.insight?.let { i ->
            Spacer(Modifier.height(6.dp))
            Text(insightText(i), style = Kt.type.body, color = c.ink)
        }
        Spacer(Modifier.height(6.dp))
        AnnotationText(sessionMeta(last, log.unit))
    }
}

/** An unfinished workout from before the app closed: pick it up or let it go. */
@Composable
private fun ResumeCard(draft: PlayerState, log: TodayLog, onResume: () -> Unit, onDiscard: () -> Unit) {
    val c = Kt.colors
    PlumbCard(rule = c.ink) {
        AnnotationText(stringResource(R.string.today_unfinished) + ANNOTATION_SEP + pluralStringResource(R.plurals.set_count, draft.sets.size, draft.sets.size))
        Spacer(Modifier.height(4.dp))
        Text(draft.source.title.ifBlank { stringResource(R.string.session_untitled) }, style = Kt.type.titleS, color = c.ink)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KtButton(stringResource(R.string.today_resume), onResume, Modifier.weight(1f), icon = KtIcons.Play)
            KtButton(stringResource(R.string.today_discard), onDiscard, Modifier.weight(1f), style = KtButtonStyle.Ghost)
        }
    }
}

/**
 * Seven days, Monday first. Done days show a filled discipline marker with a tick; planned days a
 * hollow marker; past planned days a hollow hairline tick (never red, no streak count); today hangs
 * on the plumb line. With no plan the strip is one quiet row and a link to pick a plan.
 */
@Composable
private fun WeekStrip(days: List<WeekDay>, plan: Boolean, onPickPlan: () -> Unit) {
    val c = Kt.colors
    val planned = days.count { it.planned != null }
    val locale = Locale.getDefault()
    SectionHeader(
        stringResource(R.string.today_this_week),
        trailing = if (plan) pluralStringResource(R.plurals.today_planned, planned, planned) else null,
    )
    Spacer(Modifier.height(8.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(KtShape.card)
            .background(c.surface)
            .padding(horizontal = 6.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            days.forEach { d ->
                val dayName = d.date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
                val letter = d.date.dayOfWeek.getDisplayName(TextStyle.NARROW, locale)
                val status = when {
                    d.done.isNotEmpty() -> stringResource(R.string.a11y_day_done, d.done.map { disciplineLabel(it) }.joinToString(", "))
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
                    if (plan || d.done.isNotEmpty()) {
                        Box(Modifier.size(18.dp).background(c.surface), contentAlignment = Alignment.Center) {
                            val p = d.planned
                            when {
                                d.done.isNotEmpty() -> androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
                                    val done = d.done.first()
                                    drawMarker(done, c.of(done).line, Offset(size.width * 0.38f, size.height * 0.5f), 10.dp.toPx(), filled = true)
                                    val w = 1.5.dp.toPx()
                                    drawLine(c.ink, Offset(size.width * 0.62f, size.height * 0.62f), Offset(size.width * 0.74f, size.height * 0.78f), strokeWidth = w)
                                    drawLine(c.ink, Offset(size.width * 0.74f, size.height * 0.78f), Offset(size.width * 0.98f, size.height * 0.36f), strokeWidth = w)
                                }
                                p != null && d.isPast -> androidx.compose.foundation.Canvas(Modifier.size(12.dp)) {
                                    val w = 1.5.dp.toPx()
                                    drawLine(c.outline, Offset(size.width * 0.15f, size.height * 0.55f), Offset(size.width * 0.42f, size.height * 0.8f), strokeWidth = w)
                                    drawLine(c.outline, Offset(size.width * 0.42f, size.height * 0.8f), Offset(size.width * 0.88f, size.height * 0.2f), strokeWidth = w)
                                }
                                p != null -> androidx.compose.foundation.Canvas(Modifier.size(12.dp)) {
                                    drawMarker(p, c.of(p).line, center, 10.dp.toPx(), filled = false)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!plan) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.today_no_plan_week), style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.weight(1f))
                KtButton(stringResource(R.string.today_pick_plan), onPickPlan, style = KtButtonStyle.Ghost)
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
                AnnotationText(stringResource(R.string.today_plan_card) + ANNOTATION_SEP + stringResource(R.string.plan_week_of, week, weeks))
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
        // The figure stands on a floor band in the discipline's pattern; the pattern never runs through it.
        Box(Modifier.fillMaxWidth().height(84.dp).clip(KtShape.plate)) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(8.dp).disciplinePattern(d, dc.line.copy(alpha = 0.5f)))
            PoseGlyph(
                anim, Modifier.fillMaxWidth().height(84.dp), motion = GlyphMotion.Still(frame),
                tile = null, grid = false, ink = dc.onContainer, working = dc.line, padding = 8.dp,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DisciplineMarker(d, color = dc.onContainer)
            Text(disciplineLabel(d), style = Kt.type.titleS, color = dc.onContainer, modifier = Modifier.weight(1f))
            if (selected == true) {
                Icon(Icons.Filled.Check, null, tint = dc.onContainer, modifier = Modifier.size(20.dp))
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
        Box(Modifier.size(56.dp).clip(KtShape.plate)) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(6.dp).disciplinePattern(d, dc.line.copy(alpha = 0.5f)))
            PoseGlyph(anim, Modifier.size(56.dp), motion = GlyphMotion.Still(frame), tile = null, grid = false, ink = dc.onContainer, working = dc.line, padding = 6.dp, stroke = 2.5.dp)
        }
        DisciplineMarker(d, color = dc.onContainer)
        Text(disciplineLabel(d), style = Kt.type.titleS, color = dc.onContainer, modifier = Modifier.weight(1f))
        if (selected == true) Icon(Icons.Filled.Check, null, tint = dc.onContainer)
    }
}

@Composable
private fun FormCheckCard(onClick: () -> Unit) {
    val c = Kt.colors
    val big = largeText()
    KtCard(onClick = onClick) {
        val words: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.today_form_check_title), style = Kt.type.titleS, color = c.ink)
                Text(stringResource(R.string.today_form_check_body), style = Kt.type.bodyS, color = c.inkMuted)
                AnnotationText(stringResource(R.string.camera_stays_on_phone))
            }
        }
        if (big) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    PoseGlyph(Vignettes.squat, Modifier.size(72.dp), discipline = Discipline.STRENGTH, motion = GlyphMotion.Still(1), stroke = 2.5.dp, padding = 8.dp)
                    Icon(KtIcons.Camera, null, tint = c.ink, modifier = Modifier.size(28.dp))
                }
                words()
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                PoseGlyph(Vignettes.squat, Modifier.size(72.dp), discipline = Discipline.STRENGTH, motion = GlyphMotion.Still(1), stroke = 2.5.dp, padding = 8.dp)
                Box(Modifier.weight(1f)) { words() }
                Icon(KtIcons.Camera, null, tint = c.ink, modifier = Modifier.size(28.dp))
            }
        }
    }
}
