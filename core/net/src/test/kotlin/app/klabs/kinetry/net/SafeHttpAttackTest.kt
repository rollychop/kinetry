package app.klabs.kinetry.net

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tester (D1): SafeHttp against redirect chains and requests it must never make. */
class SafeHttpAttackTest {
    private fun redirect(code: Int, to: String) = MockResponse().setResponseCode(code).setHeader("Location", to)

    @Test
    fun everyRedirectCodeIsCheckedBeforeItIsFollowed() = runBlocking {
        for (code in listOf(301, 302, 303, 307, 308)) {
            TestServer().use { t ->
                t.server.enqueue(redirect(code, "https://evil.example/x"))
                assertFailsWith<AllowedHosts.Refused>("code $code") { t.client().get(t.url("/start")) }
                assertEquals(1, t.server.requestCount)
            }
        }
    }

    @Test
    fun aChainThatLeavesTheListLaterIsStoppedAtThatHop() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(redirect(302, "/hop1"))
            t.server.enqueue(redirect(302, "/hop2?sig=1"))
            t.server.enqueue(redirect(302, "https://evil.example/steal"))
            t.server.enqueue(MockResponse().setBody("never"))
            assertFailsWith<AllowedHosts.Refused> { t.client().get(t.url("/start")) }
            assertEquals(3, t.server.requestCount, "the off-list hop is never requested")
        }
    }

    @Test
    fun redirectToCleartextIsRefused() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(redirect(301, "http://localhost:${t.server.port}/x"))
            assertFailsWith<AllowedHosts.Refused> { t.client().get(t.url("/start")) }
            assertEquals(1, t.server.requestCount)
        }
    }

    @Test
    fun redirectToAnIpLiteralOfTheSameMachineIsRefused() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(redirect(302, "https://127.0.0.1:${t.server.port}/x"))
            assertFailsWith<AllowedHosts.Refused> { t.client().get(t.url("/start")) }
            assertEquals(1, t.server.requestCount)
        }
    }

    @Test
    fun redirectCarryingUserinfoOrAFragmentIsRefused() = runBlocking {
        for (to in listOf("https://user:pw@localhost:%d/x", "https://localhost:%d/x#frag", "https://evil.example@localhost:%d/x")) {
            TestServer().use { t ->
                t.server.enqueue(redirect(302, to.format(t.server.port)))
                assertFailsWith<AllowedHosts.Refused>(to) { t.client().get(t.url("/start")) }
                assertEquals(1, t.server.requestCount, to)
            }
        }
    }

    @Test
    fun protocolRelativeRedirectToAnotherHostIsRefused() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(redirect(302, "//evil.example/x"))
            assertFailsWith<AllowedHosts.Refused> { t.client().get(t.url("/start")) }
            assertEquals(1, t.server.requestCount)
        }
    }

    @Test
    fun aFirstUrlWithAQueryIsRefusedBeforeAnyRequest() = runBlocking {
        TestServer().use { t ->
            assertFailsWith<AllowedHosts.Refused> { t.client().get(t.url("/f?track=1")) }
            assertEquals(0, t.server.requestCount)
        }
    }

    @Test
    fun aRedirectWithoutLocationOrWithGarbageFailsWithoutAnotherRequest() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setResponseCode(302))
            assertFailsWith<IOException> { t.client().get(t.url("/start")) }
            assertEquals(1, t.server.requestCount)
        }
    }

    @Test
    fun exactlyFiveRedirectsStillSucceed() = runBlocking {
        TestServer().use { t ->
            repeat(SafeHttp.MAX_REDIRECTS) { t.server.enqueue(redirect(302, "/r$it")) }
            t.server.enqueue(MockResponse().setBody("ok"))
            t.client().get(t.url("/start")).use { assertEquals("ok", it.body.readBytes().decodeToString()) }
            assertEquals(SafeHttp.MAX_REDIRECTS + 1, t.server.requestCount)
        }
    }

    @Test
    fun cookiesSetDuringARedirectAreNeverSentBack() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(redirect(302, "/next").addHeader("Set-Cookie", "id=tracker; Path=/"))
            t.server.enqueue(MockResponse().setBody("ok").addHeader("Set-Cookie", "id2=x"))
            t.server.enqueue(MockResponse().setBody("ok"))
            val c = t.client()
            c.get(t.url("/start")).close()
            c.get(t.url("/again")).close()
            repeat(3) { assertNull(t.server.takeRequest().getHeader("Cookie")) }
        }
    }

    @Test
    fun theRangeHeaderSurvivesARedirectSoAResumeStaysAResume() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(redirect(302, "/storage/f?sig=1"))
            t.server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 10-11/12").setBody("ab"))
            t.client().get(t.url("/f"), rangeFrom = 10).close()
            assertEquals("bytes=10-", t.server.takeRequest().getHeader("Range"))
            assertEquals("bytes=10-", t.server.takeRequest().getHeader("Range"))
        }
    }

    @Test
    fun rangeFromZeroOrNegativeSendsNoRange() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody("a"))
            t.server.enqueue(MockResponse().setBody("a"))
            t.client().get(t.url("/f"), rangeFrom = 0).close()
            t.client().get(t.url("/f"), rangeFrom = -5).close()
            assertNull(t.server.takeRequest().getHeader("Range"))
            assertNull(t.server.takeRequest().getHeader("Range"))
        }
    }

    @Test
    fun noRequestEverCarriesABodyOrAnotherMethod() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(redirect(307, "/a"))   // 307/308 keep the method; it is still GET
            t.server.enqueue(redirect(308, "/b"))
            t.server.enqueue(MockResponse().setBody("ok"))
            t.client().get(t.url("/start")).close()
            repeat(3) {
                val r = t.server.takeRequest()
                assertEquals("GET", r.method)
                assertEquals(0L, r.bodySize)
                assertNull(r.getHeader("Content-Length"))
                assertNull(r.getHeader("Content-Type"))
            }
        }
    }

    /** The network interceptor is the second line: a non-GET/HEAD request built inside SafeHttp never leaves. */
    @Test
    fun theGuardInterceptorRefusesOtherMethods() = runBlocking {
        TestServer().use { t ->
            val client = t.client()
            val execute = SafeHttp::class.java.getDeclaredMethod("execute", String::class.java, String::class.java, java.lang.Long::class.java)
            execute.isAccessible = true
            // OkHttp itself refuses POST/PUT/PATCH without a body; DELETE and OPTIONS may have none.
            for (m in listOf("DELETE", "OPTIONS", "TRACE", "CONNECT", "PROPFIND")) {
                t.server.enqueue(MockResponse().setBody("x"))
                val e = runCatching { execute.invoke(client, m, t.url("/f"), null) }.exceptionOrNull()
                val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
                assertTrue(cause is AllowedHosts.Refused || cause is IllegalArgumentException, "$m: $cause")
            }
            for (m in listOf("POST", "PUT", "PATCH")) {
                val e = runCatching { execute.invoke(client, m, t.url("/f"), null) }.exceptionOrNull()
                assertTrue(e != null, "$m must fail")
            }
            assertEquals(0, t.server.requestCount, "nothing but GET/HEAD reaches the wire")
        }
    }

    @Test
    fun theProductionClientRefusesOffListUrlsWithoutTouchingTheNetwork() = runBlocking {
        val c = SafeHttp("1.0")
        for (u in listOf(
            "https://140.82.112.3/x", "https://user@github.com/x", "https://github.com@evil.example/x",
            "https://gіthub.com/x", "https://api.github.com/x", "http://objects.githubusercontent.com/x",
            "https://github.com:80/x", "https://release-assets.githubusercontent.com/x?sig=1",
        )) {
            assertFailsWith<AllowedHosts.Refused>(u) { c.get(u) }
            assertFailsWith<AllowedHosts.Refused>(u) { c.head(u) }
        }
        assertFailsWith<AllowedHosts.Refused> { c.get("not a url") }
        assertFailsWith<AllowedHosts.Refused> { c.get("ftp://github.com/x") }
        assertFailsWith<AllowedHosts.Refused> { c.get("") }
        Unit
    }

    @Test
    fun aGzipEncodedResponseIsNotSilentlyDecoded() = runBlocking {
        // We ask for identity; if a server still sends gzip, the raw bytes come through, so the pinned SHA-256
        // (of the .gz file as published) decides, not OkHttp's transparent decoding.
        TestServer().use { t ->
            val raw = okio.Buffer().write(byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 0, 0, 0, 0, 0, 3, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0))
            t.server.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody(raw))
            t.client().get(t.url("/f")).use { assertEquals(20, it.body.readBytes().size) }
        }
    }
}
