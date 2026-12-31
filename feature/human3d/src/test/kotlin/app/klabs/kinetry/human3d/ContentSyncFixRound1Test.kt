package app.klabs.kinetry.human3d

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.work.Configuration
import androidx.work.Constraints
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import kotlin.io.path.createTempDirectory

/**
 * P1 fix round 1 (reviews/3d-packs-p1-review.md): the download switches reach queued work, the battery wait reason,
 * a card's Cancel holds until a tap, Check now's result, the setup card's sizes and the body switch's words.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class ContentSyncFixRound1Test {
    @get:Rule val rule = createComposeRule()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val requests = ArrayList<String>()
    private val t0 = 1_800_000_000_000L
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var packs: Human3dPacks

    private fun s(id: Int, vararg a: Any) = context.getString(id, *a)
    private val poster = androidx.compose.ui.graphics.painter.BitmapPainter(
        android.graphics.Bitmap.createBitmap(8, 6, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap(),
    )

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
        File(context.noBackupFilesDir, "human3d/held").delete()
        Human3dPacks.setForTest(packs)
        Human3dPacks.setSyncStateForTest(ContentSyncState(File(context.noBackupFilesDir, "fix1-sync-${System.nanoTime()}")))
    }

    @After fun tearDown() {
        Human3dPacks.setForTest(null)
        Human3dPacks.setSyncStateForTest(null)
        Human3dSettingsStore.setForTest(null)
        Human3dPacks.guardState = { NetGuard.state }
        Human3dPacks.dataSaver = { false }
        File(context.noBackupFilesDir, "human3d/held").delete()
        packs.dir.deleteRecursively()
        scope.cancel()
    }

    private fun initWork() =
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())

    private fun work(name: String = Human3dPacks.WORK): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get()
    private fun pending(name: String = Human3dPacks.WORK) = work(name).filter { !it.state.isFinished }

    private fun realSettings(s: Human3dSettings): Human3dSettingsStore {
        val dir = createTempDirectory("h3d-fix1").toFile()
        val store = Human3dSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "h3d.preferences_pb") }))
        runBlocking { store.update { s } }
        Human3dSettingsStore.setForTest(store)
        return store
    }

    private fun runWorker(body: Body, auto: Boolean, muscles: Boolean = false) = runBlocking {
        TestListenableWorkerBuilder<Human3dWorker>(context)
            .setInputData(workDataOf(
                Human3dWorker.KEY_BODY to body.name, Human3dWorker.KEY_AUTO to auto,
                Human3dWorker.KEY_KIND to (if (muscles) Human3dWorker.KIND_MUSCLES else null),
            ))
            .build().doWork()
    }

    // ---- C-B1: the switch off stops what the automatic set queued ----

    @Test fun turningAutomaticDownloadsOffCancelsQueuedAutomaticWorkButNotATap() {
        initWork()
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = false, now = t0)
        assertTrue(Human3dPacks.TAG_AUTO in pending().single().tags)
        runBlocking { packs.applySwitches(Human3dSettings(body = Body.FEMALE, autoDownload = false)) }
        assertEquals("the automatic download is gone", 0, pending().size)
        // a tapped download stays queued whatever the switch says (taps still work)
        packs.download(Body.MALE, wifiOnly = false, mobileDataOnce = false)
        runBlocking { packs.applySwitches(Human3dSettings(body = Body.MALE, autoDownload = false)) }
        assertEquals(1, pending().size)
        assertTrue(requests.isEmpty())
    }

    @Test fun aCancelledAutomaticDownloadThatStillRunsMakesNoRequestButATapDoes() {
        realSettings(Human3dSettings(body = Body.FEMALE))
        packs.cancel()
        val r = runWorker(Body.FEMALE, auto = true)
        assertEquals("held by the card's Cancel: no connection", emptyList<String>(), requests)
        assertEquals(H3dProgress.State.IDLE, Human3dPacks.progressOf(info(WorkInfo.State.FAILED, out = (r as androidx.work.ListenableWorker.Result.Failure).outputData), false).state)
        // the same download from a tap connects (and fails here: the fake server has nothing)
        runWorker(Body.FEMALE, auto = false)
        assertFalse(requests.isEmpty())
    }

    // ---- C-S1: Wi-Fi only reaches queued work ----

    @Test fun wifiOnlyTurnedOnMakesAQueuedAutomaticDownloadWaitForWifi() {
        initWork()
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = false, now = t0)
        assertEquals(NetworkType.CONNECTED, pending().single().constraints.requiredNetworkType)
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE, wifiOnly = true), manual = false, now = t0 + 1000)
        assertEquals(NetworkType.UNMETERED, pending().single().constraints.requiredNetworkType)
    }

    @Test fun aTappedDownloadIsOnlyEverLetGoSooner() {
        initWork()
        // a tap that waits for Wi-Fi follows Wi-Fi only turned off, also with automatic downloads off
        packs.download(Body.FEMALE, wifiOnly = true, mobileDataOnce = false)
        assertEquals(NetworkType.UNMETERED, pending().single().constraints.requiredNetworkType)
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE, wifiOnly = false, autoDownload = false), manual = false, now = t0)
        assertEquals(NetworkType.CONNECTED, pending().single().constraints.requiredNetworkType)
        assertFalse("still a tap", Human3dPacks.TAG_AUTO in pending().single().tags)
        // "Use mobile data this time" stays, though Wi-Fi only is on
        packs.download(Body.FEMALE, wifiOnly = true, mobileDataOnce = true)
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE, wifiOnly = true), manual = false, now = t0 + 1000)
        assertEquals(NetworkType.CONNECTED, pending().single().constraints.requiredNetworkType)
        assertTrue(requests.isEmpty())
    }

    // ---- C-S2: the battery wait reason ----

    private fun info(
        state: WorkInfo.State = WorkInfo.State.ENQUEUED, net: NetworkType = NetworkType.UNMETERED, battery: Boolean = false,
        out: androidx.work.Data = androidx.work.Data.EMPTY,
    ) = WorkInfo(
        UUID.randomUUID(), state, setOf(Human3dPacks.TAG_BODY + Body.FEMALE.name), outputData = out,
        constraints = Constraints.Builder().setRequiredNetworkType(net).setRequiresBatteryNotLow(battery).build(),
    )

    @Test fun anAutomaticDownloadHeldByALowBatterySaysSo() {
        assertEquals(H3dWait.BATTERY, Human3dPacks.progressOf(info(battery = true), storageLow = false, batteryLow = true).wait)
        assertEquals(H3dWait.BATTERY, Human3dPacks.progressOf(info(net = NetworkType.CONNECTED, battery = true), false, batteryLow = true).wait)
        // a tap has no battery hold: it waits for Wi-Fi as before
        assertEquals(H3dWait.WIFI, Human3dPacks.progressOf(info(battery = false), false, batteryLow = true).wait)
        // the battery is fine: the network is why
        assertEquals(H3dWait.WIFI, Human3dPacks.progressOf(info(battery = true), false, batteryLow = false).wait)
        // the storage hold comes first
        assertEquals(H3dWait.SPACE, Human3dPacks.progressOf(info(battery = true), storageLow = true, batteryLow = true).wait)
    }

    @Test fun theCardsSayTheBatteryWait() {
        val p = FakePacks(progressFlow = MutableStateFlow(H3dProgress(H3dProgress.State.WAITING, wait = H3dWait.BATTERY, body = Body.FEMALE)))
        rule.setContent {
            KinetryTheme(darkTheme = false) {
                Human3dSettingsScreen(onBack = {}, source = p, store = FakeSettings(Human3dSettings(body = Body.FEMALE)))
            }
        }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(s(R.string.h3d_cancel)))
        rule.onNodeWithText(s(R.string.h3d_waiting_battery, s(R.string.h3d_body_female), android.text.format.Formatter.formatShortFileSize(context, 659_000L)))
            .assertExists()
    }

    // ---- U-S1: Cancel holds across app opens until a tap ----

    @Test fun cancelledMusclesWaitForATapAndDeleteClearsEveryHold() {
        initWork()
        packs.cancelMuscles()
        assertTrue(packs.held(Human3dPacks.HELD_MUSCLES))
        // a tap on the muscles card lets it go again
        packs.downloadMuscles(Body.FEMALE, wifiOnly = false, mobileDataOnce = false)
        assertFalse(packs.held(Human3dPacks.HELD_MUSCLES))
        packs.cancel()
        packs.cancelMuscles()
        assertTrue(packs.held(Human3dPacks.HELD_BODY))
        // the hold is kept on disk: a new instance (next process) sees it
        assertTrue(Human3dPacks(context).held(Human3dPacks.HELD_BODY))
        runBlocking { packs.remove() }
        assertFalse(packs.held(Human3dPacks.HELD_BODY))
        assertFalse(packs.held(Human3dPacks.HELD_MUSCLES))
    }

    @Test fun deleteAlsoCancelsTheIndexCheck() {
        initWork()
        val req = androidx.work.OneTimeWorkRequestBuilder<ContentSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()).build()
        WorkManager.getInstance(context).enqueueUniqueWork(ContentSync.WORK, androidx.work.ExistingWorkPolicy.KEEP, req)
        assertEquals(1, pending(ContentSync.WORK).size)
        runBlocking { packs.remove() }
        assertEquals(0, pending(ContentSync.WORK).size)
    }

    // ---- U-B1: Check now's result ----

    private class Checker(private val result: CheckResult) : BodyPackSource by FakePacks(installedBodies = mutableSetOf(Body.FEMALE)) {
        override fun canCheck() = true
        override suspend fun checkNow() = result
    }

    private fun settingsWith(src: BodyPackSource, s: Human3dSettings = Human3dSettings(body = Body.FEMALE)) = rule.setContent {
        KinetryTheme(darkTheme = false) { Human3dSettingsScreen(onBack = {}, source = src, store = FakeSettings(s)) }
    }

    @Test fun aFailedCheckSaysSoAndCheckingEnds() {
        settingsWith(Checker(CheckResult.FAILED))
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(s(R.string.h3d_check_now)))
        rule.onNodeWithText(s(R.string.h3d_check_now)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.h3d_check_failed)).assertExists()
        assertEquals(0, rule.onAllNodesWithText(s(R.string.h3d_checking)).fetchSemanticsNodes().size)
    }

    @Test fun aCheckThatWaitsForWifiSaysSo() {
        settingsWith(Checker(CheckResult.WAITING), Human3dSettings(body = Body.FEMALE, wifiOnly = true))
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(s(R.string.h3d_check_now)))
        rule.onNodeWithText(s(R.string.h3d_check_now)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.h3d_check_waits_wifi)).assertExists()
    }

    @Test fun automaticDownloadsOffHideCheckNow() {
        settingsWith(Checker(CheckResult.OK), Human3dSettings(body = Body.FEMALE, autoDownload = false))
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(s(R.string.h3d_privacy)))
        assertEquals(0, rule.onAllNodesWithText(s(R.string.h3d_check_now)).fetchSemanticsNodes().size)
    }

    // ---- U-S2, U-S3: words and sizes ----

    @Test fun theBodySwitchDoesNotPromiseTheOldBodyStays() {
        val en = s(R.string.h3d_body_downloads_auto)
        assertFalse(en, en.contains("stays"))
    }

    private class WithMuscles(private val base: FakePacks = FakePacks()) : BodyPackSource by base {
        override fun musclesAvailable(body: Body) = true
        override fun musclesBytes(body: Body): Long = 982_457L
        override fun heldForTap(): Boolean = base.held
    }

    /**
     * U-S3 with D2: the card names the body's own size (what then downloads, and what the waiting card says); after a
     * Cancel the Download tap's size is the body's alone, with the muscles named as following by themselves.
     */
    @Test fun theCardsNameTheBodysOwnSizeAndTheMusclesThatFollow() {
        val base = FakePacks()
        val src = WithMuscles(base)
        val settings = FakeSettings(Human3dSettings(body = Body.FEMALE))
        rule.setContent {
            KinetryTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalH3dPoster provides H3dPosters(poster, poster)) {
                    Human3dHeader("Bodyweight squat", "squat", withoutWeight = false, source = src, store = settings, gles3 = true) { m ->
                        Box(m.fillMaxWidth().height(200.dp)) { Text("DRAWING") }
                    }
                }
            }
        }
        rule.onNodeWithText(s(R.string.h3d_tab_3d)).performClick()
        val body = android.text.format.Formatter.formatShortFileSize(context, 659_000L)
        val muscles = android.text.format.Formatter.formatShortFileSize(context, 982_457L)
        rule.onNodeWithText(s(R.string.h3d_starting, s(R.string.h3d_body_female), body)).assertExists()
        // the waiting card's size for the same body is the same number
        assertTrue(s(R.string.h3d_waiting_wifi, s(R.string.h3d_body_female), body).contains(body))
        // a Cancel: Download (the body's size) and the muscles that follow
        base.held = true
        settings.state.value = settings.state.value.copy(skinTone = 1)
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.h3d_auto_then_muscles, muscles)).assertExists()
        rule.onNodeWithText(s(R.string.h3d_download_size, body)).assertExists()
    }
}
