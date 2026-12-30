package app.klabs.kinetry.human3d

import android.content.Context
import app.klabs.kinetry.core.human3d.Human3dManifest
import app.klabs.kinetry.core.packs.ContentIndexStore
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.NetGuard
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * P0: the 3D view's pins come from the content index ([ContentIndexes]). With no network the APK's bundled index
 * gives exactly the pins release-20 shipped (same files, same URLs); a newer signed index changes the pins without an
 * app update; an index this build can't read leaves the bundled pins. The signing key is made inside the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Human3dIndexPinsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val root = File(System.getProperty("kinetry.root") ?: "../..")
    private val requests = ArrayList<String>()
    private val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    @Before fun setUp() {
        Human3dPacks.fetcherFactory = { object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?): FetchResult { requests += url; error("no network expected: $url") }
        } }
        Human3dPacks.guardState = { NetGuard.State.INSTALLED }
    }

    @After fun tearDown() { ContentIndexes.setForTest(null); Human3dPacks.setForTest(null) }

    private val payload: ByteArray get() = File(root, "tools/content/index-payload.json").readBytes()

    private fun store(dir: File = File(context.noBackupFilesDir, "content-test-${System.nanoTime()}")): ContentIndexStore =
        ContentIndexStore(dir, payload, mapOf("k1" to keys.public), setOf("stable"), ContentIndexes.appVersion(context))

    private fun envelope(p: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(keys.private); update(p); sign() }
        val b = Base64.getEncoder()
        return """{"v":1,"kid":"k1","alg":"ES256","payload":"${b.encodeToString(p)}","sig":"${b.encodeToString(sig)}"}""".toByteArray()
    }

    private fun bent(seq: Long, edit: (MutableMap<String, kotlinx.serialization.json.JsonElement>) -> Unit): ByteArray {
        val m = (Json.parseToJsonElement(payload.decodeToString()) as JsonObject).toMutableMap()
        m["seq"] = JsonPrimitive(seq)
        edit(m)
        return JsonObject(m).toString().toByteArray()
    }

    @Test fun theApkCarriesTheCommittedPayloadAsIs() {
        val asset = context.assets.open(ContentIndexes.ASSET).use { it.readBytes() }
        assertArrayEquals(payload, asset)
        assertNotNull(ContentIndexes.get(context).bundledIndex)
    }

    @Test fun withNoNetworkTheBundledIndexGivesRelease20sPins() {
        val packs = Human3dPacks(context)
        val pins = Human3dManifest.parse(File(root, "tools/human3d/human3d-manifest.json").readText())
        assertTrue(packs.available())
        for (b in Body.entries) {
            val e = packs.bodyEntry(b)!!
            val p = pins.bodies.getValue(b.sex).zip
            assertEquals(p.sha256, e.sha256)
            assertEquals(p.bytes, e.size)
            assertEquals(p.urls, e.urls)
            assertTrue(packs.musclesAvailable(b))
        }
        assertEquals(pins.probe.sha256, packs.probeEntry()!!.sha256)
        assertEquals(emptyList<String>(), requests)
    }

    @Test fun aNewerSignedIndexChangesThePinsWithoutAnAppUpdate() {
        val s = store()
        val newSha = "e".repeat(64)
        val p = bent(2) { m ->
            val sec = ((m["human3d"] as JsonArray)[0] as JsonObject).toMutableMap()
            val bodies = (sec["bodies"] as JsonObject).toMutableMap()
            val f = (bodies["f"] as JsonObject).toMutableMap()
            f["zip"] = JsonObject((f["zip"] as JsonObject) + ("sha256" to JsonPrimitive(newSha)))
            bodies["f"] = JsonObject(f)
            sec["bodies"] = JsonObject(bodies)
            sec["release"] = JsonPrimitive("human3d-v6")
            m["human3d"] = JsonArray(listOf(JsonObject(sec)))
            m["muscles"] = JsonArray(emptyList())
        }
        assertEquals(ContentIndexStore.Offer.Accepted(2), s.offer(envelope(p)))
        ContentIndexes.setForTest(s)
        val packs = Human3dPacks(context)
        val e = packs.bodyEntry(Body.FEMALE)!!
        assertEquals(newSha, e.sha256)
        assertEquals(listOf("https://github.com/rollychop/kinetry/releases/download/human3d-v6/body-f.zip"), e.urls)
        assertFalse("the old file no longer counts as installed", packs.installed(Body.FEMALE))
        // the new index pins no muscles: the bundled muscles stay, but they only show when bound to the body in use
        assertNotNull(s.muscles())
        assertEquals(emptyList<String>(), requests)
    }

    @Test fun anIndexThisBuildCannotReadLeavesTheBundledPins() {
        val s = store()
        val p = bent(3) { m ->
            m["human3d"] = JsonArray(listOf(JsonObject(mapOf("format" to JsonPrimitive(99), "minApp" to JsonPrimitive(1)))))
        }
        assertEquals(ContentIndexStore.Offer.Accepted(3), s.offer(envelope(p)))
        ContentIndexes.setForTest(s)
        val packs = Human3dPacks(context)
        val pins = Human3dManifest.parse(File(root, "tools/human3d/human3d-manifest.json").readText())
        assertEquals(pins.bodies.getValue("f").zip.sha256, packs.bodyEntry(Body.FEMALE)!!.sha256)
    }

    @Test fun aBadlySignedIndexIsNeverUsed() {
        val s = store()
        val p = bent(4) { m -> m["repo"] = JsonPrimitive("rollychop/kinetry") }
        val env = envelope(p).decodeToString().replace("\"kid\":\"k1\"", "\"kid\":\"k9\"").toByteArray()
        assertTrue(s.offer(env) is ContentIndexStore.Offer.Refused)
        assertEquals(1L, s.current()!!.seq)
    }

    @Test fun theShippedStoreTrustsNoKeyUntilOneIsPinned() {
        val shipped = ContentIndexes.get(context)
        if (app.klabs.kinetry.core.packs.ContentKeys.K1_SPKI.isEmpty()) {
            assertTrue(shipped.offer(envelope(bent(5) {})) is ContentIndexStore.Offer.Refused)
        }
        assertEquals(1L, shipped.current()!!.seq)
    }
}
