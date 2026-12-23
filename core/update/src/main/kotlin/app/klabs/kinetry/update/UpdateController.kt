package app.klabs.kinetry.update

import android.app.Activity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import app.klabs.kinetry.core.update.Availability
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
    private val today: () -> Long,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private data class Local(
        val overlay: Boolean = false,
        val continued: Boolean = false,
        val firstLaunchAfterOnboarding: Boolean = false,
        val session: Boolean = false,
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

    private fun inputOf(i: Inputs) = UpdateInput(
        today = today(),
        availability = i.snap.availability,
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
        return UpdateUi(decision, i.dist, progress, s.totalBytes, s.availableVersionCode, row)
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
        store.edit { old ->
            var fs = old.firstSeen.onInstalled(installedVersionCode)
            if (!s.checkFailed && !s.notOwned) {
                fs = when (s.availability) {
                    Availability.AVAILABLE, Availability.IMMEDIATE_IN_PROGRESS -> fs.onAvailable(s.availableVersionCode ?: (installedVersionCode + 1), day)
                    Availability.NOT_AVAILABLE -> fs.onNotAvailable()
                    Availability.UNKNOWN -> fs
                }
            }
            old.copy(firstSeen = fs, lastCheckMs = nowMs())
        }
        // A new check brings the forced screen back after "Continue for now", and re-reads today's date.
        local.update { it.copy(continued = false, checks = it.checks + 1) }
        return true
    }

    /** Update (the card's button or the forced screen's). */
    suspend fun update(launcher: ActivityResultLauncher<IntentSenderRequest>, forced: Boolean): Boolean {
        if (ui.value.decision == UpdateDecision.None) return false
        return updater.start(if (forced) FlowType.IMMEDIATE else FlowType.FLEXIBLE, launcher)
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

    /** "Continue for now" on the forced screen when the update truly can't happen: back at the next check. */
    fun continueForNow() = local.update { it.copy(continued = true) }

    /** Play's result for a flow started by [update]. */
    fun onFlowResult(resultCode: Int, forced: Boolean) {
        when (resultCode) {
            Activity.RESULT_OK -> Unit
            // A declined flexible flow puts the card away for today; the forced screen stays (it can't be skipped).
            Activity.RESULT_CANCELED -> if (!forced) dismissForToday()
            ActivityResult.RESULT_IN_APP_UPDATE_FAILED -> requestCheck(CheckReason.MANUAL)
        }
    }

    /** True when installing now can't interrupt anything. */
    suspend fun safeToRestart(): Boolean = !sessionActiveNow() && !restBusy()

    private suspend fun sessionActiveNow(): Boolean = inputs.first().session

    /** "Restart to finish": installs the downloaded update (Play restarts the app). Refused mid-session. */
    suspend fun restart(): Boolean {
        if (updater.state.value.install != InstallState.DOWNLOADED || !safeToRestart()) return false
        return updater.completeUpdate()
    }

    /** The app went to the background: a finished download installs silently, when nothing would be interrupted. */
    fun onBackground() = scope.launch {
        if (updater.state.value.install == InstallState.DOWNLOADED && safeToRestart()) updater.completeUpdate()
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
        private val UNDER_WAY = setOf(InstallState.PENDING, InstallState.DOWNLOADING, InstallState.DOWNLOADED, InstallState.INSTALLING)
    }
}
