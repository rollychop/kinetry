package app.klabs.kinetry.diet.ui

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import app.klabs.kinetry.core.diet.AdaptiveTdee
import app.klabs.kinetry.core.diet.BodyComp
import app.klabs.kinetry.core.diet.Diary
import app.klabs.kinetry.core.diet.DietMode
import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.core.diet.GentleFlags
import app.klabs.kinetry.core.diet.Goal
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
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.data.user.PlateWithItems
import app.klabs.kinetry.diet.data.user.TargetSnapshot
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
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
    private val flags = MutableStateFlow<List<FlagKind>>(emptyList())
    private val adaptive = MutableStateFlow<AdaptiveStatus?>(null)

    private val bodyData = combine(repo.weighIns, repo.measurements, repo.latestSnapshot) { w, m, snap -> Triple(w, m, snap) }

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

    private val barcodePackUi = combine(c.barcodeProgress(), packTick) { p, _ ->
        val installed = c.barcodeInstalled()
        PackUi(
            installed = installed,
            downloadBytes = c.barcodeDownloadBytes(),
            installedBytes = if (installed) c.barcodeInstalledBytes() else null,
            version = if (installed) c.barcodeVersion() else null,
            progress = p,
            metered = c.metered(),
            latestVersion = c.barcodeLatestVersion(),
        )
    }.flowOn(Dispatchers.IO)

    // The safety file is first read on IO, not on the thread that builds the container.
    private val safetyReason = flow { emitAll(c.safety.reason) }.flowOn(Dispatchers.IO)

    val ui: StateFlow<DietUi> = combine(
        c.settings.settings, repo.profile, safetyReason, bodyData, dayData,
    ) { s, p, safety, (weighIns, measurements, snapshot), (entries, water, status) ->
        DietUi(
            settings = s, profile = p, safety = safety, weightKg = weighIns.lastOrNull()?.kg, entries = entries, waterMl = water, day = status,
            weighIns = weighIns, measurements = measurements, snapshot = snapshot,
        )
    }.combine(packUi) { u, pack -> u.copy(pack = pack) }
        .combine(barcodePackUi) { u, pack -> u.copy(barcodePack = pack) }
        .combine(flags) { u, f -> u.copy(flags = f) }
        .combine(adaptive) { u, a -> u.copy(adaptive = a) }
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
        result.safety?.let { a -> withContext(Dispatchers.IO) { c.safety.save(a.reason) } }
        result.weightKg?.let { recordWeighIn(epochDay, it) }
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

    /**
     * Profile → Save. The goal's start day moves only on a goal change (a pace tweak doesn't restart adaptive's
     * skip of a deficit's first week; D3 review #10). An activity change resets adaptive energy use to the formula,
     * learning again from that day. A weight given here is a weigh-in like any other ([recordWeighIn]).
     */
    fun saveProfile(p: DietProfile, weightKg: Double? = null) = viewModelScope.launch {
        val old = repo.profileNow()
        val goalChanged = old == null || old.goal != p.goal
        repo.saveProfile(p.copy(goalStartedEpochDay = if (goalChanged) epochDay else p.goalStartedEpochDay))
        if (old != null && old.activity != p.activity) resetAdaptive(p)
        weightKg?.let { recordWeighIn(epochDay, it) }
    }

    /**
     * The activity level changed: the adaptive factor partly made up for the old level, so it goes back to 1 (the
     * formula alone) with the reason ACTIVITY_CHANGED, and learns again from logs made after today.
     */
    private suspend fun resetAdaptive(p: DietProfile) = adaptiveLock.withLock {
        val input = ui.value.copy(profile = p, snapshot = null).input ?: return@withLock
        val t = TargetMath.compute(input.copy(tdeeFactor = 1.0))
        repo.saveSnapshot(
            TargetSnapshot(
                weekStartEpochDay = epochDay, tdeePrior = t.tdeePrior, tdeeObs = null, confidence = 0.0, tdeeUsed = t.tdeePrior,
                kcalTarget = t.kcal ?: 0, proteinG = t.proteinG, fibreG = t.fibreG, waterMl = t.waterMl,
                floorApplied = t.floorApplied, reason = REASON_ACTIVITY_CHANGED,
            ),
        )
    }

    /**
     * A typed target, stored as typed: the targets are worked out with it clamped at the floor
     * (TargetMath.compute), so the neutral note keeps showing while it is below. Null clears it.
     */
    fun setCustomTarget(kcal: Int?) = viewModelScope.launch {
        val p = repo.profileNow() ?: return@launch
        val floor = ui.value.targets?.floorKcal
        repo.saveProfile(p.copy(customKcal = kcal?.coerceAtLeast(0)))
        // The raw attempt, for "target edited below the floor twice" (§3.4).
        if (kcal != null && floor != null) repo.recordTargetEdit(kcal, floor)
        evaluateFlags()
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


    // ---- Body (D3) ----

    /**
     * The Food tab came to the screen: read the clock, switch a Lose goal to Maintain under BMI 18.5, recompute
     * adaptive energy use if a week has passed (no background work), and work out which gentle flags show.
     */
    fun onFoodOpen() = viewModelScope.launch {
        refreshClock()
        ui.first { it.loaded }
        checkLowBmi()
        recomputeAdaptive()
        evaluateFlags()
    }

    /**
     * A weigh-in for today ([kg] in kilograms). Also written to Health Connect when the user turned that on. Under
     * Hide weight the screen shows only "Saved" afterwards.
     */
    fun saveWeighIn(kg: Double) = viewModelScope.launch { recordWeighIn(epochDay, kg) }

    /**
     * Every weigh-in, from the weigh-in screen, setup or Profile: saved, copied to the app's sink (none in this
     * build: writing weight to Health Connect is off until the owner approves it), then the low-BMI check and flags.
     */
    private suspend fun recordWeighIn(day: Long, kg: Double) {
        repo.addWeighIn(day, kg)
        withContext(Dispatchers.IO) { runCatching { DietContainer.weightSink?.written(day, kg) } }
        checkLowBmi()
        evaluateFlags()
    }

    /**
     * True when [kg] is more than 5% from the trend of recent weigh-ins (today's own left out, since a second
     * weigh-in today replaces it): the weigh-in screen asks "Save anyway?" without showing either number (#8).
     */
    fun weighInOutlier(kg: Double): Boolean {
        val today = epochDay
        val t = app.klabs.kinetry.core.diet.Trend.ema(ui.value.weighIns.filter { it.epochDay < today }.map { app.klabs.kinetry.core.diet.WeightPoint(it.epochDay, it.kg) })
        return app.klabs.kinetry.core.diet.Trend.outlier(t, kg, today)
    }

    fun deleteWeighIn(day: Long) = viewModelScope.launch {
        repo.deleteWeighIn(day)
        withContext(Dispatchers.IO) { runCatching { DietContainer.weightSink?.deleted(day) } }
        evaluateFlags()
    }

    /** Today's measurement: each site's averaged readings (null where not measured), and a scale or scan value. */
    fun saveMeasurement(waistCm: Double?, neckCm: Double?, hipCm: Double?, deviceBfPct: Double?, deviceLabel: String?) = viewModelScope.launch {
        if (waistCm == null && neckCm == null && hipCm == null && deviceBfPct == null) return@launch
        repo.addMeasurement(
            Measurement(
                epochDay = epochDay, waistCm = waistCm, neckCm = neckCm, hipCm = hipCm,
                deviceBfPct = deviceBfPct, deviceLabel = deviceLabel?.trim()?.takeIf { it.isNotEmpty() && deviceBfPct != null }?.take(40),
                createdAt = clock.now(),
            ),
        )
    }

    fun deleteMeasurement(id: Long) = viewModelScope.launch { repo.deleteMeasurement(id) }

    /** "Use my body fat estimate for energy use" (Katch–McArdle averaged with Mifflin–St Jeor). */
    fun setBodyFatForBmr(on: Boolean) = viewModelScope.launch {
        val p = repo.profileNow() ?: return@launch
        repo.saveProfile(p.copy(bfForBmr = on))
    }

    /** The one-time "often called 'skinny fat'" line was on screen: never again (§2.8). */
    fun markAkaShown() = updateSettings { if (it.akaShown) it else it.copy(akaShown = true) }

    /** From the insight card: Maintain (recomposition) instead of a deficit or surplus. */
    fun useMaintain(onDone: (previous: DietProfile) -> Unit = {}) = viewModelScope.launch {
        val p = repo.profileNow() ?: return@launch
        if (p.goal != Goal.MAINTAIN.name) {
            repo.saveProfile(p.copy(goal = Goal.MAINTAIN.name, goalStartedEpochDay = epochDay))
            onDone(p)
        }
    }

    /** From the fast-loss flag: the gentle pace (0.25% a week). A pace change keeps the goal's start day. */
    fun useGentlePace(onDone: (previous: DietProfile) -> Unit = {}) = viewModelScope.launch {
        val p = repo.profileNow() ?: return@launch
        repo.saveProfile(p.copy(ratePctPerWeek = app.klabs.kinetry.core.diet.Pace.GENTLE.pctPerWeek))
        dismissFlag(FlagKind.FAST_LOSS)
        onDone(p)
    }

    /** Undo of Use Maintain or the gentle pace: the profile as it was (the flag stays dismissed). */
    fun restoreProfile(p: DietProfile) = viewModelScope.launch { repo.saveProfile(p) }

    /** Flag work one at a time: an evaluation already running can't bring back a flag just dismissed. */
    private val flagLock = kotlinx.coroutines.sync.Mutex()

    fun dismissFlag(kind: FlagKind) = viewModelScope.launch {
        flagLock.withLock {
            repo.dismissFlag(kind)
            flags.value = flags.value - kind
        }
    }

    /**
     * A Lose goal under BMI 18.5 switches to Maintain, with a kind note (§3.3). It goes by the trend, not the last
     * weigh-in, so one typo (57 typed for 75, blind under Hide weight) doesn't switch the goal (D3 review #8).
     */
    private suspend fun checkLowBmi() {
        val p = repo.profileNow() ?: return
        if (p.goal != Goal.LOSE.name) return
        val h = p.heightCm ?: return
        val kg = app.klabs.kinetry.core.diet.Trend.ema(repo.weighInsNow().map { app.klabs.kinetry.core.diet.WeightPoint(it.epochDay, it.kg) })
            .lastOrNull()?.trend ?: return
        if (BodyComp.bmiClass(BodyComp.bmi(kg, h), app.klabs.kinetry.core.diet.BmiCutoffs.WHO) == app.klabs.kinetry.core.diet.BmiClass.BELOW) {
            repo.saveProfile(p.copy(goal = Goal.MAINTAIN.name, goalStartedEpochDay = epochDay))
            repo.flagShown(FlagKind.GOAL_SWITCHED)
        }
    }

    /**
     * Adaptive energy use (§5): the counts for "Learning from your logs" every time, and a recompute at most once a
     * week, moving the energy use by at most ±150 kcal. Only with targets.
     */
    private val adaptiveLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun recomputeAdaptive() = adaptiveLock.withLock { recomputeAdaptiveLocked() }

    private suspend fun recomputeAdaptiveLocked() {
        val u = ui.value
        val input = u.input
        if (u.mode != DietMode.TARGETS || input == null) {
            adaptive.value = null
            return
        }
        val today = epochDay
        val prior = app.klabs.kinetry.core.diet.TargetMath.compute(input.copy(tdeeFactor = 1.0)).tdeePrior
        val days = repo.intakes(today - 60, today - 1)
        val weighs = repo.weighInsNow().map { app.klabs.kinetry.core.diet.WeightPoint(it.epochDay, it.kg) }
        val profile = repo.profileNow() ?: return
        val deficit = input.goal == Goal.LOSE
        val r = AdaptiveTdee.compute(today, days, weighs, prior, profile.goalStartedEpochDay, deficit, learnFrom = repo.lastActivityChange() ?: Long.MIN_VALUE)
        adaptive.value = AdaptiveStatus(r.completeDays, r.weighIns, r.ready)
        val last = repo.latestSnapshotNow()
        if (!r.ready || !AdaptiveTdee.due(last?.weekStartEpochDay, today)) return
        val previous = last?.takeIf { it.tdeePrior > 0 }?.let { it.tdeeUsed / it.tdeePrior * prior } ?: prior
        val used = AdaptiveTdee.step(previous, r.tdee)
        val t = app.klabs.kinetry.core.diet.TargetMath.compute(input.copy(tdeeFactor = used / prior))
        repo.saveSnapshot(
            TargetSnapshot(
                weekStartEpochDay = today, tdeePrior = prior, tdeeObs = r.tdeeObs, confidence = r.confidence, tdeeUsed = used,
                kcalTarget = t.kcal ?: 0, proteinG = t.proteinG, fibreG = t.fibreG, waterMl = t.waterMl,
                floorApplied = t.floorApplied, reason = "ADAPTIVE",
            ),
        )
    }

    /** Which gentle flags hold now, after the once-per-14-days throttle (§3.4). */
    private suspend fun evaluateFlags() = flagLock.withLock { evaluateFlagsLocked() }

    private suspend fun evaluateFlagsLocked() {
        val u = ui.value
        // Flags are about targets (a floor, a pace): none without them, so none in Just track, for under-18s or
        // with a no-targets reason (pregnancy, a health condition including an eating disorder; D3 review #2).
        if (!u.loaded || u.minor || u.profile == null || u.mode != DietMode.TARGETS || u.noTargetsReason) {
            flags.value = emptyList()
            return
        }
        val today = epochDay
        val now = clock.now()
        val records = repo.flagRecords()
        // The trend from the database, not the screen state: a weigh-in saved a moment ago counts.
        val trend = app.klabs.kinetry.core.diet.Trend.ema(repo.weighInsNow().map { app.klabs.kinetry.core.diet.WeightPoint(it.epochDay, it.kg) })
        val held = buildList {
            // "Faster than the pace you picked": only a Lose goal has a pace.
            if (u.goal == Goal.LOSE && GentleFlags.fastLoss(trend, today)) add(FlagKind.FAST_LOSS)
            val floor = u.input?.let { app.klabs.kinetry.core.diet.TargetMath.compute(it).floorKcal }
            if (floor != null && GentleFlags.lowIntake(repo.intakes(today - GentleFlags.LOW_INTAKE_LOOKBACK, today - 1), floor, today)) add(FlagKind.LOW_INTAKE)
            val since = records[FlagKind.BELOW_FLOOR_EDITS]?.dismissedAt ?: 0L
            if (GentleFlags.belowFloorEdits(repo.belowFloorEditsSince(since))) add(FlagKind.BELOW_FLOOR_EDITS)
        }
        val shown = held.filter { GentleFlags.visible(records[it], now) }
        for (k in shown) if (GentleFlags.startsShowing(records[k], now)) repo.flagShown(k)
        // The goal switch is a one-off note: on screen until dismissed.
        val switched = records[FlagKind.GOAL_SWITCHED]?.takeIf { it.dismissedAt == null }?.let { FlagKind.GOAL_SWITCHED }
        flags.value = listOfNotNull(switched) + shown
    }

    /** Download from a tap that showed the size. [mobileDataOnce]: "Use mobile data this time". */
    fun download(mobileDataOnce: Boolean = false) {
        c.download(ui.value.settings.wifiOnly, mobileDataOnce)
        refreshPacks()
    }

    fun cancelDownload() { c.cancelDownload(); refreshPacks() }

    fun removePack() = viewModelScope.launch { c.removePack(); refreshPacks() }

    // ---- Barcode (D4) ----

    /** The barcode pack's download, from a tap on a button that shows its size. */
    fun downloadBarcode(mobileDataOnce: Boolean = false) {
        c.downloadBarcode(ui.value.settings.wifiOnly, mobileDataOnce)
        refreshPacks()
    }

    fun cancelBarcode() { c.cancelBarcode(); refreshPacks() }

    fun removeBarcodePack() = viewModelScope.launch { c.removeBarcode(); refreshPacks() }

    /** Looks [code] up offline (diet.db, then the barcode pack); [onResult] runs on the main thread. */
    fun lookupBarcode(code: String, onResult: (app.klabs.kinetry.diet.data.BarcodeLookup) -> Unit) = viewModelScope.launch {
        onResult(repo.lookupBarcode(code))
    }

    /** The name of another of the user's foods already saved with [code] (the custom food form's note). */
    suspend fun barcodeOwner(code: String, exceptId: Long): String? = repo.barcodeOwner(code, exceptId)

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

        /** A target snapshot that resets adaptive energy use after an activity change. */
        const val REASON_ACTIVITY_CHANGED = "ACTIVITY_CHANGED"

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
