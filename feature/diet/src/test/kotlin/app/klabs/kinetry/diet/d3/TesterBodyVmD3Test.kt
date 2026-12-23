package app.klabs.kinetry.diet.d3

import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.diet.DietContainer
import app.klabs.kinetry.diet.WeightSink
import app.klabs.kinetry.diet.d2.TestDietContainer
import app.klabs.kinetry.diet.d2.VmHolder
import app.klabs.kinetry.diet.d2.awaitTrue
import app.klabs.kinetry.diet.data.DietExport
import app.klabs.kinetry.diet.data.DietTransfer
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.data.user.WeighIn
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D3 tester: the Body tab's ViewModel across process restarts (a new ViewModel over the same diet.db), Health
 * Connect's sink with fakes, and minors.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TesterBodyVmD3Test {
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 22)
    private val day = today.toEpochDay()
    /** The repository stamps flags with the system clock, so the fake clock starts from it. */
    private val start = System.currentTimeMillis()
    private var now = start
    private val dayMs = 86_400_000L
    private lateinit var c: TestDietContainer
    private var holder: VmHolder? = null
    private val written = mutableListOf<Pair<Long, Double>>()

    @Before fun setUp() {
        c = TestDietContainer(context, null)
        c.reset(SetupState.DONE)
        DietContainer.weightSink = object : WeightSink {
            override suspend fun written(epochDay: Long, kg: Double) { synchronized(written) { written += epochDay to kg } }
            override suspend fun deleted(epochDay: Long) { synchronized(written) { written += epochDay to -1.0 } }
        }
    }

    @After fun tearDown() {
        DietContainer.weightSink = null
        holder?.clear()
        Thread.sleep(200)
        c.db.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
    }

    /** A new ViewModel, as after the process was killed: only diet.db, the settings and the safety file remain. */
    private fun restart() = run {
        holder?.clear()
        Thread.sleep(100)
        VmHolder(c, DietClock(today = { today }, hour = { 13 }, now = { now })).also { holder = it }.vm.also { vm -> awaitTrue { vm.ui.value.loaded } }
    }

    private fun losingFast() = runBlocking {
        c.repo.saveProfile(DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 175.0, activity = "MODERATE", goal = "LOSE", goalStartedEpochDay = day - 60))
        c.safety.save(NoTargetsReason.NONE)
        for (i in 0..56 step 2) c.repo.addWeighIn(day - 56 + i, 80.0 * (1 - 0.018 * i / 7.0))
    }

    private fun flagRow() = runBlocking { c.db.diet().flag(FlagKind.FAST_LOSS.name) }

    /** Acceptance 5 across restarts: a dismissed flag stays away for 14 days even when the app is killed and reopened. */
    @Test fun aDismissedFlagStaysAwayAcrossProcessRestarts() {
        losingFast()
        var vm = restart()
        awaitTrue { vm.ui.value.weighIns.size == 29 && vm.ui.value.profile != null }
        vm.onFoodOpen()
        awaitTrue { FlagKind.FAST_LOSS in vm.ui.value.flags }
        val firstShown = flagRow()!!.lastShownAt
        vm.dismissFlag(FlagKind.FAST_LOSS)
        awaitTrue { flagRow()?.dismissedAt != null }

        for (d in listOf(1L, 7L, 13L)) {
            now = start + d * dayMs
            vm = restart()
            awaitTrue { vm.ui.value.weighIns.size == 29 }
            vm.onFoodOpen()
            Thread.sleep(300)
            awaitTrue { vm.ui.value.loaded }
            assertFalse(FlagKind.FAST_LOSS in vm.ui.value.flags, "shown again after a restart on day $d")
            assertEquals(firstShown, flagRow()!!.lastShownAt, "no new showing started on day $d")
        }
        now = start + 14 * dayMs + 60_000L // the first showing was stamped a moment after [start]
        vm = restart()
        awaitTrue { vm.ui.value.weighIns.size == 29 }
        vm.onFoodOpen()
        awaitTrue { FlagKind.FAST_LOSS in vm.ui.value.flags }
        assertTrue(flagRow()!!.lastShownAt > firstShown, "a new showing starts after 14 days")
        assertNull(flagRow()!!.dismissedAt)
    }

    /** A flag on screen and not dismissed is the same showing after a restart: its 14 days don't start again. */
    @Test fun anUndismissedFlagKeepsItsFirstShowingAcrossRestarts() {
        losingFast()
        var vm = restart()
        awaitTrue { vm.ui.value.weighIns.size == 29 && vm.ui.value.profile != null }
        vm.onFoodOpen()
        awaitTrue { FlagKind.FAST_LOSS in vm.ui.value.flags }
        val first = flagRow()!!.lastShownAt
        now += 3 * dayMs
        vm = restart()
        awaitTrue { vm.ui.value.weighIns.size == 29 }
        vm.onFoodOpen()
        awaitTrue { FlagKind.FAST_LOSS in vm.ui.value.flags }
        assertEquals(first, flagRow()!!.lastShownAt)
        assertNull(flagRow()!!.dismissedAt)
    }

    /** An adaptive snapshot written before the process died still sets the target after it. */
    @Test fun theAdaptiveFactorSurvivesARestartAndIsNotRecomputedTheSameWeek() {
        runBlocking {
            c.repo.saveProfile(DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 175.0, activity = "MODERATE", goal = "MAINTAIN", goalStartedEpochDay = day - 60))
            c.safety.save(NoTargetsReason.NONE)
            for (i in 0..60 step 2) c.repo.addWeighIn(day - 60 + i, 70.0)
            for (i in 1..21) {
                c.repo.quickAdd("Day", app.klabs.kinetry.core.diet.Nutrients(1900.0, 80.0, 250.0, 60.0, 25.0), app.klabs.kinetry.core.diet.MealSlot.LUNCH, day - i)
                c.repo.setComplete(day - i, true)
            }
        }
        var vm = restart()
        awaitTrue { vm.ui.value.weighIns.size == 31 && vm.ui.value.targets != null }
        vm.onFoodOpen()
        awaitTrue { vm.ui.value.snapshot != null }
        val kcal = vm.ui.value.targets!!.kcal
        val factor = vm.ui.value.adaptiveFactor
        assertTrue(factor < 1.0)
        now += 2 * dayMs
        vm = restart()
        awaitTrue { vm.ui.value.snapshot != null && vm.ui.value.targets != null }
        assertEquals(factor, vm.ui.value.adaptiveFactor)
        assertEquals(kcal, vm.ui.value.targets!!.kcal)
        vm.onFoodOpen()
        Thread.sleep(300)
        awaitTrue { vm.ui.value.adaptive != null }
        assertEquals(1, c.db.query("SELECT COUNT(*) FROM target_snapshot", null).use { it.moveToFirst(); it.getInt(0) })
    }

    /** Imported weigh-ins stay on the phone: an import never writes to Health Connect. */
    @Test fun anImportNeverReachesTheHealthSink() {
        val vm = restart()
        runBlocking {
            DietTransfer.import(c.repo, c.db, DietExport(weighIns = listOf(WeighIn(day - 1, 70.0, 0), WeighIn(day, 69.8, 0))), replace = false)
        }
        awaitTrue { vm.ui.value.weighIns.size == 2 }
        Thread.sleep(200)
        assertEquals(emptyList(), synchronized(written) { written.toList() })
    }

    /**
     * Profile → weight saves today's weigh-in (it shows in the trend and the table), but unlike Add weigh-in it
     * isn't passed to the sink, so with "Save weigh-ins to Health Connect" on, Health Connect keeps the old value of
     * today (or none). It also skips the BMI < 18.5 switch to Maintain until the Food tab is opened again.
     */
    //PROBE @Ignore("BUG: a weight changed on the Profile screen is saved as today's weigh-in but never sent to Health Connect")
    @Test fun aWeightFromTheProfileScreenReachesTheSinkLikeAWeighIn() {
        runBlocking {
            c.repo.saveProfile(DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 175.0, activity = "MODERATE", goal = "MAINTAIN"))
            c.safety.save(NoTargetsReason.NONE)
            c.repo.addWeighIn(day - 7, 70.0)
        }
        val vm = restart()
        awaitTrue { vm.ui.value.profile != null && vm.ui.value.weighIns.size == 1 }
        vm.saveProfile(vm.ui.value.profile!!, 68.4)
        awaitTrue { vm.ui.value.weighIns.size == 2 }
        assertEquals(day to 68.4, vm.ui.value.weighIns.last().let { it.epochDay to it.kg })
        Thread.sleep(300)
        assertEquals(listOf(day to 68.4), synchronized(written) { written.toList() })
    }

    /** Under 18: no flags, no adaptive work and no body numbers, even with weigh-ins and a tape measurement. */
    @Test fun aMinorGetsNoFlagsNoAdaptiveAndNoBodyNumbers() {
        runBlocking {
            c.repo.saveProfile(DietProfile(birthYear = today.year - 16, sexForEstimate = "F", heightCm = 158.0, goal = "LOSE", goalStartedEpochDay = day - 60))
            for (i in 0..56 step 2) c.repo.addWeighIn(day - 56 + i, 60.0 * (1 - 0.02 * i / 7.0))
            c.repo.addMeasurement(Measurement(epochDay = day, waistCm = 72.0, neckCm = 30.0, hipCm = 92.0, createdAt = 0))
        }
        val vm = restart()
        awaitTrue { vm.ui.value.weighIns.size == 29 && vm.ui.value.measurements.isNotEmpty() }
        vm.onFoodOpen()
        Thread.sleep(400)
        awaitTrue { vm.ui.value.loaded }
        val u = vm.ui.value
        assertTrue(u.minor)
        assertEquals(emptyList(), u.flags)
        assertNull(u.adaptive)
        assertNull(u.bmi)
        assertNull(u.whtr)
        assertNull(u.bodyFat)
        assertNull(u.insight)
        assertNull(u.targets)
        assertEquals(0, c.db.query("SELECT COUNT(*) FROM flag_shown", null).use { it.moveToFirst(); it.getInt(0) })
        // The goal isn't touched either (no switch note for a minor).
        assertEquals("LOSE", u.profile!!.goal)
    }
}
