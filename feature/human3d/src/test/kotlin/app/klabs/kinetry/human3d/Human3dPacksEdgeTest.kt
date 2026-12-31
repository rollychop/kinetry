package app.klabs.kinetry.human3d

import android.content.Context
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.NetGuard
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.InputStream

/**
 * Tester (M2): the body pack download at its edges: a dropped connection resumes with a Range request, Delete
 * while a download runs, Delete while the view has the body loaded, Wi-Fi only as a WorkManager constraint, a pin
 * mismatch on every try, the guard off, and a disk that fills mid-download. Uses the packs CI fetches.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Human3dPacksEdgeTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val root = File(System.getProperty("kinetry.root") ?: "../..")
    private val packDir = File(root, "build/h3d-test")
    private val requests = ArrayList<Pair<String, Long?>>()
    /** Returns the response for a URL and range; default serves the real files with Range support. */
    private var respond: (String, Long?) -> FetchResult = { url, from -> full(url, from) }
    private lateinit var packs: Human3dPacks

    /** The published packs, and (P2) the baked moves and prop as committed (the content-files release's assets). */
    private fun bytesOf(url: String): ByteArray =
        if (Regex("/content-files(-[0-9]+)?/").containsMatchIn(url)) File(root, "tools/content/moves/" + url.substringAfterLast('/')).readBytes()
        else File(packDir, url.substringAfterLast('/')).readBytes()

    private fun full(url: String, rangeFrom: Long?, body: (ByteArray) -> InputStream = { ByteArrayInputStream(it) }): FetchResult {
        val all = bytesOf(url)
        val from = (rangeFrom ?: 0L).toInt()
        val part = all.copyOfRange(from, all.size)
        return FetchResult(if (from > 0) 206 else 200, part.size.toLong(), if (from > 0) "bytes $from-${all.size - 1}/${all.size}" else null, body(part))
    }

    /** A body stream that gives [limit] bytes, then fails like a dropped connection (or a full disk) with [message]. */
    private class Breaking(private val data: ByteArray, private val limit: Int, private val message: String) : InputStream() {
        private var i = 0
        override fun read(): Int = if (i < limit) data[i++].toInt() and 0xff else throw IOException(message)
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (i >= limit) throw IOException(message)
            val n = minOf(len, limit - i)
            System.arraycopy(data, i, b, off, n); i += n
            return n
        }
    }

    @Before fun setUp() {
        Human3dPacks.fetcherFactory = {
            object : Fetcher {
                override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
                    synchronized(requests) { requests += url to rangeFrom }
                    return respond(url, rangeFrom)
                }
            }
        }
        Human3dPacks.guardState = { NetGuard.State.INSTALLED }
        // P1: Data Saver also makes a download wait for Wi-Fi; these tests are about the Wi-Fi only switch
        Human3dPacks.dataSaver = { false }
        packs = Human3dPacks(context)
        Human3dPacks.setForTest(packs)
    }

    @After fun tearDown() {
        Human3dPacks.setForTest(null)
        Human3dPacks.guardState = { NetGuard.state }
    }

    private fun needPacks() {
        val ok = File(packDir, "body-f.zip").isFile && File(packDir, "studio-probe.kprb").isFile
        if (System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "test packs missing in $packDir" }
        assumeTrue(ok)
    }

    private fun runWorker(body: Body, attempt: Int = 0): ListenableWorker.Result = runBlocking {
        TestListenableWorkerBuilder<Human3dWorker>(context)
            .setInputData(workDataOf(Human3dWorker.KEY_BODY to body.name))
            .setRunAttemptCount(attempt)
            .build().doWork()
    }

    private fun errorOf(r: ListenableWorker.Result): String? = (r as? ListenableWorker.Result.Failure)?.outputData?.getString(Human3dWorker.KEY_ERROR)

    @Test fun aDroppedConnectionResumesWithARangeFromWhereItStopped() {
        needPacks()
        var drop = true
        var cutAt = 0
        respond = { url, from ->
            if (drop && url.endsWith("body-f.zip")) {
                drop = false
                full(url, from) { b -> cutAt = b.size / 2; Breaking(b, cutAt, "connection reset") }
            } else full(url, from)
        }
        val r1 = runWorker(Body.FEMALE)
        assertTrue("a dropped connection is retried: $r1", r1 is ListenableWorker.Result.Retry)
        assertFalse(packs.installed(Body.FEMALE))
        val r2 = runWorker(Body.FEMALE, attempt = 1)
        assertTrue("$r2", r2 is ListenableWorker.Result.Success)
        assertTrue(packs.installed(Body.FEMALE))
        val zipCalls = requests.filter { it.first.endsWith("body-f.zip") }
        assertEquals(2, zipCalls.size)
        assertEquals("the second try asks for the rest only", cutAt.toLong(), zipCalls[1].second)
        assertEquals("the light isn't fetched twice", 1, requests.count { it.first.endsWith(".kprb") })
        assertTrue(packs.tmpDir.listFiles().orEmpty().isEmpty())
    }

    @Test fun aPinMismatchOnEveryTryEndsAsACheckErrorAndKeepsNothing() {
        needPacks()
        respond = { url, from -> full(url, from) { b -> ByteArrayInputStream(if (url.endsWith(".zip")) b.copyOf().also { it[it.size - 9] = (it[it.size - 9] + 1).toByte() } else b) } }
        val first = runWorker(Body.MALE)
        assertTrue("first bad file is retried once: $first", first is ListenableWorker.Result.Retry)
        val last = runWorker(Body.MALE, attempt = 1)
        assertEquals(H3dError.CHECK, Human3dPacks.errorOf(errorOf(last)))
        assertFalse(packs.installed(Body.MALE))
        assertTrue(packs.tmpDir.listFiles().orEmpty().none { it.name.startsWith("body-m") })
        assertTrue(packs.dir.listFiles().orEmpty().none { it.name.startsWith("body-m") })
    }

    @Test fun withTheUrlGuardOffNothingIsFetched() {
        needPacks()
        Human3dPacks.guardState = { NetGuard.State.FAILED }
        val r = runWorker(Body.FEMALE)
        assertFalse(r is ListenableWorker.Result.Success)
        assertTrue("no request without the guard: $requests", requests.isEmpty())
        assertFalse(packs.installed(Body.FEMALE))
    }

    @Test fun deleteWhileADownloadRunsStopsItAndLeavesNoFile() {
        needPacks()
        var remover: Thread? = null
        respond = { url, from ->
            if (url.endsWith(".kprb") && remover == null) {
                remover = Thread { runBlocking { packs.remove() } }.also { it.start() }
                // remove() counts itself, then waits for the install lock this download holds
                val end = System.currentTimeMillis() + 5_000
                while (packs.removals() == 0 && System.currentTimeMillis() < end) Thread.sleep(5)
            }
            full(url, from)
        }
        val r = runWorker(Body.FEMALE)
        remover!!.join(10_000)
        assertFalse("the remover finished", remover!!.isAlive)
        assertFalse("$r", r is ListenableWorker.Result.Success)
        assertFalse("the body wasn't fetched after Delete", requests.any { it.first.endsWith(".zip") })
        assertFalse(packs.installed(Body.FEMALE))
        assertEquals(0L, packs.installedBytes())
        assertTrue(packs.dir.listFiles().orEmpty().none { it.isFile && it.name != InstalledPacks.FILE })
        assertTrue(packs.tmpDir.listFiles().orEmpty().isEmpty())
    }

    @Test fun deleteWhileTheViewHasTheBodyLoadedThenLoadingAgainFailsUntilARedownload() {
        needPacks()
        assertTrue(runWorker(Body.FEMALE) is ListenableWorker.Result.Success)
        val a = runBlocking { packs.load(Body.FEMALE, 1) }
        assertTrue(a.mesh.vertexCount > 0)
        runBlocking { packs.remove() }
        // the open view keeps its copy in memory; a new load must not hand out the cached body of deleted files
        val e = runCatching { runBlocking { packs.load(Body.FEMALE, 1) } }.exceptionOrNull()
        assertTrue("load after Delete: $e", e is IOException)
        requests.clear()
        assertTrue(runWorker(Body.FEMALE) is ListenableWorker.Result.Success)
        assertEquals("every file again after a Delete (body, light, 34 moves, the dumbbell)", 2 + 35, requests.size)
        assertTrue(runBlocking { packs.load(Body.FEMALE, 1) }.mesh.vertexCount > 0)
    }

    @Test fun wifiOnlyIsAnUnmeteredConstraintAndMobileDataOnceLiftsIt() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val wm = WorkManager.getInstance(context)
        packs.download(Body.FEMALE, wifiOnly = true, mobileDataOnce = false)
        var info = wm.getWorkInfosForUniqueWork(Human3dPacks.WORK).get().last()
        assertEquals(NetworkType.UNMETERED, info.constraints.requiredNetworkType)
        assertTrue(info.constraints.requiresStorageNotLow())
        assertEquals(H3dProgress.State.WAITING, runBlocking { packs.progress().first() }.state)
        // "Use mobile data" on the waiting card: the same work again, any network, this once
        packs.download(Body.FEMALE, wifiOnly = true, mobileDataOnce = true)
        info = wm.getWorkInfosForUniqueWork(Human3dPacks.WORK).get().last()
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        assertEquals("one download at a time", 1, wm.getWorkInfosForUniqueWork(Human3dPacks.WORK).get().count { !it.state.isFinished })
        packs.download(Body.MALE, wifiOnly = false, mobileDataOnce = false)
        assertEquals(NetworkType.CONNECTED, wm.getWorkInfosForUniqueWork(Human3dPacks.WORK).get().last().constraints.requiredNetworkType)
        // Cancel: the card goes back to idle
        packs.cancel()
        assertEquals(H3dProgress.State.IDLE, runBlocking { packs.progress().first() }.state)
        assertTrue("no request was made by enqueuing", requests.isEmpty())
    }

    /**
     * A disk that fills while the body downloads (the write fails with ENOSPC) is retried ten times as if the
     * network dropped, then shown as "check your connection"; the card has a "not enough space" line for this.
     * Simulated with the IOException the write throws (the free-space check before the download can't be faked).
     */
    @Test fun aDiskThatFillsMidDownloadSaysNotEnoughSpace() {
        needPacks()
        respond = { url, from ->
            if (url.endsWith(".zip")) full(url, from) { b -> Breaking(b, b.size / 3, "write failed: ENOSPC (No space left on device)") } else full(url, from)
        }
        val last = runWorker(Body.FEMALE, attempt = Human3dWorker.MAX_ATTEMPTS - 1)
        assertTrue("$last", last is ListenableWorker.Result.Failure)
        assertEquals(H3dError.SPACE, Human3dPacks.errorOf(errorOf(last)))
        assertEquals(H3dError.SPACE, Human3dPacks.errorOf("paused: write failed: ENOSPC (No space left on device)"))
    }

    /** Fix round 1 (S3): the card says why a queued download waits, and which body it fetches. */
    @Test fun aQueuedDownloadSaysWhyItWaits() {
        fun info(net: NetworkType, attempts: Int = 0, state: androidx.work.WorkInfo.State = androidx.work.WorkInfo.State.ENQUEUED, out: androidx.work.Data = androidx.work.Data.EMPTY) =
            androidx.work.WorkInfo(
                java.util.UUID.randomUUID(), state, setOf(Human3dPacks.TAG_BODY + Body.MALE.name), outputData = out,
                runAttemptCount = attempts, constraints = androidx.work.Constraints.Builder().setRequiredNetworkType(net).build(),
            )
        val wifi = Human3dPacks.progressOf(info(NetworkType.UNMETERED), storageLow = false)
        assertEquals(H3dWait.WIFI, wifi.wait); assertEquals(Body.MALE, wifi.body)
        assertEquals(H3dWait.CONNECTION, Human3dPacks.progressOf(info(NetworkType.CONNECTED), false).wait)
        // a retry's backoff after a dropped connection is not "waiting for Wi-Fi"
        assertEquals(H3dWait.CONNECTION, Human3dPacks.progressOf(info(NetworkType.UNMETERED, attempts = 2), false).wait)
        assertEquals(H3dWait.SPACE, Human3dPacks.progressOf(info(NetworkType.UNMETERED), storageLow = true).wait)
        // Delete during a download ends it as nothing (the card starts over), not as a failure
        val removed = Human3dPacks.progressOf(info(NetworkType.CONNECTED, state = androidx.work.WorkInfo.State.FAILED, out = workDataOf(Human3dWorker.KEY_ERROR to "removed")), false)
        assertEquals(H3dProgress.State.IDLE, removed.state)
    }

    @Test fun noNetworkBeforeTheTapEvenWhenTheScreensAsk() {
        // everything the setup card, the tile and Settings call before a Download tap
        packs.available(); packs.downloadBytes(Body.MALE); packs.installed(Body.FEMALE); packs.installedBytes()
        runBlocking { packs.progress().first() }
        runCatching { runBlocking { packs.load(Body.MALE, 0) } }
        runBlocking { packs.remove() }
        packs.cancel()
        assertTrue(requests.isEmpty())
    }
}
