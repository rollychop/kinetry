package app.klabs.kinetry.diet

import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.search.FoodSearch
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
import kotlin.test.assertTrue

/** docs/diet-plan.md §6.2: Hindi search with FTS4 `simple` and HindiFold, on the fixture pack. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FoodSearchHindiTest {
    private val context = RuntimeEnvironment.getApplication()
    private val packs = Fixtures.managerWithoutManifest(context)
    private val search = FoodSearch(packs)

    @Before
    fun install() { Fixtures.install(packs, PackKind.FOOD_BASE, "fixture-base.db") }

    @After
    fun close() = runBlocking {
        packs.close(PackKind.FOOD_BASE)
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    private fun ids(q: String) = runBlocking { search.search(q).map { it.food.id } }

    @Test
    fun prefixOfAHindiWordDoesNotMatchOtherWords() {
        val hits = ids("चा")
        assertTrue("kin:steamed-rice" in hits, "$hits")
        assertTrue("kin:chicken-curry" !in hits && "kin:chole" !in hits, "चा* must not match चिकन करी or चना मसाला: $hits")
    }

    @Test
    fun tadkaMatchesWithEitherNuktaEncoding() {
        assertEquals(listOf("kin:dal-tadka"), ids("तड़का".replace("ड़", "\u095C")))
        assertEquals(listOf("kin:dal-tadka"), ids("तड़का".replace("ड़", "\u0921\u093C")))
        assertEquals(listOf("kin:dal-tadka"), ids("दाल \u0924\u095C"))
    }

    @Test
    fun anusvaraFindsCandrabindu() {
        assertEquals("kin:moong-dal", ids("मूंग").first())
        assertEquals("kin:moong-dal", ids("मूँग").first())
    }

    @Test
    fun riceInHindiAndEnglishPutsCookedRiceInTheTopThree() {
        assertTrue("kin:steamed-rice" in ids("चावल").take(3))
        assertTrue("kin:steamed-rice" in ids("rice").take(3))
        assertTrue("kin:steamed-rice" in ids("Chawal").take(3))
    }

    @Test
    fun dalInBothScriptsFindsDalTadka() {
        assertTrue("kin:dal-tadka" in ids("dal"))
        assertTrue("kin:dal-tadka" in ids("दाल"))
    }

    @Test
    fun portionsComeWithTheHits() = runBlocking {
        val roti = search.search("roti").first()
        assertEquals("kin:roti", roti.food.id)
        assertEquals(40.0, roti.portions.single().grams)
        assertTrue(search.search("  ").isEmpty())
        assertTrue(search.search("\"*(").isEmpty())
    }
}
