@file:OptIn(ExperimentalLayoutApi::class)

package app.klabs.kinetry.ui.screens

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.BodyRegion
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.Equipment
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.content.Level
import app.klabs.kinetry.ui.DisciplineOrder
import app.klabs.kinetry.ui.LibraryModel
import app.klabs.kinetry.ui.LibraryQuery
import app.klabs.kinetry.ui.disciplineLabel
import app.klabs.kinetry.ui.equipmentLabel
import app.klabs.kinetry.ui.equipmentShortRes
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.glyph.rememberGlyph
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.ChipRow
import app.klabs.kinetry.ui.kit.DisciplineMarker
import app.klabs.kinetry.ui.kit.EmptyState
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSearchField
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.levelLabel
import app.klabs.kinetry.ui.regionLabel
import app.klabs.kinetry.ui.sectionRes
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/** The mono meta line for a tile: `DB · HIPS · CAM`. */
@Composable
fun exerciseMeta(e: Exercise): String {
    val gear = e.equipment.firstOrNull { it != Equipment.NONE } ?: Equipment.NONE
    val parts = mutableListOf(stringResource(equipmentShortRes(gear)))
    e.regions.firstOrNull()?.let { parts += regionLabel(it) }
    if (e.hasCamera) parts += stringResource(R.string.meta_camera)
    return parts.joinToString(" · ")
}

/** TalkBack text for a tile or row: name, discipline, equipment, region, camera. */
@Composable
fun exerciseDescription(e: Exercise): String {
    val parts = mutableListOf(e.name, disciplineLabel(e.discipline))
    parts += e.equipment.map { equipmentLabel(it) }
    e.regions.forEach { parts += regionLabel(it) }
    if (e.hasCamera) parts += stringResource(R.string.filters_camera)
    return parts.joinToString(", ")
}

@Composable
fun LibraryScreen(
    repo: ContentRepository,
    query: LibraryQuery,
    onQueryChange: (LibraryQuery) -> Unit,
    onOpen: (Exercise) -> Unit,
    filtersOpen: Boolean = false,
) {
    val margin = screenMargin()
    var sheet by rememberSaveable { mutableStateOf(filtersOpen) }
    val groups = remember(repo, query) { LibraryModel.groups(repo, query) }
    val total = remember(groups) { groups.sumOf { it.exercises.size } }
    val asList = largeText() || LocalConfiguration.current.screenWidthDp < 360
    KtScreen(navBarInset = false) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = margin, end = margin, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Headline(stringResource(R.string.library_title), Modifier.weight(1f))
                // With a search or filter, the count is what's showing, not the whole library.
                val filtered = query.text.isNotBlank() || query.filter.disciplines.isNotEmpty() || query.sheetFilterCount > 0
                val shown = if (filtered) total else repo.exercises.size
                AnnotationText(
                    if (filtered) pluralStringResource(R.plurals.library_results, shown, shown)
                    else pluralStringResource(R.plurals.exercise_count, shown, shown),
                    Modifier.padding(bottom = 6.dp),
                )
            }
            KtSearchField(
                query.text, { onQueryChange(query.copy(text = it)) },
                stringResource(R.string.library_search_hint),
                Modifier.padding(horizontal = margin),
            )
            Spacer(Modifier.height(4.dp))
            // Disciplines scroll; Filters stays pinned at the end, so it is always in reach.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ChipRow(endPadding = 28.dp) {
                        KtChip(stringResource(R.string.library_all), { onQueryChange(query.withDiscipline(null)) }, selected = query.filter.disciplines.isEmpty(), role = Role.RadioButton)
                        DisciplineOrder.forEach { d ->
                            KtChip(disciplineLabel(d), { onQueryChange(query.withDiscipline(if (query.discipline == d) null else d)) }, selected = query.discipline == d, discipline = d, role = Role.RadioButton)
                        }
                    }
                    Box(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .size(width = 24.dp, height = 48.dp)
                            .background(Brush.horizontalGradient(listOf(Color.Transparent, Kt.colors.bg))),
                    )
                }
                val n = query.sheetFilterCount
                KtChip(
                    if (n > 0) stringResource(R.string.library_filters_count, n) else stringResource(R.string.library_filters),
                    { sheet = true },
                    Modifier.padding(start = 4.dp, end = margin),
                    selected = n > 0,
                    leadingIcon = KtIcons.Filters,
                    role = Role.Button,
                )
            }
            ActiveFilters(query, onQueryChange)
            if (groups.isEmpty()) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = margin)) {
                    EmptyState(
                        Vignettes.shrug,
                        noResultsSentence(query),
                        action = stringResource(R.string.library_clear_filters),
                        onAction = { onQueryChange(query.cleared()) },
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (asList) 1 else 2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = margin, end = margin, top = 8.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (asList) 8.dp else 20.dp),
                ) {
                    groups.forEachIndexed { gi, g ->
                        item(key = "h${g.section}", span = { GridItemSpan(maxLineSpan) }) {
                            val label = g.section?.let { stringResource(sectionRes(it)) }
                                ?: pluralStringResource(R.plurals.library_results, total, total)
                            SectionHeader(label, Modifier.padding(top = if (gi == 0) 0.dp else 12.dp), trailing = if (g.section != null) "${g.exercises.size}" else null)
                        }
                        // In sections the discipline is already named; ranked search results mark it.
                        val mixed = g.section == null
                        items(g.exercises, key = { it.id }) { e ->
                            if (asList) ExerciseRow(e, showMarker = mixed) { onOpen(e) } else ExerciseTile(e, showDiscipline = mixed) { onOpen(e) }
                        }
                    }
                }
            }
        }
    }
    if (sheet) FiltersSheet(repo, query, onApply = { onQueryChange(it); sheet = false }, onDismiss = { sheet = false })
}

@Composable
private fun ActiveFilters(query: LibraryQuery, onQueryChange: (LibraryQuery) -> Unit) {
    val f = query.filter
    if (query.sheetFilterCount == 0) return
    val remove = stringResource(R.string.library_remove_filter)
    ChipRow(Modifier.padding(bottom = 4.dp)) {
        f.equipment.sortedBy { it.ordinal }.forEach { e ->
            val label = equipmentLabel(e)
            KtChip(label, { onQueryChange(query.copy(filter = f.copy(equipment = f.equipment - e))) }, removable = true, description = "$remove: $label")
        }
        f.regions.sortedBy { it.ordinal }.forEach { r ->
            val label = regionLabel(r)
            KtChip(label, { onQueryChange(query.copy(filter = f.copy(regions = f.regions - r))) }, removable = true, description = "$remove: $label")
        }
        f.levels.sortedBy { it.ordinal }.forEach { l ->
            val label = levelLabel(l)
            KtChip(label, { onQueryChange(query.copy(filter = f.copy(levels = f.levels - l))) }, removable = true, description = "$remove: $label")
        }
        if (f.cameraOnly) {
            val label = stringResource(R.string.filters_camera_short)
            KtChip(label, { onQueryChange(query.copy(filter = f.copy(cameraOnly = false))) }, removable = true, leadingIcon = KtIcons.Camera, description = "$remove: $label")
        }
    }
}

/** "Nothing matches 'kettlebell flow' with Equipment: Bands." */
@Composable
private fun noResultsSentence(q: LibraryQuery): String {
    val f = q.filter
    val parts = mutableListOf<String>()
    f.disciplines.forEach { parts += disciplineLabel(it) }
    if (f.equipment.isNotEmpty()) parts += stringResource(R.string.filters_equipment) + ": " + f.equipment.sortedBy { it.ordinal }.map { equipmentLabel(it) }.joinToString(", ")
    if (f.regions.isNotEmpty()) parts += stringResource(R.string.filters_region) + ": " + f.regions.sortedBy { it.ordinal }.map { regionLabel(it) }.joinToString(", ")
    if (f.levels.isNotEmpty()) parts += stringResource(R.string.filters_level) + ": " + f.levels.sortedBy { it.ordinal }.map { levelLabel(it) }.joinToString(", ")
    if (f.cameraOnly) parts += stringResource(R.string.filters_camera)
    val filters = parts.joinToString("; ")
    val text = q.text.trim()
    return when {
        text.isNotEmpty() && filters.isNotEmpty() -> stringResource(R.string.library_empty_query_filters, text, filters)
        text.isNotEmpty() -> stringResource(R.string.library_empty_query, text)
        else -> stringResource(R.string.library_empty_filters, filters)
    }
}

/** A grid tile: 1:1 glyph plate, name (2 lines max), mono meta line (with the discipline in mixed results). */
@Composable
fun ExerciseTile(e: Exercise, showDiscipline: Boolean = false, onClick: () -> Unit) {
    val c = Kt.colors
    val desc = exerciseDescription(e)
    Column(
        Modifier
            .fillMaxWidth()
            .focusRing(KtShape.plate)
            .clip(KtShape.plate)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = desc },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            PoseGlyph(rememberGlyph(e), Modifier.fillMaxSize(), discipline = e.discipline, motion = GlyphMotion.Still(1))
            if (e.hasCamera) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).clip(CircleShape).background(c.surface),
                    contentAlignment = Alignment.Center,
                ) { Icon(KtIcons.Camera, null, tint = c.ink, modifier = Modifier.size(16.dp)) }
            }
        }
        Text(e.name, style = Kt.type.titleS, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (showDiscipline) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DisciplineMarker(e.discipline)
                AnnotationText(disciplineLabel(e.discipline) + " · " + exerciseMeta(e), maxLines = 1)
            }
        } else {
            AnnotationText(exerciseMeta(e), maxLines = 1)
        }
    }
}

/** A list row: 72dp glyph and text, for large text, narrow windows and session lists. */
@Composable
fun ExerciseRow(e: Exercise, trailing: String? = null, showMarker: Boolean = true, onClick: () -> Unit) {
    val c = Kt.colors
    val desc = exerciseDescription(e) + (trailing?.let { ", $it" } ?: "")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .focusRing(KtShape.control)
            .clip(KtShape.control)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = desc }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PoseGlyph(rememberGlyph(e), Modifier.size(72.dp), discipline = e.discipline, motion = GlyphMotion.Still(1), stroke = 2.5.dp, padding = 8.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(e.name, style = Kt.type.titleS, color = c.ink)
            if (showMarker) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DisciplineMarker(e.discipline)
                    AnnotationText(disciplineLabel(e.discipline) + " · " + (trailing ?: exerciseMeta(e)))
                }
            } else {
                AnnotationText(trailing ?: exerciseMeta(e))
            }
        }
    }
}

@Composable
fun FiltersSheet(
    repo: ContentRepository,
    query: LibraryQuery,
    onApply: (LibraryQuery) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(query) }
    val count = remember(draft) { LibraryModel.results(repo, draft).size }
    val f = draft.filter
    KtSheet(onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            SheetTitle(stringResource(R.string.filters_title))
            SectionHeader(stringResource(R.string.filters_equipment))
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Equipment.entries.forEach { e ->
                    val on = e in f.equipment
                    KtChip(equipmentLabel(e), { draft = draft.copy(filter = f.copy(equipment = if (on) f.equipment - e else f.equipment + e)) }, selected = on, showCheck = true)
                }
            }
            Spacer(Modifier.height(20.dp))
            SectionHeader(stringResource(R.string.filters_region))
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BodyRegion.entries.forEach { r ->
                    val on = r in f.regions
                    KtChip(regionLabel(r), { draft = draft.copy(filter = f.copy(regions = if (on) f.regions - r else f.regions + r)) }, selected = on, showCheck = true)
                }
            }
            Spacer(Modifier.height(20.dp))
            SectionHeader(stringResource(R.string.filters_level))
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Level.entries.forEach { l ->
                    val on = l in f.levels
                    KtChip(levelLabel(l), { draft = draft.copy(filter = f.copy(levels = if (on) f.levels - l else f.levels + l)) }, selected = on, showCheck = true)
                }
            }
            Spacer(Modifier.height(12.dp))
            KtRow(
                stringResource(R.string.filters_camera),
                subtitle = stringResource(R.string.filters_camera_sub),
                checked = f.cameraOnly,
                onCheckedChange = { draft = draft.copy(filter = f.copy(cameraOnly = it)) },
                leading = { Icon(KtIcons.Camera, null, tint = Kt.colors.ink) },
                horizontalPadding = 0.dp,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            KtButton(
                stringResource(R.string.filters_clear_all),
                { draft = draft.copy(filter = f.copy(equipment = emptySet(), regions = emptySet(), levels = emptySet(), cameraOnly = false)) },
                style = KtButtonStyle.Ghost,
            )
            KtButton(
                pluralStringResource(R.plurals.filters_show_results, count, count),
                { onApply(draft) },
                Modifier.weight(1f),
                tall = true,
                enabled = count > 0,
            )
        }
    }
}
