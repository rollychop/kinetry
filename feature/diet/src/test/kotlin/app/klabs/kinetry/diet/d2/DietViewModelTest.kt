package app.klabs.kinetry.diet.d2

import app.klabs.kinetry.core.diet.DietMode
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.diet.SafetyAnswers
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietClock
import app.klabs.kinetry.diet.ui.DietViewModel
import app.klabs.kinetry.diet.ui.SetupResult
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

/** DietViewModel over an in-memory diet.db and the fixture pack. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DietViewModelTest {
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 22)
    private lateinit var c: TestDietContainer
    private lateinit var vm: DietViewModel
    private lateinit var holder: VmHolder

    @Before fun setUp() {
        c = TestDietContainer(context, TestPacks.withFixture(context))
        c.reset(SetupState.NONE)
        holder = VmHolder(c, DietClock(today = { today }, hour = { 13 }, now = { 5_000L }))
        vm = holder.vm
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

    private fun adultSetup(download: Boolean = false, weight: Double? = 70.0) = SetupResult(
        profile = DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 175.0, activity = "MODERATE", goal = "LOSE"),
        weightKg = weight, safety = SafetyAnswers(), state = SetupState.DONE, justTrack = false, download = download,
    )

    @Test fun setupGivesTargetsAndTheTodayCard() {
        vm.finishSetup(adultSetup())
        awaitTrue { vm.ui.value.mode == DietMode.TARGETS && vm.ui.value.settings.todayCard }
        val u = vm.ui.value
        assertEquals(2100, u.targets?.kcal, "age 36: BMR 1618.75 × 1.55 − 385, rounded")
        assertTrue(u.settings.todayCard)
        assertEquals(today.toEpochDay(), u.profile?.goalStartedEpochDay)
        assertEquals(0, c.downloads, "no download without the tap")
    }

    @Test fun downloadAndFinishStartsOneDownload() {
        vm.finishSetup(adultSetup(download = true))
        awaitTrue { c.downloads == 1 }
    }

    @Test fun skippedWeightIsJustTrack() {
        vm.finishSetup(adultSetup(weight = null).let { it.copy(profile = it.profile.copy(goal = "TRACK")) })
        awaitTrue { vm.ui.value.settings.setupState == SetupState.DONE && vm.ui.value.profile != null && vm.ui.value.safety != null }
        assertEquals(DietMode.TRACK, vm.ui.value.mode)
        assertNull(vm.ui.value.targets)
    }

    @Test fun underEighteenDiaryHasNoNumbers() {
        vm.finishSetup(
            SetupResult(DietProfile(birthYear = 2011), weightKg = null, safety = null, state = SetupState.DIARY, justTrack = true),
        )
        awaitTrue { vm.ui.value.profile != null }
        val u = vm.ui.value
        assertEquals(DietMode.DIARY_NO_NUMBERS, u.mode)
        assertFalse(u.showKcal)
        assertNull(c.safety.reason.value, "no safety question for under-18s")
    }

    @Test fun logEditDeleteAndUndo() {
        vm.finishSetup(adultSetup())
        awaitTrue { vm.ui.value.mode == DietMode.TARGETS && vm.ui.value.settings.setupState == SetupState.DONE }
        val roti = TestPacks.choice(c.packs!!, "kin:roti")
        var saved: app.klabs.kinetry.diet.data.user.FoodLogEntry? = null
        vm.log(roti, serving("roti", 2.0), MealSlot.LUNCH, "SEARCH") { saved = it }
        awaitTrue { vm.ui.value.entries.size == 1 && saved != null }
        assertEquals(224.0, vm.ui.value.summary.totals.kcal, 1e-6)
        vm.edit(saved!!, serving("roti", 3.0), MealSlot.DINNER)
        awaitTrue { vm.ui.value.entries.singleOrNull()?.unitCount == 3.0 }
        assertEquals("DINNER", vm.ui.value.entries.single().slot)
        val e = vm.ui.value.entries.single()
        vm.delete(e)
        awaitTrue { vm.ui.value.entries.isEmpty() }
        vm.undoDelete(e)
        awaitTrue { vm.ui.value.entries.size == 1 }
    }

    @Test fun waterAndDayStatus() {
        vm.finishSetup(adultSetup())
        awaitTrue { vm.ui.value.mode == DietMode.TARGETS && vm.ui.value.settings.setupState == SetupState.DONE }
        vm.setGlasses(4)
        awaitTrue { vm.ui.value.glasses == 4 }
        assertEquals(10, vm.ui.value.glassesTotal)
        vm.setOccasion(true)
        awaitTrue { vm.ui.value.occasion }
        vm.setComplete(true)
        awaitTrue { vm.ui.value.day?.complete == true }
    }

    @Test fun quickAddAndCustomTarget() {
        vm.finishSetup(adultSetup())
        awaitTrue { vm.ui.value.mode == DietMode.TARGETS && vm.ui.value.settings.setupState == SetupState.DONE }
        vm.quickAdd("Canteen thali", Nutrients(650.0, 18.0), MealSlot.LUNCH)
        awaitTrue { vm.ui.value.entries.size == 1 }
        assertNull(vm.ui.value.entries.single().grams)
        vm.setCustomTarget(900)
        awaitTrue { vm.ui.value.profile?.customKcal != null }
        val t = assertNotNull(vm.ui.value.targets)
        assertEquals(t.floorKcal, t.kcal, "a typed target below the floor is clamped")
    }

    @Test fun deleteDietDataKeepsTheTab() {
        vm.finishSetup(adultSetup())
        awaitTrue { vm.ui.value.mode == DietMode.TARGETS && vm.ui.value.settings.setupState == SetupState.DONE }
        vm.deleteAll()
        awaitTrue { vm.ui.value.profile == null && vm.ui.value.settings.setupState == SetupState.NONE }
        assertTrue(vm.ui.value.settings.showFoodTab)
        assertNull(c.safety.reason.value)
    }
}
