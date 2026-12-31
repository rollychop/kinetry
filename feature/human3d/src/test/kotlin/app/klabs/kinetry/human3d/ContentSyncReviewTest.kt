package app.klabs.kinetry.human3d

import android.content.Context
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.klabs.kinetry.core.packs.ContentSyncState
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.ui.theme.KinetryTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * Tester (P1 review, reviews/3d-packs-p1-review.md): automatic downloads at their edges. Tests marked @Ignore expose
 * real bugs on wip/3d-auto (6286512f); the fixer un-ignores them. Where a fix needs a new API (for example a flow
 * that says a check ended), adapt the fake here, keeping what the test asserts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContentSyncReviewTest {
    @get:Rule val rule = createComposeRule()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val requests = ArrayList<String>()
    private val t0 = 1_800_000_000_000L
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var packs: Human3dPacks
    private lateinit var state: ContentSyncState

    private fun s(id: Int, vararg a: Any) = context.getString(id, *a)

    @Before fun setUp() {
        Human3dPacks.fetcherFactory = {
            object : Fetcher {
                override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
                    synchronized(requests) { requests += url }
                    return FetchResult(404, 0, null, ByteArrayInputStream(ByteArray(0)))
                }
            }
        }
        Human3dPacks.guardState = { NetGuard.State.INSTALLED }
        Human3dPacks.dataSaver = { false }
        packs = Human3dPacks(context)
        packs.dir.deleteRecursively(); packs.tmpDir.deleteRecursively()
        Human3dPacks.setForTest(packs)
        state = ContentSyncState(File(context.noBackupFilesDir, "review-sync-${System.nanoTime()}"))
        Human3dPacks.setSyncStateForTest(state)
    }

    @After fun tearDown() {
        Human3dPacks.setForTest(null)
        Human3dPacks.setSyncStateForTest(null)
        Human3dSettingsStore.setForTest(null)
        Human3dPacks.guardState = { NetGuard.state }
        Human3dPacks.dataSaver = { false }
        packs.dir.deleteRecursively()
        scope.cancel()
    }

    private fun initWork() =
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())

    private fun bodyWork(): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK).get()

    // ---- C-B1: turning automatic downloads off stops what they queued ----

    /**
     * Plan §6.3: "Auto-download off => the app makes no automatic connection at all". A body or muscles download that
     * the automatic set queued (waiting for Wi-Fi, or for a battery that isn't low) still runs after the user turns
     * automatic downloads off: Human3dWorker never reads the switch, and nothing cancels the queued work.
     */
    @Ignore("C-B1: a queued automatic download runs after Automatic 3D downloads is turned off")
    @Test fun anAutomaticDownloadQueuedBeforeAutoWasTurnedOffMakesNoRequest() {
        val dir = createTempDirectory("h3d-settings").toFile()
        val ds = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "h3d.preferences_pb") })
        val store = Human3dSettingsStore(ds)
        runBlocking { store.update { it.copy(body = Body.FEMALE, autoDownload = false) } }
        Human3dSettingsStore.setForTest(store)
        runBlocking {
            TestListenableWorkerBuilder<Human3dWorker>(context)
                .setInputData(workDataOf(Human3dWorker.KEY_BODY to Body.FEMALE.name, Human3dWorker.KEY_AUTO to true))
                .build().doWork()
        }
        assertEquals("automatic downloads are off: no connection", emptyList<String>(), requests)
    }

    // ---- C-S1: a changed Wi-Fi only choice reaches work that is already queued ----

    /**
     * The automatic set queues with KEEP, so a body that waits for Wi-Fi keeps waiting after the user turns Wi-Fi only
     * off (and the card keeps saying "waits for Wi-Fi"); the next app open doesn't fix it either.
     */
    @Ignore("C-S1: Wi-Fi only turned off doesn't reach an automatic download already waiting for Wi-Fi")
    @Test fun turningWifiOnlyOffLetsAQueuedAutomaticDownloadUseAnyNetwork() {
        initWork()
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE, wifiOnly = true), manual = false, now = t0)
        assertEquals(NetworkType.UNMETERED, bodyWork().single().constraints.requiredNetworkType)
        // the user turns Wi-Fi only off; the next app open asks for the automatic set again
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE, wifiOnly = false), manual = false, now = t0 + 1000)
        val pending = bodyWork().filter { !it.state.isFinished }
        assertEquals(1, pending.size)
        assertEquals(NetworkType.CONNECTED, pending.single().constraints.requiredNetworkType)
        assertTrue(requests.isEmpty())
    }

    // ---- U-S1: Cancel on an automatic wait ----

    /**
     * The 3D card's Cancel on a queued automatic download cancels it, but the next app open queues it again with no
     * word to the user. A Cancel should hold until a tap (Get 3D / Try again), as a failed safety check does.
     */
    @Ignore("U-S1: Cancel on the 3D card is undone silently at the next app open")
    @Test fun cancelOnTheCardHoldsUntilATap() {
        initWork()
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = false, now = t0)
        assertEquals(1, bodyWork().count { !it.state.isFinished })
        packs.cancel()
        assertEquals(0, bodyWork().count { !it.state.isFinished })
        // next app open
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = false, now = t0 + 1000)
        assertEquals("cancelled by the user: nothing queued by itself", 0, bodyWork().count { !it.state.isFinished })
        // a tap still queues it
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = true, now = t0 + 2000)
        assertEquals(1, bodyWork().count { !it.state.isFinished })
    }

    // ---- U-B1, U-B2: Settings → 3D view, Check now ----

    private class CheckPacks(private val inner: FakePacks, private val at: Long) : BodyPackSource by inner {
        var checks = 0
        var last = 0L
        override fun checkNow() { checks++; last = at }
        override fun lastChecked(): Long = last
    }

    /**
     * "Checking…" is set on the tap and never cleared (`checking` is never reset, and lastChecked() is re-read only
     * when the body download's progress changes), so it stays on screen after the check ended.
     */
    @Ignore("U-B1: Settings keeps showing Checking… after the check ended")
    @Test fun checkNowShowsCheckingOnlyUntilTheCheckEnds() {
        val src = CheckPacks(FakePacks(installedBodies = mutableSetOf(Body.FEMALE)), at = System.currentTimeMillis())
        val settings = FakeSettings(Human3dSettings(body = Body.FEMALE))
        rule.setContent { KinetryTheme(darkTheme = false) { Human3dSettingsScreen(onBack = {}, source = src, store = settings) } }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(s(R.string.h3d_check_now)))
        rule.onNodeWithText(s(R.string.h3d_check_now)).performClick()
        rule.waitForIdle()
        assertEquals(1, src.checks)
        rule.mainClock.advanceTimeBy(60_000)
        rule.waitForIdle()
        assertEquals("the check ended", 0, rule.onAllNodesWithText(s(R.string.h3d_checking)).fetchSemanticsNodes().size)
        assertEquals("and the new time shows", 1, rule.onAllNodesWithText(s(R.string.h3d_last_checked, ""), substring = true).fetchSemanticsNodes().size)
    }

    /**
     * With no trusted key in this build (ContentKeys.K1 empty, as today) no index is ever fetched, yet Settings shows
     * Check now (which does nothing visible but "Checking…") and says Kinetry checks GitHub once a day.
     */
    @Ignore("U-B2: Check now shows while this build can't check for updates (no key)")
    @Test fun noCheckNowWhileThisBuildCannotCheck() {
        assumeTrue("only while the build has no trusted key", !ContentIndexes.get(context).canUpdate)
        val settings = FakeSettings(Human3dSettings(body = Body.FEMALE))
        rule.setContent { KinetryTheme(darkTheme = false) { Human3dSettingsScreen(onBack = {}, source = packs, store = settings) } }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(s(R.string.h3d_privacy)))
        assertEquals(0, rule.onAllNodesWithText(s(R.string.h3d_check_now)).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText(s(R.string.h3d_auto_note)).fetchSemanticsNodes().size)
    }

    // ---- passing guards ----

    /** Under Data Saver a tap (Get 3D) waits for Wi-Fi too, and the card then offers mobile data once. */
    @Test fun aTapUnderDataSaverWaitsForWifiAndOffersMobileDataOnce() {
        initWork()
        Human3dPacks.dataSaver = { true }
        packs.download(Body.FEMALE, wifiOnly = false, mobileDataOnce = false)
        assertEquals(NetworkType.UNMETERED, bodyWork().single().constraints.requiredNetworkType)
        assertTrue("a tap waits for no battery level", !bodyWork().single().constraints.requiresBatteryNotLow())
        packs.download(Body.FEMALE, wifiOnly = false, mobileDataOnce = true)
        assertEquals(NetworkType.CONNECTED, bodyWork().last { !it.state.isFinished }.constraints.requiredNetworkType)
        assertTrue(requests.isEmpty())
    }

    /** No body chosen (D2, also after Delete): neither the automatic set nor gc does anything. */
    @Test fun noBodyChosenQueuesNothingAndMakesNoRequest() {
        initWork()
        packs.ensureAuto(Human3dSettings(body = null), manual = false, now = t0)
        runBlocking { packs.gc(Human3dSettings(body = null)) }
        assertTrue(bodyWork().isEmpty())
        assertTrue(requests.isEmpty())
    }
}
