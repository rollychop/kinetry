package app.klabs.kinetry.diet.d3

import androidx.room.withTransaction
import app.klabs.kinetry.core.diet.BfMethod
import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.diet.d2.TestDietContainer
import app.klabs.kinetry.diet.d2.VmHolder
import app.klabs.kinetry.diet.d2.awaitTrue
import app.klabs.kinetry.diet.data.DietExport
import app.klabs.kinetry.diet.data.DietTransfer
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.data.user.TargetSnapshot
import app.klabs.kinetry.diet.data.user.WeighIn
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietClock
import app.klabs.kinetry.diet.ui.DietUi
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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D3 fix round 1 through the ViewModel and the data layer: flags only with targets, no body verdicts with a
 * no-targets reason, the trend-based low-BMI switch, the adaptive reset on an activity change, Hide weight and the
 * BMI-only estimate, stale sites, and an import that is one transaction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BodyFixRound1VmTest {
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

    private fun profile(goal: String, reason: NoTargetsReason = NoTargetsReason.NONE, activity: String = "MODERATE") = runBlocking {
        c.repo.saveProfile(DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 175.0, activity = activity, goal = goal, goalStartedEpochDay = day - 60))
        c.safety.save(reason)
    }

    /** Fast loss (about 1.8% a week, every other day) and low intake (600 kcal on 7 complete days). */
    private fun losingFastAndEatingLittle() = runBlocking {
        for (i in 0..56 step 2) c.repo.addWeighIn(day - 56 + i, 80.0 * (1 - 0.018 * i / 7.0))
        for (i in 1..7) {
            c.repo.quickAdd("Day", Nutrients(600.0, 20.0, 80.0, 20.0, 10.0), MealSlot.LUNCH, day - i)
            c.repo.setComplete(day - i, true)
        }
    }

    private fun flagsAfterOpen(): List<FlagKind> {
        awaitTrue { vm.ui.value.weighIns.size == 29 && vm.ui.value.profile != null }
        vm.onFoodOpen()
        Thread.sleep(400)
        awaitTrue { vm.ui.value.loaded }
        return vm.ui.value.flags
    }

    @Test fun fastLossAndLowIntakeShowWithALoseTarget() {
        profile("LOSE")
        losingFastAndEatingLittle()
        awaitTrue { vm.ui.value.weighIns.size == 29 }
        vm.onFoodOpen()
        awaitTrue { FlagKind.FAST_LOSS in vm.ui.value.flags && FlagKind.LOW_INTAKE in vm.ui.value.flags }
    }

    @Test fun noFlagsInJustTrack() {
        profile("LOSE")
        runBlocking { c.settings.update { it.copy(justTrack = true) } }
        losingFastAndEatingLittle()
        awaitTrue { vm.ui.value.settings.justTrack }
        assertEquals(emptyList(), flagsAfterOpen())
    }

    @Test fun noFlagsWithAHealthConditionOrPregnancy() {
        for (reason in listOf(NoTargetsReason.HEALTH_CONDITION, NoTargetsReason.PREGNANCY_OR_BREASTFEEDING)) {
            runBlocking { c.db.diet().clearWeighIns(); c.db.diet().clearFoodLog() }
            profile("LOSE", reason)
            losingFastAndEatingLittle()
            awaitTrue { vm.ui.value.safety == reason }
            assertEquals(emptyList(), flagsAfterOpen(), "$reason")
        }
    }

    @Test fun noFastLossFlagOnMaintain() {
        profile("MAINTAIN")
        losingFastAndEatingLittle()
        awaitTrue { vm.ui.value.weighIns.size == 29 && vm.ui.value.targets != null }
        vm.onFoodOpen()
        // Eating enough still applies to a Maintain target; "the pace you picked" doesn't.
        awaitTrue { FlagKind.LOW_INTAKE in vm.ui.value.flags }
        assertFalse(FlagKind.FAST_LOSS in vm.ui.value.flags, "${vm.ui.value.flags}")
    }

    @Test fun oneTypoDoesNotSwitchLoseToMaintain() {
        profile("LOSE")
        runBlocking { for (d in day - 21..day - 1 step 3) c.repo.addWeighIn(d, 75.0) }
        awaitTrue { vm.ui.value.weighIns.size == 7 }
        // 55 typed for 75 (BMI 18.0 on the raw value, under 18.5): the trend barely moves, so the goal stays.
        vm.saveWeighIn(55.0)
        awaitTrue { vm.ui.value.weighIns.size == 8 }
        Thread.sleep(300)
        assertEquals("LOSE", vm.ui.value.profile?.goal)
        assertTrue(vm.weighInOutlier(55.0))
        assertFalse(vm.weighInOutlier(74.0))
    }

    @Test fun anActivityChangeResetsAdaptiveAndAGoalOrPaceChangeKeepsIt() {
        profile("LOSE")
        runBlocking {
            c.repo.addWeighIn(day - 1, 80.0)
            c.repo.saveSnapshot(TargetSnapshot(day - 3, 2500.0, 2300.0, 0.5, 2400.0, 1900, 120, 30, 2500, false, "ADAPTIVE"))
        }
        awaitTrue { vm.ui.value.snapshot != null && vm.ui.value.targets != null }
        assertEquals(2400.0 / 2500.0, vm.ui.value.adaptiveFactor, 1e-9)
        val started = vm.ui.value.profile!!.goalStartedEpochDay
        // A pace tweak keeps the goal's start day and the factor.
        vm.saveProfile(vm.ui.value.profile!!.copy(ratePctPerWeek = 0.25))
        awaitTrue { vm.ui.value.profile?.ratePctPerWeek == 0.25 }
        assertEquals(started, vm.ui.value.profile!!.goalStartedEpochDay)
        assertEquals(2400.0 / 2500.0, vm.ui.value.adaptiveFactor, 1e-9)
        // A goal change keeps the factor (energy use doesn't depend on the goal) and moves the start day.
        vm.saveProfile(vm.ui.value.profile!!.copy(goal = "MAINTAIN"))
        awaitTrue { vm.ui.value.profile?.goal == "MAINTAIN" }
        assertEquals(day, vm.ui.value.profile!!.goalStartedEpochDay)
        assertEquals(2400.0 / 2500.0, vm.ui.value.adaptiveFactor, 1e-9)
        // An activity change goes back to the formula, and learning starts again from today.
        vm.saveProfile(vm.ui.value.profile!!.copy(activity = "VERY"))
        awaitTrue { vm.ui.value.snapshot?.reason == DietViewModel.REASON_ACTIVITY_CHANGED }
        assertEquals(1.0, vm.ui.value.adaptiveFactor, 1e-9)
        assertEquals(day, runBlocking { c.repo.lastActivityChange() })
    }

    // ---- DietUi (pure state) ----

    private fun ui(
        settings: DietSettings = DietSettings(setupState = SetupState.DONE),
        safety: NoTargetsReason = NoTargetsReason.NONE,
        measurements: List<Measurement> = emptyList(),
        kg: Double = 66.0,
    ) = DietUi(
        settings = settings, safety = safety, weightKg = kg, today = today,
        profile = DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 175.0, goal = "MAINTAIN", bfForBmr = true),
        weighIns = listOf(WeighIn(day - 7, kg, 0), WeighIn(day, kg, 0)), measurements = measurements,
    )

    @Test fun noTargetsReasonsShowNoBodyVerdicts() {
        val m = listOf(Measurement(epochDay = day, waistCm = 92.0, neckCm = 37.0, createdAt = 0))
        for (r in listOf(NoTargetsReason.PREGNANCY_OR_BREASTFEEDING, NoTargetsReason.HEALTH_CONDITION)) {
            val u = ui(safety = r, measurements = m)
            assertTrue(u.noTargetsReason)
            assertNull(u.bmi)
            assertNull(u.bmiClass)
            assertNull(u.whtr)
            assertNull(u.bodyFat)
            assertNull(u.insight)
            assertNull(u.targets)
        }
        assertNotNull(ui(measurements = m).insight, "the same numbers without a reason do give the insight")
    }

    @Test fun hideWeightLeavesOutTheBmiOnlyEstimate() {
        val hidden = ui(settings = DietSettings(setupState = SetupState.DONE, hideWeight = true))
        assertEquals(BfMethod.DEURENBERG, hidden.bodyFat?.method)
        assertNull(hidden.bodyFatShown)
        // Tape estimates don't use weight and stay.
        val tape = ui(settings = DietSettings(setupState = SetupState.DONE, hideWeight = true), measurements = listOf(Measurement(epochDay = day, waistCm = 84.0, neckCm = 37.0, createdAt = 0)))
        assertNotNull(tape.bodyFatShown)
        assertNotNull(ui().bodyFatShown)
    }

    @Test fun anOldNeckIsNotCombinedAndOldReadingsNeverFeedKatch() {
        val stale = ui(measurements = listOf(Measurement(epochDay = day - 365, neckCm = 37.0, createdAt = 0), Measurement(epochDay = day, waistCm = 84.0, createdAt = 0)))
        assertEquals(BfMethod.RFM, stale.bodyFat?.method)
        assertTrue(stale.sites.sitesDropped)
        val fresh = ui(measurements = listOf(Measurement(epochDay = day - 10, neckCm = 37.0, createdAt = 0), Measurement(epochDay = day, waistCm = 84.0, createdAt = 0)))
        assertEquals(BfMethod.NAVY_RFM, fresh.bodyFat?.method)
        assertNotNull(fresh.bodyFatForBmr)
        val old = ui(measurements = listOf(Measurement(epochDay = day - 120, waistCm = 84.0, neckCm = 37.0, createdAt = 0)))
        assertNotNull(old.bodyFat)
        assertTrue(old.sites.old(day))
        assertNull(old.bodyFatForBmr, "readings over 90 days old don't set the targets")
        // A scale value older than the tape doesn't outrank it.
        val device = ui(measurements = listOf(Measurement(epochDay = day - 20, deviceBfPct = 12.0, createdAt = 0), Measurement(epochDay = day, waistCm = 84.0, createdAt = 0)))
        assertEquals(BfMethod.RFM, device.bodyFat?.method)
    }

    // ---- Import ----

    @Test fun aFailedReplaceImportKeepsTheOldData(): Unit = runBlocking {
        c.repo.addWeighIn(day - 3, 70.0)
        c.repo.saveProfile(DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 175.0, goal = "MAINTAIN"))
        val file = DietExport(weighIns = listOf(WeighIn(day, 71.0, 0)))
        // The Replace clear runs inside the import's transaction: a failure after it rolls everything back.
        val failed = runCatching { c.db.withTransaction { DietTransfer.import(c.repo, c.db, file, replace = true); error("disk full") } }
        assertTrue(failed.isFailure)
        assertEquals(listOf(70.0), c.db.diet().weighInsNow().map { it.kg })
        assertNotNull(c.db.diet().profileNow())
    }

    @Test fun replaceKeepsTheFlagThrottle(): Unit = runBlocking {
        c.repo.flagShown(FlagKind.FAST_LOSS)
        c.repo.dismissFlag(FlagKind.FAST_LOSS)
        DietTransfer.import(c.repo, c.db, DietExport(weighIns = listOf(WeighIn(day, 71.0, 0))), replace = true)
        assertNotNull(c.db.diet().flag(FlagKind.FAST_LOSS.name)?.dismissedAt)
    }

    @Test fun duplicateMeasurementsInAFileImportOnce(): Unit = runBlocking {
        val m = Measurement(epochDay = day, waistCm = 84.0, neckCm = 37.0, createdAt = 0)
        val n = DietTransfer.import(c.repo, c.db, DietExport(measurements = listOf(m, m.copy(id = 9))), replace = false)
        assertEquals(1, n.measurements)
        assertEquals(1, c.db.diet().measurementsNow().size)
    }

    @Test fun anInvalidProfileIsLeftOutAndTheRestImports(): Unit = runBlocking {
        val bad = DietProfile(birthYear = 2030, sexForEstimate = "M", heightCm = 175.0, goal = "FOO", ratePctPerWeek = 5.0, customKcal = -1)
        val n = DietTransfer.import(c.repo, c.db, DietExport(profile = bad, weighIns = listOf(WeighIn(day, 70.0, 0))), replace = false)
        assertTrue(n.profileSkipped)
        assertNull(c.db.diet().profileNow())
        assertEquals(1, n.weighIns)
    }
}
