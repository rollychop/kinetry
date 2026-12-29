package app.klabs.kinetry.core.human3d

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Ignore
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.fail

/**
 * Tester (M1+M2): the pack manifest's limits, one field at a time (the version, sizes over their caps, URLs that
 * aren't the app's own release, names, heights) and what a renderer needs pinned before it can load a body.
 */
class ManifestEdgeTest {
    private val text = File(H3dPacks.dir.parentFile.parentFile, "tools/human3d/human3d-manifest.json").readText()
    private val root: JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun JsonObject.with(key: String, v: JsonElement?): JsonObject =
        JsonObject(if (v == null) this - key else this + (key to v))

    private fun JsonObject.obj(key: String) = getValue(key).jsonObject

    /** The manifest with body [sex] changed by [f]. */
    private fun body(sex: String, f: (JsonObject) -> JsonObject): String {
        val bodies = root.obj("bodies")
        return root.with("bodies", bodies.with(sex, f(bodies.obj(sex)))).toString()
    }

    private fun refused(why: String, json: String) {
        val error = try {
            Human3dManifest.parse(json)
            null
        } catch (e: Throwable) {
            e
        }
        if (error == null) fail("$why: parsed")
        if (error !is Human3dPackException) fail("$why: ${error.javaClass.simpleName} instead of a pack error")
    }

    @Test fun theRepoManifestParsesAndItsVersionIsKnown() {
        val m = Human3dManifest.parse(root.toString())
        assertEquals(Human3dManifest.VERSION, root.getValue("human3dVersion").toString().toInt())
        assertEquals(setOf("f", "m"), m.bodies.keys)
    }

    @Test fun versionsOutsideTheKnownSetAreRefused() {
        for (v in listOf(0, -1, 4, 1000)) refused("version $v", root.with("human3dVersion", JsonPrimitive(v)).toString())
        refused("version missing", root.with("human3dVersion", null).toString())
    }

    @Test fun sizesOverTheirCapsAreRefused() {
        fun zipBytes(n: Long) = body("f") { b -> b.with("zip", b.obj("zip").with("bytes", JsonPrimitive(n))) }
        refused("zip over 2.5 MB", zipBytes(Human3dManifest.MAX_BODY_ZIP + 1))
        refused("zip 0 bytes", zipBytes(0))
        refused("zip negative", zipBytes(-1))
        refused("zip bytes overflow a Long", body("f") { b -> b.with("zip", b.obj("zip").with("bytes", JsonPrimitive(java.math.BigInteger.TWO.pow(70)))) })
        refused("probe over 64 KB", root.with("probe", root.obj("probe").with("bytes", JsonPrimitive(64_001))).toString())
        fun lod(f: (JsonObject) -> JsonObject) = body("m") { b -> b.with("lods", JsonArray(b.getValue("lods").jsonArray.mapIndexed { i, l -> if (i == 0) f(l.jsonObject) else l })) }
        refused("lod over 16 MB", lod { it.with("bytes", JsonPrimitive((16L shl 20) + 1)) })
        refused("lod 0 tris", lod { it.with("tris", JsonPrimitive(0)) })
        refused("lod 256 bones", lod { it.with("bones", JsonPrimitive(256)) })
        refused("no lods", body("m") { it.with("lods", JsonArray(emptyList())) })
        refused("no bodies", root.with("bodies", JsonObject(emptyMap())).toString())
        refused("height 2.5 m", body("f") { it.with("height_m", JsonPrimitive(2.5)) })
        refused("height 1 m", body("f") { it.with("height_m", JsonPrimitive(1.0)) })
    }

    @Test fun urlsAndNamesStayOnTheAppsOwnRelease() {
        val m = Human3dManifest.parse(text)
        fun zipUrls(vararg u: String) = body("f") { b -> b.with("zip", b.obj("zip").with("urls", JsonArray(u.map { JsonPrimitive(it) }))) }
        val own = "${Human3dManifest.URL_PREFIX}${m.release}/body-f.zip"
        refused("no urls", zipUrls())
        refused("a second foreign mirror", zipUrls(own, "https://example.org/body-f.zip"))
        refused("another release", zipUrls("${Human3dManifest.URL_PREFIX}human3d-v1/body-f.zip"))
        refused("a dot-dot path", zipUrls("${Human3dManifest.URL_PREFIX}${m.release}/../evil/body-f.zip"))
        refused("a query", zipUrls("$own?x=1"))
        refused("another repo", zipUrls("https://github.com/someone/kinetry/releases/download/${m.release}/body-f.zip"))
        refused("release with a slash", root.with("release", JsonPrimitive("human3d-v3/../x")).toString())
        refused("body key not its sex", body("f") { it.with("sex", JsonPrimitive("m")) })
        refused("a third body", root.with("bodies", root.obj("bodies").with("x", root.obj("bodies").obj("f").with("sex", JsonPrimitive("x")))).toString())
        refused("lod not a kmesh", body("f") { b -> b.with("lods", JsonArray(b.getValue("lods").jsonArray.map { (it.jsonObject).with("file", JsonPrimitive("body-f-lod0.bin")) })) })
        refused("a part other than eyes/hair", body("f") { b -> b.with("parts", b.obj("parts").with("teeth", b.obj("parts").obj("eyes"))) })
        refused("a v2+ body without hair", body("f") { b -> b.with("parts", b.obj("parts").with("hair", null)) })
        refused("skin colour of 4", body("f") { b -> b.with("skin", JsonObject(mapOf("albedo_skin_srgb" to JsonArray(List(4) { JsonPrimitive(100) })))) })
        refused("skin colour 300", body("f") { b -> b.with("skin", JsonObject(mapOf("albedo_skin_srgb" to JsonArray(List(3) { JsonPrimitive(300) })))) })
    }

    /**
     * The loader (Human3dPacks.load) needs albedo.ktx and each part's own map pinned in the body's textures; a
     * manifest without them parses today and only fails when the 3D view opens (it then turns 3D off for the
     * session), after a download the user waited for.
     */
    @Ignore("BUG: Human3dManifest.parse accepts a v2+ body with no albedo.ktx pin, a part texture missing from textures, or a texture named twice")
    @Test fun aV2BodyMustPinEveryMapTheLoaderOpensOnce() {
        fun textures(f: (List<JsonElement>) -> List<JsonElement>) = body("f") { b -> b.with("textures", JsonArray(f(b.getValue("textures").jsonArray))) }
        val albedo = root.obj("bodies").obj("f").getValue("textures").jsonArray.first { it.jsonObject.getValue("file").toString().contains("albedo") }
        // 5 textures, but albedo.ktx replaced by a second normal-like entry
        refused("no albedo pin", textures { t -> t.map { if (it == albedo) it.jsonObject.with("file", JsonPrimitive("extra.ktx")) else it } })
        refused("a texture named twice", textures { t -> t + albedo })
        refused("hair's map not pinned", body("f") { b ->
            b.with("parts", b.obj("parts").with("hair", b.obj("parts").obj("hair").with("texture", JsonPrimitive("wig.ktx"))))
        })
    }

    @Test fun randomEditsOfABodyNeverEscapeAsAnotherException() {
        val rnd = kotlin.random.Random(20261229)
        val keys = listOf("file", "sha256", "bytes", "tris", "bones", "height_m", "sex", "texture")
        val vals = listOf(JsonPrimitive(""), JsonPrimitive(-1), JsonPrimitive(1e300), JsonPrimitive(true), JsonArray(emptyList()), JsonObject(emptyMap()), JsonPrimitive("a".repeat(500)))
        fun edit(e: JsonElement): JsonElement = when (e) {
            is JsonObject -> JsonObject(e.mapValues { (k, v) -> if (k in keys && rnd.nextInt(6) == 0) vals.random(rnd) else edit(v) })
            is JsonArray -> JsonArray(e.map { edit(it) })
            else -> e
        }
        repeat(300) {
            val s = edit(root).toString()
            try { Human3dManifest.parse(s) } catch (_: Human3dPackException) { } catch (e: Throwable) {
                fail("${e.javaClass.simpleName}: ${e.message}")
            }
        }
        assertFailsWith<Human3dPackException> { Human3dManifest.parse(text.replace("\"pinned\": true", "\"pinned\": 1")) }
    }
}
