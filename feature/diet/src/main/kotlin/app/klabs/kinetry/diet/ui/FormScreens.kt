package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.diet.Portions
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.kit.stickyBarPadding
import app.klabs.kinetry.ui.theme.Kt

private fun fmt(v: Double?): String = v?.let { if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString() } ?: ""

/**
 * Quick add (§2.5): name optional, kcal required, macros optional. Stored as a log entry with method QUICK and no
 * grams. With Hide calories on ([showKcal] false) kcal is still asked for a new entry, but an edit never shows the
 * saved value: the field starts empty and, left empty, keeps it. In the diary without numbers ([numbers] false) it
 * asks only what was eaten (no energy, no nutrients; saved with 0 kcal as an estimate).
 */
@Composable
fun QuickAddScreen(
    slot: MealSlot,
    slots: List<MealSlot>,
    onSave: (String, Nutrients, MealSlot) -> Unit,
    onBack: () -> Unit,
    editing: FoodLogEntry? = null,
    onDelete: (() -> Unit)? = null,
    showKcal: Boolean = true,
    numbers: Boolean = true,
) {
    app.klabs.kinetry.ui.session.HoldsSession(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.DIET_EDIT)
    val margin = screenMargin()
    val echoKcal = showKcal && numbers
    var name by rememberSaveable { mutableStateOf(editing?.name ?: "") }
    var kcal by rememberSaveable { mutableStateOf(if (echoKcal) fmt(editing?.kcal?.let { Math.round(it).toDouble() }) else "") }
    var protein by rememberSaveable { mutableStateOf(if (numbers) fmt(editing?.proteinG?.takeIf { it > 0 }) else "") }
    var carbs by rememberSaveable { mutableStateOf(if (numbers) fmt(editing?.carbsG?.takeIf { it > 0 }) else "") }
    var fat by rememberSaveable { mutableStateOf(if (numbers) fmt(editing?.fatG?.takeIf { it > 0 }) else "") }
    var fibre by rememberSaveable { mutableStateOf(if (numbers) fmt(editing?.fibreG?.takeIf { it > 0 }) else "") }
    var target by rememberSaveable { mutableStateOf(slot) }
    val kcalValue = parseNumber(kcal)
    // Hidden kcal on an edit: an empty field keeps the saved value.
    val keepSaved = editing != null && !echoKcal && kcal.isBlank()
    val ok = when {
        !numbers -> name.isNotBlank()
        keepSaved -> true
        else -> kcalValue != null && kcalValue in 1.0..9999.0
    }
    KtScreen(
        topBar = { KtTopBar(onBack = onBack) },
        stickyBar = {
            Column(Modifier.fillMaxWidth()) {
                Hairline()
                Column(Modifier.navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp)) {
                    KtButton(
                        if (editing != null) stringResource(R.string.food_save) else stringResource(R.string.food_add_to, slotLabelIn(target)),
                        {
                            val n = when {
                                // The diary without numbers keeps whatever an entry already had (nothing for a new one).
                                !numbers -> editing?.let { Nutrients(it.kcal, it.proteinG, it.carbsG, it.fatG, it.fibreG) } ?: Nutrients.ZERO
                                else -> Nutrients(
                                    if (keepSaved) editing!!.kcal else kcalValue ?: 0.0,
                                    parseNumber(protein) ?: 0.0, parseNumber(carbs) ?: 0.0, parseNumber(fat) ?: 0.0, parseNumber(fibre) ?: 0.0,
                                )
                            }
                            onSave(name.trim(), n, target)
                        },
                        Modifier.fillMaxWidth(), enabled = ok, tall = true,
                    )
                    if (onDelete != null) KtButton(stringResource(R.string.food_delete), onDelete, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
                }
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).stickyBarPadding(),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Headline(stringResource(R.string.food_quick_add))
            Text(stringResource(if (numbers) R.string.food_quick_add_sub else R.string.food_quick_add_sub_diary), style = Kt.type.bodyS, color = Kt.colors.inkMuted)
            DietField(
                stringResource(if (numbers) R.string.food_field_name_optional else R.string.food_field_what),
                name, { name = it }, hint = stringResource(R.string.food_quick_name_hint), last = !numbers,
            )
            if (numbers) {
                DietField(
                    stringResource(R.string.food_field_kcal), kcal, { kcal = it }, number = true,
                    hint = if (editing != null && !echoKcal) stringResource(R.string.food_keep_saved) else null,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DietField(stringResource(R.string.food_field_protein), protein, { protein = it }, Modifier.weight(1f), decimal = true)
                    DietField(stringResource(R.string.food_field_carbs), carbs, { carbs = it }, Modifier.weight(1f), decimal = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DietField(stringResource(R.string.food_field_fat), fat, { fat = it }, Modifier.weight(1f), decimal = true)
                    DietField(stringResource(R.string.food_field_fibre), fibre, { fibre = it }, Modifier.weight(1f), decimal = true, last = true)
                }
            }
            if (editing == null) ChoiceChips(slots.map { it to slotLabel(it) }, target, { target = it }, label = stringResource(R.string.food_sheet_slot))
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * A custom food (§2.5): name, Hindi name, basis Per 100 g · Per serving, kcal and macros, serving label and grams
 * (optional per serving: many Indian packs print per-pack values only; such a food is logged in servings only).
 */
@Composable
fun CustomFoodScreen(
    initial: CustomFood?,
    initialName: String,
    onSave: (CustomFood) -> Unit,
    onBack: () -> Unit,
    onDelete: (() -> Unit)? = null,
    /** Hide calories: an edit doesn't show the saved kcal (empty keeps it). */
    showKcal: Boolean = true,
    /** The diary without numbers: name and serving only (saved per serving with 0 kcal). */
    numbers: Boolean = true,
    /** A scanned number that wasn't found (Add as my food): saved with the food, so the next scan finds it. */
    initialBarcode: String = "",
    /** The name of another of the user's foods already saved with a number (saving moves it here); null if none. */
    barcodeOwner: suspend (String) -> String? = { null },
) {
    app.klabs.kinetry.ui.session.HoldsSession(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.DIET_EDIT)
    val margin = screenMargin()
    val echoKcal = showKcal && numbers
    var name by rememberSaveable { mutableStateOf(initial?.name ?: initialName) }
    var nameHi by rememberSaveable { mutableStateOf(initial?.nameHi ?: "") }
    var perServing by rememberSaveable { mutableStateOf(initial?.basis == Portions.Basis.PER_SERVING.name) }
    var kcal by rememberSaveable { mutableStateOf(if (echoKcal) fmt(initial?.kcal) else "") }
    var protein by rememberSaveable { mutableStateOf(if (numbers) fmt(initial?.proteinG?.takeIf { it > 0 }) else "") }
    var carbs by rememberSaveable { mutableStateOf(if (numbers) fmt(initial?.carbsG?.takeIf { it > 0 }) else "") }
    var fat by rememberSaveable { mutableStateOf(if (numbers) fmt(initial?.fatG?.takeIf { it > 0 }) else "") }
    var fibre by rememberSaveable { mutableStateOf(if (numbers) fmt(initial?.fibreG?.takeIf { it > 0 }) else "") }
    var servingLabel by rememberSaveable { mutableStateOf(initial?.servingLabel ?: "") }
    var servingG by rememberSaveable { mutableStateOf(fmt(initial?.servingG)) }
    var barcode by rememberSaveable { mutableStateOf(initial?.barcode ?: initialBarcode) }
    val barcodeOk = barcode.isBlank() || app.klabs.kinetry.core.diet.Gtin.accepts(app.klabs.kinetry.core.diet.Gtin.clean(barcode))
    val owner by produceState<String?>(null, barcode, barcodeOk) {
        value = if (barcode.isNotBlank() && barcodeOk) barcodeOwner(app.klabs.kinetry.core.diet.Gtin.clean(barcode)) else null
    }
    val kcalValue = parseNumber(kcal)
    val defaultLabel = stringResource(R.string.food_custom_default_serving)
    val keepSaved = initial != null && !echoKcal && kcal.isBlank()
    val ok = name.isNotBlank() && barcodeOk && (!numbers || keepSaved || (kcalValue != null && kcalValue in 0.0..9999.0))
    KtScreen(
        topBar = { KtTopBar(onBack = onBack) },
        stickyBar = {
            Column(Modifier.fillMaxWidth()) {
                Hairline()
                Column(Modifier.navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp)) {
                    KtButton(
                        stringResource(R.string.food_save),
                        {
                            val now = System.currentTimeMillis()
                            onSave(
                                CustomFood(
                                    id = initial?.id ?: 0,
                                    name = name.trim(),
                                    nameHi = nameHi.trim().ifEmpty { null },
                                    // Without numbers an existing food keeps its basis, so its saved values keep their meaning (N5).
                                    basis = when {
                                        !numbers && initial != null -> initial.basis
                                        perServing || !numbers -> Portions.Basis.PER_SERVING.name
                                        else -> Portions.Basis.PER_100G.name
                                    },
                                    kcal = when {
                                        !numbers -> initial?.kcal ?: 0.0
                                        keepSaved -> initial!!.kcal
                                        else -> kcalValue ?: 0.0
                                    },
                                    proteinG = if (numbers) parseNumber(protein) ?: 0.0 else initial?.proteinG ?: 0.0,
                                    carbsG = if (numbers) parseNumber(carbs) ?: 0.0 else initial?.carbsG ?: 0.0,
                                    fatG = if (numbers) parseNumber(fat) ?: 0.0 else initial?.fatG ?: 0.0,
                                    fibreG = if (numbers) parseNumber(fibre) ?: 0.0 else initial?.fibreG ?: 0.0,
                                    servingLabel = servingLabel.trim().ifEmpty { defaultLabel },
                                    servingG = parseNumber(servingG)?.takeIf { it > 0 },
                                    barcode = barcode.trim().ifEmpty { null },
                                    createdAt = initial?.createdAt ?: now,
                                    updatedAt = now,
                                ),
                            )
                        },
                        Modifier.fillMaxWidth(), enabled = ok, tall = true,
                    )
                    if (onDelete != null) KtButton(stringResource(R.string.food_delete), onDelete, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
                }
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).stickyBarPadding(),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Headline(stringResource(if (initial != null) R.string.food_custom_edit else R.string.food_custom_title))
            // From a scan's Add as my food the barcode comes first, so it's seen; otherwise it's the last, optional field.
            val barcodeFirst = initial == null && initialBarcode.isNotEmpty()
            val barcodeField: @Composable () -> Unit = {
                val fromScan = initial == null && initialBarcode.isNotEmpty() && barcode == initialBarcode
                DietField(
                    stringResource(R.string.food_field_barcode), barcode, { barcode = it }, number = true, maxDigits = 14,
                    error = if (!barcodeOk) stringResource(R.string.food_barcode_bad) else null,
                    note = when {
                        !barcodeOk -> null
                        owner != null -> stringResource(R.string.food_barcode_moves, owner!!)
                        fromScan -> stringResource(R.string.food_barcode_from_scan)
                        else -> null
                    },
                    noteIcon = owner != null,
                    last = !barcodeFirst,
                )
            }
            if (barcodeFirst) barcodeField()
            DietField(stringResource(R.string.food_field_name), name, { name = it })
            DietField(stringResource(R.string.food_field_name_hi), nameHi, { nameHi = it })
            if (numbers) {
                ChoiceChips(
                    listOf(false to stringResource(R.string.food_basis_100g), true to stringResource(R.string.food_basis_serving)),
                    perServing, { perServing = it }, label = stringResource(R.string.food_basis),
                )
                DietField(
                    stringResource(R.string.food_field_kcal), kcal, { kcal = it }, number = true,
                    hint = if (initial != null && !echoKcal) stringResource(R.string.food_keep_saved) else null,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DietField(stringResource(R.string.food_field_protein), protein, { protein = it }, Modifier.weight(1f), decimal = true)
                    DietField(stringResource(R.string.food_field_carbs), carbs, { carbs = it }, Modifier.weight(1f), decimal = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DietField(stringResource(R.string.food_field_fat), fat, { fat = it }, Modifier.weight(1f), decimal = true)
                    DietField(stringResource(R.string.food_field_fibre), fibre, { fibre = it }, Modifier.weight(1f), decimal = true)
                }
            }
            DietField(stringResource(R.string.food_field_serving_label), servingLabel, { servingLabel = it }, hint = stringResource(R.string.food_serving_label_hint), last = barcodeFirst && !numbers)
            if (numbers) {
                DietField(
                    stringResource(R.string.food_field_serving_g), servingG, { servingG = it }, decimal = true,
                    note = if (perServing) stringResource(R.string.food_serving_g_note) else null,
                    last = barcodeFirst,
                )
            }
            if (!barcodeFirst) barcodeField()
            Spacer(Modifier.height(8.dp))
        }
    }
}
