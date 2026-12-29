package app.klabs.kinetry.update

import android.os.Looper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import app.klabs.kinetry.core.update.Availability
import app.klabs.kinetry.core.update.InstallState
import app.klabs.kinetry.core.update.UpdateDecision
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import com.google.android.play.core.install.model.ActivityResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester pass on the Play flows over FakeAppUpdateManager: process death mid-update, resume rules, cancel and fail
 * in each phase, the guard at each step, first-seen through failed checks, and the throttle with a moved clock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayAppUpdaterBreakTest {
    @get:Rule val tmp = TemporaryFolder()

    /**
     * Virtual time (M2 review S12): the controller, its store and the updater's timeouts run on a test dispatcher
     * that only this thread advances, so nothing races the wall clock under CI load.
     */
    private val scheduler = TestCoroutineScheduler()
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
    private val fake = FakeAppUpdateManager(RuntimeEnvironment.getApplication())
    private val session = MutableStateFlow(false)
    private var day = 20_000L
    private var now = 1_000_000_000L
    private val installed = 1010L
    private var hang = false

    /**
     * Real Play reopens an immediate update left in progress when the IMMEDIATE flow is started again (Play's guide);
     * FakeAppUpdateManager refuses that. With this on, the proxy answers as Play does and records the type.
     */
    private var playResumesImmediate = false
    private val resumedTypes = mutableListOf<Int>()

    private val manager = Proxy.newProxyInstance(AppUpdateManager::class.java.classLoader, arrayOf(AppUpdateManager::class.java)) { _, m, args ->
        val info = args?.firstOrNull() as? AppUpdateInfo
        when {
            hang && m.name == "getAppUpdateInfo" -> TaskCompletionSource<AppUpdateInfo>().task
            playResumesImmediate && m.name == "startUpdateFlowForResult" && args?.size == 3 && info != null &&
                info.updateAvailability() == com.google.android.play.core.install.model.UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS -> {
                resumedTypes += (args[2] as com.google.android.play.core.appupdate.AppUpdateOptions).appUpdateType()
                true
            }
            else -> m.invoke(fake, *(args ?: emptyArray()))
        }
    } as AppUpdateManager

    private var updater = PlayAppUpdater(manager, timeoutMs = 300)
    private lateinit var store: UpdateStore
    private lateinit var c: UpdateController
    private val file by lazy { tmp.newFile("break.preferences_pb").also { it.delete() } }

    /** A controller over the one store file; calling it again is a new process over the same saved state. */
    private fun controller(fresh: Boolean = false): UpdateController {
        if (!::store.isInitialized) store = UpdateStore.forFile(file, scope)
        if (fresh) {
            updater.unregister()
            updater = PlayAppUpdater(manager, timeoutMs = 300)
        }
        updater.register()
        return UpdateController(scope, updater, store, Distribution.PLAY, installed, sessionActive = session, today = { day }, nowMs = { now })
            .also { c = it }
    }

    @After fun tearDown() {
        updater.unregister()
        scope.cancel()
    }

    private val launcher = object : ActivityResultLauncher<IntentSenderRequest>() {
        override fun launch(input: IntentSenderRequest, options: ActivityOptionsCompat?) = Unit
        override fun unregister() = Unit
        override val contract: ActivityResultContract<IntentSenderRequest, *> get() = ActivityResultContracts.StartIntentSenderForResult()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Past 100 rounds, a millisecond of real time a round, in case a library hops to a thread of its own. */
    private fun slack(round: Int) { if (round > 100) Thread.sleep(1) }

    /** Runs what is due: the main looper (Play's fake posts its callbacks there) and the test dispatcher. */
    private fun pump() { repeat(3) { idle(); scheduler.runCurrent() } }

    /**
     * Runs [block] on the test dispatcher to its end: each round runs what is due, then moves virtual time on by
     * [STEP_MS] (a timeout of the updater, a hung Play task). Fails after [MAX_ROUNDS] rounds.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> drive(block: suspend CoroutineScope.() -> T): T {
        val d = scope.async(block = block)
        repeat(MAX_ROUNDS) { i ->
            pump()
            // let the state flows the block fed catch up before the caller reads them
            if (d.isCompleted) { pump(); return d.getCompleted() }
            scheduler.advanceTimeBy(STEP_MS)
            slack(i)
        }
        throw AssertionError("did not finish in ${MAX_ROUNDS * STEP_MS} virtual ms")
    }

    /** Waits (in virtual time) for the UI state to satisfy [ok]. */
    private fun awaitUi(what: String, ok: (UpdateUi) -> Boolean): UpdateUi {
        repeat(MAX_ROUNDS) {
            pump()
            val v = c.ui.value
            if (ok(v)) return v
            scheduler.advanceTimeBy(STEP_MS)
            slack(it)
        }
        throw AssertionError("$what: last ${c.ui.value}")
    }

    private fun available(staleness: Int? = null, priority: Int = 0) {
        fake.setUpdateAvailable(1012)
        fake.setClientVersionStalenessDays(staleness)
        fake.setUpdatePriority(priority)
    }

    private fun check(reason: CheckReason = CheckReason.COLD_START) = drive { c.check(reason) }.also { idle() }

    private fun startFlexibleDownload() {
        // The card's Update button is only there once the UI shows a card.
        awaitUi("a card to tap") { it.decision is UpdateDecision.SoftCard || it.decision is UpdateDecision.Countdown || it.decision == UpdateDecision.Failed }
        assertTrue(drive { c.update(launcher, forced = false) })
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        awaitUi("downloading") { it.decision == UpdateDecision.Downloading }
    }

    // ---- Process death ----------------------------------------------------------------------------------------

    /**
     * Same root as the next test: after process death Play reports the finished flexible download as
     * DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS, so the app shows the forced "Update now" screen (day 4 of 14) instead
     * of the "Restart to finish" row, even though Settings already says Restart.
     */
    @Test fun aFinishedDownloadSurvivesProcessDeathAsTheRestartRow() {
        controller()
        available(staleness = 4)
        check()
        startFlexibleDownload()
        fake.downloadCompletes()
        awaitUi("restart") { it.decision == UpdateDecision.Restart }
        // The process dies; a new one starts over the same store and the same Play state.
        controller(fresh = true)
        check()
        awaitUi("restart again after process death") { it.decision == UpdateDecision.Restart && it.settingsRow == SettingsRow.RESTART }
        assertTrue(drive { c.restart() })
        idle()
        assertTrue(fake.isInstallSplashScreenVisible)
    }

    /**
     * A flexible download the user started from the soft card (day 4 of 14) is still running when the process
     * restarts. Play (FakeAppUpdateManager) then reports DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS, which the policy
     * reads as an immediate flow and answers with the full-screen forced update, 10 days early.
     */
    @Test fun aDownloadUnderWaySurvivesProcessDeath() {
        controller()
        available(staleness = 4)
        check()
        startFlexibleDownload()
        controller(fresh = true)
        check()
        awaitUi("still downloading") { it.decision == UpdateDecision.Downloading }
        // The new process listens again: completion still reaches it.
        fake.downloadCompletes()
        awaitUi("restart") { it.decision == UpdateDecision.Restart }
    }

    /** The same in one process: Home or a resume checks while the background download runs. */
    @Test fun aResumeCheckDuringAFlexibleDownloadKeepsTheCard() {
        controller()
        available(staleness = 4)
        check()
        startFlexibleDownload()
        assertTrue(drive { c.check(CheckReason.RESUME) })
        awaitUi("still the downloading card") { it.decision == UpdateDecision.Downloading }
    }

    @Test fun firstSeenAndSnoozeSurviveProcessDeath() {
        controller()
        available(staleness = 5)
        check()
        awaitUi("soft") { it.decision is UpdateDecision.SoftCard }
        drive { c.later().join() }
        awaitUi("snoozed") { it.decision == UpdateDecision.SettingsDot }
        controller(fresh = true)
        check()
        awaitUi("still snoozed in the new process") { it.decision == UpdateDecision.SettingsDot }
        assertEquals(day, drive { store.now() }.firstSeen.epochDay)
    }

    // ---- Resume rules ------------------------------------------------------------------------------------------

    @Test fun resumeChecksOnlyWhileSomethingIsUnderWay() {
        controller()
        available(staleness = 4)
        check()
        awaitUi("soft") { it.decision is UpdateDecision.SoftCard }
        assertFalse(drive { c.check(CheckReason.RESUME) }, "nothing under way")
        startFlexibleDownload()
        assertTrue(drive { c.check(CheckReason.RESUME) }, "a download is under way")
    }

    @Test fun theForcedScreenBypassesTheHomeThrottle() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision is UpdateDecision.Forced }
        assertTrue(drive { c.check(CheckReason.HOME) })
        assertTrue(drive { c.check(CheckReason.RESUME) })
    }

    @Test fun anImmediateUpdateInProgressComesBackOnResume() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision is UpdateDecision.Forced }
        assertTrue(drive { c.update(launcher, forced = true) })
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        idle()
        // The user leaves Play's screen and comes back: the app must still be held.
        assertTrue(drive { c.check(CheckReason.RESUME) })
        awaitUi("held on resume") { it.decision is UpdateDecision.Forced }
    }

    /**
     * Play's guide: when an immediate update is DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS, start the IMMEDIATE flow
     * again to resume it. Over FakeAppUpdateManager, "Update now" on the forced screen can't (start() is false), so
     * the user sits on the forced screen with a button that does nothing. Needs a real-phone check too.
     */
    @Test fun updateNowResumesAnImmediateUpdateInProgress() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision is UpdateDecision.Forced }
        assertTrue(drive { c.update(launcher, forced = true) })
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        idle()
        check(CheckReason.RESUME)
        awaitUi("held on resume") { it.decision is UpdateDecision.Forced }
        // Over the fake, start the immediate flow again as Play's guide says (the fake itself refuses it).
        playResumesImmediate = true
        assertTrue(drive { c.update(launcher, forced = true) }, "Update now resumes Play's flow")
        assertEquals(listOf(com.google.android.play.core.install.model.AppUpdateType.IMMEDIATE), resumedTypes)
    }

    @Test fun aNewDayIsSeenAtTheNextCheck() {
        controller()
        available(staleness = 5)
        check()
        drive { c.later().join() }
        awaitUi("snoozed") { it.decision == UpdateDecision.SettingsDot }
        day += UpdatePolicyDays.SNOOZE
        now += UpdateController.THROTTLE_MS
        fake.setClientVersionStalenessDays(5 + UpdatePolicyDays.SNOOZE)
        assertTrue(drive { c.check(CheckReason.HOME) })
        awaitUi("back after the snooze") { it.decision is UpdateDecision.SoftCard }
    }

    // ---- Cancelled and failed in each phase ---------------------------------------------------------------------

    @Test fun aCancelledDownloadInTheCountdownGoesBackToTheCountdown() {
        controller()
        available(staleness = 12)
        check()
        awaitUi("countdown") { it.decision is UpdateDecision.Countdown }
        startFlexibleDownload()
        fake.userCancelsDownload()
        awaitUi("countdown again, not hidden") { it.decision is UpdateDecision.Countdown }
    }

    @Test fun aFailedDownloadOnTheForcedDayKeepsTheForcedScreen() {
        controller()
        available(staleness = 13)
        check()
        startFlexibleDownload()
        day += 1
        fake.setClientVersionStalenessDays(14)
        fake.downloadFails()
        check(CheckReason.MANUAL)
        awaitUi("forced, not a dismissible card") { it.decision is UpdateDecision.Forced || it.decision is UpdateDecision.ForcedUnavailable }
    }

    @Test fun aFailedFlowResultTriggersAFreshCheck() {
        controller()
        available(staleness = 4)
        check()
        val before = drive { store.now() }.lastCheckMs
        now += 1_000
        c.onFlowResult(ActivityResult.RESULT_IN_APP_UPDATE_FAILED, forced = false)
        var rounds = 0
        while (drive { store.now() }.lastCheckMs == before && rounds++ < MAX_ROUNDS) { pump(); scheduler.advanceTimeBy(STEP_MS) }
        assertEquals(now, drive { store.now() }.lastCheckMs)
    }

    /**
     * After a failed download at 42%, a retried download reports 0 bytes; the listener drops 0 as "unknown" and
     * keeps the old 420, so the bar starts the retry at 42%.
     */
    @Test fun aRetriedDownloadStartsItsBarAtZero() {
        controller()
        available(staleness = 4)
        check()
        startFlexibleDownload()
        fake.setTotalBytesToDownload(1000)
        fake.setBytesDownloaded(420)
        awaitUi("42%") { it.progress != null && it.progress!! > 0.41f }
        fake.downloadFails()
        awaitUi("failed") { it.decision == UpdateDecision.Failed }
        assertTrue(drive { c.update(launcher, forced = false) })
        fake.userAcceptsUpdate()
        fake.setBytesDownloaded(0)
        fake.downloadStarts()
        val u = awaitUi("retrying") { it.decision == UpdateDecision.Downloading }
        assertTrue(u.progress == null || u.progress!! < 0.01f, "retry starts at ${u.progress}")
    }

    // ---- The guard at each step --------------------------------------------------------------------------------

    @Test fun theGuardHidesEachStepAndNothingIsLostWhenItEnds() {
        controller()
        available(staleness = 20)
        check()
        for (want in listOf<(UpdateDecision) -> Boolean>({ it is UpdateDecision.Forced })) {
            session.value = true
            awaitUi("hidden mid-session") { it.decision == UpdateDecision.None && !it.dot }
            assertFalse(drive { c.update(launcher, forced = true) }, "no flow starts mid-session")
            session.value = false
            awaitUi("back after the session") { want(it.decision) }
        }
        // Countdown, soft, downloading and restart steps.
        available(staleness = 12)
        check(CheckReason.MANUAL)
        awaitUi("countdown") { it.decision is UpdateDecision.Countdown }
        session.value = true
        awaitUi("hidden") { it.decision == UpdateDecision.None }
        session.value = false
        startFlexibleDownload()
        session.value = true
        awaitUi("hidden while downloading") { it.decision == UpdateDecision.None }
        fake.downloadCompletes()
        idle()
        assertFalse(drive { c.restart() }, "no restart mid-session")
        drive { c.onBackground().join() }
        idle()
        assertFalse(fake.isInstallSplashScreenVisible, "no silent install mid-session")
        session.value = false
        awaitUi("restart after the session") { it.decision == UpdateDecision.Restart }
    }

    // ---- First seen through failures -----------------------------------------------------------------------------

    @Test fun aFailedCheckNeitherSetsNorClearsFirstSeen() {
        controller()
        hang = true
        available(staleness = 3)
        check()
        assertNull(drive { store.now() }.firstSeen.epochDay, "an unanswered check sets nothing")
        hang = false
        check(CheckReason.MANUAL)
        assertEquals(day, drive { store.now() }.firstSeen.epochDay)
        fake.setUpdateNotAvailable()
        check(CheckReason.MANUAL)
        hang = true
        check(CheckReason.MANUAL)
        assertEquals(day, drive { store.now() }.firstSeen.epochDay, "a failed check isn't a 'no update'")
        hang = false
        // The streak counts answers on different days, so no-update, failure, no-update the next day clears it.
        check(CheckReason.MANUAL)
        assertEquals(day, drive { store.now() }.firstSeen.epochDay, "two answers the same day count once")
        day += 1
        check(CheckReason.MANUAL)
        assertNull(drive { store.now() }.firstSeen.epochDay)
    }

    @Test fun clockMovedBackAfterFirstSeenDoesNotForce() {
        controller()
        available(staleness = null)
        check()
        assertEquals(day, drive { store.now() }.firstSeen.epochDay)
        day -= 30
        check(CheckReason.MANUAL)
        awaitUi("clock behind first seen: not forced") { it.decision == UpdateDecision.SettingsDot }
        day += 30 + 14
        check(CheckReason.MANUAL)
        awaitUi("14 days on: forced") { it.decision is UpdateDecision.Forced }
    }

    @Test fun clockMovedForwardThenBackStillChecksAtHome() {
        controller()
        available(staleness = 1)
        now += 400L * 24 * 60 * 60 * 1000
        assertTrue(drive { c.check(CheckReason.HOME) })
        now -= 400L * 24 * 60 * 60 * 1000
        assertTrue(drive { c.check(CheckReason.HOME) }, "a check stamped in the future doesn't block checks")
    }

    @Test fun aGitHubOrDebugCopyShowsNothing() {
        store = UpdateStore.forFile(tmp.newFile("g.preferences_pb").also { it.delete() }, scope)
        for (d in listOf(Distribution.GITHUB, Distribution.DEBUG)) {
            c = UpdateController(scope, NoOpAppUpdater, store, d, installed, sessionActive = session, today = { day }, nowMs = { now })
            assertFalse(drive { c.check(CheckReason.MANUAL) })
            assertEquals(UpdateDecision.None, c.ui.value.decision)
            assertFalse(c.ui.value.dot)
            assertFalse(drive { c.restart() })
        }
        assertEquals(Availability.NOT_AVAILABLE, NoOpAppUpdater.state.value.availability)
        assertEquals(InstallState.NONE, NoOpAppUpdater.state.value.install)
    }
}

/** The snooze length, named here so the test reads as days. */
private object UpdatePolicyDays {
    const val SNOOZE = app.klabs.kinetry.core.update.UpdatePolicy.SNOOZE_DAYS

    private companion object {
        const val STEP_MS = 10L
        const val MAX_ROUNDS = 2_000
    }
}
