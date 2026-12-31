package app.klabs.kinetry.human3d

import android.content.Context
import org.robolectric.RuntimeEnvironment
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.klabs.kinetry.core.human3d.Human3dManifest
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.NetGuard
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The body pack download: the manifest the APK carries, no network before a tap, the worker's install with every
 * check (SHA pins, zip contents), the cut and bad-file paths, offline reading and Delete. Uses the published packs
 * that CI fetches into build/h3d-test (tools/human3d/fetch_test_packs.sh); without them those tests skip locally.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Human3dPacksTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val root = File(System.getProperty("kinetry.root") ?: "../..")
    private val packDir = File(root, "build/h3d-test")
    private var requests = ArrayList<String>()
    private var serve: (String) -> ByteArray = { error("no network expected: $it") }
    private lateinit var packs: Human3dPacks

    private val fetcher = object : Fetcher {
        override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
            requests += url
            val all = serve(url)
            val from = (rangeFrom ?: 0L).toInt()
            val body = all.copyOfRange(from, all.size)
            return FetchResult(if (from > 0) 206 else 200, body.size.toLong(), if (from > 0) "bytes $from-${all.size - 1}/${all.size}" else null, ByteArrayInputStream(body))
        }
    }

    @Before fun setUp() {
        Human3dPacks.fetcherFactory = { fetcher }
        Human3dPacks.guardState = { NetGuard.State.INSTALLED }
        packs = Human3dPacks(context)
        Human3dPacks.setForTest(packs)
    }

    @After fun tearDown() { packs.beforeOpen = null; Human3dPacks.setForTest(null) }

    private fun needPacks() {
        val ok = File(packDir, "body-f.zip").isFile && File(packDir, "studio-probe.kprb").isFile
        if (System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "test packs missing in $packDir" }
        assumeTrue(ok)
    }

    /** The published packs, and (P2) the baked moves and prop as committed (the content-files release's assets). */
    private fun bytesOf(url: String): ByteArray =
        if (Regex("/content-files(-[0-9]+)?/").containsMatchIn(url)) File(root, "tools/content/moves/" + url.substringAfterLast('/')).readBytes()
        else File(packDir, url.substringAfterLast('/')).readBytes()

    /** Bytes of [body]'s move and prop files not installed yet (P2: they come with the body). */
    private fun movesBytes(body: Body): Long = packs.moveEntries(body).filter { packs.installedFile(it, fresh = true) == null }.sumOf { it.size }

    @Test fun theBundledManifestPinsGitHubReleaseFilesOnly() {
        assertTrue(packs.available())
        val m = packs.manifest!!
        for (b in Body.entries) {
            val e = packs.bodyEntry(b)!!
            assertTrue(e.urls.all { it.startsWith(Human3dManifest.URL_PREFIX + m.release + "/") })
            assertTrue(e.size in 1..Human3dManifest.MAX_BODY_ZIP)
        }
        // the first download fetches the body, the studio light and (P2) the body's moves and the dumbbell
        assertEquals(35, packs.moveEntries(Body.FEMALE).size)
        assertTrue(packs.moveEntries(Body.FEMALE).all { it.urls.single().startsWith("https://github.com/rollychop/kinetry/releases/download/content-files-2/") })
        assertEquals(packs.bodyEntry(Body.FEMALE)!!.size + packs.probeEntry()!!.size + movesBytes(Body.FEMALE), packs.downloadBytes(Body.FEMALE))
    }

    @Test fun nothingTouchesTheNetworkBeforeADownloadTap() {
        packs.available(); packs.downloadBytes(Body.FEMALE); packs.installed(Body.MALE); packs.installedBytes()
        runBlocking { runCatching { packs.load(Body.FEMALE, 0) } }
        assertEquals(emptyList<String>(), requests)
        assertFalse(packs.installed(Body.FEMALE))
    }

    private fun runWorker(body: Body): ListenableWorker.Result = runBlocking {
        TestListenableWorkerBuilder<Human3dWorker>(context).setInputData(workDataOf(Human3dWorker.KEY_BODY to body.name)).build().doWork()
    }

    @Test fun aDownloadInstallsTheBodyAndLightAndWorksOffline() {
        needPacks()
        serve = ::bytesOf
        assertTrue(runWorker(Body.FEMALE) is ListenableWorker.Result.Success)
        assertEquals("body, light, 34 moves, the dumbbell", 2 + 35, requests.size)
        assertTrue(packs.installed(Body.FEMALE))
        assertFalse("only the chosen body is fetched", packs.installed(Body.MALE))
        assertEquals("the light and the dumbbell aren't fetched twice", packs.bodyEntry(Body.MALE)!!.size + movesBytes(Body.MALE), packs.downloadBytes(Body.MALE))
        assertEquals("all but the shared dumbbell", 34, packs.moveEntries(Body.MALE).count { packs.installedFile(it) == null })
        serve = { error("offline") }
        val a = runBlocking { packs.load(Body.FEMALE, 0) }
        assertEquals("f", a.sex)
        assertEquals(1024, a.albedo.width)
        assertTrue(a.mesh.vertexCount > 1000)
        // v2: skin mask with the albedo's own skin colour, eyes and hair cards with their maps
        assertNotNull(a.skinMask)
        assertEquals(3, a.skinSrgb!!.size)
        assertEquals(setOf(HumanRenderer.Part.Kind.EYES, HumanRenderer.Part.Kind.HAIR), a.parts.map { it.kind }.toSet())
        assertTrue(a.parts.first { it.kind == HumanRenderer.Part.Kind.HAIR }.texture.hasAlpha)
        val low = runBlocking { packs.load(Body.FEMALE, 1) }
        assertTrue(low.mesh.vertexCount < a.mesh.vertexCount)
        // P2: the dumbbell comes from its file, and every move plays offline for each LOD from its own bake
        assertNotNull(a.prop)
        val refs = listOf(packs.moveFor(null, "squat"), packs.moveFor("brisk_walk", null), packs.moveFor("goblet_squat", null), packs.moveFor("push_up", null))
        assertEquals(listOf("squat", "walk", "squat_goblet", "push_up"), refs.map { it?.id })
        for (ref in refs.filterNotNull()) for (lod in 0..1) {
            val m = runBlocking { packs.loadMove(Body.FEMALE, lod, ref) } as app.klabs.kinetry.core.human3d.BakedMove
            assertEquals(packs.manifest!!.bodies.getValue("f").lods[lod].sha256, m.rig)
        }
        // Delete takes every 3D file away
        runBlocking { packs.remove() }
        assertFalse(packs.installed(Body.FEMALE))
        assertEquals(0L, packs.installedBytes())
    }

    /**
     * Fix round 1 (C-S4): a view resolves its body file, then the sync puts a newer version in and gc deletes the one
     * it resolved before it is opened. The load resolves again and opens the file now in use; it is not taken for a
     * bad pack (which would delete every version).
     */
    @Test fun aLoadWhoseFileIsReplacedMeanwhileLoadsTheNewOne() {
        needPacks()
        serve = ::bytesOf
        assertTrue(runWorker(Body.FEMALE) is ListenableWorker.Result.Success)
        serve = { error("offline") }
        val e = packs.bodyEntry(Body.FEMALE)!!
        var swaps = 0
        packs.beforeOpen = { f ->
            if (swaps == 0 && f.name == e.file) {
                swaps++
                val moved = File(packs.dir, "new-${e.file}")
                f.copyTo(moved)
                packs.installedPacks.remove(e.id)
                packs.installedPacks.put(app.klabs.kinetry.net.InstalledPacks.Entry(e.id, Human3dManifest.VERSION, moved.name, moved.length(), e.sha256), 0)
                f.delete()
                packs.invalidate()
            }
        }
        val a = runBlocking { packs.load(Body.FEMALE, 1) }
        assertEquals(1, swaps)
        assertEquals("f", a.sex)
        assertTrue("the body is still installed", packs.installed(Body.FEMALE))
    }

    @Test fun aFileThatFailsItsPinIsNeverKept() {
        needPacks()
        serve = { url -> bytesOf(url).also { if (url.endsWith(".zip")) it[it.size / 2] = (it[it.size / 2] + 1).toByte() } }
        val r = runWorker(Body.FEMALE)
        assertTrue(r is ListenableWorker.Result.Retry || r is ListenableWorker.Result.Failure)
        assertFalse(packs.installed(Body.FEMALE))
        assertTrue(packs.tmpDir.listFiles().orEmpty().none { it.name.startsWith("body-f") && !it.name.endsWith(".part") })
    }

    @Test fun aCutDownloadIsNotInstalledAndTheNextTryFinishes() {
        needPacks()
        var first = true
        serve = { url ->
            val b = bytesOf(url)
            if (url.endsWith(".zip") && first) { first = false; b.copyOf(b.size / 3) } else b
        }
        val r1 = runWorker(Body.FEMALE)
        assertFalse(r1 is ListenableWorker.Result.Success)
        assertFalse(packs.installed(Body.FEMALE))
        assertTrue(runWorker(Body.FEMALE) is ListenableWorker.Result.Success)
        assertTrue(packs.installed(Body.FEMALE))
    }

    @Test fun aZipWithAStrayPathOrAMissingLodFailsItsCheck() {
        needPacks()
        val e = packs.bodyEntry(Body.FEMALE)!!
        fun zip(vararg entries: Pair<String, ByteArray>): File {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
            return File.createTempFile("h3d", ".zip").also { it.writeBytes(out.toByteArray()) }
        }
        assertFalse(packs.validate(e, zip("../evil.kmesh" to ByteArray(4))))
        assertFalse(packs.validate(e, zip("albedo.ktx" to ByteArray(4))))
        // the published zip passes; the same zip without its hair (or with a bent hair map) doesn't
        val good = File(packDir, "body-f.zip")
        assertTrue(packs.validate(e, good))
        val all = java.util.zip.ZipFile(good).use { z -> z.entries().toList().map { it.name to z.getInputStream(it).readBytes() } }
        assertFalse(packs.validate(e, zip(*all.filter { it.first != "body-f-hair.kmesh" }.toTypedArray())))
        assertFalse(packs.validate(e, zip(*all.map { (n, b) -> n to (if (n == "hair.ktx") b.copyOf().also { it[200] = (it[200] + 1).toByte() } else b) }.toTypedArray())))
        assertNotNull(packs.manifest)
    }
}
