package app.klabs.kinetry.diet.ui

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import app.klabs.kinetry.core.diet.Diary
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
class DietViewModel(
    private val c: DietContainer,
    private val clock: DietClock = DietClock(),
    /** Search's slot, query and tab, kept across process death (the back stack comes back on search). */
    private val saved: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val repo = c.repo
    private val day = MutableStateFlow(clock.today())
    private val hour = MutableStateFlow(clock.hour())
    private val packTick = MutableStateFlow(0)
    private val pounds = MutableStateFlow(false)

    private val dayData = day.flatMapLatest { d ->
        val e = d.toEpochDay()
        combine(repo.entries(e), repo.waterMl(e), repo.dayStatus(e)) { entries, water, status -> Triple(entries, water, status) }
    }

    // installed.json and file sizes are read off the main thread, once per emission.
    private val packUi = combine(c.progress(), packTick) { p, _ ->
        val installed = c.packInstalled()
        PackUi(
            installed = installed,
            downloadBytes = c.downloadBytes(),
            installedBytes = if (installed) c.installedBytes() else null,
            version = if (installed) c.installedVersion() else null,
            progress = p,
            metered = c.metered(),
            latestVersion = c.latestVersion(),
        )
    }.flowOn(Dispatchers.IO)

    // The safety file is first read on IO, not on the thread that builds the container.
    private val safetyReason = flow { emitAll(c.safety.reason) }.flowOn(Dispatchers.IO)

    val ui: StateFlow<DietUi> = combine(
        c.settings.settings, repo.profile, safetyReason, repo.latestWeighIn, dayData,
    ) { s, p, safety, w, (entries, water, status) ->
        DietUi(settings = s, profile = p, safety = safety, weightKg = w?.kg, entries = entries, waterMl = water, day = status)
    }.combine(packUi) { u, pack -> u.copy(pack = pack) }
        .combine(day) { u, d -> u.copy(today = d) }
        .combine(hour) { u, h -> u.copy(hour = h) }
        .combine(pounds) { u, lb -> u.copy(pounds = lb) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, DietUi(loaded = false, today = clock.today(), hour = clock.hour()))

    /** For the app's bottom bar: only this, so the app root doesn't recompose on every diary change. Null until read. */
    val showFoodTab: StateFlow<Boolean?> = c.settings.settings.map<DietSettings, Boolean?> { it.showFoodTab }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** For Today: whether the Food today card shows. */
    val todayCard: StateFlow<Boolean> = c.settings.settings.map { it.todayCard }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Search
    private val query = saved.getStateFlow(KEY_QUERY, "")
    private val tab = saved.getStateFlow(KEY_TAB, SearchTab.RECENT.name).map { n -> SearchTab.entries.firstOrNull { it.name == n } ?: SearchTab.RECENT }
    // No slot saved yet: the slot for the time of day, never a fixed Lunch.
    private val slot = saved.getStateFlow(KEY_SLOT, "").map { n -> MealSlot.entries.firstOrNull { it.name == n } ?: slotNow() }

    private val results = query.debounce(120).distinctUntilChanged().combine(repo.profile.map { it?.dietPref ?: "ANY" }) { q, pref -> q to pref }
        .combine(packTick) { qp, _ -> qp }
        .mapLatest { (q, pref) -> if (q.isBlank()) null else repo.search(q, pref) }

    private val favouriteRefs = repo.favourites.map { list -> list.map { it.foodRef }.toSet() }

    private val recentRows = combine(repo.recent, favouriteRefs) { r, f -> r to f }.mapLatest { (recent, favs) ->
        val refs = recent.mapNotNull { it.foodRef }
        val choices = repo.choices(refs)
        refs.mapNotNull { ref -> choices[ref]?.let { ChoiceRow(it, ref in favs) } }
    }

    private val favouriteRows = repo.favourites.mapLatest { list ->
        val choices = repo.choices(list.map { it.foodRef })
        list.mapNotNull { f -> choices[f.foodRef]?.let { ChoiceRow(it, true) } }
    }

    val search: StateFlow<SearchUi> = combine(query, tab, slot, results, recentRows) { q, t, s, r, recent ->
        SearchUi(query = q, tab = t, slot = s, results = r.orEmpty(), searched = r != null, recent = recent)
    }.combine(favouriteRows) { u, f -> u.copy(favourites = f) }
        .combine(repo.customFoods) { u, cf -> u.copy(customs = cf) }
        .combine(repo.plates) { u, p -> u.copy(plates = p) }
        .combine(favouriteRefs) { u, refs -> u.copy(favouriteRefs = refs) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUi(slot = currentSlotOr(slotNow())))

    /** The slot search (and a new quick add) logs to: the one it was opened for, else the time of day's. */
    fun searchSlot(): MealSlot = currentSlotOr(slotNow())

    private fun currentSlotOr(fallback: MealSlot): MealSlot =
        saved.get<String>(KEY_SLOT)?.let { n -> MealSlot.entries.firstOrNull { it.name == n } } ?: fallback

    /** The slot for the time of day, read from the clock now (not when a flow last emitted). */
    fun slotNow(): MealSlot {
        refreshClock()
        val s = ui.value.settings
        return Diary.slotAt(hour.value, Diary.slots(s.showEarlyTea, s.showLateNight))
    }

    /**
     * Reads the clock again: the date moves on at midnight and the hour picks the slot. Called before every write
     * and when the Food tab comes back to the screen, so a phone left open overnight logs into the new day.
     */
    fun refreshClock() {
        val d = clock.today()
        if (d != day.value) day.value = d
        val h = clock.hour()
        if (h != hour.value) hour.value = h
    }

    /** The app's day ticker (midnight, a date or time change, travel). */
    fun setDay(d: LocalDate) {
        day.value = d
        hour.value = clock.hour()
    }
    fun setPounds(lb: Boolean) { pounds.value = lb }
    fun setQuery(q: String) { saved[KEY_QUERY] = q }
    fun setTab(t: SearchTab) { saved[KEY_TAB] = t.name }
    fun setSlot(s: MealSlot) { saved[KEY_SLOT] = s.name }

    /** Re-reads pack state from disk (after a download or a removal). */
    fun refreshPacks() { packTick.value++ }

    /** Today's epoch day, from the clock at the moment of the write. */
    private val epochDay: Long get() {
        refreshClock()
        return day.value.toEpochDay()
    }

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
        result.safety?.let { a -> withContext(Dispatchers.IO) { c.safety.save(a.reason) } }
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
    fun answerSafety(a: SafetyAnswers) = viewModelScope.launch { withContext(Dispatchers.IO) { c.safety.save(a.reason) } }

    /** "Have you had your birthday this year?" answered in the Log (exactly 18 by year, §3.1). */
    fun answerBirthday(hadBirthday: Boolean) = viewModelScope.launch {
        val p = repo.profileNow() ?: return@launch
        refreshClock()
        repo.saveProfile(p.copy(birthdayPassed = hadBirthday, birthdayAnsweredYear = day.value.year))
    }

    fun saveProfile(p: DietProfile, weightKg: Double? = null) = viewModelScope.launch {
        val old = repo.profileNow()
        val goalChanged = old == null || old.goal != p.goal || old.ratePctPerWeek != p.ratePctPerWeek
        repo.saveProfile(p.copy(goalStartedEpochDay = if (goalChanged) epochDay else p.goalStartedEpochDay))
        weightKg?.let { repo.addWeighIn(epochDay, it) }
    }

    /**
     * A typed target, stored as typed: the targets are worked out with it clamped at the floor
     * (TargetMath.compute), so the neutral note keeps showing while it is below. Null clears it.
     */
    fun setCustomTarget(kcal: Int?) = viewModelScope.launch {
        val p = repo.profileNow() ?: return@launch
        repo.saveProfile(p.copy(customKcal = kcal?.coerceAtLeast(0)))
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

    /** [estimate]: the diary without numbers stores a quick add with no energy (0, marked as an estimate). */
    fun quickAdd(name: String, n: Nutrients, slot: MealSlot, estimate: Boolean = false) =
        viewModelScope.launch { repo.quickAdd(name, n, slot, epochDay, estimate) }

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
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
                DietViewModel(DietContainer.get(context), clock, runCatching { extras.createSavedStateHandle() }.getOrElse { SavedStateHandle() }) as T
        }

        /** Everything the user put in, gone: diet.db, the safety answer and the diet settings (the tab stays). */
        suspend fun deleteDietData(c: DietContainer) {
            c.repo.deleteAll()
            withContext(Dispatchers.IO) { c.safety.clear() }
            c.settings.reset()
        }

        private const val KEY_QUERY = "diet.search.query"
        private const val KEY_TAB = "diet.search.tab"
        private const val KEY_SLOT = "diet.search.slot"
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
