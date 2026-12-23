package app.klabs.kinetry.diet.d3

import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.diet.data.DietTransfer
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.d2.TestDietContainer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D3 data: weigh-ins, measurements, intakes, flags, target edits, and export → import (acceptance 6). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BodyDataTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var c: TestDietContainer
    private val repo get() = c.repo
    private val dao get() = c.db.diet()

    @Before fun setUp() {
        c = TestDietContainer(context, null)
        c.reset()
    }

    @After fun tearDown() {
        c.db.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
    }

    @Test fun oneWeighInPerDayLastWins() = runBlocking {
        repo.addWeighIn(100, 70.0)
        repo.addWeighIn(100, 70.4)
        repo.addWeighIn(103, 70.1)
        assertEquals(listOf(100L to 70.4, 103L to 70.1), repo.weighInsNow().map { it.epochDay to it.kg })
        repo.deleteWeighIn(100)
        assertEquals(listOf(103L), repo.weighIns.first().map { it.epochDay })
    }

    @Test fun intakesCountLoggedDaysAndMarkComplete() = runBlocking {
        repo.quickAdd("A", Nutrients(800.0, 0.0, 0.0, 0.0, 0.0), MealSlot.LUNCH, 10)
        repo.quickAdd("B", Nutrients(700.0, 0.0, 0.0, 0.0, 0.0), MealSlot.DINNER, 10)
        repo.quickAdd("C", Nutrients(500.0, 0.0, 0.0, 0.0, 0.0), MealSlot.LUNCH, 11)
        repo.setComplete(10, true)
        repo.setComplete(11, false)
        // A day marked complete with nothing logged is never a zero.
        repo.setComplete(12, true)
        val days = repo.intakes(0, 20).sortedBy { it.day }
        assertEquals(listOf(10L, 11L), days.map { it.day })
        assertEquals(1500.0, days[0].kcal)
        assertTrue(days[0].complete)
        assertFalse(days[1].complete)
    }

    @Test fun measurementsKeepEachSitesLatest() = runBlocking {
        repo.addMeasurement(Measurement(epochDay = 10, waistCm = 86.0, neckCm = 38.0, createdAt = 0))
        repo.addMeasurement(Measurement(epochDay = 20, waistCm = 84.0, createdAt = 0))
        val m = repo.measurements.first()
        assertEquals(2, m.size)
        val ui = app.klabs.kinetry.diet.ui.DietUi(measurements = m)
        assertEquals(84.0, ui.waist!!.cm)
        assertEquals(20L, ui.waist!!.day)
        assertEquals(38.0, ui.neck!!.cm)
        assertNull(ui.hip)
    }

    @Test fun flagsAndTargetEdits() = runBlocking {
        assertTrue(repo.flagRecords().isEmpty())
        repo.flagShown(FlagKind.FAST_LOSS)
        assertNull(repo.flagRecords()[FlagKind.FAST_LOSS]!!.dismissedAt)
        repo.dismissFlag(FlagKind.FAST_LOSS)
        assertNotNull(repo.flagRecords()[FlagKind.FAST_LOSS]!!.dismissedAt)
        // Only attempts under the floor are kept.
        repo.recordTargetEdit(1600, 1500)
        repo.recordTargetEdit(1000, 1500)
        repo.recordTargetEdit(900, 1500)
        assertEquals(2, repo.belowFloorEditsSince(0))
    }

    /** Acceptance 6: export → import restores the diet data, without the safety answer. */
    @Test fun exportImportRoundTrip() = runBlocking {
        c.safety.save(NoTargetsReason.HEALTH_CONDITION)
        repo.saveProfile(DietProfile(birthYear = 1990, sexForEstimate = "F", heightCm = 160.0, goal = "MAINTAIN", bfForBmr = true))
        repo.addWeighIn(100, 58.0)
        repo.addWeighIn(104, 57.6)
        repo.addMeasurement(Measurement(epochDay = 101, waistCm = 74.0, neckCm = 31.0, hipCm = 97.0, createdAt = 0))
        val customId = repo.saveCustom(CustomFood(name = "Masala peanuts", basis = "PER_SERVING", kcal = 250.0, servingLabel = "1 packet", createdAt = 0, updatedAt = 0))
        repo.quickAdd("Thali", Nutrients(650.0, 20.0, 90.0, 22.0, 8.0), MealSlot.LUNCH, 104)
        repo.toggleFavourite("custom:$customId", "Masala peanuts", true)
        repo.setComplete(104, true)
        repo.setWater(104, 1500)
        val log = dao.allEntries()
        repo.savePlate("Usual lunch", log)

        val json = DietTransfer.exportJson(c.db)!!
        val text = json.toString()
        assertFalse(text.contains("HEALTH_CONDITION") || text.contains("noTargets") || text.contains("safety"), "no safety answer in the file")

        // A fresh phone: everything deleted, a custom food already there so ids differ.
        repo.deleteAll()
        repo.saveCustom(CustomFood(name = "Other", basis = "PER_100G", kcal = 100.0, servingLabel = "100 g", servingG = 100.0, createdAt = 0, updatedAt = 0))
        val data = DietTransfer.parse(json)!!
        val count = DietTransfer.import(repo, c.db, data, replace = false)
        assertEquals(1, count.entries)
        assertEquals(2, count.weighIns)
        assertEquals(1, count.measurements)

        val p = repo.profileNow()!!
        assertEquals("F", p.sexForEstimate)
        assertTrue(p.bfForBmr)
        assertEquals(listOf(57.6), repo.weighInsNow().filter { it.epochDay == 104L }.map { it.kg })
        assertEquals(97.0, repo.measurements.first().single().hipCm)
        assertEquals(1500, repo.waterMl(104).first())
        assertEquals(true, repo.dayStatus(104).first()?.complete)
        // The custom food got a new id, and the favourite follows it.
        val peanuts = dao.allCustom().single { it.name == "Masala peanuts" }
        assertEquals(listOf("custom:${peanuts.id}"), repo.favourites.first().map { it.foodRef })
        assertEquals("Usual lunch", repo.plates.first().single().plate.name)
        // The safety answer on this phone is untouched by an import.
        assertEquals(NoTargetsReason.HEALTH_CONDITION, c.safety.reason.value)

        // Importing the same file again (merge) adds nothing.
        val again = DietTransfer.import(repo, c.db, data, replace = false)
        assertEquals(0, again.entries)
        assertEquals(0, again.weighIns)
        assertEquals(0, again.measurements)
        assertEquals(1, repo.plates.first().size)
        assertEquals(2, dao.allCustom().size)
    }

    @Test fun badRowsAreSkipped() = runBlocking {
        val data = app.klabs.kinetry.diet.data.DietExport(
            weighIns = listOf(app.klabs.kinetry.diet.data.user.WeighIn(5, Double.NaN, 0), app.klabs.kinetry.diet.data.user.WeighIn(6, 900.0, 0), app.klabs.kinetry.diet.data.user.WeighIn(7, 70.0, 0)),
        )
        val n = DietTransfer.import(repo, c.db, data, replace = false)
        assertEquals(1, n.weighIns)
        assertEquals(listOf(7L), repo.weighInsNow().map { it.epochDay })
        assertEquals("IMPORT", repo.weighInsNow().single().source)
    }

    @Test fun noDietDataExportsNothing() = runBlocking {
        assertNull(DietTransfer.exportJson(c.db))
    }
}
