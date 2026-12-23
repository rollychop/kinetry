package app.klabs.kinetry.net

import java.io.File
import java.io.IOException
import java.net.Proxy
import java.net.URL
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Tester (D1). Named *NetGuardOkHttpTest so the forked netGuardTest task runs it in its own JVM with the real
 * guard installed (the URL handler factory is once per JVM): HTTP(S)/FTP via java.net.URL is refused for every
 * host, spelling and call style; file: and jar: still work.
 */
class UrlProtocolsNetGuardOkHttpTest {
    @Test
    fun guardRefusesEveryHttpStyleCallButKeepsLocalProtocols() {
        assertEquals(NetGuard.State.INSTALLED, NetGuard.install())

        val hosts = listOf(
            "https://github.com/rollychop/kinetry", // even an allowed host: only SafeHttp may download
            "https://firebaselogging.googleapis.com/v0cc/log/batch",
            "http://127.0.0.1:1/", "HTTPS://EXAMPLE.COM/", "Http://example.com/", "ftp://example.com/f",
        )
        for (h in hosts) {
            val u = URL(h)
            assertEquals(NetGuard.REFUSED, assertFailsWith<IOException>(h) { u.openConnection() }.message, h)
            assertFailsWith<IOException>(h) { u.openConnection(Proxy.NO_PROXY) }
            assertFailsWith<IOException>(h) { u.openStream() }
        }
        // A URL built from a context URL resolves to the same blocked handler.
        assertFailsWith<IOException> { URL(URL("https://example.com/a/"), "b").openConnection() }
        assertFailsWith<IOException> { URL("https", "example.com", 443, "/x").openConnection() }

        // file: still works.
        val dir = kotlin.io.path.createTempDirectory("guard").toFile()
        try {
            val f = File(dir, "a.txt").apply { writeText("file-ok") }
            assertEquals("file-ok", f.toURI().toURL().openStream().use { it.readBytes().decodeToString() })
            // jar: still works (fonts, ML models and resources are read this way).
            val jar = File(dir, "x.jar")
            JarOutputStream(jar.outputStream()).use { j ->
                j.putNextEntry(JarEntry("res/model.bin")); j.write("jar-ok".encodeToByteArray()); j.closeEntry()
            }
            val ju = URL("jar:${jar.toURI()}!/res/model.bin")
            assertEquals("jar-ok", ju.openConnection().apply { useCaches = false }.getInputStream().use { it.readBytes().decodeToString() })
            // A jar: URL whose inner URL is https is refused when it opens the inner connection.
            assertFailsWith<IOException> { URL("jar:https://example.com/x.jar!/a").openConnection().apply { useCaches = false }.getInputStream() }
        } finally {
            dir.deleteRecursively()
        }

        // content: has no handler on the JVM either way: the guard does not add one.
        assertFailsWith<java.net.MalformedURLException> { URL("content://media/external/images/1") }

        // Installing again keeps the state; the factory can't be replaced by someone else afterwards.
        assertEquals(NetGuard.State.INSTALLED, NetGuard.install())
        assertFailsWith<Error> { URL.setURLStreamHandlerFactory { null } }
    }
}
