package app.klabs.kinetry.net

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Tester (D1): the production allow-list against URLs built to slip past it. Every case goes through
 * OkHttp's own parser first, as SafeHttp does, so look-alikes are judged on the host OkHttp would connect to.
 */
class AllowedHostsAttackTest {
    private val a = AllowedHosts.DOWNLOAD

    private fun refused(url: String, hop: Int = 0) {
        val parsed = url.toHttpUrlOrNull() ?: return // OkHttp can't even parse it: nothing would be requested.
        assertFailsWith<AllowedHosts.Refused>("should refuse $url (host ${parsed.host})") { a.check(parsed, hop) }
    }

    private fun allowed(url: String, hop: Int = 0) = a.check(url.toHttpUrl(), hop)

    @Test
    fun theThreeHostsOverHttpsOnTheDefaultPortPass() {
        allowed("https://github.com/rollychop/kinetry/releases/download/data-v1/food-base-v1-s1.db.gz")
        allowed("https://objects.githubusercontent.com/x/y")
        allowed("https://release-assets.githubusercontent.com/x/y")
        // An explicit :443 is the default port.
        allowed("https://github.com:443/x")
        // Host names are case-insensitive; OkHttp lower-cases them.
        allowed("https://GitHub.COM/x")
    }

    @Test
    fun cleartextIsRefusedForEveryAllowedHost() {
        for (h in a.hosts) {
            refused("http://$h/x")
            refused("http://$h:443/x")
            refused("http://$h/x", hop = 1)
        }
    }

    @Test
    fun otherPortsAreRefused() {
        for (p in listOf(80, 444, 8080, 8443, 1, 65535)) {
            refused("https://github.com:$p/x")
            refused("https://objects.githubusercontent.com:$p/x?sig=1", hop = 1)
        }
    }

    @Test
    fun ipLiteralsAreRefused() {
        refused("https://140.82.112.3/x")
        refused("https://127.0.0.1/x")
        refused("https://[::1]/x")
        refused("https://[2606:50c0:8000::154]/x")
        refused("https://0x7f000001/x")
        refused("https://2130706433/x")
    }

    @Test
    fun userinfoIsRefusedWhicheverSideTheAllowedHostIsOn() {
        refused("https://github.com@evil.example/x")      // host is evil.example
        refused("https://evil.example@github.com/x")      // host is github.com, but with a user name
        refused("https://user:pw@github.com/x")
        refused("https://:pw@github.com/x")
        refused("https://github.com:443@evil.example/x")
        refused("https://user@objects.githubusercontent.com/x?sig=1", hop = 1)
    }

    @Test
    fun lookAlikeAndSuffixHostsAreRefused() {
        refused("https://gіthub.com/x")                // Cyrillic і (U+0456)
        refused("https://githuЬ.com/x")                // Cyrillic Ь
        refused("https://github.com.evil.example/x")
        refused("https://evilgithub.com/x")
        refused("https://api.github.com/x")            // subdomains are not allowed
        refused("https://codeload.github.com/x")
        refused("https://raw.githubusercontent.com/x")
        refused("https://githubusercontent.com/x")
        refused("https://objects.githubusercontent.com.evil.example/x")
        refused("https://github.co/x")
        refused("https://xn--gthub-n4a.com/x")          // punycode of a look-alike
    }

    @Test
    fun trailingDotFormIsRefusedOrIdentical() {
        // "github.com." is the same DNS name. Either OkHttp folds it to github.com (then it is the real host)
        // or the check refuses it; it must never reach a different host.
        val u = "https://github.com./x".toHttpUrlOrNull() ?: return
        if (u.host == "github.com") a.check(u, 0) else assertFailsWith<AllowedHosts.Refused> { a.check(u, 0) }
    }

    @Test
    fun fullwidthLettersFoldToTheRealHost() {
        // IDNA maps full-width Latin to ASCII, so this is github.com itself, not a look-alike.
        val u = "https://ｇｉｔｈｕｂ.com/x".toHttpUrlOrNull()
        if (u != null) assertEquals("github.com", u.host)
    }

    @Test
    fun queriesAndFragmentsFollowTheHopRules() {
        refused("https://github.com/x?")                    // an empty query is still a query
        refused("https://github.com/x#")
        refused("https://release-assets.githubusercontent.com/x?sig=1", hop = 0)
        allowed("https://release-assets.githubusercontent.com/x?sig=1&exp=2", hop = 1)
        refused("https://release-assets.githubusercontent.com/x?sig=1#f", hop = 1)
        refused("https://github.com/x?sig=1", hop = 5)
    }

    @Test
    fun otherSchemesNeverParseAsHttpUrls() {
        for (u in listOf("ftp://github.com/x", "file:///etc/passwd", "jar:file:/x.jar!/a", "content://x/y", "ws://github.com/x", "javascript:alert(1)")) {
            assertEquals(null, u.toHttpUrlOrNull(), u)
        }
    }

    @Test
    fun theTestFactoryIsNotTheProductionList() {
        // forTest relaxes the port only for its own hosts; the production list never contains localhost.
        assertEquals(false, "localhost" in a.hosts)
        refused("https://localhost/x")
        refused("https://localhost:443/x")
    }
}
