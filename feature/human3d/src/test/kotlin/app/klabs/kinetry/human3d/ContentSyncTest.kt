package app.klabs.kinetry.human3d

import android.content.Context
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.klabs.kinetry.core.packs.ContentIndexStore
import app.klabs.kinetry.core.packs.ContentSyncState
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.NetGuard
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * P1 automatic downloads ([ContentSync], [Human3dPacks.ensureAuto], [Human3dPacks.gc]): one index fetch a day at most,
 * only changed files download, a failed download keeps the old file and the old index, the daily budget, auto off and
 * no key make no request, Wi-Fi only and Data Saver wait for Wi-Fi, unused files are deleted. A fake fetcher counts
 * every request; the signing key is made inside the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContentSyncTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val root = File(System.getProperty("kinetry.root") ?: "../..")
    private val packDir = File(root, "build/h3d-test")
    private val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val requests = ArrayList<String>()
    /** The served index (null: 404). */
    private var index: ByteArray? = null
    /** Runs while the index is being fetched (a Delete in the middle of a check). */
    private var onIndex: (suspend () -> Unit)? = null
    private val url = "https://github.com/rollychop/kinetry/releases/download/content-index/index.json"
    private val t0 = 1_800_000_000_000L
    private lateinit var store: ContentIndexStore
    private lateinit var packs: Human3dPacks
    private lateinit var state: ContentSyncState

    private val fetcher = object : Fetcher {
        override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
            synchronized(requests) { requests += url }
            if (url == this@ContentSyncTest.url) onIndex?.invoke()
            val bytes = if (url == this@ContentSyncTest.url) index else File(packDir, url.substringAfterLast('/')).takeIf { it.isFile }?.readBytes()
            bytes ?: return FetchResult(404, 0, null, ByteArrayInputStream(ByteArray(0)))
            return FetchResult(200, bytes.size.toLong(), null, ByteArrayInputStream(bytes))
        }
    }

    private val payload: ByteArray get() = File(root, "tools/content/index-payload.json").readBytes()
    private val bundledSeq: Long get() = store.bundledIndex!!.seq

    @Before fun setUp() {
        Human3dPacks.guardState = { NetGuard.State.INSTALLED }
        Human3dPacks.fetcherFactory = { fetcher }
        Human3dPacks.dataSaver = { false }
        store = ContentIndexStore(File(context.noBackupFilesDir, "content-sync-${System.nanoTime()}"), payload, mapOf("k1" to keys.public), setOf("stable"), ContentIndexes.appVersion(context))
        packs = Human3dPacks(context, { store.human3d() }, { store.muscles() })
        packs.dir.deleteRecursively(); packs.tmpDir.deleteRecursively()
        state = ContentSyncState(File(context.noBackupFilesDir, "sync-${System.nanoTime()}"))
    }

    @After fun tearDown() {
        Human3dPacks.guardState = { NetGuard.state }
        Human3dPacks.dataSaver = { false }
        packs.dir.deleteRecursively()
    }

    private fun envelope(p: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(keys.private); update(p); sign() }
        val b = Base64.getEncoder()
        return """{"v":1,"kid":"k1","alg":"ES256","payload":"${b.encodeToString(p)}","sig":"${b.encodeToString(sig)}"}""".toByteArray()
    }

    private fun bent(seq: Long, edit: (MutableMap<String, JsonElement>) -> Unit = {}): ByteArray {
        val m = (Json.parseToJsonElement(payload.decodeToString()) as JsonObject).toMutableMap()
        m["seq"] = JsonPrimitive(seq)
        edit(m)
        return JsonObject(m).toString().toByteArray()
    }

    /** The bundled payload with the light's pin set to [sha] (the same file name and size). */
    private fun withProbeSha(seq: Long, sha: String) = bent(seq) { m ->
        val sec = ((m["human3d"] as JsonArray)[0] as JsonObject).toMutableMap()
        val probe = (sec["probe"] as JsonObject).toMutableMap()
        probe["sha256"] = JsonPrimitive(sha)
        sec["probe"] = JsonObject(probe)
        m["human3d"] = JsonArray(listOf(JsonObject(sec)))
    }

    private fun sync(manual: Boolean = false, now: Long = t0) =
        runBlocking { ContentSync.check(url, fetcher, store, packs, state, manual) { now } }

    private fun needProbe() {
        val ok = File(packDir, "studio-probe.kprb").isFile
        if (System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "test packs missing in $packDir" }
        assumeTrue(ok)
    }

    /** Records a file as installed under [id] (any bytes: gc and the lookups read only installed.json and sizes). */
    private fun plant(id: String, sha: String, name: String = "$id.bin", bytes: ByteArray = ByteArray(16) { 7 }) {
        packs.dir.mkdirs()
        File(packs.dir, name).writeBytes(bytes)
        packs.installedPacks.put(InstalledPacks.Entry(id, 5, name, bytes.size.toLong(), sha), 0)
        packs.invalidate()
    }

    private fun plantCurrent(e: app.klabs.kinetry.net.PackEntry, legacy: Boolean = false) =
        plant(if (legacy) Human3dPacks.baseId(e.id) else e.id, e.sha256, e.file)

    // ---- when it checks ----

    @Test fun noKeyInThisBuildNeverFetchesTheIndex() {
        val noKey = ContentIndexStore(File(context.noBackupFilesDir, "nokey-${System.nanoTime()}"), payload, emptyMap(), setOf("stable"), 1)
        assertFalse(noKey.canUpdate)
        assertFalse(ContentSync.shouldCheck(Human3dSettings(body = Body.FEMALE), noKey.canUpdate, state, t0, manual = false))
        assertFalse("not even Check now", ContentSync.shouldCheck(Human3dSettings(body = Body.FEMALE), noKey.canUpdate, state, t0, manual = true))
    }

    @Test fun autoOffMakesNoAutomaticRequestAndQueuesNothing() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val off = Human3dSettings(body = Body.FEMALE, autoDownload = false)
        assertFalse(ContentSync.shouldCheck(off, true, state, t0, manual = false))
        packs.ensureAuto(off, manual = false, now = t0)
        assertTrue(WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK).get().isEmpty())
        assertTrue(WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK_MUSCLES).get().isEmpty())
        assertEquals(emptyList<String>(), requests)
        // Check now still works with automatic downloads off (a tap)
        assertTrue(ContentSync.shouldCheck(off, true, state, t0, manual = true))
    }

    @Test fun noBodyChosenYetDownloadsNothingBig() {
        // D2: the first body downloads only after the first 3D open picks it
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        packs.ensureAuto(Human3dSettings(), manual = false, now = t0)
        assertTrue(WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK).get().isEmpty())
    }

    @Test fun theIndexIsCheckedAtMostOnceADay() {
        index = envelope(payload) // the bundled seq: nothing newer
        val s = Human3dSettings(body = Body.FEMALE)
        assertTrue(ContentSync.shouldCheck(s, true, state, t0, false))
        assertEquals(ContentSync.Outcome.Same, sync(now = t0))
        assertEquals(listOf(url), requests)
        for (h in listOf(1L, 6L, 23L)) assertFalse("$h h later", ContentSync.shouldCheck(s, true, state, t0 + h * 3_600_000L, false))
        assertTrue(ContentSync.shouldCheck(s, true, state, t0 + 24 * 3_600_000L, false))
    }

    @Test fun aMissingIndexBacksOffAndChangesNothing() {
        index = null
        assertTrue(sync() is ContentSync.Outcome.Failed)
        assertEquals(1, state.read().failures)
        assertEquals(bundledSeq, store.current()!!.seq)
        assertFalse(ContentSync.shouldCheck(Human3dSettings(), true, state, t0 + 30 * 60_000L, false))
        assertTrue(ContentSync.shouldCheck(Human3dSettings(), true, state, t0 + 60 * 60_000L, false))
    }

    @Test fun anOversizeIndexIsRefusedUnread() {
        index = ByteArray(600 * 1024) { '{'.code.toByte() }
        val o = sync()
        assertTrue("$o", o is ContentSync.Outcome.Failed && o.reason.contains("too big"))
    }

    // ---- what it downloads ----

    @Test fun onlyTheChangedFileDownloadsThenTheIndexIsCommittedAndTheOldFileDeleted() {
        needProbe()
        // an older light is on the phone (some other SHA); the new index pins today's light
        plant(Human3dPacks.PROBE_ID, "0".repeat(64), "old-probe.kprb")
        val probe = packs.probeEntry()!!
        assertNull(packs.installedFile(probe, fresh = true))
        index = envelope(bent(bundledSeq + 1))
        val o = sync()
        assertEquals(ContentSync.Outcome.Updated(bundledSeq + 1, 1), o)
        assertEquals("the index, then only the light (no body or muscles: none on the phone)", listOf(url, probe.urls.first()), requests)
        assertEquals(bundledSeq + 1, store.current()!!.seq)
        assertNotNull(packs.installedFile(packs.probeEntry(), fresh = true))
        // gc: the superseded light goes, the new one stays
        runBlocking { packs.gc(Human3dSettings(body = Body.FEMALE)) }
        assertFalse(File(packs.dir, "old-probe.kprb").exists())
        assertNotNull(packs.installedFile(packs.probeEntry(), fresh = true))
        // the same index again: one request, nothing downloaded
        requests.clear()
        assertEquals(ContentSync.Outcome.Same, sync(now = t0 + 25 * 3_600_000L))
        assertEquals(listOf(url), requests)
    }

    /** Fix round 1 (C-S3): Delete while a check runs: the check installs nothing and commits nothing. */
    @Test fun aDeleteDuringACheckInstallsNothing() {
        needProbe()
        plant(Human3dPacks.PROBE_ID, "0".repeat(64), "old-probe.kprb")
        index = envelope(bent(bundledSeq + 1))
        onIndex = { packs.remove() }
        val o = sync()
        assertEquals(ContentSync.Outcome.Failed("removed"), o)
        assertEquals("only the index was fetched", listOf(url), requests)
        assertTrue("nothing came back after Delete", packs.installedPacks.entries().none { it.id.startsWith("h3d-") })
        assertEquals("the index in use stays", bundledSeq, store.current()!!.seq)
    }

    @Test fun aFailedDownloadKeepsTheOldFileAndTheOldIndex() {
        needProbe()
        val probe = packs.probeEntry()!!
        plantCurrent(probe)
        val before = File(packs.dir, probe.file).readBytes()
        // the new index names a light whose bytes won't match: the download fails its hash
        index = envelope(withProbeSha(bundledSeq + 1, "ab".repeat(32)))
        val o = sync()
        assertTrue("$o", o is ContentSync.Outcome.Failed)
        assertEquals(listOf(url, probe.urls.first()), requests)
        assertEquals("the index in use stays", bundledSeq, store.current()!!.seq)
        assertEquals(bundledSeq, store.floor())
        assertNotNull("the old light is still installed and in use", packs.installedFile(packs.probeEntry(), fresh = true))
        assertTrue(before.contentEquals(File(packs.dir, probe.file).readBytes()))
        assertEquals(1, state.read().failures)
        assertTrue("nothing left in tmp", packs.tmpDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test fun aRefusedIndexChangesNothing() {
        val wrong = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val p = bent(bundledSeq + 1)
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(wrong.private); update(p); sign() }
        val b = Base64.getEncoder()
        index = """{"v":1,"kid":"k1","alg":"ES256","payload":"${b.encodeToString(p)}","sig":"${b.encodeToString(sig)}"}""".toByteArray()
        assertTrue(sync() is ContentSync.Outcome.Failed)
        assertEquals(listOf(url), requests)
        assertEquals(bundledSeq, store.current()!!.seq)
    }

    @Test fun automaticDownloadsStayInsideTheDailyBudgetButCheckNowDoesNot() {
        needProbe()
        plant(Human3dPacks.PROBE_ID, "0".repeat(64), "old-probe.kprb")
        state.spend(ContentSyncState.BUDGET_BYTES, t0)
        index = envelope(bent(bundledSeq + 1))
        val o = sync()
        assertTrue("$o", o is ContentSync.Outcome.Failed && o.reason == "budget")
        assertEquals("no file fetched over the budget", listOf(url), requests)
        assertEquals(bundledSeq, store.current()!!.seq)
        assertTrue(sync(manual = true, now = t0 + 60_000) is ContentSync.Outcome.Updated)
    }

    @Test fun aFileInstalledBeforeP1IsFoundUnderItsPlainId() {
        val probe = packs.probeEntry()!!
        assertEquals(Human3dPacks.PROBE_ID + "-" + probe.sha256.take(12), probe.id)
        assertTrue(probe.file.startsWith(probe.sha256.take(12) + "-"))
        plantCurrent(probe, legacy = true)
        assertNotNull(packs.installedFile(probe, fresh = true))
        assertTrue(packs.hasAnyVersion(probe))
        assertEquals("h3d-body-f", Human3dPacks.baseId(packs.bodyEntry(Body.FEMALE)!!.id))
    }

    // ---- what it deletes ----

    @Test fun gcDeletesTheOtherBodyOnlyOnceTheChosenOneIsIn() {
        val f = packs.bodyEntry(Body.FEMALE)!!
        val m = packs.bodyEntry(Body.MALE)!!
        val fm = packs.musclesEntry(Body.FEMALE)!!
        plantCurrent(packs.probeEntry()!!)
        plantCurrent(f); plantCurrent(fm)
        File(packs.dir, "stray.bin").writeBytes(ByteArray(3))
        val male = Human3dSettings(body = Body.MALE)
        // the male body isn't in yet: the female one keeps working
        runBlocking { packs.gc(male) }
        assertNotNull(packs.installedFile(f, fresh = true))
        assertNotNull(packs.installedFile(fm, fresh = true))
        assertFalse("a file no entry names is deleted", File(packs.dir, "stray.bin").exists())
        assertTrue(File(packs.dir, InstalledPacks.FILE).isFile)
        // R-B1: a body is in with its body pack and the light; its moves come one by one, so once the male body is in the
        // female body, its muscles and its moves go; the light and the shared dumbbell stay
        val fMoves = packs.moveEntries(Body.FEMALE)
        fMoves.forEach { plantCurrent(it) }
        plantCurrent(m)
        runBlocking { packs.gc(male) }
        assertTrue(packs.installed(Body.MALE))
        assertTrue("the male moves still to come", packs.movesMissingBytes(Body.MALE) > 0)
        assertNull(packs.installedFile(fMoves.first { it.id.startsWith("h3d-move-") }, fresh = true))
        assertNotNull(packs.installedFile(packs.moveEntries(Body.MALE).first { it.id.startsWith("h3d-prop-") }, fresh = true))
        assertNull(packs.installedFile(f, fresh = true))
        assertNull(packs.installedFile(fm, fresh = true))
        assertFalse(File(packs.dir, f.file).exists())
        assertNotNull(packs.installedFile(m, fresh = true))
        assertNotNull(packs.installedFile(packs.probeEntry(), fresh = true))
        // the male moves, once in, stay
        packs.moveEntries(Body.MALE).forEach { plantCurrent(it) }
        runBlocking { packs.gc(male) }
        assertEquals(0L, packs.movesMissingBytes(Body.MALE))
    }

    @Test fun gcWithNoBodyChosenDeletesNothing() {
        plant(Human3dPacks.PROBE_ID, "0".repeat(64), "old-probe.kprb")
        runBlocking { packs.gc(Human3dSettings()) }
        assertTrue(File(packs.dir, "old-probe.kprb").exists())
    }

    // ---- which network ----

    @Test fun wifiOnlyAndDataSaverWaitForWifi() {
        fun net(wifi: Boolean, saver: Boolean, once: Boolean, auto: Boolean = true) = Human3dPacks.constraints(wifi, saver, once, auto).requiredNetworkType
        assertEquals(NetworkType.CONNECTED, net(wifi = false, saver = false, once = false))
        assertEquals(NetworkType.UNMETERED, net(wifi = true, saver = false, once = false))
        assertEquals(NetworkType.UNMETERED, net(wifi = false, saver = true, once = false))
        assertEquals("Use mobile data this time", NetworkType.CONNECTED, net(wifi = true, saver = true, once = true))
        assertTrue(Human3dPacks.constraints(false, false, false, auto = true).requiresBatteryNotLow())
        assertFalse(Human3dPacks.constraints(false, false, false, auto = false).requiresBatteryNotLow())
        assertTrue(Human3dPacks.constraints(false, false, false, auto = false).requiresStorageNotLow())
    }

    @Test fun theAutomaticSetQueuesTheChosenBodyUnderDataSaverForWifi() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        Human3dPacks.dataSaver = { true }
        Human3dPacks.setSyncStateForTest(state)
        try {
            packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = false, now = t0)
            val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK).get()
            assertEquals(1, infos.size)
            assertEquals(NetworkType.UNMETERED, infos.single().constraints.requiredNetworkType)
            assertTrue(infos.single().tags.contains(Human3dPacks.TAG_BODY + Body.FEMALE.name))
            // a second app open doesn't queue it twice
            packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = false, now = t0 + 1000)
            assertEquals(1, WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK).get().size)
            // the card says Data Saver is why (Wi-Fi only is off)
            val t = tileFor(Human3dSettings(body = Body.FEMALE), null, true, false, true, { false }, { 1L },
                H3dProgress(H3dProgress.State.WAITING, wait = H3dWait.WIFI, body = Body.FEMALE), dataSaver = true)
            assertTrue((t as H3dTile.Waiting).dataSaver)
            assertEquals(requests, emptyList<String>())
        } finally {
            Human3dPacks.setSyncStateForTest(null)
        }
    }

    @Test fun overTheBudgetTheAutomaticSetWaitsForTheNextDay() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        Human3dPacks.setSyncStateForTest(state)
        try {
            state.spend(ContentSyncState.BUDGET_BYTES, t0)
            packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = false, now = t0 + 1000)
            assertTrue(WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK).get().isEmpty())
            // a tap (Try again) isn't held by the budget
            packs.ensureAuto(Human3dSettings(body = Body.FEMALE), manual = true, now = t0 + 2000)
            assertEquals(1, WorkManager.getInstance(context).getWorkInfosForUniqueWork(Human3dPacks.WORK).get().size)
        } finally {
            Human3dPacks.setSyncStateForTest(null)
        }
    }

    @Test fun fetchCappedReadsOnly200() {
        val f404 = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?) = FetchResult(404, 0, null, ByteArrayInputStream(ByteArray(0)))
        }
        val e = runCatching { runBlocking { ContentSync.fetchCapped(f404, url) } }.exceptionOrNull()
        assertTrue("$e", e is IOException)
    }
}
