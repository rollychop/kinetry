package app.klabs.kinetry.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DataManifestTest {
    private val json = """
        {"schema":1,"dataVersion":3,"compat":1,"builtAt":"2026-12-22T00:00:00Z","release":"data-v3","packs":[
         {"id":"food-base","version":3,"roomSchemaVersion":1,"roomIdentityHash":"old","file":"food-base-v3-s1.db.gz","size":10,"sha256":"aa","urls":["https://github.com/x"]},
         {"id":"food-base","version":3,"roomSchemaVersion":2,"roomIdentityHash":"new","file":"food-base-v3-s2.db.gz","size":10,"sha256":"bb","urls":["https://github.com/y"]}]}
    """.trimIndent().encodeToByteArray()
    private val pins = mapOf("food-base-v3-s1.db.gz" to "aa", "food-base-v3-s2.db.gz" to "bb")
    private val sha = DataManifest.sha256Hex(json)

    @Test
    fun pinnedManifestParses() {
        val m = DataManifest.pinned(json, sha, pins)
        assertEquals(3, m.dataVersion)
        assertEquals(2, m.packs.size)
    }

    @Test
    fun oneChangedByteFails() {
        val bad = json.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        assertFailsWith<DataManifest.PinMismatch> { DataManifest.pinned(bad, sha, pins) }
    }

    @Test
    fun packHashMustMatchItsPin() {
        assertFailsWith<DataManifest.PinMismatch> { DataManifest.pinned(json, sha, pins + ("food-base-v3-s2.db.gz" to "cc")) }
        assertFailsWith<DataManifest.PinMismatch> { DataManifest.pinned(json, sha, pins - "food-base-v3-s1.db.gz") }
    }

    @Test
    fun picksTheEntryWithTheAppsIdentityHash() {
        val m = DataManifest.pinned(json, sha, pins)
        assertEquals("food-base-v3-s2.db.gz", m.entryFor("food-base", "new", compat = 1)!!.file)
        assertEquals("food-base-v3-s1.db.gz", m.entryFor("food-base", "old", compat = 1)!!.file)
        assertNull(m.entryFor("food-base", "other", compat = 1), "mismatched hash installs nothing")
        assertNull(m.entryFor("food-base", "new", compat = 2), "different compat installs nothing")
        assertNull(m.entryFor("food-barcode-in", "new", compat = 1))
    }

    @Test
    fun newerManifestFormatIsIgnored() {
        val m = DataManifest(schema = DataManifest.MANIFEST_SCHEMA_MAX + 1, dataVersion = 1, compat = 1,
            packs = listOf(PackEntry("food-base", 1, "f.db.gz", 1, "aa")))
        assertNull(m.entryFor("food-base", null, 1))
    }
}
