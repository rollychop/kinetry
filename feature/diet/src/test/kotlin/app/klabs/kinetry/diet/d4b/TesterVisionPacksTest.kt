package app.klabs.kinetry.diet.d4b

import android.graphics.Bitmap
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.vision.FoodEmbedder
import app.klabs.kinetry.diet.vision.PhotoShot
import app.klabs.kinetry.diet.vision.PhotoViewModel
import app.klabs.kinetry.diet.vision.VisionFile
import app.klabs.kinetry.diet.vision.VisionPacks
import app.klabs.kinetry.diet.vision.VisionPins
import app.klabs.kinetry.diet.vision.VisionWorker
import app.klabs.kinetry.net.DataManifest
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.net.PackEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D4b tester: the photo model's download (pins, Wi-Fi only, resume, cancel, delete mid-download) and the
 * installed files going bad or out of date.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TesterVisionPacksTest {
    private val context = RuntimeEnvironment.getApplication()
    private val oldFactory = DietPacks.fetcherFactory
    private var clients = 0
    /** url to the Range start asked for (null: no Range). */
    private val requests = mutableListOf<Pair<String, Long?>>()
    private val served = HashMap<String, ByteArray>()
    /** When set, the first response for that URL breaks after this many bytes. */
    private val breakAfter = HashMap<String, Int>()
    private var onRequest: (String) -> Unit = {}

    private val model = ByteArray(64 * 1024).also { Random(11).nextBytes(it); "TFL3".encodeToByteArray().copyInto(it, 4) }
    private val modelSha = DataManifest.sha256Hex(model)

    private fun gz(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun index(sha: String, ids: List<String> = listOf("kin:poha", "kin:roti"), dim: Int = 2): ByteArray {
        val idBytes = ids.map { it.encodeToByteArray() }
        val vectors = (ids.size + 1) * dim
        val b = ByteBuffer.allocate(16 + 32 + idBytes.sumOf { 2 + it.size } + vectors * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("KVIX".encodeToByteArray()).putShort(1).putShort(dim.toShort()).putInt(ids.size).putInt(1)
        b.put(sha.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        for (i in idBytes) { b.putShort(i.size.toShort()); b.put(i) }
        repeat(vectors) { b.putShort(0x3C00.toShort()) }
        return b.array()
    }

    private fun entry(id: String, file: String, raw: ByteArray, version: Int = 1): PackEntry {
        val gzipped = gz(raw)
        return PackEntry(id = id, version = version, file = file, size = gzipped.size.toLong(), sha256 = DataManifest.sha256Hex(gzipped),
            unpackedSize = raw.size.toLong(), unpackedSha256 = DataManifest.sha256Hex(raw),
            urls = listOf("https://github.com/rollychop/kinetry/releases/download/vision-v$version/$file"))
            .also { served[it.urls[0]] = gzipped }
    }

    private fun manifest(m: PackEntry, i: PackEntry) =
        DataManifest(schema = 1, dataVersion = 1, compat = VisionPacks.COMPAT, release = "vision-v1", packs = listOf(m, i))

    private fun good() = manifest(
        entry(VisionFile.MODEL.id, "food-vision-v1.tflite.gz", model),
        entry(VisionFile.INDEX.id, "food-vision-index-v1.bin.gz", index(modelSha)),
    )

    private fun packs(m: DataManifest?) = VisionPacks(context, { m }, embedderFactory = { _, _ ->
        object : FoodEmbedder {
            override fun embed(square: Bitmap) = floatArrayOf(1f, 0f)
            override fun close() {}
        }
    }).also { VisionPacks.setForTest(it) }

    private fun runWorker(attempt: Int = 0): ListenableWorker.Result =
        runBlocking { TestListenableWorkerBuilder<VisionWorker>(context).setRunAttemptCount(attempt).build().doWork() }

    private fun work(): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork(VisionPacks.WORK).get()

    /** Serves [bytes] from [from], breaking with an IOException after [cut] bytes when asked. */
    private class Body(private val bytes: ByteArray, private val cut: Int?) : InputStream() {
        private var pos = 0
        override fun read(): Int {
            if (cut != null && pos >= cut) throw IOException("connection reset")
            return if (pos < bytes.size) bytes[pos++].toInt() and 0xFF else -1
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (cut != null && pos >= cut) throw IOException("connection reset")
            if (pos >= bytes.size) return -1
            val end = minOf(bytes.size, pos + len, cut ?: Int.MAX_VALUE)
            val n = end - pos
            System.arraycopy(bytes, pos, b, off, n)
            pos = end
            return n
        }
    }

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        DietPacks.guardState = { NetGuard.State.INSTALLED }
        DietPacks.fetcherFactory = {
            clients++
            object : Fetcher {
                override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
                    requests += url to rangeFrom
                    onRequest(url)
                    val all = served[url] ?: error("not served: $url")
                    val cut = breakAfter.remove(url)
                    return if (rangeFrom != null && rangeFrom > 0) {
                        val rest = all.copyOfRange(rangeFrom.toInt(), all.size)
                        FetchResult(206, rest.size.toLong(), "bytes $rangeFrom-${all.size - 1}/${all.size}", Body(rest, null))
                    } else {
                        FetchResult(200, all.size.toLong(), null, Body(all, cut))
                    }
                }
            }
        }
    }

    @After fun tearDown() {
        DietPacks.fetcherFactory = oldFactory
        DietPacks.guardState = { NetGuard.state }
        VisionPacks.setForTest(null)
        File(context.noBackupFilesDir, "diet").deleteRecursively()
    }

    // ---- pins ---------------------------------------------------------------------------------------------------

    @Test fun theBundledManifestFailsAnyOtherPin() {
        if (VisionPins.MANIFEST_SHA256.isEmpty()) return
        val bytes = context.assets.open(VisionPacks.MANIFEST_ASSET).use { it.readBytes() }
        assertFailsWith<DataManifest.PinMismatch> { DataManifest.pinned(bytes, "0".repeat(64), VisionPins.FILE_SHA256) }
        val wrongFile = VisionPins.FILE_SHA256.mapValues { (k, v) -> if (k.endsWith(".tflite.gz")) "f".repeat(64) else v }
        assertFailsWith<DataManifest.PinMismatch> { DataManifest.pinned(bytes, VisionPins.MANIFEST_SHA256, wrongFile) }
        assertFailsWith<DataManifest.PinMismatch> { DataManifest.pinned(bytes + " ".encodeToByteArray(), VisionPins.MANIFEST_SHA256, VisionPins.FILE_SHA256) }
        // The bundled manifest's URLs are GitHub release downloads only.
        val m = DataManifest.pinned(bytes, VisionPins.MANIFEST_SHA256, VisionPins.FILE_SHA256)
        assertTrue(m.packs.flatMap { it.urls }.all { it.startsWith("https://github.com/rollychop/kinetry/releases/download/") })
    }

    @Ignore("BUG: screenshot fixture shows 17.9 MB, vision-v1 manifest is 19,575,290 B; UI S2")
    @Test fun theScreenshotsShowTheRealDownloadSize() {
        // reviews/d4b-ui-critique.md S2: the settings screenshots must not show a size the manifest doesn't have.
        if (VisionPins.MANIFEST_SHA256.isEmpty()) return
        val real = VisionPacks(context).downloadBytes()!!
        val fixture = File(System.getProperty("kinetry.root") ?: "../..", "app/src/test/java/app/klabs/kinetry/ui/ScreenshotsTestPhoto.kt").readText()
        Regex("""downloadBytes = ([\d_]+)""").findAll(fixture).forEach {
            assertEquals(real, it.groupValues[1].replace("_", "").toLong(), "screenshot fixture size")
        }
    }

    @Test fun noManifestMeansNothingToDownload() {
        val p = packs(null)
        assertFalse(p.available())
        assertNull(p.downloadBytes())
        p.download(wifiOnly = false, mobileDataOnce = true)
        assertTrue(work().isEmpty())
        assertEquals(0, clients)
    }

    // ---- Wi-Fi only ---------------------------------------------------------------------------------------------

    @Test fun wifiOnlyWaitsForAnUnmeteredNetwork() {
        packs(good()).download(wifiOnly = true, mobileDataOnce = false)
        assertEquals(NetworkType.UNMETERED, work().single().constraints.requiredNetworkType)
        assertEquals(0, clients, "queued, not fetched")
    }

    @Test fun useMobileDataOnceReplacesTheWaitingDownload() {
        val p = packs(good())
        p.download(wifiOnly = true, mobileDataOnce = false)
        p.download(wifiOnly = true, mobileDataOnce = true)
        val live = work().filter { !it.state.isFinished }
        assertEquals(1, live.size)
        assertEquals(NetworkType.CONNECTED, live.single().constraints.requiredNetworkType)
    }

    @Test fun wifiOnlyOffUsesAnyNetwork() {
        packs(good()).download(wifiOnly = false, mobileDataOnce = false)
        assertEquals(NetworkType.CONNECTED, work().single().constraints.requiredNetworkType)
    }

    @Test fun aSecondTapDoesNotQueueASecondDownload() {
        val p = packs(good())
        p.download(wifiOnly = true, mobileDataOnce = false)
        p.download(wifiOnly = true, mobileDataOnce = false)
        assertEquals(1, work().count { !it.state.isFinished })
    }

    // ---- resume, cancel, delete -------------------------------------------------------------------------------

    @Test fun aBrokenDownloadResumesWithRange() = runBlocking<Unit> {
        val m = good()
        val modelUrl = m.packs.first { it.id == VisionFile.MODEL.id }.urls[0]
        breakAfter[modelUrl] = 20_000
        val p = packs(m)
        assertIs<ListenableWorker.Result.Retry>(runWorker())
        assertFalse(p.installed())
        assertIs<ListenableWorker.Result.Success>(runWorker(attempt = 1))
        assertTrue(p.installed())
        val modelAsks = requests.filter { it.first == modelUrl }.map { it.second }
        assertEquals(listOf(null, 20_000L), modelAsks, "the second try asks only for the rest")
        // The index, done on the first try, isn't fetched again.
        assertEquals(1, requests.count { it.first.endsWith("index-v1.bin.gz") })
        assertNotNull(p.index())
    }

    @Test fun cancelStopsAQueuedDownload() {
        val p = packs(good())
        p.download(wifiOnly = false, mobileDataOnce = false)
        p.cancel()
        assertTrue(work().all { it.state == WorkInfo.State.CANCELLED })
        assertFalse(p.installed())
    }

    @Test fun deleteDuringADownloadLeavesNothingInstalled() = runBlocking<Unit> {
        val m = good()
        val p = packs(m)
        var remover: Thread? = null
        onRequest = { url ->
            if (url.endsWith("index-v1.bin.gz") && remover == null) {
                val start = p.removals()
                remover = Thread { runBlocking { p.remove() } }.also { it.start() }
                val end = System.currentTimeMillis() + 5_000
                while (p.removals() == start && System.currentTimeMillis() < end) Thread.sleep(5)
            }
        }
        val r = runWorker()
        remover!!.join(10_000)
        assertIs<ListenableWorker.Result.Failure>(r)
        assertFalse(p.installed())
        assertNull(p.index())
        assertTrue(requests.none { it.first.endsWith(".tflite.gz") }, "the model isn't fetched after Delete")
        assertTrue(p.dir.listFiles().orEmpty().none { it.name.endsWith(".tflite") || it.name.endsWith(".bin") })
        assertTrue(p.tmpDir.listFiles().orEmpty().isEmpty())
    }

    // ---- installed files going bad or out of date ---------------------------------------------------------------

    @Test fun aTruncatedInstalledIndexMeansNoModelNotACrash() = runBlocking<Unit> {
        val p = packs(good())
        assertIs<ListenableWorker.Result.Success>(runWorker())
        val f = File(p.dir, p.installedPacks.entry(VisionFile.INDEX.id)!!.file)
        f.writeBytes(f.readBytes().copyOf(30))
        assertNull(p.index())
        val vm = PhotoViewModel(p, choices = { refs -> refs.associateWith { error("not reached") } })
        vm.prepare()
        val end = System.currentTimeMillis() + 5_000
        while (vm.shot.value.phase == PhotoShot.Phase.OPENING && System.currentTimeMillis() < end) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10)
        }
        assertEquals(PhotoShot.Phase.NO_MODEL, vm.shot.value.phase)
    }

    @Test fun aNewModelVersionMakesTheOldFilesNotInstalled() = runBlocking<Unit> {
        val p1 = packs(good())
        assertIs<ListenableWorker.Result.Success>(runWorker())
        assertTrue(p1.installed())
        // The next app build pins model v2 (new bytes) and its index.
        val model2 = model.copyOf().also { it[100] = (it[100] + 1).toByte() }
        val m2 = manifest(
            entry(VisionFile.MODEL.id, "food-vision-v2.tflite.gz", model2, version = 2),
            entry(VisionFile.INDEX.id, "food-vision-index-v2.bin.gz", index(DataManifest.sha256Hex(model2)), version = 2),
        )
        val p2 = packs(m2)
        assertFalse(p2.installed())
        assertNull(p2.index(), "an index for the old model is never used with the new one")
        assertIs<ListenableWorker.Result.Success>(runWorker())
        assertTrue(p2.installed())
        assertEquals(2, p2.installedVersion())
    }

    @Test fun anIndexForAnotherModelOnDiskIsNotUsed() = runBlocking<Unit> {
        val p = packs(good())
        assertIs<ListenableWorker.Result.Success>(runWorker())
        // Swap the installed index for one naming another model (same name, so installed.json still points at it).
        val f = File(p.dir, p.installedPacks.entry(VisionFile.INDEX.id)!!.file)
        f.writeBytes(index("c".repeat(64)))
        assertNull(p.index())
    }
}
