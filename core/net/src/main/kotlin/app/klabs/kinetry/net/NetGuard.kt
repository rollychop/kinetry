package app.klabs.kinetry.net

import java.io.IOException
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory

/**
 * Layer (d) of the download-only network (docs/diet-plan.md §7): no `java.net.URL` HTTP for anyone.
 *
 * Installs a process-wide [URLStreamHandlerFactory] whose http, https and ftp handlers refuse to open a
 * connection. MediaPipe's native usage-statistics uploader and Google's datatransport both go through
 * `HttpURLConnection`, so both are refused whatever the host. Other protocols (file, jar) return null and keep
 * the platform handlers. Kinetry's own downloads use [SafeHttp], which opens its own sockets and never calls
 * `URL.openConnection`, so it is not affected.
 *
 * The factory can be set once per process. Under Robolectric it is not installed at all
 * ([shouldInstall]), because Robolectric itself downloads through `java.net.URL` and the factory is shared by
 * every test in the JVM. [PackDownloader] refuses to run unless the state is [State.INSTALLED] (fail closed).
 */
object NetGuard {
    enum class State { NOT_INSTALLED, INSTALLED, FAILED }

    @Volatile
    var state: State = State.NOT_INSTALLED
        private set

    /** The message every refused connection carries. */
    const val REFUSED = "Network is download-only in Kinetry"

    private val blockedProtocols = setOf("http", "https", "ftp")

    /** False under Robolectric (its `Build.FINGERPRINT` is "robolectric"); the app passes `Build.FINGERPRINT`. */
    fun shouldInstall(buildFingerprint: String?): Boolean = buildFingerprint != "robolectric"

    /** Installs the factory once; later calls return the same state. */
    @Synchronized
    fun install(): State {
        if (state != State.NOT_INSTALLED) return state
        state = try {
            URL.setURLStreamHandlerFactory(Factory)
            State.INSTALLED
        } catch (e: Error) {
            // Another factory was set first. Our downloader then refuses to run.
            State.FAILED
        }
        return state
    }

    internal object Factory : URLStreamHandlerFactory {
        override fun createURLStreamHandler(protocol: String): URLStreamHandler? =
            if (protocol.lowercase() in blockedProtocols) BlockedHandler else null
    }

    internal object BlockedHandler : URLStreamHandler() {
        override fun openConnection(u: URL): URLConnection = throw IOException(REFUSED)
        override fun openConnection(u: URL, p: Proxy?): URLConnection = throw IOException(REFUSED)
    }
}
