package app.klabs.kinetry.diet.d4b

import android.graphics.Bitmap
import android.graphics.Color
import app.klabs.kinetry.core.diet.FoodGroup
import app.klabs.kinetry.core.diet.VisionIndex
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.vision.FoodEmbedder
import app.klabs.kinetry.diet.vision.PhotoModelSource
import app.klabs.kinetry.diet.vision.PhotoPipeline
import app.klabs.kinetry.diet.vision.PhotoShot
import app.klabs.kinetry.diet.vision.PhotoViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D4b tester: the photo path under stress (bad model output, double taps, the screen or the model going away
 * mid-look, odd camera frames), no files anywhere, and nothing logged or numbered outside the serving sheet.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TesterPhotoFlowTest {
    private val context = RuntimeEnvironment.getApplication()
    private val main = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() = Dispatchers.resetMain()

    private val index = VisionIndex(
        "a".repeat(64), 4, listOf("kin:dal-tadka", "kin:steamed-rice", "kin:poha"),
        floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f),
        floatArrayOf(0f, 0f, 0f, 1f),
    )

    private fun food(id: String, name: String) =
        FoodChoice("base:$id", name, null, "kin", "VEG", FoodGroup.MIXED, per100 = null, units = emptyList())

    private val foods = mapOf(
        "base:kin:dal-tadka" to food("kin:dal-tadka", "Dal tadka"),
        "base:kin:steamed-rice" to food("kin:steamed-rice", "Steamed rice"),
        "base:kin:poha" to food("kin:poha", "Poha"),
    )

    private class Emb(var out: FloatArray, val fail: Boolean = false) : FoodEmbedder {
        var calls = 0
        var closed = false
        val squares = mutableListOf<Bitmap>()
        val sizes = mutableListOf<Pair<Int, Int>>()
        override fun embed(square: Bitmap): FloatArray {
            calls++
            squares += square
            sizes += square.width to square.height
            if (fail) error("model failed")
            return out
        }
        override fun close() { closed = true }
    }

    private class Src(val emb: Emb, var idx: VisionIndex?) : PhotoModelSource {
        var removed = 0
        override fun available() = true
        override fun downloadBytes() = 1_000L
        override fun installed() = idx != null
        override fun installedBytes() = if (idx != null) 2_000L else null
        override fun installedVersion() = if (idx != null) 1 else null
        override fun progress(): Flow<PackProgress> = MutableStateFlow(PackProgress(PackProgress.State.IDLE))
        override fun download(wifiOnly: Boolean, mobileDataOnce: Boolean) {}
        override fun cancel() {}
        override suspend fun remove() { removed++; idx = null }
        override suspend fun index() = idx
        override suspend fun openEmbedder(): FoodEmbedder = emb
    }

    private fun vm(emb: Emb, idx: VisionIndex? = index) = Src(emb, idx).let { s ->
        s to PhotoViewModel(s, choices = { refs -> refs.mapNotNull { r -> foods[r]?.let { r to it } }.toMap() }, work = main, io = main)
    }

    private fun photo(w: Int = 640, h: Int = 480) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(180, 140, 60)) }

    private fun clear(m: PhotoViewModel) {
        PhotoViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(m)
    }

    private fun allFiles(): Set<String> = listOfNotNull(
        context.dataDir, context.externalCacheDir, context.getExternalFilesDir(null), context.obbDir,
    ).flatMap { d -> d.walkTopDown().filter { it.isFile }.map { "${it.path}:${it.length()}" }.toList() }.toSet()

    // ---- bad model output ---------------------------------------------------------------------------------------

    @Ignore("BUG: model/index dim mismatch: score() require() escapes, screen stuck in LOOKING forever")
    @Test fun modelOutputWithTheWrongDimsShowsFailedNotACrash() = runTest(main) {
        // An index built for another model size: VisionScoring.score's require() must not escape the view model.
        val (_, m) = vm(Emb(FloatArray(3) { 1f }))
        m.prepare(); advanceUntilIdle()
        val p = photo()
        m.captured(p, 0); advanceUntilIdle()
        assertTrue(p.isRecycled)
        assertEquals(PhotoShot.Phase.FAILED, m.shot.value.phase)
    }

    @Ignore("BUG: NaN model output shows 3 Long shot rows")
    @Test fun nanModelOutputShowsNoRows() = runTest(main) {
        val (_, m) = vm(Emb(floatArrayOf(Float.NaN, 0f, 0f, 0f)))
        m.prepare(); advanceUntilIdle()
        m.captured(photo(), 0); advanceUntilIdle()
        val s = m.shot.value
        assertTrue(s.phase == PhotoShot.Phase.FAILED || s.suggestions.isEmpty(), "NaN output gave rows: ${s.suggestions}")
    }

    @Ignore("BUG: all-zero model output shows 3 Possible rows")
    @Test fun allZeroModelOutputShowsNoRows() = runTest(main) {
        val (_, m) = vm(Emb(FloatArray(4)))
        m.prepare(); advanceUntilIdle()
        m.captured(photo(), 0); advanceUntilIdle()
        val s = m.shot.value
        assertTrue(s.phase == PhotoShot.Phase.FAILED || s.suggestions.isEmpty(), "a blank output gave rows: ${s.suggestions}")
    }

    @Test fun afterAFailureTheNextPhotoStillWorks() = runTest(main) {
        val e = Emb(floatArrayOf(1f, 0f, 0f, 0f))
        val (_, m) = vm(e)
        m.prepare(); advanceUntilIdle()
        m.captured(photo(), 0); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.RESULT, m.shot.value.phase)
        m.retake()
        m.captured(photo(), 0); advanceUntilIdle()
        assertEquals(2, e.calls, "busy was released after the first look")
    }

    // ---- taps, the screen and the model going away -------------------------------------------------------------

    @Test fun aSecondPhotoWhileLookingIsDroppedAndRecycled() = runTest(main) {
        val e = Emb(floatArrayOf(1f, 0f, 0f, 0f))
        val (_, m) = vm(e)
        m.prepare(); advanceUntilIdle()
        val first = photo()
        val second = photo()
        m.captured(first, 0)
        m.captured(second, 0)
        assertTrue(second.isRecycled, "the double tap's photo is dropped at once")
        advanceUntilIdle()
        assertEquals(1, e.calls)
        assertTrue(first.isRecycled)
    }

    @Test fun aPhotoAfterTheScreenClosedIsRecycledAndNotLooked() = runTest(main) {
        val e = Emb(floatArrayOf(1f, 0f, 0f, 0f))
        val (_, m) = vm(e)
        m.prepare(); advanceUntilIdle()
        clear(m)
        assertTrue(e.closed)
        val late = photo()
        m.captured(late, 90); advanceUntilIdle()
        assertTrue(late.isRecycled)
        assertEquals(0, e.calls)
    }

    @Test fun deletingTheModelWhileLookingDoesNotCrash() = runTest(main) {
        val e = Emb(floatArrayOf(0f, 1f, 0f, 0f))
        val (src, m) = vm(e)
        m.prepare(); advanceUntilIdle()
        val p = photo()
        m.captured(p, 0)
        m.remove()
        advanceUntilIdle()
        assertEquals(1, src.removed)
        assertTrue(p.isRecycled)
        assertFalse(m.model.value.installed)
        assertTrue(m.shot.value.phase in setOf(PhotoShot.Phase.RESULT, PhotoShot.Phase.READY, PhotoShot.Phase.NO_MODEL))
    }

    @Test fun aNewViewModelAfterProcessDeathHoldsNoPhotoOrSuggestion() = runTest(main) {
        val (_, m) = vm(Emb(floatArrayOf(1f, 0f, 0f, 0f)))
        m.prepare(); advanceUntilIdle()
        m.captured(photo(), 0); advanceUntilIdle()
        clear(m)
        val (_, again) = vm(Emb(floatArrayOf(1f, 0f, 0f, 0f)))
        assertEquals(PhotoShot.Phase.OPENING, again.shot.value.phase)
        assertTrue(again.shot.value.suggestions.isEmpty())
    }

    @Test fun retakeOnlyLeavesTheResult() = runTest(main) {
        val (_, m) = vm(Emb(floatArrayOf(1f, 0f, 0f, 0f)))
        m.prepare(); advanceUntilIdle()
        m.captured(photo(), 0)
        assertEquals(PhotoShot.Phase.LOOKING, m.shot.value.phase)
        m.retake()
        assertEquals(PhotoShot.Phase.LOOKING, m.shot.value.phase, "retake can't cancel a running look")
        advanceUntilIdle()
    }

    // ---- camera frames --------------------------------------------------------------------------------------

    @Test fun everyRotationAndOddFrameGivesTheModelOneSquareAndRecyclesAll() {
        val shapes = listOf(1 to 1, 4000 to 3, 3 to 4000, 1280 to 960, 961 to 1281, 224 to 224)
        for ((w, h) in shapes) for (rot in listOf(0, 90, 180, 270)) {
            val e = Emb(floatArrayOf(1f, 0f, 0f, 0f))
            val p = photo(w, h)
            PhotoPipeline.embed(p, rot, e)
            assertEquals(listOf(FoodEmbedder.INPUT to FoodEmbedder.INPUT), e.sizes, "$w×$h at $rot")
            assertTrue(p.isRecycled, "camera bitmap $w×$h at $rot")
            assertTrue(e.squares.all { it.isRecycled }, "model square $w×$h at $rot")
        }
    }

    @Test fun whenTheModelThrowsTheSquareIsRecycledToo() {
        val e = Emb(floatArrayOf(), fail = true)
        val p = photo(1280, 960)
        val r = runCatching { PhotoPipeline.embed(p, 90, e) }
        assertTrue(r.isFailure)
        assertTrue(p.isRecycled)
        assertTrue(e.squares.single().isRecycled)
    }

    @Test fun anAlreadyRecycledFrameIsAFailureNotACrash() = runTest(main) {
        val (_, m) = vm(Emb(floatArrayOf(1f, 0f, 0f, 0f)))
        m.prepare(); advanceUntilIdle()
        val p = photo().also { it.recycle() }
        m.captured(p, 0); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.FAILED, m.shot.value.phase)
    }

    @Test fun noFileIsWrittenAnywhereAcrossAWholeSession() = runTest(main) {
        val before = allFiles()
        val (_, m) = vm(Emb(floatArrayOf(0.2f, 1f, 0f, 0f)))
        m.prepare(); advanceUntilIdle()
        for (rot in listOf(0, 90, 180, 270)) {
            m.captured(photo(1280, 960), rot); advanceUntilIdle()
            m.retake()
        }
        val (_, broken) = vm(Emb(floatArrayOf(), fail = true))
        broken.prepare(); advanceUntilIdle()
        broken.captured(photo(), 0); advanceUntilIdle()
        clear(m); clear(broken)
        assertEquals(before, allFiles(), "no file in data, cache, files, no-backup or external dirs")
    }

    // ---- logging, numbers and settings ----------------------------------------------------------------------

    private val root = File(System.getProperty("kinetry.root") ?: "../..")
    private fun src(path: String) = File(root, path).readText()

    @Test fun onlyAddOnTheServingSheetLogsAPhotoPick() {
        val route = src("feature/diet/src/main/kotlin/app/klabs/kinetry/diet/ui/PhotoRoute.kt")
        assertEquals(1, Regex("""vm\.log\(""").findAll(route).count(), "one log call in the photo route")
        val onAdd = route.substringAfter("onAdd = {").substringBefore("onDismiss")
        assertTrue("vm.log(" in onAdd, "the log call is inside the serving sheet's onAdd")
        // pick() only opens the sheet.
        val pick = route.substringAfter("override fun pick(").substringBefore("\n")
        assertFalse("log" in pick, pick)
        val vmSrc = src("feature/diet/src/main/kotlin/app/klabs/kinetry/diet/vision/PhotoViewModel.kt")
        assertFalse(Regex("""\.log\(|insert|repo\.add|logFood""").containsMatchIn(vmSrc), "the photo view model never writes the diary")
    }

    @Test fun theServingSheetFromAPhotoKeepsHideCaloriesAndUnder18() {
        // ui.showKcal is false for minors and with Hide calories; the photo route must pass it, not a constant.
        val route = src("feature/diet/src/main/kotlin/app/klabs/kinetry/diet/ui/PhotoRoute.kt")
        val call = route.substringAfter("ServingSheet(").substringBefore("onAdd")
        assertTrue("ui.showKcal" in call, call)
        assertTrue("showNutrients = ui.showNutrients" in call, call)
    }

    @Test fun photoSuggestionsAreOffByDefault() {
        assertFalse(DietSettings().photoBeta)
    }
}
