package app.klabs.kinetry

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import app.klabs.kinetry.human3d.ContentSync
import app.klabs.kinetry.net.NetGuard

/**
 * Installs the URL guard before any library code runs (docs/diet-plan.md §7d): every `java.net.URL` HTTP
 * connection in the process is refused, which stops MediaPipe's usage statistics and Google datatransport.
 * Kinetry's own downloads use :core:net's client, which doesn't go through `java.net.URL`.
 *
 * Not installed under Robolectric: Robolectric downloads its Android jars through `java.net.URL`, and the
 * handler factory can be set only once per JVM (NetGuard.shouldInstall).
 *
 * Each time the app comes to the foreground it asks [ContentSync] for the automatic 3D downloads (P1: at most one
 * index check a day; nothing when they are off). Not under Robolectric either, so no test reaches the network.
 */
class KinetryApplication : Application() {
    override fun attachBaseContext(base: Context) {
        if (NetGuard.shouldInstall(Build.FINGERPRINT)) NetGuard.install()
        super.attachBaseContext(base)
    }

    override fun onCreate() {
        super.onCreate()
        if (NetGuard.shouldInstall(Build.FINGERPRINT)) {
            Handler(Looper.getMainLooper()).post {
                ProcessLifecycleOwner.get().lifecycle.addObserver(
                    LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_START) ContentSync.onAppOpen(this) },
                )
            }
        }
    }
}
