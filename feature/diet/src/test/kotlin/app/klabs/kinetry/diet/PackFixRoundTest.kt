package app.klabs.kinetry.diet

import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.diet.data.pack.PackOpenHelper
import app.klabs.kinetry.diet.data.pack.PackWorker
import app.klabs.kinetry.diet.data.search.FoodSearch
import app.klabs.kinetry.net.DataManifest
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.net.PackDownloader
import app.klabs.kinetry.net.PackEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Fix round 1 of the D1 review (reviews/d1-code-review.md): Remove versus a running download, temp clean-up,
 * close while a query runs, no locale write into a pack, bounded retries, and no request before Download.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PackFixRoundTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Fixtures.bytes("fixture-base.db")
    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
    private val gz = gzip(db)
    private val url = "https://github.com/rollychop/kinetry/releases/download/data-v1/food-base-v1-s1.db.gz"
    private val tmp get() = File(context.noBackupFilesDir, "diet/tmp")

    private fun manifest() = DataManifest(schema = 1, dataVersion = 1, compat = BuildConfig.DIET_DATA_COMPAT, packs = listOf(PackEntry(
        id = "food-base", version = 1, file = "food-base-v1-s1.db.gz", size = gz.size.toLong(), sha256 = DataManifest.sha256Hex(gz),
        unpackedSize = db.size.toLong(), unpackedSha256 = DataManifest.sha256Hex(db), roomSchemaVersion = 1,
        roomIdentityHash = PackKind.FOOD_BASE.identityHash, urls = listOf(url),
    )))

    private fun worker(packs: PackManager, f: Fetcher, attempt: Int = 0): PackWorker {
        DietPacks.setManagerForTest(packs)
        DietPacks.guardState = { NetGuard.State.INSTALLED }
        DietPacks.fetcherFactory = { f }
        return TestListenableWorkerBuilder<PackWorker>(context).setInputData(workDataOf(PackWorker.KEY_ID to PackKind.FOOD_BASE.id))
            .setRunAttemptCount(attempt).build()
    }

    private val oldFactory = DietPacks.fetcherFactory

    @After
    fun reset() = runBlocking {
        DietPacks.manager(context).close(PackKind.FOOD_BASE)
        DietPacks.setManagerForTest(null)
        DietPacks.guardState = { NetGuard.state }
        DietPacks.fetcherFactory = oldFactory
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    @Test
    fun removeDuringAnInstallEndsWithNothingInstalledAndNothingInTmp() = runBlocking {
        val packs = Fixtures.managerWith(context, manifest())
        val half = gz.size / 2
        val atHalf = CountDownLatch(1)
        val go = CountDownLatch(1)
        val slow = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?) = FetchResult(200, gz.size.toLong(), null, object : InputStream() {
                var pos = 0
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= gz.size) return -1
                    if (pos == half) { atHalf.countDown(); go.await(10, TimeUnit.SECONDS) }
                    val n = minOf(len, 1000, (if (pos < half) half else gz.size) - pos)
                    System.arraycopy(gz, pos, b, off, n); pos += n; return n
                }
            })
        }
        val w = worker(packs, slow)
        val work = async(Dispatchers.IO) { w.doWork() }
        assertTrue(atHalf.await(10, TimeUnit.SECONDS))
        val removal = async(Dispatchers.IO) { packs.remove(PackKind.FOOD_BASE) }
        delay(100)
        assertFalse(removal.isCompleted, "Remove waits for the running install")
        go.countDown()
        withTimeout(10_000) { work.await(); removal.await() }
        assertFalse(packs.isInstalled(PackKind.FOOD_BASE))
        assertTrue(tmp.listFiles().orEmpty().isEmpty(), "${tmp.list()?.toList()}")
        assertTrue(packs.packsDir.listFiles().orEmpty().none { it.name.endsWith(".db") })
    }

    @Test
    fun aWorkerThatStartsAfterARemoveInstallsNothing() = runBlocking {
        val packs = Fixtures.managerWith(context, manifest())
        var requests = 0
        val f = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?): FetchResult { requests++; return FetchResult(200, gz.size.toLong(), null, gz.inputStream()) }
        }
        val w = worker(packs, f)
        // The Remove lands between the worker's start and its taking the install lock.
        packs.installLock(PackKind.FOOD_BASE).lock()
        val work = async(Dispatchers.IO) { w.doWork() }
        delay(100)
        val removal = async(Dispatchers.IO) { packs.remove(PackKind.FOOD_BASE) }
        delay(100)
        packs.installLock(PackKind.FOOD_BASE).unlock()
        val r = withTimeout(10_000) { removal.await(); work.await() }
        assertIs<ListenableWorker.Result.Failure>(r)
        assertEquals(0, requests)
        assertFalse(packs.isInstalled(PackKind.FOOD_BASE))
    }

    @Test
    fun removeDeletesThatPacksTempFilesAndStaleOnesGoAtTheNextStart() = runBlocking {
        val packs = Fixtures.managerWith(context, manifest())
        tmp.mkdirs()
        val mine = listOf("food-base-v1-s1.db.gz.part", "food-base-v1-s1.db.tmp", "food-base-v0-s1.db.gz.part").map { File(tmp, it).apply { writeText("x") } }
        val other = File(tmp, "food-barcode-in-v1-s1.db.gz.part").apply { writeText("x") }
        packs.remove(PackKind.FOOD_BASE)
        assertTrue(mine.none { it.exists() })
        assertTrue(other.exists(), "another pack's download is left alone")

        val stale = File(tmp, "food-base-v0-s1.db.gz.part").apply { writeText("x") }
        val current = File(tmp, "food-base-v1-s1.db.gz.part").apply { writeBytes(gz.copyOfRange(0, 100)) }
        packs.cleanStaleTemp()
        assertFalse(stale.exists())
        assertFalse(other.exists(), "not named by the manifest")
        assertTrue(current.exists(), "the current pack's part stays for a resume")
    }

    @Test
    fun closeWaitsForARunningQuery() = runBlocking {
        val packs = Fixtures.managerWithoutManifest(context)
        Fixtures.install(packs, PackKind.FOOD_BASE, "fixture-base.db")
        val inside = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val query = async(Dispatchers.IO) {
            packs.withFoodDb { d ->
                inside.complete(Unit)
                finish.await()
                d.foods().count()
            }
        }
        inside.await()
        val closing = async(Dispatchers.IO) { packs.close(PackKind.FOOD_BASE) }
        delay(100)
        assertFalse(closing.isCompleted, "close waits for the query")
        finish.complete(Unit)
        assertEquals(10, withTimeout(10_000) { query.await() })
        withTimeout(10_000) { closing.await() }
        assertTrue(FoodSearch(packs).search("dal").isNotEmpty(), "reopens on the next search")
    }

    @Test
    fun openingAPackOnAHindiPhoneDoesNotChangeTheFile() = runBlocking {
        assertTrue(PackOpenHelper.noLocaleWrites, "androidx.sqlite's wrapper must be reachable")
        val packs = Fixtures.managerWithoutManifest(context)
        val f = Fixtures.install(packs, PackKind.FOOD_BASE, "fixture-base.db")
        val before = PackDownloader.sha256(f)
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("hi-IN"))
            assertTrue(FoodSearch(packs).search("dal").isNotEmpty())
            packs.close(PackKind.FOOD_BASE)
        } finally {
            Locale.setDefault(old)
        }
        assertEquals(before, PackDownloader.sha256(f), "the pack file is byte for byte the same after open and search")
    }

    @Test
    fun aDownloadThatKeepsFailingPausesAfterMaxAttemptsAndDropsItsPart() = runBlocking {
        val packs = Fixtures.managerWith(context, manifest())
        val cut = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?) = FetchResult(200, gz.size.toLong(), null, object : InputStream() {
                var pos = 0
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= 1000) throw IOException("reset")
                    val n = minOf(len, 1000 - pos); System.arraycopy(gz, pos, b, off, n); pos += n; return n
                }
            })
        }
        assertIs<ListenableWorker.Result.Retry>(worker(packs, cut, attempt = PackWorker.MAX_ATTEMPTS - 2).doWork())
        assertTrue(File(tmp, "food-base-v1-s1.db.gz.part").exists())
        val last = worker(packs, cut, attempt = PackWorker.MAX_ATTEMPTS - 1).doWork()
        assertIs<ListenableWorker.Result.Failure>(last)
        assertTrue(last.outputData.getString(PackWorker.KEY_ERROR).orEmpty().startsWith("paused"))
        assertTrue(tmp.listFiles().orEmpty().isEmpty(), "${tmp.list()?.toList()}")
    }

    /** Acceptance 7 / plan §7 at the D1 level: everything but [DietPacks.download] works without one request. */
    @Test
    fun nothingIsRequestedBeforeDownloadIsTapped() = runBlocking {
        var clients = 0
        var requests = 0
        DietPacks.fetcherFactory = {
            clients++
            object : Fetcher { override suspend fun get(url: String, rangeFrom: Long?): FetchResult { requests++; error("no network here") } }
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val packs = PackManager(context) // the real one: bundled manifest, nothing installed
        DietPacks.setManagerForTest(packs)
        for (kind in PackKind.entries) {
            packs.entry(kind)
            assertFalse(packs.isInstalled(kind))
        }
        packs.manifest
        assertTrue(FoodSearch(packs).search("dal").isEmpty())
        assertEquals(null, packs.withFoodDb { it.foods().count() })
        assertEquals(null, packs.withBarcodeDb { it.products().count() })
        packs.cleanStaleTemp()
        DietPacks.cancel(context, PackKind.FOOD_BASE)
        DietPacks.remove(context, PackKind.BARCODE_IN)
        val wm = WorkManager.getInstance(context)
        for (kind in PackKind.entries) assertTrue(wm.getWorkInfosForUniqueWork("diet-pack-${kind.id}").get().none { !it.state.isFinished })
        assertEquals(0 to 0, clients to requests)
    }
}
