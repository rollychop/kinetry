package app.klabs.kinetry.diet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * docs/diet-plan.md §6.4: diet.db (and its -wal/-shm) and the diet_settings DataStore file are excluded from
 * Google cloud backup and from the legacy Auto Backup rules, kept in phone-to-phone transfer, and no rule names
 * no_backup (packs, photo memories and the safety answer live there and never move).
 */
class BackupRulesTest {
    private val excludes = setOf(
        "database:diet.db", "database:diet.db-wal", "database:diet.db-shm", "file:datastore/diet_settings.preferences_pb",
    )

    private fun xml(name: String): Element {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "app/src/main/res/xml/$name").exists() && !File(dir, "src/main/res/xml/$name").exists()) dir = dir.parentFile
        val f = listOf(File(dir, "app/src/main/res/xml/$name"), File(dir, "src/main/res/xml/$name")).first { it.exists() }
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).documentElement
        val paths = (rules(root, "include") + rules(root, "exclude"))
        assertFalse("$name must not name no_backup: $paths", paths.any { it.contains("no_backup") })
        return root
    }

    private fun rules(parent: Element, tag: String): Set<String> {
        val list = parent.getElementsByTagName(tag)
        return (0 until list.length).map { list.item(it) as Element }.map { "${it.getAttribute("domain")}:${it.getAttribute("path")}" }.toSet()
    }

    private fun section(root: Element, tag: String): Element = root.getElementsByTagName(tag).item(0) as Element

    @Test fun cloudBackupLeavesDietDataOut() {
        val root = xml("data_extraction_rules.xml")
        val cloud = section(root, "cloud-backup")
        assertEquals(excludes, rules(cloud, "exclude"))
        assertTrue("database:." in rules(cloud, "include"))
    }

    @Test fun deviceTransferKeepsIt() {
        val transfer = section(xml("data_extraction_rules.xml"), "device-transfer")
        assertTrue(rules(transfer, "exclude").isEmpty())
        assertTrue(rules(transfer, "include").containsAll(setOf("database:.", "file:datastore/")))
    }

    @Test fun legacyAutoBackupLeavesItOut() {
        val root = xml("backup_rules.xml")
        assertEquals(excludes, rules(root, "exclude"))
    }

    @Test fun excludedNamesMatchTheCode() {
        assertEquals("diet.db", app.klabs.kinetry.diet.data.user.DietDatabase.NAME)
        assertEquals("diet_settings", app.klabs.kinetry.diet.settings.DietSettingsStore.FILE)
    }
}
