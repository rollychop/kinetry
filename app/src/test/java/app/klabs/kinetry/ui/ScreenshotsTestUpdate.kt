package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.core.update.Blocker
import app.klabs.kinetry.core.update.ForcedMode
import app.klabs.kinetry.core.update.UpdateDecision
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.screens.SettingsScreen
import app.klabs.kinetry.ui.screens.TodayScreen
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import app.klabs.kinetry.update.Distribution
import app.klabs.kinetry.update.ForcedUpdateScreen
import app.klabs.kinetry.update.GitHubState
import app.klabs.kinetry.update.LocalUpdateState
import app.klabs.kinetry.update.STALL_MS
import app.klabs.kinetry.update.SettingsRow
import app.klabs.kinetry.update.UpdateState
import app.klabs.kinetry.update.UpdateUi
import app.klabs.kinetry.update.WhatsNewSheet
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The in-app update surfaces (docs/release-checklist.md "In-app updates"), light and dark. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTestUpdate(look: Look) : UpdateShots(look) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = listOf(Look.LIGHT, Look.DARK).map { arrayOf<Any>(it) }
    }
}

/** The card and the forced screen at 200 % text. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 2.0f)
class ScreenshotsTestUpdateBig : UpdateShots(Look.BIG, suffix = "text-200", only = UpdateShots.BIG)

/** Every update surface in Hindi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTestUpdateHindi : UpdateShots(Look.LIGHT, suffix = "hindi")

abstract class UpdateShots(private val look: Look, private val suffix: String = look.suffix, private val only: Set<String>? = null) {
    companion object {
        val BIG = setOf(
            "90-update-card", "90c-update-downloading", "90e-update-restart-row", "90f-update-countdown-3", "91-update-forced",
            "91d-update-forced-offline", "93g-update-about-github-reinstall",
        )
    }

    @get:Rule val rule = createComposeRule()

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
    }

    private fun shot(name: String, before: () -> Any? = {}, content: @Composable () -> Unit) {
        assumeTrue(only == null || name in only)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = look.dark, reduceMotion = ReduceMotionChoice.OFF) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        before()
        rule.mainClock.advanceTimeBy(1_000)
        captureScreenRoboImage("build/screens/$name-$suffix.png")
    }

    private fun state(
        d: UpdateDecision,
        progress: Float? = null,
        metered: Boolean = false,
        dist: Distribution = Distribution.PLAY,
        row: SettingsRow = SettingsRow.AVAILABLE,
        github: GitHubState = GitHubState.Idle,
        age: Int = 3,
        hint: Blocker? = null,
        restBlocked: Boolean = false,
        playNotOpened: Boolean = false,
    ) = UpdateState(UpdateUi(d, dist, progress, 12L * 1_048_576, 1013, row, hint, playNotOpened), "0.1.12-debug", metered, github, age, restBlocked = restBlocked)

    /** Today with [s] provided, as the app shows it. */
    @Composable
    private fun Home(s: UpdateState) = CompositionLocalProvider(LocalUpdateState provides s) {
        AppFrame(Routes.TODAY) {
            val repo = TestData.repo
            TodayScreen(TodayModel.state(repo, TestData.planned, TestData.wednesday), TodayModel.week(repo, TestData.planned, TestData.wednesday), TestData.wednesday, {}, {}, {}, {}, {})
        }
    }

    @Composable
    private fun Forced(s: UpdateState) = CompositionLocalProvider(LocalUpdateState provides s) { ForcedUpdateScreen(s) }

    /**
     * Settings opened at About (item 15: headline, then the Training, Sound, Feedback, Camera, Appearance and Data
     * sections), the same way in every locale. An initial list position, not a scroll: a scroll waits on
     * animations the paused clock never ends.
     */
    private fun about(name: String, s: UpdateState) = shot(name) {
        CompositionLocalProvider(LocalUpdateState provides s) {
            SettingsScreen(TestData.fresh, "0.1.12-debug", {}, {}, {}, {}, listState = androidx.compose.foundation.lazy.rememberLazyListState(ABOUT_ITEM))
        }
    }

    // Home: the card in each state, and the restart row.
    @Test fun card() = shot("90-update-card") { Home(state(UpdateDecision.SoftCard(11))) }
    @Test fun cardWifi() = shot("90b-update-card-wifi") { Home(state(UpdateDecision.SoftCard(11), metered = true)) }
    @Test fun downloading() = shot("90c-update-downloading") { Home(state(UpdateDecision.Downloading, progress = 0.42f)) }
    @Test fun failed() = shot("90d-update-failed") { Home(state(UpdateDecision.Failed)) }
    @Test fun restartRow() = shot("90e-update-restart-row") { Home(state(UpdateDecision.Restart, row = SettingsRow.RESTART)) }
    @Test fun countdown3() = shot("90f-update-countdown-3") { Home(state(UpdateDecision.Countdown(3))) }
    @Test fun countdown1() = shot("90g-update-countdown-1") { Home(state(UpdateDecision.Countdown(1))) }
    @Test fun dotOnly() = shot("90h-update-dot-only") { Home(state(UpdateDecision.SettingsDot)) }
    @Test fun failedReason() = shot("90i-update-failed-reason") { Home(state(UpdateDecision.Failed, hint = Blocker.LOW_STORAGE)) }
    @Test fun restartRowRestTimer() = shot("90j-update-restart-row-rest-timer") { Home(state(UpdateDecision.Restart, row = SettingsRow.RESTART, restBlocked = true)) }
    // Where the dot leads: the update row at the top of Settings.
    @Test fun settingsTop() = shot("90k-update-settings-top") {
        CompositionLocalProvider(LocalUpdateState provides state(UpdateDecision.SettingsDot)) {
            SettingsScreen(TestData.fresh, "0.1.12-debug", {}, {}, {}, {})
        }
    }

    // The forced screen in every mode.
    @Test fun forced() = shot("91-update-forced") { Forced(state(UpdateDecision.Forced(ForcedMode.READY))) }
    @Test fun forcedDownloading() = shot("91b-update-forced-downloading") { Forced(state(UpdateDecision.Forced(ForcedMode.DOWNLOADING), progress = 0.42f)) }
    @Test fun forcedRestart() = shot("91c-update-forced-restart") { Forced(state(UpdateDecision.Forced(ForcedMode.RESTART))) }
    @Test fun forcedOffline() = shot("91d-update-forced-offline") { Forced(state(UpdateDecision.ForcedUnavailable(Blocker.OFFLINE))) }
    @Test fun forcedUnreachable() = shot("91e-update-forced-play-unreachable") { Forced(state(UpdateDecision.ForcedUnavailable(Blocker.PLAY_UNREACHABLE))) }
    @Test fun forcedStorage() = shot("91f-update-forced-low-storage") { Forced(state(UpdateDecision.ForcedUnavailable(Blocker.LOW_STORAGE))) }
    @Test fun forcedBattery() = shot("91g-update-forced-low-battery") { Forced(state(UpdateDecision.ForcedUnavailable(Blocker.LOW_BATTERY))) }
    @Test fun forcedOpenPlay() = shot("91h-update-forced-open-play") { Forced(state(UpdateDecision.Forced(ForcedMode.OPEN_PLAY))) }
    @Test fun forcedNotNow() = shot("91i-update-forced-not-now") { Forced(state(UpdateDecision.ForcedUnavailable(Blocker.NOT_NOW))) }
    @Test fun forcedStalled() = shot("91k-update-forced-download-stalled", before = { rule.mainClock.advanceTimeBy(STALL_MS) }) {
        Forced(state(UpdateDecision.Forced(ForcedMode.DOWNLOADING), progress = 0.42f))
    }
    @Test fun forcedPlayNotOpened() = shot("91l-update-forced-play-not-opened") { Forced(state(UpdateDecision.Forced(ForcedMode.READY), playNotOpened = true)) }
    @Test fun forcedRestTimer() = shot("91j-update-forced-restart-rest-timer") { Forced(state(UpdateDecision.Forced(ForcedMode.RESTART), restBlocked = true)) }

    @Test fun whatsNew() = shot("92-update-whats-new") { Home(state(UpdateDecision.None)); WhatsNewSheet {} }

    // Settings → About.
    @Test fun aboutPlay() = about("93-update-about-play", state(UpdateDecision.SettingsDot))
    @Test fun aboutPlayLatest() = about("93b-update-about-play-latest", state(UpdateDecision.None, row = SettingsRow.UP_TO_DATE))
    @Test fun aboutGitHub() = about("93c-update-about-github", state(UpdateDecision.None, dist = Distribution.GITHUB, row = SettingsRow.NONE))
    @Test fun aboutGitHubFound() = about(
        "93d-update-about-github-found",
        state(UpdateDecision.None, dist = Distribution.GITHUB, row = SettingsRow.NONE, github = GitHubState.Found("0.1.13", "https://github.com/rollychop/kinetry/releases/tag/release-13", false)),
    )
    @Test fun aboutGitHubLatest() = about("93e-update-about-github-latest", state(UpdateDecision.None, dist = Distribution.GITHUB, row = SettingsRow.NONE, github = GitHubState.UpToDate))
    @Test fun aboutGitHubAge() = about("93f-update-about-github-build-age", state(UpdateDecision.None, dist = Distribution.GITHUB, row = SettingsRow.NONE, age = 41))
    @Test fun aboutGitHubReinstall() = about(
        "93g-update-about-github-reinstall",
        state(UpdateDecision.None, dist = Distribution.GITHUB, row = SettingsRow.NONE, github = GitHubState.Found("0.2.30", "https://github.com/rollychop/kinetry/releases/tag/release-30", true)),
    )
}

/** Settings → About's place in the list (SettingsScreen without the diet row). */
private const val ABOUT_ITEM = 15
