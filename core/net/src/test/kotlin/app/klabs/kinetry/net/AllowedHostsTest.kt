package app.klabs.kinetry.net

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** allowed-hosts.txt, AllowedHosts.DOWNLOAD and the app's network security config name the same hosts. */
class AllowedHostsTest {
    private val root = repoRoot()

    private fun listedHosts() = File(root, "core/net/allowed-hosts.txt").readLines()
        .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()

    @Test
    fun fileMatchesCode() = assertEquals(listedHosts(), AllowedHosts.DOWNLOAD.hosts)

    @Test
    fun allowedHostsMatchNsc() {
        val nsc = File(root, "app/src/main/res/xml/network_security_config.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(nsc)
        val domains = doc.getElementsByTagName("domain")
        val hosts = (0 until domains.length).map { domains.item(it) }.map { n ->
            val sub = n.attributes.getNamedItem("includeSubdomains")?.nodeValue
            assertEquals("false", sub, "includeSubdomains must be false for ${n.textContent}")
            n.textContent.trim()
        }.toSet()
        assertEquals(listedHosts(), hosts)
        // The base config trusts only the dead CA; no debug overrides.
        assertEquals(0, doc.getElementsByTagName("debug-overrides").length)
        val certs = doc.getElementsByTagName("certificates")
        val srcs = (0 until certs.length).map { certs.item(it).attributes.getNamedItem("src").nodeValue }
        assertEquals(listOf("@raw/kt_dead_ca", "system"), srcs)
    }
}
