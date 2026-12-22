package app.klabs.kinetry.diet

import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackWorker
import app.klabs.kinetry.diet.data.search.FoodSearch
import app.klabs.kinetry.net.DataManifest
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.net.PackEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The worker downloads, checks and installs a pack; then search works offline (docs/diet-plan.md §7). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PackWorkerTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Fixtures.bytes("fixture-base.db")
    private val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(db) } }.toByteArray()
    private val requests = mutableListOf<Pair<String, Long?>>()

    private val fake = object : Fetcher {
        override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
            requests += url to rangeFrom
            val body = if (rangeFrom != null) gz.copyOfRange(rangeFrom.toInt(), gz.size) else gz
            return FetchResult(if (rangeFrom != null) 206 else 200, body.size.toLong(),
                rangeFrom?.let { "bytes $it-${gz.size - 1}/${gz.size}" }, body.inputStream())
        }
    }

    private fun manifest(identity: String = PackKind.FOOD_BASE.identityHash, sha: String = DataManifest.sha256Hex(gz)) =
        DataManifest(schema = 1, dataVersion = 1, compat = BuildConfig.DIET_DATA_COMPAT, packs = listOf(PackEntry(
            id = "food-base", version = 1, file = "food-base-v1-s1.db.gz", size = gz.size.toLong(), sha256 = sha,
            unpackedSize = db.size.toLong(), unpackedSha256 = DataManifest.sha256Hex(db), roomSchemaVersion = 1,
            roomIdentityHash = identity, urls = listOf("https://github.com/rollychop/kinetry/releases/download/data-v1/food-base-v1-s1.db.gz"),
        )))

    private fun run(manifest: DataManifest, guard: NetGuard.State = NetGuard.State.INSTALLED): ListenableWorker.Result {
        val packs = Fixtures.managerWith(context, manifest)
        DietPacks.setManagerForTest(packs)
        DietPacks.guardState = { guard }
        DietPacks.fetcherFactory = { fake }
        val worker = TestListenableWorkerBuilder<PackWorker>(context)
            .setInputData(workDataOf(PackWorker.KEY_ID to PackKind.FOOD_BASE.id)).setRunAttemptCount(0).build()
        return runBlocking { worker.doWork() }.also { println("PackWorker: $it") }
    }

    @After
    fun reset() = runBlocking {
        DietPacks.manager(context).close(PackKind.FOOD_BASE)
        DietPacks.setManagerForTest(null)
        DietPacks.guardState = { NetGuard.state }
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    @Test
    fun downloadsInstallsAndSearchWorksOffline() = runBlocking {
        val r = run(manifest())
        assertIs<ListenableWorker.Result.Success>(r, "$r")
        assertEquals(1, requests.size)
        val packs = DietPacks.manager(context)
        assertTrue(packs.isInstalled(PackKind.FOOD_BASE))
        assertTrue(File(packs.packsDir, "installed.json").exists())
        assertEquals("kin:dal-tadka", FoodSearch(packs).search("दाल तड़का").first().food.id)
    }

    @Test
    fun refusesWithoutTheGuardAndFetchesNothing() {
        assertIs<ListenableWorker.Result.Failure>(run(manifest(), guard = NetGuard.State.NOT_INSTALLED))
        assertIs<ListenableWorker.Result.Failure>(run(manifest(), guard = NetGuard.State.FAILED))
        assertTrue(requests.isEmpty())
        assertFalse(DietPacks.manager(context).isInstalled(PackKind.FOOD_BASE))
    }

    @Test
    fun wrongHashIsNotInstalled() {
        val r = run(manifest(sha = "00".repeat(32)))
        assertIs<ListenableWorker.Result.Retry>(r, "$r")
        assertFalse(DietPacks.manager(context).isInstalled(PackKind.FOOD_BASE))
    }

    @Test
    fun manifestForAnotherSchemaInstallsNothing() {
        assertIs<ListenableWorker.Result.Failure>(run(manifest(identity = "someotherhash")))
        assertTrue(requests.isEmpty())
    }
}
