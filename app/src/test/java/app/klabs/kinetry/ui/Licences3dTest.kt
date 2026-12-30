package app.klabs.kinetry.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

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

    @Test fun theGnmRowNamesThePinnedRelease() {
        val gnm = Licences.models3d.first { it.name.contains("GNM") }
        assertEquals(release(), gnm.version)
    }

    // ---- M4 muscles pack (code review B3): the exact credit strings can't drift

    private fun hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test fun theMusclesNoticeKeepsTheExactCredits() {
        val n = Licences.MUSCLES_NOTICE
        // Écorché's own suggested line, verbatim from its LICENSE.md (pinned 320805e0)
        // the line as pinned with the inputs (inputs.lock.json "credit", copied from Écorché's LICENSE.md)
        val suggested = Regex("\"credit\"\\s*:\\s*\"([^\"]+)\"").find(repoFile("tools/human3d/anatomy/inputs.lock.json").readText())!!.groupValues[1]
        assertTrue("Écorché line", n.contains("Écorché (github.com/Charleeh/ecorche), CC BY-SA 4.0. Based on BodyParts3D, © The Database Center for Life Science, CC BY 4.0, and Z-Anatomy by Gauthier Kervyn, CC BY-SA 4.0."))
        assertEquals(Licences.ECORCHE_CREDIT, suggested)
        assertTrue("BodyParts3D line", n.contains("BodyParts3D, © The Database Center for Life Science licensed under CC Attribution 4.0 International"))
        assertTrue("share-alike", n.contains("stays under CC BY-SA 4.0"))
        assertTrue("not measured", n.contains("Illustrative, not measured"))
        // the pipeline writes the same two lines into every pack's ATTRIBUTION.md
        val py = repoFile("tools/human3d/anatomy.py").readText()
        assertTrue(py.contains(Licences.ECORCHE_CREDIT.substring(0, 60)))
        assertTrue(py.contains("BP3D_CREDIT = \"" + Licences.BP3D_CREDIT))
    }

    @Test fun theMusclesRowIsCcBySaAndNamesThePinnedReleaseAsALink() {
        val row = Licences.models3d.single { it.licence == Licences.Kind.CC_BY_SA_4 }
        val rel = Regex("\"release\"\\s*:\\s*\"([^\"]+)\"").find(repoFile("tools/human3d/muscles3d-manifest.json").readText())!!.groupValues[1]
        assertEquals(app.klabs.kinetry.BuildConfig.H3D_MUSCLES_RELEASE, rel)
        assertEquals(rel, row.version)
        assertTrue(row.notice!!.contains("https://github.com/rollychop/kinetry/releases/tag/$rel"))
        assertEquals(Licences.MUSCLES_LICENCE, row.asset)
    }

    @Test fun theMusclesLicenceTextIsThePinnedCcBySaText() {
        val d = repoFile("app/src/main/assets/${Licences.MUSCLES_LICENCE}").readBytes()
        val text = String(d, Charsets.UTF_8)
        val at = text.indexOf("\n-----\n\n")
        assertTrue("header then the licence", at > 0)
        val body = d.copyOfRange(text.substring(0, at + 8).toByteArray(Charsets.UTF_8).size, d.size)
        // LICENSES/CC-BY-SA-4.0.txt at Écorché 320805e0 (inputs.lock.json)
        assertEquals("258ed63e18dedbb7183b2098bdc04e363301ba58bc6aaaf90dd00f4faf198680", hex(body))
        assertTrue("no stale pack version in the header", !text.substring(0, at).contains("muscles3d-v"))
    }
}
