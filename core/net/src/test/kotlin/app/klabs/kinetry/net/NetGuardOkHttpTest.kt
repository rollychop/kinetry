package app.klabs.kinetry.net

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import java.io.IOException
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Runs in its own JVM (the netGuardTest task): installs the real URL guard, then proves that plain
 * `java.net.URL` connections are refused while [SafeHttp] still downloads over HTTPS.
 */
class NetGuardOkHttpTest {
    @Test
    fun guardBlocksUrlConnectionsButNotOurClient() = runBlocking {
        assertEquals(NetGuard.State.INSTALLED, NetGuard.install())
        assertEquals(NetGuard.State.INSTALLED, NetGuard.install(), "idempotent")

        val e = assertFailsWith<IOException> { URL("https://play.googleapis.com/log").openConnection() }
        assertEquals(NetGuard.REFUSED, e.message)
        assertFailsWith<IOException> { URL("http://example.com/").openConnection() }
        assertFailsWith<IOException> { URL("ftp://example.com/x").openConnection() }
        // Other protocols keep the platform handlers.
        val f = kotlin.io.path.createTempFile().toFile().apply { writeText("ok"); deleteOnExit() }
        assertEquals("ok", f.toURI().toURL().openStream().use { it.readBytes().decodeToString() })

        TestServer().use { t ->
            val bytes = ByteArray(200_000) { (it % 251).toByte() }
            t.server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)))
            t.client().get(t.url("/food-base.db.gz")).use { r ->
                assertEquals(200, r.code)
                assertTrue(bytes.contentEquals(r.body.readBytes()))
            }
        }
    }
}
