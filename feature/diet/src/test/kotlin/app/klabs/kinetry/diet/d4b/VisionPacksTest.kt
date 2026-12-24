package app.klabs.kinetry.diet.d4b

import android.graphics.Bitmap
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.vision.FoodEmbedder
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The photo model's files (docs/diet-plan.md §7, §9): pinned manifest, download only on a tap, index and model
 * checked against their hashes and each other, installed under noBackupFilesDir, removed on Delete.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VisionPacksTest {
    private val context = RuntimeEnvironment.getApplication()
    private val oldFactory = DietPacks.fetcherFactory
    private var clients = 0
    private val requests = mutableListOf<String>()
    private val served = HashMap<String, ByteArray>()

    private val model = ByteArray(4096).also { Random(7).nextBytes(it); "TFL3".encodeToByteArray().copyInto(it, 4) }
    private val modelSha = DataManifest.sha256Hex(model)

    private fun gz(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    /** The same layout tools/diet-data/vision/index_file.py writes. */
    private fun index(sha: String, ids: List<String> = listOf("kin:poha", "kin:roti"), dim: Int = 2): ByteArray {
        val idBytes = ids.map { it.encodeToByteArray() }
        val vectors = (ids.size + 1) * dim
        val b = ByteBuffer.allocate(16 + 32 + idBytes.sumOf { 2 + it.size } + vectors * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("KVIX".encodeToByteArray()).putShort(1).putShort(dim.toShort()).putInt(ids.size).putInt(1)
        b.put(sha.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        for (i in idBytes) { b.putShort(i.size.toShort()); b.put(i) }
        repeat(ids.size + 1) { b.putShort(0x3C00.toShort()); repeat(dim - 1) { b.putShort(0) } } // unit rows (1, 0, …): the reader refuses non-unit rows
        return b.array()
    }

    private fun entry(id: String, file: String, raw: ByteArray, gzipped: ByteArray = gz(raw), sha: String = DataManifest.sha256Hex(gzipped)) =
        PackEntry(id = id, version = 1, file = file, size = gzipped.size.toLong(), sha256 = sha, unpackedSize = raw.size.toLong(),
            unpackedSha256 = DataManifest.sha256Hex(raw), urls = listOf("https://github.com/rollychop/kinetry/releases/download/vision-v1/$file"))
            .also { served[it.urls[0]] = gzipped }

    private fun manifest(m: PackEntry, i: PackEntry) = DataManifest(schema = 1, dataVersion = 1, compat = VisionPacks.COMPAT, release = "vision-v1", packs = listOf(m, i))

    private fun goodManifest(indexBytes: ByteArray = index(modelSha)) = manifest(
        entry(VisionFile.MODEL.id, "food-vision-v1.tflite.gz", model),
        entry(VisionFile.INDEX.id, "food-vision-index-v1.bin.gz", indexBytes),
    )

    private val opened = mutableListOf<File>()

    private fun packs(m: DataManifest?) = VisionPacks(context, { m }, embedderFactory = { _, f ->
        opened += f
        object : FoodEmbedder {
            override fun embed(square: Bitmap) = floatArrayOf(1f, 0f)
            override fun close() {}
        }
    }).also { VisionPacks.setForTest(it) }

    private fun runWorker(attempt: Int = 0): ListenableWorker.Result =
        runBlocking { TestListenableWorkerBuilder<VisionWorker>(context).setRunAttemptCount(attempt).build().doWork() }

    private fun work(): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork(VisionPacks.WORK).get()

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        DietPacks.guardState = { NetGuard.State.INSTALLED }
        DietPacks.fetcherFactory = {
            clients++
            object : Fetcher {
                override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
                    requests += url
                    val body = served[url] ?: error("not served: $url")
                    return FetchResult(200, body.size.toLong(), null, body.inputStream())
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

    @Test fun aBuildWithNoPinnedModelCanDownloadNothing() {
        // A build made before any vision release (no manifest pinned): "not available", and no work at all.
        val p = packs(null)
        assertFalse(p.available())
        assertNull(p.downloadBytes())
        assertFalse(p.installed())
        p.download(wifiOnly = true, mobileDataOnce = false)
        assertTrue(work().isEmpty(), "no work without a pinned model")
        assertEquals(0, clients)
    }

    @Test fun aNewIndexAloneDoesNotDownloadTheModelAgain() = runBlocking {
        // Plan §11 D4 acceptance 2: vision-v2 keeps v1's model entry (same file, hash and URL) and adds a new index.
        val v1 = goodManifest()
        packs(v1)
        assertIs<ListenableWorker.Result.Success>(runWorker())
        requests.clear()
        val idx2 = index(modelSha, ids = listOf("kin:poha", "kin:roti", "kin:upma"))
        val index2 = entry(VisionFile.INDEX.id, "food-vision-index-v2.bin.gz", idx2).copy(version = 2)
        val p2 = packs(DataManifest(schema = 1, dataVersion = 2, compat = VisionPacks.COMPAT, release = "vision-v2", packs = listOf(v1.packs[0], index2)))
        assertFalse(p2.installed(), "the new index isn't on the phone yet")
        assertIs<ListenableWorker.Result.Success>(runWorker())
        assertEquals(listOf("food-vision-index-v2.bin.gz"), requests.map { it.substringAfterLast('/') }, "only the index")
        assertTrue(p2.installed())
        assertEquals(listOf("kin:poha", "kin:roti", "kin:upma"), assertNotNull(p2.index()).ids)
        // Even a renumbered model entry with the same bytes is not fetched again.
        requests.clear()
        val p3 = packs(DataManifest(schema = 1, dataVersion = 3, compat = VisionPacks.COMPAT, release = "vision-v3", packs = listOf(v1.packs[0].copy(version = 3), index2)))
        assertTrue(p3.installed())
        assertIs<ListenableWorker.Result.Success>(runWorker())
        assertTrue(requests.isEmpty())
    }

    @Test fun theFoodEmbedderKeepsItsMappedModelAsAField() {
        // reviews/d4b-code-review.md F1: MediaPipe keeps only a raw pointer to the mapped model; the Java buffer must
        // stay reachable while the embedder is open, or GC unmaps it under the running model.
        val fields = app.klabs.kinetry.diet.vision.MediaPipeFoodEmbedder::class.java.declaredFields
        assertTrue(fields.any { java.nio.ByteBuffer::class.java.isAssignableFrom(it.type) }, fields.joinToString { "${it.name}: ${it.type}" })
    }

    @Test fun pinnedManifestMustMatch() {
        if (VisionPins.MANIFEST_SHA256.isEmpty()) return
        assertNotNull(VisionPacks.bundledManifest(context), "the bundled vision manifest matches VisionPins")
    }

    @Test fun downloadsIndexThenModelAndInstalls() = runBlocking {
        val p = packs(goodManifest())
        assertTrue(p.available())
        assertEquals(goodManifest().packs.sumOf { it.size }, p.downloadBytes())
        assertIs<ListenableWorker.Result.Success>(runWorker())
        assertEquals(listOf("food-vision-index-v1.bin.gz", "food-vision-v1.tflite.gz"), requests.map { it.substringAfterLast('/') })
        assertTrue(p.installed())
        assertEquals(1, p.installedVersion())
        val idx = assertNotNull(p.index())
        assertEquals(listOf("kin:poha", "kin:roti"), idx.ids)
        p.openEmbedder().close()
        assertContentEquals(model, opened.single().readBytes())
        assertTrue(opened.single().path.startsWith(context.noBackupFilesDir.path), "never in backed-up storage")
        // A second run finds both installed and downloads nothing.
        requests.clear()
        assertIs<ListenableWorker.Result.Success>(runWorker())
        assertTrue(requests.isEmpty())
    }

    @Test fun aWrongHashInstallsNothing() {
        val bad = gz(model).also { it[it.size - 9] = (it[it.size - 9] + 1).toByte() }
        val m = manifest(
            entry(VisionFile.MODEL.id, "food-vision-v1.tflite.gz", model, gzipped = bad, sha = DataManifest.sha256Hex(gz(model))),
            entry(VisionFile.INDEX.id, "food-vision-index-v1.bin.gz", index(modelSha)),
        )
        val p = packs(m)
        val r = runWorker(attempt = 1)
        assertIs<ListenableWorker.Result.Failure>(r)
        assertFalse(p.installed())
        assertTrue(p.tmpDir.listFiles().orEmpty().isEmpty(), "a bad file leaves nothing behind")
    }

    @Test fun anIndexForAnotherModelIsRefused() {
        val p = packs(goodManifest(index("b".repeat(64))))
        assertIs<ListenableWorker.Result.Failure>(runWorker(attempt = 1))
        assertFalse(p.installed())
    }

    @Test fun aModelThatIsNotTfliteIsRefused() {
        val notModel = ByteArray(64) { 1 }
        val m = manifest(
            entry(VisionFile.MODEL.id, "food-vision-v1.tflite.gz", notModel),
            entry(VisionFile.INDEX.id, "food-vision-index-v1.bin.gz", index(DataManifest.sha256Hex(notModel))),
        )
        val p = packs(m)
        assertIs<ListenableWorker.Result.Failure>(runWorker(attempt = 1))
        assertFalse(p.installed())
    }

    @Test fun deleteRemovesEverything() = runBlocking {
        val p = packs(goodManifest())
        runWorker()
        assertTrue(p.installed())
        p.remove()
        assertFalse(p.installed())
        assertNull(p.index())
        assertTrue(p.dir.listFiles().orEmpty().none { it.name.endsWith(".tflite") || it.name.endsWith(".bin") })
    }

    @Test fun nothingTouchesTheNetworkBeforeTheTapAndOffMeansNoWork() = runBlocking {
        val p = packs(goodManifest())
        // Reading every state the screens read, and opening the photo view model, makes no client and no work.
        p.available(); p.downloadBytes(); p.installed(); p.installedBytes(); p.index()
        val vm = PhotoViewModel(p, choices = { emptyMap() })
        vm.prepare()
        assertEquals(0, clients)
        assertTrue(requests.isEmpty())
        assertTrue(work().isEmpty(), "no model work before the Download tap")
        // The tap queues exactly one download; switching off (cancel) stops it.
        p.download(wifiOnly = true, mobileDataOnce = false)
        assertEquals(1, work().size)
        p.cancel()
        assertTrue(work().all { it.state == WorkInfo.State.CANCELLED || it.state.isFinished })
    }
}
