package app.klabs.kinetry.human3d

import android.content.Context
import android.graphics.Bitmap
import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.klabs.kinetry.core.human3d.Human3dPackException
import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.packs.ContentIndex
import app.klabs.kinetry.core.packs.ContentIndexStore
import app.klabs.kinetry.core.packs.ContentSyncState
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.net.PackEntry
import app.klabs.kinetry.ui.theme.KinetryTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.io.path.createTempDirectory

/**
 * Packs P2 fix round 1 (reviews/3d-packs-p2-review.md): a body in 3D whose move is still on its way keeps the drawing
 * with one line (M1), never the first-time card; the moves aren't part of "installed" (R-B1) and a newer index's new
 * moves for the body here come before its commit; a bad move file drops that move only (R-S1); no drawing flash; and
 * D2 (Rohit: "Download by itself"): the preselected body downloads on a new install with no tap. No network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class Human3dP2FixRound1Test {
    @get:Rule val rule = createComposeRule()
    private val context: Context = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg a: Any) = context.getString(id, *a)
    private val poster = BitmapPainter(Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).asImageBitmap())
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val requests = ArrayList<String>()

    @Before fun setUp() {
        Human3dPacks.fetcherFactory = { error("no network expected") }
        Human3dPacks.guardState = { NetGuard.State.INSTALLED }
        Human3dPacks.dataSaver = { false }
        File(context.noBackupFilesDir, "human3d/held").delete()
        Human3d.failedThisSession = false
    }

    @After fun tearDown() {
        Human3dPacks.guardState = { NetGuard.state }
        Human3dPacks.setForTest(null)
        Human3dPacks.setSyncStateForTest(null)
        File(context.noBackupFilesDir, "human3d/held").delete()
        scope.cancel()
    }

    private fun header(src: BodyPackSource, settings: FakeSettings) {
        rule.setContent {
            KinetryTheme(darkTheme = false) {
                CompositionLocalProvider(LocalH3dPoster provides H3dPosters(poster, poster)) {
                    Human3dHeader("Forward lunge", null, withoutWeight = false, exerciseId = "lunge", source = src, store = settings, gles3 = true) { m ->
                        Box(m.fillMaxWidth().height(200.dp)) { Text("DRAWING") }
                    }
                }
            }
        }
    }

    /** The body and light are in; this source's moves are not (the upgrade from release-22, or a newer index's new move). */
    private open class MovesNotHere(val base: FakePacks = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))) : BodyPackSource by base {
        var loads = 0
        val discardedMoves = ArrayList<String>()
        override fun moveInstalled(body: Body, lod: Int, ref: ContentIndex.MoveRef) = false
        override fun movesMissingBytes(body: Body): Long = 197_000L
        override suspend fun loadMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d {
            loads++
            throw MoveUnavailable("not downloaded yet", missing = true)
        }
        override suspend fun discardMove(body: Body, ref: ContentIndex.MoveRef) { discardedMoves += ref.id }
        override fun heldForTap(): Boolean = base.held
        override fun ensureAuto(s: Human3dSettings, manual: Boolean) = base.ensureAuto(s, manual)
    }

    // ---- M1 ----

    @Test fun anUpgradeWithTheBodyInButNoMovesShowsTheDrawingAndALineNeverTheSetupCard() {
        val src = MovesNotHere()
        header(src, FakeSettings(Human3dSettings(body = Body.FEMALE)))
        rule.waitForIdle()
        rule.onNodeWithText("DRAWING").assertIsDisplayed()
        val size = Formatter.formatShortFileSize(context, 197_000L)
        rule.onNodeWithText(s(R.string.h3d_moves_getting, size)).assertIsDisplayed()
        for (id in listOf(R.string.h3d_setup_title, R.string.h3d_cancel, R.string.h3d_not_now)) {
            assertEquals(s(id), 0, rule.onAllNodesWithText(s(id)).fetchSemanticsNodes().size)
        }
        // the automatic set fetches the moves for the body that is here
        rule.waitUntil(5_000) { synchronized(src.base.autos) { src.base.autos.isNotEmpty() } }
        assertEquals(Body.FEMALE, synchronized(src.base.autos) { src.base.autos.last().first.body })
        assertTrue("the body is never thrown away for missing moves", src.base.discards.isEmpty())
    }

    @Test fun withAutomaticDownloadsOffTheMovesLineOffersTheirOwnSize() {
        val src = MovesNotHere()
        header(src, FakeSettings(Human3dSettings(body = Body.FEMALE, autoDownload = false)))
        val size = Formatter.formatShortFileSize(context, 197_000L)
        rule.onNodeWithText(s(R.string.h3d_moves_missing, size)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.h3d_download_size, size)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple(Body.FEMALE, false, false)), src.base.downloads)
        assertTrue(synchronized(src.base.autos) { src.base.autos.isEmpty() })
    }

    @Test fun theMovesLineSaysHowFarAndWhyItWaits() {
        val flow = MutableStateFlow(H3dProgress(H3dProgress.State.RUNNING, 50_000, 197_000, body = Body.FEMALE))
        val src = MovesNotHere(FakePacks(installedBodies = mutableSetOf(Body.FEMALE), progressFlow = flow))
        header(src, FakeSettings(Human3dSettings(body = Body.FEMALE)))
        rule.onNodeWithText(s(R.string.h3d_moves_downloading, Formatter.formatShortFileSize(context, 50_000), Formatter.formatShortFileSize(context, 197_000))).assertIsDisplayed()
        flow.value = H3dProgress(H3dProgress.State.WAITING, wait = H3dWait.BATTERY, body = Body.FEMALE)
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.h3d_moves_waiting_battery, Formatter.formatShortFileSize(context, 197_000))).assertIsDisplayed()
        rule.onNodeWithText("DRAWING").assertIsDisplayed()
        // never the body's waiting card
        assertEquals(0, rule.onAllNodesWithText(s(R.string.h3d_waiting_battery, s(R.string.h3d_body_female), Formatter.formatShortFileSize(context, 659_000L))).fetchSemanticsNodes().size)
    }

    // ---- R-S1 and the no-body line ----

    @Test fun aBentMoveFileDropsThatMoveOnlyNeverTheBody() {
        val base = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        val src = object : MovesNotHere(base) {
            // bent on the phone until the view drops it: then it is missing (and fetched again)
            override fun moveInstalled(body: Body, lod: Int, ref: ContentIndex.MoveRef) = discardedMoves.isEmpty()
            override suspend fun loadMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d {
                loads++
                // as the real source: bent until removed, then not downloaded
                if (discardedMoves.isNotEmpty()) throw MoveUnavailable("not downloaded yet", missing = true)
                throw Human3dPackException("move ${ref.id}: file does not match its pin")
            }
        }
        header(src, FakeSettings(Human3dSettings(body = Body.FEMALE)))
        rule.waitUntil(5_000) { src.discardedMoves.isNotEmpty() }
        rule.waitForIdle()
        assertEquals(listOf("lunge"), src.discardedMoves)
        assertTrue("the body stays", base.discards.isEmpty())
        assertFalse(Human3d.failedThisSession)
        // then it is missing: the drawing with the moves line, fetched again by the automatic set
        rule.onNodeWithText(s(R.string.h3d_moves_getting, Formatter.formatShortFileSize(context, 197_000L))).assertIsDisplayed()
    }

    @Test fun aMoveWithNoFileForThisBodySaysWhyOverTheDrawing() {
        val base = FakePacks(installedBodies = mutableSetOf(Body.MALE))
        val src = object : MovesNotHere(base) {
            override suspend fun loadMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d = throw Human3dPacks.NoMoveForBody(ref.id, "m")
        }
        header(src, FakeSettings(Human3dSettings(body = Body.MALE)))
        rule.waitForIdle()
        rule.onNodeWithText("DRAWING").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.h3d_move_no_body, s(R.string.h3d_body_male))).assertIsDisplayed()
        assertTrue(base.discards.isEmpty())
    }

    // ---- the drawing flash ----

    @Test fun whileTheMoveFileIsReadThe3dCardShowsItsOwnFrameNotTheDrawing() {
        val base = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        val slow = object : BodyPackSource by base {
            override suspend fun loadMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d = awaitCancellation()
        }
        header(slow, FakeSettings(Human3dSettings(body = Body.FEMALE)))
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.h3d_loading)).assertIsDisplayed()
        assertEquals("no drawing flash before 3D", 0, rule.onAllNodesWithText("DRAWING").fetchSemanticsNodes().size)
    }

    @Test fun aMoveAlreadyReadOpensAtOnce() {
        val base = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        val cached = TestBaked.load("lunge", "f", 0)
        val src = object : BodyPackSource by base {
            override fun cachedMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d = cached
            override suspend fun loadMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d = awaitCancellation()
        }
        header(src, FakeSettings(Human3dSettings(body = Body.FEMALE)))
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("DRAWING").fetchSemanticsNodes().size)
        rule.onNodeWithText(s(R.string.h3d_hint_inline), substring = true).assertExists()
    }

    // ---- R-B1 at the packs level ----

    private fun plant(p: Human3dPacks, e: PackEntry, bytes: ByteArray) {
        p.dir.mkdirs()
        File(p.dir, e.file).writeBytes(bytes)
        p.installedPacks.put(InstalledPacks.Entry(e.id, e.version, e.file, bytes.size.toLong(), e.sha256), 0)
        p.invalidate()
    }

    private fun movesFile(e: PackEntry) = File(TestBaked.root, "tools/content/moves/" + e.file.substring(13))

    @Test fun aBodyIsInWithItsPackAndLightAndAMissingMoveQueuesTheBodySet() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        Human3dPacks.setSyncStateForTest(ContentSyncState(File(context.noBackupFilesDir, "p2fix-sync-${System.nanoTime()}")))
        val packs = Human3dPacks(context)
        runBlocking { packs.remove() }
        plant(packs, packs.bodyEntry(Body.FEMALE)!!, ByteArray(16))
        plant(packs, packs.probeEntry()!!, ByteArray(16))
        assertTrue("R-B1: in without its moves", packs.installed(Body.FEMALE))
        assertTrue(packs.movesMissingBytes(Body.FEMALE) > 0)
        assertEquals("only the moves are left to fetch", packs.movesMissingBytes(Body.FEMALE), packs.downloadBytes(Body.FEMALE))
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = false, now = 1_800_000_000_000L)
        val queued = WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK).get().filter { !it.state.isFinished }
        assertEquals(1, queued.size)
        assertTrue(Human3dPacks.TAG_AUTO in queued.single().tags)
        // a Cancel holds it (no queue), as for the body
        WorkManager.getInstance(context).cancelUniqueWork(Human3dPacks.WORK).result.get()
        packs.cancel()
        packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = false, now = 1_800_000_001_000L)
        assertTrue(WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK).get().all { it.state.isFinished })
        assertTrue(packs.heldForTap())
        runBlocking { packs.remove() }
    }

    /**
     * R-B1: a newer signed index that lists one more move: the check fetches that move's files for the body on the
     * phone before it commits (they are tiny), so no exercise leaves 3D; the other body's new files are not fetched.
     */
    @Test fun aNewerIndexsNewMoveForTheBodyHereIsFetchedBeforeTheCommit() {
        val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val payload = File(TestBaked.root, "tools/content/index-payload.json").readBytes()
        val store = ContentIndexStore(File(context.noBackupFilesDir, "p2fix-${System.nanoTime()}"), payload, mapOf("k1" to keys.public), setOf("stable"), ContentIndexes.appVersion(context))
        val packs = Human3dPacks(context, { store.human3d() }, { store.muscles() }, { store.moves() })
        packs.dir.deleteRecursively(); packs.tmpDir.deleteRecursively()
        plant(packs, packs.bodyEntry(Body.FEMALE)!!, ByteArray(16))
        plant(packs, packs.probeEntry()!!, ByteArray(16))
        for (e in packs.moveEntries(Body.FEMALE)) plant(packs, e, movesFile(e).readBytes())
        // one more move ("squat_review": the squat's bytes under new names)
        val root = JSONObject(payload.decodeToString())
        root.put("seq", store.bundledIndex!!.seq + 1)
        val moves = root.getJSONArray("moves")
        var squat: JSONObject? = null
        for (i in 0 until moves.length()) if (moves.getJSONObject(i).getString("id") == "squat") squat = moves.getJSONObject(i)
        val extra = JSONObject(squat!!.toString()).put("id", "squat_review")
        val renamed = HashMap<String, String>()
        val files = extra.getJSONObject("files")
        for (k in files.keys()) {
            val f = files.getJSONObject(k)
            val old = f.getString("file")
            val new = old.replaceFirst("squat-", "squat_review-")
            renamed[new] = old
            f.put("file", new)
        }
        moves.put(extra)
        val p = root.toString().toByteArray()
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(keys.private); update(p); sign() }
        val b64 = Base64.getEncoder()
        val envelope = """{"v":1,"kid":"k1","alg":"ES256","payload":"${b64.encodeToString(p)}","sig":"${b64.encodeToString(sig)}"}""".toByteArray()
        val indexUrl = "https://github.com/rollychop/kinetry/releases/download/content-index/index.json"
        val fetcher = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
                synchronized(requests) { requests += url }
                val name = url.substringAfterLast('/')
                val bytes = if (url.endsWith("/content-index/index.json")) envelope
                    else File(TestBaked.root, "tools/content/moves/" + (renamed[name] ?: name)).takeIf { it.isFile }?.readBytes()
                bytes ?: return FetchResult(404, 0, null, ByteArrayInputStream(ByteArray(0)))
                return FetchResult(200, bytes.size.toLong(), null, ByteArrayInputStream(bytes))
            }
        }
        val state = ContentSyncState(File(context.noBackupFilesDir, "p2fix-state-${System.nanoTime()}"))
        val o = runBlocking { ContentSync.check(indexUrl, fetcher, store, packs, state, manual = false) { 1_800_000_000_000L } }
        assertEquals(ContentSync.Outcome.Updated(store.bundledIndex!!.seq + 1, 2), o)
        assertEquals("the index, then the new move's two female files only", 3, requests.size)
        assertTrue(requests.drop(1).all { "/content-files-2/squat_review-f" in it })
        val ref = ContentIndex.MoveRef("squat_review", emptyList(), null, null)
        assertTrue(packs.installed(Body.FEMALE))
        assertTrue(packs.moveInstalled(Body.FEMALE, 0, ref) && packs.moveInstalled(Body.FEMALE, 1, ref))
        assertEquals(0L, packs.movesMissingBytes(Body.FEMALE))
        assertNotNull(runBlocking { packs.loadMove(Body.FEMALE, 1, ref) })
        packs.dir.deleteRecursively()
    }

    // ---- D2 ----

    private fun realStore(s: Human3dSettings? = null): Human3dSettingsStore {
        val dir = createTempDirectory("h3d-d2").toFile()
        val store = Human3dSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "h3d.preferences_pb") }))
        if (s != null) runBlocking { store.update { s } }
        return store
    }

    @Test fun d2ANewInstallChoosesThePreselectedBodyOnTheFirstAppOpen() {
        val store = realStore()
        val s = runBlocking { ContentSync.firstBody(store) }
        assertEquals(Body.DEFAULT, s.body)
        assertEquals(Body.FEMALE, Body.DEFAULT)
        assertTrue(s.bodyChosenOnce)
        // the user changes it: kept, never put back
        runBlocking { store.update { it.copy(body = Body.MALE) } }
        assertEquals(Body.MALE, runBlocking { ContentSync.firstBody(store) }.body)
    }

    @Test fun d2NothingIsChosenWithAutomaticDownloadsOffOrAfterADelete() {
        val off = realStore(Human3dSettings(autoDownload = false))
        assertEquals(null, runBlocking { ContentSync.firstBody(off) }.body)
        // Delete in Settings clears the body; the files come again on the next 3D open, not by themselves
        val deleted = realStore(Human3dSettings(body = Body.FEMALE))
        runBlocking { deleted.update { it.copy(body = null) } }
        val s = runBlocking { ContentSync.firstBody(deleted) }
        assertEquals(null, s.body)
        assertTrue(s.bodyChosenOnce)
        assertFalse(ContentSync.needsFirstBody(s))
    }
}
