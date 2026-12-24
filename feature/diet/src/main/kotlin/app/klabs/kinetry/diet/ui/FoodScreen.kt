package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.PlateGroup
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.EnergyArc
import app.klabs.kinetry.ui.kit.GlassRow
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTabs
import app.klabs.kinetry.ui.kit.KtToastHost
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.NutrientBar
import app.klabs.kinetry.ui.kit.NutrientPattern
import app.klabs.kinetry.ui.kit.PlumbCard
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.ToastState
import app.klabs.kinetry.ui.kit.UnitGlyphs
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.kit.stickyBarContentPadding
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import java.time.format.DateTimeFormatter

/** The Food tab's two top tabs (§2). */
enum class FoodTab { LOG, BODY }

/** Everything the Food tab can ask for. Defaults do nothing, so screenshots pass `object : FoodActions {}`. */
interface FoodActions {
    fun addFood(slot: MealSlot) {}
    /** The sticky Add food: [slot] is the one on screen; the app reads the clock again for the slot of this moment. */
    fun addFoodNow(slot: MealSlot) = addFood(slot)
    /** "Have you had your birthday this year?" answered in the Log. */
    fun answerBirthday(hadBirthday: Boolean) {}
    fun openEntry(entry: FoodLogEntry) {}
    fun repeatYesterday(slot: MealSlot) {}
    fun savePlate(slot: MealSlot, name: String) {}
    fun setGlasses(glasses: Int) {}
    fun setComplete(complete: Boolean?) {}
    fun setOccasion(on: Boolean) {}
    fun download(mobileDataOnce: Boolean) {}
    fun cancelDownload() {}
    fun quickAdd(slot: MealSlot) {}
    fun openTargets() {}
    fun openProfile() {}
    fun openSettings() {}
    fun openSupport() {}
    fun answerSafety() {}
    // Body (D3)
    fun openWeighIn() {}
    fun openMeasure() {}
    fun openWeightTable() {}
    /** Plans tab (the insight's "See a strength plan"). */
    fun openPlans() {}
    fun useMaintain() {}
    fun useGentlePace() {}
    fun dismissFlag(kind: app.klabs.kinetry.core.diet.FlagKind) {}
    /** The one-time "often called 'skinny fat'" line has been on screen. */
    fun markAkaShown() {}
}

/**
 * The Food tab (§2.2): Log (today's diary) and Body (targets and profile in D2; measurements and the weight trend
 * come in D3). Under 18 there is no Body tab. The sticky Add food pill is the screen's only accent.
 */
@Composable
fun FoodScreen(
    ui: DietUi,
    actions: FoodActions,
    initialTab: FoodTab = FoodTab.LOG,
    toast: ToastState = rememberToast(),
    listState: LazyListState = rememberLazyListState(),
    /** Tests: open with the Save as plate sheet showing for this slot. */
    plateSheetFor: MealSlot? = null,
    /** Tests: open the Body tab with a method sheet showing. */
    bodySheet: MethodSheet? = null,
    /** Tests: the Body tab's trend range. */
    trendRange: TrendRange = TrendRange.W4,
) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var plateSlot by remember { mutableStateOf(plateSheetFor) }
    val minor = ui.minor
    val shownTab = if (minor) FoodTab.LOG else tab
    val margin = screenMargin()
    Box(Modifier.fillMaxSize()) {
        KtScreen(
            navBarInset = false,
            topBar = {
                Column {
                    KtTopBar(annotation = dateLine(ui)) {
                        KtIconButton(KtIcons.Gear, stringResource(R.string.diet_settings_open), actions::openSettings)
                    }
                    if (!minor) {
                        KtTabs(
                            listOf(FoodTab.LOG to stringResource(R.string.food_tab_log), FoodTab.BODY to stringResource(R.string.food_tab_body)),
                            shownTab, { tab = it }, Modifier.padding(horizontal = margin),
                        )
                    }
                }
            },
            stickyBar = if (shownTab == FoodTab.LOG) ({ AddFoodBar { actions.addFoodNow(ui.currentSlot) } }) else null,
        ) {
            when (shownTab) {
                FoodTab.LOG -> LogTab(ui, actions, listState, onSavePlate = { plateSlot = it })
                FoodTab.BODY -> BodyTab(ui, actions, bodySheet, trendRange)
            }
        }
        KtToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 88.dp))
    }
    plateSlot?.let { s ->
        // What the plate will hold, so it isn't saved blind: "2 × Roti · Dal tadka · Rice".
        val items = ui.slotEntries(s).map { e ->
            val name = displayName(e.name, e.nameHi)
            val n = e.unitCount?.takeIf { e.unit != "g" && e.unit != "ml" } ?: 1.0
            if (n != 1.0) "${DietFormat.count(n)} × $name" else name
        }
        PlateNameSheet(
            onSave = { name -> actions.savePlate(s, name); plateSlot = null },
            onDismiss = { plateSlot = null },
            items = items,
        )
    }
}

/** `MON 22 DEC · LUNCH NEXT` (no numbers in this line). */
@Composable
private fun dateLine(ui: DietUi): String {
    val date = ui.today.format(DateTimeFormatter.ofPattern("EEE d MMM", androidx.compose.ui.platform.LocalConfiguration.current.locales[0]))
    val next = ui.nextSlot?.let { stringResource(R.string.food_next_slot, slotLabel(it)) }
    return listOfNotNull(date, next).joinToString(ANNOTATION_SEP)
}

@Composable
private fun AddFoodBar(onAdd: () -> Unit) {
    val margin = screenMargin()
    Column(Modifier.fillMaxWidth()) {
        Hairline()
        KtButton(
            stringResource(R.string.food_add), onAdd,
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp),
            icon = Icons.Filled.Add, tall = true,
        )
    }
}

@Composable
private fun LogTab(ui: DietUi, actions: FoodActions, listState: LazyListState, onSavePlate: (MealSlot) -> Unit) {
    val margin = screenMargin()
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = margin, end = margin, top = 12.dp, bottom = stickyBarContentPadding().calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (ui.birthdayAnswerDue) item { BirthdayCard(actions::answerBirthday) }
        // Gentle flags (§3.4): non-blocking, dismissible, at most once per 14 days.
        ui.flags.forEach { k -> item(key = "flag-$k") { FlagCard(k, ui, actions) } }
        if (ui.needsSafetyAnswer) item { SafetyAgainCard(actions::answerSafety) }
        item { SummaryCard(ui) }
        ui.slots.forEachIndexed { i, slot ->
            item(key = slot.name) {
                SlotCard(
                    slot, ui.slotEntries(slot), ui.showKcal, actions,
                    onSavePlate = { onSavePlate(slot) },
                )
            }
            // Water under the first slot, so a meal shows in the first screenful (the summary alone filled it).
            if (i == 0 && !ui.minor) item(key = "water") { WaterCard(ui, actions) }
        }
        if (!ui.minor) item { DayStatusCard(ui, actions) }
        if (!ui.pack.installed) item { DataCard(ui.pack, ui.settings.wifiOnly, actions) }
    }
}

/**
 * Exactly 18 by year and no answer this year (the year rolled over since setup): the diary has no numbers until
 * this one question is answered (§3.1).
 */
@Composable
private fun BirthdayCard(onAnswer: (Boolean) -> Unit) {
    KtCard {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Info, null, tint = Kt.colors.inkMuted, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.diet_birthday_card), style = Kt.type.body, color = Kt.colors.ink, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KtButton(stringResource(R.string.diet_yes), { onAnswer(true) }, style = KtButtonStyle.Outlined)
            KtButton(stringResource(R.string.diet_no), { onAnswer(false) }, style = KtButtonStyle.Outlined)
        }
    }
}

/** After a restore the safety answer is missing: one question before any target shows (§3.2). */
@Composable
private fun SafetyAgainCard(onAnswer: () -> Unit) {
    KtCard {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Info, null, tint = Kt.colors.inkMuted, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.diet_safety_again), style = Kt.type.body, color = Kt.colors.ink, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        KtButton(stringResource(R.string.diet_safety_again_action), onAnswer, style = KtButtonStyle.Outlined)
    }
}

/** The daily summary card (§2.2): energy arc or total or plate balance, nutrient bars, carbs/fat text. */
@Composable
private fun SummaryCard(ui: DietUi) {
    val c = Kt.colors
    val s = ui.summary
    val t = ui.targets
    val kcalTarget = t?.kcal
    KtCard {
        when {
            ui.minor || ui.settings.hideCalories -> PlateBalance(s.plate)
            kcalTarget != null && !ui.occasion -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val eaten = DietFormat.approx(s.totals.kcal)
                EnergyArc(
                    eaten = s.totals.kcal.toFloat(), target = kcalTarget.toFloat(),
                    value = eaten,
                    caption = stringResource(R.string.food_of_target, DietFormat.int(kcalTarget.toDouble())),
                    shortCaption = stringResource(R.string.food_of_target_short, DietFormat.int(kcalTarget.toDouble())),
                    description = stringResource(R.string.food_energy_a11y, DietFormat.int(s.totals.kcal), DietFormat.int(kcalTarget.toDouble())),
                    diameter = 184.dp,
                )
            }
            else -> Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                AnnotationText(stringResource(R.string.food_today_total))
                Text(stringResource(R.string.food_kcal_total, DietFormat.int(s.totals.kcal)), style = Kt.type.numeralM, color = c.ink)
                if (ui.occasion) Text(stringResource(R.string.food_occasion_note), style = Kt.type.bodyS, color = c.inkMuted)
            }
        }
        if (!ui.minor) {
            Spacer(Modifier.height(12.dp))
            if (t != null && !ui.occasion) {
                NutrientBar(
                    stringResource(R.string.food_protein), stringResource(R.string.food_g_of, DietFormat.int(s.totals.protein), t.proteinG),
                    s.totals.protein.toFloat(), t.proteinG.toFloat(), NutrientPattern.SOLID,
                    stringResource(R.string.food_nutrient_a11y, stringResource(R.string.food_protein), DietFormat.int(s.totals.protein), t.proteinG),
                )
                Spacer(Modifier.height(12.dp))
                NutrientBar(
                    stringResource(R.string.food_fibre), stringResource(R.string.food_g_of, DietFormat.int(s.totals.fibre), t.fibreG),
                    s.totals.fibre.toFloat(), t.fibreG.toFloat(), NutrientPattern.DOTS,
                    stringResource(R.string.food_nutrient_a11y, stringResource(R.string.food_fibre), DietFormat.int(s.totals.fibre), t.fibreG),
                )
                Spacer(Modifier.height(12.dp))
                AnnotationText(
                    listOf(
                        stringResource(R.string.food_carbs_g, DietFormat.int(s.totals.carbs)),
                        stringResource(R.string.food_fat_g, DietFormat.int(s.totals.fat)),
                    ).joinToString(ANNOTATION_SEP),
                )
            } else {
                // No targets: every macro is a text row, never a bar (a bar reads as a goal).
                AnnotationText(
                    listOf(
                        stringResource(R.string.food_protein_g, DietFormat.int(s.totals.protein)),
                        stringResource(R.string.food_fibre_g, DietFormat.int(s.totals.fibre)),
                        stringResource(R.string.food_carbs_g, DietFormat.int(s.totals.carbs)),
                        stringResource(R.string.food_fat_g, DietFormat.int(s.totals.fat)),
                    ).joinToString(ANNOTATION_SEP),
                )
            }
        }
    }
}

/** Water: two rows of 5 glasses (§2.2), its own card under the first slot. */
@Composable
private fun WaterCard(ui: DietUi, actions: FoodActions) {
    KtCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.food_water), style = Kt.type.titleS, color = Kt.colors.ink, modifier = Modifier.weight(1f))
            AnnotationText(stringResource(R.string.food_glasses_short, ui.glasses, ui.glassesTotal))
        }
        Spacer(Modifier.height(4.dp))
        GlassRow(
            ui.glasses, ui.glassesTotal, actions::setGlasses,
            label = stringResource(R.string.food_water),
            description = stringResource(R.string.food_glasses_a11y, ui.glasses, ui.glassesTotal),
        )
    }
}

/**
 * Hide calories on (and the diary without numbers): food-group servings as a 4-column count grid (a big count
 * over its label, hairline dividers). Counts only, no targets.
 */
@Composable
private fun PlateBalance(plate: Map<PlateGroup, Int>) {
    val c = Kt.colors
    val groups = listOf(
        PlateGroup.CEREALS to R.string.food_group_cereals_label,
        PlateGroup.PULSES_PROTEIN to R.string.food_group_pulses_label,
        PlateGroup.VEG_FRUIT to R.string.food_group_veg_label,
        PlateGroup.DAIRY to R.string.food_group_dairy_label,
    )
    val spoken = listOf(
        stringResource(R.string.food_group_cereals, plate[PlateGroup.CEREALS] ?: 0),
        stringResource(R.string.food_group_pulses, plate[PlateGroup.PULSES_PROTEIN] ?: 0),
        stringResource(R.string.food_group_veg, plate[PlateGroup.VEG_FRUIT] ?: 0),
        stringResource(R.string.food_group_dairy, plate[PlateGroup.DAIRY] ?: 0),
    ).joinToString(ANNOTATION_SEP)
    val label = stringResource(R.string.food_plate_balance)
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$label: $spoken" },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnnotationText(label)
        // 1.0×: one row of four. 1.3× and up: a 2×2 grid, so each label has half the width and wraps only at
        // spaces ("PULSES &" / "PROTEIN"), never inside a word or with "…" (D2 UI R2).
        val rows = if (largeText()) groups.chunked(2) else listOf(groups)
        rows.forEachIndexed { r, row ->
            if (r > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.hairline))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                row.forEachIndexed { i, (g, res) ->
                    if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(c.hairline))
                    Column(
                        Modifier.weight(1f).padding(horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text((plate[g] ?: 0).toString(), style = Kt.type.numeralM, color = c.ink, maxLines = 1)
                        AnnotationText(stringResource(res), textAlign = TextAlign.Center, maxLines = if (rows.size > 1) Int.MAX_VALUE else 3)
                    }
                }
            }
        }
    }
}

/** One meal slot (§2.2): a plumb card with an inkMuted rule, 56dp rows, Add and Repeat from yesterday. */
@Composable
private fun SlotCard(slot: MealSlot, entries: List<FoodLogEntry>, showKcal: Boolean, actions: FoodActions, onSavePlate: () -> Unit) {
    val c = Kt.colors
    var menu by remember { mutableStateOf(false) }
    PlumbCard(rule = c.inkMuted) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val total = entries.sumOf { it.kcal }
            val header = if (showKcal && entries.isNotEmpty()) {
                listOf(slotLabel(slot), stringResource(R.string.food_kcal_approx, DietFormat.int(total))).joinToString(ANNOTATION_SEP)
            } else slotLabel(slot)
            AnnotationText(header, Modifier.weight(1f).semantics { heading() })
            if (entries.isNotEmpty()) {
                Box {
                    KtIconButton(Icons.Filled.MoreVert, stringResource(R.string.food_slot_more, slotLabel(slot)), { menu = true })
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.food_save_plate), style = Kt.type.body) },
                            onClick = { menu = false; onSavePlate() },
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(48.dp))
            }
        }
        if (entries.isEmpty()) {
            Text(stringResource(R.string.food_nothing_logged), style = Kt.type.body, color = c.inkMuted, modifier = Modifier.padding(vertical = 8.dp))
        } else {
            entries.forEach { e -> EntryRow(e, showKcal) { actions.openEntry(e) } }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            KtButton(stringResource(R.string.food_slot_add), { actions.addFood(slot) }, style = KtButtonStyle.Outlined, icon = Icons.Filled.Add)
            KtButton(stringResource(R.string.food_repeat_yesterday), { actions.repeatYesterday(slot) }, style = KtButtonStyle.Ghost)
        }
    }
}

/**
 * A logged food: name, portion line, kcal mono at the end with EST on estimates; tap opens the serving sheet. At big
 * text the row stacks (name / portion / `≈224 KCAL · EST`) so the name keeps the width and nothing splits.
 */
@Composable
fun EntryRow(e: FoodLogEntry, showKcal: Boolean, onClick: () -> Unit) {
    val c = Kt.colors
    val portion = portionLine(e)
    val big = largeText()
    val kcal = stringResource(R.string.food_kcal_approx, DietFormat.int(e.kcal))
    val est = if (e.isEstimate) stringResource(R.string.food_est) else null
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .focusRing(KtShape.plate)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.food_edit), onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = if (big) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(UnitGlyphs.of(e.unit), null, tint = c.inkMuted, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(displayName(e.name, e.nameHi), style = Kt.type.titleS, color = c.ink)
            if (portion != null) Text(portion, style = Kt.type.bodyS, color = c.inkMuted)
            if (big && showKcal) AnnotationText(listOfNotNull(kcal, est).joinToString(ANNOTATION_SEP), color = c.ink)
        }
        if (showKcal && !big) {
            Column(horizontalAlignment = Alignment.End) {
                AnnotationText(kcal, color = c.ink)
                if (est != null) AnnotationText(est)
            }
        }
    }
}

/** "Is today's log complete?" and the Occasion day switch (§2.2). */
@Composable
private fun DayStatusCard(ui: DietUi, actions: FoodActions) {
    val c = Kt.colors
    KtCard(padding = 0.dp) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            Text(stringResource(R.string.food_day_complete_q), style = Kt.type.titleS, color = c.ink)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val complete = ui.day?.complete
                KtChip(stringResource(R.string.food_day_complete), { actions.setComplete(if (complete == true) null else true) }, selected = complete == true, showCheck = true, role = Role.RadioButton)
                KtChip(stringResource(R.string.food_day_partial), { actions.setComplete(if (complete == false) null else false) }, selected = complete == false, showCheck = true, role = Role.RadioButton)
            }
        }
        KtRow(
            stringResource(R.string.food_occasion), subtitle = stringResource(R.string.food_occasion_sub),
            checked = ui.occasion, onCheckedChange = actions::setOccasion, horizontalPadding = 16.dp,
        )
    }
}

/** Until the base pack is installed (§2.2 item 5): size from the bundled manifest, Wi-Fi only, Download. */
@Composable
fun DataCard(
    pack: PackUi,
    wifiOnly: Boolean,
    actions: FoodActions,
    wifiNote: Boolean = true,
    /** Another pack's title (the barcode data); null: the base food data. */
    title: String? = null,
    /** A line about what the pack is for, above "Nothing is uploaded". */
    about: String? = null,
    /** In place of "Nothing is uploaded, and nothing is checked automatically"; empty: no such line. */
    privacy: String? = null,
    /** False: the Download or Cancel row is placed elsewhere ([DataCardActions], pinned under a scrolling panel). */
    withActions: Boolean = true,
) {
    val c = Kt.colors
    val mb = pack.downloadBytes?.let { DietFormat.mb(it) }
    KtCard {
        Text(
            title?.takeIf { mb != null } ?: stringResource(if (mb != null) R.string.food_data_title else R.string.food_data_title_nosize),
            style = Kt.type.title, color = c.ink,
        )
        if (mb != null) {
            Spacer(Modifier.height(4.dp))
            AnnotationText(stringResource(R.string.food_data_size, mb))
        }
        if (about != null) {
            Spacer(Modifier.height(6.dp))
            Text(about, style = Kt.type.bodyS, color = c.ink)
        }
        val privacyLine = privacy ?: stringResource(R.string.food_data_body)
        if (privacyLine.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(privacyLine, style = Kt.type.bodyS, color = c.inkMuted)
        }
        // On Downloads the Wi-Fi only switch sits right under this card, so the note would repeat it; and once the
        // download is running, "Waits for Wi-Fi" is no longer true.
        if (wifiNote && pack.progress.state != PackProgress.State.RUNNING) {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(if (wifiOnly) R.string.food_data_wifi else R.string.food_data_any), style = Kt.type.bodyS, color = c.inkMuted)
        }
        if (withActions) {
            Spacer(Modifier.height(12.dp))
            DataCardActions(pack, wifiOnly, actions)
        }
    }
}

/** The data card's progress and Cancel while it downloads, else Download (and Use mobile data this time). */
@Composable
fun DataCardActions(pack: PackUi, wifiOnly: Boolean, actions: FoodActions) {
    val c = Kt.colors
    Column {
        when (pack.progress.state) {
            PackProgress.State.RUNNING, PackProgress.State.WAITING -> {
                val pct = (pack.progress.fraction * 100).toInt()
                AnnotationText(
                    if (pack.progress.state == PackProgress.State.RUNNING) stringResource(R.string.food_data_progress, pct)
                    else stringResource(R.string.food_data_waiting),
                )
                Spacer(Modifier.height(8.dp))
                RulerProgress(pack.progress.fraction)
                Spacer(Modifier.height(8.dp))
                KtButton(stringResource(R.string.food_data_cancel), actions::cancelDownload, style = KtButtonStyle.Ghost)
                if (pack.progress.state == PackProgress.State.WAITING && wifiOnly && pack.metered) {
                    // The way forward while it waits: outlined, so it stands out from the plain Cancel.
                    KtButton(stringResource(R.string.food_data_mobile_once), { actions.download(true) }, style = KtButtonStyle.Outlined)
                }
            }
            else -> {
                if (pack.progress.state == PackProgress.State.FAILED) {
                    Text(stringResource(R.string.food_data_paused), style = Kt.type.bodyS, color = c.ink)
                    Spacer(Modifier.height(8.dp))
                }
                // Paused: it resumes by itself on Wi-Fi, so the button reads as the alternative ("Download now").
                val paused = pack.progress.state == PackProgress.State.FAILED
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    KtButton(
                        stringResource(if (paused) R.string.food_data_download_now else R.string.food_data_download),
                        { actions.download(false) }, enabled = pack.downloadBytes != null,
                    )
                    if (wifiOnly && pack.metered) {
                        KtButton(stringResource(R.string.food_data_mobile_once), { actions.download(true) }, style = KtButtonStyle.Ghost)
                    }
                }
            }
        }
    }
}

/**
 * Download progress in the ruler idiom: hairline ticks along a baseline, an ink fill up to the progress and a
 * plumb tick at its head (not a stock progress bar).
 */
@Composable
private fun RulerProgress(fraction: Float) {
    val c = Kt.colors
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(20.dp)) {
        val f = fraction.coerceIn(0f, 1f)
        val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
        fun x(p: Float) = if (rtl) size.width * (1 - p) else size.width * p
        val base = size.height - 4.dp.toPx()
        val hair = 1.dp.toPx()
        drawLine(c.hairline, androidx.compose.ui.geometry.Offset(0f, base), androidx.compose.ui.geometry.Offset(size.width, base), strokeWidth = hair)
        for (i in 0..20) {
            val len = (if (i % 5 == 0) 8.dp else 4.dp).toPx()
            val p = i / 20f
            drawLine(if (p <= f) c.ink else c.hairline, androidx.compose.ui.geometry.Offset(x(p), base), androidx.compose.ui.geometry.Offset(x(p), base - len), strokeWidth = hair)
        }
        drawLine(c.ink, androidx.compose.ui.geometry.Offset(x(0f), base), androidx.compose.ui.geometry.Offset(x(f), base), strokeWidth = 3.dp.toPx())
        drawLine(c.ink, androidx.compose.ui.geometry.Offset(x(f), base + 2.dp.toPx()), androidx.compose.ui.geometry.Offset(x(f), 0f), strokeWidth = 2.dp.toPx())
    }
}

/** `≈2,100 KCAL · PROTEIN 95 G · FIBRE 25 G · WATER 10 GLASSES` and How this was worked out (§2.8 item 4). */
@Composable
fun TargetsCard(ui: DietUi, onOpen: () -> Unit) {
    val c = Kt.colors
    val t = ui.targets
    KtCard(onClick = onOpen) {
        SectionHeader(stringResource(R.string.diet_targets_title))
        Spacer(Modifier.height(8.dp))
        if (t == null) {
            Text(stringResource(noTargetsText(ui)), style = Kt.type.body, color = c.ink)
        } else {
            val kcal = t.kcal
            val parts = buildList {
                if (kcal != null && ui.showKcal) add(stringResource(R.string.food_kcal_approx, DietFormat.int(kcal.toDouble())))
                add(stringResource(R.string.diet_target_protein, t.proteinG))
                add(stringResource(R.string.diet_target_fibre, t.fibreG))
                add(stringResource(R.string.diet_target_water, t.waterGlasses))
            }
            AnnotationText(parts.joinToString(ANNOTATION_SEP), color = c.ink)
            Spacer(Modifier.height(4.dp))
            AnnotationText(stringResource(R.string.food_estimate))
            adaptiveLine(ui)?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, style = Kt.type.bodyS, color = c.inkMuted)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Without targets the card says why (Support has its own row right below, so it isn't repeated here).
            Text(stringResource(if (t == null) R.string.diet_targets_why else R.string.diet_targets_how), style = Kt.type.label, color = c.ink, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.inkMuted)
        }
    }
}

/** "Learning from your logs · 9 of 14 complete days", or "Adjusted from your logs" once a snapshot is in use. */
@Composable
fun adaptiveLine(ui: DietUi): String? {
    if (ui.targets == null) return null
    if (ui.snapshot != null && ui.adaptiveFactor != 1.0) return stringResource(R.string.body_adaptive_on)
    val a = ui.adaptive ?: return null
    return stringResource(R.string.body_adaptive_learning, minOf(a.completeDays, app.klabs.kinetry.core.diet.AdaptiveTdee.MIN_DAYS), app.klabs.kinetry.core.diet.AdaptiveTdee.MIN_DAYS)
}

/** Why there are no targets, in the copy of BN §4.5 (or the reason the mode is Just track). */
fun noTargetsText(ui: DietUi): Int = when {
    ui.needsSafetyAnswer -> R.string.diet_safety_again
    ui.safety == app.klabs.kinetry.core.diet.NoTargetsReason.PREGNANCY_OR_BREASTFEEDING -> R.string.diet_no_targets_pregnancy
    ui.safety == app.klabs.kinetry.core.diet.NoTargetsReason.HEALTH_CONDITION -> R.string.diet_no_targets_condition
    ui.weightKg == null || ui.profile?.heightCm == null -> R.string.diet_no_targets_weight
    else -> R.string.diet_no_targets_track
}
