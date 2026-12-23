package app.klabs.kinetry.net

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fix round 1: pack file names from the manifest must be plain names (no folders, no "..", not absolute). */
class PackNamesTest {
    @Test
    fun onlyPlainNamesPass() {
        for (ok in listOf("food-base-v2-s1.db.gz", "food-barcode-in-v2-s1.db.gz", "a.db", "x_1.bin")) assertTrue(PackDownloader.isPlainName(ok), ok)
        for (bad in listOf("", "../x.db.gz", "../../escaped.db.gz", "/abs.db.gz", "a/b.db", "a\\b.db", "..", ".hidden", "a..b.db",
                "C:x.db", "x.db\u0000", "ä.db", " x.db", "-x.db")) {
            assertFalse(PackDownloader.isPlainName(bad), bad)
        }
    }
}
