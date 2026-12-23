package app.klabs.kinetry.diet.d2

import app.klabs.kinetry.diet.data.user.DietDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tester's check that the committed diet.db v1 schema (feature/diet/schemas/…DietDatabase/1.json, the baseline
 * every later migration is tested from) describes the database this build really creates, table by table: columns,
 * types, NOT NULL, primary keys, indices and foreign keys, not only the identity hash.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TesterSchemaTest {
    private fun schema(): JsonObject {
        val root = System.getProperty("kinetry.root")?.let(::File) ?: File("").absoluteFile.parentFile.parentFile
        val f = File(root, "feature/diet/schemas/app.klabs.kinetry.diet.data.user.DietDatabase/${DietDatabase.VERSION}.json")
        return Json.parseToJsonElement(f.readText()).jsonObject["database"]!!.jsonObject
    }

    private data class Col(val name: String, val type: String, val notNull: Boolean, val pk: Int)

    @Test fun committedSchemaMatchesTheCreatedDatabase() {
        val json = schema()
        assertEquals(DietDatabase.VERSION, json["version"]!!.jsonPrimitive.int)
        val db = DietDatabase.inMemory(RuntimeEnvironment.getApplication())
        val sdb = db.openHelper.writableDatabase
        try {
            val entities = json["entities"]!!.jsonArray.map { it.jsonObject }
            val tables = sdb.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT IN ('android_metadata', 'room_master_table', 'sqlite_sequence')")
                .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.toSet()
            assertEquals(entities.map { it["tableName"]!!.jsonPrimitive.content }.toSet(), tables)
            for (e in entities) {
                val table = e["tableName"]!!.jsonPrimitive.content
                val live = sdb.query("PRAGMA table_info(`$table`)").use { c ->
                    buildList { while (c.moveToNext()) add(Col(c.getString(1), c.getString(2), c.getInt(3) == 1, c.getInt(5))) }
                }.associateBy { it.name }
                val fields = e["fields"]!!.jsonArray.map { it.jsonObject }
                assertEquals(fields.map { it["columnName"]!!.jsonPrimitive.content }.toSet(), live.keys, "$table columns")
                for (f in fields) {
                    val name = f["columnName"]!!.jsonPrimitive.content
                    val col = live.getValue(name)
                    assertEquals(f["affinity"]!!.jsonPrimitive.content, col.type, "$table.$name type")
                    // Room leaves "notNull" out when it is false.
                    assertEquals(f["notNull"]?.jsonPrimitive?.boolean ?: false, col.notNull, "$table.$name NOT NULL")
                }
                val pk = e["primaryKey"]!!.jsonObject["columnNames"]!!.jsonArray.map { it.jsonPrimitive.content }
                assertEquals(pk, live.values.filter { it.pk > 0 }.sortedBy { it.pk }.map { it.name }, "$table primary key")
                val indices = e["indices"]?.jsonArray?.map { it.jsonObject } ?: emptyList()
                val liveIndices = sdb.query("PRAGMA index_list(`$table`)").use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(1) to (c.getInt(2) == 1)) }
                }.filter { !it.first.startsWith("sqlite_autoindex") }.toMap()
                assertEquals(indices.associate { it["name"]!!.jsonPrimitive.content to (it["unique"]?.jsonPrimitive?.boolean ?: false) }, liveIndices, "$table indices")
                val fks = e["foreignKeys"]?.jsonArray?.size ?: 0
                val liveFks = sdb.query("PRAGMA foreign_key_list(`$table`)").use { c -> c.count }
                assertEquals(fks, liveFks, "$table foreign keys")
            }
        } finally {
            db.close()
        }
    }

    @Test fun foreignKeysAreEnforced() {
        val db = DietDatabase.inMemory(RuntimeEnvironment.getApplication())
        try {
            val on = db.openHelper.writableDatabase.query("PRAGMA foreign_keys").use { it.moveToFirst(); it.getInt(0) }
            assertEquals(1, on, "Room turns foreign keys on, so deleting a plate deletes its items")
            val failed = runCatching {
                db.openHelper.writableDatabase.execSQL("INSERT INTO plate_item (plateId, position, name, kcal, proteinG, carbsG, fatG, fibreG) VALUES (999, 0, 'x', 1, 0, 0, 0, 0)")
            }.isFailure
            assertTrue(failed, "an item for a plate that doesn't exist is refused")
        } finally {
            db.close()
        }
    }
}
