package app.klabs.kinetry.diet.d3

import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.diet.d2.TestDietContainer
import app.klabs.kinetry.diet.d2.VmHolder
import app.klabs.kinetry.diet.d2.awaitTrue
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietClock
import app.klabs.kinetry.diet.ui.DietViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Body tab's actions through DietViewModel: low-BMI switch, adaptive snapshots, flags and their throttle. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BodyViewModelTest {
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 22)
    private val day = today.toEpochDay()
    private var now = 1_800_000_000_000L
    private lateinit var c: TestDietContainer
    private lateinit var vm: DietViewModel
    private lateinit var holder: VmHolder

    @Before fun setUp() {
        c = TestDietContainer(context, null)
        c.reset(SetupState.DONE)
        holder = VmHolder(c, DietClock(today = { today }, hour = { 13 }, now = { now }))
        vm = holder.vm
        awaitTrue { vm.ui.value.loaded }
    }

    @After fun tearDown() = runBlocking {
        holder.clear()
        Thread.sleep(200)
        c.db.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    private fun profile(goal: String = "MAINTAIN", weigh: Boolean = true) {
        runBlocking {
            c.repo.saveProfile(DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 175.0, activity = "MODERATE", goal = goal, goalStartedEpochDay = day - 60))
            c.safety.save(NoTargetsReason.NONE)
            if (weigh) c.repo.addWeighIn(day - 1, 70.0)
        }
        awaitTrue { vm.ui.value.profile?.goal == goal && (!weigh || vm.ui.value.weighIns.isNotEmpty()) }
    }

    /** The data just written has reached the screen state (onFoodOpen reads it from there). */
    private fun settled(weighIns: Int) = awaitTrue { vm.ui.value.weighIns.size == weighIns && vm.ui.value.profile != null }

    /** Fix round 1: the switch goes by the trend, so it needs weigh-ins that stay low, not one low number. */
    @Test fun loseGoalSwitchesToMaintainUnderBmi185() {
        profile("LOSE", weigh = false)
        runBlocking { for (d in day - 21..day - 1 step 3) c.repo.addWeighIn(d, 56.0) }
        // 56 kg at 175 cm is BMI 18.3.
        vm.saveWeighIn(56.0)
        awaitTrue { vm.ui.value.profile?.goal == "MAINTAIN" }
        awaitTrue { FlagKind.GOAL_SWITCHED in vm.ui.value.flags }
        vm.dismissFlag(FlagKind.GOAL_SWITCHED)
        awaitTrue { FlagKind.GOAL_SWITCHED !in vm.ui.value.flags }
    }

    @Test fun weighInSavesForTodayAndReachesTheSink() {
        val written = mutableListOf<Pair<Long, Double>>()
        app.klabs.kinetry.diet.DietContainer.weightSink = object : app.klabs.kinetry.diet.WeightSink {
            override suspend fun written(epochDay: Long, kg: Double) { written += epochDay to kg }
            override suspend fun deleted(epochDay: Long) { written += epochDay to -1.0 }
        }
        try {
            profile(weigh = false)
            vm.saveWeighIn(70.3)
            awaitTrue { vm.ui.value.weighIns.size == 1 }
            assertEquals(day, vm.ui.value.weighIns.single().epochDay)
            awaitTrue { written == listOf(day to 70.3) }
            vm.deleteWeighIn(day)
            awaitTrue { vm.ui.value.weighIns.isEmpty() }
            awaitTrue { written.last() == day to -1.0 }
        } finally {
            app.klabs.kinetry.diet.DietContainer.weightSink = null
        }
    }

    private fun logDays(n: Int, kcal: Double) = runBlocking {
        for (i in 1..n) {
            c.repo.quickAdd("Day", Nutrients(kcal, 80.0, 250.0, 60.0, 25.0), MealSlot.LUNCH, day - i)
            c.repo.setComplete(day - i, true)
        }
    }

    private fun weighEvery(days: Int, kg: (Int) -> Double, span: Int = 60) = runBlocking {
        for (i in 0..span step days) c.repo.addWeighIn(day - span + i, kg(i))
    }

    /** Acceptance 4: stays at the prior under 14 complete days. */
    @Test fun adaptiveWaitsForEnoughData() {
        profile()
        logDays(10, 2200.0)
        weighEvery(2, { 70.0 })
        settled(runBlocking { c.repo.weighInsNow().size })
        awaitTrue { vm.ui.value.targets != null }
        vm.onFoodOpen()
        awaitTrue { vm.ui.value.adaptive != null }
        assertEquals(10, vm.ui.value.adaptive!!.completeDays)
        assertFalse(vm.ui.value.adaptive!!.ready)
        assertNull(runBlocking { c.repo.latestSnapshotNow() })
        assertEquals(1.0, vm.ui.value.adaptiveFactor)
    }

    /** Acceptance 4: a recompute moves the target by at most 150 kcal, and only once a week. */
    @Test fun adaptiveMovesAtMost150() {
        profile()
        weighEvery(2, { 70.0 })
        val before = run { awaitTrue { vm.ui.value.targets != null }; vm.ui.value.targets!!.kcal!! }
        logDays(21, 1900.0)
        settled(runBlocking { c.repo.weighInsNow().size })
        vm.onFoodOpen()
        awaitTrue { runBlocking { c.repo.latestSnapshotNow() } != null }
        val snap = runBlocking { c.repo.latestSnapshotNow() }!!
        assertEquals(day, snap.weekStartEpochDay)
        assertTrue(abs(snap.tdeeUsed - snap.tdeePrior) <= 150.0 + 1e-6)
        awaitTrue { vm.ui.value.snapshot != null }
        val after = vm.ui.value.targets!!.kcal!!
        assertTrue(abs(before - after) <= 150, "$before → $after")
        assertTrue(after < before)
        // Opening again the same week doesn't recompute.
        vm.onFoodOpen()
        Thread.sleep(300)
        awaitTrue { vm.ui.value.adaptive != null }
        assertEquals(1, runBlocking { c.db.query("SELECT COUNT(*) FROM target_snapshot", null).use { it.moveToFirst(); it.getInt(0) } })
    }

    /** Acceptance 5: a flag shows, is dismissed, stays away for 14 days, then can show again. */
    @Test fun fastLossFlagThrottle() {
        profile("LOSE")
        // About 1.8% a week for 8 weeks, weighed every other day up to today.
        weighEvery(2, { i -> 80.0 * (1 - 0.018 * i / 7.0) }, span = 56)
        settled(runBlocking { c.repo.weighInsNow().size })
        vm.onFoodOpen()
        awaitTrue { FlagKind.FAST_LOSS in vm.ui.value.flags }
        vm.dismissFlag(FlagKind.FAST_LOSS)
        awaitTrue { FlagKind.FAST_LOSS !in vm.ui.value.flags }
        now += 13L * 86_400_000L
        vm.onFoodOpen()
        Thread.sleep(300)
        awaitTrue { vm.ui.value.loaded }
        assertFalse(FlagKind.FAST_LOSS in vm.ui.value.flags)
        now += 1L * 86_400_000L
        vm.onFoodOpen()
        awaitTrue { FlagKind.FAST_LOSS in vm.ui.value.flags }
    }

    @Test fun belowFloorTwiceShowsSupportOnce() {
        profile()
        awaitTrue { vm.ui.value.targets != null }
        vm.setCustomTarget(900)
        awaitTrue { vm.ui.value.profile?.customKcal == 900 }
        assertFalse(FlagKind.BELOW_FLOOR_EDITS in vm.ui.value.flags)
        vm.setCustomTarget(1000)
        awaitTrue { FlagKind.BELOW_FLOOR_EDITS in vm.ui.value.flags }
        vm.dismissFlag(FlagKind.BELOW_FLOOR_EDITS)
        awaitTrue { FlagKind.BELOW_FLOOR_EDITS !in vm.ui.value.flags }
    }

    @Test fun akaIsMarkedShownOnce() {
        profile()
        assertFalse(vm.ui.value.settings.akaShown)
        vm.markAkaShown()
        awaitTrue { vm.ui.value.settings.akaShown }
        // Delete diet data keeps it: "often called 'skinny fat'" appears once in the app's lifetime.
        runBlocking { DietViewModel.deleteDietData(c) }
        awaitTrue { vm.ui.value.profile == null }
        assertTrue(vm.ui.value.settings.akaShown)
    }

    @Test fun bodyFatForBmrOnlyWhenChosenAndFromTape() {
        profile()
        runBlocking { c.repo.addWeighIn(day, 70.0) }
        awaitTrue { vm.ui.value.targets != null }
        assertNull(vm.ui.value.targets!!.bmrKatch)
        // BMI-only estimate: never used, even when chosen.
        vm.setBodyFatForBmr(true)
        awaitTrue { vm.ui.value.profile?.bfForBmr == true }
        assertNull(vm.ui.value.bodyFatForBmr)
        vm.saveMeasurement(84.0, 37.0, null, null, null)
        awaitTrue { vm.ui.value.waist != null }
        assertNotNull(vm.ui.value.bodyFatForBmr)
        assertNotNull(vm.ui.value.targets!!.bmrKatch)
    }
}
