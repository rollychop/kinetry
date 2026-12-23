package app.klabs.kinetry.diet.d2

import app.klabs.kinetry.diet.data.user.DietDatabase
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * DietDbMigrationTest's v1 baseline (§6.1): the exported schema is committed and its identity hash is the one
 * this build opens diet.db with, so the first migration (D3+) can be tested against it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DietDbSchemaTest {
    @Test fun latestSchemaMatchesTheCompiledDatabase() {
        val root = System.getProperty("kinetry.root")?.let(::File) ?: File("").absoluteFile.parentFile.parentFile
        val schema = File(root, "feature/diet/schemas/app.klabs.kinetry.diet.data.user.DietDatabase/${DietDatabase.VERSION}.json")
        assertTrue(schema.exists(), "commit $schema (KSP writes it on build)")
        val hash = Regex("\"identityHash\"\\s*:\\s*\"([0-9a-f]+)\"").find(schema.readText())!!.groupValues[1]
        val db = DietDatabase.inMemory(RuntimeEnvironment.getApplication())
        val sdb = db.openHelper.writableDatabase
        val stored = sdb.query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { it.moveToFirst(); it.getString(0) }
        val version = sdb.query("PRAGMA user_version").use { it.moveToFirst(); it.getInt(0) }
        db.close()
        assertEquals(hash, stored)
        assertEquals(DietDatabase.VERSION, version)
    }
}
