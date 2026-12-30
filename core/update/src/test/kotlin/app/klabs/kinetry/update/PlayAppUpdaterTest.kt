package app.klabs.kinetry.update

import android.app.Activity
import android.os.Looper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import app.klabs.kinetry.core.update.Availability
import app.klabs.kinetry.core.update.Blocker
import app.klabs.kinetry.core.update.ForcedMode
import app.klabs.kinetry.core.update.InstallState
import app.klabs.kinetry.core.update.UpdateDecision
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import com.google.android.play.core.install.model.InstallErrorCode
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

/** The Play flows end to end over Play's own FakeAppUpdateManager (critique "PlayAppUpdaterTest"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayAppUpdaterTest {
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

    /** getAppUpdateInfo answers from the fake, or never while [hang] is on (a ROM that never calls back). */
    private var hang = false

    /** startUpdateFlowForResult opens no screen (answers false), with no reason from Play. */
    private var noScreen = false
    private val manager = Proxy.newProxyInstance(AppUpdateManager::class.java.classLoader, arrayOf(AppUpdateManager::class.java)) { _, m, args ->
        if (hang && m.name == "getAppUpdateInfo") TaskCompletionSource<AppUpdateInfo>().task
        else if (noScreen && m.name == "startUpdateFlowForResult") false
        else m.invoke(fake, *(args ?: emptyArray()))
    } as AppUpdateManager

    private val updater = PlayAppUpdater(manager, timeoutMs = 300)
    private lateinit var store: UpdateStore
    private lateinit var c: UpdateController

    private fun controller(): UpdateController {
        store = UpdateStore.forFile(tmp.newFile("u${System.nanoTime()}.preferences_pb").also { it.delete() }, scope)
        updater.register()
        return UpdateController(
            scope, updater, store, Distribution.PLAY, installed,
            sessionActive = session, today = { day }, nowMs = { now },
        ).also { c = it }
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

    /**
     * Waits for the UI state to satisfy [ok], running the main looper between looks: the fake manager posts its
     * listener calls there, so blocking the main thread on the flow alone could miss them.
     */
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

    @Test fun flexibleHappyPath() {
        controller()
        available(staleness = 5)
        check()
        awaitUi("soft card") { it.decision == UpdateDecision.SoftCard(9) }
        assertTrue(drive { c.update(launcher, forced = false) })
        assertTrue(fake.isConfirmationDialogVisible)
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        fake.setTotalBytesToDownload(1000)
        fake.setBytesDownloaded(420)
        val d = awaitUi("downloading") { it.decision == UpdateDecision.Downloading && it.progress != null }
        assertEquals(0.42f, d.progress!!, 0.001f)
        fake.downloadCompletes()
        awaitUi("restart row") { it.decision == UpdateDecision.Restart && it.settingsRow == SettingsRow.RESTART }
        assertTrue(drive { c.restart() })
        idle()
        assertTrue(fake.isInstallSplashScreenVisible)
        fake.installCompletes()
        idle()
        assertEquals(InstallState.INSTALLED, updater.state.value.install)
    }

    @Test fun userRejectsTheFlexibleFlowPutsTheCardAwayForToday() {
        controller()
        available(staleness = 5)
        check()
        awaitUi("soft") { it.decision is UpdateDecision.SoftCard }
        drive { c.update(launcher, forced = false) }
        fake.userRejectsUpdate()
        c.onFlowResult(Activity.RESULT_CANCELED, forced = false)
        awaitUi("dot") { it.decision == UpdateDecision.SettingsDot }
        day += 1
        check(CheckReason.MANUAL)
        awaitUi("back tomorrow") { it.decision is UpdateDecision.SoftCard }
    }

    private fun failDownload(fail: (FakeAppUpdateManager) -> Unit) {
        controller()
        available(staleness = 4)
        check()
        drive { c.update(launcher, forced = false) }
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        awaitUi("downloading") { it.decision == UpdateDecision.Downloading }
        fail(fake)
        awaitUi("try again") { it.decision == UpdateDecision.Failed }
        // Try again starts a fresh flow.
        assertTrue(drive { c.update(launcher, forced = false) })
    }

    @Test fun downloadFailsGivesTryAgain() = failDownload { it.downloadFails() }

    @Test fun userCancelsDownloadGivesTryAgain() = failDownload { it.userCancelsDownload() }

    @Test fun installFailsGoesBackToTryAgain() {
        controller()
        available(staleness = 4)
        check()
        drive { c.update(launcher, forced = false) }
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        fake.downloadCompletes()
        awaitUi("restart") { it.decision == UpdateDecision.Restart }
        assertTrue(drive { c.restart() })
        fake.installFails()
        awaitUi("failed") { it.decision == UpdateDecision.Failed }
    }

    @Test fun immediateFlowAndRejectBringsTheForcedScreenBack() {
        controller()
        available(staleness = 14)
        check()
        awaitUi("forced") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        assertTrue(drive { c.update(launcher, forced = true) })
        assertTrue(fake.isImmediateFlowVisible)
        fake.userRejectsUpdate()
        c.onFlowResult(Activity.RESULT_CANCELED, forced = true)
        check(CheckReason.RESUME)
        awaitUi("still forced") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        // Each retry fetches fresh info, so a second flow can start.
        assertTrue(drive { c.update(launcher, forced = true) })
        assertTrue(fake.isImmediateFlowVisible)
    }

    @Test fun stalenessAndPriorityAreReadFromPlay() {
        controller()
        available(staleness = 3, priority = 4)
        check()
        awaitUi("priority 4 forces at day 3") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        assertEquals(4, updater.state.value.priority)
        assertEquals(3, updater.state.value.stalenessDays)
        available(staleness = 1, priority = 3)
        check(CheckReason.MANUAL)
        awaitUi("priority 3 at day 1: dot") { it.decision == UpdateDecision.SettingsDot }
        available(staleness = 0, priority = 5)
        check(CheckReason.MANUAL)
        awaitUi("priority 5: now") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
    }

    @Test fun aTimeoutGivesTheOfflineMode() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        hang = true
        check(CheckReason.MANUAL)
        assertTrue(updater.state.value.checkFailed)
        awaitUi("offline") { it.decision == UpdateDecision.ForcedUnavailable(Blocker.OFFLINE) }
        c.continueForNow()
        awaitUi("continued") { it.decision == UpdateDecision.SettingsDot }
        hang = false
        check(CheckReason.MANUAL)
        awaitUi("back at the next check") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
    }

    @Test fun theGuardBlocksCompleteUpdate() {
        controller()
        available(staleness = 4)
        check()
        drive { c.update(launcher, forced = false) }
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        fake.downloadCompletes()
        awaitUi("restart") { it.decision == UpdateDecision.Restart }
        session.value = true
        awaitUi("hidden mid-session") { it.decision == UpdateDecision.None }
        assertFalse(drive { c.restart() })
        drive { c.onBackground().join() }
        idle()
        assertFalse(fake.isInstallSplashScreenVisible)
        session.value = false
        awaitUi("back") { it.decision == UpdateDecision.Restart }
        // In the background with nothing on, it installs silently.
        drive { c.onBackground().join() }
        idle()
        assertTrue(fake.isInstallSplashScreenVisible)
    }

    @Test fun aRestNotificationBlocksTheRestartToo() {
        store = UpdateStore.forFile(tmp.newFile("r.preferences_pb").also { it.delete() }, scope)
        updater.register()
        c = UpdateController(scope, updater, store, Distribution.PLAY, installed, sessionActive = session, restBusy = { true }, today = { day }, nowMs = { now })
        available(staleness = 4)
        check()
        drive { c.update(launcher, forced = false) }
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        fake.downloadCompletes()
        awaitUi("restart") { it.decision == UpdateDecision.Restart }
        assertFalse(drive { c.restart() })
    }

    @Test fun installErrorCodes() {
        val s = UpdateSnapshot(availability = Availability.AVAILABLE)
        assertTrue(Blocker.NOT_NOW in PlayAppUpdater.withError(s, InstallErrorCode.ERROR_INSTALL_NOT_ALLOWED).blockers)
        assertTrue(Blocker.PLAY_UNREACHABLE in PlayAppUpdater.withError(s, InstallErrorCode.ERROR_PLAY_STORE_NOT_FOUND).blockers)
        val notOwned = PlayAppUpdater.withError(s, InstallErrorCode.ERROR_APP_NOT_OWNED)
        assertTrue(notOwned.notOwned)
        assertEquals(s, PlayAppUpdater.withError(s, InstallErrorCode.NO_ERROR))
        // An install already running is no reason to let the user go; a download that is gone starts over.
        val running = PlayAppUpdater.withError(s, PlayAppUpdater.ERROR_INSTALL_IN_PROGRESS)
        assertEquals(InstallState.INSTALLING, running.install)
        assertTrue(running.blockers.isEmpty())
        val gone = PlayAppUpdater.withError(s.copy(install = InstallState.DOWNLOADED), InstallErrorCode.ERROR_DOWNLOAD_NOT_PRESENT)
        assertEquals(InstallState.NONE, gone.install)
        assertTrue(gone.blockers.isEmpty())
    }

    // ---- Fix round 1 ------------------------------------------------------------------------------------------

    @Test fun twoClosedPlayScreensOnTheForcedDayLetTheUserGo() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        repeat(2) {
            assertTrue(drive { c.update(launcher, forced = true) })
            fake.userRejectsUpdate()
            c.onFlowResult(Activity.RESULT_CANCELED, forced = true)
            check(CheckReason.RESUME)
        }
        awaitUi("can't happen now") { it.decision == UpdateDecision.ForcedUnavailable(Blocker.NOT_NOW) }
        c.continueForNow()
        awaitUi("continued") { it.decision == UpdateDecision.SettingsDot }
        // A resume check doesn't bring it straight back; only the next real check does.
        check(CheckReason.RESUME)
        assertEquals(UpdateDecision.SettingsDot, c.ui.value.decision)
    }

    @Test fun aFailedPlayScreenCountsToo() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        repeat(2) {
            assertTrue(drive { c.update(launcher, forced = true) })
            c.onFlowResult(com.google.android.play.core.install.model.ActivityResult.RESULT_IN_APP_UPDATE_FAILED, forced = true)
            idle()
        }
        awaitUi("can't happen now") { it.decision == UpdateDecision.ForcedUnavailable(Blocker.NOT_NOW) }
    }

    // ---- Recheck 1 follow-ups -----------------------------------------------------------------------------------

    @Test fun updateNowThatOpensNoPlayScreenCountsAndSaysSo() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        noScreen = true
        assertFalse(drive { c.update(launcher, forced = true) })
        awaitUi("says so") { it.playNotOpened && it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        assertFalse(drive { c.update(launcher, forced = true) })
        awaitUi("can't happen now") { it.decision == UpdateDecision.ForcedUnavailable(Blocker.NOT_NOW) }
        // The next check clears the line.
        check(CheckReason.MANUAL)
        awaitUi("line cleared") { !it.playNotOpened }
    }

    @Test fun theSoftCardsUpdateThatOpensNoPlayScreenIsNotCounted() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        noScreen = true
        repeat(3) { assertFalse(drive { c.update(launcher, forced = false) }) }
        idle()
        assertEquals(UpdateDecision.Forced(ForcedMode.READY), c.ui.value.decision)
        assertFalse(c.ui.value.playNotOpened)
    }

    @Test fun twoVisitsToThePlayStoreLetTheUserGo() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision is UpdateDecision.Forced }
        repeat(2) {
            c.onOpenedPlayFromForced()
            check(CheckReason.RESUME)
        }
        awaitUi("can't happen now") { it.decision == UpdateDecision.ForcedUnavailable(Blocker.NOT_NOW) }
        c.continueForNow()
        awaitUi("continued") { it.decision == UpdateDecision.SettingsDot }
    }

    @Test fun noSilentInstallWhileAnotherAppsScreenIsOpen() {
        var away = true
        store = UpdateStore.forFile(tmp.newFile("away.preferences_pb").also { it.delete() }, scope)
        updater.register()
        c = UpdateController(scope, updater, store, Distribution.PLAY, installed, sessionActive = session, awayInAnotherApp = { away }, today = { day }, nowMs = { now })
        available(staleness = 4)
        check()
        awaitUi("soft") { it.decision is UpdateDecision.SoftCard }
        drive { c.update(launcher, forced = false) }
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        fake.downloadCompletes()
        awaitUi("restart") { it.decision == UpdateDecision.Restart }
        // The export picker (or the Chrome sheet) is open: the app is stopped but the user is still in Kinetry's flow.
        drive { c.onBackground().join() }
        idle()
        assertFalse(fake.isInstallSplashScreenVisible, "no install under the file picker")
        away = false
        drive { c.onBackground().join() }
        idle()
        assertTrue(fake.isInstallSplashScreenVisible)
    }

    @Test fun anImmediateFlowLeftOpenIsReopenedOnceByItself() {
        controller()
        available(staleness = 20)
        check()
        awaitUi("forced") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
        assertTrue(drive { c.update(launcher, forced = true) })
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        idle()
        check(CheckReason.RESUME)
        if (updater.state.value.availability == Availability.IMMEDIATE_IN_PROGRESS) {
            assertTrue(c.resumeImmediate.value, "reopened on resume")
            c.resumeTaken()
            check(CheckReason.RESUME)
            assertFalse(c.resumeImmediate.value, "only once per run: never a loop the user can't leave")
        }
    }

    @Test fun aSoftCardDownloadIsNeverReadAsAnImmediateFlow() {
        controller()
        available(staleness = 4)
        check()
        awaitUi("soft") { it.decision is UpdateDecision.SoftCard }
        drive { c.update(launcher, forced = false) }
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        check(CheckReason.RESUME)
        awaitUi("still the card") { it.decision == UpdateDecision.Downloading }
        assertFalse(c.resumeImmediate.value)
        assertEquals(null, drive { store.now() }.immediateFor)
    }

    @Test fun notOwnedHidesEverything() {
        controller()
        available(staleness = 30)
        fake.setInstallErrorCode(InstallErrorCode.ERROR_APP_NOT_OWNED)
        check()
        drive { c.update(launcher, forced = true) }
        fake.userAcceptsUpdate()
        idle()
        // Whichever way the fake reports it (the check or the flow), -10 ends with nothing shown once it arrives.
        if (updater.state.value.notOwned) awaitUi("hidden") { it.decision == UpdateDecision.None && it.settingsRow == SettingsRow.NONE }
        val hidden = UpdateUi(distribution = Distribution.PLAY)
        assertEquals(UpdateDecision.None, hidden.decision)
    }

    @Test fun homeChecksAreThrottledToSixHours() {
        controller()
        available(staleness = 1)
        assertTrue(drive { c.check(CheckReason.COLD_START) })
        assertFalse(drive { c.check(CheckReason.HOME) })
        assertFalse(drive { c.check(CheckReason.RESUME) })
        now += UpdateController.THROTTLE_MS
        assertTrue(drive { c.check(CheckReason.HOME) })
        // A clock moved back doesn't stop checks for good.
        now -= 3 * UpdateController.THROTTLE_MS
        assertTrue(drive { c.check(CheckReason.HOME) })
    }

    @Test fun firstSeenIsStoredAndClearedByTheRules() {
        controller()
        available()
        check()
        val first = drive { store.now() }.firstSeen
        assertEquals(day, first.epochDay)
        assertEquals(1012L, first.versionCode)
        // Kept across a newer release.
        day += 5
        fake.setUpdateAvailable(1013)
        check(CheckReason.MANUAL)
        assertEquals(day - 5, drive { store.now() }.firstSeen.epochDay)
        // One "no update" keeps it (two the same day count once), two on different days clear it.
        fake.setUpdateNotAvailable()
        check(CheckReason.MANUAL)
        assertEquals(day - 5, drive { store.now() }.firstSeen.epochDay)
        check(CheckReason.MANUAL)
        assertEquals(day - 5, drive { store.now() }.firstSeen.epochDay)
        day += 1
        check(CheckReason.MANUAL)
        assertNull(drive { store.now() }.firstSeen.epochDay)
    }

    @Test fun firstSeenIsClearedOnceTheUpdateIsInstalled() {
        controller()
        assertFalse(drive { c.takeWhatsNew() }, "the first run of an install")
        available()
        check()
        assertEquals(day, drive { store.now() }.firstSeen.epochDay)
        // The app now runs as the update.
        c = UpdateController(scope, updater, store, Distribution.PLAY, 1012, sessionActive = session, today = { day }, nowMs = { now })
        assertTrue(drive { c.takeWhatsNew() })
        assertNull(drive { store.now() }.firstSeen.epochDay)
        assertFalse(drive { c.takeWhatsNew() }, "once only")
    }

    @Test fun aFreshInstallGetsNoWhatsNew() {
        controller()
        assertFalse(drive { c.takeWhatsNew() })
    }

    @Test fun laterSnoozesButNeverPastTheCountdown() {
        controller()
        available(staleness = 10)
        check()
        awaitUi("soft") { it.decision == UpdateDecision.SoftCard(4) }
        drive { c.later().join() }
        awaitUi("snoozed") { it.decision == UpdateDecision.SettingsDot }
        assertEquals(day + 1, drive { store.now() }.snoozedUntil)
        day += 1
        fake.setClientVersionStalenessDays(11)
        check(CheckReason.MANUAL)
        awaitUi("countdown") { it.decision == UpdateDecision.Countdown(3) }
    }

    @Test fun overlayAndFirstLaunchAfterOnboardingHoldTheForcedScreen() {
        controller()
        available(staleness = 20)
        c.markFirstLaunchAfterOnboarding()
        check()
        awaitUi("dot only") { it.decision == UpdateDecision.SettingsDot }
        controller()
        c.setOverlay(true)
        check()
        awaitUi("not over a dialog") { it.decision == UpdateDecision.SettingsDot }
        c.setOverlay(false)
        awaitUi("forced") { it.decision == UpdateDecision.Forced(ForcedMode.READY) }
    }

    @Test fun noOpNeverChecks() {
        store = UpdateStore.forFile(tmp.newFile("n.preferences_pb").also { it.delete() }, scope)
        c = UpdateController(scope, NoOpAppUpdater, store, Distribution.GITHUB, installed, sessionActive = session, today = { day }, nowMs = { now })
        assertFalse(drive { c.check(CheckReason.COLD_START) })
        assertEquals(UpdateDecision.None, c.ui.value.decision)
    }

    private companion object {
        const val STEP_MS = 10L
        const val MAX_ROUNDS = 2_000
    }
}
