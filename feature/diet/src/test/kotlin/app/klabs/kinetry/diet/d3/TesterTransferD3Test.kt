package app.klabs.kinetry.diet.d3

import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.diet.d2.TestDietContainer
import app.klabs.kinetry.diet.data.DietExport
import app.klabs.kinetry.diet.data.DietTransfer
import app.klabs.kinetry.diet.data.PlateExport
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DayStatus
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Favourite
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.data.user.Plate
import app.klabs.kinetry.diet.data.user.PlateItem
import app.klabs.kinetry.diet.data.user.Water
import app.klabs.kinetry.diet.data.user.WeighIn
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietUi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D3 tester: the diet section of the export file. Round trip with realistic edge rows, idempotent re-import,
 * malformed and hostile sections, minors, and what a failure in the middle of an import does to the data.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TesterTransferD3Test {
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 22)
    private val day = today.toEpochDay()
    private lateinit var c: TestDietContainer
    private val dao get() = c.db.diet()

    @Before fun setUp() {
        c = TestDietContainer(context, null)
        c.reset(SetupState.DONE)
    }

    @After fun tearDown() {
        c.db.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
    }

    private fun entry(uid: String, d: Long = day, ref: String? = null, kcal: Double = 300.0, name: String = "Dal") = FoodLogEntry(
        uid = uid, epochDay = d, slot = "LUNCH", loggedAt = d * 86_400_000L, foodRef = ref, method = if (ref == null) "QUICK" else "CUSTOM",
        name = name, kcal = kcal, proteinG = 10.0, carbsG = 40.0, fatG = 8.0, fibreG = 5.0,
    )

    private fun custom(id: Long, name: String, barcode: String? = null) =
        CustomFood(id = id, name = name, basis = "PER_SERVING", kcal = 150.0, servingLabel = "1 pack", servingG = 30.0, barcode = barcode, createdAt = 1, updatedAt = 1)

    /** A section as it comes out of a file: through JSON text, as LogTransfer reads it. */
    private fun throughJson(e: DietExport): DietExport {
        val text = DietTransfer.json.encodeToString(DietExport.serializer(), e)
        return DietTransfer.parse(Json.parseToJsonElement(text).jsonObject)!!
    }

    @Test fun realisticRoundTripRemapsCustomRefsKeepsNullSitesAndReimportsNothing() = runBlocking {
        c.repo.saveProfile(DietProfile(birthYear = 1990, sexForEstimate = "F", heightCm = 160.0, goal = "LOSE", bfForBmr = true))
        c.safety.save(NoTargetsReason.NONE)
        // Weigh-ins at the import limits and across a long gap.
        for ((d, kg) in listOf(day - 400 to 20.0, day - 30 to 61.2, day - 1 to 60.9, day to 400.0)) c.repo.addWeighIn(d, kg)
        c.repo.addMeasurement(Measurement(epochDay = day - 3, waistCm = 74.5, neckCm = null, hipCm = 98.0, createdAt = 0))
        c.repo.addMeasurement(Measurement(epochDay = day - 2, deviceBfPct = 31.0, deviceLabel = "Scale", createdAt = 0))
        val cid = c.repo.saveCustom(custom(0, "Protein bar", barcode = "8901234567890"))
        c.repo.log(entry("u-quick", day - 1))
        c.repo.log(entry("u-custom", day, ref = "custom:$cid", kcal = 150.0, name = "Protein bar"))
        c.repo.setComplete(day - 1, true)
        c.repo.setOccasion(day, true)
        c.repo.setWater(day, 1750)
        c.repo.toggleFavourite("custom:$cid", "Protein bar", true)
        c.repo.savePlate("Usual lunch", c.db.diet().allEntries())

        val out = throughJson(DietTransfer.export(c.db))
        val json = DietTransfer.json.encodeToString(DietExport.serializer(), out)
        assertFalse(json.contains("safety", ignoreCase = true) || json.contains("NoTargets"), "the safety answer never leaves")

        // A fresh phone with one custom food already there, so ids differ.
        val other = TestDietContainer(context, null)
        try {
            val first = other.repo.saveCustom(custom(0, "Something else"))
            assertTrue(first >= 1)
            val n = DietTransfer.import(other.repo, other.db, out, replace = false)
            assertEquals(2, n.entries)
            assertEquals(4, n.weighIns)
            assertEquals(2, n.measurements)
            val od = other.db.diet()
            assertEquals(listOf(20.0, 61.2, 60.9, 400.0), od.weighInsNow().map { it.kg })
            assertTrue(od.weighInsNow().all { it.source == WeighIn.SOURCE_IMPORT })
            val bar = od.allCustom().single { it.name == "Protein bar" }
            assertEquals("custom:${bar.id}", od.allEntries().single { it.uid == "u-custom" }.foodRef)
            assertEquals(listOf("custom:${bar.id}"), od.allFavourites().map { it.foodRef })
            assertEquals("custom:${bar.id}", od.allPlates().single().sorted.first { it.name == "Protein bar" }.foodRef)
            val m = od.measurementsNow()
            assertNull(m.first { it.waistCm != null }.neckCm)
            assertEquals("Scale", m.first { it.deviceBfPct != null }.deviceLabel)
            assertEquals(DayStatus(day, null, true), od.dayStatusNow(day))
            assertEquals(true, od.dayStatusNow(day - 1)!!.complete)
            assertTrue(od.profileNow()!!.bfForBmr)

            // The same file again adds nothing.
            val again = DietTransfer.import(other.repo, other.db, out, replace = false)
            assertEquals(0, again.entries)
            assertEquals(0, again.weighIns)
            assertEquals(0, again.measurements)
            assertEquals(2, od.allCustom().size)
            assertEquals(1, od.allPlates().size)
        } finally {
            other.db.close()
        }
    }

    @Test fun replaceKeepsThisPhonesSafetyAnswerAndTakesTheFilesProfile() = runBlocking {
        c.repo.saveProfile(DietProfile(birthYear = 1990, heightCm = 170.0))
        c.safety.save(NoTargetsReason.NONE)
        c.repo.addWeighIn(day - 5, 80.0)
        val file = DietExport(profile = DietProfile(birthYear = 1985, heightCm = 182.0), weighIns = listOf(WeighIn(day, 82.0, 0)))
        DietTransfer.import(c.repo, c.db, file, replace = true)
        assertEquals(182.0, dao.profileNow()!!.heightCm)
        assertEquals(listOf(82.0), dao.weighInsNow().map { it.kg })
        assertEquals(NoTargetsReason.NONE, c.safety.reason.value)
    }

    @Test fun malformedSectionsAreRefusedWithoutThrowing() {
        fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
        assertNull(DietTransfer.parse(obj("""{"version": 99}""")))
        assertNull(DietTransfer.parse(obj("""{"version": 0}""")))
        assertNull(DietTransfer.parse(obj("""{"weighIns": "lots"}""")))
        assertNull(DietTransfer.parse(obj("""{"weighIns": [{"epochDay": "x", "kg": 70}]}""")))
        assertNull(DietTransfer.parse(obj("""{"foodLog": [{"uid": 1}]}""")))
        assertNull(DietTransfer.parse(obj("""{"profile": [1, 2, 3]}""")))
        // Unknown keys are fine (a newer app's extras).
        val ok = DietTransfer.parse(obj("""{"version": 1, "futureThing": {"a": 1}, "weighIns": [{"epochDay": 20000, "kg": 70.5, "createdAt": 1}]}"""))
        assertNotNull(ok)
        assertEquals(70.5, ok.weighIns.single().kg)
    }

    @Test fun hostileRowsAreSkippedAndTheRestImports() = runBlocking {
        val file = DietExport(
            weighIns = listOf(WeighIn(day, 70.0, 0), WeighIn(day - 1, 19.9, 0), WeighIn(day - 2, 401.0, 0), WeighIn(-1, 70.0, 0), WeighIn(10_000_000, 70.0, 0)),
            measurements = listOf(
                Measurement(epochDay = day, waistCm = -80.0, createdAt = 0),
                Measurement(epochDay = day, neckCm = 1000.0, createdAt = 0),
                Measurement(epochDay = day, deviceBfPct = 95.0, createdAt = 0),
                Measurement(epochDay = day, waistCm = 80.0, createdAt = 0),
            ),
            foodLog = listOf(
                entry("ok"), entry("neg", kcal = -5.0), entry(" ", kcal = 100.0), entry("u".repeat(65)), entry("huge", kcal = 50_000.0),
                entry("slot").copy(slot = "BRUNCH"), entry("name", name = "x".repeat(201)),
            ),
            dayStatus = listOf(DayStatus(-5, true), DayStatus(day, true)),
            water = listOf(Water(day, -10), Water(day - 1, 50_000), Water(day - 2, 500)),
            customFoods = listOf(custom(1, " "), custom(2, "ok food").copy(basis = "PER_TONNE"), custom(3, "fine")),
        )
        val n = DietTransfer.import(c.repo, c.db, throughJson(file), replace = false)
        assertEquals(1, n.entries)
        assertEquals(1, n.weighIns)
        assertEquals(1, n.measurements)
        assertEquals(listOf("ok"), dao.allEntries().map { it.uid })
        assertEquals(listOf(day), dao.allDayStatus().map { it.epochDay })
        assertEquals(listOf(500), dao.allWater().map { it.ml })
        assertEquals(listOf("fine"), dao.allCustom().map { it.name })
    }

    /**
     * Two custom foods with the same barcode (a hand-edited or damaged file) hit custom_food's unique index: the
     * insert throws, the transaction rolls back, and with Replace the diary was already cleared outside it. The app
     * swallows the exception (LogTransfer's runCatching), so the user's diet data is simply gone.
     */
    //PROBE @Ignore("BUG: a file with two custom foods sharing a barcode throws mid-import; with Replace all diet data is lost")
    @Test fun duplicateBarcodesInAFileNeitherThrowNorLoseData() = runBlocking {
        c.repo.addWeighIn(day - 3, 70.0)
        c.repo.log(entry("mine"))
        val file = DietExport(
            weighIns = listOf(WeighIn(day, 71.0, 0)),
            customFoods = listOf(custom(1, "Bar A", barcode = "890000000001"), custom(2, "Bar B", barcode = "890000000001")),
            foodLog = listOf(entry("from-file", ref = "custom:2", kcal = 150.0)),
        )
        val failed = runCatching { DietTransfer.import(c.repo, c.db, file, replace = true) }.exceptionOrNull()
        assertNull(failed, "import threw $failed")
        assertEquals(listOf(71.0), dao.weighInsNow().map { it.kg }, "the file's weigh-ins replace the old ones")
        assertEquals(listOf("from-file"), dao.allEntries().map { it.uid })
    }

    /**
     * Setup only takes heights 120–220 cm, but a file's profile is saved as it is. Height 0 gives BMI = Infinity
     * ("High range" on the Body tab) and a protein target of 0 g.
     */
    //PROBE @Ignore("BUG: an imported profile isn't range-checked: height 0 cm gives BMI Infinity and 0 g protein")
    @Test fun anImportedProfileWithAnImpossibleHeightIsNotTakenAsIs() = runBlocking {
        val file = DietExport(profile = DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 0.0, goal = "MAINTAIN"), weighIns = listOf(WeighIn(day, 70.0, 0)))
        DietTransfer.import(c.repo, c.db, file, replace = false)
        c.safety.save(NoTargetsReason.NONE)
        val p = dao.profileNow()!!
        val ui = DietUi(settings = DietSettings(setupState = SetupState.DONE), profile = p, safety = NoTargetsReason.NONE, weightKg = 70.0, today = today, weighIns = dao.weighInsNow())
        assertTrue(p.heightCm == null || p.heightCm!! in 120.0..220.0, "height ${p.heightCm} kept")
        assertTrue(ui.bmi == null || ui.bmi!!.isFinite(), "BMI ${ui.bmi}")
        ui.targets?.let { assertTrue(it.proteinG > 0, "protein ${it.proteinG} g") }
        Unit
    }

    /**
     * Food log names are capped at 200 characters, but favourites, plate names and plate items aren't checked. One
     * row over 2 MB would not fit Android's CursorWindow, and every read of that table would then fail.
     */
    //PROBE @Ignore("BUG: favourite and plate names from a file aren't length-checked (food log names are capped at 200)")
    @Test fun overlongNamesInFavouritesAndPlatesAreSkipped() = runBlocking {
        val long = "x".repeat(100_000)
        val file = DietExport(
            favourites = listOf(Favourite("base:kin:dal", long, 1)),
            plates = listOf(PlateExport(Plate(1, long, 1, 1), listOf(PlateItem(1, 1, 0, name = "Roti", kcal = 120.0, proteinG = 3.0, carbsG = 20.0, fatG = 3.0, fibreG = 2.0)))),
        )
        DietTransfer.import(c.repo, c.db, file, replace = false)
        val tooLong = dao.allFavourites().map { it.name.length } + dao.allPlates().map { it.plate.name.length }
        assertTrue(tooLong.all { it <= 200 }, "stored name lengths: $tooLong")
    }

    @Test fun aMinorsProfileFromAFileShowsNoNumbers() = runBlocking {
        val file = DietExport(
            profile = DietProfile(birthYear = today.year - 15, sexForEstimate = "F", heightCm = 155.0, goal = "LOSE"),
            weighIns = listOf(WeighIn(day - 7, 50.0, 0), WeighIn(day, 49.5, 0)),
            measurements = listOf(Measurement(epochDay = day, waistCm = 70.0, neckCm = 30.0, hipCm = 90.0, createdAt = 0)),
        )
        DietTransfer.import(c.repo, c.db, throughJson(file), replace = false)
        val ui = DietUi(
            settings = DietSettings(setupState = SetupState.DONE), profile = dao.profileNow(), safety = null, weightKg = 49.5, today = today,
            weighIns = dao.weighInsNow(), measurements = dao.measurementsNow(),
        )
        assertTrue(ui.minor)
        assertNull(ui.bmi)
        assertNull(ui.whtr)
        assertNull(ui.bodyFat)
        assertNull(ui.insight)
        assertNull(ui.targets)
        assertFalse(ui.showKcal)
    }

    @Test fun aLargeSectionImportsInOneGo() = runBlocking {
        val rows = (0 until 6000).map { i -> entry("bulk-$i", d = day - (i / 6)) }
        val weighs = (0 until 1000).map { WeighIn(day - it, 70.0 + (it % 7) * 0.1, 0) }
        val start = System.nanoTime()
        val n = DietTransfer.import(c.repo, c.db, throughJson(DietExport(foodLog = rows, weighIns = weighs)), replace = false)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(6000, n.entries)
        assertEquals(1000, n.weighIns)
        assertTrue(ms < 30_000, "took $ms ms")
    }
}
