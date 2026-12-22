package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.SearchRow
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.PlateWithItems
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.EmptyState
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSearchField
import app.klabs.kinetry.ui.kit.KtTabs
import app.klabs.kinetry.ui.kit.KtToastHost
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.ToastState
import app.klabs.kinetry.ui.kit.UnitGlyphs
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/** What food search can ask for. */
interface SearchActions {
    fun query(q: String) {}
    fun tab(t: SearchTab) {}
    fun open(choice: FoodChoice) {}
    fun add(choice: FoodChoice) {}
    fun star(choice: FoodChoice, on: Boolean) {}
    fun openPlate(plate: PlateWithItems) {}
    fun addPlate(plate: PlateWithItems) {}
    fun openCustom(food: CustomFood) {}
    fun quickAdd() {}
    fun newCustom(name: String) {}
    fun download() {}
    fun back() {}
}

/**
 * Food search (§2.3): a pinned field, Recent · Favourites · My foods under it, 72dp result rows with the Hindi name,
 * a mono per-portion line, a source annotation only for non-Kinetry sources, a diet annotation only when known, a
 * star, and a one-tap + on foods logged before. After Add the search stays open on the same slot.
 */
@Composable
fun SearchScreen(
    state: SearchUi,
    packInstalled: Boolean,
    downloadBytes: Long?,
    showKcal: Boolean,
    actions: SearchActions,
    toast: ToastState = rememberToast(),
) {
    val margin = screenMargin()
    Box(Modifier.fillMaxSize()) {
        KtScreen(
            topBar = {
                Column {
                    KtTopBar(onBack = actions::back, annotation = stringResource(R.string.food_search_to, slotLabel(state.slot))) {
                        KtIconButton(Icons.Filled.Edit, stringResource(R.string.food_quick_add), actions::quickAdd)
                    }
                    KtSearchField(state.query, actions::query, stringResource(R.string.food_search_hint), Modifier.padding(horizontal = margin))
                    if (state.query.isBlank()) {
                        KtTabs(
                            listOf(
                                SearchTab.RECENT to stringResource(R.string.food_tab_recent),
                                SearchTab.FAVOURITES to stringResource(R.string.food_tab_favourites),
                                SearchTab.MINE to stringResource(R.string.food_tab_mine),
                            ),
                            state.tab, actions::tab, Modifier.padding(horizontal = margin),
                        )
                    }
                }
            },
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, top = 8.dp, bottom = 32.dp)) {
                if (state.query.isNotBlank()) {
                    if (state.searched && state.results.isEmpty()) {
                        item {
                            if (!packInstalled) NoPack(downloadBytes, actions)
                            else NoMatch(state.query, actions)
                        }
                    }
                    items(state.results, key = { row -> rowKey(row) }) { row ->
                        when (row) {
                            is SearchRow.PlateRow -> PlateRow(row.plate, showKcal, actions)
                            is SearchRow.FoodRow -> FoodRow(
                                row.choice, showKcal, star = row.choice.ref in state.favouriteRefs,
                                plus = row.loggedBefore || row.choice.source == "custom", actions = actions,
                            )
                        }
                        Hairline()
                    }
                    if (!packInstalled && state.results.isNotEmpty()) item { NoPack(downloadBytes, actions) }
                } else when (state.tab) {
                    SearchTab.RECENT -> {
                        if (state.recent.isEmpty()) item {
                            if (!packInstalled) NoPack(downloadBytes, actions)
                            else EmptyState(Vignettes.restDay, stringResource(R.string.food_empty_recent), frame = 1)
                        }
                        items(state.recent, key = { it.choice.ref ?: it.choice.name }) { r ->
                            FoodRow(r.choice, showKcal, r.favourite, plus = true, actions = actions)
                            Hairline()
                        }
                    }
                    SearchTab.FAVOURITES -> {
                        if (state.favourites.isEmpty()) item { EmptyState(Vignettes.shrug, stringResource(R.string.food_empty_favourites)) }
                        items(state.favourites, key = { it.choice.ref ?: it.choice.name }) { r ->
                            FoodRow(r.choice, showKcal, true, plus = true, actions = actions)
                            Hairline()
                        }
                    }
                    SearchTab.MINE -> {
                        if (state.customs.isEmpty() && state.plates.isEmpty()) item {
                            EmptyState(Vignettes.shrug, stringResource(R.string.food_empty_mine), action = stringResource(R.string.food_add_my_food), onAction = { actions.newCustom("") }, actionStyle = KtButtonStyle.Outlined)
                        }
                        items(state.plates, key = { "plate-${it.plate.id}" }) { p ->
                            PlateRow(p, showKcal, actions)
                            Hairline()
                        }
                        items(state.customs, key = { "custom-${it.id}" }) { f ->
                            FoodRow(FoodChoice.fromCustom(f), showKcal, "custom:${f.id}" in state.favouriteRefs, plus = true, actions = actions, onOpen = { actions.openCustom(f) })
                            Hairline()
                        }
                        if (state.customs.isNotEmpty() || state.plates.isNotEmpty()) item {
                            KtButton(stringResource(R.string.food_add_my_food), { actions.newCustom("") }, Modifier.padding(top = 16.dp), style = KtButtonStyle.Outlined, icon = Icons.Filled.Add)
                        }
                    }
                }
            }
        }
        KtToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
}

private fun rowKey(row: SearchRow): String = when (row) {
    is SearchRow.PlateRow -> "plate-${row.plate.plate.id}"
    is SearchRow.FoodRow -> row.choice.ref ?: row.choice.name
}

/** A food row: 72dp (wraps to 3 lines at 1.6×), name, Hindi name, mono per-portion line, annotations, star, +. */
@Composable
fun FoodRow(
    choice: FoodChoice,
    showKcal: Boolean,
    star: Boolean,
    plus: Boolean,
    actions: SearchActions,
    onOpen: () -> Unit = { actions.open(choice) },
) {
    val c = Kt.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .focusRing(KtShape.plate)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(displayName(choice.name, choice.nameHi), style = Kt.type.titleS, color = c.ink)
            secondName(choice.name, choice.nameHi)?.let { Text(it, style = Kt.type.bodyS, color = c.inkMuted) }
            val tags = listOfNotNull(sourceLabel(choice.source), dietTagLabel(choice.dietTag))
            AnnotationText((listOf(perPortionLine(choice, showKcal)) + tags).joinToString(ANNOTATION_SEP))
        }
        if (choice.ref != null) {
            KtIconButton(
                if (star) Icons.Filled.Star else Icons.Outlined.Star,
                stringResource(if (star) R.string.food_unfavourite else R.string.food_favourite),
                { actions.star(choice, !star) },
                tint = if (star) c.ink else c.inkMuted,
            )
        }
        if (plus) {
            KtIconButton(Icons.Filled.Add, stringResource(R.string.food_add_one, displayName(choice.name, choice.nameHi)), { actions.add(choice) })
        }
    }
}

@Composable
private fun PlateRow(plate: PlateWithItems, showKcal: Boolean, actions: SearchActions) {
    val c = Kt.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .focusRing(KtShape.plate)
            .clickable(role = Role.Button) { actions.openPlate(plate) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(UnitGlyphs.Plate, null, tint = c.inkMuted, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(plate.plate.name, style = Kt.type.titleS, color = c.ink)
            val parts = buildList {
                add(stringResource(R.string.food_plate_items, plate.items.size))
                if (showKcal) add(stringResource(R.string.food_kcal_approx, DietFormat.int(plate.items.sumOf { it.kcal })))
            }
            AnnotationText(parts.joinToString(ANNOTATION_SEP))
        }
        KtIconButton(Icons.Filled.Add, stringResource(R.string.food_add_one, plate.plate.name), { actions.addPlate(plate) })
    }
}

/** Search before the base pack (§2.11): quick add still works. */
@Composable
private fun NoPack(downloadBytes: Long?, actions: SearchActions) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EmptyState(Vignettes.restDay, stringResource(R.string.food_empty_nopack), frame = 1)
        if (downloadBytes != null) {
            KtButton(stringResource(R.string.food_download_size, DietFormat.mb(downloadBytes)), actions::download)
        }
        KtButton(stringResource(R.string.food_quick_add), actions::quickAdd, style = KtButtonStyle.Outlined)
    }
}

/** No results: shrug, "No match for 'xyz'.", Add as my food and Quick add. */
@Composable
private fun NoMatch(query: String, actions: SearchActions) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EmptyState(Vignettes.shrug, stringResource(R.string.food_no_match, query))
        KtButton(stringResource(R.string.food_add_as_mine), { actions.newCustom(query) })
        KtButton(stringResource(R.string.food_quick_add), actions::quickAdd, style = KtButtonStyle.Outlined)
    }
}
