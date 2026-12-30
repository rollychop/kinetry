package app.klabs.kinetry.human3d

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.klabs.kinetry.core.content.Muscle
import app.klabs.kinetry.core.human3d.Human3dManifest
import app.klabs.kinetry.core.human3d.KMuscles
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.ui.theme.KinetryTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Tester (M4): the muscles pack (CC BY-SA 4.0, its own tap-only download) and Muscles mode at their edges. The
 * pins the APK carries, the worker's install of one body's pack (no body, no other pack), a cut download, zips
 * without their licence or attribution, Delete and a discard while the muscles are loaded; Skin | Muscles across
 * process death, the credit and the "illustrative" line on every path that shows the muscles, another body's
 * download, a failed load, moves that light nothing, TalkBack. Pack tests use build/h3d-test (CI fetches it).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h2400dp")
class Human3dMusclesTest {
    @get:Rule val rule = createComposeRule()
    private val context: Context = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg a: Any) = context.getString(id, *a)
    private val root = File(System.getProperty("kinetry.root") ?: "../..")
    private val packDir = File(root, "build/h3d-test")
    private val requests = ArrayList<String>()
    private var serve: (String) -> ByteArray = { error("no network expected: $it") }
    private lateinit var packs: Human3dPacks

    private val fetcher = object : Fetcher {
        override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
            requests += url
            val all = serve(url)
            val from = (rangeFrom ?: 0L).toInt().coerceAtMost(all.size)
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

    @After fun tearDown() { Human3dPacks.setForTest(null); Human3d.failedThisSession = false }

    private fun needMuscleZips() {
        val ok = File(packDir, "muscles-f.zip").isFile && File(packDir, "muscles-m.zip").isFile
        if (System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "muscles zips missing in $packDir" }
        assumeTrue(ok)
    }

    private fun needMuscleFiles() {
        val ok = File(packDir, "muscles-f/muscles-f-lod0.kmus").isFile
        if (System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "muscles files missing in $packDir" }
        assumeTrue(ok)
    }

    private fun bytesOf(url: String): ByteArray = File(packDir, url.substringAfterLast('/')).readBytes()

    private fun runMuscles(body: Body): ListenableWorker.Result = runBlocking {
        TestListenableWorkerBuilder<Human3dWorker>(context)
            .setInputData(workDataOf(Human3dWorker.KEY_BODY to body.name, Human3dWorker.KEY_KIND to Human3dWorker.KIND_MUSCLES))
            .build().doWork()
    }

    // ---- the pack

    @Test fun theApkCarriesMusclePinsForBothBodiesOnTheAppsOwnRelease() {
        assertNotNull("the trimmed muscles manifest is in the assets", packs.muscles)
        val mm = packs.muscles!!
        for (b in Body.entries) {
            val e = packs.musclesEntry(b)
            assertNotNull("$b: muscles bound to the pinned body", e)
            assertEquals("CC-BY-SA-4.0", e!!.licence)
            assertTrue(e.urls.all { it.startsWith(Human3dManifest.URL_PREFIX + mm.release + "/") })
            assertEquals(mm.bodies.getValue(b.sex).zip.bytes, packs.musclesBytes(b))
            assertTrue(packs.musclesAvailable(b))
            assertFalse(packs.musclesInstalled(b))
        }
        runBlocking { runCatching { packs.loadMuscles(Body.FEMALE, 0) } }
        assertEquals("nothing fetched before a tap", emptyList<String>(), requests)
    }

    @Test fun aMusclesDownloadFetchesOnlyThatPackAndReadsOfflineAtBothLods() {
        needMuscleZips()
        serve = ::bytesOf
        assertTrue(runMuscles(Body.FEMALE) is ListenableWorker.Result.Success)
        assertEquals(listOf("muscles-f.zip"), requests.map { it.substringAfterLast('/') })
        assertTrue(packs.musclesInstalled(Body.FEMALE))
        assertFalse(packs.musclesInstalled(Body.MALE))
        assertFalse("the body pack isn't fetched with it", packs.installed(Body.FEMALE))
        serve = { error("offline") }
        val hi = runBlocking { packs.loadMuscles(Body.FEMALE, 0) }
        val lo = runBlocking { packs.loadMuscles(Body.FEMALE, 1) }
        assertTrue(lo.vertexCount < hi.vertexCount)
        assertEquals(hi.groups, lo.groups)
        val pins = packs.manifest!!.bodies.getValue("f").lods
        assertEquals(pins[0].sha256, hi.skinSha256)
        assertEquals("LOD1 muscles are bound to the LOD1 skin", pins[1].sha256, lo.skinSha256)
        // the installed size counts the muscles too (Settings → 3D view's "3D files on this phone")
        assertTrue(packs.installedBytes() >= packs.musclesBytes(Body.FEMALE)!!)
    }

    @Test fun aCutOrBentMusclesDownloadIsNotInstalledAndTheNextTryFinishes() {
        needMuscleZips()
        var first = true
        serve = { url -> bytesOf(url).let { b -> if (first) { first = false; b.copyOf(b.size / 2) } else b } }
        assertFalse(runMuscles(Body.FEMALE) is ListenableWorker.Result.Success)
        assertFalse(packs.musclesInstalled(Body.FEMALE))
        assertTrue(runMuscles(Body.FEMALE) is ListenableWorker.Result.Success)
        assertTrue(packs.musclesInstalled(Body.FEMALE))
        // a bent byte fails the pin: never kept
        runBlocking { packs.remove() }
        serve = { url -> bytesOf(url).also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() } }
        val r = runMuscles(Body.MALE)
        assertTrue(r is ListenableWorker.Result.Retry || r is ListenableWorker.Result.Failure)
        assertFalse(packs.musclesInstalled(Body.MALE))
        assertTrue(packs.tmpDir.listFiles().orEmpty().none { it.name.startsWith("muscles-m") && !it.name.endsWith(".part") })
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): File {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return File.createTempFile("mus", ".zip").also { it.writeBytes(out.toByteArray()) }
    }

    @Test fun aMusclesZipNeedsItsLicenceAttributionPlainNamesAndPinnedLods() {
        needMuscleFiles()
        val e = packs.musclesEntry(Body.FEMALE)!!
        val d = File(packDir, "muscles-f")
        val all = d.listFiles()!!.filter { it.isFile }.map { it.name to it.readBytes() }
        assertTrue(all.map { it.first }.containsAll(listOf("LICENSE-CC-BY-SA-4.0.txt", "ATTRIBUTION.md", "muscles-f-lod0.kmus", "muscles-f-lod1.kmus")))
        assertTrue("the published files pass", packs.validate(e, zip(*all.toTypedArray())))
        assertFalse("no licence text", packs.validate(e, zip(*all.filter { it.first != "LICENSE-CC-BY-SA-4.0.txt" }.toTypedArray())))
        assertFalse("no attribution", packs.validate(e, zip(*all.filter { it.first != "ATTRIBUTION.md" }.toTypedArray())))
        assertFalse("no LOD1", packs.validate(e, zip(*all.filter { it.first != "muscles-f-lod1.kmus" }.toTypedArray())))
        assertFalse("a stray path", packs.validate(e, zip(*(all + ("../x.kmus" to ByteArray(4))).toTypedArray())))
        assertFalse("a bent LOD", packs.validate(e, zip(*all.map { (n, b) -> n to (if (n.endsWith("lod1.kmus")) b.copyOf().also { it[300] = (it[300] + 1).toByte() } else b) }.toTypedArray())))
        assertFalse("the male pack's files for the female entry", packs.validate(e, zip(*File(packDir, "muscles-m").listFiles()!!.filter { it.isFile }.map { it.name to it.readBytes() }.toTypedArray())))
    }

    @Test fun deleteOrADiscardWhileTheMusclesAreLoadedTakesThemAwayAndKeepsTheBody() {
        needMuscleZips()
        serve = ::bytesOf
        assertTrue(runMuscles(Body.FEMALE) is ListenableWorker.Result.Success)
        runBlocking { packs.loadMuscles(Body.FEMALE, 1) }
        // a discard (the files failed to load): only the muscles go
        runBlocking { packs.discardMuscles(Body.FEMALE) }
        assertFalse(packs.musclesInstalled(Body.FEMALE))
        try { runBlocking { packs.loadMuscles(Body.FEMALE, 1) }; fail("loaded after a discard (cached copy)") } catch (_: IOException) {}
        // install again, load, then Delete in Settings: every 3D file goes, the loaded copy too
        assertTrue(runMuscles(Body.FEMALE) is ListenableWorker.Result.Success)
        runBlocking { packs.loadMuscles(Body.FEMALE, 0) }
        runBlocking { packs.remove() }
        assertFalse(packs.musclesInstalled(Body.FEMALE))
        assertEquals(0L, packs.installedBytes())
        assertTrue(packs.dir.listFiles().orEmpty().none { it.name.startsWith("muscles-") })
        try { runBlocking { packs.loadMuscles(Body.FEMALE, 0) }; fail("loaded after Delete") } catch (_: IOException) {}
    }

    // ---- Muscles mode on the screen

    private val poster = BitmapPainter(Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).asImageBitmap())

    /** Body packs from [FakePacks]; the muscles pack in memory, its download state, and an optional failing load. */
    private class MusclePacks(
        val inner: FakePacks = FakePacks(installedBodies = mutableSetOf(Body.FEMALE, Body.MALE)),
        val muscles: MutableSet<Body> = mutableSetOf(),
        val mp: MutableStateFlow<H3dProgress> = MutableStateFlow(H3dProgress(H3dProgress.State.IDLE)),
        var loadFails: Throwable? = null,
    ) : BodyPackSource by inner {
        val muscleDownloads = ArrayList<Triple<Body, Boolean, Boolean>>()
        val muscleDiscards = ArrayList<Body>()
        override fun musclesAvailable(body: Body) = true
        override fun musclesBytes(body: Body): Long = 979_912L
        override fun musclesInstalled(body: Body) = body in muscles
        override fun musclesProgress(): Flow<H3dProgress> = mp
        override fun downloadMuscles(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) { muscleDownloads += Triple(body, wifiOnly, mobileDataOnce) }
        override fun cancelMuscles() {}
        override suspend fun discardMuscles(body: Body) { muscleDiscards += body; muscles.remove(body) }
        override suspend fun loadMuscles(body: Body, lod: Int): KMuscles = loadFails?.let { throw it } ?: tiny()

        fun tiny(): KMuscles {
            val groups = listOf("rectus_femoris", "gluteus_maximus", "biceps_femoris", "femur")
            return KMuscles(
                3, DoubleArray(9), FloatArray(9) { if (it % 3 == 2) 1f else 0f }, IntArray(12), DoubleArray(12) { if (it % 4 == 0) 1.0 else 0.0 },
                IntArray(9), DoubleArray(9) { 1.0 / 3 }, DoubleArray(3), DoubleArray(3), ByteArray(3), ByteArray(3) { 1 }, ByteArray(9),
                intArrayOf(0, 1, 2), groups, listOf('m', 'm', 'm', 'b'), 3, "0".repeat(64), 1,
            )
        }
    }

    private val squatMain = listOf(Muscle.QUADS to "Quads", Muscle.GLUTES to "Glutes")
    private val squatAlso = listOf(Muscle.HAMSTRINGS to "Hamstrings")

    @Composable
    private fun Header(
        packs: BodyPackSource, settings: FakeSettings,
        main: List<Pair<Muscle, String>> = squatMain, also: List<Pair<Muscle, String>> = squatAlso,
        full: Boolean = false, open: Boolean = false,
    ) {
        KinetryTheme(darkTheme = false) {
            CompositionLocalProvider(LocalH3dPoster provides H3dPosters(poster, poster)) {
                Human3dHeader(
                    "Bodyweight squat", "squat", withoutWeight = false, source = packs, store = settings, gles3 = true,
                    fullScreenOpen = full, primaryMuscles = main, secondaryMuscles = also, musclesOpen = open,
                ) { m -> Box(m.fillMaxWidth().height(200.dp)) { Text("DRAWING") } }
            }
        }
    }

    private fun female() = FakeSettings(Human3dSettings(body = Body.FEMALE, prefer3d = true))
    private fun tapMuscles() { rule.onNodeWithText(s(R.string.h3d_mode_muscles)).performClick(); rule.waitForIdle() }
    private fun shown(text: String, substring: Boolean = false) = rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    @Test fun skinOrMusclesIsKeptAcrossProcessDeathBothWays() {
        val packs = MusclePacks(muscles = mutableSetOf(Body.FEMALE))
        val tester = StateRestorationTester(rule)
        tester.setContent { Header(packs, female()) }
        rule.waitForIdle()
        assertFalse("starts in Skin", shown("Quads"))
        tapMuscles()
        rule.onNodeWithText("Quads").assertIsDisplayed()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertTrue("Muscles after a re-creation", shown("Quads"))
        rule.onNodeWithText(s(R.string.h3d_mode_skin)).performClick(); rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertFalse("Skin after a re-creation", shown("Quads"))
    }

    @Test fun nothingDownloadsBeforeTheTapAndTheTapKeepsTheWifiSetting() {
        val packs = MusclePacks()
        rule.setContent { Header(packs, female()) }
        rule.waitForIdle()
        tapMuscles()
        assertTrue(packs.muscleDownloads.isEmpty())
        rule.onNodeWithText(s(R.string.h3d_muscles_title)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.h3d_not_now)).performClick(); rule.waitForIdle()
        assertFalse("Not now: back to Skin", shown(s(R.string.h3d_muscles_title)))
        assertTrue(packs.muscleDownloads.isEmpty())
        tapMuscles()
        rule.onNodeWithText(s(R.string.h3d_download_size, android.text.format.Formatter.formatShortFileSize(context, 979_912L))).performClick()
        rule.waitForIdle()
        // P1: Wi-Fi only is off by default
        assertEquals(listOf(Triple(Body.FEMALE, false, false)), packs.muscleDownloads)
    }

    @Test fun theCreditShowsOnTheOfferTheViewAndFullScreenAndTheIllustrativeLineWhereverMusclesShow() {
        val credit = s(R.string.h3d_credit_muscles_short)
        val illus = s(R.string.h3d_illustrative)
        // the offer (not on the phone yet)
        val offer = MusclePacks()
        rule.setContent { Header(offer, female(), open = true) }
        rule.waitForIdle()
        assertTrue("offer: credit", shown(credit))
        assertFalse("offer: nothing shown yet, no illustrative line needed", shown(illus))
    }

    @Test fun theViewAndFullScreenCarryTheCreditAndTheIllustrativeLine() {
        val credit = s(R.string.h3d_credit_muscles_short)
        val illus = s(R.string.h3d_illustrative)
        val packs = MusclePacks(muscles = mutableSetOf(Body.FEMALE))
        rule.setContent { Header(packs, female(), full = true, open = true) }
        rule.waitForIdle()
        assertTrue("inline: illustrative", shown(illus))
        assertTrue("inline: credit", shown(credit))
        // full screen (UI critique M4 #3, #4): Skin | Muscles, the legend, "Illustrative, not measured." and a Credits
        // tap that shows the credit (one short line, so big text never stacks words over the body)
        assertTrue("full screen: illustrative", shown(s(R.string.h3d_illustrative_short)))
        assertTrue("full screen: Skin | Muscles too", rule.onAllNodesWithText(s(R.string.h3d_mode_muscles)).fetchSemanticsNodes().size >= 2)
        assertTrue("full screen: the legend too", rule.onAllNodesWithText("Quads").fetchSemanticsNodes().size >= 2)
        rule.onNodeWithText(s(R.string.h3d_credits)).performClick()
        rule.waitForIdle()
        assertTrue("full screen: credit behind its tap", rule.onAllNodesWithText(credit, substring = true).fetchSemanticsNodes().size >= 2)
    }

    @Test fun aMoveThatLightsNothingSaysSoInTheLegendAndToTalkBack() {
        val packs = MusclePacks(muscles = mutableSetOf(Body.FEMALE))
        rule.setContent { Header(packs, female(), main = listOf(Muscle.FULL_BODY to "Full body"), also = listOf(Muscle.CARDIO to "Cardio"), open = true) }
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.h3d_many_muscles)).assertIsDisplayed()
        assertFalse("no pill for a tag that lights nothing", shown("Full body") || shown("Cardio"))
        assertTrue("TalkBack", descriptions().any { it.contains(s(R.string.h3d_view_muscles_many)) })
    }

    @Test fun talkBackHearsTheMainAndAlsoMusclesByName() {
        val packs = MusclePacks(muscles = mutableSetOf(Body.FEMALE))
        rule.setContent { Header(packs, female(), open = true) }
        rule.waitForIdle()
        val d = descriptions().firstOrNull { it.startsWith("3D view of Bodyweight squat") }
        assertNotNull(d)
        assertTrue(d, d!!.contains(s(R.string.h3d_view_muscles_main, "Quads, Glutes")))
        assertTrue(d, d.contains(s(R.string.h3d_view_muscles_also, "Hamstrings")))
    }

    private fun descriptions(): List<String> =
        rule.onAllNodes(SemanticsMatcher("any description") { it.config.contains(SemanticsProperties.ContentDescription) }, useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.ContentDescription] }

    /**
     * The muscles download is one unique work for both bodies, and its progress carries the body it's for; the
     * panel ignores that body. Start the female pack's download, switch to the male body: the male view shows
     * "Downloading… of 0.98 MB" for the other body's pack (and its Cancel cancels the female download).
     */
    @Test fun anotherBodysMusclesDownloadIsNotShownAsThisBodys() {
        val packs = MusclePacks(mp = MutableStateFlow(H3dProgress(H3dProgress.State.RUNNING, 380_000, 979_912L, body = Body.FEMALE)))
        rule.setContent { Header(packs, FakeSettings(Human3dSettings(body = Body.MALE, prefer3d = true)), open = true) }
        rule.waitForIdle()
        assertTrue("the male body's offer", shown(s(R.string.h3d_muscles_title)))
        assertFalse("not the female pack's progress", shown("380", substring = true))
    }

    /**
     * A muscles load that fails on a bad file removes the files (discard) and sets "didn't pass their check", but
     * the same step flips the switch back to Skin, and the offer card that holds that line only shows in Muscles
     * mode: the user taps Muscles, it springs back to Skin with no word.
     */
    @Test fun aMusclesFileThatFailsToLoadIsRemovedAndTheUserIsToldWhy() {
        val packs = MusclePacks(muscles = mutableSetOf(Body.FEMALE), loadFails = IOException("bent kmus"))
        rule.setContent { Header(packs, female()) }
        rule.waitForIdle()
        tapMuscles()
        rule.waitForIdle()
        assertEquals(listOf(Body.FEMALE), packs.muscleDiscards)
        rule.onNodeWithText(s(R.string.h3d_muscles_failed_files)).assertIsDisplayed()
    }

    @Test fun aMusclesLoadThatRunsOutOfMemoryKeepsTheFiles() {
        val packs = MusclePacks(muscles = mutableSetOf(Body.FEMALE), loadFails = OutOfMemoryError("direct buffers"))
        rule.setContent { Header(packs, female()) }
        rule.waitForIdle()
        tapMuscles()
        rule.waitForIdle()
        assertTrue("files kept", packs.muscleDiscards.isEmpty())
        assertFalse("3D itself stays on", Human3d.failedThisSession)
    }
}
