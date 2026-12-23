package app.klabs.kinetry.update

import android.app.Activity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import app.klabs.kinetry.core.update.Availability
import app.klabs.kinetry.core.update.Blocker
import app.klabs.kinetry.core.update.InstallState
import app.klabs.kinetry.core.update.UpdateDecision
import app.klabs.kinetry.core.update.UpdateInput
import app.klabs.kinetry.core.update.UpdatePolicy
import com.google.android.play.core.install.model.ActivityResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Why a check runs. */
enum class CheckReason {
    /** The app process started. Always checks. */
    COLD_START,

    /** The user is back on Home with nothing in progress. At most every [UpdateController.THROTTLE_MS]. */
    HOME,

    /** Any resume: only when a download, a restart or an immediate flow is under way (Play's resume rules). */
    RESUME,

    /** Settings → About → Check now, or the forced screen's Try again. */
    MANUAL,
}

/** The Settings → About row. */
enum class SettingsRow { NONE, AVAILABLE, DOWNLOADING, RESTART, UP_TO_DATE, COULD_NOT_CHECK }

/** What the update UI renders. */
data class UpdateUi(
    val decision: UpdateDecision = UpdateDecision.None,
    val distribution: Distribution = Distribution.DEBUG,
    /** The download's progress, 0..1, when Play knows the size. */
    val progress: Float? = null,
    val totalBytes: Long = 0,
    val availableVersionCode: Long? = null,
    val settingsRow: SettingsRow = SettingsRow.NONE,
    /** Why the last download or check didn't work, when known (the failed card's second line). */
    val hint: Blocker? = null,
    /** The forced screen's Update now opened no Play screen (and Play gave no reason): the screen says so. */
    val playNotOpened: Boolean = false,
) {
    /** The dot on Settings: any update this install hasn't got yet. */
    val dot: Boolean get() = decision != UpdateDecision.None
}

/**
 * Turns Play's answers, the stored days and the live session guard into one [UpdateUi] through :core's
 * [UpdatePolicy]. Checks at cold start and on Home (throttled to [THROTTLE_MS]), and on any resume while a
 * download, a restart or an immediate flow is under way. Never restarts the app while [sessionActive] is true or
 * [restBusy] says a rest timer is up.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UpdateController(
    private val scope: CoroutineScope,
    updater: AppUpdater,
    private val store: UpdateStore,
    distribution: Distribution,
    private val installedVersionCode: Long,
    private val defaultForceAfterDays: Int = UpdatePolicy.DEFAULT_FORCE_AFTER_DAYS,
    /** True while a workout, camera coach, diet edit, import/export or Health Connect flow is on (live state). */
    private val sessionActive: Flow<Boolean>,
    /** Read when about to restart: a rest or timer notification is up. */
    private val restBusy: () -> Boolean = { false },
    /**
     * True while Kinetry has opened another app's screen for the user (a file picker, a share sheet, the Chrome
     * sheet, Play's own screen) and the user hasn't come back yet: no silent install then, even though the app is
     * in the background.
     */
    private val awayInAnotherApp: () -> Boolean = { false },
    private val today: () -> Long,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private data class Local(
        val overlay: Boolean = false,
        val continued: Boolean = false,
        val firstLaunchAfterOnboarding: Boolean = false,
        val session: Boolean = false,
        /** Play's update screen for the forced update was closed or failed this many times in this run. */
        val failedAttempts: Int = 0,
        /** The last forced Update now opened no Play screen, with no reason from Play (cleared by the next check). */
        val playNotOpened: Boolean = false,
        /** An immediate flow left open was resumed by itself once in this run (never again: no loop). */
        val autoResumed: Boolean = false,
        /** Bumped by every check, so the decision is worked out again with today's date (the day may have turned). */
        val checks: Int = 0,
    )

    private val updaterFlow = MutableStateFlow(updater)
    private val distributionFlow = MutableStateFlow(distribution)
    private val local = MutableStateFlow(Local())
    private val checking = Mutex()

    val updater: AppUpdater get() = updaterFlow.value
    val distribution: Distribution get() = distributionFlow.value

    private val inputs = combine(
        updaterFlow.flatMapLatest { it.state },
        store.saved,
        sessionActive,
        local,
        distributionFlow,
    ) { snap, saved, session, l, dist -> Inputs(snap, saved, session || l.session, l, dist) }

    private data class Inputs(val snap: UpdateSnapshot, val saved: UpdateStore.Saved, val session: Boolean, val local: Local, val dist: Distribution)

    val ui: StateFlow<UpdateUi> = inputs.map { uiOf(it) }
        .stateIn(scope, SharingStarted.Eagerly, UpdateUi(distribution = distribution))

    /**
     * Play answers DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS for a flexible download too (seen with
     * FakeAppUpdateManager): only an immediate flow this app started (remembered in the store) counts as one.
     */
    private fun availabilityOf(snap: UpdateSnapshot, saved: UpdateStore.Saved): Availability =
        if (snap.availability == Availability.IMMEDIATE_IN_PROGRESS && saved.immediateFor == null) Availability.AVAILABLE else snap.availability

    private fun inputOf(i: Inputs) = UpdateInput(
        today = today(),
        availability = availabilityOf(i.snap, i.saved),
        install = i.snap.install,
        priority = i.snap.priority,
        stalenessDays = i.snap.stalenessDays,
        firstSeenEpochDay = i.saved.firstSeen.epochDay,
        defaultForceAfterDays = defaultForceAfterDays,
        sessionActive = i.session,
        otherOverlay = i.local.overlay,
        blockers = i.snap.blockers,
        checkFailed = i.snap.checkFailed,
        snoozedUntil = i.saved.snoozedUntil,
        dismissedOn = i.saved.dismissedOn,
        continuedForNow = i.local.continued,
        failedAttempts = i.local.failedAttempts,
        firstLaunchAfterOnboarding = i.local.firstLaunchAfterOnboarding,
    )

    private fun uiOf(i: Inputs): UpdateUi {
        val s = i.snap
        if (s.notOwned || i.dist == Distribution.GITHUB && updater === NoOpAppUpdater) {
            return UpdateUi(distribution = i.dist)
        }
        val decision = UpdatePolicy.decide(inputOf(i))
        val row = when {
            s.install == InstallState.DOWNLOADED -> SettingsRow.RESTART
            s.install == InstallState.DOWNLOADING || s.install == InstallState.PENDING -> SettingsRow.DOWNLOADING
            s.availability == Availability.AVAILABLE || s.availability == Availability.IMMEDIATE_IN_PROGRESS -> SettingsRow.AVAILABLE
            s.checkFailed && s.availability == Availability.UNKNOWN -> SettingsRow.COULD_NOT_CHECK
            s.availability == Availability.NOT_AVAILABLE -> SettingsRow.UP_TO_DATE
            else -> SettingsRow.NONE
        }
        val progress = if (s.totalBytes > 0) (s.bytesDownloaded.toFloat() / s.totalBytes).coerceIn(0f, 1f) else null
        val hint = when {
            s.checkFailed -> if (Blocker.PLAY_UNREACHABLE in s.blockers) Blocker.PLAY_UNREACHABLE else Blocker.OFFLINE
            else -> listOf(Blocker.LOW_STORAGE, Blocker.LOW_BATTERY).firstOrNull { it in s.blockers }
        }
        return UpdateUi(decision, i.dist, progress, s.totalBytes, s.availableVersionCode, row, hint, i.local.playNotOpened)
    }

    private val resume = MutableStateFlow(false)

    /**
     * True once when a check finds an immediate flow this app started still open in Play (the user left Play's
     * screen, or the process died): the app opens Play's screen again by itself, once per run (Play's guide).
     * The host calls [update] with forced = true and then [resumeTaken].
     */
    val resumeImmediate: StateFlow<Boolean> = resume

    fun resumeTaken() {
        resume.value = false
    }

    init {
        // Play says the finished download is gone (-7): ask again for fresh information.
        scope.launch {
            updaterFlow.flatMapLatest { it.state }.map { it.installError }.distinctUntilChanged().collect { code ->
                if (code == ERROR_DOWNLOAD_NOT_PRESENT) check(CheckReason.MANUAL)
            }
        }
    }

    /** Swaps the updater (the debug simulator); [distribution] goes with it. */
    fun useUpdater(next: AppUpdater, distribution: Distribution) {
        updaterFlow.value.unregister()
        updaterFlow.value = next
        distributionFlow.value = distribution
        next.register()
    }

    /** True while onboarding, the What's-new sheet or another dialog is showing: no update surface on top. */
    fun setOverlay(on: Boolean) = local.update { it.copy(overlay = on) }

    /** This process started with onboarding: nothing but the dot until the next launch. */
    fun markFirstLaunchAfterOnboarding() = local.update { it.copy(firstLaunchAfterOnboarding = true) }

    /** The app itself is busy (tests; the app passes the live guard as [sessionActive]). */
    fun setSessionForTest(on: Boolean) = local.update { it.copy(session = on) }

    fun requestCheck(reason: CheckReason) {
        scope.launch { check(reason) }
    }

    /** Checks with Play when [reason] calls for it; returns true when it asked. */
    suspend fun check(reason: CheckReason): Boolean = checking.withLock {
        val u = updater
        if (u === NoOpAppUpdater) return false
        val snap = u.state.value
        val underWay = snap.install in UNDER_WAY || snap.availability == Availability.IMMEDIATE_IN_PROGRESS ||
            ui.value.decision is UpdateDecision.Forced || ui.value.decision is UpdateDecision.ForcedUnavailable
        val saved = store.now()
        val due = when (reason) {
            CheckReason.COLD_START, CheckReason.MANUAL -> true
            CheckReason.HOME -> underWay || nowMs() - saved.lastCheckMs >= THROTTLE_MS || nowMs() < saved.lastCheckMs
            CheckReason.RESUME -> underWay
        }
        if (!due) return false
        val s = u.check()
        val day = today()
        var after: UpdateStore.Saved? = null
        store.edit { old ->
            var fs = old.firstSeen.onInstalled(installedVersionCode)
            var immediateFor = old.immediateFor
            if (!s.checkFailed && !s.notOwned) {
                fs = when (s.availability) {
                    Availability.AVAILABLE, Availability.IMMEDIATE_IN_PROGRESS -> fs.onAvailable(s.availableVersionCode ?: (installedVersionCode + 1), day)
                    Availability.NOT_AVAILABLE -> fs.onNotAvailable(day)
                    Availability.UNKNOWN -> fs
                }
                // No flow can be open any more once Play has nothing in progress.
                if (s.availability != Availability.IMMEDIATE_IN_PROGRESS) immediateFor = null
            }
            old.copy(firstSeen = fs, lastCheckMs = nowMs(), immediateFor = immediateFor).also { after = it }
        }
        // A new check brings the forced screen back after "Continue for now" (not a resume check, which only
        // follows a download or a flow under way), and re-reads today's date.
        local.update { it.copy(continued = it.continued && reason == CheckReason.RESUME, checks = it.checks + 1, playNotOpened = false) }
        val l = local.value
        after?.let { sv ->
            val open = !s.checkFailed && availabilityOf(s, sv) == Availability.IMMEDIATE_IN_PROGRESS
            if (open && !l.autoResumed && l.failedAttempts == 0 && (reason == CheckReason.RESUME || reason == CheckReason.COLD_START) &&
                !sessionActiveNow() && s.install != InstallState.DOWNLOADED
            ) {
                local.update { it.copy(autoResumed = true) }
                resume.value = true
            }
        }
        return true
    }

    /** The type of the flow [update] last opened, for [onFlowResult]. */
    @Volatile private var lastFlow: FlowType? = null

    /**
     * Update (the card's button or the forced screen's); false when no Play screen opened. On the forced screen a
     * Play screen that didn't open counts as a failed attempt, like a closed one, when Play gave no reason for it
     * (a failed check or a precondition already turns the screen into its own "can't happen now" mode); the
     * screen then says so ([UpdateUi.playNotOpened]).
     */
    suspend fun update(launcher: ActivityResultLauncher<IntentSenderRequest>, forced: Boolean): Boolean {
        if (ui.value.decision == UpdateDecision.None || sessionActiveNow()) return false
        val snap = updater.state.value
        val t = updater.start(if (forced) FlowType.IMMEDIATE else FlowType.FLEXIBLE, launcher)
        if (t == null) {
            val after = updater.state.value
            if (forced && !after.checkFailed && after.blockers.isEmpty()) {
                local.update { it.copy(failedAttempts = it.failedAttempts + 1, playNotOpened = true) }
            }
            return false
        }
        local.update { it.copy(playNotOpened = false) }
        lastFlow = t
        store.edit { it.copy(immediateFor = if (t == FlowType.IMMEDIATE) (snap.availableVersionCode ?: (installedVersionCode + 1)) else null) }
        return true
    }

    /** "Later" on the soft card: hidden for a few days, never past the countdown start. */
    fun later() = scope.launch {
        val snap = updater.state.value
        val day = today()
        store.edit { old ->
            val n = UpdatePolicy.forceAfterDays(snap.priority, defaultForceAfterDays)
            val days = UpdatePolicy.effectiveDays(snap.stalenessDays, old.firstSeen.epochDay, day)
            old.copy(snoozedUntil = UpdatePolicy.snoozeUntil(day, days, n), dismissedOn = day)
        }
    }

    /** The countdown, the failed card: put away for today only. */
    fun dismissForToday() = scope.launch {
        val day = today()
        store.edit { it.copy(dismissedOn = day) }
    }

    /**
     * "Open Play Store" on the forced screen (Play needs its store app, or Play couldn't be reached): each visit
     * counts as a failed attempt. A visit that updated the app ends this process, so the count only ever sees
     * visits that came back without the update; after [UpdatePolicy.MAX_FAILED_ATTEMPTS] the screen offers
     * "Continue for now" (Play may answer from its cache while the phone is offline).
     */
    fun onOpenedPlayFromForced() = local.update { it.copy(failedAttempts = it.failedAttempts + 1) }

    /** "Continue for now" on the forced screen when the update truly can't happen: back at the next check. */
    fun continueForNow() = local.update { it.copy(continued = true) }

    /**
     * Play's result for a flow started by [update]. A declined flexible flow puts the card away for today. On the
     * forced screen, each closed or failed Play screen counts: after [UpdatePolicy.MAX_FAILED_ATTEMPTS] the screen
     * says the update can't happen now and offers "Continue for now" (Play may answer from its cache while
     * offline, so its screen can't download).
     */
    fun onFlowResult(resultCode: Int, forced: Boolean) {
        val immediate = lastFlow == FlowType.IMMEDIATE
        when (resultCode) {
            Activity.RESULT_OK -> Unit
            Activity.RESULT_CANCELED -> {
                if (immediate) scope.launch { store.edit { it.copy(immediateFor = null) } }
                if (forced) local.update { it.copy(failedAttempts = it.failedAttempts + 1) } else dismissForToday()
            }
            ActivityResult.RESULT_IN_APP_UPDATE_FAILED -> {
                if (forced) local.update { it.copy(failedAttempts = it.failedAttempts + 1) }
                requestCheck(CheckReason.MANUAL)
            }
        }
    }

    /** True when "Restart" can't run because a rest or timer notification is up (the UI says so). */
    fun restBlocked(): Boolean = restBusy()

    /** True when installing now can't interrupt anything. */
    suspend fun safeToRestart(): Boolean = !sessionActiveNow() && !restBusy()

    private suspend fun sessionActiveNow(): Boolean = inputs.first().session

    /** "Restart to finish": installs the downloaded update (Play restarts the app). Refused mid-session. */
    suspend fun restart(): Boolean {
        if (updater.state.value.install != InstallState.DOWNLOADED || !safeToRestart()) return false
        return updater.completeUpdate()
    }

    /**
     * The whole app went to the background (ProcessLifecycleOwner's ON_STOP, not an activity's: a rotation, a file
     * picker or the Chrome sheet is not the background): a finished download installs silently, when nothing would
     * be interrupted.
     */
    fun onBackground() = scope.launch {
        if (updater.state.value.install == InstallState.DOWNLOADED && !awayInAnotherApp() && safeToRestart()) updater.completeUpdate()
    }

    /** The What's-new sheet: true once after the app was updated (not on a fresh install). */
    suspend fun takeWhatsNew(): Boolean {
        var show = false
        store.edit { old ->
            show = old.lastRunVersionCode != null && old.lastRunVersionCode < installedVersionCode
            old.copy(lastRunVersionCode = installedVersionCode, firstSeen = old.firstSeen.onInstalled(installedVersionCode))
        }
        return show
    }

    companion object {
        const val THROTTLE_MS = 6 * 60 * 60 * 1000L

        /** Play's InstallErrorCode.ERROR_DOWNLOAD_NOT_PRESENT. */
        private const val ERROR_DOWNLOAD_NOT_PRESENT = -7
        private val UNDER_WAY = setOf(InstallState.PENDING, InstallState.DOWNLOADING, InstallState.DOWNLOADED, InstallState.INSTALLING)
    }
}
