package app.klabs.kinetry.diet.d2

import app.klabs.kinetry.core.diet.DietMode
import app.klabs.kinetry.core.diet.Goal
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.SafetyAnswers
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietClock
import app.klabs.kinetry.diet.ui.DietViewModel
import app.klabs.kinetry.diet.ui.SetupDraft
import app.klabs.kinetry.diet.ui.SetupResult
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
import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Tester's edge cases for DietViewModel: the day changing under it, process death, the Food tab setting. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TesterViewModelEdgeTest {
    private val context = RuntimeEnvironment.getApplication()
    private var today = LocalDate.of(2026, 12, 22)
    private var hour = 23
    private lateinit var c: TestDietContainer
    private lateinit var holder: VmHolder
    private val vm: DietViewModel get() = holder.vm

    @Before fun setUp() {
        c = TestDietContainer(context, TestPacks.withFixture(context))
        c.reset(SetupState.NONE)
        holder = VmHolder(c, DietClock(today = { today }, hour = { hour }, now = { System.currentTimeMillis() }))
        awaitTrue { vm.ui.value.loaded }
    }

    @After fun tearDown() = runBlocking {
        holder.clear()
        Thread.sleep(200)
        c.packs?.close(PackKind.FOOD_BASE)
        c.db.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    private fun adult(): SetupResult = SetupResult(
        profile = DietProfile(birthYear = 1990, sexForEstimate = "F", heightCm = 160.0, activity = "LIGHT", goal = "MAINTAIN"),
        weightKg = 58.0, safety = SafetyAnswers(), state = SetupState.DONE, justTrack = false,
    )

    private fun setUpAdult() {
        vm.finishSetup(adult())
        awaitTrue { vm.ui.value.mode == DietMode.TARGETS && vm.ui.value.settings.setupState == SetupState.DONE }
    }

    /**
     * The ViewModel lives as long as the activity, often for days in the background. It reads the date once, so
     * after midnight the Food tab still shows yesterday and a meal logged at 00:30 goes into yesterday's diary.
     */
    // @Ignore("BUG: DietViewModel reads today once; after midnight the Log shows yesterday and new entries go to yesterday")
    @Test fun theDayMovesOnAtMidnight() {
        setUpAdult()
        val roti = TestPacks.choice(c.packs!!, "kin:roti")
        today = today.plusDays(1)
        hour = 0
        var saved: FoodLogEntry? = null
        vm.log(roti, serving("roti", 1.0), MealSlot.LATE_NIGHT, "SEARCH") { saved = it }
        awaitTrue { saved != null }
        assertEquals(today.toEpochDay(), saved!!.epochDay, "a meal at 00:30 belongs to the new day")
        assertEquals(today, vm.ui.value.today, "the Log moves to the new day")
    }

    @Test fun theDayIsTheDevicesLocalDate() {
        val old = TimeZone.getDefault()
        try {
            for (zone in listOf("Asia/Kolkata", "America/Los_Angeles", "Pacific/Kiritimati", "UTC")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                assertEquals(LocalDate.now(ZoneId.of(zone)), DietClock().today(), zone)
            }
        } finally {
            TimeZone.setDefault(old)
        }
    }

    /**
     * Process death on the search screen: the navigation back stack comes back, but `food/search` carries no slot
     * (§2 lists the route as `food/search?slot=`) and the ViewModel has no SavedStateHandle, so the slot the user
     * opened search for (Breakfast at 08:00, or any slot's own Add) is replaced by a hard-coded Lunch.
     */
    // @Ignore("BUG: after process death search adds to Lunch: the route has no ?slot= and the VM keeps the slot only in memory")
    @Test fun searchSlotSurvivesProcessDeath() {
        hour = 8
        vm.setSlot(MealSlot.BREAKFAST)
        holder.clear()
        holder = VmHolder(c, DietClock(today = { today }, hour = { hour }, now = { System.currentTimeMillis() }))
        assertTrue(DietRoutes.SEARCH.contains("slot"), "route ${DietRoutes.SEARCH} has no slot argument")
        assertEquals(MealSlot.BREAKFAST, vm.search.value.slot)
    }

    @Test fun notForMeHidesTheTabAndTheTodayCardAndSettingsBringBackOnlyTheTab() {
        vm.hideTab()
        awaitTrue { !vm.ui.value.settings.showFoodTab }
        assertFalse(vm.ui.value.settings.todayCard)
        vm.updateSettings { it.copy(showFoodTab = true) }
        awaitTrue { vm.ui.value.settings.showFoodTab }
        assertFalse(vm.ui.value.settings.todayCard, "no Today card until setup is finished")
        setUpAdult()
        assertTrue(vm.ui.value.settings.todayCard)
        vm.updateSettings { it.copy(showFoodTab = false) }
        awaitTrue { !vm.ui.value.settings.showFoodTab }
        assertFalse(vm.ui.value.settings.todayCard, "hidden with the tab")
        assertEquals(SetupState.DONE, vm.ui.value.settings.setupState, "hiding the tab keeps the setup")
        assertNotNull(vm.ui.value.profile, "and the diary")
    }

    @Test fun aCustomTargetTypedInJustTrackIsStillClampedWhenTargetsShow() {
        vm.finishSetup(adult().copy(justTrack = true))
        awaitTrue { vm.ui.value.settings.setupState == SetupState.DONE && vm.ui.value.mode == DietMode.TRACK && vm.ui.value.profile != null }
        vm.setCustomTarget(500)
        awaitTrue { vm.ui.value.profile?.customKcal != null }
        vm.updateSettings { it.copy(justTrack = false) }
        awaitTrue { vm.ui.value.mode == DietMode.TARGETS }
        val t = assertNotNull(vm.ui.value.targets)
        assertEquals(t.floorKcal, t.kcal, "never shown below the floor")
        assertTrue(t.customClamped)
    }

    @Test fun theSafetyAnswerAskedAgainUnlocksTargets() {
        setUpAdult()
        c.safety.clear()
        awaitTrue { vm.ui.value.needsSafetyAnswer }
        assertEquals(DietMode.TRACK, vm.ui.value.mode)
        vm.answerSafety(SafetyAnswers(eatingDisorder = true))
        awaitTrue { !vm.ui.value.needsSafetyAnswer }
        assertEquals(DietMode.TRACK, vm.ui.value.mode, "an eating-disorder answer keeps targets off")
        vm.answerSafety(SafetyAnswers())
        awaitTrue { vm.ui.value.mode == DietMode.TARGETS }
    }

    @Test fun seniorsGetTargetsAndSetupDefaultsToMaintain() {
        assertEquals(Goal.MAINTAIN, SetupDraft(birthYear = "1950").effectiveGoal(), "65+: no deficit by default (§3.1)")
        vm.finishSetup(adult().copy(profile = adult().profile.copy(birthYear = 1950)))
        awaitTrue { vm.ui.value.mode == DietMode.TARGETS }
        assertEquals(76, vm.ui.value.age)
        assertEquals(0.0, vm.ui.value.targets!!.adjustment)
    }

    @Test fun waterNeverGoesBelowZeroOrPastTheRow() {
        setUpAdult()
        vm.setGlasses(-3)
        awaitTrue { vm.ui.value.waterMl == 0 }
        vm.setGlasses(40)
        awaitTrue { vm.ui.value.waterMl == 10_000 }
        assertEquals(vm.ui.value.glassesTotal, vm.ui.value.glasses, "the row shows at most its glasses")
    }
}
