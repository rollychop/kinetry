package app.klabs.kinetry.diet.d2

import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.diet.OilLevel
import app.klabs.kinetry.core.diet.Portions
import app.klabs.kinetry.diet.data.DietRepository
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.SearchRow
import app.klabs.kinetry.diet.data.Serving
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.recomputed
import app.klabs.kinetry.diet.data.serving
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DietDatabase
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.FlagShown
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.data.user.SafetyStore
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.DietSettingsStore
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Ignore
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

/**
 * Tester's edge cases for diet.db and the repository (docs/diet-plan.md §2.3–2.5, §6.1, §2.10 Delete diet data):
 * edits after repeat and plates, per-100 g recompute, undo, custom foods at the extremes, search without a pack,
 * Recent's limit, plate cascade and that Delete diet data leaves nothing behind.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TesterDataEdgeTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = DietDatabase.inMemory(context)
    private val packs = TestPacks.withFixture(context)
    private var now = 1_000L
    private val repo = DietRepository(db, packs) { now }
    private val day = 20_000L

    @After fun close() = runBlocking {
        db.close()
        packs.close(PackKind.FOOD_BASE)
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    private fun count(table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM `$table`").use { it.moveToFirst(); it.getInt(0) }

    // --- Edits recompute from the entry's own copy ---

    /**
     * The Log sends only method QUICK to the quick add screen; every other entry opens the serving sheet, which
     * rebuilds the food from the entry's per-100 g copy. A quick add copied by Repeat from yesterday (method REPEAT)
     * has no per-100 g values, so the sheet previews 0 kcal and Save writes 0 over the 650 the user typed.
     */
    // @Ignore("BUG: editing a quick add copied by Repeat from yesterday (method REPEAT) recomputes it to 0 kcal")
    @Test fun repeatedQuickAddKeepsItsEnergyWhenEdited(): Unit = runBlocking {
        repo.quickAdd("Canteen thali", Nutrients(650.0, 18.0, 80.0, 25.0, 6.0), MealSlot.LUNCH, day - 1)
        assertEquals(1, repo.repeatYesterday(day, MealSlot.LUNCH))
        val copy = repo.entries(day).first().single()
        assertEquals("REPEAT", copy.method)
        assertEquals(650.0, copy.kcal, 1e-9)
        assertEquals(650.0, FoodChoice.fromEntry(copy).result(copy.serving()).totals.kcal, 1e-6, "the sheet's preview")
        val saved = copy.recomputed(copy.serving(), MealSlot.DINNER)
        assertEquals(650.0, saved.kcal, 1e-6, "Save with only the slot changed")
        assertEquals(18.0, saved.proteinG, 1e-6)
    }

    /** Same path through a saved plate: a quick add in a plate is logged with method PLATE and edits to 0 kcal. */
    // @Ignore("BUG: editing a quick add logged from a saved plate (method PLATE) recomputes it to 0 kcal")
    @Test fun plateQuickAddKeepsItsEnergyWhenEdited(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        repo.log(roti.toEntry(serving("roti", 2.0), MealSlot.LUNCH, day - 1, 1L, "SEARCH"))
        repo.quickAdd("Curd from home", Nutrients(120.0, 6.0), MealSlot.LUNCH, day - 1)
        val plateId = repo.savePlate("Usual lunch", repo.entries(day - 1).first())
        repo.logPlate(assertNotNull(db.diet().plate(plateId)), day, MealSlot.LUNCH)
        val curd = repo.entries(day).first().single { it.name == "Curd from home" }
        assertEquals("PLATE", curd.method)
        assertEquals(120.0, curd.kcal, 1e-9)
        assertEquals(120.0, curd.recomputed(curd.serving()).kcal, 1e-6)
    }

    @Test fun gramEditsRecomputeFromPer100BeforeAndAfterPackRemoval(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        val id = repo.log(roti.toEntry(serving("roti", 2.0), MealSlot.LUNCH, day, 1L, "SEARCH"))
        val e = assertNotNull(repo.entry(id))
        assertEquals(280.0, e.kcal100)
        // Switch to grams: 100 g is exactly the per-100 g value.
        val g100 = e.recomputed(Serving("g", 100.0, null, OilLevel.MEDIUM))
        assertEquals(280.0, g100.kcal, 1e-6)
        assertEquals(100.0, g100.grams!!, 1e-9)
        assertEquals("g", g100.unit)
        // Back to one roti from the gram entry: the unit weight is not known any more, but the totals come from per-100 g.
        repo.update(g100)
        packs.remove(PackKind.FOOD_BASE)
        val again = assertNotNull(repo.entry(id))
        assertEquals(560.0, again.recomputed(Serving("g", 200.0, null, OilLevel.MEDIUM)).kcal, 1e-6)
        assertEquals(e.uid, again.uid)
        assertEquals(e.loggedAt, again.recomputed(again.serving()).loggedAt, "an edit keeps the log time")
    }

    @Test fun editingNeverRescalesAlreadyEditedTotals(): Unit = runBlocking {
        val dal = TestPacks.choice(packs, "kin:dal-tadka")
        var e = dal.toEntry(serving("katori", 1.0), MealSlot.LUNCH, day, 1L, "SEARCH")
        // Ten round trips through rich, light and 0.5–3 katori end exactly where they started.
        repeat(10) { i ->
            e = e.recomputed(serving("katori", 0.5 + (i % 6) * 0.5, if (i % 2 == 0) OilLevel.RICH else OilLevel.LIGHT))
        }
        e = e.recomputed(serving("katori", 1.0, OilLevel.MEDIUM))
        assertEquals(165.0, e.kcal, 1e-9)
    }

    @Test fun undoAfterDeletePutsTheSameRowBack(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        val id = repo.log(roti.toEntry(serving("roti", 2.0), MealSlot.LUNCH, day, 5L, "SEARCH"))
        val e = assertNotNull(repo.entry(id))
        repo.delete(id)
        assertNull(repo.entry(id))
        assertTrue(repo.recent.first().isEmpty(), "gone from Recent too")
        repo.restore(e)
        assertEquals(e, repo.entry(id), "same id, uid, time and totals")
        assertEquals(listOf("base:kin:roti"), repo.recent.first().map { it.foodRef })
    }

    // --- Custom foods ---

    @Test fun customFoodsWithZeroAndHugeValues(): Unit = runBlocking {
        val zero = repo.saveCustom(CustomFood(name = "Black tea", basis = Portions.Basis.PER_100G.name, kcal = 0.0, servingLabel = "1 cup", servingG = 150.0, createdAt = 0, updatedAt = 0))
        val z = FoodChoice.fromCustom(assertNotNull(repo.customFood(zero)))
        assertEquals(0.0, z.toEntry(z.defaultServing(), MealSlot.SNACKS, day, 1L, "CUSTOM").kcal)
        // The form allows up to 9999 per 100 g; the biggest serving the sheet allows (10 × 1000 g) doesn't overflow.
        val huge = repo.saveCustom(CustomFood(name = "Ghee tin", basis = Portions.Basis.PER_100G.name, kcal = 9999.0, fatG = 99.9, servingLabel = "1 tin", servingG = 1000.0, createdAt = 0, updatedAt = 0))
        val h = FoodChoice.fromCustom(assertNotNull(repo.customFood(huge)))
        val big = h.toEntry(serving("serving", 10.0), MealSlot.SNACKS, day, 2L, "CUSTOM")
        assertEquals(999_900.0, big.kcal, 1e-3)
        repo.log(big)
        assertEquals(999_900.0, repo.entries(day).first().sumOf { it.kcal }, 1e-3)
        // Per serving with a 0 g serving weight is servings only (no divide by zero).
        val noWeight = repo.saveCustom(CustomFood(name = "Masala chips", basis = Portions.Basis.PER_SERVING.name, kcal = 160.0, servingLabel = "1 pack", servingG = 0.0, createdAt = 0, updatedAt = 0))
        val n = FoodChoice.fromCustom(assertNotNull(repo.customFood(noWeight)))
        assertNull(n.per100)
        val e = n.toEntry(serving("serving", 2.0), MealSlot.SNACKS, day, 3L, "CUSTOM")
        assertEquals(320.0, e.kcal, 1e-9)
        assertTrue(e.kcal.isFinite() && e.proteinG.isFinite())
        assertEquals(160.0, e.recomputed(serving("serving", 1.0)).kcal, 1e-9)
    }

    @Test fun aDeletedCustomFoodKeepsItsLogAndStillEdits(): Unit = runBlocking {
        val id = repo.saveCustom(CustomFood(name = "Poha mix", basis = Portions.Basis.PER_100G.name, kcal = 360.0, proteinG = 7.0, servingLabel = "1 bowl", servingG = 60.0, createdAt = 0, updatedAt = 0))
        val choice = FoodChoice.fromCustom(assertNotNull(repo.customFood(id)))
        val entryId = repo.log(choice.toEntry(serving("serving", 2.0), MealSlot.BREAKFAST, day, 1L, "CUSTOM"))
        repo.deleteCustom(id)
        assertNull(repo.customFood(id))
        val e = assertNotNull(repo.entry(entryId))
        assertEquals(432.0, e.kcal, 1e-9)
        val back = assertNotNull(repo.choice("custom:$id"), "rebuilt from the log's copy")
        assertEquals("Poha mix", back.name)
        assertEquals(216.0, e.recomputed(serving("serving", 1.0)).kcal, 1e-9)
        assertEquals(listOf("custom:$id"), repo.recent.first().map { it.foodRef })
    }

    @Test fun editingACustomFoodKeepsItsIdAndOldEntries(): Unit = runBlocking {
        val id = repo.saveCustom(CustomFood(name = "Sprouts", basis = Portions.Basis.PER_100G.name, kcal = 100.0, servingLabel = "1 bowl", servingG = 100.0, createdAt = 0, updatedAt = 0))
        val entryId = repo.log(FoodChoice.fromCustom(assertNotNull(repo.customFood(id))).toEntry(serving("serving", 1.0), MealSlot.LUNCH, day, 1L, "CUSTOM"))
        now = 9_000L
        val saved = repo.saveCustom(assertNotNull(repo.customFood(id)).copy(kcal = 150.0))
        assertEquals(id, saved, "an edit keeps the id (no duplicate row)")
        assertEquals(1, count("custom_food"))
        assertEquals(150.0, repo.customFood(id)!!.kcal)
        assertEquals(9_000L, repo.customFood(id)!!.updatedAt)
        assertEquals(100.0, repo.entry(entryId)!!.kcal, 1e-9, "history keeps its copy")
    }

    // --- Search ---

    @Test fun searchWithNoPackFindsOnlyMyFoodsAndPlates(): Unit = runBlocking {
        repo.saveCustom(CustomFood(name = "Dal mix", basis = Portions.Basis.PER_100G.name, kcal = 340.0, servingLabel = "1 katori", servingG = 50.0, createdAt = 0, updatedAt = 0))
        val roti = TestPacks.choice(packs, "kin:roti")
        repo.savePlate("Dal lunch", listOf(roti.toEntry(serving("roti", 2.0), MealSlot.LUNCH, day, 1L, "SEARCH")))
        packs.remove(PackKind.FOOD_BASE)
        for (r in listOf(repo, DietRepository(db, null) { now })) {
            assertFalse(r.packInstalled())
            val rows = r.search("dal", "ANY")
            assertEquals(2, rows.size, "$rows")
            assertTrue(rows[0] is SearchRow.PlateRow)
            assertEquals("Dal mix", (rows[1] as SearchRow.FoodRow).choice.name)
            assertTrue(r.search("roti", "VEG").isEmpty())
            assertNull(r.choice("base:kin:paneer-butter-masala"), "never logged, no pack")
        }
    }

    @Test fun searchTakesOddInputAsText(): Unit = runBlocking {
        repo.saveCustom(CustomFood(name = "Amma's laddoo", basis = Portions.Basis.PER_100G.name, kcal = 420.0, servingLabel = "1 piece", servingG = 30.0, createdAt = 0, updatedAt = 0))
        for (q in listOf("%", "_", "'", "\"", "dal' OR 1=1 --", "a%b", "\\", "*", "दाल*", "(", ")", "NEAR", "-roti", "\u0000")) {
            r(q) // no exception from LIKE or FTS
        }
        assertTrue(repo.search("   ", "ANY").isEmpty())
        assertTrue(repo.search("", "ANY").isEmpty())
        val apostrophe = repo.search("amma's", "ANY")
        assertEquals("Amma's laddoo", (apostrophe.first() as SearchRow.FoodRow).choice.name)
    }

    private suspend fun r(q: String) = repo.search(q, "ANY")

    @Test fun recentKeepsTheTwentyNewestDistinctFoods(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        for (i in 1..25) {
            val e = roti.toEntry(serving("roti", 1.0), MealSlot.LUNCH, day, i * 10L, "SEARCH").copy(foodRef = "base:test:$i", name = "Food $i")
            repo.log(e)
        }
        // The same food twice at the same moment shows once.
        repo.log(roti.toEntry(serving("roti", 1.0), MealSlot.LUNCH, day, 250L, "SEARCH").copy(foodRef = "base:test:25", name = "Food 25"))
        val recent = repo.recent.first()
        assertEquals(20, recent.size)
        assertEquals("base:test:25", recent.first().foodRef)
        assertEquals("base:test:6", recent.last().foodRef)
        assertEquals(recent.map { it.foodRef }.distinct(), recent.map { it.foodRef })
    }

    // --- Plates ---

    @Test fun deletingAPlateDeletesItsItems(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        val dal = TestPacks.choice(packs, "kin:dal-tadka")
        val id = repo.savePlate("Thali", listOf(roti.toEntry(serving("roti", 2.0), MealSlot.LUNCH, day, 1L, "SEARCH"), dal.toEntry(serving("katori", 1.0), MealSlot.LUNCH, day, 2L, "SEARCH")))
        assertEquals(2, count("plate_item"))
        repo.deletePlate(id)
        assertEquals(0, count("plate"))
        assertEquals(0, count("plate_item"), "items go with the plate (foreign key cascade)")
    }

    @Test fun aPlateLogsItsItemsInOrderEachTime(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        val dal = TestPacks.choice(packs, "kin:dal-tadka")
        val id = repo.savePlate("Thali", listOf(dal.toEntry(serving("katori", 1.0), MealSlot.LUNCH, day, 1L, "SEARCH"), roti.toEntry(serving("roti", 3.0), MealSlot.LUNCH, day, 2L, "SEARCH")))
        val plate = assertNotNull(db.diet().plate(id))
        repo.logPlate(plate, day + 1, MealSlot.DINNER)
        now += 100
        repo.logPlate(plate, day + 1, MealSlot.DINNER)
        val logged = repo.entries(day + 1).first()
        assertEquals(listOf("Dal tadka", "Roti (chapati)", "Dal tadka", "Roti (chapati)"), logged.map { it.name })
        assertEquals(4, logged.map { it.uid }.distinct().size, "each logged item is its own entry")
    }

    // --- Delete diet data ---

    private fun tables(): List<String> = db.openHelper.readableDatabase.query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT IN ('android_metadata', 'room_master_table', 'sqlite_sequence') AND name NOT LIKE 'sqlite_%'",
    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    @Test fun deleteDietDataEmptiesEveryTableTheSafetyAnswerAndTheSettings(): Unit = runBlocking {
        val c = TestDietContainer(context, packs)
        c.reset()
        val dao = c.db.diet()
        val roti = TestPacks.choice(packs, "kin:roti")
        c.repo.saveProfile(DietProfile(birthYear = 1990, heightCm = 170.0, goal = "LOSE"))
        c.repo.addWeighIn(day, 70.0)
        val e = roti.toEntry(serving("roti", 2.0), MealSlot.LUNCH, day, 1L, "SEARCH")
        c.repo.log(e)
        c.repo.setWater(day, 750)
        c.repo.setComplete(day, true)
        c.repo.toggleFavourite("base:kin:roti", "Roti", true)
        c.repo.saveCustom(CustomFood(name = "Poha mix", basis = "PER_100G", kcal = 360.0, servingLabel = "1 bowl", servingG = 60.0, createdAt = 0, updatedAt = 0))
        c.repo.savePlate("Lunch", listOf(e))
        dao.saveFlag(FlagShown("LOW_INTAKE", 1L))
        val raw = c.db.openHelper.writableDatabase
        raw.execSQL("INSERT INTO measurement (epochDay, waistCm, createdAt) VALUES (1, 80.0, 1)")
        raw.execSQL("INSERT INTO target_snapshot (weekStartEpochDay, tdeePrior, confidence, tdeeUsed, kcalTarget, proteinG, fibreG, waterMl, floorApplied, reason) VALUES (1, 2000.0, 0.0, 2000.0, 1800, 90, 25, 2500, 0, 'prior')")
        c.safety.save(NoTargetsReason.HEALTH_CONDITION)
        c.settings.update { it.copy(hideCalories = true, hideWeight = true, justTrack = true, showEarlyTea = true, akaShown = true, lastManifestCheck = 42L) }

        fun counts() = c.db.openHelper.readableDatabase.let { sdb ->
            c.db.openHelper.readableDatabase.query(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT IN ('android_metadata', 'room_master_table', 'sqlite_sequence') AND name NOT LIKE 'sqlite_%'",
            ).use { cur -> buildList { while (cur.moveToNext()) add(cur.getString(0)) } }
                .associateWith { t -> sdb.query("SELECT COUNT(*) FROM `$t`").use { it.moveToFirst(); it.getInt(0) } }
        }
        val before = counts()
        assertEquals(12, before.size, "diet.db v1 has 12 tables: $before")
        assertTrue(before.values.all { it > 0 }, "every table has a row before the delete (fill any new table here): $before")

        DietViewModel.deleteDietData(c)

        val after = counts()
        assertTrue(after.values.all { it == 0 }, "Delete diet data left rows: ${after.filterValues { it > 0 }}")
        assertNull(c.safety.reason.value)
        assertFalse(File(context.noBackupFilesDir, SafetyStore.PATH).exists(), "the safety answer file is gone")
        val s = c.settings.settings.first()
        assertEquals(DietSettings(showFoodTab = true), s, "settings back to a fresh Food tab")
        assertEquals(SetupState.NONE, s.setupState)
        assertTrue(packs.isInstalled(PackKind.FOOD_BASE), "packs stay")
        c.db.close()
    }

    @Test fun theTableListMatchesWhatTheDeleteTestFills() {
        assertEquals(
            setOf("diet_profile", "weigh_in", "measurement", "food_log", "day_status", "water", "favourite", "custom_food", "plate", "plate_item", "target_snapshot", "flag_shown"),
            tables().toSet(),
        )
    }

    /**
     * Delete diet data on the real on-disk diet.db: afterwards neither the database file nor its write-ahead log
     * still holds the text of what was logged. Room's clearAllTables runs `wal_checkpoint(FULL)` then VACUUM; the
     * VACUUM's few pages are written at the start of the reused -wal file and the old frames after them, holding
     * the deleted rows, stay in the file until the database is closed (in the app: until the process ends).
     */
    // @Ignore("BUG: after Delete diet data the deleted meal text stays in diet.db-wal (checkpoint FULL + VACUUM, no TRUNCATE)")
    @Test fun deleteLeavesNoTextOfTheDiaryOnDisk(): Unit = runBlocking {
        val marker = "ZQXJ-PRIVATE-MEAL-NOTE"
        context.deleteDatabase(DietDatabase.NAME)
        val disk = DietDatabase.build(context)
        val r = DietRepository(disk, null) { now }
        repeat(50) { i -> r.quickAdd("$marker $i", Nutrients(100.0 + i), MealSlot.LUNCH, day) }
        r.saveCustom(CustomFood(name = marker, basis = "PER_100G", kcal = 100.0, servingLabel = "1 bowl", servingG = 100.0, createdAt = 0, updatedAt = 0))
        assertEquals(50, r.entries(day).first().size)
        r.deleteAll()
        val path = context.getDatabasePath(DietDatabase.NAME)
        val files = listOf(path, File(path.path + "-wal"), File(path.path + "-journal")).filter { it.exists() }
        assertTrue(files.isNotEmpty())
        val leaks = files.filter { f -> String(f.readBytes(), Charsets.ISO_8859_1).contains(marker) }
        disk.close()
        context.deleteDatabase(DietDatabase.NAME)
        assertTrue(leaks.isEmpty(), "diary text still on disk after Delete diet data in ${leaks.map { it.name }}")
    }

    @Test fun deleteLeavesNoSettingsInTheDataStoreFile(): Unit = runBlocking {
        val store = DietSettingsStore(context)
        store.update { it.copy(hideCalories = true, justTrack = true, showLateNight = true, lastManifestCheck = 123L) }
        store.reset()
        val f = dataStoreFile()
        val text = String(f.readBytes(), Charsets.ISO_8859_1)
        for (key in listOf("hide_calories", "just_track", "show_late_night", "last_manifest_check", "setup_state")) {
            assertFalse(text.contains(key), "$key still in the DataStore file after reset")
        }
        assertTrue(text.contains("show_food_tab"), "the tab setting is kept")
    }

    /**
     * The DataStore file. The preferencesDataStore delegate is a process-wide singleton that keeps the file of the
     * first Robolectric application that used it, so look there when this test's own files folder has none.
     */
    private fun dataStoreFile(): File {
        val name = "${DietSettingsStore.FILE}.preferences_pb"
        File(context.filesDir, "datastore/$name").takeIf { it.exists() }?.let { return it }
        val tmp = File(System.getProperty("java.io.tmpdir")!!)
        return (tmp.listFiles { f -> f.isDirectory && f.name.startsWith("robolectric") } ?: emptyArray())
            .flatMap { dir -> dir.walk().maxDepth(6).filter { it.name == name }.toList() }
            .maxByOrNull { it.lastModified() } ?: error("no $name found")
    }

    // --- Safety answer file ---

    @Test fun aDamagedSafetyFileReadsAsUnanswered() {
        // Its own folder, so the fixture pack in no_backup/diet stays.
        val f = File(context.noBackupFilesDir, "tester-safety/safety.json")
        f.parentFile!!.mkdirs()
        for (text in listOf("", "garbage", "{\"reason\":\"SOMETHING_ELSE\"}", "{\"reason\":\"none\"}", "{}")) {
            f.writeText(text)
            assertNull(SafetyStore(f).reason.value, "'$text' must not count as an answer")
        }
        // A leftover .tmp from a crash doesn't stop the next save.
        File(f.parentFile, f.name + ".tmp").writeText("old")
        val store = SafetyStore(f)
        store.save(NoTargetsReason.NONE)
        assertEquals(NoTargetsReason.NONE, SafetyStore(f).reason.value)
        f.parentFile!!.deleteRecursively()
        SafetyStore(f).save(NoTargetsReason.PREGNANCY_OR_BREASTFEEDING)
        assertEquals(NoTargetsReason.PREGNANCY_OR_BREASTFEEDING, SafetyStore(f).reason.value, "save makes the folder")
        f.parentFile!!.deleteRecursively()
    }

    @Test fun theSafetyAnswerIsNeverWrittenToDietDbOrDataStore(): Unit = runBlocking {
        val c = TestDietContainer(context, packs)
        c.reset()
        c.safety.save(NoTargetsReason.HEALTH_CONDITION)
        c.settings.update { it.copy(hideCalories = true) }
        val f = dataStoreFile()
        assertFalse(String(f.readBytes(), Charsets.ISO_8859_1).contains("HEALTH"), "not in DataStore")
        val sdb = c.db.openHelper.readableDatabase
        val cols = sdb.query("PRAGMA table_info(diet_profile)").use { cur -> buildList { while (cur.moveToNext()) add(cur.getString(1)) } }
        assertTrue(cols.none { it.contains("reason", true) || it.contains("safety", true) || it.contains("pregnan", true) || it.contains("disorder", true) }, "$cols")
        c.db.close()
    }

    @Test fun entriesStayOnTheirDay(): Unit = runBlocking {
        val roti = TestPacks.choice(packs, "kin:roti")
        repo.log(roti.toEntry(serving("roti", 1.0), MealSlot.DINNER, day, 86_399_000L, "SEARCH"))
        repo.log(roti.toEntry(serving("roti", 1.0), MealSlot.BREAKFAST, day + 1, 86_401_000L, "SEARCH"))
        assertEquals(listOf("DINNER"), repo.entries(day).first().map(FoodLogEntry::slot))
        assertEquals(listOf("BREAKFAST"), repo.entries(day + 1).first().map(FoodLogEntry::slot))
    }
}
