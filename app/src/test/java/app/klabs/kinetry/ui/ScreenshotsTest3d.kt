package app.klabs.kinetry.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.klabs.kinetry.human3d.Body
import app.klabs.kinetry.human3d.BodyPackSource
import app.klabs.kinetry.human3d.H3dError
import app.klabs.kinetry.human3d.H3dPosters
import app.klabs.kinetry.human3d.H3dProgress
import app.klabs.kinetry.human3d.H3dSettingsSource
import app.klabs.kinetry.human3d.H3dWait
import app.klabs.kinetry.human3d.Human3d
import app.klabs.kinetry.human3d.Human3dSettings
import app.klabs.kinetry.human3d.Human3dSettingsScreen
import app.klabs.kinetry.human3d.Human3dTestHooks
import app.klabs.kinetry.human3d.LocalH3dPoster
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.screens.ExerciseDetailScreen
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The 3D view (M2): the detail screen's Drawing | 3D switch, the first-open card, download states, the view and
 * the full-screen viewer, and Settings → 3D view. Robolectric can't run GL, so the view shows an llvmpipe render of
 * the same scene (tools/render-test, committed in test resources) in place of the surface (R11c).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTest3d(look: Look) : H3dShots(look, "") {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = listOf(Look.LIGHT, Look.DARK).map { arrayOf<Any>(it) }
    }
}

/** The same at 1.6× text. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ScreenshotsTest3dBig : H3dShots(Look.BIG, "")

/** Hindi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTest3dHindi : H3dShots(Look.LIGHT, "hindi")

abstract class H3dShots(private val look: Look, private val lang: String) {
    @get:Rule val rule = createComposeRule()

    private class Packs(
        bodies: Set<Body> = emptySet(),
        val p: H3dProgress = H3dProgress(H3dProgress.State.IDLE),
        /** The files on the phone fail to load (F2): the card removes them and offers the download again. */
        val failLoad: Boolean = false,
        /** M4: the muscles pack is on the phone for these bodies, and its download state. */
        val muscles: Set<Body> = emptySet(),
        val mp: H3dProgress = H3dProgress(H3dProgress.State.IDLE),
        /** P1: Android's Data Saver is on (a wait for Wi-Fi says why), and when the index was last checked. */
        val saver: Boolean = false,
        val checked: Long = 0,
        /** Fix round 1 (U-B2): a build with a trusted key (Check now shows); today's build has none. */
        val canCheck: Boolean = false,
        /** P2 fix round 1: a Cancel held the download (it waits for a tap); the move files are on the phone. */
        val held: Boolean = false,
        val movesHere: Boolean = true,
    ) : BodyPackSource {
        override fun heldForTap() = held
        override fun moveInstalled(body: Body, lod: Int, ref: app.klabs.kinetry.core.packs.ContentIndex.MoveRef) = movesHere
        override fun movesMissingBytes(body: Body): Long = if (movesHere) 0 else MOVES_BYTES
        override fun dataSaverOn() = saver
        override fun lastChecked() = checked
        override fun canCheck() = canCheck
        override fun musclesAvailable(body: Body) = true
        override fun musclesBytes(body: Body): Long = MUSCLES_BYTES
        override fun musclesInstalled(body: Body) = body in muscles
        override fun musclesProgress(): Flow<H3dProgress> = MutableStateFlow(mp)
        override fun downloadMuscles(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) {}
        // a stand-in with the pack's group names: the poster shows the muscles, the legend comes from the exercise
        override suspend fun loadMuscles(body: Body, lod: Int): app.klabs.kinetry.core.human3d.KMuscles = tinyMuscles()
        val bodies = bodies.toMutableSet()
        override suspend fun discard(body: Body) { bodies.remove(body) }
        override fun available() = true
        // the sizes the pinned manifest gives (body zip + studio light), as the app's own source reads them
        override fun downloadBytes(body: Body): Long = pinnedBytes(body) + probeBytes
        override fun installed(body: Body) = body in bodies
        override fun installedBytes(): Long = bodies.sumOf { pinnedBytes(it) } + if (bodies.isEmpty()) 0 else probeBytes
        override fun progress(): Flow<H3dProgress> = MutableStateFlow(p)
        override fun download(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) {}
        override fun cancel() {}
        override suspend fun remove() {}
        override suspend fun load(body: Body, lod: Int): HumanRenderer.Assets =
            if (failLoad) throw java.io.IOException("bent file") else awaitCancellation()
        // P2: the moves the bundled index lists, their baked files read from the repository
        override fun moveFor(exerciseId: String?, archetype: String?) = index.moveFor(exerciseId, archetype)
        override suspend fun loadMove(body: Body, lod: Int, ref: app.klabs.kinetry.core.packs.ContentIndex.MoveRef): app.klabs.kinetry.core.human3d.Move3d {
            if (!movesHere) throw app.klabs.kinetry.human3d.MoveUnavailable("not downloaded yet", missing = true)
            val f = index.moves.getValue(ref.id).files.getValue(app.klabs.kinetry.core.packs.ContentIndex.variant(body.sex, lod))
            return app.klabs.kinetry.core.human3d.KMove.read(java.io.File(repo, "tools/content/moves/${f.file}").readBytes(), ref.id)
        }
        override fun moveCredits() = index.credits.values.toList()
    }

    private companion object Pins {
        /** The pinned muscles-f.zip (muscles3d-v3): the size the button shows. */
        const val MUSCLES_BYTES = 982_457L
        /** About the female body's 35 move and prop files (the bundled index's sizes, rounded). */
        const val MOVES_BYTES = 197_000L

        fun tinyMuscles(): app.klabs.kinetry.core.human3d.KMuscles {
            val groups = listOf("rectus_femoris", "gluteus_maximus", "femur")
            return app.klabs.kinetry.core.human3d.KMuscles(
                3, DoubleArray(9), FloatArray(9) { if (it % 3 == 2) 1f else 0f }, IntArray(12), DoubleArray(12) { if (it % 4 == 0) 1.0 else 0.0 },
                IntArray(9), DoubleArray(9) { 1.0 / 3 }, DoubleArray(3), DoubleArray(3), ByteArray(3), ByteArray(3) { 1 }, ByteArray(9),
                intArrayOf(0, 1, 2), groups, listOf('m', 'm', 'b'), 3, "0".repeat(64), 1,
            )
        }
        val repo: java.io.File by lazy {
            var dir: java.io.File? = java.io.File("").absoluteFile
            while (dir != null && !java.io.File(dir, "tools/human3d/human3d-manifest.json").isFile) dir = dir.parentFile
            dir ?: java.io.File(".")
        }
        private val manifest: String by lazy { java.io.File(repo, "tools/human3d/human3d-manifest.json").readText() }
        val index by lazy { app.klabs.kinetry.core.packs.ContentIndex.parse(java.io.File(repo, "tools/content/index-payload.json").readBytes(), 1) }
        private val parsed by lazy { app.klabs.kinetry.core.human3d.Human3dManifest.parse(manifest) }
        fun pinnedBytes(b: Body): Long = parsed.bodies.getValue(b.sex).zip.bytes
        val probeBytes: Long get() = parsed.probe.bytes
    }

    private class Settings(s: Human3dSettings) : H3dSettingsSource {
        val state = MutableStateFlow(s)
        override val settings: Flow<Human3dSettings> = state
        override suspend fun update(change: (Human3dSettings) -> Human3dSettings) { state.value = change(state.value) }
    }

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
        Human3dTestHooks.gles3 = true
    }

    @After fun clear() {
        Human3dTestHooks.source = null; Human3dTestHooks.settings = null; Human3dTestHooks.gles3 = null
        Human3d.failedThisSession = false
    }

    private fun painter(name: String) = BitmapPainter(
        BitmapFactory.decodeStream(javaClass.getResourceAsStream("/h3d/$name.jpg")!!).asImageBitmap(),
    )

    /** [poster]: the move the poster shows ("" the squat; M3: "curl", "walk"). */
    private fun shot(name: String, before: () -> Unit = {}, poster: String = "", content: @Composable () -> Unit) {
        val dark = look.dark
        val l = if (dark) "dark" else "light"
        val pre = if (poster.isEmpty()) "poster" else "poster-$poster"
        // at 1.6x text the full-screen poster is framed for the taller bottom bars (the live camera takes the measured inset)
        val full = if (look == Look.BIG && javaClass.getResource("/h3d/$pre-full-big-$l.jpg") != null) "$pre-full-big-$l" else "$pre-full-$l"
        // M4: the Muscles mode posters (llvmpipe renders of the squat's bottom with its highlight), when committed
        val has = { n: String -> javaClass.getResource("/h3d/$n.jpg") != null }
        val mInline = "poster-muscles-inline-$l"
        val mFull = if (look == Look.BIG && has("poster-muscles-full-big-$l")) "poster-muscles-full-big-$l" else "poster-muscles-full-$l"
        val posters = H3dPosters(
            painter("$pre-inline-$l"), painter(full),
            muscles = if (has(mInline)) painter(mInline) else null, musclesFull = if (has(mFull)) painter(mFull) else null,
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = dark, reduceMotion = ReduceMotionChoice.OFF) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true, LocalH3dPoster provides posters) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        before()
        rule.mainClock.advanceTimeBy(1_000)
        val suffix = if (lang.isNotEmpty()) lang else look.suffix
        captureScreenRoboImage("build/screens/$name-$suffix.png")
    }

    private fun hooks(packs: Packs, s: Human3dSettings) {
        Human3dTestHooks.source = packs
        Human3dTestHooks.settings = Settings(s)
    }

    @Composable
    private fun Squat(full: Boolean = false) = Detail("squat", full)

    @Composable
    private fun Detail(id: String, full: Boolean = false) {
        val repo = if (lang == "hindi") TestData.repoHi else TestData.repo
        val e = repo.exercise(id)!!
        ExerciseDetailScreen(
            e, e.alternativeId?.let(repo::exercise), {}, inNextSession = false, onToggleNext = {}, onOpenExercise = {},
            onCheckForm = {}, h3dFullScreen = full,
        )
    }

    private val tap3d: () -> Unit = { rule.onNodeWithText("3D").performClick() }

    @Test fun drawingWithTheSwitch() { hooks(Packs(), Human3dSettings()); shot("80-h3d-detail-switch") { Squat() } }
    @Test fun firstOpenCard() { hooks(Packs(), Human3dSettings()); shot("81-h3d-first-open", tap3d) { Squat() } }
    @Test fun waitingForWifi() {
        hooks(Packs(p = H3dProgress(H3dProgress.State.WAITING, wait = H3dWait.WIFI, body = Body.FEMALE)), Human3dSettings(body = Body.FEMALE, wifiOnly = true))
        shot("82-h3d-waiting-wifi", tap3d) { Squat() }
    }
    // P1: Wi-Fi only is off, but Data Saver holds the automatic download for Wi-Fi: the card says why
    @Test fun waitingForDataSaver() {
        hooks(Packs(p = H3dProgress(H3dProgress.State.WAITING, wait = H3dWait.WIFI, body = Body.FEMALE), saver = true), Human3dSettings(body = Body.FEMALE))
        shot("82c-h3d-waiting-data-saver", tap3d) { Squat() }
    }
    // fix round 1 (C-S2): an automatic download held by a low battery says so
    @Test fun waitingForBattery() {
        hooks(Packs(p = H3dProgress(H3dProgress.State.WAITING, wait = H3dWait.BATTERY, body = Body.FEMALE)), Human3dSettings(body = Body.FEMALE))
        shot("82d-h3d-waiting-battery", tap3d) { Squat() }
    }
    // P1: automatic downloads off: the card keeps a plain Download button
    @Test fun firstOpenAutoOff() { hooks(Packs(), Human3dSettings(autoDownload = false)); shot("81b-h3d-first-open-auto-off", tap3d) { Squat() } }
    @Test fun waitingForAConnection() {
        hooks(Packs(p = H3dProgress(H3dProgress.State.WAITING, wait = H3dWait.CONNECTION, body = Body.MALE)), Human3dSettings(body = Body.MALE, wifiOnly = false))
        shot("82b-h3d-waiting-connection", tap3d) { Squat() }
    }
    @Test fun filesRemoved() {
        hooks(Packs(setOf(Body.FEMALE), failLoad = true), Human3dSettings(body = Body.FEMALE, prefer3d = true))
        shot("84b-h3d-files-removed") { Squat() }
    }
    @Test fun downloading() {
        hooks(Packs(p = H3dProgress(H3dProgress.State.RUNNING, 412_000, pinnedBytes(Body.FEMALE) + probeBytes)), Human3dSettings(body = Body.FEMALE))
        shot("83-h3d-downloading", tap3d) { Squat() }
    }
    @Test fun failedCheck() {
        hooks(Packs(p = H3dProgress(H3dProgress.State.FAILED, error = H3dError.CHECK)), Human3dSettings(body = Body.MALE))
        shot("84-h3d-failed-check", tap3d) { Squat() }
    }
    @Test fun ready() { hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE)); shot("85-h3d-ready") { Squat() } }
    // P2 fix round 1 (D2): a Cancel holds the download: Download (the body's own size), with the body to change
    @Test fun heldAfterCancel() { hooks(Packs(held = true), Human3dSettings(body = Body.FEMALE)); shot("81c-h3d-held-after-cancel", tap3d) { Squat() } }
    // P2 fix round 1 (M1): the body is in, its moves aren't yet (an upgrade): the drawing with one line, never the setup card
    @Test fun movesOnTheirWay() { hooks(Packs(setOf(Body.FEMALE), movesHere = false), Human3dSettings(body = Body.FEMALE)); shot("85b-h3d-moves-getting") { Squat() } }
    @Test fun movesDownloading() {
        hooks(Packs(setOf(Body.FEMALE), p = H3dProgress(H3dProgress.State.RUNNING, 61_000, MOVES_BYTES, body = Body.FEMALE), movesHere = false), Human3dSettings(body = Body.FEMALE))
        shot("85c-h3d-moves-downloading") { Squat() }
    }
    @Test fun movesWaiting() {
        hooks(Packs(setOf(Body.FEMALE), p = H3dProgress(H3dProgress.State.WAITING, wait = H3dWait.CONNECTION, body = Body.FEMALE), movesHere = false), Human3dSettings(body = Body.FEMALE))
        shot("85d-h3d-moves-waiting") { Squat() }
    }
    @Test fun movesAutoOff() { hooks(Packs(setOf(Body.FEMALE), movesHere = false), Human3dSettings(body = Body.FEMALE, autoDownload = false)); shot("85e-h3d-moves-auto-off") { Squat() } }
    @Test fun fullScreen() { hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE)); shot("86-h3d-full-screen") { Squat(full = true) } }
    // M3: a dumbbell move (no "without the weight" note) and the walk (the Bath credit under the view and in full screen)
    @Test fun curl() { hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE)); shot("86b-h3d-curl", poster = "curl") { Detail("dumbbell_curl") } }
    @Test fun walk() { hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE)); shot("86c-h3d-walk", poster = "walk") { Detail("brisk_walk") } }
    @Test fun walkFullScreen() { hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE)); shot("86d-h3d-walk-full", poster = "walk") { Detail("brisk_walk", full = true) } }
    // M4 Muscles mode: the offer (the pack's own download), its progress, the view with the legend, full screen
    private val tapMuscles: () -> Unit = {
        val label = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getString(app.klabs.kinetry.human3d.R.string.h3d_mode_muscles)
        rule.onNodeWithText(label).performClick()
    }
    @Test fun musclesOffer() { hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE)); shot("86e-h3d-muscles-offer", tapMuscles) { Squat() } }
    @Test fun musclesDownloading() {
        hooks(Packs(setOf(Body.FEMALE), mp = H3dProgress(H3dProgress.State.RUNNING, 380_000, MUSCLES_BYTES)), Human3dSettings(body = Body.FEMALE))
        shot("86f-h3d-muscles-downloading", tapMuscles) { Squat() }
    }
    @Test fun muscles() { hooks(Packs(setOf(Body.FEMALE), muscles = setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE)); shot("86g-h3d-muscles", tapMuscles) { Squat() } }
    @Test fun musclesFullScreen() {
        hooks(Packs(setOf(Body.FEMALE), muscles = setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE))
        shot("86h-h3d-muscles-full", {
            tapMuscles()
            rule.mainClock.advanceTimeBy(1_000)
            val label = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
                .getString(app.klabs.kinetry.human3d.R.string.h3d_full_screen)
            rule.onNode(androidx.compose.ui.test.hasContentDescription(label)).performClick()
        }) { Squat() }
    }
    @Test fun glFailed() {
        hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE))
        Human3d.failedThisSession = true
        shot("87-h3d-gl-failed", tap3d) { Squat() }
    }
    @Test fun settings() {
        hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE, skinTone = 1))
        shot("88-h3d-settings") { Human3dSettingsScreen(onBack = {}) }
    }
    // UI critique M4 #12: the credits (muscles included), the licence note and Delete, scrolled into view
    @Test fun settingsCredits() {
        hooks(Packs(setOf(Body.FEMALE), muscles = setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE))
        shot("88b-h3d-settings-credits", {
            val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            // never scroll with the clock paused (it hangs): let it run for the scroll only
            rule.mainClock.autoAdvance = true
            rule.onNode(androidx.compose.ui.test.hasScrollAction())
                .performScrollToNode(androidx.compose.ui.test.hasText(ctx.getString(app.klabs.kinetry.human3d.R.string.h3d_credit_muscles)))
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
        }) { Human3dSettingsScreen(onBack = {}) }
    }
    // P1: Automatic 3D downloads, Wi-Fi only (off), Check now and when it last checked, scrolled into view (a build
    // with the signing key)
    @Test fun settingsDownloads() {
        hooks(Packs(setOf(Body.FEMALE), checked = System.currentTimeMillis() - 3 * 3_600_000L, canCheck = true), Human3dSettings(body = Body.FEMALE))
        shot("88c-h3d-settings-downloads", {
            val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            rule.mainClock.autoAdvance = true
            rule.onNode(androidx.compose.ui.test.hasScrollAction())
                .performScrollToNode(androidx.compose.ui.test.hasText(ctx.getString(app.klabs.kinetry.human3d.R.string.h3d_check_now)))
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
        }) { Human3dSettingsScreen(onBack = {}) }
    }
    // fix round 1 (U-B2): today's build has no signing key, so no Check now and no once-a-day line
    @Test fun settingsDownloadsNoKey() {
        hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE))
        shot("88d-h3d-settings-downloads-no-key", {
            val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            rule.mainClock.autoAdvance = true
            rule.onNode(androidx.compose.ui.test.hasScrollAction())
                .performScrollToNode(androidx.compose.ui.test.hasText(ctx.getString(app.klabs.kinetry.human3d.R.string.h3d_privacy)))
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
        }) { Human3dSettingsScreen(onBack = {}) }
    }
    @Test fun settingsNothingDownloaded() {
        hooks(Packs(), Human3dSettings(body = Body.MALE, quality = app.klabs.kinetry.human3d.Quality.SAVER))
        shot("89-h3d-settings-not-downloaded") { Human3dSettingsScreen(onBack = {}) }
    }
}
