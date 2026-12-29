package app.klabs.kinetry.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.klabs.kinetry.human3d.Body
import app.klabs.kinetry.human3d.BodyPackSource
import app.klabs.kinetry.human3d.H3dError
import app.klabs.kinetry.human3d.H3dPosters
import app.klabs.kinetry.human3d.H3dProgress
import app.klabs.kinetry.human3d.H3dSettingsSource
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
        val bodies: Set<Body> = emptySet(),
        val p: H3dProgress = H3dProgress(H3dProgress.State.IDLE),
    ) : BodyPackSource {
        override fun available() = true
        override fun downloadBytes(body: Body): Long = 658_821L
        override fun installed(body: Body) = body in bodies
        override fun installedBytes(): Long = if (bodies.isEmpty()) 0 else 658_821L
        override fun progress(): Flow<H3dProgress> = MutableStateFlow(p)
        override fun download(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) {}
        override fun cancel() {}
        override suspend fun remove() {}
        override suspend fun load(body: Body, lod: Int): HumanRenderer.Assets = awaitCancellation()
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

    private fun shot(name: String, before: () -> Unit = {}, content: @Composable () -> Unit) {
        val dark = look.dark
        val posters = H3dPosters(painter(if (dark) "poster-inline-dark" else "poster-inline-light"), painter(if (dark) "poster-full-dark" else "poster-full-light"))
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
    private fun Squat(full: Boolean = false) {
        val repo = if (lang == "hindi") TestData.repoHi else TestData.repo
        val e = repo.exercise("squat")!!
        ExerciseDetailScreen(e, e.alternativeId?.let(repo::exercise), {}, inNextSession = false, onToggleNext = {}, onOpenExercise = {}, h3dFullScreen = full)
    }

    private val tap3d: () -> Unit = { rule.onNodeWithText("3D").performClick() }

    @Test fun drawingWithTheSwitch() { hooks(Packs(), Human3dSettings()); shot("80-h3d-detail-switch") { Squat() } }
    @Test fun firstOpenCard() { hooks(Packs(), Human3dSettings()); shot("81-h3d-first-open", tap3d) { Squat() } }
    @Test fun waitingForWifi() {
        hooks(Packs(p = H3dProgress(H3dProgress.State.WAITING)), Human3dSettings(body = Body.FEMALE))
        shot("82-h3d-waiting-wifi", tap3d) { Squat() }
    }
    @Test fun downloading() {
        hooks(Packs(p = H3dProgress(H3dProgress.State.RUNNING, 241_000, 658_821)), Human3dSettings(body = Body.FEMALE))
        shot("83-h3d-downloading", tap3d) { Squat() }
    }
    @Test fun failedCheck() {
        hooks(Packs(p = H3dProgress(H3dProgress.State.FAILED, error = H3dError.CHECK)), Human3dSettings(body = Body.MALE))
        shot("84-h3d-failed-check", tap3d) { Squat() }
    }
    @Test fun ready() { hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE)); shot("85-h3d-ready") { Squat() } }
    @Test fun fullScreen() { hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE)); shot("86-h3d-full-screen") { Squat(full = true) } }
    @Test fun glFailed() {
        hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE))
        Human3d.failedThisSession = true
        shot("87-h3d-gl-failed", tap3d) { Squat() }
    }
    @Test fun settings() {
        hooks(Packs(setOf(Body.FEMALE)), Human3dSettings(body = Body.FEMALE, skinTone = 1))
        shot("88-h3d-settings") { Human3dSettingsScreen(onBack = {}) }
    }
    @Test fun settingsNothingDownloaded() {
        hooks(Packs(), Human3dSettings(body = Body.MALE, quality = app.klabs.kinetry.human3d.Quality.SAVER))
        shot("89-h3d-settings-not-downloaded") { Human3dSettingsScreen(onBack = {}) }
    }
}
