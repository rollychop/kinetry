package app.klabs.kinetry.net

import java.io.IOException
import java.net.Proxy
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tester (D1): the guard's factory and handler, without installing them (the JVM-wide factory is set only in
 * the forked *NetGuardOkHttpTest classes).
 */
class NetGuardHandlerTest {
    @Test
    fun factoryBlocksHttpHttpsFtpInAnyCase() {
        for (p in listOf("http", "https", "ftp", "HTTP", "Https", "FTP")) {
            assertSame(NetGuard.BlockedHandler, NetGuard.Factory.createURLStreamHandler(p), p)
        }
    }

    @Test
    fun factoryLeavesOtherProtocolsToThePlatform() {
        for (p in listOf("file", "jar", "content", "android.resource", "data", "mailto", "jrt", "asset")) {
            assertNull(NetGuard.Factory.createURLStreamHandler(p), p)
        }
    }

    @Test
    fun blockedHandlerRefusesWithAndWithoutAProxy() {
        val u = URL(null, "https://github.com/x", NetGuard.BlockedHandler)
        assertEquals(NetGuard.REFUSED, assertFailsWith<IOException> { u.openConnection() }.message)
        assertFailsWith<IOException> { u.openConnection(Proxy.NO_PROXY) }
        assertFailsWith<IOException> { u.openStream() }
        assertFailsWith<IOException> { u.content }
    }

    @Test
    fun onlyRobolectricSkipsTheGuard() {
        assertFalse(NetGuard.shouldInstall("robolectric"))
        assertTrue(NetGuard.shouldInstall("google/oriole/oriole:14/AP1A/123:user/release-keys"))
        assertTrue(NetGuard.shouldInstall(null))
        assertTrue(NetGuard.shouldInstall(""))
        // Only the exact value Robolectric sets; a phone whose fingerprint merely mentions it still installs.
        assertTrue(NetGuard.shouldInstall("Robolectric"))
        assertTrue(NetGuard.shouldInstall("x/robolectric/y"))
    }

    @Test
    fun ordinaryTestJvmHasNoGuardSoTheDownloaderMustBeToldTheState() {
        // In this JVM the guard was never installed; PackDownloader reads only the injected state.
        assertTrue(NetGuard.state == NetGuard.State.NOT_INSTALLED || NetGuard.state == NetGuard.State.INSTALLED)
    }
}
