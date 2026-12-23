package app.klabs.kinetry.net

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The manual GitHub update check, against a local HTTPS server through the real [SafeHttp]. */
class GitHubVersionCheckTest {
    private val cert = "ab".repeat(32)
    private fun body(code: Long = 1012, tag: String = "release-12", name: String = "0.1.0", extra: String = "") =
        """{"schema":1,"versionCode":$code,"versionName":"$name","tag":"$tag"$extra}"""

    private fun check(t: TestServer, installed: Long = 1010, installedCert: String? = cert, timeoutMs: Long = 10_000) = runBlocking {
        GitHubVersionCheck(t.client(), t.url("/rollychop/kinetry/releases/latest/download/version.json"), timeoutMs).check(installed, installedCert)
    }

    @Test fun newerSameAndOlder() = TestServer().use { t ->
        t.server.enqueue(MockResponse().setBody(body(1012)))
        val n = check(t, installed = 1010)
        assertIs<GitHubCheckResult.Newer>(n)
        assertEquals("https://github.com/rollychop/kinetry/releases/tag/release-12", n.releasePage)
        assertFalse(n.needsReinstall)
        t.server.enqueue(MockResponse().setBody(body(1010)))
        assertEquals(GitHubCheckResult.UpToDate, check(t, installed = 1010))
        t.server.enqueue(MockResponse().setBody(body(1005)))
        assertEquals(GitHubCheckResult.UpToDate, check(t, installed = 1010))
    }

    @Test fun notFoundAndTimeoutAreCouldNotCheck() {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setResponseCode(404))
            assertIs<GitHubCheckResult.CouldNotCheck>(check(t))
        }
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody(body()).setHeadersDelay(5, TimeUnit.SECONDS))
            assertEquals(GitHubCheckResult.CouldNotCheck("timeout"), check(t, timeoutMs = 300))
        }
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            assertIs<GitHubCheckResult.CouldNotCheck>(check(t))
        }
    }

    @Test fun aBodyOver4KbIsRefused() {
        val padded = body(extra = ",\"x\":\"" + "a".repeat(5000) + "\"")
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody(padded))
            assertEquals(GitHubCheckResult.CouldNotCheck("too big"), check(t))
        }
        // Without a Content-Length (chunked) it stops reading after 4 KB too.
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setChunkedBody(padded, 512))
            assertEquals(GitHubCheckResult.CouldNotCheck("too big"), check(t))
        }
    }

    @Test fun badJsonAndBadTagAreRefused() {
        val bad = listOf(
            "not json", "{}", body(tag = "release-12/../../evil"), body(tag = "v1.0"), body(tag = "https://evil.example/x"),
            body(name = "0.1.0\nInjected"), body(code = 0), body(extra = ",\"url\":\"https://evil.example\""),
            body(extra = ",\"certSha256\":\"zz\""), """{"schema":2,"versionCode":2000,"versionName":"9","tag":"release-99"}""",
        )
        for (b in bad) TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody(b))
            assertIs<GitHubCheckResult.CouldNotCheck>(check(t), b)
        }
    }

    @Test fun theLinkIsBuiltOnlyFromTheTag() {
        assertEquals("https://github.com/rollychop/kinetry/releases/tag/release-7", GitHubVersionCheck.releasePage("release-7"))
        for (t in listOf("release-", "release-7a", "Release-7", "release-7 ", "release-1234567890", "../release-7", "")) assertNull(GitHubVersionCheck.releasePage(t), t)
    }

    @Test fun aCertMismatchNeedsAReinstall() = TestServer().use { t ->
        t.server.enqueue(MockResponse().setBody(body(extra = ",\"certSha256\":\"${"cd".repeat(32)}\"")))
        val n = check(t)
        assertIs<GitHubCheckResult.Newer>(n)
        assertTrue(n.needsReinstall)
        // The same cert (any case) is no reinstall; an unknown installed cert says nothing.
        t.server.enqueue(MockResponse().setBody(body(extra = ",\"certSha256\":\"${cert.uppercase()}\"")))
        assertFalse((check(t) as GitHubCheckResult.Newer).needsReinstall)
        t.server.enqueue(MockResponse().setBody(body(extra = ",\"certSha256\":\"${"cd".repeat(32)}\"")))
        assertFalse((check(t, installedCert = null) as GitHubCheckResult.Newer).needsReinstall)
    }

    @Test fun aRedirectOffTheAllowListIsRefused() = TestServer().use { t ->
        t.server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://evil.example/version.json"))
        assertIs<GitHubCheckResult.CouldNotCheck>(check(t))
        assertEquals(1, t.server.requestCount)
    }

    @Test fun noRequestWithoutATap() = TestServer().use { t ->
        // Building the check (as Settings does) sends nothing; only check() does, once.
        GitHubVersionCheck(t.client(), t.url("/v.json"))
        assertEquals(0, t.server.requestCount)
        t.server.enqueue(MockResponse().setBody(body()))
        check(t)
        assertEquals(1, t.server.requestCount)
        val r = t.server.takeRequest()
        assertEquals("GET", r.method)
        assertNull(r.requestUrl?.query)
        assertEquals("Kinetry/test", r.getHeader("User-Agent"))
    }

    @Test fun theProductionUrlIsOnTheAllowList() {
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("github.com").addPathSegments("rollychop/kinetry/releases/latest/download/version.json").build()
        assertEquals(url.toString(), GitHubVersionCheck.LATEST_URL)
        AllowedHosts.DOWNLOAD.check(url, 0)
        assertTrue(GitHubVersionCheck.releasePage("release-1")!!.startsWith("https://github.com/"))
    }
}
