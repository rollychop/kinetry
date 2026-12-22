package app.klabs.kinetry.net

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import org.robolectric.RuntimeEnvironment
import app.klabs.kinetry.KinetryApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** docs/diet-plan.md §7d and §7e, checked under Robolectric with the app's merged manifest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NetGuardRobolectricSkipTest {
    @Test
    fun guardIsSkippedUnderRobolectricOnly() {
        assertEquals("robolectric", Build.FINGERPRINT)
        assertFalse(NetGuard.shouldInstall(Build.FINGERPRINT))
        assertTrue(NetGuard.shouldInstall("google/oriole/oriole:15/AP3A/123:user/release-keys"))
        assertTrue(RuntimeEnvironment.getApplication() is KinetryApplication)
        // KinetryApplication started for this test and left the factory alone.
        assertEquals(NetGuard.State.NOT_INSTALLED, NetGuard.state)
    }

    @Test
    fun datatransportBackendDiscoveryIsRemoved() {
        val ctx = RuntimeEnvironment.getApplication()
        val name = ComponentName(ctx, "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery")
        var found = true
        try {
            ctx.packageManager.getServiceInfo(name, PackageManager.GET_META_DATA)
        } catch (e: PackageManager.NameNotFoundException) {
            found = false
        }
        assertFalse("TransportBackendDiscovery must not be in the manifest", found)
    }
}
