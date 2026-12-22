package app.klabs.kinetry.diet.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.diet.SafetyAnswers
import app.klabs.kinetry.core.diet.TargetMath
import app.klabs.kinetry.diet.DietContainer
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.Serving
import app.klabs.kinetry.diet.data.recomputed
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.data.user.PlateWithItems
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

/** What the diet screens need from the rest of the app. */
data class DietClock(val today: () -> LocalDate = { LocalDate.now() }, val hour: () -> Int = { LocalTime.now().hour }, val now: () -> Long = System::currentTimeMillis)

/**
 * The Food tab's state and actions (one per activity, shared by the Food tab, its screens, the Today card and
 * Settings → Diet). Every write goes through the repository; nothing here touches the network except
 * [download], which runs only from a tap on a button that shows the size.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class DietViewModel(private val c: DietContainer, private val clock: DietClock = DietClock()) : ViewModel() {
    private val repo = c.repo
    private val day = MutableStateFlow(clock.today())
    private val packTick = MutableStateFlow(0)
    private val pounds = MutableStateFlow(false)

    private val dayData = day.flatMapLatest { d ->
        val e = d.toEpochDay()
        combine(repo.entries(e), repo.waterMl(e), repo.dayStatus(e)) { entries, water, status -> Triple(entries, water, status) }
    }

    private val packUi = combine(c.progress(), packTick) { p, _ ->
        PackUi(
            installed = c.packInstalled(),
            downloadBytes = c.downloadBytes(),
            installedBytes = c.installedBytes(),
            version = c.installedVersion(),
            progress = p,
            metered = c.metered(),
        )
    }

    val ui: StateFlow<DietUi> = combine(
        c.settings.settings, repo.profile, c.safety.reason, repo.latestWeighIn, dayData,
    ) { s, p, safety, w, (entries, water, status) ->
        DietUi(settings = s, profile = p, safety = safety, weightKg = w?.kg, entries = entries, waterMl = water, day = status)
    }.combine(packUi) { u, pack -> u.copy(pack = pack) }
        .combine(day) { u, d -> u.copy(today = d, hour = clock.hour()) }
        .combine(pounds) { u, lb -> u.copy(pounds = lb) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, DietUi(loaded = false, today = clock.today(), hour = clock.hour()))

    // Search
    private val query = MutableStateFlow("")
    private val tab = MutableStateFlow(SearchTab.RECENT)
    private val slot = MutableStateFlow(MealSlot.LUNCH)

    private val results = query.debounce(120).distinctUntilChanged().combine(repo.profile.map { it?.dietPref ?: "ANY" }) { q, pref -> q to pref }
        .combine(packTick) { qp, _ -> qp }
        .mapLatest { (q, pref) -> if (q.isBlank()) null else repo.search(q, pref) }

    private val favouriteRefs = repo.favourites.map { list -> list.map { it.foodRef }.toSet() }

    private val recentRows = combine(repo.recent, favouriteRefs) { r, f -> r to f }.mapLatest { (recent, favs) ->
        recent.mapNotNull { e -> e.foodRef?.let { ref -> repo.choice(ref)?.let { ChoiceRow(it, ref in favs) } } }
    }

    private val favouriteRows = repo.favourites.mapLatest { list -> list.mapNotNull { f -> repo.choice(f.foodRef)?.let { ChoiceRow(it, true) } } }

    val search: StateFlow<SearchUi> = combine(query, tab, slot, results, recentRows) { q, t, s, r, recent ->
        SearchUi(query = q, tab = t, slot = s, results = r.orEmpty(), searched = r != null, recent = recent)
    }.combine(favouriteRows) { u, f -> u.copy(favourites = f) }
        .combine(repo.customFoods) { u, cf -> u.copy(customs = cf) }
        .combine(repo.plates) { u, p -> u.copy(plates = p) }
        .combine(favouriteRefs) { u, refs -> u.copy(favouriteRefs = refs) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUi())

    fun setDay(d: LocalDate) { day.value = d }
    fun setPounds(lb: Boolean) { pounds.value = lb }
    fun setQuery(q: String) { query.value = q }
    fun setTab(t: SearchTab) { tab.value = t }
    fun setSlot(s: MealSlot) { slot.value = s }

    /** Re-reads pack state from disk (after a download or a removal). */
    fun refreshPacks() { packTick.value++ }

    private val epochDay get() = day.value.toEpochDay()

    fun updateSettings(change: (DietSettings) -> DietSettings) = viewModelScope.launch { c.settings.update(change) }

    /** "Not for me · hide Food tab" and Settings → Show Food tab off. */
    fun hideTab() = updateSettings { it.copy(showFoodTab = false) }

    /** Setup's end: profile, optional weigh-in, safety outcome and display choices, all at once. */
    fun finishSetup(result: SetupResult) = viewModelScope.launch {
        val now = clock.now()
        val old = repo.profileNow()
        repo.saveProfile(
            result.profile.copy(
                createdAt = old?.createdAt ?: now,
                disclaimerSeenAt = old?.disclaimerSeenAt?.takeIf { it > 0 } ?: now,
                goalStartedEpochDay = epochDay,
            ),
        )
        result.weightKg?.let { repo.addWeighIn(epochDay, it) }
        result.safety?.let { c.safety.save(it.reason) }
        c.settings.update {
            it.copy(
                setupState = result.state,
                justTrack = result.justTrack,
                hideCalories = result.hideCalories,
                hideWeight = result.hideWeight,
                hideBodyFat = result.hideBodyFat,
                wifiOnly = result.wifiOnly,
                showFoodTab = true,
            )
        }
        if (result.download) c.download(result.wifiOnly, mobileDataOnce = false)
    }

    /** The optional question asked again (after a restore the answer file is missing). */
    fun answerSafety(a: SafetyAnswers) { c.safety.save(a.reason) }

    fun saveProfile(p: DietProfile, weightKg: Double? = null) = viewModelScope.launch {
        val old = repo.profileNow()
        val goalChanged = old == null || old.goal != p.goal || old.ratePctPerWeek != p.ratePctPerWeek
        repo.saveProfile(p.copy(goalStartedEpochDay = if (goalChanged) epochDay else p.goalStartedEpochDay))
        weightKg?.let { repo.addWeighIn(epochDay, it) }
    }

    /** A typed target, clamped at the floor (the screen shows the neutral note). Null clears it. */
    fun setCustomTarget(kcal: Int?) = viewModelScope.launch {
        val p = repo.profileNow() ?: return@launch
        val floor = ui.value.targets?.floorKcal ?: 0
        repo.saveProfile(p.copy(customKcal = kcal?.let { TargetMath.clampCustom(it, floor).first }))
    }

    /** Logs a food; returns through [onDone] the saved entry (for "Added 2 roti · Undo"). */
    fun log(choice: FoodChoice, serving: Serving, slot: MealSlot, method: String, onDone: (FoodLogEntry) -> Unit = {}) = viewModelScope.launch {
        val e = choice.toEntry(serving, slot, epochDay, clock.now(), method)
        val id = repo.log(e)
        onDone(e.copy(id = id))
    }

    /** Logs [choice]'s default serving (the trailing + on Recent, Favourites and foods logged before). */
    fun quickLog(choice: FoodChoice, slot: MealSlot, method: String, onDone: (FoodLogEntry) -> Unit = {}) =
        log(choice, choice.defaultServing(), slot, method, onDone)

    fun edit(entry: FoodLogEntry, serving: Serving, slot: MealSlot) = viewModelScope.launch {
        repo.update(entry.recomputed(serving, slot))
    }

    fun editQuick(entry: FoodLogEntry, name: String, n: Nutrients) = viewModelScope.launch {
        repo.update(entry.copy(name = name, kcal = n.kcal, proteinG = n.protein, carbsG = n.carbs, fatG = n.fat, fibreG = n.fibre))
    }

    fun delete(entry: FoodLogEntry) = viewModelScope.launch { repo.delete(entry.id) }
    fun undoDelete(entry: FoodLogEntry) = viewModelScope.launch { repo.restore(entry) }
    fun undoLog(entry: FoodLogEntry) = viewModelScope.launch { repo.delete(entry.id) }

    fun quickAdd(name: String, n: Nutrients, slot: MealSlot) = viewModelScope.launch { repo.quickAdd(name, n, slot, epochDay) }

    fun saveCustom(f: CustomFood, onSaved: (Long) -> Unit = {}) = viewModelScope.launch { onSaved(repo.saveCustom(f)) }
    fun deleteCustom(id: Long) = viewModelScope.launch { repo.deleteCustom(id) }

    fun repeatYesterday(slot: MealSlot, onDone: (Int) -> Unit = {}) = viewModelScope.launch { onDone(repo.repeatYesterday(epochDay, slot)) }

    fun savePlate(slot: MealSlot, name: String) = viewModelScope.launch {
        val entries = ui.value.slotEntries(slot)
        if (entries.isNotEmpty() && name.isNotBlank()) repo.savePlate(name.trim(), entries)
    }

    fun logPlate(plate: PlateWithItems, slot: MealSlot, onDone: (Int) -> Unit = {}) = viewModelScope.launch { onDone(repo.logPlate(plate, epochDay, slot)) }
    fun renamePlate(plate: PlateWithItems, name: String) = viewModelScope.launch { repo.renamePlate(plate, name) }
    fun deletePlate(id: Long) = viewModelScope.launch { repo.deletePlate(id) }

    fun toggleFavourite(choice: FoodChoice, on: Boolean) = viewModelScope.launch {
        choice.ref?.let { repo.toggleFavourite(it, choice.name, on) }
    }

    fun setGlasses(glasses: Int) = viewModelScope.launch { repo.setWater(epochDay, glasses * TargetMath.GLASS_ML) }
    fun setComplete(complete: Boolean?) = viewModelScope.launch { repo.setComplete(epochDay, complete) }
    fun setOccasion(on: Boolean) = viewModelScope.launch { repo.setOccasion(epochDay, on) }

    suspend fun choice(ref: String): FoodChoice? = repo.choice(ref)
    suspend fun entry(id: Long): FoodLogEntry? = repo.entry(id)
    suspend fun customFood(id: Long): CustomFood? = repo.customFood(id)

    /** Download from a tap that showed the size. [mobileDataOnce]: "Use mobile data this time". */
    fun download(mobileDataOnce: Boolean = false) {
        c.download(ui.value.settings.wifiOnly, mobileDataOnce)
        refreshPacks()
    }

    fun cancelDownload() { c.cancelDownload(); refreshPacks() }

    fun removePack() = viewModelScope.launch { c.removePack(); refreshPacks() }

    /** Settings → Diet → Delete diet data (and Settings → Data → Delete all data). Packs stay. */
    fun deleteAll(onDone: () -> Unit = {}) = viewModelScope.launch {
        deleteDietData(c)
        onDone()
    }

    companion object {
        fun factory(context: Context, clock: DietClock = DietClock()): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = DietViewModel(DietContainer.get(context), clock) as T
        }

        /** Everything the user put in, gone: diet.db, the safety answer and the diet settings (the tab stays). */
        suspend fun deleteDietData(c: DietContainer) {
            c.repo.deleteAll()
            c.safety.clear()
            c.settings.reset()
        }
    }
}

/** What setup collected (§2.1). [safety] null means the question wasn't asked (under 18). */
data class SetupResult(
    val profile: DietProfile,
    val weightKg: Double?,
    val safety: SafetyAnswers?,
    val state: SetupState,
    val justTrack: Boolean,
    val hideCalories: Boolean = false,
    val hideWeight: Boolean = false,
    val hideBodyFat: Boolean = false,
    val wifiOnly: Boolean = true,
    val download: Boolean = false,
)
