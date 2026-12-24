package app.klabs.kinetry.diet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.editsAsQuickAdd
import app.klabs.kinetry.diet.data.serving
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.data.user.PlateWithItems
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.BarcodeRoute
import app.klabs.kinetry.diet.ui.PhotoRoute
import app.klabs.kinetry.diet.ui.PhotoSettingsActions
import app.klabs.kinetry.diet.ui.PhotoSettingsScreen
import app.klabs.kinetry.diet.vision.PhotoViewModel
import app.klabs.kinetry.diet.vision.VisionPacks
import kotlinx.coroutines.launch
import app.klabs.kinetry.diet.ui.CustomFoodScreen
import app.klabs.kinetry.diet.ui.DietSettingsActions
import app.klabs.kinetry.diet.ui.DietSettingsScreen
import app.klabs.kinetry.diet.ui.DietViewModel
import app.klabs.kinetry.diet.ui.FoodActions
import app.klabs.kinetry.diet.ui.FoodScreen
import app.klabs.kinetry.diet.ui.FoodTodayCard
import app.klabs.kinetry.diet.ui.MeasureScreen
import app.klabs.kinetry.diet.ui.WeighInScreen
import app.klabs.kinetry.diet.ui.WeightTableScreen
import app.klabs.kinetry.diet.ui.PacksScreen
import app.klabs.kinetry.diet.ui.PlateSheet
import app.klabs.kinetry.diet.ui.ProfileScreen
import app.klabs.kinetry.diet.ui.QuickAddScreen
import app.klabs.kinetry.diet.ui.SafetyQuestionScreen
import app.klabs.kinetry.diet.ui.SearchActions
import app.klabs.kinetry.diet.ui.SearchScreen
import app.klabs.kinetry.diet.ui.SearchTab
import app.klabs.kinetry.diet.ui.ServingSheet
import app.klabs.kinetry.diet.ui.SetupScreen
import app.klabs.kinetry.diet.ui.SupportScreen
import app.klabs.kinetry.diet.ui.TargetsScreen
import app.klabs.kinetry.diet.ui.displayName
import app.klabs.kinetry.diet.ui.unitAmount
import app.klabs.kinetry.ui.kit.rememberToast

/** The diet module's routes (docs/diet-plan.md §2). */
object DietRoutes {
    const val FOOD = "food"
    /** Search for a slot; the slot is in the route so it comes back with the back stack after process death. */
    const val SEARCH = "food/search?slot={slot}"
    const val QUICK = "food/quick?entry={entry}"
    const val CUSTOM = "food/custom?id={id}&name={name}&barcode={barcode}"
    /** The barcode scan (D4) for a slot. */
    const val BARCODE = "food/barcode?slot={slot}"
    /** Photo suggestions (D4b, Beta) for a slot, and its settings. */
    const val PHOTO = "food/photo?slot={slot}"
    const val PHOTO_SETTINGS = "settings/diet/photo"
    const val TARGETS = "diet/targets"
    const val PROFILE = "body/profile"
    const val SAFETY = "diet/safety"
    const val SUPPORT = "diet/support"
    const val SETTINGS = "settings/diet"
    const val PACKS = "settings/diet/packs"
    const val WEIGH = "body/weight"
    const val MEASURE = "body/measure"
    const val WEIGHTS = "body/weights"

    fun search(slot: MealSlot) = "food/search?slot=${slot.name}"
    fun quick(entry: Long = 0) = "food/quick?entry=$entry"
    fun custom(id: Long = 0, name: String = "", barcode: String = "") =
        "food/custom?id=$id&name=" + android.net.Uri.encode(name) + "&barcode=" + android.net.Uri.encode(barcode)
    fun barcode(slot: MealSlot) = "food/barcode?slot=${slot.name}"
    fun photo(slot: MealSlot) = "food/photo?slot=${slot.name}"
}

/**
 * Asian BMI cut-offs are the default when the device region (not the app language) is India (§2.1). The system
 * configuration's locale is the device's own, unlike LocaleList.getDefault(), which follows the per-app language
 * on Android 13+ (an Indian phone with the app in English would get "en" without a region). The app's locale is
 * only a fallback.
 */
fun regionIsIndia(): Boolean {
    val device = runCatching { android.content.res.Resources.getSystem().configuration.locales[0]?.country }.getOrNull()
    if (!device.isNullOrEmpty()) return device == "IN"
    return runCatching { android.os.LocaleList.getDefault().get(0)?.country == "IN" }.getOrDefault(false) ||
        java.util.Locale.getDefault().country == "IN"
}

/**
 * Registers the diet screens in the app's navigation graph. [onTabHidden] is called after "Not for me · hide Food
 * tab" (the app returns to Today and shows the snackbar). [onLicences] opens the app's Licences screen.
 */
fun NavGraphBuilder.dietGraph(
    nav: NavHostController,
    vm: DietViewModel,
    onTabHidden: () -> Unit,
    onLicences: () -> Unit,
    onDeletedAll: () -> Unit = {},
    /** Opens the Plans tab (the insight card's "See a strength plan"). */
    onPlans: () -> Unit = {},
    /** The app's Health Connect weigh-in row for Settings → Food and body; null hides the section. */
    healthRow: (@Composable () -> Unit)? = null,
) {
    composable(DietRoutes.FOOD) { FoodRoute(nav, vm, onTabHidden, onPlans) }
    composable(DietRoutes.WEIGH) {
        val ui by vm.ui.collectAsStateWithLifecycle()
        if (ui.loaded) WeighInScreen(ui, onSave = vm::saveWeighIn, onBack = { nav.popBackStack() }, isOutlier = vm::weighInOutlier)
    }
    composable(DietRoutes.MEASURE) {
        val ui by vm.ui.collectAsStateWithLifecycle()
        if (ui.loaded) MeasureScreen(ui, onSave = { w, n, h, d, l -> vm.saveMeasurement(w, n, h, d, l) }, onBack = { nav.popBackStack() })
    }
    composable(DietRoutes.WEIGHTS) {
        val ui by vm.ui.collectAsStateWithLifecycle()
        // Never with Hide weight on: the table is all weights.
        if (ui.loaded && !ui.settings.hideWeight) WeightTableScreen(ui, onDelete = vm::deleteWeighIn, onBack = { nav.popBackStack() })
        else if (ui.loaded) LaunchedEffect(Unit) { nav.popBackStack() }
    }
    composable(DietRoutes.SEARCH, arguments = listOf(navArgument("slot") { type = NavType.StringType; defaultValue = "" })) { e ->
        // The route's slot applies once; after that the user's own slot changes (kept in the SavedStateHandle) win.
        val routeSlot = e.arguments?.getString("slot").orEmpty()
        var applied by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!applied) {
                MealSlot.entries.firstOrNull { it.name == routeSlot }?.let { vm.setSlot(it) }
                applied = true
            }
        }
        SearchRoute(nav, vm)
    }
    composable(DietRoutes.QUICK, arguments = listOf(navArgument("entry") { type = NavType.LongType; defaultValue = 0L })) { e ->
        val ui by vm.ui.collectAsStateWithLifecycle()
        val id = e.arguments?.getLong("entry") ?: 0L
        val entry by produceState<FoodLogEntry?>(null, id) { value = if (id > 0) vm.entry(id) else null }
        if (ui.loaded && (id == 0L || entry != null)) {
            val numbers = ui.showNutrients
            QuickAddScreen(
                slot = entry?.let { en -> MealSlot.entries.firstOrNull { it.name == en.slot } } ?: remember { vm.searchSlot() },
                slots = ui.slots,
                onSave = { name, n, slot ->
                    val en = entry
                    if (en != null) vm.editQuick(en, name, n) else vm.quickAdd(name, n, slot, estimate = !numbers)
                    nav.popBackStack()
                },
                onBack = { nav.popBackStack() },
                editing = entry,
                onDelete = entry?.let { en -> { vm.delete(en); nav.popBackStack(); Unit } },
                showKcal = ui.showKcal,
                numbers = numbers,
            )
        }
    }
    composable(
        DietRoutes.CUSTOM,
        arguments = listOf(
            navArgument("id") { type = NavType.LongType; defaultValue = 0L },
            navArgument("name") { type = NavType.StringType; defaultValue = "" },
            navArgument("barcode") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { e ->
        val id = e.arguments?.getLong("id") ?: 0L
        val ui by vm.ui.collectAsStateWithLifecycle()
        val initial by produceState<CustomFood?>(null, id) { value = if (id > 0) vm.customFood(id) else null }
        if (ui.loaded && (id == 0L || initial != null)) {
            CustomFoodScreen(
                initial = initial,
                initialName = e.arguments?.getString("name").orEmpty(),
                initialBarcode = e.arguments?.getString("barcode").orEmpty(),
                onSave = { f -> vm.saveCustom(f); nav.popBackStack() },
                onBack = { nav.popBackStack() },
                onDelete = initial?.let { f -> { vm.deleteCustom(f.id); nav.popBackStack(); Unit } },
                showKcal = ui.showKcal,
                numbers = ui.showNutrients,
                barcodeOwner = { code -> vm.barcodeOwner(code, id) },
            )
        }
    }
    composable(DietRoutes.BARCODE, arguments = listOf(navArgument("slot") { type = NavType.StringType; defaultValue = "" })) { e ->
        val slot = remember { MealSlot.entries.firstOrNull { it.name == e.arguments?.getString("slot") } ?: vm.searchSlot() }
        BarcodeRoute(
            vm, slot,
            onBack = dropUnlessResumed { nav.popBackStack() },
            onAddAsMine = { code -> nav.navigate(DietRoutes.custom(barcode = code)) { launchSingleTop = true } },
        )
    }
    composable(DietRoutes.PHOTO, arguments = listOf(navArgument("slot") { type = NavType.StringType; defaultValue = "" })) { e ->
        val slot = remember { MealSlot.entries.firstOrNull { it.name == e.arguments?.getString("slot") } ?: vm.searchSlot() }
        PhotoRoute(
            vm, slot,
            onBack = dropUnlessResumed { nav.popBackStack() },
            onSearch = dropUnlessResumed { nav.popBackStack() },
        )
    }
    composable(DietRoutes.PHOTO_SETTINGS) {
        val ui by vm.ui.collectAsStateWithLifecycle()
        val context = androidx.compose.ui.platform.LocalContext.current
        val photoVm: PhotoViewModel = androidx.lifecycle.viewmodel.compose.viewModel(factory = PhotoViewModel.factory(context))
        val model by photoVm.model.collectAsStateWithLifecycle()
        PhotoSettingsScreen(
            on = ui.settings.photoBeta, wifiOnly = ui.settings.wifiOnly, model = model, foodDataInstalled = ui.pack.installed,
            actions = object : PhotoSettingsActions {
                override fun toggle(on: Boolean) = photoToggle(on, cancel = photoVm::cancelDownload) { v -> vm.updateSettings { it.copy(photoBeta = v) } }
                override fun downloads() { nav.navigate(DietRoutes.PACKS) { launchSingleTop = true } }
                override fun wifiOnly(on: Boolean) { vm.updateSettings { it.copy(wifiOnly = on) } }
                override fun download(mobileDataOnce: Boolean) = photoVm.download(ui.settings.wifiOnly, mobileDataOnce)
                override fun cancelDownload() = photoVm.cancelDownload()
                override fun delete() = photoVm.remove()
                override fun licences() = onLicences()
                override fun back() { nav.popBackStack() }
            },
        )
    }
    composable(DietRoutes.TARGETS) {
        val ui by vm.ui.collectAsStateWithLifecycle()
        TargetsScreen(ui, vm::setCustomTarget, onSupport = { nav.navigate(DietRoutes.SUPPORT) }, onBack = { nav.popBackStack() }, onBodyFatForBmr = vm::setBodyFatForBmr)
    }
    composable(DietRoutes.PROFILE) {
        val ui by vm.ui.collectAsStateWithLifecycle()
        ProfileScreen(
            ui, regionIsIndia(),
            onSave = { p, w -> vm.saveProfile(p, w) },
            onHealthQuestion = { nav.navigate(DietRoutes.SAFETY) },
            onBack = { nav.popBackStack() },
        )
    }
    composable(DietRoutes.SAFETY) { SafetyQuestionScreen(onSave = vm::answerSafety, onBack = { nav.popBackStack() }) }
    composable(DietRoutes.SUPPORT) { SupportScreen(onBack = { nav.popBackStack() }) }
    composable(DietRoutes.SETTINGS) {
        val ui by vm.ui.collectAsStateWithLifecycle()
        val context = androidx.compose.ui.platform.LocalContext.current
        // Whether the photo model is on the phone, for the row's "On · ready" (read off Main, again on each return).
        var resumes by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { resumes++ }
        val photoReady by androidx.compose.runtime.produceState<Boolean?>(null, ui.settings.photoBeta, resumes) {
            value = if (!ui.settings.photoBeta) null
            else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { VisionPacks.get(context).installed() }
        }
        DietSettingsScreen(
            ui,
            object : DietSettingsActions {
                override fun settings(change: (DietSettings) -> DietSettings) { vm.updateSettings(change) }
                override fun profile(change: (DietProfile) -> DietProfile) { ui.profile?.let { vm.saveProfile(change(it)) } }
                override fun packs() { nav.navigate(DietRoutes.PACKS) }
                override fun photo() { nav.navigate(DietRoutes.PHOTO_SETTINGS) { launchSingleTop = true } }
                override fun support() { nav.navigate(DietRoutes.SUPPORT) }
                override fun licences() = onLicences()
                override fun deleteAll() { vm.deleteAll(onDeletedAll) }
                override fun back() { nav.popBackStack() }
            },
            healthRow = healthRow,
            photoReady = photoReady,
        )
    }
    composable(DietRoutes.PACKS) {
        val ui by vm.ui.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { vm.refreshPacks() }
        PacksScreen(
            ui, ui.settings.wifiOnly, { v -> vm.updateSettings { it.copy(wifiOnly = v) } },
            object : FoodActions {
                override fun download(mobileDataOnce: Boolean) = vm.download(mobileDataOnce)
                override fun cancelDownload() = vm.cancelDownload()
            },
            onRemove = { vm.removePack() },
            onBack = { nav.popBackStack() },
            barcodeActions = object : FoodActions {
                override fun download(mobileDataOnce: Boolean) = vm.downloadBarcode(mobileDataOnce)
                override fun cancelDownload() = vm.cancelBarcode()
            },
            onRemoveBarcode = { vm.removeBarcodePack() },
        )
    }
}

@Composable
private fun FoodRoute(nav: NavHostController, vm: DietViewModel, onTabHidden: () -> Unit, onPlans: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (!ui.loaded) return
    LaunchedEffect(Unit) { vm.refreshPacks() }
    // Back on screen (the next morning, say): read the date and hour again, recompute adaptive energy use if a week
    // has passed (no background work) and work out the gentle flags.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onFoodOpen() }
    if (ui.settings.setupState == SetupState.NONE) {
        SetupScreen(
            today = ui.today,
            defaultAsian = regionIsIndia(),
            downloadBytes = ui.pack.downloadBytes,
            pounds = ui.pounds,
            onFinish = vm::finishSetup,
            onNotForMe = { vm.hideTab(); onTabHidden() },
        )
        return
    }
    val toast = rememberToast()
    var editing by remember { mutableStateOf<Pair<FoodChoice, FoodLogEntry>?>(null) }
    val deleted = stringResource(R.string.food_deleted)
    val undo = stringResource(R.string.food_undo)
    val repeatedNone = stringResource(R.string.food_repeat_none)
    val maintainSet = stringResource(R.string.body_goal_set_maintain)
    val gentleSet = stringResource(R.string.body_pace_set_gentle)
    FoodScreen(
        ui,
        object : FoodActions {
            override fun addFood(slot: MealSlot) {
                vm.setSlot(slot)
                vm.setQuery("")
                nav.navigate(DietRoutes.search(slot)) { launchSingleTop = true }
            }
            // The sticky Add food: the slot for the time of day now, not when the screen last drew.
            override fun addFoodNow(slot: MealSlot) = addFood(vm.slotNow())
            override fun openEntry(entry: FoodLogEntry) {
                // By what the entry holds, not its method: a quick add copied by Repeat or a plate edits as totals.
                if (entry.editsAsQuickAdd()) nav.navigate(DietRoutes.quick(entry.id))
                else editing = FoodChoice.fromEntry(entry) to entry
            }
            override fun answerBirthday(hadBirthday: Boolean) { vm.answerBirthday(hadBirthday) }
            override fun repeatYesterday(slot: MealSlot) { vm.repeatYesterday(slot) { n -> if (n == 0) toast.show(repeatedNone) } }
            override fun savePlate(slot: MealSlot, name: String) { vm.savePlate(slot, name) }
            override fun setGlasses(glasses: Int) { vm.setGlasses(glasses) }
            override fun setComplete(complete: Boolean?) { vm.setComplete(complete) }
            override fun setOccasion(on: Boolean) { vm.setOccasion(on) }
            override fun download(mobileDataOnce: Boolean) = vm.download(mobileDataOnce)
            override fun cancelDownload() = vm.cancelDownload()
            override fun quickAdd(slot: MealSlot) { vm.setSlot(slot); nav.navigate(DietRoutes.quick()) }
            override fun openTargets() { nav.navigate(DietRoutes.TARGETS) }
            override fun openProfile() { nav.navigate(DietRoutes.PROFILE) }
            override fun openSettings() { nav.navigate(DietRoutes.SETTINGS) }
            override fun openSupport() { nav.navigate(DietRoutes.SUPPORT) }
            override fun answerSafety() { nav.navigate(DietRoutes.SAFETY) }
            override fun openWeighIn() { nav.navigate(DietRoutes.WEIGH) { launchSingleTop = true } }
            override fun openMeasure() { nav.navigate(DietRoutes.MEASURE) { launchSingleTop = true } }
            override fun openWeightTable() { nav.navigate(DietRoutes.WEIGHTS) { launchSingleTop = true } }
            override fun openPlans() = onPlans()
            // One tap changes the goal or pace, so say so, with Undo (D3 UI #9).
            override fun useMaintain() { vm.useMaintain { old -> toast.show(maintainSet, undo) { vm.restoreProfile(old) } } }
            override fun useGentlePace() { vm.useGentlePace { old -> toast.show(gentleSet, undo) { vm.restoreProfile(old) } } }
            override fun dismissFlag(kind: app.klabs.kinetry.core.diet.FlagKind) { vm.dismissFlag(kind) }
            override fun markAkaShown() { vm.markAkaShown() }
        },
        toast = toast,
    )
    editing?.let { (choice, entry) ->
        ServingSheet(
            choice, entry.serving(), MealSlot.entries.firstOrNull { it.name == entry.slot } ?: ui.currentSlot, ui.slots, ui.showKcal,
            showNutrients = ui.showNutrients,
            onAdd = { s, slot -> vm.edit(entry, s, slot); editing = null },
            onDismiss = { editing = null },
            onDelete = {
                vm.delete(entry)
                editing = null
                toast.show(deleted, undo) { vm.undoDelete(entry) }
            },
        )
    }
}

@Composable
private fun SearchRoute(nav: NavHostController, vm: DietViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val state by vm.search.collectAsStateWithLifecycle()
    val toast = rememberToast()
    var open by remember { mutableStateOf<FoodChoice?>(null) }
    var plate by remember { mutableStateOf<PlateWithItems?>(null) }
    val setPlate: (PlateWithItems) -> Unit = { plate = it }
    val undo = stringResource(R.string.food_undo)
    // "Added 2 roti · Undo": the words are built where resources are at hand.
    val added = remember { mutableStateOf<FoodLogEntry?>(null) }
    added.value?.let { e ->
        val name = displayName(e.name, e.nameHi)
        val what = e.unit?.let { "$name · " + unitAmount(it, e.unitCount ?: 1.0) } ?: name
        val msg = stringResource(R.string.food_added, what)
        LaunchedEffect(e.uid) {
            toast.show(msg, undo) { vm.undoLog(e) }
            added.value = null
        }
    }
    val platesAdded = stringResource(R.string.food_plate_added)
    val context = androidx.compose.ui.platform.LocalContext.current
    val photoOn = ui.settings.photoBeta
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    SearchScreen(
        state, ui.pack.installed, ui.pack.downloadBytes, ui.showKcal,
        showNutrients = ui.showNutrients,
        photo = photoOn,
        actions = object : SearchActions {
            override fun query(q: String) = vm.setQuery(q)
            override fun tab(t: SearchTab) = vm.setTab(t)
            override fun open(choice: FoodChoice) { open = choice }
            override fun add(choice: FoodChoice) { vm.quickLog(choice, state.slot, methodFor(state.tab, state.query)) { added.value = it } }
            override fun star(choice: FoodChoice, on: Boolean) { vm.toggleFavourite(choice, on) }
            override fun openPlate(plate: PlateWithItems) { setPlate(plate) }
            override fun addPlate(plate: PlateWithItems) { vm.logPlate(plate, state.slot) { toast.show(platesAdded) } }
            override fun openCustom(food: CustomFood) { open = FoodChoice.fromCustom(food) }
            override fun quickAdd() { nav.navigate(DietRoutes.quick()) }
            override fun newCustom(name: String) { nav.navigate(DietRoutes.custom(name = name)) }
            override fun scan() { nav.navigate(DietRoutes.barcode(state.slot)) { launchSingleTop = true } }
            override fun photo() {
                // The camera only once the model is on the phone; before that, its settings (Download is there).
                // Read at the tap (off Main), so a quick tap never races an earlier read.
                val slot = state.slot
                scope.launch {
                    val ready = photoOn && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { VisionPacks.get(context).installed() }
                    nav.navigate(if (ready) DietRoutes.photo(slot) else DietRoutes.PHOTO_SETTINGS) { launchSingleTop = true }
                }
            }
            override fun download() = vm.download(false)
            override fun back() { nav.popBackStack() }
        },
        toast = toast,
    )
    open?.let { choice ->
        ServingSheet(
            choice, choice.defaultServing(), state.slot, ui.slots, ui.showKcal,
            showNutrients = ui.showNutrients,
            onAdd = { s, slot ->
                vm.log(choice, s, slot, methodFor(state.tab, state.query)) { added.value = it }
                vm.setSlot(slot)
                open = null
            },
            onDismiss = { open = null },
        )
    }
    plate?.let { p ->
        PlateSheet(
            p, state.slot, ui.showKcal,
            onLog = { vm.logPlate(p, state.slot) { toast.show(platesAdded) }; plate = null },
            onRename = { vm.renamePlate(p, it) },
            onDelete = { vm.deletePlate(p.plate.id); plate = null },
            onDismiss = { plate = null },
        )
    }
}

private fun methodFor(tab: SearchTab, query: String): String = when {
    query.isNotBlank() -> "SEARCH"
    tab == SearchTab.FAVOURITES -> "FAVOURITE"
    tab == SearchTab.MINE -> "CUSTOM"
    else -> "RECENT"
}

/** The Food today card for Today (§2.9); shown only after setup or diary mode, and only with the tab on. */
@Composable
fun FoodTodaySlot(vm: DietViewModel, onAdd: () -> Unit, onOpen: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (!ui.loaded || !ui.settings.todayCard) return
    FoodTodayCard(ui, onAdd, onOpen)
}

/**
 * Whether the Food tab shows in the bottom bar (Settings → Food and body → Show Food tab; Not for me). Reads only
 * that setting, so the app root doesn't recompose on diary changes; null until the setting is read (the app root
 * then uses its own copy of it, so a user who hid the tab never sees it flash in on a cold start).
 */
@Composable
fun foodTabShown(vm: DietViewModel): Boolean? {
    val shown by vm.showFoodTab.collectAsStateWithLifecycle()
    return shown
}

/** Whether Today shows the Food today card (only this setting, for the same reason). */
@Composable
fun foodTodayCardShown(vm: DietViewModel): Boolean {
    val shown by vm.todayCard.collectAsStateWithLifecycle()
    return shown
}

/** Delete all data (Settings → Data) also deletes the diet data. */
suspend fun deleteAllDietData(context: android.content.Context) = DietViewModel.deleteDietData(DietContainer.get(context))

/** The `diet` section for Settings → Data → Export (null when there is no diet data). Never the safety answer. */
suspend fun exportDietData(context: android.content.Context): kotlinx.serialization.json.JsonObject? =
    app.klabs.kinetry.diet.data.DietTransfer.exportJson(DietContainer.get(context).db)

/**
 * Imports a file's `diet` section ([replace]: the diet rows are replaced, in one transaction). A profile from the
 * file finishes setup here; the safety question is asked again before any target, as after a restore. Returns what
 * was added, or null when the section can't be read; throws when the import failed (nothing was changed).
 */
suspend fun importDietData(context: android.content.Context, section: kotlinx.serialization.json.JsonObject, replace: Boolean): app.klabs.kinetry.diet.data.DietImportCount? {
    val c = DietContainer.get(context)
    val data = app.klabs.kinetry.diet.data.DietTransfer.parse(section) ?: return null
    val n = app.klabs.kinetry.diet.data.DietTransfer.import(c.repo, c.db, data, replace)
    if (data.profile != null && !n.profileSkipped) c.settings.update { if (it.setupState == SetupState.NONE) it.copy(setupState = SetupState.DONE) else it }
    return n
}

/** Settings → Photo suggestions' switch: off first stops any download, then saves (no model work while it is off). */
internal fun photoToggle(on: Boolean, cancel: () -> Unit, save: (Boolean) -> Unit) {
    if (!on) cancel()
    save(on)
}
