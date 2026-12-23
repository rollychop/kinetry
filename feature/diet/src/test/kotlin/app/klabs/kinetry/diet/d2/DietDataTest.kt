package app.klabs.kinetry.diet.d2

import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.diet.OilLevel
import app.klabs.kinetry.core.diet.Portions
import app.klabs.kinetry.diet.data.DietRepository
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.SearchRow
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.recomputed
import app.klabs.kinetry.diet.data.serving
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DietDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * diet.db (docs/diet-plan.md §6.1): FoodLogCopyTest, RecentQueryTest, PlateTest and CustomFoodBasisTest in one
 * class over an in-memory database and the fixture pack.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DietDataTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = DietDatabase.inMemory(context)
    private val packs = TestPacks.withFixture(context)
    private val repo = DietRepository(db, packs) { 1_000L }
    private val day = 20_000L

    @After fun close() = runBlocking {
        db.close()
        packs.close(PackKind.FOOD_BASE)
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    // FoodLogCopyTest
    @Test fun removingThePackLeavesHistoryAndOilEditsStillRecompute(): Unit = runBlocking {
        val dal = TestPacks.choice(packs, "kin:dal-tadka")
        val e = dal.toEntry(serving("katori", 1.0), MealSlot.LUNCH, day, 1L, "SEARCH")
        val id = repo.log(e)
        val before = repo.entry(id)!!
        assertEquals(165.0, before.kcal, 1e-6)
        assertEquals(110.0, before.kcal100)
        assertEquals(1.6, before.oilGPer100g)

        packs.remove(PackKind.FOOD_BASE)
        assertTrue(!packs.isInstalled(PackKind.FOOD_BASE))
        assertEquals(before, repo.entry(id), "history unchanged after the pack is removed")

        // Rich oil on the old entry, recomputed from its own per-100 g copy: +75% of 2.4 g oil = 1.8 g fat, 16.2 kcal.
        val rich = before.recomputed(before.serving().copy(oil = OilLevel.RICH))
        repo.update(rich)
        val after = repo.entry(id)!!
        assertEquals(165.0 + 16.2, after.kcal, 1e-6)
        assertEquals(before.uid, after.uid)
        // Changing only the oil back gives the original totals, not a rescale of the edited ones.
        assertEquals(165.0, after.recomputed(after.serving().copy(oil = OilLevel.MEDIUM)).kcal, 1e-6)
        // Grams double: totals double from per-100 g.
        assertEquals(330.0, after.recomputed(serving("katori", 2.0)).kcal, 1e-6)
        // A food no longer in any pack is rebuilt from its latest log entry.
        assertNotNull(repo.choice("base:kin:dal-tadka"))
    }

    @Test fun anEditThatKeepsTheServingKeepsTheTotals(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        val e = roti.toEntry(serving("roti", 2.0), MealSlot.LUNCH, day, 1L, "SEARCH")
        assertEquals(80.0, e.grams!!, 1e-6)
        val moved = e.recomputed(e.serving(), MealSlot.DINNER)
        assertEquals(e.kcal, moved.kcal, 1e-6)
        assertEquals("DINNER", moved.slot)
    }

    // RecentQueryTest
    @Test fun recentLeavesOutQuickAddsAndKeepsTheLatestPerFood(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        repo.log(roti.toEntry(serving("roti", 1.0), MealSlot.BREAKFAST, day, 10L, "SEARCH"))
        repo.log(roti.toEntry(serving("roti", 3.0), MealSlot.LUNCH, day, 20L, "SEARCH"))
        repo.quickAdd("Canteen thali", Nutrients(650.0), MealSlot.LUNCH, day)
        repo.quickAdd("Tea", Nutrients(90.0), MealSlot.SNACKS, day)
        val recent = repo.recent.first()
        assertEquals(listOf("base:kin:roti"), recent.map { it.foodRef })
        assertEquals(3.0, recent.single().unitCount)
    }

    // PlateTest
    @Test fun plateSavesTheSlotAndLogsEveryItem(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        val dal = TestPacks.choice(packs, "kin:dal-tadka")
        val a = roti.toEntry(serving("roti", 2.0), MealSlot.LUNCH, day, 1L, "SEARCH")
        val b = dal.toEntry(serving("katori", 1.0, OilLevel.RICH), MealSlot.LUNCH, day, 2L, "SEARCH")
        repo.log(a); repo.log(b)
        val plateId = repo.savePlate("Usual lunch", listOf(a, b))
        val plate = repo.plates.first().single()
        assertEquals(plateId, plate.plate.id)
        assertEquals(listOf("Roti (chapati)", "Dal tadka"), plate.sorted.map { it.name })
        assertEquals(2, repo.logPlate(plate, day + 1, MealSlot.DINNER))
        val next = repo.entries(day + 1).first()
        assertEquals(listOf("PLATE", "PLATE"), next.map { it.method })
        assertEquals(a.kcal + b.kcal, next.sumOf { it.kcal }, 1e-6)
        assertEquals("RICH", next[1].oilLevel)
        assertTrue(repo.search("usual", "ANY").first() is SearchRow.PlateRow)
        repo.deletePlate(plateId)
        assertTrue(repo.plates.first().isEmpty())
        assertTrue(db.diet().plate(plateId) == null)
    }

    @Test fun repeatFromYesterdayCopiesThatSlot(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        repo.log(roti.toEntry(serving("roti", 2.0), MealSlot.BREAKFAST, day - 1, 1L, "SEARCH"))
        repo.log(roti.toEntry(serving("roti", 1.0), MealSlot.DINNER, day - 1, 2L, "SEARCH"))
        assertEquals(1, repo.repeatYesterday(day, MealSlot.BREAKFAST))
        val today = repo.entries(day).first().single()
        assertEquals("REPEAT", today.method)
        assertEquals(2.0, today.unitCount)
        assertEquals(0, repo.repeatYesterday(day, MealSlot.LUNCH))
    }

    // CustomFoodBasisTest
    @Test fun customFoodsPer100gAndPerServing(): Unit = runBlocking {
        val per100 = repo.saveCustom(CustomFood(name = "Poha mix", basis = Portions.Basis.PER_100G.name, kcal = 360.0, proteinG = 7.0, servingLabel = "1 bowl", servingG = 60.0, createdAt = 0, updatedAt = 0))
        val pack = repo.saveCustom(CustomFood(name = "Masala peanuts", basis = Portions.Basis.PER_SERVING.name, kcal = 250.0, proteinG = 9.0, servingLabel = "1 packet", servingG = null, createdAt = 0, updatedAt = 0))
        val a = FoodChoice.fromCustom(db.diet().customFood(per100)!!)
        assertEquals(216.0, a.result(a.defaultServing()).totals.kcal, 1e-6, "one 60 g bowl at 360/100 g")
        assertEquals(listOf("serving", "g"), a.units.map { it.unit })
        val b = FoodChoice.fromCustom(db.diet().customFood(pack)!!)
        assertNull(b.per100, "no serving weight: servings only")
        assertEquals(listOf("serving"), b.units.map { it.unit })
        val e = b.toEntry(serving("serving", 1.5), MealSlot.SNACKS, day, 1L, "CUSTOM")
        assertEquals(375.0, e.kcal, 1e-6)
        assertNull(e.grams)
        // Editing a servings-only entry still works from its totals.
        assertEquals(250.0, e.recomputed(serving("serving", 1.0)).kcal, 1e-6)
        // Custom foods are found by search and come first.
        val rows = repo.search("masala", "ANY")
        assertEquals("custom:$pack", (rows.first() as SearchRow.FoodRow).choice.ref)
    }

    @Test fun dalAndHindiDalBothFindDalTadka(): Unit = runBlocking {
        fun refs(rows: List<SearchRow>) = rows.mapNotNull { (it as? SearchRow.FoodRow)?.choice?.ref }
        assertTrue("base:kin:dal-tadka" in refs(repo.search("dal", "ANY")))
        assertTrue("base:kin:dal-tadka" in refs(repo.search("दाल", "ANY")))
    }

    @Test fun dietPreferenceRanksFirstAndHidesNothing(): Unit = runBlocking {
        // "curry" finds chicken curry (NONVEG); a veg preference keeps it, after any veg match.
        val rows = repo.search("c", "VEG").mapNotNull { (it as? SearchRow.FoodRow)?.choice }
        val nonVeg = rows.indexOfFirst { it.dietTag == "NONVEG" }
        val lastVeg = rows.indexOfLast { it.dietTag == "VEG" }
        assertTrue(nonVeg >= 0, "nothing is hidden")
        assertTrue(lastVeg < nonVeg, "veg first: $rows")
        assertEquals(0, DietRepository.prefRank("EGG", "EGG"))
        assertEquals(1, DietRepository.prefRank("NONVEG", "EGG"))
        assertEquals(0, DietRepository.prefRank("NONVEG", "ANY"))
    }

    @Test fun deleteAllEmptiesTheDiary(): Unit = runBlocking {
        repo.quickAdd("Tea", Nutrients(90.0), MealSlot.SNACKS, day)
        repo.setWater(day, 750)
        repo.deleteAll()
        assertTrue(repo.entries(day).first().isEmpty())
        assertEquals(0, repo.waterMl(day).first())
        assertTrue(packs.isInstalled(PackKind.FOOD_BASE), "packs stay")
    }
}
