package app.klabs.kinetry.diet

import app.klabs.kinetry.diet.data.pack.DataPins
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.net.DataManifest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The bundled manifest matches the pins compiled into the app, and every pack in it fits this app's schema. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DataPinsTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun bundledManifestMatchesThePins() {
        val bytes = context.assets.open(PackManager.MANIFEST_ASSET).use { it.readBytes() }
        assertEquals(DataPins.MANIFEST_SHA256, DataManifest.sha256Hex(bytes))
        val m = assertNotNull(PackManager.bundledManifest(context))
        assertEquals(DataPins.DATA_VERSION, m.dataVersion)
        assertEquals(DataPins.RELEASE, m.release)
        for (p in m.packs) {
            val kind = assertNotNull(PackKind.of(p.id), "unknown pack ${p.id}")
            assertEquals(kind.identityHash, p.roomIdentityHash, "${p.file} was built from another schema")
            assertTrue(p.urls.single().startsWith("https://github.com/rollychop/kinetry/releases/download/${m.release}/"))
            assertTrue(p.size in 1..app.klabs.kinetry.net.PackDownloader.HARD_CAP)
        }
        if (m.dataVersion > 0) {
            val base = assertNotNull(PackManager(context).entry(PackKind.FOOD_BASE), "food-base entry for this app")
            assertTrue(base.size <= 8_000_000, "base pack ≤ 8 MB: ${base.size}")
        }
    }
}
