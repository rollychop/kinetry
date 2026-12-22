package app.klabs.kinetry.diet

import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.data.pack.PackWorker
import app.klabs.kinetry.diet.data.search.FoodSearch
import app.klabs.kinetry.net.AllowedHosts
import app.klabs.kinetry.net.DataManifest
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.net.PackEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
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
import java.util.zip.GZIPOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Tester (D1): PackWorker's outcome for each failure (retry, failure and its error text, nothing installed),
 * resume across worker runs, and DietPacks' enqueue rules (Wi-Fi only, unique work, cancel). No network:
 * the fetcher is a fake and enqueued work never meets its constraints in the test WorkManager.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PackWorkerEdgeTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Fixtures.bytes("fixture-base.db")
    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
    private val gz = gzip(db)
    private val url = "https://github.com/rollychop/kinetry/releases/download/data-v1/food-base-v1-s1.db.gz"
    private val ranges = mutableListOf<Long?>()

    private fun manifest(file: ByteArray = gz, unpacked: ByteArray = db) =
        DataManifest(schema = 1, dataVersion = 1, compat = BuildConfig.DIET_DATA_COMPAT, packs = listOf(PackEntry(
            id = "food-base", version = 1, file = "food-base-v1-s1.db.gz", size = file.size.toLong(), sha256 = DataManifest.sha256Hex(file),
            unpackedSize = unpacked.size.toLong(), unpackedSha256 = DataManifest.sha256Hex(unpacked), roomSchemaVersion = 1,
            roomIdentityHash = PackKind.FOOD_BASE.identityHash, urls = listOf(url),
        )))

    /** Serves [file]; cuts the body after [cutAt] bytes of the file when set; ignores Range when [ignoreRange]. */
    private fun fetcher(file: ByteArray, cutAt: Int? = null, ignoreRange: Boolean = false) = object : Fetcher {
        override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
            ranges += rangeFrom
            val from = if (rangeFrom != null && !ignoreRange) rangeFrom.toInt() else 0
            val body = file.copyOfRange(from, file.size)
            val stream = object : InputStream() {
                var pos = from
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (cutAt != null && pos >= cutAt) throw IOException("reset")
                    if (pos >= file.size) return -1
                    val n = minOf(len, file.size - pos, if (cutAt != null) cutAt - pos else Int.MAX_VALUE)
                    System.arraycopy(file, pos, b, off, n); pos += n; return n
                }
            }
            return FetchResult(if (from > 0) 206 else 200, body.size.toLong(), if (from > 0) "bytes $from-${file.size - 1}/${file.size}" else null, stream)
        }
    }

    private fun run(m: DataManifest?, f: Fetcher, attempt: Int = 0, id: String = PackKind.FOOD_BASE.id): ListenableWorker.Result {
        val packs = if (m == null) Fixtures.managerWithoutManifest(context) else Fixtures.managerWith(context, m)
        DietPacks.setManagerForTest(packs)
        DietPacks.guardState = { NetGuard.State.INSTALLED }
        DietPacks.fetcherFactory = { f }
        val w = TestListenableWorkerBuilder<PackWorker>(context).setInputData(workDataOf(PackWorker.KEY_ID to id)).setRunAttemptCount(attempt).build()
        return runBlocking { w.doWork() }
    }

    private val tmp get() = File(context.noBackupFilesDir, "diet/tmp")
    private val part get() = File(tmp, "food-base-v1-s1.db.gz.part")
    private fun installed() = DietPacks.manager(context).isInstalled(PackKind.FOOD_BASE)
    private fun error(r: ListenableWorker.Result) = (r as ListenableWorker.Result.Failure).outputData.getString(PackWorker.KEY_ERROR).orEmpty()

    @After
    fun reset() = runBlocking {
        DietPacks.manager(context).close(PackKind.FOOD_BASE)
        DietPacks.setManagerForTest(null)
        DietPacks.guardState = { NetGuard.state }
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    @Test
    fun aCutConnectionRetriesAndTheNextRunResumes() {
        val cut = gz.size / 3
        assertIs<ListenableWorker.Result.Retry>(run(manifest(), fetcher(gz, cutAt = cut)))
        assertEquals(cut.toLong(), part.length())
        assertFalse(installed())
        assertIs<ListenableWorker.Result.Success>(run(manifest(), fetcher(gz), attempt = 1))
        assertEquals(listOf<Long?>(null, cut.toLong()), ranges)
        assertTrue(installed())
        assertTrue(tmp.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun aServerThatIgnoresRangeStillInstalls() {
        tmp.mkdirs()
        part.writeBytes(gz.copyOfRange(0, 1000))
        assertIs<ListenableWorker.Result.Success>(run(manifest(), fetcher(gz, ignoreRange = true)))
        assertTrue(installed())
        assertEquals("kin:dal-tadka", runBlocking { FoodSearch(DietPacks.manager(context)).search("दाल तड़का").first().food.id })
    }

    @Test
    fun aHashMismatchRetriesOnceThenFailsWithAnErrorAndLeavesNoFile() {
        val m = manifest().let { it.copy(packs = it.packs.map { p -> p.copy(sha256 = "00".repeat(32)) }) }
        assertIs<ListenableWorker.Result.Retry>(run(m, fetcher(gz), attempt = 0))
        assertFalse(part.exists())
        val r = run(m, fetcher(gz), attempt = 1)
        assertIs<ListenableWorker.Result.Failure>(r)
        assertTrue(error(r).startsWith("bad: Hash mismatch"), error(r))
        assertFalse(part.exists())
        assertFalse(installed())
    }

    @Test
    fun aFileThatFailsTheSqliteChecksIsNeverInstalled() {
        val junk = ByteArray(8192) { 7 }
        val jgz = gzip(junk)
        assertIs<ListenableWorker.Result.Retry>(run(manifest(jgz, junk), fetcher(jgz)))
        val r = run(manifest(jgz, junk), fetcher(jgz), attempt = 1)
        assertTrue(error(r).startsWith("bad: Pack failed its checks"), error(r))
        assertFalse(installed())
        assertTrue(tmp.listFiles().orEmpty().isEmpty(), "${tmp.list()?.toList()}")
    }

    @Test
    fun aRefusedHostFailsAtOnceWithAHostError() {
        val f = object : Fetcher { override suspend fun get(url: String, rangeFrom: Long?): FetchResult = throw AllowedHosts.Refused("Host not allowed: evil.example") }
        val r = run(manifest(), f)
        assertIs<ListenableWorker.Result.Failure>(r)
        assertEquals("host: Host not allowed: evil.example", error(r))
    }

    @Test
    fun unknownPackOrNoManifestFailsWithoutFetching() {
        assertEquals("unknown pack", error(run(manifest(), fetcher(gz), id = "food-everything")))
        assertEquals("unknown pack", error(run(manifest(), fetcher(gz), id = "")))
        assertEquals("no manifest", error(run(null, fetcher(gz))))
        assertTrue(ranges.isEmpty())
    }

    @Test
    fun anOtherwiseUnexpectedErrorIsNotSwallowed() {
        val f = object : Fetcher { override suspend fun get(url: String, rangeFrom: Long?): FetchResult = throw IllegalStateException("boom") }
        // Not an IOException: WorkManager records it as a failure; the worker doesn't turn it into success.
        val r = runCatching { run(manifest(), f) }
        assertTrue(r.isFailure || r.getOrNull() !is ListenableWorker.Result.Success)
    }

    @Test
    fun reinstallingTheSamePackReopensTheNewFile() = runBlocking {
        assertIs<ListenableWorker.Result.Success>(run(manifest(), fetcher(gz)))
        val packs = DietPacks.manager(context)
        val first = packs.installed.entry("food-base")!!.file
        assertTrue(FoodSearch(packs).search("dal").isNotEmpty())
        assertIs<ListenableWorker.Result.Success>(run(manifest(), fetcher(gz)))
        val second = DietPacks.manager(context).installed.entry("food-base")!!.file
        assertNotEquals(first, second)
        assertFalse(File(DietPacks.manager(context).packsDir, first).exists())
        assertTrue(FoodSearch(DietPacks.manager(context)).search("dal").isNotEmpty())
    }

    // CI-ROUND-1 unignored: "BUG: a corrupt .gz whose SHA-256 matches throws ZipException, an IOException, so PackWorker returns Retry on every attempt (no limit) and the .part stays"
    @Test
    fun aCorruptGzipStopsRetryingAfterAFewAttempts() {
        val corrupt = gz.copyOf().also { for (i in 20 until 60) it[i] = 0x55 }
        val r = run(manifest(corrupt, db), fetcher(corrupt), attempt = 5)
        assertIs<ListenableWorker.Result.Failure>(r, "$r")
    }

    // ---- enqueue rules ----

    private fun testWorkManager(): WorkManager {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        return WorkManager.getInstance(context)
    }

    private fun infos(wm: WorkManager) = wm.getWorkInfosForUniqueWork("diet-pack-food-base").get()

    @Test
    fun wifiOnlyWaitsForAnUnmeteredNetworkAndRepeatedTapsKeepOneDownload() {
        val wm = testWorkManager()
        DietPacks.download(context, PackKind.FOOD_BASE, wifiOnly = true)
        DietPacks.download(context, PackKind.FOOD_BASE, wifiOnly = true)
        DietPacks.download(context, PackKind.FOOD_BASE, wifiOnly = false) // KEEP: the first request stays
        val list = infos(wm)
        assertEquals(1, list.size, "$list")
        assertEquals(WorkInfo.State.ENQUEUED, list[0].state)
        assertEquals(NetworkType.UNMETERED, list[0].constraints.requiredNetworkType)
        assertTrue(list[0].constraints.requiresStorageNotLow())
        assertTrue(ranges.isEmpty(), "nothing fetched while waiting for Wi-Fi")
    }

    @Test
    fun mobileDataOnceReplacesTheWaitingRequestWithAnyNetwork() {
        val wm = testWorkManager()
        DietPacks.download(context, PackKind.FOOD_BASE, wifiOnly = true)
        val firstId = infos(wm).single().id
        DietPacks.download(context, PackKind.FOOD_BASE, wifiOnly = true, mobileDataOnce = true)
        val list = infos(wm)
        val live = list.filter { !it.state.isFinished }
        assertEquals(1, live.size, "$list")
        assertNotEquals(firstId, live[0].id)
        assertEquals(NetworkType.CONNECTED, live[0].constraints.requiredNetworkType)
        assertTrue(list.filter { it.id == firstId }.all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun wifiOffUsesAnyNetwork() {
        val wm = testWorkManager()
        DietPacks.download(context, PackKind.BARCODE_IN, wifiOnly = false)
        val info = wm.getWorkInfosForUniqueWork("diet-pack-food-barcode-in").get().single()
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        assertTrue(infos(wm).isEmpty(), "the base pack is a separate unique work")
    }

    @Test
    fun cancelShowsIdleAndKeepsThePart() = runBlocking {
        val wm = testWorkManager()
        tmp.mkdirs()
        part.writeBytes(gz.copyOfRange(0, 500))
        DietPacks.download(context, PackKind.FOOD_BASE, wifiOnly = true)
        assertEquals(PackProgress.State.WAITING, DietPacks.progress(context, PackKind.FOOD_BASE).first().state)
        DietPacks.cancel(context, PackKind.FOOD_BASE)
        assertEquals(WorkInfo.State.CANCELLED, infos(wm).single().state)
        assertEquals(PackProgress.State.IDLE, DietPacks.progress(context, PackKind.FOOD_BASE).first().state)
        assertEquals(500, part.length())
    }

    @Test
    fun nothingIsEnqueuedUntilDownloadIsCalled() = runBlocking {
        val wm = testWorkManager()
        DietPacks.manager(context)
        assertTrue(infos(wm).isEmpty())
        assertEquals(PackProgress.State.IDLE, DietPacks.progress(context, PackKind.FOOD_BASE).first().state)
    }

    @Test
    fun progressFractionIsClamped() {
        assertEquals(0f, PackProgress(PackProgress.State.RUNNING, 5, 0).fraction)
        assertEquals(1f, PackProgress(PackProgress.State.RUNNING, 15, 10).fraction)
        assertEquals(0.5f, PackProgress(PackProgress.State.RUNNING, 5, 10).fraction)
    }
}
