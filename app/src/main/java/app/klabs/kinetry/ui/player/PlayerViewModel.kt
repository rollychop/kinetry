package app.klabs.kinetry.ui.player

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.Program
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.log.CustomPlans
import app.klabs.kinetry.core.log.DraftSet
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntries
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.ProgressModel
import app.klabs.kinetry.core.log.SessionSummary
import app.klabs.kinetry.core.log.Summaries
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.core.training.SetResult
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.MonotonicClock
import app.klabs.kinetry.data.RestAlerts
import app.klabs.kinetry.data.RestInfo
import app.klabs.kinetry.data.TimerInfo
import app.klabs.kinetry.data.TrainingRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.UUID

/** What a workout is started from. */
sealed interface PlayerLaunch {
    /** A plan day (built-in or custom plan). */
    data class PlanDay(val programId: String, val day: Int) : PlayerLaunch

    /** The "next session" list from the Library. */
    data object Next : PlayerLaunch

    /** One move, from its detail page. */
    data class Single(val exerciseId: String) : PlayerLaunch

    /** The workout that was in progress when the app closed. */
    data object Resume : PlayerLaunch

    companion object {
        fun route(l: PlayerLaunch): String = when (l) {
            is PlanDay -> "player/plan/${l.programId}/${l.day}"
            Next -> "player/next/-/0"
            is Single -> "player/exercise/${l.exerciseId}/0"
            Resume -> "player/resume/-/0"
        }

        fun from(kind: String?, arg: String?, day: Int): PlayerLaunch = when (kind) {
            "plan" -> PlanDay(arg.orEmpty(), day)
            "exercise" -> Single(arg.orEmpty())
            "resume" -> Resume
            else -> Next
        }
    }
}

/**
 * The words the player puts in a session's title, so they come from string resources (tests and
 * previews use the English defaults).
 */
class PlayerText(
    /** "Plan · Day A", "Squat · Plank". */
    val two: (String, String) -> String = { a, b -> "$a · $b" },
    /** "Squat · Plank +2". */
    val more: (String, String, Int) -> String = { a, b, n -> "$a · $b +$n" },
)

/** Everything the player's ViewModel reads or writes outside itself, so tests can pass fakes. */
class PlayerDeps(
    val content: ContentRepository,
    val training: TrainingRepository,
    val settings: suspend () -> AppSettings,
    val updateSettings: suspend ((AppSettings) -> AppSettings) -> Unit,
    val alerts: RestAlerts = RestAlerts.None,
    /**
     * The player's time, epoch ms. In the app a [MonotonicClock]: it never jumps when the phone's clock is
     * changed, so a rest can't stretch or end early. Tests pass a fake.
     */
    val clock: () -> Long = MonotonicClock(),
    val zone: ZoneId = ZoneId.systemDefault(),
    /** Moves time forward four times a second while a timer runs; tests turn it off and call [PlayerViewModel.tick]. */
    val autoTick: Boolean = true,
    /** The settings as they change (the app's store), so the ViewModel never holds a screen's stale copy. */
    val settingsFlow: Flow<AppSettings>? = null,
    val text: PlayerText = PlayerText(),
    /**
     * Where Save runs, so leaving the screen (the ViewModel cleared) can't cancel it between the insert and
     * clearing the draft. The app passes [app.klabs.kinetry.data.AppScope]; null runs it in the ViewModel's scope.
     */
    val saveScope: CoroutineScope? = null,
    /**
     * Fires when the phone's clock or time zone is set (N14): the rest notification's chronometer counts
     * to a wall-clock time, so it is posted again. The player's own clock doesn't move.
     */
    val clockChanges: Flow<Unit>? = null,
    /**
     * Runs once a workout is saved (after the screen has closed), in [saveScope]: the app writes it to
     * Health Connect when that is on. A failure here never touches the saved workout.
     */
    val onSaved: suspend (LogSession) -> Unit = {},
)

/** Everything the player screen can ask for. */
interface PlayerActions {
    fun setWeight(kg: Double?)
    fun setReps(reps: Int)
    fun logSet()
    fun startTimer()
    fun pauseTimer()
    fun adjustRest(deltaSec: Int)
    fun skipRest()
    /** Rest pause and resume (B9.9), and +15 s on a running hold or block. */
    fun pauseRest() = Unit
    fun resumeRest() = Unit
    fun extendTimer(deltaSec: Int) = Unit
    fun skipExercise()
    fun jumpTo(index: Int)
    fun move(from: Int, to: Int)
    fun addSet()
    fun editSet(id: Long, weightKg: Double?, reps: Int?, holdSec: Int?, durationSec: Int?)

    /** Returns the deleted set, for Undo. */
    fun deleteSet(id: Long): DraftSet?
    fun restoreSet(set: DraftSet)
    fun finish()
    fun resume()

    /** Hands-free Done (a double tap on the hands-free screen, an earphone button): Player.done (G-A). */
    fun done() = Unit

    /** Hands-free pause or resume (a 1 s hold on the hands-free screen, play/pause on the earphones). */
    fun toggleGuide() = Unit

    /** Stops the guide's lead-in (Wait) or takes it up again (Resume). */
    fun holdGuide() = Unit
    fun resumeGuide() = Unit

    object None : PlayerActions {
        override fun setWeight(kg: Double?) = Unit
        override fun setReps(reps: Int) = Unit
        override fun logSet() = Unit
        override fun startTimer() = Unit
        override fun pauseTimer() = Unit
        override fun adjustRest(deltaSec: Int) = Unit
        override fun skipRest() = Unit
        override fun skipExercise() = Unit
        override fun jumpTo(index: Int) = Unit
        override fun move(from: Int, to: Int) = Unit
        override fun addSet() = Unit
        override fun editSet(id: Long, weightKg: Double?, reps: Int?, holdSec: Int?, durationSec: Int?) = Unit
        override fun deleteSet(id: Long): DraftSet? = null
        override fun restoreSet(set: DraftSet) = Unit
        override fun finish() = Unit
        override fun resume() = Unit
    }
}

/**
 * Runs a workout. The state is [PlayerState], changed only through core's [Player]; after every change
 * it is written to the SavedStateHandle (process death) and, once it has a set, to the draft (the app
 * was closed), so a session is never lost before Save.
 *
 * Starting a new workout while another with logged sets waits to be resumed never overwrites it:
 * [unfinished] holds that workout until the user picks [resumeUnfinished] or [discardUnfinished].
 */
class PlayerViewModel(
    private val handle: SavedStateHandle,
    private val launch: PlayerLaunch,
    private val d: PlayerDeps,
    autoLoad: Boolean = true,
) : ViewModel(), PlayerActions {
    private val _state = MutableStateFlow<PlayerState?>(null)
    val state: StateFlow<PlayerState?> = _state.asStateFlow()

    /** True once the session is saved or discarded; the screen then closes. */
    private val _closed = MutableStateFlow(false)
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    /**
     * Another workout with logged sets that was waiting to be resumed when this one started. While it is
     * set, the draft on disk stays that workout's: ask "Resume it or discard it?".
     */
    private val _unfinished = MutableStateFlow<PlayerState?>(null)
    val unfinished: StateFlow<PlayerState?> = _unfinished.asStateFlow()

    /** True while Save runs (show the button as busy; taps are ignored anyway). */
    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    /** True when the last Save failed (the workout is kept; say so and let the user try again). */
    private val _saveFailed = MutableStateFlow(false)
    val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()

    /** The finish summary while the session is done, worked out off the main thread. */
    private val _summary = MutableStateFlow<SessionSummary?>(null)
    val summaryState: StateFlow<SessionSummary?> = _summary.asStateFlow()

    /** Saved sessions before this one (for PREV, progression and PRs). */
    var history: List<LogSession> = emptyList()
        private set
    private val previousCache = HashMap<String, List<LogSet>>()

    private var settingsNow: AppSettings? = null

    /**
     * The content names come from: the screen hands in the current language's copy ([useContent]), since
     * this ViewModel outlives the activity a language switch recreates (notifications then follow the switch).
     */
    private var content: ContentRepository = d.content

    /**
     * Draft writes, in order, off the main thread: the latest state replaces any not yet written, and
     * a clear (on Save or Discard) always lands after the last write.
     */
    private sealed interface Write {
        class Save(val json: String) : Write
        class Clear(val done: CompletableDeferred<Unit>) : Write
    }
    private val writes = Channel<Write>(Channel.CONFLATED)
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        for (w in writes) {
            when (w) {
                is Write.Save -> runCatching { d.training.saveDraft(w.json, d.clock()) }
                is Write.Clear -> { runCatching { d.training.clearDraft() }; w.done.complete(Unit) }
            }
        }
    }
    private var closing = false

    /** True once this player has written the draft (or it is the draft): later states always follow. */
    private var ownsDraft = launch == PlayerLaunch.Resume

    /** When Log set last logged a set, so a quick second tap is dropped (rest 0 leaves the button in place). */
    private var lastLogAt: Long? = null

    private val saveLock = Mutex()
    private var savedId: Long? = null
    private var summaryJob: Job? = null
    private var timerShowing = false

    init {
        if (autoLoad) viewModelScope.launch { load() }
        d.settingsFlow?.let { f ->
            viewModelScope.launch {
                f.collect { s ->
                    val before = settingsNow
                    settingsNow = s
                    // Rest over switched off (or on) mid-rest: cancel (or set) the alarm already made (N14).
                    if (before != null && before.restOverAlert != s.restOverAlert) _state.value?.let(::alertRest)
                    // When a set is done changed mid-workout: the next phase follows it (guided mode G-A).
                    if (before != null && before.setAdvance != s.setAdvance) act { Player.withAdvance(it, s.setAdvance) }
                }
            }
        }
        d.clockChanges?.let { f -> viewModelScope.launch { f.collect { refreshRestAlert() } } }
        if (d.autoTick) {
            viewModelScope.launch {
                // Wakes only while a rest or a running timer needs it.
                _state.map { it?.let(::isTimed) == true }.distinctUntilChanged().collectLatest { timed ->
                    while (timed && isActive) {
                        delay(TICK_MS)
                        tick()
                    }
                }
            }
        }
    }

    /** A rest counting down or a timer running; a paused rest or timer needs no ticks (N4). */
    private fun isTimed(s: PlayerState): Boolean = when (val p = s.phase) {
        is Phase.Resting -> p.pausedLeftMs == null
        is Phase.Timing -> p.startedAt != null
        // A hands-free lead-in counting down to a hold or block that starts by itself.
        Phase.Ready -> s.readyAt != null && s.current?.kind != app.klabs.kinetry.core.log.WorkKind.STRENGTH
        else -> false
    }

    /** Names in notifications follow the app's language: the screen calls this with each content it shows. */
    fun useContent(repo: ContentRepository) {
        if (repo === content) return
        content = repo
        _state.value?.let { refreshRestAlert() }
    }

    /** The player's time now, for drawing timers (the same clock the state uses). */
    fun now(): Long = d.clock()

    /** Restores the session in progress, or builds a new one from [launch]. */
    suspend fun load() {
        history = withContext(Dispatchers.Default) { d.training.historyNow() }
        previousCache.clear()
        if (settingsNow == null) settingsNow = runCatching { d.settings() }.getOrNull()
        val saved = handle.get<String>(KEY)?.let(Player::fromJson)
        if (saved != null && saved.sets.isNotEmpty()) ownsDraft = true
        // The draft on disk is read whenever it may be another workout's: always when nothing was saved,
        // and after process death while this one has no sets yet, so a "Resume or discard?" that was
        // open when the process died comes back (N1).
        val onDisk = if (saved == null || !ownsDraft) readDraft() else null
        val sameWorkout = saved != null && onDisk != null && onDisk.startedAt == saved.startedAt && onDisk.uid == saved.uid
        if (sameWorkout) ownsDraft = true
        val draft = if (launch == PlayerLaunch.Resume && saved == null) onDisk else null
        if (launch != PlayerLaunch.Resume && !ownsDraft && !sameWorkout) {
            _unfinished.value = onDisk?.takeIf { it.sets.isNotEmpty() }
        }
        // A workout read back (process death, the app reopened) never starts anything by itself: the guide
        // waits for Resume (guided-mode critique R1, R2).
        val s = (saved ?: draft)?.let(Player::restored) ?: build()
        _state.value = s
        persist(s)
        // A rest that ran out while the app was gone gets no notification; the next tick ends it.
        if (s.phase is Phase.Resting && Player.restRemaining(s, d.clock()) > 0) alertRest(s)
        showTimer(s)
        refreshSummary(s)
    }

    /**
     * The draft on disk, or null. A draft whose session is already in the log (Save went through but the
     * draft wasn't cleared) is cleared here instead of being offered again (N2).
     */
    private suspend fun readDraft(): PlayerState? {
        val disk = d.training.draftNow()?.let(Player::fromJson) ?: return null
        if (disk.uid.isNotEmpty() && history.any { it.uid == disk.uid }) {
            runCatching { d.training.clearDraft() }
            return null
        }
        return disk
    }

    private suspend fun build(): PlayerState {
        val settings = settingsNow ?: d.settings()
        val now = d.clock()
        val items: List<Pair<ProgramItem, app.klabs.kinetry.core.content.Exercise>>
        val source: PlayerSource
        when (val l = launch) {
            is PlayerLaunch.PlanDay -> {
                val program = program(l.programId)
                val day = program?.days?.getOrNull(l.day)
                val planned = day?.items.orEmpty().mapNotNull { i -> content.exercise(i.exerciseId)?.let { i to it } }
                // Moves added to "my next workout" run after the plan's own (shown in the session overview).
                val added = settings.nextSession.filter { id -> planned.none { it.second.id == id } }.mapNotNull(content::exercise)
                items = planned + added.map { PlayerEntries.defaultItem(it, settings.defaultRestSec) to it }
                val title = when {
                    program != null && day != null -> d.text.two(program.name, day.name)
                    else -> program?.name.orEmpty()
                }
                source = PlayerSource(title, program?.id, l.day, includesNext = settings.nextSession.isNotEmpty())
            }
            PlayerLaunch.Next, PlayerLaunch.Resume -> {
                val list = settings.nextSession.mapNotNull(content::exercise)
                items = list.map { PlayerEntries.defaultItem(it, settings.defaultRestSec) to it }
                source = PlayerSource(titleOf(list.map { it.name }), includesNext = list.isNotEmpty())
            }
            is PlayerLaunch.Single -> {
                val e = content.exercise(l.exerciseId)
                items = listOfNotNull(e?.let { PlayerEntries.defaultItem(it, settings.defaultRestSec) to it })
                source = PlayerSource(e?.name.orEmpty())
            }
        }
        val entries = PlayerEntries.build(
            items,
            { id -> previous(id).map { SetResult(it.weightKg, it.reps, it.holdSec) } },
            settings.unit,
            settings.plateIncrement,
        )
        return Player.start(source, entries, now, advance = settings.setAdvance)
    }

    private suspend fun program(id: String): Program? {
        content.program(id)?.let { return it }
        val customId = CustomPlans.idOf(id) ?: return null
        return d.training.customPlans.first().firstOrNull { it.id == customId }?.toProgram({ content.exercise(it)?.discipline })
    }

    private fun titleOf(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        2 -> d.text.two(names[0], names[1])
        else -> d.text.more(names[0], names[1], names.size - 2)
    }

    // ---- the unfinished workout ----

    /** Takes up the unfinished workout instead of the new one. */
    fun resumeUnfinished() {
        // Moved on to now first, so a rest that ran out while it waited doesn't flash its notification (N7).
        val other = _unfinished.value?.let { Player.tick(it, d.clock()) } ?: return
        _unfinished.value = null
        ownsDraft = true
        val old = _state.value
        _state.value = other
        persist(other)
        if (old != null) alertsFor(old, other, byClock = false)
        refreshSummary(other)
    }

    /** Drops the unfinished workout and goes on with the new one, which replaces it as the draft. */
    fun discardUnfinished() {
        if (_unfinished.value == null) return
        _unfinished.value = null
        ownsDraft = true
        _state.value?.let(::persist)
    }

    // ---- state changes ----

    private inline fun update(byClock: Boolean = false, change: (PlayerState) -> PlayerState) {
        val old = _state.value ?: return
        val new = change(old)
        if (new == old) return
        _state.value = new
        persist(new)
        alertsFor(old, new, byClock)
        if (old.phase != new.phase || old.sets != new.sets) refreshSummary(new)
    }

    /** Keeps the notifications in step with a change from [old] to [new]. */
    private fun alertsFor(old: PlayerState, new: PlayerState, byClock: Boolean) {
        val was = old.phase as? Phase.Resting
        val now = new.phase as? Phase.Resting
        val counting = now != null && now.pausedLeftMs == null
        val wasCounting = was != null && was.pausedLeftMs == null
        when {
            counting && !now!!.switchSide && (!wasCounting || restKey(old) != restKey(new)) -> alertRest(new)
            // Ran out by the clock: the "rest over" alert. Skipped or ended: the notification goes.
            wasCounting && now == null ->
                if (byClock && !was!!.switchSide) restInfo(old)?.let(d.alerts::restRanOut) ?: d.alerts.restEnded() else d.alerts.restEnded()
            // Paused: a still "Rest paused" notification stays, so the lock screen still says where things are (N4).
            wasCounting && !counting -> restInfo(new)?.let(d.alerts::restPaused) ?: d.alerts.restEnded()
        }
        if (old.phase != new.phase || old.cursor != new.cursor) showTimer(new)
    }

    /** What the rest notification shows, so a change to any of it (Add set during a rest) posts it again. */
    private fun restKey(s: PlayerState): Any? = restInfo(s)?.let { listOf(it.endsAt, it.nextName, it.nextSet, it.nextSets) }

    private fun restInfo(s: PlayerState): RestInfo? {
        val rest = s.phase as? Phase.Resting ?: return null
        if (rest.switchSide) return null
        val e = s.current ?: return null
        return RestInfo(
            rest.endsAt, content.exercise(e.exerciseId)?.name.orEmpty(), s.setIndex + 1, maxOf(e.sets, s.setIndex + 1),
            remainingMs = Player.restRemaining(s, d.clock()),
            alertWhenOver = settingsNow?.restOverAlert ?: true,
        )
    }

    private fun alertRest(s: PlayerState) {
        val rest = s.phase as? Phase.Resting ?: return
        val info = restInfo(s) ?: return
        if (rest.pausedLeftMs != null) d.alerts.restPaused(info) else d.alerts.restStarted(info)
    }

    /** The ongoing timer notification for a hold, a work block or a side switch; hidden otherwise. */
    private fun showTimer(s: PlayerState) {
        val e = s.current
        val name = e?.let { content.exercise(it.exerciseId)?.name }.orEmpty()
        val now = d.clock()
        val info = when (val p = s.phase) {
            is Phase.Timing -> e?.let {
                TimerInfo(
                    name, if (it.kind == WorkKind.INTERVAL) TimerInfo.Kind.WORK else TimerInfo.Kind.HOLD,
                    Player.timerElapsed(s, now), Player.timerTarget(s), p.startedAt != null,
                )
            }
            // A paused switch shows as paused, its time left frozen (N3).
            is Phase.Resting -> if (p.switchSide) {
                val total = p.endsAt - p.startedAt
                TimerInfo(name, TimerInfo.Kind.SWITCH, total - Player.restRemaining(s, now), total, p.pausedLeftMs == null)
            } else null
            else -> null
        }
        if (info != null) {
            d.alerts.timerShown(info)
            timerShowing = true
        } else if (timerShowing) {
            d.alerts.timerHidden()
            timerShowing = false
        }
    }


    private fun persist(s: PlayerState) {
        if (closing) return
        val json = s.toJson()
        handle[KEY] = json
        // Undecided: the draft on disk is the other workout's.
        if (_unfinished.value != null) return
        // Nothing worth keeping yet: an opened-and-left player must not replace anything.
        if (s.sets.isEmpty() && !ownsDraft) return
        ownsDraft = true
        writes.trySend(Write.Save(json))
    }

    private fun refreshSummary(s: PlayerState) {
        summaryJob?.cancel()
        if (s.phase !is Phase.Done) {
            _summary.value = null
            return
        }
        val h = history
        summaryJob = viewModelScope.launch {
            _summary.value = withContext(Dispatchers.Default) { Summaries.of(Player.toSession(s, "draft", now = d.clock()), h, d.zone) }
        }
    }

    fun tick() {
        val before = _state.value?.sets?.size
        update(byClock = true) { Player.tick(it, d.clock()) }
        // A hold that just logged itself absorbs a Done tapped a moment late.
        if (before != null && (_state.value?.sets?.size ?: 0) > before) lastLogAt = d.clock()
    }

    /** Shows the rest notification again (after the permission was just granted). */
    fun refreshRestAlert() {
        _state.value?.let { alertRest(it); showTimer(it) }
    }

    /** Any action but Log set: the next Log set is a new tap, not a double tap. */
    private inline fun act(change: (PlayerState) -> PlayerState) {
        lastLogAt = null
        update(change = change)
    }

    override fun setWeight(kg: Double?) = act { Player.setWeight(it, kg) }
    override fun setReps(reps: Int) = act { Player.setReps(it, reps) }

    override fun logSet() {
        val now = d.clock()
        val last = lastLogAt
        if (last != null && now - last in 0 until Player.LOG_DEBOUNCE_MS) return
        val before = _state.value?.sets?.size ?: return
        update { Player.logSet(it, now) }
        if ((_state.value?.sets?.size ?: 0) > before) lastLogAt = now
    }

    /** When hands-free Done last logged or started something, so a second press within 600 ms is dropped. */
    private var lastDoneAt: Long? = null

    override fun done() {
        val now = d.clock()
        val last = lastDoneAt
        if (last != null && now - last in 0 until Player.LOG_DEBOUNCE_MS) return
        val before = _state.value ?: return
        update { Player.done(it, now) }
        if (_state.value != before) lastDoneAt = now
    }

    override fun toggleGuide() = act { Player.togglePause(it, d.clock()) }
    override fun holdGuide() = act { Player.hold(it) }
    override fun resumeGuide() = act { Player.resumeGuide(it, d.clock()) }

    /** The player went to the background: nothing starts by itself until the user is back and resumes (R1). */
    fun background() = act { Player.hold(it) }

    /** "Try hands-free?": Full guide and Auto from now on, starting with this move (owner decision D1). */
    fun tryHandsFree() {
        act { Player.resumeGuide(Player.withAdvance(it, app.klabs.kinetry.core.log.SetAdvance.AUTO), d.clock()) }
        viewModelScope.launch {
            runCatching {
                d.updateSettings {
                    it.copy(
                        setAdvance = app.klabs.kinetry.core.log.SetAdvance.AUTO,
                        voiceDetail = app.klabs.kinetry.core.cue.VoiceDetail.GUIDED, voiceDetailPicked = true, guideChipSeen = true,
                    )
                }
            }
        }
    }

    fun dismissGuideChip() {
        viewModelScope.launch { runCatching { d.updateSettings { it.copy(guideChipSeen = true) } } }
    }

    /** Logs the current move's set from the camera coach (its result comes back when the coach closes). */
    fun logCameraSet(set: CameraSet) = act { Player.logCameraSet(it, d.clock(), set) }

    override fun startTimer() = act { Player.startTimer(it, d.clock()) }
    override fun pauseTimer() = act { Player.pauseTimer(it, d.clock()) }
    override fun adjustRest(deltaSec: Int) = act { Player.adjustRest(it, deltaSec, d.clock()) }
    override fun skipRest() = act { Player.skipRest(it, d.clock()) }
    override fun pauseRest() = act { Player.pauseRest(it, d.clock()) }
    override fun resumeRest() = act { Player.resumeRest(it, d.clock()) }
    override fun extendTimer(deltaSec: Int) = act { Player.extendTimer(it, deltaSec, d.clock()) }
    override fun skipExercise() = act { Player.skipExercise(it, d.clock()) }
    override fun jumpTo(index: Int) = act { Player.jumpTo(it, index) }
    override fun move(from: Int, to: Int) = act { Player.move(it, from, to) }
    override fun addSet() = act { Player.addSet(it) }
    override fun editSet(id: Long, weightKg: Double?, reps: Int?, holdSec: Int?, durationSec: Int?) =
        act { Player.editSet(it, id, weightKg, reps, holdSec, durationSec) }

    override fun deleteSet(id: Long): DraftSet? {
        val set = _state.value?.sets?.firstOrNull { it.id == id } ?: return null
        act { Player.deleteSet(it, id) }
        return set
    }

    override fun restoreSet(set: DraftSet) = act { Player.restoreSet(it, set) }
    override fun finish() = act { Player.finish(it, d.clock()) }
    override fun resume() = act { Player.resume(it) }

    /** The previous session's sets of [exerciseId], for the PREV column (worked out once per move). */
    fun previous(exerciseId: String): List<LogSet> = previousCache.getOrPut(exerciseId) { ProgressModel.lastSets(history, exerciseId) }

    /** The finish summary now (on the calling thread); the screen reads [summaryState]. */
    fun summary(): SessionSummary? {
        val s = _state.value ?: return null
        return Summaries.of(Player.toSession(s, "draft", now = d.clock()), history, d.zone)
    }

    /**
     * Saves the session (nothing is saved without a set) and closes the player. Returns the new id.
     * Safe to call twice: a second call while one runs, or after it, saves nothing more (the session's
     * uid is fixed on the first try, and the log refuses a uid it has). A failure never throws: the
     * workout stays, [saveFailed] turns true and Save can be tried again.
     */
    suspend fun save(feel: Int?): Long? = saveLock.withLock {
        if (closing || _closed.value) return@withLock savedId
        val s0 = _state.value ?: return@withLock null
        val s = if (s0.uid.isEmpty()) s0.copy(uid = UUID.randomUUID().toString()).also { _state.value = it; persist(it) } else s0
        _saving.value = true
        _saveFailed.value = false
        try {
            val session = Player.toSession(s, s.uid, feel, d.clock())
            val id = if (session.sets.isNotEmpty()) d.training.save(session, Player.cameraResults(s, s.uid)) else null
            // Whether this workout took the "my next workout" moves is kept in its state, so a workout
            // resumed after the app closed (or the one taken up instead) clears the list too (N5).
            if (s.source.includesNext && id != null) runCatching { d.updateSettings { it.copy(nextSession = emptyList()) } }
            savedId = id
            close()
            if (id != null) (d.saveScope ?: viewModelScope).launch { runCatching { d.onSaved(session) } }
            id
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _saveFailed.value = true
            null
        } finally {
            _saving.value = false
        }
    }

    /** [save] in the app's scope (on the main thread), so leaving the screen can't cancel it half-way (N2). */
    fun requestSave(feel: Int?) {
        if (_saving.value || closing) return
        val scope = d.saveScope
        if (scope != null) scope.launch(Dispatchers.Main.immediate) { save(feel) } else viewModelScope.launch { save(feel) }
    }

    /** The user has seen the save error. */
    fun clearSaveFailed() {
        _saveFailed.value = false
    }

    suspend fun discard() = saveLock.withLock { if (!closing) close() }

    fun requestDiscard() {
        viewModelScope.launch { discard() }
    }

    private suspend fun close() {
        closing = true
        // The draft on disk is cleared only when it is this workout's: Leave or Discard while another
        // workout waits to be resumed must not delete that one (N1).
        if (ownsDraft && _unfinished.value == null) {
            val done = CompletableDeferred<Unit>()
            writes.send(Write.Clear(done))
            done.await()
        }
        handle.remove<String>(KEY)
        d.alerts.restEnded()
        d.alerts.timerHidden()
        _closed.value = true
    }

    override fun onCleared() {
        d.alerts.restEnded()
        d.alerts.timerHidden()
        // Lets the last write finish, then the writer stops.
        writes.close()
    }

    companion object {
        const val KEY = "player_state"
        const val TICK_MS = 250L
    }
}
