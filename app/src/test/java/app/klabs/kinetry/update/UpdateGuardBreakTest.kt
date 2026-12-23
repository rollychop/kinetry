package app.klabs.kinetry.update

import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import app.klabs.kinetry.R
import app.klabs.kinetry.core.update.Availability
import app.klabs.kinetry.core.update.ForcedMode
import app.klabs.kinetry.core.update.InstallState
import app.klabs.kinetry.core.update.UpdateDecision
import app.klabs.kinetry.ui.session.ActiveSessionGuard
import app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder
import app.klabs.kinetry.ui.session.HoldsSession
import app.klabs.kinetry.ui.theme.KinetryTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Tester pass, app side: the real ActiveSessionGuard driving the update controller for every holder (each session
 * type hides the forced screen and blocks the restart, and lets go when it ends), the guard's own edge cases, the
 * GitHub build-age row at 29/30/31 days, and nothing update-related on a debug copy.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class UpdateGuardBreakTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before fun reset() = ActiveSessionGuard.resetForTest()

    @After fun tearDown() {
        ActiveSessionGuard.resetForTest()
        scope.cancel()
    }

    /** An updater that always reports a finished download, 20 days behind. */
    private class Downloaded : AppUpdater {
        private val s = MutableStateFlow(
            UpdateSnapshot(availability = Availability.AVAILABLE, install = InstallState.DOWNLOADED, stalenessDays = 20),
        )
        override val state: StateFlow<UpdateSnapshot> = s
        var completed = 0
        override suspend fun check() = s.value
        override suspend fun start(type: FlowType, launcher: ActivityResultLauncher<IntentSenderRequest>): FlowType? = type
        override suspend fun completeUpdate(): Boolean {
            completed++
            return true
        }
    }

    private fun controller(u: AppUpdater) = UpdateController(
        scope, u, UpdateStore.forFile(tmp.newFile("g${System.nanoTime()}.preferences_pb").also { it.delete() }, scope),
        Distribution.PLAY, 1010,
        sessionActive = ActiveSessionGuard.holders.map { it.isNotEmpty() },
        today = { 20_000L },
    )

    private fun await(c: UpdateController, what: String, ok: (UpdateDecision) -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!ok(c.ui.value.decision)) {
            if (System.currentTimeMillis() > until) throw AssertionError("$what: ${c.ui.value.decision}")
            Thread.sleep(10)
        }
    }

    @Test fun everySessionTypeHoldsTheForcedRestartAndLetsGo() {
        val u = Downloaded()
        val c = controller(u)
        runBlocking { c.check(CheckReason.COLD_START) }
        await(c, "forced restart") { it == UpdateDecision.Forced(ForcedMode.RESTART) }
        for (h in Holder.entries) {
            ActiveSessionGuard.acquire(h)
            await(c, "$h hides it") { it == UpdateDecision.None }
            assertFalse("$h: no restart", runBlocking { c.restart() })
            runBlocking { c.onBackground().join() }
            assertEquals("$h: no silent install", 0, u.completed)
            ActiveSessionGuard.release(h)
            await(c, "$h let go") { it == UpdateDecision.Forced(ForcedMode.RESTART) }
        }
        assertTrue(runBlocking { c.restart() })
        assertEquals(1, u.completed)
    }

    @Test fun twoSessionsAtOnceHoldUntilBothEnd() {
        val c = controller(Downloaded())
        runBlocking { c.check(CheckReason.COLD_START) }
        ActiveSessionGuard.acquire(Holder.PLAYER)
        ActiveSessionGuard.acquire(Holder.DATA_TRANSFER)
        await(c, "hidden") { it == UpdateDecision.None }
        ActiveSessionGuard.release(Holder.PLAYER)
        Thread.sleep(100)
        assertEquals(UpdateDecision.None, c.ui.value.decision)
        ActiveSessionGuard.release(Holder.DATA_TRANSFER)
        await(c, "back") { it is UpdateDecision.Forced }
    }

    @Test fun holdingReleasesEvenWhenTheWorkThrows() {
        runCatching { ActiveSessionGuard.holding(Holder.DATA_TRANSFER) { error("import failed") } }
        assertFalse(ActiveSessionGuard.active)
    }

    @Test fun holdsSessionFollowsItsActiveFlag() {
        var active by mutableStateOf(true)
        rule.setContent { HoldsSession(Holder.PLAYER, active) }
        rule.waitForIdle()
        assertEquals(mapOf(Holder.PLAYER to 1), ActiveSessionGuard.holders.value)
        active = false
        rule.waitForIdle()
        assertFalse(ActiveSessionGuard.active)
        active = true
        rule.waitForIdle()
        assertEquals("no double count after toggling", mapOf(Holder.PLAYER to 1), ActiveSessionGuard.holders.value)
    }

    /** The guard lives in memory only: a new process (a cold start after process death) starts with nothing held. */
    @Test fun aNewProcessStartsWithNothingHeld() {
        ActiveSessionGuard.acquire(Holder.CAMERA_COACH)
        ActiveSessionGuard.resetForTest() // what a new process sees
        val c = controller(Downloaded())
        runBlocking { c.check(CheckReason.COLD_START) }
        await(c, "not stuck after process death") { it == UpdateDecision.Forced(ForcedMode.RESTART) }
    }

    // ---- GitHub build-age row --------------------------------------------------------------------------------

    private var shown by mutableStateOf<UpdateState?>(null)
    private var contentSet = false

    /** Shows Settings → About's update rows for [state] (content is set once per test; later calls swap the state). */
    private fun about(state: UpdateState) {
        shown = state
        if (!contentSet) {
            contentSet = true
            rule.setContent { KinetryTheme(darkTheme = false) { Column { shown?.let { UpdateAboutRows(it) } } } }
        }
        rule.waitForIdle()
    }

    private fun ageText(): String = rule.activity.getString(R.string.github_build_age, AppUpdates.BUILD_AGE_DAYS)

    private fun github(age: Int, g: GitHubState = GitHubState.Idle) =
        UpdateState(UpdateUi(distribution = Distribution.GITHUB), "0.1.0", github = g, buildAgeDays = age)

    @Test fun buildAgeRowAt29Days() {
        about(github(29))
        assertEquals(0, rule.onAllNodesWithText(ageText()).fetchSemanticsNodes().size)
        rule.onNodeWithText(rule.activity.getString(R.string.github_check)).assertIsDisplayed()
    }

    @Test fun buildAgeRowAt30Days() {
        about(github(30))
        rule.onNodeWithText(ageText()).assertIsDisplayed()
    }

    @Test fun buildAgeRowAt31Days() {
        about(github(31))
        rule.onNodeWithText(ageText()).assertIsDisplayed()
    }

    @Test fun buildAgeRowGoesOnceTheUserHasChecked() {
        for (g in listOf(GitHubState.Checking, GitHubState.UpToDate, GitHubState.CouldNotCheck, GitHubState.Found("0.2.0", "https://github.com/rollychop/kinetry/releases/tag/release-9", false))) {
            about(github(400, g))
            assertEquals("$g", 0, rule.onAllNodesWithText(ageText()).fetchSemanticsNodes().size)
        }
    }

    @Test fun aPlayCopyNeverShowsTheBuildAgeOrGitHubRows() {
        about(UpdateState(UpdateUi(distribution = Distribution.PLAY), "0.1.0", buildAgeDays = 400))
        assertEquals(0, rule.onAllNodesWithText(ageText()).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText(rule.activity.getString(R.string.github_check)).fetchSemanticsNodes().size)
    }

    @Test fun aDebugCopyShowsNoUpdateRows() {
        about(UpdateState(UpdateUi(distribution = Distribution.DEBUG), "0.1.0", buildAgeDays = 400))
        for (id in listOf(R.string.github_check, R.string.settings_updates, R.string.settings_update_available)) {
            assertEquals(0, rule.onAllNodesWithText(rule.activity.getString(id)).fetchSemanticsNodes().size)
        }
        assertEquals(0, rule.onAllNodesWithText(ageText()).fetchSemanticsNodes().size)
    }
}
