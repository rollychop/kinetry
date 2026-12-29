package app.klabs.kinetry.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.io.File

/**
 * Tester (M2): the Licences screen's "3D view (downloaded)" rows match what the app downloads: the GNM body row
 * names the pack release the manifest pins, and every bundled licence file the rows open exists.
 */
class Licences3dTest {
    private fun repoFile(path: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val f = File(dir, path)
            if (f.exists()) return f
            dir = dir.parentFile
        }
        error("$path not found above ${File("").absolutePath}")
    }

    private fun release(): String =
        Regex("\"release\"\\s*:\\s*\"([^\"]+)\"").find(repoFile("tools/human3d/human3d-manifest.json").readText())!!.groupValues[1]

    @Test fun every3dRowOpensABundledLicence() {
        assertTrue(Licences.models3d.size >= 3)
        val assets = repoFile("app/src/main/assets")
        for (c in Licences.models3d) assertTrue("${c.name}: ${c.asset}", File(assets, c.asset).isFile)
        assertTrue(Licences.models3d.any { it.name.contains("GNM") && it.licence == Licences.Kind.APACHE_2 && it.notice != null })
    }

    // CONFIRM-FAIL @Ignore("BUG (minor): Licences' GNM Body row says version human3d-v1, but the app downloads the release the manifest pins (human3d-v3)")
    @Test fun theGnmRowNamesThePinnedRelease() {
        val gnm = Licences.models3d.first { it.name.contains("GNM") }
        assertEquals(release(), gnm.version)
    }
}
