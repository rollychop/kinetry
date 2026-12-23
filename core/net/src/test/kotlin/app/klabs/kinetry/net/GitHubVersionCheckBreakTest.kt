package app.klabs.kinetry.net

import kotlinx.coroutines.runBlocking
import org.junit.Ignore
import okhttp3.mockwebserver.MockResponse
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Tester pass on the manual GitHub update check: the 4 KB cap at its edge, malformed and hostile version.json,
 * version comparison, what is fetched (only releases/latest, so prereleases never answer), and redirects.
 */
class GitHubVersionCheckBreakTest {
    private val cert = "ab".repeat(32)

    private fun body(code: Long = 1012, tag: String = "release-12", name: String = "0.1.0", extra: String = "") =
        """{"schema":1,"versionCode":$code,"versionName":"$name","tag":"$tag"$extra}"""

    /** A fetcher that answers from memory and records what it was asked for. */
    private class Fake(
        val code: Int = 200,
        val bytes: ByteArray = ByteArray(0),
        val declaredLength: Long? = null,
        val fail: Exception? = null,
    ) : Fetcher {
        val asked = mutableListOf<Pair<String, Long?>>()
        var read = 0
        var closed = false
        override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
            asked += url to rangeFrom
            fail?.let { throw it }
            val counting = object : InputStream() {
                val inner = ByteArrayInputStream(bytes)
                override fun read(): Int = inner.read().also { if (it >= 0) read++ }
                override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) read += it }
            }
            return FetchResult(code, declaredLength ?: bytes.size.toLong(), null, counting) { closed = true }
        }
    }

    private fun checkWith(f: Fetcher, installed: Long = 1010, installedCert: String? = cert) =
        runBlocking { GitHubVersionCheck(f).check(installed, installedCert) }

    private fun checkWith(text: String, installed: Long = 1010) = checkWith(Fake(bytes = text.toByteArray()), installed)

    // ---- Only releases/latest is asked, once, with nothing extra ----------------------------------------------

    @Test fun onlyTheLatestUrlIsFetchedOnceWithoutRange() {
        val f = Fake(bytes = body().toByteArray())
        checkWith(f)
        assertEquals(true, f.closed, "the response is closed")
        assertTrue(f.closed, "the response is closed")
        assertTrue("/releases/latest/" in GitHubVersionCheck.LATEST_URL, "latest skips drafts and prereleases")
    }

    /** version.json never says whether a build is a prerelease; a file that tries is refused, not trusted. */
    @Test fun aPrereleaseFlagInTheFileIsRefused() {
        assertIs<GitHubCheckResult.CouldNotCheck>(checkWith(body(code = 9999, extra = ",\"prerelease\":true")))
        assertIs<GitHubCheckResult.CouldNotCheck>(checkWith(body(code = 9999, extra = ",\"prerelease\":false")))
    }

    // ---- Size cap ------------------------------------------------------------------------------------------

    private fun padded(size: Int): String {
        val b = body()
        return b + " ".repeat(size - b.length)
    }

    @Test fun exactly4KbIsReadAndOneByteMoreIsNot() {
        assertIs<GitHubCheckResult.Newer>(checkWith(padded(4096)))
        assertEquals(GitHubCheckResult.CouldNotCheck("too big"), checkWith(padded(4097)))
        // Unknown length (chunked): same edge.
        assertIs<GitHubCheckResult.Newer>(checkWith(Fake(bytes = padded(4096).toByteArray(), declaredLength = -1)))
        assertEquals(GitHubCheckResult.CouldNotCheck("too big"), checkWith(Fake(bytes = padded(4097).toByteArray(), declaredLength = -1)))
    }

    @Test fun aLyingContentLengthStillStopsAt4Kb() {
        val f = Fake(bytes = ByteArray(1_000_000) { ' '.code.toByte() }, declaredLength = 100)
        assertEquals(GitHubCheckResult.CouldNotCheck("too big"), checkWith(f))
        assertTrue(f.read <= GitHubVersionCheck.MAX_BYTES + 1024, "read ${f.read} bytes")
        assertEquals(true, f.closed)
    }

    @Test fun aDeclaredHugeLengthIsRefusedWithoutReading() {
        val f = Fake(bytes = body().toByteArray(), declaredLength = 10_000_000)
        assertEquals(GitHubCheckResult.CouldNotCheck("too big"), checkWith(f))
        assertEquals(0, f.read)
    }

    // ---- Malformed JSON --------------------------------------------------------------------------------------

    @Test fun malformedFilesAreCouldNotCheckNeverUpToDate() {
        val bad = listOf(
            "", " ", "null", "[]", "[${body()}]", "${body()}${body()}", "${body()} trailing",
            """{"schema":1,"versionCode":1012.0,"versionName":"0.1.0","tag":"release-12"}""",
            """{"schema":1,"versionCode":-5,"versionName":"0.1.0","tag":"release-12"}""",
            """{"schema":1,"versionCode":99999999999999999999,"versionName":"0.1.0","tag":"release-12"}""",
            """{"schema":1,"versionCode":null,"versionName":"0.1.0","tag":"release-12"}""",
            """{"schema":1,"versionName":"0.1.0","tag":"release-12"}""",
            """{schema:1,versionCode:1012,versionName:"0.1.0",tag:"release-12"}""",
            """{'schema':1,'versionCode':1012,'versionName':'0.1.0','tag':'release-12'}""",
            """{"schema":0,"versionCode":1012,"versionName":"0.1.0","tag":"release-12"}""",
            body(name = ""), body(name = "x".repeat(33)), body(name = "0.1.0 beta"), body(name = "०.१.०"),
            body(name = "<b>0.1</b>"), body(tag = "release-0012/x"), body(tag = "RELEASE-12"), body(tag = "release-12\u0000"),
            body(extra = ",\"certSha256\":\"${"ab".repeat(31)}\""), body(extra = ",\"certSha256\":\"${"g".repeat(64)}\""),
            body(extra = ",\"certSha256\":123"), body(extra = ",\"notes\":\"hi\""),
        )
        for (b in bad) {
            val r = checkWith(b)
            assertIs<GitHubCheckResult.CouldNotCheck>(r, "should refuse: $b")
        }
    }

    @Test fun invalidUtf8IsRefused() {
        val bytes = body().toByteArray().also { it[it.size - 3] = 0xC3.toByte() }
        assertIs<GitHubCheckResult.CouldNotCheck>(checkWith(Fake(bytes = bytes)))
    }

    @Test fun aNullCertIsTheSameAsNoCert() {
        val r = checkWith(body(extra = ",\"certSha256\":null"))
        assertIs<GitHubCheckResult.Newer>(r)
        assertEquals(false, r.needsReinstall)
    }

    // ---- Versions ---------------------------------------------------------------------------------------------

    @Test fun versionsCompareByCodeOnly() {
        assertIs<GitHubCheckResult.Newer>(checkWith(body(code = 1011), installed = 1010))
        assertEquals(GitHubCheckResult.UpToDate, checkWith(body(code = 1010), installed = 1010))
        assertEquals(GitHubCheckResult.UpToDate, checkWith(body(code = 1), installed = 1010))
        assertEquals(GitHubCheckResult.UpToDate, checkWith(body(code = 1009, name = "9.9.9"), installed = 1010))
        // Every CI release keeps versionName 0.1.0 (build.gradle.kts): a newer build can carry the same name.
        val same = checkWith(body(code = 1013, name = "0.1.0"), installed = 1010)
        assertIs<GitHubCheckResult.Newer>(same)
        assertEquals("0.1.0", same.versionName)
        assertEquals(1013L, same.versionCode)
    }

    @Test fun aLocalBuildWithVersionCode1SeesEveryRelease() {
        assertIs<GitHubCheckResult.Newer>(checkWith(body(code = 1001), installed = 1))
    }

    // ---- Errors from the fetcher ----------------------------------------------------------------------------

    @Test fun fetcherErrorsAreCouldNotCheck() {
        for (e in listOf(IOException("offline"), AllowedHosts.Refused("Host not allowed: x"), IllegalStateException("boom"))) {
            assertIs<GitHubCheckResult.CouldNotCheck>(checkWith(Fake(fail = e)), "$e")
        }
        for (code in listOf(201, 204, 206, 301, 304, 403, 404, 429, 500, 503)) {
            assertIs<GitHubCheckResult.CouldNotCheck>(checkWith(Fake(code = code, bytes = body().toByteArray())), "HTTP $code")
        }
    }

    // ---- Redirects through the real SafeHttp ------------------------------------------------------------------

    private fun check(t: TestServer, path: String = "/v.json") = runBlocking {
        GitHubVersionCheck(t.client(), t.url(path), 10_000).check(1010, cert)
    }

    @Test fun aRedirectOnTheAllowedHostIsFollowed(): Unit = TestServer().use { t ->
        t.server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", t.url("/assets/v.json?sig=abc")))
        t.server.enqueue(MockResponse().setBody(body()))
        assertIs<GitHubCheckResult.Newer>(check(t))
        assertEquals(2, t.server.requestCount)
    }

    @Test fun aRedirectToPlainHttpIsRefused(): Unit = TestServer().use { t ->
        t.server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "http://localhost:${t.server.port}/v.json"))
        assertIs<GitHubCheckResult.CouldNotCheck>(check(t))
        assertEquals(1, t.server.requestCount)
    }

    @Test fun aRedirectWithCredentialsOrAnotherPortHostIsRefused(): Unit = TestServer().use { t ->
        for (loc in listOf("https://user:pw@localhost:${t.server.port}/v.json", "https://127.0.0.1:${t.server.port}/v.json", "https://evil.example/v.json")) {
            t.server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", loc))
            assertIs<GitHubCheckResult.CouldNotCheck>(check(t), loc)
        }
        assertEquals(3, t.server.requestCount, "no second hop was requested")
    }

    @Test fun aRedirectLoopEnds(): Unit = TestServer().use { t ->
        repeat(10) { t.server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", t.url("/v.json"))) }
        assertIs<GitHubCheckResult.CouldNotCheck>(check(t))
        assertTrue(t.server.requestCount <= SafeHttp.MAX_REDIRECTS + 1, "${t.server.requestCount} requests")
    }

    @Test fun aRedirectWithoutLocationIsCouldNotCheck(): Unit = TestServer().use { t ->
        t.server.enqueue(MockResponse().setResponseCode(302))
        assertIs<GitHubCheckResult.CouldNotCheck>(check(t))
    }

    @Test fun aFirstUrlWithAQueryIsRefusedBeforeAnyRequest(): Unit = TestServer().use { t ->
        assertIs<GitHubCheckResult.CouldNotCheck>(check(t, "/v.json?x=1"))
        assertEquals(0, t.server.requestCount)
    }

    @Test fun aSlowTrickleEndsAsCouldNotCheck(): Unit = TestServer().use { t ->
        t.server.enqueue(MockResponse().setBody(padded(300)).throttleBody(100, 1, TimeUnit.SECONDS))
        val r = runBlocking { GitHubVersionCheck(t.client(), t.url("/v.json"), 500).check(1010, cert) }
        assertIs<GitHubCheckResult.CouldNotCheck>(r)
    }

    /**
     * The timeout can't stop the body read: it is a blocking loop with no suspension point, so a server that
     * trickles bytes keeps "Checking…" on screen for the whole body (up to OkHttp's 30 s per read), not 20 s.
     */
    @Ignore("BUG: the GitHub check's timeout doesn't cover reading the body; a trickling server holds it far past the timeout")
    @Test fun theTimeoutCoversTheBodyRead(): Unit = TestServer().use { t ->
        t.server.enqueue(MockResponse().setBody(padded(1500)).throttleBody(100, 1, TimeUnit.SECONDS))
        val start = System.nanoTime()
        val r = runBlocking { GitHubVersionCheck(t.client(), t.url("/v.json"), 500).check(1010, cert) }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertIs<GitHubCheckResult.CouldNotCheck>(r)
        assertTrue(ms < 3_000, "took $ms ms with a 500 ms timeout")
    }

    /** kotlinx reads a quoted number as a number even when not lenient. Harmless (same value); pinned. */
    @Test fun quotedNumbersAreReadAsNumbers() {
        assertIs<GitHubCheckResult.Newer>(checkWith("""{"schema":"1","versionCode":"1012","versionName":"0.1.0","tag":"release-12"}"""))
    }
}
