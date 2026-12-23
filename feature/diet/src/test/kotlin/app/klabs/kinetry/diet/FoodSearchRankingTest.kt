package app.klabs.kinetry.diet

import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.diet.data.search.FoodSearch
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.PackDownloader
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester (D1): Hindi, Hinglish and ranking cases through FoodSearch, on a Room-built pack holding rows copied
 * from the published data-v1 pack (TestFoodPack.REAL_ROWS).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FoodSearchRankingTest {
    private val context = RuntimeEnvironment.getApplication()
    private val packs = Fixtures.managerWithoutManifest(context)
    private val search = FoodSearch(packs)

    companion object {
        fun installBytes(packs: PackManager, bytes: ByteArray, name: String = "food-base-tester.db"): File {
            packs.packsDir.mkdirs()
            val f = File(packs.packsDir, name).apply { writeBytes(bytes) }
            packs.installed.put(InstalledPacks.Entry("food-base", 1, f.name, f.length(), PackDownloader.sha256(f), PackKind.FOOD_BASE.identityHash), 1)
            return f
        }
    }

    @Before
    fun install() { installBytes(packs, TestFoodPack.build(context)) }

    @After
    fun close() = runBlocking {
        packs.close(PackKind.FOOD_BASE)
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    private fun ids(q: String) = runBlocking { search.search(q).map { it.food.id } }

    @Test
    fun theRoomBuiltPackPassesTheSameChecksAsADownload() {
        val f = File(context.cacheDir, "check.db").apply { writeBytes(TestFoodPack.build(context)) }
        assertNull(packs.problem(PackKind.FOOD_BASE, f))
        assertTrue(packs.isInstalled(PackKind.FOOD_BASE))
    }

    @Test
    fun rotiByAnyCommonNameComesFirst() {
        for (q in listOf("roti", "Roti", "ROTI", "रोटी", "chapati", "chapatti", "chapathi", "phulka", "fulka", "चपाती", "फुलका", "roti!", "  roti, ")) {
            assertEquals("kin:roti", ids(q).firstOrNull(), "$q -> ${ids(q)}")
        }
    }

    @Test
    fun riceAndChawalComeFirstInBothScripts() {
        for (q in listOf("rice", "chawal", "चावल", "bhaat", "भात")) {
            assertEquals("kin:steamed-rice", ids(q).firstOrNull(), "$q -> ${ids(q)}")
        }
    }

    @Test
    fun dalAndDaalPutDalTadkaFirst() {
        for (q in listOf("dal", "daal", "दाल", "Dal")) {
            assertEquals("kin:dal-tadka", ids(q).firstOrNull(), "$q -> ${ids(q)}")
        }
        // Mixed script, hyphen and the other nukta encoding all reach the same dish.
        assertEquals("kin:dal-tadka", ids("dal तड़का").first())
        assertEquals("kin:dal-tadka", ids("dal-tadka").first())
        assertEquals("kin:dal-tadka", ids("दाल त\u0921\u093Cका").first())
    }

    @Test
    fun moongPrefixVersusMoongphali() {
        for (q in listOf("मूंग", "मूँग", "moong")) assertEquals("kin:moong-dal", ids(q).first(), "$q -> ${ids(q)}")
        // The longer word finds only peanuts, never moong dal.
        assertEquals(listOf("kin:roasted-peanuts"), ids("मूंगफली"))
        assertEquals(listOf("kin:roasted-peanuts"), ids("moongphali"))
        assertEquals(listOf("kin:roasted-peanuts"), ids("मूँगफली"))
        // Prefix search is by word: मूंग does not match inside अंकुरित.
        assertTrue("kin:moong-sprouts-salad" in ids("मूंग"))
    }

    @Test
    fun wholeWordMatchesRankAbovePrefixOnlyMatches() {
        for (q in listOf("मूंग", "moong")) {
            val hits = ids(q)
            assertTrue(hits.indexOf("kin:moong-dal-chilla") < hits.indexOf("kin:roasted-peanuts"), "$q -> $hits")
        }
    }

    @Test
    fun milkShowsMilkFirst() {
        assertEquals("kin:milk-toned", ids("milk").first(), "${ids("milk")}")
        assertEquals("kin:milk-toned", ids("दूध").first(), "${ids("दूध")}")
    }

    @Test
    fun daalAndDhalFindEveryDal() {
        val dals = setOf("kin:moong-dal", "kin:masoor-dal", "kin:chana-dal", "kin:dal-tadka", "kin:toor-dal-plain")
        assertTrue(ids("dal").containsAll(dals))
        assertTrue(ids("daal").containsAll(dals), "${ids("daal")}")
        assertTrue(ids("dhal").containsAll(dals), "${ids("dhal")}")
    }

    @Test
    fun kinetryDishesOutrankSourceFoodsForTheSameWord() {
        val hits = ids("moong")
        assertTrue(hits.indexOf("kin:moong-dal") < hits.indexOf("usda:174256"), "$hits")
        val mung = ids("mung")
        assertEquals("kin:moong-dal", mung.first(), "$mung")
    }

    @Test
    fun wordsAreAndedAndTypedNumbersNarrowToNothing() {
        assertEquals(listOf("kin:dal-chawal"), ids("dal chawal"))
        assertEquals(listOf("kin:dal-chawal"), ids("दाल चावल"))
        // Two foods in one query: nothing (search then offers Quick add); worth knowing for "2 roti" style typing.
        assertTrue(ids("roti dal").isEmpty())
        assertTrue(ids("2 roti").isEmpty())
    }

    @Test
    fun ftsSyntaxInTheQueryIsHarmless() {
        for (q in listOf("dal OR rice", "dal NOT rice", "\"dal\"", "dal*", "(dal)", "dal NEAR rice", "-dal", "dal:", "^dal", "dal'", "*", "\"", "'", "%", "_", "\\", "रोटी।", "॥")) {
            runCatching { ids(q) }.onFailure { throw AssertionError("query <$q> threw", it) }
        }
        assertEquals("kin:dal-tadka", ids("(dal)").first())
        assertEquals("kin:dal-tadka", ids("\"dal\"").first())
    }

    @Test
    fun veryLongAndOddQueriesDoNotCrash() {
        runCatching { ids("dal ".repeat(500)) }.onFailure { throw AssertionError("long query threw", it) }
        runCatching { ids("\u200D\u200C\u093C") }.onFailure { throw AssertionError("joiners-only query threw", it) }
        runCatching { ids("🍛 dal") }.onFailure { throw AssertionError("emoji query threw", it) }
        assertEquals("kin:dal-tadka", ids("🍛 dal").firstOrNull())
    }

    @Test
    fun aTwoWordHinglishQueryFindsOnlyFoodsWithBothWords() {
        // D1 R3: "daal tadka" means daal AND tadka in every FTS4 query syntax (the expression has no OR).
        assertEquals(listOf("kin:dal-tadka"), ids("daal tadka"))
        assertEquals(listOf("kin:dal-tadka"), ids("dhal tadka"))
        assertEquals(listOf("kin:dal-chawal"), ids("daal chawal"))
    }

    @Test
    fun aHalfTypedWordStillFindsTheFood() {
        assertTrue("kin:masala-chai" in ids("cha"), "${ids("cha")}")
        assertTrue("kin:roasted-peanuts" in ids("moongpha"), "${ids("moongpha")}")
        assertEquals("kin:roti", ids("chapathi").first())
    }

    @Test
    fun aTypedWordMatchOutranksAKeyOnlyMatchAndTheKinetryBoost() {
        // D1 R1 + R2: "beer" reaches biryani only through its key "bir"; a source food named with the typed
        // word comes first. "sugar" puts the Sugars row above Kinetry drinks that say "(no sugar)".
        val rows = listOf(
            TestFoodPack.Row("kin:chicken-biryani", "Chicken biryani", "चिकन बिरयानी", "चिकन बिरयानी", "chicken biryani biriyani murgh biryani", 900, 5),
            TestFoodPack.Row("kin:black-coffee", "Black coffee (no sugar)", "ब्लैक कॉफ़ी", "ब्लैक कॉफी", "black coffee (no sugar) black coffee americano", 800, 5),
            TestFoodPack.Row("kin:masala-chai", "Chai (milk tea with sugar)", "चाय", "चाय", "chai (milk tea with sugar) chai tea masala chai", 950, 5),
            TestFoodPack.Row("usda:beer", "Alcoholic beverage, beer, regular, all", null, null, "", 0, 3),
            TestFoodPack.Row("usda:169655", "Sugars, granulated", null, null, "", 100, 3),
        )
        installBytes(packs, TestFoodPack.build(context, rows), "food-base-beer.db")
        assertEquals("usda:beer", ids("beer").first(), "${ids("beer")}")
        assertEquals("usda:169655", ids("sugar").first(), "${ids("sugar")}")
        assertEquals("kin:chicken-biryani", ids("biryani").first())
    }

    @Test
    fun limitIsRespected() = runBlocking {
        assertEquals(2, search.search("dal", limit = 2).size)
        assertTrue(search.search("dal", limit = 0).isEmpty())
    }
}
