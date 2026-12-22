@file:OptIn(ExperimentalLayoutApi::class)

package app.klabs.kinetry.ui.screens

import app.klabs.kinetry.core.log.CameraForm
import app.klabs.kinetry.core.log.CameraFormRow
import app.klabs.kinetry.core.log.CameraFormSeries
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.drawText
import androidx.compose.ui.semantics.role
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.ChipRow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Program
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.ProgressData
import app.klabs.kinetry.core.log.ProgressModel
import app.klabs.kinetry.core.log.ProgressRange
import app.klabs.kinetry.core.log.Records
import app.klabs.kinetry.core.training.Insights
import app.klabs.kinetry.core.training.TrainingStats
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.DisciplineOrder
import app.klabs.kinetry.ui.SessionInfo
import app.klabs.kinetry.ui.dayMonth
import app.klabs.kinetry.ui.disciplineLabel
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.grouped
import app.klabs.kinetry.ui.insightText
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.BarChart
import app.klabs.kinetry.ui.kit.bleed
import app.klabs.kinetry.ui.kit.DisciplineMarker
import app.klabs.kinetry.ui.kit.DisciplineTag
import app.klabs.kinetry.ui.kit.EmptyState
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSegmented
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.LineChart
import app.klabs.kinetry.ui.kit.PlumbCard
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.StackedBarChart
import app.klabs.kinetry.ui.kit.drawMarker
import app.klabs.kinetry.ui.kit.drawPatternRect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.player.PrStamp
import app.klabs.kinetry.ui.player.elapsedClock
import app.klabs.kinetry.ui.player.prKind
import app.klabs.kinetry.ui.player.prValue
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.forScript
import app.klabs.kinetry.ui.theme.KtShape
import app.klabs.kinetry.ui.timeOfDay
import app.klabs.kinetry.ui.unitLabel
import app.klabs.kinetry.ui.weightNumber
import app.klabs.kinetry.ui.estimateNumber
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** The title a logged session shows: its plan day's headline when the plan is known, else what was saved. */
@Composable
fun sessionTitle(s: LogSession, content: ContentRepository, programOf: (String) -> Program?): String {
    val p = s.planId?.let(programOf)
    val day = s.planDay
    if (p != null && day != null && day in p.days.indices) return sessionHeadline(SessionInfo.of(content, p, day))
    return s.title.ifBlank { stringResource(R.string.session_untitled) }
}

/** Disciplines in a session, most sets first. */
fun disciplinesOf(s: LogSession, content: ContentRepository): List<Discipline> =
    s.sets.mapNotNull { content.exercise(it.exerciseId)?.discipline }.groupingBy { it }.eachCount()
        .entries.sortedWith(compareByDescending<Map.Entry<Discipline, Int>> { it.value }.thenBy { it.key.ordinal }).map { it.key }

/** `TUE 16 DEC · 07:30`. */
@Composable
fun sessionWhen(s: LogSession, zone: ZoneId): String = shortDate(s.date(zone)) + ANNOTATION_SEP + timeOfDay(s.startedAt, zone)

/** `42 MIN · 18 SETS · 4,250 KG`. */
@Composable
fun sessionMeta(s: LogSession, unit: WeightUnit): String = buildList {
    add(stringResource(R.string.unit_minutes_short, (s.durationSec / 60).coerceAtLeast(1)))
    add(pluralStringResource(R.plurals.set_count, s.sets.size, s.sets.size))
    if (s.volumeKg > 0) add(stringResource(R.string.value_unit, grouped(Units.fromKg(s.volumeKg, unit)), unitLabel(unit)))
}.joinToString(ANNOTATION_SEP)

/** A logged session as a plumb card in its main discipline's colour. */
@Composable
fun LoggedSessionCard(
    s: LogSession, content: ContentRepository, programOf: (String) -> Program?, unit: WeightUnit, zone: ZoneId, onClick: () -> Unit,
) {
    val c = Kt.colors
    val ds = disciplinesOf(s, content)
    PlumbCard(rule = c.of(ds.firstOrNull() ?: Discipline.STRENGTH).line, onClick = onClick, onClickLabel = stringResource(R.string.progress_open_session)) {
        AnnotationText(sessionWhen(s, zone))
        Spacer(Modifier.height(4.dp))
        Text(sessionTitle(s, content, programOf), style = Kt.type.titleS, color = c.ink)
        Spacer(Modifier.height(4.dp))
        AnnotationText(sessionMeta(s, unit))
        if (ds.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { ds.forEach { DisciplineTag(it) } }
        }
    }
}

private enum class Chart { E1RM, VOLUME, MINUTES, FORM }

/**
 * Progress (B8): range and discipline filter, the calendar, e1RM / weekly volume / minutes charts each
 * with one sentence and a table view, records and the session list. Compared only with your own past.
 */
@Composable
fun ProgressScreen(
    history: List<LogSession>,
    content: ContentRepository,
    settings: AppSettings,
    today: LocalDate,
    programOf: (String) -> Program?,
    onStartSession: () -> Unit,
    onOpenSession: (Long) -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
    initialRange: ProgressRange = ProgressRange.W4,
    initialFilter: Discipline? = null,
    initialTables: Boolean = false,
    listState: LazyListState = rememberLazyListState(),
    /** Camera coach sets with their sessions' starts, for the Camera form card. */
    cameraForm: List<CameraFormRow> = emptyList(),
) {
    val c = Kt.colors
    val margin = screenMargin()
    var range by rememberSaveable { mutableStateOf(initialRange) }
    var filter by rememberSaveable { mutableStateOf(initialFilter) }
    var lift by rememberSaveable { mutableStateOf<String?>(null) }
    var formMove by rememberSaveable { mutableStateOf<String?>(null) }
    var tables by rememberSaveable { mutableStateOf(if (initialTables) Chart.entries.map { it.name }.toSet() else emptySet()) }
    var daySheet by rememberSaveable { mutableStateOf<Long?>(null) }
    // A 4-week calendar row opens its whole week (the row is the 48dp target, B9.1).
    var weekSheet by rememberSaveable { mutableStateOf<Long?>(null) }
    val locale = Locale.getDefault()
    // The model and its periods are worked out off the main thread for long histories.
    val (data, periods) = app.klabs.kinetry.ui.rememberOffMain(
        history, range, filter, today, zone, locale, inline = history.size <= app.klabs.kinetry.ui.INLINE_HISTORY,
    ) {
        val disciplineOf: (String) -> Discipline? = { content.exercise(it)?.discipline }
        val d = ProgressModel.build(history, range, filter, today, zone, disciplineOf)
        d to Periods.of(d, range, today, zone, locale, disciplineOf)
    }
    // Camera form: per camera rep coach, the share of reps counted in each session (held poses have no reps).
    // Grouped and sorted off the main thread, and only again when its inputs change.
    val form = app.klabs.kinetry.ui.rememberOffMain(
        cameraForm, today, range, filter, zone, content, inline = cameraForm.size <= app.klabs.kinetry.ui.INLINE_HISTORY,
    ) {
        CameraForm.series(cameraForm, today, range.weeks, zone)
            .filter { s -> filter == null || content.exercise(s.exerciseId)?.discipline == filter }
    }
    val unit = settings.unit
    fun toggle(ch: Chart) { tables = if (ch.name in tables) tables - ch.name else tables + ch.name }

    KtScreen(navBarInset = false) {
        LazyColumn(
            Modifier.fillMaxSize(), state = listState,
            contentPadding = PaddingValues(start = margin, end = margin, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Headline(stringResource(R.string.progress_title))
                    Text(stringResource(R.string.progress_intro), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
            if (history.isEmpty()) {
                item {
                    EmptyState(Vignettes.rest, stringResource(R.string.progress_empty), action = stringResource(R.string.progress_start), onAction = onStartSession)
                }
                return@LazyColumn
            }
            item {
                KtSegmented(
                    listOf(
                        ProgressRange.W4 to stringResource(R.string.progress_range_4w),
                        ProgressRange.M3 to stringResource(R.string.progress_range_3m),
                        ProgressRange.Y1 to stringResource(R.string.progress_range_1y),
                    ),
                    range, { range = it },
                )
            }
            item {
                ChipRow(Modifier.bleed(margin), selected = filter ?: "all", fade = true) {
                    KtChip(stringResource(R.string.library_all), { filter = null }, Modifier.chipKey("all"), selected = filter == null, role = Role.RadioButton)
                    DisciplineOrder.forEach { d ->
                        KtChip(disciplineLabel(d), { filter = if (filter == d) null else d }, Modifier.chipKey(d), selected = filter == d, discipline = d, role = Role.RadioButton)
                    }
                }
            }
            if (data.isEmpty) {
                item {
                    Text(
                        stringResource(R.string.progress_none_in_range), style = Kt.type.body, color = c.inkMuted,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
                return@LazyColumn
            }
            item {
                // "5 YOGA DAYS": say what was counted when a discipline is chosen.
                val n = data.days.size
                val trailing = filter?.let { pluralStringResource(R.plurals.progress_days_of, n, n, disciplineLabel(it).lowercase(locale)) }
                    ?: pluralStringResource(R.plurals.progress_days, n, n)
                SectionHeader(stringResource(R.string.progress_calendar), trailing = trailing)
            }
            item { Calendar(data, range, today, zone, onWeek = { w -> weekSheet = w.toEpochDay() }) { d -> daySheet = d.toEpochDay() } }

            val lifts = data.lifts
            if (lifts.isNotEmpty() && (filter == null || filter == Discipline.STRENGTH)) {
                val chosen = lift?.takeIf { it in lifts } ?: lifts.first()
                item { SectionHeader(stringResource(R.string.progress_e1rm), Modifier.padding(top = 8.dp)) }
                item {
                    E1rmCard(data, chosen, content, unit, today, range, Chart.E1RM.name in tables, onLift = { lift = it }, onToggle = { toggle(Chart.E1RM) })
                }
            }
            if (data.volume.any { it.second > 0 }) {
                // At 1Y the bars are months, so the title says so.
                item { SectionHeader(stringResource(if (range == ProgressRange.Y1) R.string.progress_volume_monthly else R.string.progress_volume), Modifier.padding(top = 8.dp)) }
                item { VolumeCard(data, periods, range, unit, today, Chart.VOLUME.name in tables) { toggle(Chart.VOLUME) } }
            }
            if (data.minutes.any { it.total > 0 }) {
                item { SectionHeader(stringResource(R.string.progress_minutes), Modifier.padding(top = 8.dp)) }
                item { MinutesCard(data, periods, range, filter, today, Chart.MINUTES.name in tables) { toggle(Chart.MINUTES) } }
            }
            if (form.isNotEmpty()) {
                val chosen = form.firstOrNull { it.exerciseId == formMove } ?: form.first()
                item { SectionHeader(stringResource(R.string.progress_form), Modifier.padding(top = 8.dp)) }
                item {
                    FormCard(form, chosen, content, Chart.FORM.name in tables, onMove = { formMove = it }, onToggle = { toggle(Chart.FORM) })
                }
            }
            // Only the standing best per move and kind of record: a record later beaten is not listed.
            val records = data.prs.distinctBy { Triple(it.exerciseId, it.type, it.weightKg) }
            if (records.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.progress_prs), Modifier.padding(top = 8.dp)) }
                item {
                    Column(Modifier.fillMaxWidth().clip(KtShape.card).background(c.surface).padding(horizontal = 16.dp)) {
                        records.take(8).forEachIndexed { i, pr ->
                            if (i > 0) Hairline()
                            val name = content.exercise(pr.exerciseId)?.name ?: pr.exerciseId
                            val kind = prKind(pr, unit)
                            val value = prValue(pr, unit)
                            val spoken = stringResource(R.string.a11y_pr_list, name, kind, value, shortDate(pr.date))
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 64.dp).clearAndSetSemantics { contentDescription = spoken },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(name, style = Kt.type.titleS, color = c.ink)
                                    AnnotationText(kind + ANNOTATION_SEP + shortDate(pr.date))
                                }
                                // Records from the last 7 days are circled (the newest in vermilion); older ones are plain.
                                val fresh = !pr.date.isBefore(today.minusDays(6))
                                if (fresh) PrStamp(value, Kt.type.titleS, animate = false, color = if (i == 0) c.accent else c.outline)
                                else Text(value, style = Kt.type.title, color = c.ink)
                            }
                        }
                    }
                }
            }
            item { SectionHeader(stringResource(R.string.progress_sessions), Modifier.padding(top = 8.dp), trailing = data.sessions.size.toString()) }
            items(data.sessions, key = { it.uid }) { s ->
                LoggedSessionCard(s, content, programOf, unit, zone) { onOpenSession(s.id) }
            }
        }
    }
    val week = weekSheet?.let { LocalDate.ofEpochDay(it) }
    if (week != null) {
        val list = data.sessions.filter { val d = it.date(zone); !d.isBefore(week) && !d.isAfter(week.plusDays(6)) }
        KtSheet({ weekSheet = null }) {
            SheetTitle(stringResource(R.string.progress_week_of, dayMonth(week)))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.forEach { s -> LoggedSessionCard(s, content, programOf, unit, zone) { weekSheet = null; onOpenSession(s.id) } }
            }
        }
    }
    val day = daySheet?.let { LocalDate.ofEpochDay(it) }
    if (day != null) {
        val list = data.sessions.filter { it.date(zone) == day }
        KtSheet({ daySheet = null }) {
            SheetTitle(shortDate(day))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.forEach { s -> LoggedSessionCard(s, content, programOf, unit, zone) { daySheet = null; onOpenSession(s.id) } }
            }
        }
    }
}

/** A chart card: the insight sentence, the chart or its table, and the toggle. */
@Composable
private fun ChartCard(
    insight: String,
    table: Boolean,
    onToggle: () -> Unit,
    top: (@Composable () -> Unit)? = null,
    chart: @Composable () -> Unit,
    rows: @Composable () -> Unit,
) {
    val c = Kt.colors
    KtCard {
        Text(insight, style = Kt.type.body, color = c.ink)
        if (top != null) {
            Spacer(Modifier.height(10.dp))
            top()
        }
        Spacer(Modifier.height(12.dp))
        if (table) rows() else chart()
        Spacer(Modifier.height(4.dp))
        val state = stringResource(if (table) R.string.progress_showing_table else R.string.progress_showing_chart)
        // A Ghost button pads its text 12dp; pull it back so the words line up with the card's text.
        KtButton(
            stringResource(if (table) R.string.progress_view_chart else R.string.progress_view_table), onToggle,
            Modifier.offset(x = (-12).dp).semantics { stateDescription = state }, style = KtButtonStyle.Ghost,
        )
    }
}

/**
 * A plain table: mono headers, then one merged row per line, read with its headers ("Week of 16 Dec,
 * Strength 30, Yoga 20"). Headers never break inside a word (B9.3): at large text a column with a
 * discipline shows its marker instead of the word, and every header is a single line.
 */
@Composable
fun ChartTable(
    headers: List<String>,
    rows: List<List<String>>,
    spoken: ((List<String>) -> String)? = null,
    /** A discipline per column (null for none): its marker heads the column at large text. */
    markers: List<Discipline?> = emptyList(),
    /** The row to mark as the best, with a PR note. */
    best: Int? = null,
) {
    val c = Kt.colors
    val big = app.klabs.kinetry.ui.kit.largeText()
    val prLabel = stringResource(R.string.progress_pr_short)
    fun say(r: List<String>): String = spoken?.invoke(r)
        ?: r.mapIndexed { i, v -> if (i == 0) v else "${headers.getOrNull(i).orEmpty()} $v" }.joinToString(", ")
    // The first column holds dates ("30 Nov"): a little wider so it never wraps.
    fun w(i: Int) = if (i == 0) 1.4f else 1f
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            headers.forEachIndexed { i, h ->
                val d = markers.getOrNull(i)
                if (big && d != null) {
                    Box(Modifier.weight(w(i)), contentAlignment = Alignment.CenterEnd) {
                        app.klabs.kinetry.ui.kit.DisciplineMarker(d, color = c.of(d).line)
                    }
                } else {
                    AnnotationText(h, Modifier.weight(w(i)), textAlign = if (i == 0) TextAlign.Start else TextAlign.End, maxLines = 1)
                }
            }
        }
        Hairline(color = c.outline)
        rows.forEachIndexed { ri, r ->
            val isBest = ri == best
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp).clearAndSetSemantics { contentDescription = say(r) + if (isBest) ", $prLabel" else "" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                r.forEachIndexed { i, v ->
                    if (i == 0) {
                        Text(v, style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.weight(w(i)), maxLines = 2)
                    } else {
                        Row(Modifier.weight(w(i)), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            if (isBest && i == r.lastIndex) {
                                AnnotationText(prLabel, color = c.accentInk)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(v, style = Kt.type.titleS, color = c.ink, textAlign = TextAlign.End, maxLines = 1)
                        }
                    }
                }
            }
            Hairline()
        }
    }
}

@Composable
private fun E1rmCard(
    data: ProgressData, lift: String, content: ContentRepository, unit: WeightUnit, today: LocalDate,
    range: ProgressRange, table: Boolean, onLift: (String) -> Unit, onToggle: () -> Unit,
) {
    val name = content.exercise(lift)?.name ?: lift
    val points = data.e1rm[lift].orEmpty()
    // Scoped to the chosen range: 4W never speaks of 5 weeks.
    val insight = insightText(Insights.e1rmTrend(name, data.e1rmAll[lift].orEmpty(), today, unit, windowWeeks = range.weeks))
    val values = points.map { Units.fromKg(it.second, unit).toFloat() }
    val u = unitLabel(unit)
    val description = stringResource(
        R.string.a11y_chart_line, name, values.size,
        values.firstOrNull()?.let { estimateNumber(Units.toKg(it.toDouble(), unit), unit) } ?: "0",
        values.lastOrNull()?.let { estimateNumber(Units.toKg(it.toDouble(), unit), unit) } ?: "0", u,
    ) + " " + insight
    ChartCard(
        insight, table, onToggle,
        top = if (data.lifts.size > 1) {
            {
                ChipRow(Modifier.bleed(16.dp), selected = lift, fade = true, startPadding = 16.dp, endPadding = 16.dp, fadeColor = Kt.colors.surface) {
                    data.lifts.take(8).forEach { id ->
                        KtChip(content.exercise(id)?.name ?: id, { onLift(id) }, Modifier.chipKey(id), selected = id == lift, role = Role.RadioButton)
                    }
                }
            }
        } else null,
        chart = {
            LineChart(
                values, description, { v -> estimateNumber(Units.toKg(v.toDouble(), unit), unit) },
                // A date under each week's first point (UI re-check minor 11), where they fit.
                xLabels = points.mapIndexed { i, (d, _) ->
                    val week = d.with(java.time.DayOfWeek.MONDAY)
                    if (i == 0 || points[i - 1].first.with(java.time.DayOfWeek.MONDAY) != week || i == points.lastIndex) dayMonth(d).uppercase(Locale.getDefault()) else null
                },
            )
        },
        rows = {
            ChartTable(
                listOf(stringResource(R.string.progress_col_day), stringResource(if (largeText()) R.string.progress_col_estimate_short else R.string.progress_col_estimate, u)),
                points.asReversed().map { (d, kg) -> listOf(dayMonth(d), estimateNumber(kg, unit)) },
                best = points.asReversed().withIndex().maxByOrNull { it.value.second }?.index?.takeIf { points.size > 1 },
            )
        },
    )
}

/** Camera form for one move: the sentence, a line of % reps counted per session (or its table), move chips. */
@Composable
private fun FormCard(
    all: List<CameraFormSeries>, series: CameraFormSeries, content: ContentRepository, table: Boolean,
    onMove: (String) -> Unit, onToggle: () -> Unit,
) {
    val name = content.exercise(series.exerciseId)?.name ?: series.exerciseId
    val insight = insightText(CameraForm.insight(name, series))
    val p = series.points
    val values = p.map { it.percent.toFloat() }
    val description = stringResource(
        R.string.a11y_chart_form, name, p.size, (p.firstOrNull()?.percent ?: 0).toString(), (p.lastOrNull()?.percent ?: 0).toString(),
    ) + " " + insight
    ChartCard(
        insight, table, onToggle,
        top = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.progress_form_sub), style = Kt.type.bodyS, color = Kt.colors.inkMuted)
                if (all.size > 1) {
                    ChipRow(Modifier.bleed(16.dp), selected = series.exerciseId, fade = true, startPadding = 16.dp, endPadding = 16.dp, fadeColor = Kt.colors.surface) {
                        all.take(8).forEach { s ->
                            KtChip(content.exercise(s.exerciseId)?.name ?: s.exerciseId, { onMove(s.exerciseId) }, Modifier.chipKey(s.exerciseId), selected = s.exerciseId == series.exerciseId, role = Role.RadioButton)
                        }
                    }
                }
            }
        },
        chart = {
            LineChart(
                values, description, { v -> "${v.roundToInt()}%" },
                color = content.exercise(series.exerciseId)?.discipline?.let { Kt.colors.of(it).line } ?: Kt.colors.strength.line,
                xLabels = p.mapIndexed { i, pt -> if (i == 0 || i == p.lastIndex || pt.date.month != p[i - 1].date.month) dayMonth(pt.date).uppercase(Locale.getDefault()) else null },
            )
        },
        rows = {
            ChartTable(
                listOf(stringResource(R.string.progress_col_day), stringResource(R.string.progress_col_good), stringResource(R.string.progress_col_share)),
                p.asReversed().map { pt -> listOf(dayMonth(pt.date), "${pt.good}/${pt.attempts}", "${pt.percent}%") },
            )
        },
    )
}

@Composable
private fun VolumeCard(data: ProgressData, periods: List<Period>, range: ProgressRange, unit: WeightUnit, today: LocalDate, table: Boolean, onToggle: () -> Unit) {
    val insight = volumeInsight(periods, range, data.sessions, unit, today)
    val values = periods.map { Units.fromKg(it.volumeKg, unit).toFloat() }
    val u = unitLabel(unit)
    val soFar = stringResource(R.string.progress_so_far)
    val description = stringResource(R.string.a11y_chart_bars, periods.size, grouped(values.last().toDouble()), u) + " " + insight
    val monthly = range == ProgressRange.Y1
    ChartCard(
        insight, table, onToggle,
        chart = {
            BarChart(
                values, description, { grouped(it.toDouble()) },
                xLabels = periods.map { it.label },
                partialLast = if (periods.lastOrNull()?.partial == true) soFar.uppercase(Locale.getDefault()) else null,
            )
        },
        rows = {
            ChartTable(
                listOf(stringResource(if (monthly) R.string.progress_col_month else R.string.progress_col_week), stringResource(R.string.progress_col_volume, u)),
                periods.asReversed().filter { it.volumeKg > 0 }.map { p ->
                    listOf(periodName(p, monthly) + if (p.partial) " · $soFar" else "", grouped(Units.fromKg(p.volumeKg, unit)))
                },
            )
        },
    )
}

/** A table's first column: `16 Dec` for a week, `Dec 2025` for a month. */
private fun periodName(p: Period, monthly: Boolean): String =
    (if (monthly) p.start.format(java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault())) else dayMonth(p.start))
        .replace(' ', '\u00A0') // a date never breaks across lines ("30 / Nov")

@Composable
private fun MinutesCard(data: ProgressData, periods: List<Period>, range: ProgressRange, filter: Discipline?, today: LocalDate, table: Boolean, onToggle: () -> Unit) {
    val insight = minutesInsight(periods, range, filter, data.days, today)
    val order = DisciplineOrder
    val stacks = periods.map { p -> order.mapNotNull { d -> p.minutes[d]?.let { d to it.toFloat() } } }
    val used = order.filter { d -> periods.any { (it.minutes[d] ?: 0) > 0 } }
    val soFar = stringResource(R.string.progress_so_far)
    val monthly = range == ProgressRange.Y1
    val description = stringResource(R.string.a11y_chart_stacked, periods.size, used.map { disciplineLabel(it) }.joinToString(", ")) + " " + insight
    ChartCard(
        insight, table, onToggle,
        top = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                used.forEach { d -> PatternKey(d) }
            }
        },
        chart = {
            StackedBarChart(
                stacks, description, { it.roundToInt().toString() },
                xLabels = periods.map { it.label },
                partialLast = if (periods.lastOrNull()?.partial == true) soFar.uppercase(Locale.getDefault()) else null,
            )
        },
        rows = {
            ChartTable(
                listOf(stringResource(if (monthly) R.string.progress_col_month else R.string.progress_col_week)) + used.map { disciplineLabel(it) },
                periods.asReversed().filter { it.totalMinutes > 0 }.map { p ->
                    listOf(periodName(p, monthly) + if (p.partial) " · $soFar" else "") + used.map { (p.minutes[it] ?: 0).toString() }
                },
                markers = listOf<Discipline?>(null) + used,
            )
        },
    )
}

/** A legend key: the discipline's pattern swatch, marker and name. */
@Composable
private fun PatternKey(d: Discipline) {
    val c = Kt.colors
    val dc = c.of(d)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.size(width = 18.dp, height = 12.dp)) {
            drawPatternRect(d, dc.container, dc.line, Offset.Zero, size)
        }
        DisciplineTag(d)
    }
}

/**
 * The calendar strip (B8): 4 weeks as rows of seven tappable days; 3 months as compact rows; a year as
 * a strip of weeks. Days hold the markers of what was trained; today has the plumb line.
 */
@Composable
private fun Calendar(data: ProgressData, range: ProgressRange, today: LocalDate, zone: ZoneId, onWeek: (LocalDate) -> Unit, onDay: (LocalDate) -> Unit) {
    val c = Kt.colors
    val locale = Locale.getDefault()
    val summary = pluralStringResource(R.plurals.a11y_calendar, data.days.size, data.days.size)
    Column(Modifier.fillMaxWidth().clip(KtShape.card).background(c.surface).padding(horizontal = 8.dp, vertical = 12.dp)) {
        if (range == ProgressRange.Y1) {
            YearStrip(data, today, summary)
            return@Column
        }
        val tall = range == ProgressRange.W4
        val big = app.klabs.kinetry.ui.kit.largeText()
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            Spacer(Modifier.width(if (big) 46.dp else 52.dp))
            java.time.DayOfWeek.entries.forEach { d ->
                AnnotationText(d.getDisplayName(TextStyle.NARROW, locale), Modifier.weight(1f), textAlign = TextAlign.Center)
            }
        }
        Spacer(Modifier.height(4.dp))
        Column(if (tall) Modifier else Modifier.clearAndSetSemantics { contentDescription = summary }) {
            data.weeks.forEachIndexed { wi, w ->
                // In the 4-week view a day cell is narrower than 48dp, so the whole week row is the target:
                // it opens that week's sessions, and TalkBack reads the week as one line.
                val names = DisciplineOrder.associateWith { disciplineLabel(it) }
                val trained = (0L..6L).map { w.plusDays(it) }.filter { data.days[it].orEmpty().isNotEmpty() }
                val weekSpoken = stringResource(R.string.progress_week_of, dayMonth(w)) + ": " + if (trained.isEmpty()) stringResource(R.string.a11y_day_rest)
                else trained.joinToString(", ") { d ->
                    d.dayOfWeek.getDisplayName(TextStyle.FULL, locale) + " " + data.days[d].orEmpty().joinToString(" ") { names.getValue(it) }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (tall && trained.isNotEmpty()) {
                                Modifier.focusRing(KtShape.plate).clip(KtShape.plate).clickable(role = Role.Button) { if (trained.size == 1) onDay(trained[0]) else onWeek(w) }
                            } else Modifier,
                        )
                        .then(if (tall) Modifier.clearAndSetSemantics { contentDescription = weekSpoken; if (trained.isNotEmpty()) role = Role.Button } else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // At large text the label column is narrow: the day alone, with the month above it on
                    // the first row and wherever the month changes, so no row loses its month (minor 19).
                    val newMonth = wi == 0 || data.weeks[wi - 1].month != w.month
                    val label = when {
                        !big -> dayMonth(w).uppercase(locale)
                        newMonth -> w.month.getDisplayName(TextStyle.SHORT, locale).uppercase(locale) + "\n" + w.dayOfMonth
                        else -> "${w.dayOfMonth}"
                    }
                    AnnotationText(label, Modifier.width(if (big) 46.dp else 52.dp), maxLines = if (big) 2 else 1)
                    for (i in 0L..6L) {
                        val d = w.plusDays(i)
                        val ds = data.days[d].orEmpty()
                        DayCell(d, ds, d == today, d.isAfter(today), tall, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(date: LocalDate, ds: List<Discipline>, isToday: Boolean, future: Boolean, tall: Boolean, modifier: Modifier) {
    val c = Kt.colors
    Box(
        modifier
            .height(if (tall) 48.dp else 22.dp)
            .drawBehind {
                if (isToday) {
                    val x = size.width / 2
                    drawLine(c.ink, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                }
                val cy = size.height / 2
                when {
                    ds.isEmpty() -> if (!future) drawCircle(c.hairline, 1.5.dp.toPx(), Offset(size.width / 2, cy))
                    ds.size == 1 -> {
                        drawCircle(c.surface, 8.dp.toPx(), Offset(size.width / 2, cy))
                        drawMarker(ds[0], c.of(ds[0]).line, Offset(size.width / 2, cy), (if (tall) 12 else 9).dp.toPx())
                    }
                    else -> {
                        val ext = (if (tall) 9 else 7).dp.toPx()
                        val step = ext * 1.15f
                        val n = ds.size.coerceAtMost(3)
                        var x = size.width / 2 - step * (n - 1) / 2
                        drawRect(c.surface, Offset(x - ext, cy - ext), androidx.compose.ui.geometry.Size(step * (n - 1) + 2 * ext, 2 * ext))
                        ds.take(3).forEach { d -> drawMarker(d, c.of(d).line, Offset(x, cy), ext); x += step }
                    }
                }
            },
    )
}

/** A year as 52 columns of seven tiny days, each trained day its discipline's marker. */
@Composable
private fun YearStrip(data: ProgressData, today: LocalDate, summary: String) {
    val c = Kt.colors
    Canvas(Modifier.fillMaxWidth().height(84.dp).clearAndSetSemantics { contentDescription = summary }) {
        val cols = data.weeks.size
        val cell = size.width / cols
        val rowH = size.height / 7
        val rtl = layoutDirection == LayoutDirection.Rtl
        data.weeks.forEachIndexed { wi, w ->
            for (i in 0..6) {
                val d = w.plusDays(i.toLong())
                if (d.isAfter(today)) continue
                val x0 = cell * (wi + 0.5f)
                val x = if (rtl) size.width - x0 else x0
                val y = rowH * (i + 0.5f)
                val ds = data.days[d].orEmpty()
                if (ds.isEmpty()) drawCircle(c.hairline, 0.9.dp.toPx(), Offset(x, y))
                else drawMarker(ds[0], c.of(ds[0]).line, Offset(x, y), (minOf(cell, rowH) * 0.8f))
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    // Month initials under the weeks where each month starts, so the year reads left to right.
    val locale = Locale.getDefault()
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = Kt.type.annotation.copy(color = c.inkMuted)
    Canvas(Modifier.fillMaxWidth().height(18.dp).clearAndSetSemantics { }) {
        val cols = data.weeks.size
        val cell = size.width / cols
        val rtl = layoutDirection == LayoutDirection.Rtl
        var lastRight = -1f
        data.weeks.forEachIndexed { wi, w ->
            val first = wi == 0 || w.month != data.weeks[wi - 1].month
            if (!first) return@forEachIndexed
            // A month that only starts the strip with a week or two gets no letter (it would crowd the next).
            if (wi == 0 && data.weeks.take(3).drop(1).any { it.month != w.month }) return@forEachIndexed
            val m = w.plusDays(6).month.takeIf { wi == 0 } ?: w.month
            val name = m.getDisplayName(TextStyle.NARROW, locale).uppercase(locale)
            val l = measurer.measure(name, style.forScript(name))
            val x0 = cell * wi
            val x = if (rtl) size.width - x0 - l.size.width else x0
            if (x > lastRight) {
                drawText(l, topLeft = Offset(x.coerceAtMost(size.width - l.size.width), 0f))
                lastRight = x + l.size.width + 2.dp.toPx()
            }
        }
    }
}
