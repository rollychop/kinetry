package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToIndex
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntries
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.SessionSummary
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.log.Summaries
import app.klabs.kinetry.core.training.SetResult
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.data.HANDS_FREE_FLOOR
import app.klabs.kinetry.data.HANDS_FREE_POCKET
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.player.HandsFreeScreen
import app.klabs.kinetry.ui.player.PlayerActions
import app.klabs.kinetry.ui.player.PlayerScreen
import app.klabs.kinetry.ui.screens.SettingsScreen
import app.klabs.kinetry.ui.screens.SoundSheet
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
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

/** Guided mode G-A (critique R4, R13, R16): settings rows, the guide strip, the hands-free screen, the finish review. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotsTestGuided(look: Look) : GuidedShots(look) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = listOf(Look.LIGHT, Look.DARK).map { arrayOf<Any>(it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ScreenshotsTestGuidedBig : GuidedShots(Look.BIG)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class ScreenshotsTestGuidedHindi : GuidedShots(Look.LIGHT, suffix = "hindi")

abstract class GuidedShots(private val look: Look, private val suffix: String = look.suffix) {
    @get:Rule val rule = createComposeRule()

    @Before fun onlyWhenAsked() {
        assumeTrue(System.getProperty("kt.screens") == "true")
    }

    private fun shot(name: String, before: () -> Any? = {}, content: @Composable () -> Unit) {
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

    private val repo get() = TestData.repo
    private val t0 = M2Fixtures.t0
    private val guidedSettings = TestData.planned.copy(setAdvance = SetAdvance.AUTO, breathStyle = BreathStyle.AUTO)

    private fun start(programId: String, advance: SetAdvance): PlayerState {
        val p = repo.program(programId)!!
        val items = p.days[0].items.map { it to repo.exercise(it.exerciseId)!! }
        val entries = PlayerEntries.build(items, { emptyList<SetResult>() }, WeightUnit.KG, 2.5)
        return Player.start(PlayerSource("${p.name} · ${p.days[0].name}", p.id, 0), entries, t0, advance = advance)
    }

    /** A yoga flow in Auto, 4 s into its first lead-in. */
    private val leadIn get() = start("beginner_yoga_4wk", SetAdvance.AUTO) to t0 + 4_000

    /** Squats in Ask: the first set waits for Done. */
    private val repReady get() = start("beginner_barbell_linear", SetAdvance.ASK).let { it to (it.readyAt ?: t0) + 20_000 }

    /** Three squat sets logged hands-free, then Finish: the review group before Save. */
    private val guidedFinish: Triple<PlayerState, Long, SessionSummary>
        get() {
            var s = start("beginner_barbell_linear", SetAdvance.ASK)
            var now = t0
            repeat(3) {
                now = (s.readyAt ?: now) + 40_000
                s = Player.done(s, now)
                now += 90_000
                s = Player.skipRest(s, now)
            }
            val end = now + 60_000
            s = Player.finish(s, end)
            return Triple(s, end, Summaries.of(Player.toSession(s, "new", null, end), TestData.history, M2Fixtures.zone))
        }

    @Composable
    private fun Screen(
        f: Pair<PlayerState, Long>, settings: app.klabs.kinetry.data.AppSettings = guidedSettings, summary: SessionSummary? = null,
        handsFree: Boolean = false, mode: String? = null, chip: Boolean = false,
    ) = PlayerScreen(
        f.first, { f.second }, M2Fixtures.env(settings), PlayerActions.None,
        summary = summary, onSave = {}, onDiscard = {}, onCamera = {},
        handsFree = handsFree, handsFreeMode = mode, guideChip = chip,
    )

    // Settings → Sound & voice with the new rows, the breath sheet (preset and custom pace) and More.
    @Test fun settingsRows() = shot("95-guided-settings-sound", before = { rule.onNode(hasScrollAction()).performScrollToIndex(3) }) {
        SettingsScreen(guidedSettings, "0.1.13-debug", {}, {}, {}, {})
    }
    @Test fun breathSheet() = shot("95b-guided-breath-sheet") {
        SettingsScreen(guidedSettings, "0.1.13-debug", {}, {}, {}, {}, soundSheetOpen = SoundSheet.BREATH)
    }
    @Test fun breathSheetCustom() = shot("95c-guided-breath-custom") {
        SettingsScreen(guidedSettings.copy(breathStyle = BreathStyle.AIR, breathPace = BreathPace(5_500, 7_000).encode()), "0.1.13-debug", {}, {}, {}, {}, soundSheetOpen = SoundSheet.BREATH)
    }
    @Test fun moreSheet() = shot("95d-guided-sound-more") {
        SettingsScreen(guidedSettings.copy(handsFreeMode = HANDS_FREE_FLOOR), "0.1.13-debug", {}, {}, {}, {}, soundSheetOpen = SoundSheet.MORE)
    }

    // The player: a lead-in counting down, a rep set waiting for Done, the guide held, the one-time chip.
    @Test fun playerLeadIn() = shot("96-guided-player-lead-in") { Screen(leadIn) }
    @Test fun playerRep() = shot("96b-guided-player-rep") { Screen(repReady) }
    @Test fun playerHeld() = shot("96c-guided-player-held") { Screen(Player.restored(leadIn.first) to leadIn.second) }
    @Test fun playerChip() = shot("96d-guided-chip") {
        Screen(start("beginner_yoga_4wk", SetAdvance.MANUAL) to t0, settings = TestData.planned, chip = true)
    }

    // The hands-free screen: the first-use picker, Floor on a rep set and on a hold, Pocket.
    @Test fun handsFreePicker() = shot("97-hands-free-picker") { Screen(repReady, handsFree = true, mode = null) }
    @Test fun handsFreeFloor() = shot("97b-hands-free-floor") {
        HandsFreeScreen(repReady.first, { repReady.second }, HANDS_FREE_FLOOR, PlayerActions.None, {}, {}, still = true,
            caption = null, nameOf = { repo.exercise(it)?.name.orEmpty() })
    }
    @Test fun handsFreeLeadIn() = shot("97c-hands-free-lead-in") {
        HandsFreeScreen(leadIn.first, { leadIn.second }, HANDS_FREE_FLOOR, PlayerActions.None, {}, {}, still = true,
            // The intro line as the voice says it: the session's own title and move count (UI critique U14).
            caption = androidx.compose.ui.res.stringResource(
                app.klabs.kinetry.R.string.voice_guide_intro, leadIn.first.source.title, leadIn.first.entries.count { !it.skipped },
            ), nameOf = { repo.exercise(it)?.name.orEmpty() })
    }
    @Test fun handsFreePocket() = shot("97d-hands-free-pocket") {
        HandsFreeScreen(repReady.first, { repReady.second }, HANDS_FREE_POCKET, PlayerActions.None, {}, {}, still = true,
            nameOf = { repo.exercise(it)?.name.orEmpty() })
    }

    // The finish sheet lists the sets the guide logged, before Save (R4).
    @Test fun finishReview() = shot("98-guided-finish-review") {
        val (s, now, sum) = guidedFinish
        Screen(s to now, summary = sum)
    }
}
