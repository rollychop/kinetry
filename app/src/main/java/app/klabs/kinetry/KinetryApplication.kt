package app.klabs.kinetry

import android.app.Application
import android.content.Context
import android.os.Build
import app.klabs.kinetry.net.NetGuard

/**
 * Installs the URL guard before any library code runs (docs/diet-plan.md §7d): every `java.net.URL` HTTP
 * connection in the process is refused, which stops MediaPipe's usage statistics and Google datatransport.
 * Kinetry's own downloads use :core:net's client, which doesn't go through `java.net.URL`.
 *
 * Not installed under Robolectric: Robolectric downloads its Android jars through `java.net.URL`, and the
 * handler factory can be set only once per JVM (NetGuard.shouldInstall).
 */
class KinetryApplication : Application() {
    override fun attachBaseContext(base: Context) {
        if (NetGuard.shouldInstall(Build.FINGERPRINT)) NetGuard.install()
        super.attachBaseContext(base)
    }
}
