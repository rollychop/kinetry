package app.klabs.kinetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.content.Measure
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.content.RepRange
import app.klabs.kinetry.core.log.CustomPlanData
import app.klabs.kinetry.core.log.CustomPlans
import app.klabs.kinetry.ui.DisciplineOrder
import app.klabs.kinetry.ui.dayLabel
import app.klabs.kinetry.ui.disciplineLabel
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.rememberGlyph
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.DragHandle
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSearchField
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.PillStepper
import app.klabs.kinetry.ui.kit.ReorderList
import app.klabs.kinetry.ui.kit.RepeatButton
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.player.DangerButton
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import androidx.compose.foundation.layout.PaddingValues

/** A move in the builder with a key that survives reordering. */
private data class Slot(val uid: Int, val item: ProgramItem)

/** "Day A", "Day B"… for the builder's days. */
private fun dayName(i: Int) = "Day " + ('A' + i)

/** A new item for [e]: 3 × 10 for counted moves, its own hold for timed ones. */
fun builderItem(e: Exercise, defaultRestSec: Int): ProgramItem = when {
    e.measure == Measure.REPS -> ProgramItem(e.id, sets = 3, reps = "10", restSec = defaultRestSec)
    e.discipline == Discipline.CARDIO -> ProgramItem(e.id, sets = 1, holdSec = e.defaultHoldSec ?: 300, perSide = e.sides, restSec = 0)
    e.discipline == Discipline.STRENGTH -> ProgramItem(e.id, sets = 3, holdSec = e.defaultHoldSec ?: 30, perSide = e.sides, restSec = 45)
    else -> ProgramItem(e.id, sets = 1, holdSec = e.defaultHoldSec ?: 30, perSide = e.sides, restSec = 0)
}

/**
 * The custom plan builder (B8 Plans): a name, how many weeks, days as tabs, and each day's moves with
 * sets, reps or hold and rest. Drag the handle to reorder (TalkBack: Move up / Move down), add moves
 * from a Library picker, remove with ×. Save needs a name and a move on every day.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanBuilderScreen(
    initial: CustomPlanData?,
    content: ContentRepository,
    defaultRestSec: Int,
    onSave: (CustomPlanData) -> Unit,
    onBack: () -> Unit,
    onDelete: (() -> Unit)? = null,
    pickerOpen: Boolean = false,
) {
    val c = Kt.colors
    val margin = screenMargin()
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var weeks by rememberSaveable { mutableIntStateOf(initial?.weeks ?: 6) }
    val uids = remember { java.util.concurrent.atomic.AtomicInteger() }
    fun slots(items: List<ProgramItem>): List<Slot> = items.map { Slot(uids.getAndIncrement(), it) }
    var days by remember {
        mutableStateOf((initial?.days?.takeIf { it.isNotEmpty() } ?: listOf(ProgramDay(dayName(0), items = emptyList()))).map { it.name to slots(it.items) })
    }
    var dayIndex by rememberSaveable { mutableIntStateOf(0) }
    var picker by rememberSaveable { mutableStateOf(pickerOpen) }
    var menu by rememberSaveable { mutableStateOf(false) }
    val currentName = days[dayIndex.coerceIn(0, days.lastIndex)].first
    val slotsNow = days[dayIndex.coerceIn(0, days.lastIndex)].second
    val plan = CustomPlanData(initial?.id ?: 0, name.trim(), weeks, days.map { (n, sl) -> ProgramDay(n, items = sl.map { it.item }) }, initial?.createdAt ?: 0)
    val valid = CustomPlans.isValid(plan)

    fun setSlots(list: List<Slot>) {
        days = days.mapIndexed { i, d -> if (i == dayIndex) d.first to list else d }
    }

    KtScreen(
        topBar = {
            KtTopBar(onBack = onBack, annotation = stringResource(if (initial == null) R.string.builder_new else R.string.builder_edit)) {
                if (onDelete != null) KtIconButton(Icons.Filled.MoreVert, stringResource(R.string.plan_more), { menu = true })
            }
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(c.bg)) {
                Hairline()
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!valid) {
                        Text(stringResource(R.string.builder_needs), style = Kt.type.bodyS, color = c.inkMuted, textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 6.dp))
                    }
                    KtButton(stringResource(R.string.builder_save), { onSave(plan) }, Modifier.fillMaxWidth(), tall = true, enabled = valid)
                }
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(if (initial == null) R.string.builder_title_new else R.string.builder_title_edit),
                style = Kt.type.headline, color = c.ink, modifier = Modifier.semantics { heading() },
            )
            NameField(name) { name = it.take(60) }
            PillStepper(
                weeks, { weeks = it }, 1..CustomPlans.MAX_WEEKS,
                pluralStringResource(R.plurals.plan_weeks, weeks, weeks), stringResource(R.string.builder_weeks_name),
                caption = stringResource(R.string.builder_weeks),
                shown = pluralStringResource(R.plurals.plan_weeks, weeks, weeks),
            )
            SectionHeader(stringResource(R.string.builder_days), trailing = stringResource(R.string.plan_per_week, days.size))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                days.forEachIndexed { i, (n, sl) ->
                    KtChip(dayLabel(n) + " · " + sl.size, { dayIndex = i }, selected = i == dayIndex, role = Role.Tab)
                }
                if (days.size < CustomPlans.MAX_DAYS) {
                    KtChip(stringResource(R.string.builder_add_day), {
                        days = days + (dayName(days.size) to emptyList<Slot>())
                        dayIndex = days.lastIndex
                    }, leadingIcon = Icons.Filled.Add, role = Role.Button)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnnotationText(dayLabel(currentName) + ANNOTATION_SEP + pluralStringResource(R.plurals.exercise_count, slotsNow.size, slotsNow.size), Modifier.weight(1f))
                if (days.size > 1) {
                    KtButton(stringResource(R.string.builder_remove_day), {
                        days = days.filterIndexed { i, _ -> i != dayIndex }.mapIndexed { i, d -> dayName(i) to d.second }
                        dayIndex = (dayIndex - 1).coerceAtLeast(0)
                    }, style = KtButtonStyle.Ghost)
                }
            }
            if (slotsNow.isEmpty()) {
                Text(stringResource(R.string.builder_day_empty), style = Kt.type.body, color = c.inkMuted)
            }
            ReorderList(
                slotsNow,
                keyOf = { it.uid },
                onMove = { from, to -> setSlots(CustomPlans.moved(days[dayIndex].second, from, to)) },
            ) { index, slot, handle ->
                val ex = content.exercise(slot.item.exerciseId)
                if (ex != null) {
                    ItemCard(
                        ex, slot.item, handle,
                        onChange = { changed -> setSlots(days[dayIndex].second.map { if (it.uid == slot.uid) it.copy(item = changed) else it }) },
                        onRemove = { setSlots(days[dayIndex].second.filter { it.uid != slot.uid }) },
                    )
                }
            }
            KtButton(stringResource(R.string.builder_add_moves), { picker = true }, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, icon = Icons.Filled.Add, tall = true)
        }
    }
    if (picker) {
        LibraryPicker(content, already = slotsNow.map { it.item.exerciseId }.toSet(), onDismiss = { picker = false }) { picked ->
            setSlots(days[dayIndex].second + slots(picked.map { builderItem(it, defaultRestSec) }))
            picker = false
        }
    }
    if (menu && onDelete != null) {
        KtSheet({ menu = false }) {
            SheetTitle(stringResource(R.string.builder_delete_title, plan.name.ifBlank { stringResource(R.string.builder_untitled) }), stringResource(R.string.builder_delete_body))
            DangerButton(stringResource(R.string.builder_delete), { menu = false; onDelete() })
            Spacer(Modifier.height(8.dp))
            KtButton(stringResource(R.string.finish_keep), { menu = false }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
        }
    }
}

@Composable
private fun NameField(value: String, onChange: (String) -> Unit) {
    val c = Kt.colors
    val label = stringResource(R.string.builder_name)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AnnotationText(label)
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            textStyle = Kt.type.title.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().focusRing(KtShape.control).semantics { contentDescription = label },
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(KtShape.control).background(c.surfaceSunk)
                        .border(1.dp, c.outline, KtShape.control).padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) Text(stringResource(R.string.builder_name_hint), style = Kt.type.title, color = c.inkMuted)
                    inner()
                }
            },
        )
    }
}

/** One move in a day: handle, figure, name, remove, and its numbers as small steppers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemCard(ex: Exercise, item: ProgramItem, handle: Modifier, onChange: (ProgramItem) -> Unit, onRemove: () -> Unit) {
    val c = Kt.colors
    val reps = item.repRange
    Column(
        Modifier.fillMaxWidth().clip(KtShape.card).background(c.surface).padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DragHandle(handle)
            PoseGlyph(rememberGlyph(ex), Modifier.size(44.dp), discipline = ex.discipline, motion = GlyphMotion.Still(1), stroke = 2.dp, padding = 4.dp)
            Column(Modifier.weight(1f)) {
                Text(ex.name, style = Kt.type.titleS, color = c.ink)
                AnnotationText(itemPrescription(item))
            }
            KtIconButton(Icons.Filled.Close, stringResource(R.string.builder_remove, ex.name), onRemove)
        }
        FlowRow(Modifier.padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniStepper(stringResource(R.string.builder_sets), item.sets.toString(), stringResource(R.string.builder_sets).lowercase(),
                { onChange(item.copy(sets = (item.sets - 1).coerceAtLeast(1))) }, { onChange(item.copy(sets = (item.sets + 1).coerceAtMost(20))) })
            if (reps != null || item.holdSec == null) {
                val n = reps?.max ?: 10
                MiniStepper(stringResource(R.string.player_reps), n.toString(), stringResource(R.string.player_reps).lowercase(),
                    { onChange(item.copy(reps = RepRange((n - 1).coerceAtLeast(1), (n - 1).coerceAtLeast(1)).toString())) },
                    { onChange(item.copy(reps = RepRange((n + 1).coerceAtMost(100), (n + 1).coerceAtMost(100)).toString())) })
            } else {
                val h = item.holdSec ?: 30
                MiniStepper(stringResource(R.string.player_hold), stringResource(R.string.unit_seconds_n, h), stringResource(R.string.player_seconds_name),
                    { onChange(item.copy(holdSec = (h - 5).coerceAtLeast(5), holdSecMax = null)) },
                    { onChange(item.copy(holdSec = (h + 5).coerceAtMost(3600), holdSecMax = null)) })
            }
            MiniStepper(stringResource(R.string.builder_rest), stringResource(R.string.unit_seconds_n, item.restSec), stringResource(R.string.builder_rest).lowercase(),
                { onChange(item.copy(restSec = (item.restSec - 15).coerceAtLeast(0))) }, { onChange(item.copy(restSec = (item.restSec + 15).coerceAtMost(600))) })
        }
    }
}

/** Caption over − value +, the buttons 48dp. */
@Composable
private fun MiniStepper(label: String, value: String, name: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    val c = Kt.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AnnotationText(label)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RepeatButton("−", stringResource(R.string.player_less, name), onMinus, size = 48.dp)
            Text(value, style = Kt.type.titleS, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.width(52.dp).semantics { stateDescription = value })
            RepeatButton("+", stringResource(R.string.player_more, name), onPlus, size = 48.dp)
        }
    }
}

/** Picks moves from the Library: search, discipline chips, tick several, add them in one go. */
@Composable
fun LibraryPicker(content: ContentRepository, already: Set<String>, onDismiss: () -> Unit, onAdd: (List<Exercise>) -> Unit) {
    val c = Kt.colors
    var query by rememberSaveable { mutableStateOf("") }
    var discipline by rememberSaveable { mutableStateOf<Discipline?>(null) }
    var picked by remember { mutableStateOf(listOf<String>()) }
    val results = remember(query, discipline) {
        content.search(query, app.klabs.kinetry.core.content.ContentFilter(disciplines = discipline?.let { setOf(it) } ?: emptySet()))
    }
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.builder_pick_title))
        KtSearchField(query, { query = it }, stringResource(R.string.library_search_hint))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KtChip(stringResource(R.string.library_all), { discipline = null }, selected = discipline == null, role = Role.RadioButton)
            DisciplineOrder.forEach { d -> KtChip(disciplineLabel(d), { discipline = if (discipline == d) null else d }, selected = discipline == d, discipline = d, role = Role.RadioButton) }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 520.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
            items(results, key = { it.id }) { e ->
                val on = e.id in picked
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .toggleable(on, role = Role.Checkbox) { picked = if (it) picked + e.id else picked - e.id }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PoseGlyph(rememberGlyph(e), Modifier.size(52.dp), discipline = e.discipline, motion = GlyphMotion.Still(1), stroke = 2.dp, padding = 5.dp)
                    Column(Modifier.weight(1f)) {
                        Text(e.name, style = Kt.type.titleS, color = c.ink)
                        val note = if (e.id in already) ANNOTATION_SEP + stringResource(R.string.builder_in_day) else ""
                        AnnotationText(disciplineLabel(e.discipline) + ANNOTATION_SEP + exerciseMeta(e) + note)
                    }
                    Box(
                        Modifier.size(28.dp).clip(KtShape.plate)
                            .then(if (on) Modifier.background(c.ink) else Modifier.border(1.5.dp, c.outline, KtShape.plate)),
                        contentAlignment = Alignment.Center,
                    ) { if (on) Icon(Icons.Filled.Check, null, tint = c.bg, modifier = Modifier.size(18.dp)) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        KtButton(
            if (picked.isEmpty()) stringResource(R.string.builder_pick_none) else pluralStringResource(R.plurals.builder_add_n, picked.size, picked.size),
            { onAdd(picked.mapNotNull(content::exercise)) }, Modifier.fillMaxWidth(), tall = true, enabled = picked.isNotEmpty(),
        )
    }
}
