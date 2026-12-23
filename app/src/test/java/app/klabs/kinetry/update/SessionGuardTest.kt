package app.klabs.kinetry.update

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.klabs.kinetry.R
import app.klabs.kinetry.core.diet.Diary
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.data.HealthConnectStatus
import app.klabs.kinetry.data.ImportMode
import app.klabs.kinetry.data.ImportOutcome
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.diet.ui.QuickAddScreen
import app.klabs.kinetry.diet.ui.SetupScreen
import app.klabs.kinetry.ui.CameraFixtures
import app.klabs.kinetry.ui.CueText
import app.klabs.kinetry.ui.DietFixtures
import app.klabs.kinetry.ui.M2Fixtures
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.TodayLog
import app.klabs.kinetry.ui.TodayModel
import app.klabs.kinetry.ui.camera.CoachActions
import app.klabs.kinetry.ui.camera.CoachScreen
import app.klabs.kinetry.ui.health.HealthConnectRow
import app.klabs.kinetry.ui.health.HealthConnectState
import app.klabs.kinetry.ui.health.LocalHealthConnectState
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.player.PlayerActions
import app.klabs.kinetry.ui.player.PlayerScreen
import app.klabs.kinetry.ui.screens.DataActions
import app.klabs.kinetry.ui.screens.DataController
import app.klabs.kinetry.ui.screens.TodayScreen
import app.klabs.kinetry.ui.screens.rememberDataController
import app.klabs.kinetry.ui.session.ActiveSessionGuard
import app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder
import app.klabs.kinetry.ui.theme.KinetryTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Each feature sets the update guard while it is on screen (or its work runs) and clears it when it goes
 * (critique item 5): built from live state, so nothing can stick. A workout left as a draft holds nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class SessionGuardTest {
    @get:Rule val rule = createComposeRule()

    @Before fun reset() = ActiveSessionGuard.resetForTest()

    private val held get() = ActiveSessionGuard.holders.value.keys

    /** Shows [content], checks [holder] is held, takes it away, checks nothing is held. */
    private fun holds(holder: Holder, content: @Composable () -> Unit) {
        var show by mutableStateOf(true)
        rule.setContent { KinetryTheme(darkTheme = false) { if (show) content() } }
        rule.waitForIdle()
        assertTrue("$holder held while shown: $held", holder in held)
        assertTrue(ActiveSessionGuard.active)
        show = false
        rule.waitForIdle()
        assertEquals("nothing held once gone", emptySet<Holder>(), held)
    }

    @Test fun workoutPlayer() = holds(Holder.PLAYER) {
        val (st, now) = M2Fixtures.strength
        PlayerScreen(st, { now }, M2Fixtures.env(), PlayerActions.None, null, {}, {}, {})
    }

    @Test fun cameraCoach() = holds(Holder.CAMERA_COACH) {
        val context = LocalContext.current
        val locale = LocalConfiguration.current.locales[0]
        val words = remember(locale) { CueText.load(context, locale) }
        CoachScreen(CameraFixtures.ui(TestData.repo, "squat", CameraFixtures.squatMidRep()), words, CoachActions.None, preview = {})
    }

    @Test fun dietQuickAdd() = holds(Holder.DIET_EDIT) { QuickAddScreen(MealSlot.SNACKS, Diary.DEFAULT_SLOTS, { _, _, _ -> }, {}) }

    @Test fun dietSetup() = holds(Holder.DIET_EDIT) { SetupScreen(DietFixtures.today, true, 406_317, false, {}, {}) }

    @Test fun deleteAllHoldsItUntilItEnds() {
        val gate = CompletableDeferred<Unit>()
        val data = object : DataActions {
            override suspend fun exportJson(out: java.io.OutputStream) = Unit
            override suspend fun exportCsv(out: java.io.OutputStream) = Unit
            override suspend fun import(file: ExportFile, mode: ImportMode) = ImportOutcome(0, 0, 0)
            override suspend fun deleteAll() = gate.await()
            override val sessionCount = 3
        }
        lateinit var ctrl: DataController
        rule.setContent { KinetryTheme(darkTheme = false) { ctrl = rememberDataController(data, rememberToast()) } }
        rule.waitForIdle()
        assertTrue(held.isEmpty())
        rule.runOnIdle { ctrl.deleteAll() }
        rule.waitForIdle()
        assertTrue("held while Delete all runs", Holder.DATA_TRANSFER in held)
        gate.complete(Unit)
        rule.waitUntil(5_000) { held.isEmpty() }
    }

    @Test fun healthConnectPermissionFlow() {
        var show by mutableStateOf(true)
        rule.setContent {
            KinetryTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHealthConnectState provides HealthConnectState(HealthConnectStatus.AVAILABLE, granted = false)) {
                    if (show) HealthConnectRow(enabled = false) {}
                }
            }
        }
        assertTrue(held.isEmpty())
        rule.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.health_connect_title)).performClick()
        rule.waitForIdle()
        assertTrue("held while Health Connect asks", Holder.HEALTH_CONNECT in held)
        show = false
        rule.waitForIdle()
        assertTrue(held.isEmpty())
    }

    /** A workout left unfinished (saved as a draft, offered on Today) doesn't hold the guard: a restart is safe. */
    @Test fun anAbandonedDraftHoldsNothing() {
        val s = TestData.planned
        val d = TestData.wednesday
        rule.setContent {
            KinetryTheme(darkTheme = false) {
                TodayScreen(TodayModel.state(TestData.repo, s, d), TodayModel.week(TestData.repo, s, d), d, {}, {}, {}, {}, {}, log = TodayLog(draft = M2Fixtures.strength.first))
            }
        }
        rule.waitForIdle()
        assertTrue(held.isEmpty())
        assertTrue(!ActiveSessionGuard.active)
    }

    @Test fun twoHoldersOfTheSameKindCountSeparately() {
        ActiveSessionGuard.acquire(Holder.DIET_EDIT)
        ActiveSessionGuard.acquire(Holder.DIET_EDIT)
        ActiveSessionGuard.release(Holder.DIET_EDIT)
        assertTrue(ActiveSessionGuard.active)
        ActiveSessionGuard.release(Holder.DIET_EDIT)
        assertTrue(!ActiveSessionGuard.active)
        // An extra release can't go negative or stick.
        ActiveSessionGuard.release(Holder.DIET_EDIT)
        assertTrue(held.isEmpty())
    }
}
