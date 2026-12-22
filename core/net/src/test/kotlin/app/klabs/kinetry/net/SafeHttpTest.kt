package app.klabs.kinetry.net

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SafeHttpTest {
    @Test
    fun getsBytesWithOnlyTheAllowedHeaders() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody("hello"))
            val r = t.client().get(t.url("/pack.db.gz"))
            assertEquals(200, r.code)
            assertEquals("hello", r.body.readBytes().decodeToString())
            r.close()
            val req = t.server.takeRequest()
            assertEquals("GET", req.method)
            assertEquals(0L, req.bodySize)
            assertNull(req.getHeader("Cookie"))
            assertNull(req.getHeader("Range"))
            assertEquals("identity", req.getHeader("Accept-Encoding"))
            assertEquals("Kinetry/test", req.getHeader("User-Agent"))
            val names = req.headers.names().map { it.lowercase() }.toSet()
            assertTrue(setOf("host", "connection", "user-agent", "accept-encoding", ":authority", ":scheme", ":method", ":path").containsAll(names), "headers: $names")
        }
    }

    @Test
    fun sendsRangeForAResume() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setResponseCode(206).setBody("lo"))
            t.client().get(t.url("/f"), rangeFrom = 3).close()
            assertEquals("bytes=3-", t.server.takeRequest().getHeader("Range"))
        }
    }

    @Test
    fun theApiHasNoWayToSendABody() {
        // Fetcher and SafeHttp expose only get(url, range) and head(url): no method takes a body or a method name.
        val public = SafeHttp::class.java.methods.filter { it.declaringClass == SafeHttp::class.java && !it.isSynthetic }.map { it.name }.toSet()
        assertEquals(setOf("get", "head"), public)
    }

    @Test
    fun refusesOffListHostsHttpQueriesAndFragments() = runBlocking {
        val c = SafeHttp("1.0")
        assertFailsWith<AllowedHosts.Refused> { c.get("https://example.com/x") }
        assertFailsWith<AllowedHosts.Refused> { c.get("http://github.com/x") }
        assertFailsWith<AllowedHosts.Refused> { c.get("https://github.com/x?id=1") }
        assertFailsWith<AllowedHosts.Refused> { c.get("https://github.com/x#a") }
        assertFailsWith<AllowedHosts.Refused> { c.get("https://github.com:8443/x") }
        assertFailsWith<AllowedHosts.Refused> { c.get("https://play.googleapis.com/log") }
        Unit
    }

    @Test
    fun signedRedirectHostsMayCarryAQueryOnlyAfterTheFirstHop() {
        val a = AllowedHosts.DOWNLOAD
        a.check("https://objects.githubusercontent.com/x?sig=1".toHttpUrl(), hop = 1)
        assertFailsWith<AllowedHosts.Refused> { a.check("https://objects.githubusercontent.com/x?sig=1".toHttpUrl(), hop = 0) }
        assertFailsWith<AllowedHosts.Refused> { a.check("https://github.com/x?sig=1".toHttpUrl(), hop = 1) }
        assertFailsWith<AllowedHosts.Refused> { a.check("https://user:pw@github.com/x".toHttpUrl(), hop = 0) }
    }

    @Test
    fun redirectToAnOffListHostIsRefusedAtTheHop() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://evil.example.com/x"))
            assertFailsWith<AllowedHosts.Refused> { t.client().get(t.url("/start")) }
            assertEquals(1, t.server.requestCount)
        }
    }

    @Test
    fun followsAllowedRedirects() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/storage/file?sig=abc"))
            t.server.enqueue(MockResponse().setBody("data"))
            t.client().get(t.url("/start")).use { assertEquals("data", it.body.readBytes().decodeToString()) }
            t.server.takeRequest()
            assertEquals("/storage/file?sig=abc", t.server.takeRequest().path)
        }
    }

    @Test
    fun stopsAfterFiveRedirects() = runBlocking {
        TestServer().use { t ->
            repeat(7) { t.server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/again")) }
            assertFailsWith<java.io.IOException> { t.client().get(t.url("/start")) }
            assertEquals(SafeHttp.MAX_REDIRECTS + 1, t.server.requestCount)
        }
    }

    @Test
    fun headWorks() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setHeader("Content-Length", "42"))
            assertEquals(200, t.client().head(t.url("/f")).first)
            assertEquals("HEAD", t.server.takeRequest().method)
        }
    }
}
