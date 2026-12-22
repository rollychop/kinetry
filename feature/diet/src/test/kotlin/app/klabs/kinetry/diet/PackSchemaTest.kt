package app.klabs.kinetry.diet

import app.klabs.kinetry.diet.data.pack.PackKind
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The identity hash compiled into BuildConfig (read from the committed schema JSON) equals the one KSP just
 * wrote for the current code. If a pack entity changes, this fails until the schema JSON is committed and the
 * data packs are rebuilt from it (tools/diet-data), so the app never expects a hash no pack has.
 */
class PackSchemaTest {
    private fun schemaHash(db: String): String {
        val f = File(moduleDir(), "schemas/app.klabs.kinetry.diet.data.pack.$db/1.json")
        assertTrue(f.exists(), "missing $f")
        return Regex("\"identityHash\"\\s*:\\s*\"([0-9a-f]+)\"").find(f.readText())!!.groupValues[1]
    }

    @Test
    fun buildConfigHashesMatchTheSchemas() {
        assertEquals(schemaHash("FoodPackDatabase"), PackKind.FOOD_BASE.identityHash)
        assertEquals(schemaHash("BarcodePackDatabase"), PackKind.BARCODE_IN.identityHash)
    }
}

/** feature/diet, from the root the build passes in (or the working directory, which Gradle sets to the module). */
fun moduleDir(): File {
    System.getProperty("kinetry.root")?.let { return File(it, "feature/diet") }
    return File("").absoluteFile
}
