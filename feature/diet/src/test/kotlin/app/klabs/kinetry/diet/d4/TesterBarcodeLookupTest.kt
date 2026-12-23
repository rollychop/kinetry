package app.klabs.kinetry.diet.d4

import app.klabs.kinetry.diet.Fixtures
import app.klabs.kinetry.diet.d2.TestDietContainer
import app.klabs.kinetry.diet.d2.VmHolder
import app.klabs.kinetry.diet.d2.awaitTrue
import app.klabs.kinetry.diet.data.BarcodeLookup
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester's checks of the offline barcode lookup (D4a, docs/diet-plan.md §2.6): with and without the pack, the
 * user's own food first, Add as my food then a new scan, editing or deleting that food, and the pack removed
 * while the scan screen is open. The fixture pack holds one product, 8901058000290.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TesterBarcodeLookupTest {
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
        app.klabs.kinetry.diet.data.pack.DietPacks.setManagerForTest(null)
        holder?.clear()
        Thread.sleep(150)
        c?.packs?.close(PackKind.BARCODE_IN)
        c?.db?.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    private fun food(name: String, barcode: String?) = CustomFood(
        name = name, basis = "PER_100G", kcal = 400.0, servingLabel = "1 pack", servingG = 40.0, barcode = barcode, createdAt = 0, updatedAt = 0,
    )

    @Test fun ownFoodIsFoundWithoutThePack() = runBlocking<Unit> {
        val repo = container(withPack = false).repo
        repo.saveCustom(food("Home chikki", "12345670"))
        val r = assertIs<BarcodeLookup.Found>(repo.lookupBarcode("0000012345670"), "EAN-8 saved, EAN-13 spelling scanned")
        assertEquals("Home chikki", r.choice.name)
        assertEquals("custom", r.choice.source)
    }

    @Test fun ownFoodUnderAnotherSpellingWinsOverThePack() = runBlocking<Unit> {
        val repo = container(withPack = true).repo
        repo.saveCustom(food("My Parle-G", "08901058000290"))
        val r = assertIs<BarcodeLookup.Found>(repo.lookupBarcode("8901058000290"))
        assertEquals("My Parle-G", r.choice.name, "the user's own food is their correction")
    }

    @Test fun takingTheBarcodeOffMyFoodGivesThePackBack() = runBlocking<Unit> {
        val repo = container(withPack = true).repo
        val id = repo.saveCustom(food("My Parle-G", "8901058000290"))
        val saved = repo.customFood(id)!!
        repo.saveCustom(saved.copy(barcode = null))
        val r = assertIs<BarcodeLookup.Found>(repo.lookupBarcode("8901058000290"))
        assertEquals("off", r.choice.source)
        // Cleared to blank (the form's empty field) acts the same.
        repo.saveCustom(saved.copy(barcode = "8901058000290"))
        repo.saveCustom(repo.customFood(id)!!.copy(barcode = "  "))
        assertEquals("off", assertIs<BarcodeLookup.Found>(repo.lookupBarcode("8901058000290")).choice.source)
    }

    @Test fun deletingMyFoodGivesNotFoundOrThePack() = runBlocking<Unit> {
        val repo = container(withPack = true).repo
        val mine = repo.saveCustom(food("Masala peanuts", "012345678905"))
        val pg = repo.saveCustom(food("My Parle-G", "8901058000290"))
        repo.deleteCustom(mine)
        repo.deleteCustom(pg)
        assertEquals(BarcodeLookup.NotFound("012345678905", packInstalled = true), repo.lookupBarcode("012345678905"))
        assertEquals("off", assertIs<BarcodeLookup.Found>(repo.lookupBarcode("8901058000290")).choice.source)
    }

    @Test fun addAsMyFoodThenRescanFindsItAndLogsIt() {
        val cont = container(withPack = false)
        val h = VmHolder(cont, DietClock(today = { today }, hour = { 16 }, now = { 5_000L })).also { holder = it }
        val vm = h.vm
        awaitTrue { vm.ui.value.loaded }
        var first: BarcodeLookup? = null
        vm.lookupBarcode("012345678905") { first = it }
        awaitTrue { first != null }
        val nf = assertIs<BarcodeLookup.NotFound>(first)
        runBlocking { cont.repo.saveCustom(food("Masala peanuts", nf.code)) }
        var again: BarcodeLookup? = null
        vm.lookupBarcode("012345678905") { again = it }
        awaitTrue { again != null }
        val choice = assertIs<BarcodeLookup.Found>(again).choice
        assertEquals("Masala peanuts", choice.name)
        assertEquals("012345678905", choice.barcode, "the barcode goes on with the food into the log")
        // A second Add as my food with the same number moves it: one scan, one food.
        runBlocking { cont.repo.saveCustom(food("Masala peanuts (big pack)", nf.code)) }
        var third: BarcodeLookup? = null
        vm.lookupBarcode("012345678905") { third = it }
        awaitTrue { third != null }
        assertEquals("Masala peanuts (big pack)", assertIs<BarcodeLookup.Found>(third).choice.name)
    }

    @Test fun typedSpacesAreCleanedInTheResult() = runBlocking<Unit> {
        val repo = container(withPack = false).repo
        assertEquals(BarcodeLookup.NotFound("8901058000290", packInstalled = false), repo.lookupBarcode(" 890 1058-000290 "))
    }

    @Test fun nonFoodNumbersAreSimplyNotFound() = runBlocking<Unit> {
        val repo = container(withPack = true).repo
        for (code in listOf("9780306406157", "9771234567003")) {
            assertEquals(BarcodeLookup.NotFound(code, packInstalled = true), repo.lookupBarcode(code), code)
        }
    }

    @Test fun invalidNumbersNeverReachTheDatabases() = runBlocking<Unit> {
        val repo = container(withPack = true).repo
        for (code in listOf("", "8901058000291", "89010580002900", "abc", "1234567")) {
            assertIs<BarcodeLookup.Invalid>(repo.lookupBarcode(code), code)
        }
    }

    @Test fun downloadingThePackThenLookingAgainFindsTheProduct() = runBlocking<Unit> {
        val cont = container(withPack = false)
        assertEquals(BarcodeLookup.NotFound("8901058000290", packInstalled = false), cont.repo.lookupBarcode("8901058000290"))
        Fixtures.install(cont.packs!!, PackKind.BARCODE_IN, "fixture-barcode.db")
        assertEquals("off", assertIs<BarcodeLookup.Found>(cont.repo.lookupBarcode("8901058000290")).choice.source)
    }

    @Test fun removingThePackWhileOnTheScanScreen() {
        val cont = container(withPack = true)
        // Remove goes through DietPacks (WorkManager's cancel, then the pack manager): point it at this container's.
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        app.klabs.kinetry.diet.data.pack.DietPacks.setManagerForTest(cont.packs)
        val h = VmHolder(cont, DietClock(today = { today }, hour = { 16 })).also { holder = it }
        val vm = h.vm
        awaitTrue { vm.ui.value.loaded && vm.ui.value.barcodePack.installed }
        var r1: BarcodeLookup? = null
        vm.lookupBarcode("8901058000290") { r1 = it }
        awaitTrue { r1 != null }
        assertIs<BarcodeLookup.Found>(r1)
        vm.removeBarcodePack()
        awaitTrue { !vm.ui.value.barcodePack.installed }
        var r2: BarcodeLookup? = null
        vm.lookupBarcode("8901058000290") { r2 = it }
        awaitTrue { r2 != null }
        assertEquals(BarcodeLookup.NotFound("8901058000290", packInstalled = false), r2, "no product from a removed pack")
        // A product never logged has nothing to fall back on, and asking doesn't crash.
        assertNull(runBlocking { cont.repo.choice("off:8901058000290") })
        assertEquals(0, cont.barcodeDownloads, "removing doesn't start a download")
    }

    @Ignore("BUG: an own food saved with a typed UPC-E number (as printed, 04252614) silently loses its barcode, so no scan finds it")
    @Test fun ownFoodWithATypedUpcEIsFoundByTheScan() = runBlocking<Unit> {
        val repo = container(withPack = false).repo
        val id = repo.saveCustom(food("Imported gum", "04252614"))
        assertTrue(repo.customFood(id)?.barcode != null, "the typed number is kept")
        // The scanner gives a UPC-E's UPC-A form.
        assertEquals("Imported gum", assertIs<BarcodeLookup.Found>(repo.lookupBarcode("042100005264")).choice.name)
    }
}
