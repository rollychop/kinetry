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
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntries
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.ProgressModel
import app.klabs.kinetry.core.log.SessionSummary
import app.klabs.kinetry.core.log.Summaries
import app.klabs.kinetry.core.training.SetResult
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.RestAlerts
import app.klabs.kinetry.data.RestInfo
import app.klabs.kinetry.data.TrainingRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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

/** Everything the player's ViewModel reads or writes outside itself, so tests can pass fakes. */
class PlayerDeps(
    val content: ContentRepository,
    val training: TrainingRepository,
    val settings: suspend () -> AppSettings,
    val updateSettings: suspend ((AppSettings) -> AppSettings) -> Unit,
    val alerts: RestAlerts = RestAlerts.None,
    val clock: () -> Long = System::currentTimeMillis,
    val zone: ZoneId = ZoneId.systemDefault(),
    /** Moves time forward four times a second; tests turn it off and call [PlayerViewModel.tick]. */
    val autoTick: Boolean = true,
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
 * it is written to the SavedStateHandle (process death) and to the draft table (the app was closed),
 * so a session is never lost before Save.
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

    /** Saved sessions before this one (for PREV, progression and PRs). */
    var history: List<LogSession> = emptyList()
        private set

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

    /** True when this session took the "my next workout" moves, so Save empties that list. */
    private var includedNext = false

    init {
        if (autoLoad) viewModelScope.launch { load() }
        if (d.autoTick) {
            viewModelScope.launch {
                while (isActive) {
                    delay(TICK_MS)
                    val p = _state.value?.phase
                    if (p is Phase.Resting || (p is Phase.Timing && p.startedAt != null)) tick()
                }
            }
        }
    }

    /** Restores the session in progress, or builds a new one from [launch]. */
    suspend fun load() {
        history = d.training.historyNow()
        val saved = handle.get<String>(KEY)?.let(Player::fromJson)
        val draft = if (saved == null && launch == PlayerLaunch.Resume) d.training.draftNow()?.let(Player::fromJson) else null
        val s = saved ?: draft ?: build()
        _state.value = s
        persist(s)
        if (s.phase is Phase.Resting) alertRest(s)
    }

    private suspend fun build(): PlayerState {
        val settings = d.settings()
        val now = d.clock()
        val content = d.content
        val items: List<Pair<ProgramItem, app.klabs.kinetry.core.content.Exercise>>
        val source: PlayerSource
        when (val l = launch) {
            is PlayerLaunch.PlanDay -> {
                val program = program(l.programId)
                val day = program?.days?.getOrNull(l.day)
                val planned = day?.items.orEmpty().mapNotNull { i -> content.exercise(i.exerciseId)?.let { i to it } }
                // Moves added to "my next workout" run after the plan's own (shown in the session overview).
                val added = settings.nextSession.filter { id -> planned.none { it.second.id == id } }.mapNotNull(content::exercise)
                includedNext = settings.nextSession.isNotEmpty()
                items = planned + added.map { PlayerEntries.defaultItem(it, settings.defaultRestSec) to it }
                source = PlayerSource(listOfNotNull(program?.name, day?.name).joinToString(" · "), program?.id, l.day)
            }
            PlayerLaunch.Next, PlayerLaunch.Resume -> {
                val list = settings.nextSession.mapNotNull(content::exercise)
                items = list.map { PlayerEntries.defaultItem(it, settings.defaultRestSec) to it }
                source = PlayerSource(titleOf(list.map { it.name }))
            }
            is PlayerLaunch.Single -> {
                val e = content.exercise(l.exerciseId)
                items = listOfNotNull(e?.let { PlayerEntries.defaultItem(it, settings.defaultRestSec) to it })
                source = PlayerSource(e?.name.orEmpty())
            }
        }
        val entries = PlayerEntries.build(
            items,
            { id -> ProgressModel.lastSets(history, id).map { SetResult(it.weightKg, it.reps, it.holdSec) } },
            settings.unit,
            settings.plateIncrement,
        )
        return Player.start(source, entries, now)
    }

    private suspend fun program(id: String): Program? {
        d.content.program(id)?.let { return it }
        val customId = CustomPlans.idOf(id) ?: return null
        return d.training.customPlans.first().firstOrNull { it.id == customId }?.toProgram { d.content.exercise(it)?.discipline }
    }

    private fun titleOf(names: List<String>): String = when (names.size) {
        0 -> ""
        1, 2 -> names.joinToString(" · ")
        else -> names.take(2).joinToString(" · ") + " +" + (names.size - 2)
    }

    // ---- state changes ----

    private inline fun update(change: (PlayerState) -> PlayerState) {
        val old = _state.value ?: return
        val new = change(old)
        if (new == old) return
        _state.value = new
        persist(new)
        val was = old.phase as? Phase.Resting
        val now = new.phase as? Phase.Resting
        val counting = now != null && now.pausedLeftMs == null
        val wasCounting = was != null && was.pausedLeftMs == null
        when {
            counting && !now!!.switchSide && (!wasCounting || was!!.endsAt != now.endsAt) -> alertRest(new)
            wasCounting && !counting -> d.alerts.restEnded()
        }
    }

    private fun alertRest(s: PlayerState) {
        val rest = s.phase as? Phase.Resting ?: return
        if (rest.switchSide || rest.pausedLeftMs != null) return
        val e = s.current ?: return
        d.alerts.restStarted(RestInfo(rest.endsAt, d.content.exercise(e.exerciseId)?.name.orEmpty(), s.setIndex + 1, maxOf(e.sets, s.setIndex + 1)))
    }

    private fun persist(s: PlayerState) {
        if (closing) return
        val json = s.toJson()
        handle[KEY] = json
        writes.trySend(Write.Save(json))
    }

    fun tick() = update { Player.tick(it, d.clock()) }

    /** Shows the rest notification again (after the permission was just granted). */
    fun refreshRestAlert() {
        _state.value?.let(::alertRest)
    }

    override fun setWeight(kg: Double?) = update { Player.setWeight(it, kg) }
    override fun setReps(reps: Int) = update { Player.setReps(it, reps) }
    override fun logSet() = update { Player.logSet(it, d.clock()) }
    override fun startTimer() = update { Player.startTimer(it, d.clock()) }
    override fun pauseTimer() = update { Player.pauseTimer(it, d.clock()) }
    override fun adjustRest(deltaSec: Int) = update { Player.adjustRest(it, deltaSec, d.clock()) }
    override fun skipRest() = update { Player.skipRest(it, d.clock()) }
    override fun pauseRest() = update { Player.pauseRest(it, d.clock()) }
    override fun resumeRest() = update { Player.resumeRest(it, d.clock()) }
    override fun extendTimer(deltaSec: Int) = update { Player.extendTimer(it, deltaSec, d.clock()) }
    override fun skipExercise() = update { Player.skipExercise(it, d.clock()) }
    override fun jumpTo(index: Int) = update { Player.jumpTo(it, index) }
    override fun move(from: Int, to: Int) = update { Player.move(it, from, to) }
    override fun addSet() = update { Player.addSet(it) }
    override fun editSet(id: Long, weightKg: Double?, reps: Int?, holdSec: Int?, durationSec: Int?) =
        update { Player.editSet(it, id, weightKg, reps, holdSec, durationSec) }

    override fun deleteSet(id: Long): DraftSet? {
        val set = _state.value?.sets?.firstOrNull { it.id == id } ?: return null
        update { Player.deleteSet(it, id) }
        return set
    }

    override fun restoreSet(set: DraftSet) = update { Player.restoreSet(it, set) }
    override fun finish() = update { Player.finish(it, d.clock()) }
    override fun resume() = update { Player.resume(it) }

    /** The previous session's sets of [exerciseId], for the PREV column. */
    fun previous(exerciseId: String): List<LogSet> = ProgressModel.lastSets(history, exerciseId)

    fun summary(): SessionSummary? {
        val s = _state.value ?: return null
        return Summaries.of(Player.toSession(s, "draft", now = d.clock()), history, d.zone)
    }

    /** Saves the session (nothing is saved without a set) and closes the player. Returns the new id. */
    suspend fun save(feel: Int?): Long? {
        val s = _state.value ?: return null
        val session = Player.toSession(s, UUID.randomUUID().toString(), feel, d.clock())
        val id = if (session.sets.isNotEmpty()) d.training.save(session) else null
        if ((launch == PlayerLaunch.Next || includedNext) && id != null) d.updateSettings { it.copy(nextSession = emptyList()) }
        close()
        return id
    }

    suspend fun discard() = close()

    private suspend fun close() {
        closing = true
        val done = CompletableDeferred<Unit>()
        writes.send(Write.Clear(done))
        done.await()
        handle.remove<String>(KEY)
        d.alerts.restEnded()
        _closed.value = true
    }

    override fun onCleared() {
        d.alerts.restEnded()
        // Lets the last write finish, then the writer stops.
        writes.close()
    }

    companion object {
        const val KEY = "player_state"
        const val TICK_MS = 250L
    }
}
