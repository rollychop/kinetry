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
 * grams. With Hide calories on, kcal stays the one required field but nothing echoes it back.
 */
@Composable
fun QuickAddScreen(
    slot: MealSlot,
    slots: List<MealSlot>,
    onSave: (String, Nutrients, MealSlot) -> Unit,
    onBack: () -> Unit,
    editing: FoodLogEntry? = null,
    onDelete: (() -> Unit)? = null,
) {
    val margin = screenMargin()
    var name by rememberSaveable { mutableStateOf(editing?.name ?: "") }
    var kcal by rememberSaveable { mutableStateOf(fmt(editing?.kcal?.let { Math.round(it).toDouble() })) }
    var protein by rememberSaveable { mutableStateOf(fmt(editing?.proteinG?.takeIf { it > 0 })) }
    var carbs by rememberSaveable { mutableStateOf(fmt(editing?.carbsG?.takeIf { it > 0 })) }
    var fat by rememberSaveable { mutableStateOf(fmt(editing?.fatG?.takeIf { it > 0 })) }
    var fibre by rememberSaveable { mutableStateOf(fmt(editing?.fibreG?.takeIf { it > 0 })) }
    var target by rememberSaveable { mutableStateOf(slot) }
    val kcalValue = parseNumber(kcal)
    KtScreen(
        topBar = { KtTopBar(onBack = onBack) },
        stickyBar = {
            Column(Modifier.fillMaxWidth()) {
                Hairline()
                Column(Modifier.navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp)) {
                    KtButton(
                        if (editing != null) stringResource(R.string.food_save) else stringResource(R.string.food_add_to, slotLabel(target)),
                        {
                            val n = Nutrients(kcalValue ?: 0.0, parseNumber(protein) ?: 0.0, parseNumber(carbs) ?: 0.0, parseNumber(fat) ?: 0.0, parseNumber(fibre) ?: 0.0)
                            onSave(name.trim(), n, target)
                        },
                        Modifier.fillMaxWidth(), enabled = kcalValue != null && kcalValue in 1.0..9999.0, tall = true,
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
            Text(stringResource(R.string.food_quick_add_sub), style = Kt.type.bodyS, color = Kt.colors.inkMuted)
            DietField(stringResource(R.string.food_field_name_optional), name, { name = it }, hint = stringResource(R.string.food_quick_name_hint))
            DietField(stringResource(R.string.food_field_kcal), kcal, { kcal = it }, number = true)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DietField(stringResource(R.string.food_field_protein), protein, { protein = it }, Modifier.weight(1f), decimal = true)
                DietField(stringResource(R.string.food_field_carbs), carbs, { carbs = it }, Modifier.weight(1f), decimal = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DietField(stringResource(R.string.food_field_fat), fat, { fat = it }, Modifier.weight(1f), decimal = true)
                DietField(stringResource(R.string.food_field_fibre), fibre, { fibre = it }, Modifier.weight(1f), decimal = true)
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
) {
    val margin = screenMargin()
    var name by rememberSaveable { mutableStateOf(initial?.name ?: initialName) }
    var nameHi by rememberSaveable { mutableStateOf(initial?.nameHi ?: "") }
    var perServing by rememberSaveable { mutableStateOf(initial?.basis == Portions.Basis.PER_SERVING.name) }
    var kcal by rememberSaveable { mutableStateOf(fmt(initial?.kcal)) }
    var protein by rememberSaveable { mutableStateOf(fmt(initial?.proteinG?.takeIf { it > 0 })) }
    var carbs by rememberSaveable { mutableStateOf(fmt(initial?.carbsG?.takeIf { it > 0 })) }
    var fat by rememberSaveable { mutableStateOf(fmt(initial?.fatG?.takeIf { it > 0 })) }
    var fibre by rememberSaveable { mutableStateOf(fmt(initial?.fibreG?.takeIf { it > 0 })) }
    var servingLabel by rememberSaveable { mutableStateOf(initial?.servingLabel ?: "") }
    var servingG by rememberSaveable { mutableStateOf(fmt(initial?.servingG)) }
    val kcalValue = parseNumber(kcal)
    val defaultLabel = stringResource(R.string.food_custom_default_serving)
    val ok = name.isNotBlank() && kcalValue != null && kcalValue in 0.0..9999.0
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
                                    basis = if (perServing) Portions.Basis.PER_SERVING.name else Portions.Basis.PER_100G.name,
                                    kcal = kcalValue ?: 0.0,
                                    proteinG = parseNumber(protein) ?: 0.0,
                                    carbsG = parseNumber(carbs) ?: 0.0,
                                    fatG = parseNumber(fat) ?: 0.0,
                                    fibreG = parseNumber(fibre) ?: 0.0,
                                    servingLabel = servingLabel.trim().ifEmpty { defaultLabel },
                                    servingG = parseNumber(servingG)?.takeIf { it > 0 },
                                    barcode = initial?.barcode,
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
            DietField(stringResource(R.string.food_field_name), name, { name = it })
            DietField(stringResource(R.string.food_field_name_hi), nameHi, { nameHi = it })
            ChoiceChips(
                listOf(false to stringResource(R.string.food_basis_100g), true to stringResource(R.string.food_basis_serving)),
                perServing, { perServing = it }, label = stringResource(R.string.food_basis),
            )
            DietField(stringResource(R.string.food_field_kcal), kcal, { kcal = it }, number = true)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DietField(stringResource(R.string.food_field_protein), protein, { protein = it }, Modifier.weight(1f), decimal = true)
                DietField(stringResource(R.string.food_field_carbs), carbs, { carbs = it }, Modifier.weight(1f), decimal = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DietField(stringResource(R.string.food_field_fat), fat, { fat = it }, Modifier.weight(1f), decimal = true)
                DietField(stringResource(R.string.food_field_fibre), fibre, { fibre = it }, Modifier.weight(1f), decimal = true)
            }
            DietField(stringResource(R.string.food_field_serving_label), servingLabel, { servingLabel = it }, hint = stringResource(R.string.food_serving_label_hint))
            DietField(
                stringResource(R.string.food_field_serving_g), servingG, { servingG = it }, decimal = true,
                note = if (perServing) stringResource(R.string.food_serving_g_note) else null,
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}
