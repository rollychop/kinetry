package app.klabs.kinetry.diet.d4

import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.Fixtures
import app.klabs.kinetry.diet.d2.TestDietContainer
import app.klabs.kinetry.diet.d2.VmHolder
import app.klabs.kinetry.diet.d2.awaitTrue
import app.klabs.kinetry.diet.data.BarcodeLookup
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * BarcodeLookupTest (docs/diet-plan.md D4): numbers are looked up offline in diet.db and the fixture barcode pack
 * (one product, 8901058000290), under every spelling; Add as my food saves the number so the next scan finds it;
 * a logged product keeps its barcode and its Open Food Facts attribution.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BarcodeLookupTest {
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 23)
    private var c: TestDietContainer? = null
    private var holder: VmHolder? = null

    private fun container(withPack: Boolean): TestDietContainer {
        val packs = Fixtures.managerWithoutManifest(context)
        if (withPack) Fixtures.install(packs, PackKind.BARCODE_IN, "fixture-barcode.db")
        return TestDietContainer(context, packs).also { it.reset(SetupState.DONE); c = it }
    }

    @After fun tearDown() = runBlocking {
        holder?.clear()
        Thread.sleep(150)
        c?.packs?.close(PackKind.BARCODE_IN)
        c?.db?.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    @Test fun productFoundUnderEverySpelling() = runBlocking<Unit> {
        val repo = container(withPack = true).repo
        for (code in listOf("8901058000290", "08901058000290")) {
            val r = assertIs<BarcodeLookup.Found>(repo.lookupBarcode(code), code)
            assertEquals("off:8901058000290", r.choice.ref)
            assertEquals("off", r.choice.source)
            assertEquals("8901058000290", r.choice.barcode)
            assertEquals(480.0, r.choice.per100?.nutrients?.kcal)
            assertEquals("Fixture biscuits", r.choice.name, "the brand is in the name already")
            assertEquals(listOf("serving", "g"), r.choice.units.map { it.unit }, "the label's serving first, then grams")
            assertEquals(25.0, r.choice.units.first().grams)
        }
    }

    @Test fun notFoundWithThePack() = runBlocking<Unit> {
        val with = container(withPack = true).repo
        assertEquals(BarcodeLookup.NotFound("012345678905", packInstalled = true), with.lookupBarcode("012345678905"))
    }

    @Test fun notFoundWithoutThePack() = runBlocking<Unit> {
        val without = container(withPack = false).repo
        assertEquals(BarcodeLookup.NotFound("8901058000290", packInstalled = false), without.lookupBarcode("8901058000290"))
        assertIs<BarcodeLookup.Invalid>(without.lookupBarcode("8901058000291"))
        assertIs<BarcodeLookup.Invalid>(without.lookupBarcode("123"))
        Unit
    }

    @Test fun addAsMyFoodIsFoundByTheNextScanAndWinsOverThePack() = runBlocking<Unit> {
        val repo = container(withPack = true).repo
        // Not in the pack: saved with the number, found next time, also as its EAN-13 spelling.
        repo.saveCustom(food("Masala peanuts", "012345678905"))
        val mine = assertIs<BarcodeLookup.Found>(repo.lookupBarcode("0012345678905"))
        assertEquals("custom", mine.choice.source)
        assertEquals("Masala peanuts", mine.choice.name)
        // The user's own food for a pack product is their correction: it wins.
        repo.saveCustom(food("My biscuits", "8901058000290"))
        assertEquals("My biscuits", assertIs<BarcodeLookup.Found>(repo.lookupBarcode("8901058000290")).choice.name)
    }

    @Test fun aBarcodeMovesToTheNewestFood() = runBlocking<Unit> {
        val repo = container(withPack = false).repo
        val first = repo.saveCustom(food("Old", "012345678905"))
        val second = repo.saveCustom(food("New", "0012345678905"))
        assertEquals("New", assertIs<BarcodeLookup.Found>(repo.lookupBarcode("012345678905")).choice.name)
        assertNull(repo.customFood(first)?.barcode, "the older food lost the number")
        assertEquals("0012345678905", repo.customFood(second)?.barcode)
        // Both foods are still there.
        assertNotNull(repo.customFood(first))
        Unit
    }

    @Test fun anInvalidBarcodeIsNotSaved() = runBlocking<Unit> {
        val repo = container(withPack = false).repo
        val id = repo.saveCustom(food("Typo", "8901058000291"))
        assertNull(repo.customFood(id)?.barcode)
        val spaced = repo.saveCustom(food("Spaced", "890 1058 000290"))
        assertEquals("8901058000290", repo.customFood(spaced)?.barcode)
    }

    @Test fun loggingAProductKeepsItsBarcodeAndSource() {
        val cont = container(withPack = true)
        val h = VmHolder(cont, DietClock(today = { today }, hour = { 16 }, now = { 9_000L })).also { holder = it }
        val vm = h.vm
        awaitTrue { vm.ui.value.loaded }
        var result: BarcodeLookup? = null
        vm.lookupBarcode("8901058000290") { result = it }
        awaitTrue { result != null }
        val choice = assertIs<BarcodeLookup.Found>(result).choice
        var logged: FoodLogEntry? = null
        vm.log(choice, choice.defaultServing().copy(count = 2.0), MealSlot.SNACKS, "BARCODE") { logged = it }
        awaitTrue { logged != null }
        val e = logged!!
        assertEquals("BARCODE", e.method)
        assertEquals("8901058000290", e.barcode)
        assertEquals("off:8901058000290", e.foodRef)
        assertEquals(240.0, e.kcal, 0.01) // 2 × 25 g × 4.8 kcal/g
        assertFalse(e.isEstimate, "label values")
        // From the log's own copy (the pack removed), it is still attributed to Open Food Facts.
        assertEquals("off", FoodChoice.fromEntry(e).source)
        assertEquals("8901058000290", FoodChoice.fromEntry(e).barcode)
        // Recent resolves it from the pack while it is installed.
        val again = runBlocking { cont.repo.choice("off:8901058000290") }
        assertEquals("off", again?.source)
        assertTrue(vm.ui.value.barcodePack.installed)
    }

    @Test fun barcodeDownloadOnlyOnTap() {
        val cont = container(withPack = false)
        val h = VmHolder(cont, DietClock(today = { today }, hour = { 16 })).also { holder = it }
        awaitTrue { h.vm.ui.value.loaded }
        assertEquals(0, cont.barcodeDownloads)
        assertFalse(h.vm.ui.value.barcodePack.installed)
        h.vm.downloadBarcode()
        assertEquals(1, cont.barcodeDownloads)
        assertEquals(0, cont.downloads, "the base pack isn't touched")
    }

    @Test fun removeBarcodePackLeavesTheBasePack() = runBlocking<Unit> {
        val packs: PackManager = Fixtures.managerWithoutManifest(context)
        Fixtures.install(packs, PackKind.FOOD_BASE, "fixture-base.db")
        Fixtures.install(packs, PackKind.BARCODE_IN, "fixture-barcode.db")
        packs.remove(PackKind.BARCODE_IN)
        assertFalse(packs.isInstalled(PackKind.BARCODE_IN))
        assertTrue(packs.isInstalled(PackKind.FOOD_BASE))
        packs.close(PackKind.FOOD_BASE)
    }

    private fun food(name: String, barcode: String) = CustomFood(
        name = name, basis = "PER_100G", kcal = 500.0, servingLabel = "1 handful", servingG = 30.0, barcode = barcode, createdAt = 0, updatedAt = 0,
    )
}
