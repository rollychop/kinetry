package app.klabs.kinetry.diet.d4b

import android.graphics.Bitmap
import android.graphics.Color
import app.klabs.kinetry.core.diet.FoodGroup
import app.klabs.kinetry.core.diet.VisionIndex
import app.klabs.kinetry.core.diet.VisionScoring
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.vision.FoodEmbedder
import app.klabs.kinetry.diet.vision.PhotoModelSource
import app.klabs.kinetry.diet.vision.PhotoPipeline
import app.klabs.kinetry.diet.vision.PhotoShot
import app.klabs.kinetry.diet.vision.PhotoViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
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

/** Photo suggestions' view model and photo path with a fake embedder (no model, no camera, no network). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PhotoViewModelTest {
    private val context = RuntimeEnvironment.getApplication()
    private val main = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() = Dispatchers.resetMain()

    /** Three dishes on three axes and one non-food prompt on the fourth. */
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

    private class FakeEmbedder(var out: FloatArray) : FoodEmbedder {
        var closed = false
        val seen = mutableListOf<Pair<Int, Int>>()
        override fun embed(square: Bitmap): FloatArray { seen += square.width to square.height; return out }
        override fun close() { closed = true }
    }

    private inner class FakeSource(val embedder: FakeEmbedder, var idx: VisionIndex? = index) : PhotoModelSource {
        var downloads = 0
        var opens = 0
        override fun available() = true
        override fun downloadBytes() = 18_000_000L
        override fun installed() = idx != null
        override fun installedBytes() = 19_000_000L
        override fun installedVersion() = 1
        override fun progress(): Flow<PackProgress> = MutableStateFlow(PackProgress(PackProgress.State.IDLE))
        override fun download(wifiOnly: Boolean, mobileDataOnce: Boolean) { downloads++ }
        override fun cancel() {}
        override suspend fun remove() { idx = null }
        override suspend fun index() = idx
        override suspend fun openEmbedder(): FoodEmbedder { opens++; return embedder }
    }

    private fun vm(src: FakeSource, choices: Map<String, FoodChoice> = foods) =
        PhotoViewModel(src, choices = { refs -> refs.mapNotNull { r -> choices[r]?.let { r to it } }.toMap() }, work = main, io = main)

    private fun photo(w: Int = 640, h: Int = 480) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 120, 40)) }

    private fun filesNow(): Set<String> = listOf(context.filesDir, context.cacheDir, context.noBackupFilesDir, context.externalCacheDir)
        .filterNotNull().flatMap { d -> d.walkTopDown().filter { it.isFile }.map { it.path }.toList() }.toSet()

    @Test fun topSuggestionsRankedAndNamedInWords() = runTest(main) {
        val e = FakeEmbedder(floatArrayOf(0.2f, 1f, 0.1f, 0f))
        val src = FakeSource(e)
        val m = vm(src)
        m.prepare(); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.READY, m.shot.value.phase)
        val p = photo()
        m.captured(p, 90); advanceUntilIdle()
        val s = m.shot.value
        assertEquals(PhotoShot.Phase.RESULT, s.phase)
        assertEquals(listOf("Steamed rice", "Dal tadka", "Poha"), s.suggestions.map { it.choice.name })
        assertEquals(VisionScoring.Match.CLOSE, s.suggestions[0].match)
        assertFalse(s.notFood)
        // The model got the centre square at its input size; the camera bitmap is gone.
        assertEquals(listOf(FoodEmbedder.INPUT to FoodEmbedder.INPUT), e.seen)
        assertTrue(p.isRecycled)
    }

    @Test fun nonFoodLine() = runTest(main) {
        val m = vm(FakeSource(FakeEmbedder(floatArrayOf(0.1f, 0.1f, 0f, 1f))))
        m.prepare(); advanceUntilIdle()
        m.captured(photo(), 0); advanceUntilIdle()
        assertTrue(m.shot.value.notFood)
    }

    @Test fun dishesMissingFromThePackAreNeverSuggested() = runTest(main) {
        val m = vm(FakeSource(FakeEmbedder(floatArrayOf(1f, 0.5f, 0f, 0f))), foods - "base:kin:dal-tadka")
        m.prepare(); advanceUntilIdle()
        m.captured(photo(), 0); advanceUntilIdle()
        assertEquals(listOf("Steamed rice", "Poha"), m.shot.value.suggestions.map { it.choice.name })
    }

    @Test fun photoIsDiscardedAndNoFileWritten() = runTest(main) {
        val before = filesNow()
        val m = vm(FakeSource(FakeEmbedder(floatArrayOf(1f, 0f, 0f, 0f))))
        m.prepare(); advanceUntilIdle()
        val p = photo(1280, 960)
        m.captured(p, 270); advanceUntilIdle()
        assertTrue(p.isRecycled)
        assertEquals(before, filesNow(), "a photo must never be written to a file")
    }

    @Test fun photoRecycledEvenWhenRefusedOrFailing() = runTest(main) {
        // Not prepared yet: refused, still recycled.
        val m = vm(FakeSource(FakeEmbedder(floatArrayOf(1f, 0f, 0f, 0f))))
        val early = photo()
        m.captured(early, 0)
        assertTrue(early.isRecycled)
        // The embedder throws: FAILED, recycled.
        val broken = object : FoodEmbedder {
            override fun embed(square: Bitmap): FloatArray = error("boom")
            override fun close() {}
        }
        val m2 = PhotoViewModel(object : PhotoModelSource by FakeSource(FakeEmbedder(floatArrayOf())) {
            override suspend fun openEmbedder(): FoodEmbedder = broken
        }, choices = { foods }, work = main, io = main)
        m2.prepare(); advanceUntilIdle()
        val p = photo()
        m2.captured(p, 0); advanceUntilIdle()
        assertTrue(p.isRecycled)
        assertEquals(PhotoShot.Phase.FAILED, m2.shot.value.phase)
    }

    @Test fun noModelOrNoFoodData() = runTest(main) {
        val noIndex = vm(FakeSource(FakeEmbedder(floatArrayOf()), idx = null))
        noIndex.prepare(); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.NO_MODEL, noIndex.shot.value.phase)
        val src = FakeSource(FakeEmbedder(floatArrayOf()))
        val noFoods = vm(src, emptyMap())
        noFoods.prepare(); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.NO_MODEL, noFoods.shot.value.phase)
        assertEquals(0, src.opens, "the model isn't opened when nothing could be suggested")
    }

    @Test fun modelOpenedOnceAndClosedWhenTheScreenGoes() = runTest(main) {
        val e = FakeEmbedder(floatArrayOf(1f, 0f, 0f, 0f))
        val src = FakeSource(e)
        val m = vm(src)
        m.prepare(); m.prepare(); advanceUntilIdle()
        assertEquals(1, src.opens)
        m.captured(photo(), 0)
        // Cleared while the photo is being looked at: closed once the look ends, not under it.
        callOnCleared(m)
        assertFalse(e.closed)
        advanceUntilIdle()
        assertTrue(e.closed)
    }

    @Test fun retakeGoesBackToReady() = runTest(main) {
        val m = vm(FakeSource(FakeEmbedder(floatArrayOf(1f, 0f, 0f, 0f))))
        m.prepare(); advanceUntilIdle()
        m.captured(photo(), 0); advanceUntilIdle()
        m.retake()
        assertEquals(PhotoShot.Phase.READY, m.shot.value.phase)
        assertTrue(m.shot.value.suggestions.isEmpty())
    }

    @Test fun nothingIsDownloadedWithoutTheTap() = runTest(main) {
        val src = FakeSource(FakeEmbedder(floatArrayOf()), idx = null)
        val m = vm(src)
        advanceUntilIdle()
        assertEquals(0, src.downloads)
        assertTrue(m.model.value.available)
        m.download(wifiOnly = true)
        assertEquals(1, src.downloads)
    }

    @Test fun squareIsTheCentreTurnedUpright() {
        val p = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        // Left and right thirds red, centre green: the square keeps the centre only.
        for (x in 0 until 400) for (y in 0 until 200) p.setPixel(x, y, if (x in 100 until 300) Color.GREEN else Color.RED)
        val sq = PhotoPipeline.square(p, 90)
        assertEquals(FoodEmbedder.INPUT, sq.width)
        assertEquals(FoodEmbedder.INPUT, sq.height)
        assertEquals(Bitmap.Config.ARGB_8888, sq.config)
        assertEquals(Color.GREEN, sq.getPixel(5, 5))
        assertEquals(Color.GREEN, sq.getPixel(FoodEmbedder.INPUT - 5, FoodEmbedder.INPUT - 5))
    }

    @Test fun captureUsesTheInMemoryCallbackOnly() {
        // No OutputFileOptions anywhere in the photo path: the camera never writes a file.
        val root = File(System.getProperty("kinetry.root") ?: "../..")
        val src = listOf("PhotoRoute.kt", "PhotoScreens.kt").map { File(root, "feature/diet/src/main/kotlin/app/klabs/kinetry/diet/ui/$it").readText() } +
            File(root, "feature/diet/src/main/kotlin/app/klabs/kinetry/diet/vision").listFiles()!!.map { it.readText() }
        val writes = Regex("""OutputFileOptions\.Builder|FileOutputStream\(|\.compress\(|MediaStore""")
        assertTrue(src.none { writes.containsMatchIn(it) })
        assertTrue(src.any { "OnImageCapturedCallback" in it })
    }

    // ---- reviews/d4b-code-review.md F2, F3: the screen closing at the wrong moment ---------------------------------

    /** A view model owned by a store, so [ViewModelStore.clear] does what leaving the screen does (scope, then onCleared). */
    private fun owned(src: PhotoModelSource, store: ViewModelStore): PhotoViewModel =
        ViewModelProvider.create(store, viewModelFactory {
            initializer { PhotoViewModel(src, choices = { refs -> refs.mapNotNull { r -> foods[r]?.let { r to it } }.toMap() }, work = main, io = main) }
        })[PhotoViewModel::class]

    @Test fun leavingWhileTheModelOpensClosesItWhenTheOpenEnds() = runTest(main) {
        val e = FakeEmbedder(floatArrayOf(1f, 0f, 0f, 0f))
        val gate = CompletableDeferred<Unit>()
        val src = object : PhotoModelSource by FakeSource(e) {
            override suspend fun openEmbedder(): FoodEmbedder { gate.await(); return e }
        }
        val store = ViewModelStore()
        val m = owned(src, store)
        m.prepare(); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.OPENING, m.shot.value.phase)
        store.clear() // Back while the model opens
        gate.complete(Unit); advanceUntilIdle()
        assertTrue(e.closed, "the model that finished opening after the screen left is closed, not leaked")
        assertFalse(m.embedderOpen())
    }

    @Test fun leavingBeforeTheOpenStartsNeverOpensTheModel() = runTest(main) {
        val src = FakeSource(FakeEmbedder(floatArrayOf(1f, 0f, 0f, 0f)))
        val store = ViewModelStore()
        val m = owned(src, store)
        m.prepare()
        store.clear(); advanceUntilIdle()
        assertEquals(0, src.opens)
    }

    @Test fun aPhotoThatLandsAsTheScreenClosesIsRecycledAndTheModelClosed() = runTest(main) {
        val e = FakeEmbedder(floatArrayOf(1f, 0f, 0f, 0f))
        val m = vm(FakeSource(e))
        m.prepare(); advanceUntilIdle()
        // ViewModel.clear cancels the scope first and calls onCleared after; the camera's callback lands in between.
        m.viewModelScope.cancel()
        val p = photo()
        m.captured(p, 0)
        callOnCleared(m)
        advanceUntilIdle()
        assertTrue(p.isRecycled, "the photo is freed even though the look never ran")
        assertTrue(e.closed, "and the model is closed: busy was released")
        assertFalse(m.embedderOpen())
    }

    @Test fun tryAgainReopensAModelThatFailedToOpen() = runTest(main) {
        val e = FakeEmbedder(floatArrayOf(1f, 0f, 0f, 0f))
        var fail = true
        val src = object : PhotoModelSource by FakeSource(e) {
            override suspend fun openEmbedder(): FoodEmbedder = if (fail) throw OutOfMemoryError("test") else e
        }
        val m = PhotoViewModel(src, choices = { foods }, work = main, io = main)
        m.prepare(); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.FAILED, m.shot.value.phase, "even an OutOfMemoryError while opening is FAILED, not a crash")
        fail = false
        m.retry(); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.READY, m.shot.value.phase)
        assertTrue(m.embedderOpen())
    }

    @Test fun aDoubleTapOnTryAgainOpensTheModelOnce() = runTest(main) {
        val opened = mutableListOf<FakeEmbedder>()
        var fail = true
        val gate = CompletableDeferred<Unit>()
        val src = object : PhotoModelSource by FakeSource(FakeEmbedder(floatArrayOf())) {
            override suspend fun openEmbedder(): FoodEmbedder {
                if (fail) throw OutOfMemoryError("test")
                gate.await()
                return FakeEmbedder(floatArrayOf(1f, 0f, 0f, 0f)).also { opened += it }
            }
        }
        val m = PhotoViewModel(src, choices = { foods }, work = main, io = main)
        m.prepare(); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.FAILED, m.shot.value.phase)
        fail = false
        m.retry(); m.retry() // two taps in one frame
        advanceUntilIdle()
        assertEquals(PhotoShot.Phase.OPENING, m.shot.value.phase)
        gate.complete(Unit); advanceUntilIdle()
        assertEquals(1, opened.size, "the second tap while opening doesn't start another open")
        assertEquals(PhotoShot.Phase.READY, m.shot.value.phase)
        assertTrue(m.embedderOpen())
        m.retry(); advanceUntilIdle()
        assertEquals(1, opened.size, "Try again with a model already open doesn't reopen it")
    }

    @Test fun tryAgainAfterAFailedPhotoGoesBackToTheCamera() = runTest(main) {
        val bad = object : FoodEmbedder {
            var n = 0
            override fun embed(square: Bitmap): FloatArray { n++; throw OutOfMemoryError("test") }
            override fun close() {}
        }
        val m = PhotoViewModel(object : PhotoModelSource by FakeSource(FakeEmbedder(floatArrayOf())) {
            override suspend fun openEmbedder(): FoodEmbedder = bad
        }, choices = { foods }, work = main, io = main)
        m.prepare(); advanceUntilIdle()
        val p = photo()
        m.captured(p, 0); advanceUntilIdle()
        assertTrue(p.isRecycled)
        assertEquals(PhotoShot.Phase.FAILED, m.shot.value.phase)
        m.retry(); advanceUntilIdle()
        assertEquals(PhotoShot.Phase.READY, m.shot.value.phase)
    }

    @Test fun bigPhotosAreHalvedBeforeTheLastScale() {
        // reviews/d4b-code-review.md F9: 1280×960 → 640×480 → 320×240, then 240 → 224 (under 2×).
        val p = Bitmap.createBitmap(1280, 960, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val sq = PhotoPipeline.square(p, 0)
        assertEquals(FoodEmbedder.INPUT to FoodEmbedder.INPUT, sq.width to sq.height)
        assertEquals(Color.BLUE, sq.getPixel(100, 100))
        assertFalse(p.isRecycled, "the camera's bitmap is the caller's to recycle")
    }

    @Test fun switchingPhotoOffStopsTheDownloadFirst() {
        // reviews/d4b-code-review.md F11: Settings' switch, as DietEntry wires it.
        val calls = mutableListOf<String>()
        app.klabs.kinetry.diet.photoToggle(false, cancel = { calls += "cancel" }) { calls += "save $it" }
        assertEquals(listOf("cancel", "save false"), calls)
        calls.clear()
        app.klabs.kinetry.diet.photoToggle(true, cancel = { calls += "cancel" }) { calls += "save $it" }
        assertEquals(listOf("save true"), calls, "switching on starts nothing")
    }

    private fun callOnCleared(vm: PhotoViewModel) {
        val m = PhotoViewModel::class.java.getDeclaredMethod("onCleared")
        m.isAccessible = true
        m.invoke(vm)
    }
}
