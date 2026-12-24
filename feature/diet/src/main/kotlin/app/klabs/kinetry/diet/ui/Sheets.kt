@file:OptIn(ExperimentalLayoutApi::class)

package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.OilLevel
import app.klabs.kinetry.core.diet.Portions
import app.klabs.kinetry.core.diet.SizeTag
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.Serving
import app.klabs.kinetry.diet.data.user.PlateWithItems
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.PillStepper
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.TickRuler
import app.klabs.kinetry.ui.kit.UnitGlyphs
import app.klabs.kinetry.ui.theme.Kt
import kotlin.math.roundToInt

/**
 * The serving sheet (§2.4): unit chips with glyphs, count chips 1 · 2 · 3 · 4 for counted units, a half-step
 * stepper, S · M · L where the unit has sizes, a grams ruler (editing grams switches the unit to g), oil level for
 * cooked dishes, a live preview recomputed from per-100 g values, slot chips, and Add to <slot> (Save + Delete
 * when editing).
 */
@Composable
fun ServingSheet(
    choice: FoodChoice,
    initial: Serving,
    slot: MealSlot,
    slots: List<MealSlot>,
    showKcal: Boolean,
    onAdd: (Serving, MealSlot) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    /** Nutrient grams in the preview; off in the diary without numbers. */
    showNutrients: Boolean = showKcal,
) {
    KtSheet(onDismiss) {
        ServingContent(choice, initial, slot, slots, showKcal, onAdd, onDelete, showNutrients)
    }
}

/** The sheet's content on its own, for screenshots of the open sheet. */
@Composable
fun ServingContent(
    choice: FoodChoice,
    initial: Serving,
    slot: MealSlot,
    slots: List<MealSlot>,
    showKcal: Boolean,
    onAdd: (Serving, MealSlot) -> Unit,
    onDelete: (() -> Unit)? = null,
    showNutrients: Boolean = showKcal,
) {
    app.klabs.kinetry.ui.session.HoldsSession(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.DIET_EDIT)
    val c = Kt.colors
    var serving by remember(choice, initial) { mutableStateOf(initial) }
    var target by remember(slot) { mutableStateOf(slot) }
    val unit = choice.unit(serving.unit)
    val counted = Portions.isCountUnit(serving.unit)
    // The choices scroll; the preview and Add / Save stay pinned under them (never below the fold).
    Column(Modifier.fillMaxWidth()) {
    Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        val annotation = listOfNotNull(sourceLabel(choice.source), if (choice.isEstimate) stringResource(R.string.food_estimate) else null)
            .joinToString(ANNOTATION_SEP).ifEmpty { null }
        SheetTitle(displayName(choice.name, choice.nameHi), secondName(choice.name, choice.nameHi), annotation)
        // The ODbL asks for attribution wherever its data is shown (§8.2).
        if (choice.source == "off") {
            Text(stringResource(R.string.food_off_attribution), style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.padding(bottom = 12.dp))
        }

        // Units
        if (choice.units.size > 1) {
            AnnotationText(stringResource(R.string.food_sheet_unit))
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                choice.units.forEach { u ->
                    val label = if (u.unit == "serving" && u.labelEn.isNotBlank()) u.labelEn else unitName(u.unit)
                    KtChip(
                        label,
                        {
                            serving = if (u.unit == "g") {
                                Serving("g", (choice.grams(serving) ?: 100.0).let { Portions.snapGrams(it).toDouble() }, null, serving.oil)
                            } else Serving(u.unit, 1.0, null, serving.oil)
                        },
                        selected = u.unit == serving.unit,
                        leadingIcon = UnitGlyphs.of(u.unit),
                        role = Role.RadioButton,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        // Quantity
        if (serving.unit == "g" || serving.unit == "ml") {
            val g = serving.count.roundToInt().coerceIn(5, 1000)
            TickRuler(
                value = g - g % 5, range = 5..maxOf(500, ((g / 100) + 2) * 100).coerceAtMost(1000), step = 5,
                isMajor = { it % 50 == 0 },
                onValueChange = { serving = serving.copy(count = it.toDouble()) },
                readout = stringResource(R.string.food_grams_approx, g.toString()),
                description = stringResource(R.string.food_sheet_grams),
                tickLabel = { it.toString() },
                stepUnit = " " + stringResource(R.string.food_unit_g),
            )
        } else {
            if (counted) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 3, 4).forEach { n ->
                        KtChip(
                            unitAmount(serving.unit, n.toDouble()),
                            { serving = serving.copy(count = n.toDouble()) },
                            selected = serving.count == n.toDouble(),
                            role = Role.RadioButton,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            val halves = (serving.count * 2).roundToInt().coerceIn(1, 20)
            PillStepper(
                value = halves,
                onChange = { serving = serving.copy(count = it / 2.0) },
                range = 1..20,
                spoken = unitAmount(serving.unit, halves / 2.0),
                name = if (serving.unit == "serving" && unit?.labelEn?.isNotBlank() == true) unit.labelEn else unitName(serving.unit),
                shown = DietFormat.count(halves / 2.0),
                caption = if (serving.unit == "serving" && unit?.labelEn?.isNotBlank() == true) unit.labelEn else unitName(serving.unit),
            )
            if (unit?.hasSizes == true) {
                Spacer(Modifier.height(12.dp))
                ChoiceChips(
                    listOf(SizeTag.S to stringResource(R.string.food_size_s), SizeTag.M to stringResource(R.string.food_size_m), SizeTag.L to stringResource(R.string.food_size_l)),
                    serving.size ?: SizeTag.M,
                    { serving = serving.copy(size = it) },
                    label = stringResource(R.string.food_sheet_size),
                )
            }
            val grams = choice.grams(serving)
            if (grams != null && choice.per100 != null) {
                Spacer(Modifier.height(12.dp))
                // Fine-tune in grams: the ruler switches the unit to g.
                TickRuler(
                    value = Portions.snapGrams(grams), range = 5..maxOf(500, ((grams.roundToInt() / 100) + 2) * 100).coerceAtMost(1000), step = 5,
                    isMajor = { it % 50 == 0 },
                    onValueChange = { serving = Serving("g", it.toDouble(), null, serving.oil) },
                    readout = stringResource(R.string.food_grams_approx, DietFormat.grams(grams)),
                    description = stringResource(R.string.food_sheet_grams),
                    tickLabel = { it.toString() },
                    stepUnit = " " + stringResource(R.string.food_unit_g),
                )
            }
        }

        // Oil level
        if (choice.hasOil) {
            Spacer(Modifier.height(12.dp))
            ChoiceChips(
                listOf(OilLevel.LIGHT to stringResource(R.string.food_oil_light), OilLevel.MEDIUM to stringResource(R.string.food_oil_medium), OilLevel.RICH to stringResource(R.string.food_oil_rich)),
                serving.oil,
                { serving = serving.copy(oil = it) },
                label = stringResource(R.string.food_sheet_oil),
            )
        }

        // Slot
        Spacer(Modifier.height(16.dp))
        ChoiceChips(slots.map { it to slotLabel(it) }, target, { target = it }, label = stringResource(R.string.food_sheet_slot))
        // Room before the pinned hairline, so the last chip row never touches it (big text).
        Spacer(Modifier.height(20.dp))
    }

    // Pinned: a hairline, the live preview (one step under the grams readout), then the action.
    Hairline()
    Spacer(Modifier.height(10.dp))
    val r = choice.result(serving)
    if (showKcal || showNutrients) {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (showKcal) {
                val low = r.kcalLow
                val high = r.kcalHigh
                Text(
                    if (low != null && high != null) stringResource(R.string.food_kcal_range, DietFormat.int(low), DietFormat.int(high))
                    else stringResource(R.string.food_kcal_approx, DietFormat.int(r.totals.kcal)),
                    style = Kt.type.title, color = c.ink,
                )
            }
            if (showNutrients) {
                AnnotationText(
                    listOf(
                        stringResource(R.string.food_protein_short, DietFormat.int(r.totals.protein)),
                        stringResource(R.string.food_carbs_short, DietFormat.int(r.totals.carbs)),
                        stringResource(R.string.food_fat_short, DietFormat.int(r.totals.fat)),
                        stringResource(R.string.food_fibre_short, DietFormat.int(r.totals.fibre)),
                    ).joinToString(ANNOTATION_SEP),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
    }
    if (onDelete != null) {
        KtButton(stringResource(R.string.food_save), { onAdd(serving, target) }, Modifier.fillMaxWidth(), tall = true)
        KtButton(stringResource(R.string.food_delete), onDelete, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
    } else {
        KtButton(stringResource(R.string.food_add_to, slotLabelIn(target)), { onAdd(serving, target) }, Modifier.fillMaxWidth(), tall = true)
    }
    }
}

/**
 * Save as plate: what it saves (`2 ROTI · DAL TADKA · RICE`), a name (prefilled with "Usual lunch", a real value,
 * so Save works without typing), then Save (§2.5).
 */
@Composable
fun PlateNameSheet(onSave: (String) -> Unit, onDismiss: () -> Unit, items: List<String> = emptyList()) {
    app.klabs.kinetry.ui.session.HoldsSession(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.DIET_EDIT)
    val suggested = stringResource(R.string.food_plate_hint)
    var name by rememberSaveable { mutableStateOf(suggested) }
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.food_save_plate), stringResource(R.string.food_plate_sub))
        if (items.isNotEmpty()) {
            AnnotationText(items.joinToString(ANNOTATION_SEP), color = Kt.colors.ink)
            Spacer(Modifier.height(12.dp))
        }
        DietField(stringResource(R.string.food_plate_name), name, { name = it }, hint = suggested, onDone = { if (name.isNotBlank()) onSave(name) })
        Spacer(Modifier.height(16.dp))
        KtButton(stringResource(R.string.food_save), { onSave(name) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank(), tall = true)
        Spacer(Modifier.height(8.dp))
    }
}

/** A saved plate: its items, Add to <slot>, rename and delete (§2.5). */
@Composable
fun PlateSheet(
    plate: PlateWithItems,
    slot: MealSlot,
    showKcal: Boolean,
    onLog: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var renaming by remember { mutableStateOf(false) }
    var name by remember(plate) { mutableStateOf(plate.plate.name) }
    KtSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            SheetTitle(plate.plate.name, annotation = stringResource(R.string.food_plate_label))
            plate.sorted.forEach { i ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(displayName(i.name, i.nameHi), style = Kt.type.titleS, color = Kt.colors.ink, modifier = Modifier.weight(1f))
                    val amount = i.unit?.let { unitAmount(it, i.unitCount ?: i.grams ?: 1.0) }
                    if (amount != null) AnnotationText(amount)
                }
            }
            if (showKcal) {
                Spacer(Modifier.height(8.dp))
                AnnotationText(stringResource(R.string.food_kcal_approx, DietFormat.int(plate.items.sumOf { it.kcal })), color = Kt.colors.ink)
            }
            Spacer(Modifier.height(16.dp))
            if (renaming) {
                // Done renames; the Save button below stays in view above the keyboard.
                DietField(
                    stringResource(R.string.food_plate_name), name, { name = it },
                    onDone = { if (name.isNotBlank()) { onRename(name); renaming = false } }, keepClearBelow = 64.dp,
                )
                Spacer(Modifier.height(8.dp))
                KtButton(stringResource(R.string.food_save), { onRename(name); renaming = false }, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, enabled = name.isNotBlank())
            } else {
                KtButton(stringResource(R.string.food_add_to, slotLabelIn(slot)), onLog, Modifier.fillMaxWidth(), tall = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KtButton(stringResource(R.string.food_plate_rename), { renaming = true }, style = KtButtonStyle.Ghost)
                    KtButton(stringResource(R.string.food_delete), onDelete, style = KtButtonStyle.Ghost)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
