package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.content.Muscle
import app.klabs.kinetry.core.render3d.Shaders
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Tester (M4): the muscles layer at its edges. The pins the app carries (every way a manifest could point the app
 * somewhere else or at a pack that doesn't fit the body), the .kmus reader against cut and bent files, the
 * highlight table for every exercise tag (and tags it doesn't know), the legend against what the body lights, and
 * the pack's groups against the names a tap shows (EN/HI). Pack tests skip without build/h3d-test.
 */
class MusclesBreakTest {
    private val dir = H3dPacks.dir

    private fun repoFile(path: String): File? {
        var d: File? = File("").absoluteFile
        while (d != null) { val f = File(d, path); if (f.exists()) return f; d = d.parentFile }
        return null
    }

    private fun needMuscles() {
        val ok = File(dir, "MUSCLES-READY").exists()
        if (System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "muscles packs missing in $dir" }
        assumeTrue("muscles packs not fetched ($dir)", ok)
    }

    private val manifestText: String by lazy { repoFile("tools/human3d/muscles3d-manifest.json")!!.readText() }
    private val bodyManifest: Human3dManifest by lazy { Human3dManifest.parse(repoFile("tools/human3d/human3d-manifest.json")!!.readText()) }

    private fun tree(): JsonObject = Json.parseToJsonElement(manifestText).jsonObject

    /** [root] with the value at [path] (keys, or list indices as numbers) replaced by [v] (null: removed). */
    private fun edit(root: JsonElement, path: List<Any>, v: JsonElement?): JsonElement {
        if (path.isEmpty()) return v ?: JsonPrimitive(null as String?)
        val k = path.first()
        return when (root) {
            is JsonObject -> {
                val m = LinkedHashMap(root)
                val key = k as String
                if (path.size == 1 && v == null) m.remove(key) else m[key] = edit(root.getValue(key), path.drop(1), v)
                JsonObject(m)
            }
            is JsonArray -> {
                val l = root.toMutableList()
                val i = k as Int
                if (path.size == 1 && v == null) l.removeAt(i) else l[i] = edit(l[i], path.drop(1), v)
                JsonArray(l)
            }
            else -> error("no $k in $root")
        }
    }

    private fun parse(e: JsonElement) = MusclesManifest.parse(e.toString())

    @Test fun theCommittedPinsParseFitBothBodiesAndPointAtTheAppsOwnRelease() {
        val m = MusclesManifest.parse(manifestText)
        assertEquals(setOf("f", "m"), m.bodies.keys)
        for ((sx, b) in m.bodies) {
            assertTrue("$sx fits the pinned body", m.fits(sx, bodyManifest.bodies.getValue(sx)))
            assertEquals("$sx: one muscles LOD per body LOD", bodyManifest.bodies.getValue(sx).lods.size, b.lods.size)
            assertTrue(b.zip.urls.all { it == "${Human3dManifest.URL_PREFIX}${m.release}/${b.zip.file}" })
            assertTrue(b.zip.bytes <= MusclesManifest.MAX_ZIP)
        }
        // a body pin of the other sex never fits
        assertFalse(m.fits("f", bodyManifest.bodies.getValue("m")))
        assertFalse(m.fits("x", bodyManifest.bodies.getValue("f")))
    }

    @Test fun pinsThatPointElsewhereOrDontFitAreRefused() {
        val t = tree()
        val zipUrl = listOf("bodies", "f", "zip", "urls")
        val cases = linkedMapOf<String, JsonElement>(
            "other host" to edit(t, zipUrl, JsonArray(listOf(JsonPrimitive("https://example.com/muscles3d-v2/muscles-f.zip")))),
            "other repo" to edit(t, zipUrl, JsonArray(listOf(JsonPrimitive("https://github.com/someone/kinetry/releases/download/muscles3d-v2/muscles-f.zip")))),
            "http" to edit(t, zipUrl, JsonArray(listOf(JsonPrimitive("http://github.com/rollychop/kinetry/releases/download/muscles3d-v2/muscles-f.zip")))),
            "body release url" to edit(t, zipUrl, JsonArray(listOf(JsonPrimitive("https://github.com/rollychop/kinetry/releases/download/human3d-v5/muscles-f.zip")))),
            "no urls" to edit(t, zipUrl, JsonArray(emptyList())),
            "gate not passed" to edit(t, listOf("gate_ok"), JsonPrimitive(false)),
            "gate missing" to edit(t, listOf("gate_ok"), null),
            "release name" to edit(t, listOf("release"), JsonPrimitive("human3d-v5")),
            "path in the zip name" to edit(t, listOf("bodies", "f", "zip", "file"), JsonPrimitive("../muscles-f.zip")),
            "zip not a zip" to edit(t, listOf("bodies", "f", "zip", "file"), JsonPrimitive("muscles-f.apk")),
            "zip over budget" to edit(t, listOf("bodies", "f", "zip", "bytes"), JsonPrimitive(MusclesManifest.MAX_ZIP + 1)),
            "zip empty" to edit(t, listOf("bodies", "f", "zip", "bytes"), JsonPrimitive(0)),
            "zip sha short" to edit(t, listOf("bodies", "f", "zip", "sha256"), JsonPrimitive("ab".repeat(31))),
            "zip sha upper" to edit(t, listOf("bodies", "f", "zip", "sha256"), JsonPrimitive("AB".repeat(32))),
            "lod path" to edit(t, listOf("bodies", "f", "lods", 0, "file"), JsonPrimitive("a/muscles-f-lod0.kmus")),
            "lod not kmus" to edit(t, listOf("bodies", "f", "lods", 0, "file"), JsonPrimitive("muscles-f-lod0.kmesh")),
            "lod skin sha" to edit(t, listOf("bodies", "f", "lods", 0, "skin_sha256"), JsonPrimitive("z".repeat(64))),
            "lod huge" to edit(t, listOf("bodies", "f", "lods", 0, "bytes"), JsonPrimitive(9L shl 20)),
            "no lods" to edit(t, listOf("bodies", "f", "lods"), JsonArray(emptyList())),
            "third body" to edit(t, listOf("bodies"), JsonObject(t.getValue("bodies").jsonObject + ("x" to t.getValue("bodies").jsonObject.getValue("f")))),
            "no bodies" to edit(t, listOf("bodies"), JsonObject(emptyMap())),
        )
        for ((name, e) in cases) {
            try { parse(e); fail("$name: parsed") } catch (_: Human3dPackException) {}
        }
        for (bad in listOf("", "{", "[]", "null", "{\"release\":1}")) {
            try { MusclesManifest.parse(bad); fail("'$bad' parsed") } catch (_: Human3dPackException) {}
        }
    }

    @Test fun aPackBoundToAnotherBodyVersionDoesNotFit() {
        val t = tree()
        val moved = parse(edit(t, listOf("bodies", "f", "lods", 1, "skin_sha256"), JsonPrimitive("0".repeat(64))))
        assertFalse("LOD1 bound to another skin", moved.fits("f", bodyManifest.bodies.getValue("f")))
        assertTrue("the male pack is untouched", moved.fits("m", bodyManifest.bodies.getValue("m")))
        val extra = t.getValue("bodies").jsonObject.getValue("f").jsonObject.getValue("lods").jsonArray
        val more = parse(edit(t, listOf("bodies", "f", "lods"), JsonArray(extra + extra[1])))
        assertFalse("more muscles LODs than body LODs", more.fits("f", bodyManifest.bodies.getValue("f")))
    }

    /**
     * Was a bug (fixed in M4 fix round 1): `fits` says "bound to exactly [body]'s LODs", but a pack with only LOD0 fits a two-LOD body.
     * Then `Human3dPacks.loadMuscles(body, 1)` falls back to the LOD0 muscles (bound to the LOD0 skin), which the
     * low tier's LOD1 body refuses at checkSkin: Muscles mode quietly flips back to Skin on low-tier phones.
     */
    @Test fun aPackMissingALodTheBodyHasDoesNotFit() {
        val t = tree()
        val one = parse(edit(t, listOf("bodies", "f", "lods", 1), null))
        assertFalse(one.fits("f", bodyManifest.bodies.getValue("f")))
    }

    // ---- the .kmus reader

    @Test fun cutAndBentFilesOnlyEverThrowTheFormatError() {
        needMuscles()
        val good = File(dir, "muscles-f/muscles-f-lod1.kmus").readBytes()
        KMuscles.read(good)
        val rnd = Random(4)
        var refused = 0
        // cut anywhere (with and without a trailer put back), and single bytes bent anywhere in the header and groups
        val cuts = (0 until 60).map { rnd.nextInt(good.size) } + listOf(0, 4, 8, 23, 24, 56, 80, good.size - 5, good.size - 1)
        for (n in cuts) {
            for (b in listOf(good.copyOf(n), good.copyOf(n) + "KEND".toByteArray())) {
                try { KMuscles.read(b) } catch (_: KMeshFormatException) { refused++ } catch (e: Throwable) { fail("cut at $n: ${e.javaClass.name}: ${e.message}") }
            }
        }
        val spots = (0 until 80).toList() + (0 until 400).map { rnd.nextInt(good.size) } + (good.size - 1200 until good.size).toList()
        for (at in spots) {
            for (v in intArrayOf(0, 0xff, 0x80, good[at].toInt() xor 0x55)) {
                val b = good.copyOf().also { it[at] = v.toByte() }
                try { KMuscles.read(b) } catch (_: KMeshFormatException) { refused++ } catch (e: Throwable) { fail("byte $at = $v: ${e.javaClass.name}: ${e.message}") }
            }
        }
        assertTrue("most bent files refused ($refused)", refused > 100)
    }

    /** One file with [groups] groups (one triangle), bound to a skin of 3 vertices and 1 bone. */
    private fun kmus(groups: Int): ByteArray {
        val b = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
        b.put("KMUS".toByteArray()).putShort(1).putShort(0).putInt(3).putInt(3).putShort(groups.toShort()).putShort(1).putInt(3)
        repeat(32) { b.put(0) }
        repeat(3) { b.putFloat(0f) }; repeat(3) { b.putFloat(1f) }
        repeat(3) { v ->
            b.putShort((v * 1000).toShort()).putShort(0).putShort(0); b.put(0).put(127)
            b.put(0).put(0).put(0).put(0); b.put(255.toByte()).put(0).put(0).put(0)
            b.putShort(0).putShort(1).putShort(2); b.put(85).put(85); b.put(255.toByte()); b.put(4)
            b.put((groups - 1).toByte()); b.put(1); b.put(200.toByte()).put(30).put(30)
        }
        b.putShort(0).putShort(1).putShort(2)
        for (g in 0 until groups) {
            val name = "g" + "abcdefghijklmnopqrstuvwxyz"[g / 26 % 26] + "abcdefghijklmnopqrstuvwxyz"[g % 26]
            b.put(name.length.toByte()).put(name.toByteArray()).put('m'.code.toByte())
        }
        b.put("KEND".toByteArray())
        return b.array().copyOf(b.position())
    }

    /**
     * The muscles shader has [Shaders.MUSCLE_SLOTS] x 4 = 80 highlight slots (uLevel), and HumanRenderer.setHighlight
     * fills only those; the reader takes up to 255 groups (v2 has 73). A pack with 81+ groups would index uLevel out
     * of range in the fragment shader (undefined in GLSL ES: wrong colours or a driver fault), with nothing refusing it.
     */
    @Test fun aPackWithMoreGroupsThanTheShaderHasSlotsIsRefused() {
        val slots = 4 * Shaders.MUSCLE_SLOTS
        KMuscles.read(kmus(slots))
        try { KMuscles.read(kmus(slots + 1)); fail("${slots + 1} groups read") } catch (_: KMeshFormatException) {}
    }

    @Test fun theRealPacksStayInsideTheShadersSlotsAndEachTriangleIsOneGroupAndSide() {
        needMuscles()
        for (sx in listOf("f", "m")) for (lod in 0..1) {
            val mu = KMuscles.read(File(dir, "muscles-$sx/muscles-$sx-lod$lod.kmus").readBytes())
            assertTrue("$sx LOD$lod: ${mu.groups.size} groups", mu.groups.size <= 4 * Shaders.MUSCLE_SLOTS)
            // a tap names a triangle by its first vertex: a triangle across two groups or sides could name the wrong one
            var mixed = 0
            val ix = mu.indices
            for (t in 0 until mu.triangleCount) {
                val a = ix[3 * t]; val b = ix[3 * t + 1]; val c = ix[3 * t + 2]
                if (mu.group[a] != mu.group[b] || mu.group[a] != mu.group[c] || mu.side(a) != mu.side(b) || mu.side(a) != mu.side(c)) mixed++
            }
            assertEquals("$sx LOD$lod: triangles across groups/sides", 0, mixed)
            // the pins name the same groups in the same order as the file (the highlight table is per index)
            val pinGroups = Json.parseToJsonElement(manifestText).jsonObject["groups"]?.jsonArray?.map { it.jsonPrimitive.content }
            if (pinGroups != null) assertEquals("$sx LOD$lod groups vs manifest", pinGroups, mu.groups)
        }
    }

    // ---- the highlight table

    @Test fun everyTagAloneTogetherOrTwiceLightsWithoutCrashingAndStaysInTwoLevels() {
        val all = Muscle.entries
        for (m in all) for (ps in listOf(listOf(m) to emptyList(), emptyList<Muscle>() to listOf(m), listOf(m) to listOf(m), listOf(m, m) to listOf(m, m))) {
            val l = MuscleMap.levels(ps.first, ps.second)
            assertTrue("$m: levels ${l.values}", l.values.all { it == MuscleMap.PRIMARY || it == MuscleMap.SECONDARY })
            assertEquals("$m lights iff the table has it", MuscleMap.lights(m), l.isNotEmpty())
            // a tag that is both main and helper is main
            if (ps.first.isNotEmpty() && MuscleMap.lights(m)) assertTrue("$m main", l.values.any { it == MuscleMap.PRIMARY })
        }
        // everything at once: every key the table names, nothing else
        val l = MuscleMap.levels(all, all)
        assertEquals(MuscleMap.allKeys, l.keys)
        // tags it doesn't know (FULL_BODY, CARDIO) light nothing, alone or among others
        val none = all.filterNot { MuscleMap.lights(it) }
        assertTrue("some tags light nothing: $none", none.isNotEmpty())
        assertTrue(MuscleMap.levels(none, none).isEmpty())
        assertEquals(MuscleMap.levels(listOf(Muscle.QUADS), emptyList()), MuscleMap.levels(listOf(Muscle.QUADS) + none, none))
        assertTrue(MuscleMap.levels(emptyList(), emptyList()).isEmpty())
    }

    @Test fun levelsForCopesWithShortOutputsUnknownGroupsAndAnEmptyPack() {
        val out = FloatArray(2) { 7f }
        MuscleMap.levelsFor(listOf("rectus_femoris", "gluteus_maximus", "vastus_lateralis"), listOf(Muscle.QUADS), emptyList(), out)
        assertEquals(listOf(1f, 0f), out.toList())
        val wide = FloatArray(6) { 7f }
        MuscleMap.levelsFor(listOf("not_a_group", "femur", "rectus_femoris"), listOf(Muscle.QUADS), emptyList(), wide)
        assertEquals(listOf(0f, 0f, 1f, 0f, 0f, 0f), wide.toList())
        MuscleMap.levelsFor(emptyList(), listOf(Muscle.QUADS), emptyList(), FloatArray(0))
    }

    private class Ex(val id: String, val primary: List<Muscle>, val secondary: List<Muscle>)

    private val exercises: List<Ex> by lazy {
        val dirC = File(System.getProperty("kinetry.content") ?: "../../app/src/main/assets/content")
        val ex = Json.parseToJsonElement(File(dirC, "exercises.json").readText()).jsonObject["exercises"]!!.jsonArray
        val tags = Muscle.entries.associateBy { it.name.lowercase() }
        ex.map { e ->
            val o = e.jsonObject
            fun list(k: String) = (o[k] as? JsonArray).orEmpty().map { tags[it.jsonPrimitive.content] ?: error("${o["id"]}: unknown tag $it") }
            Ex(o["id"]!!.jsonPrimitive.content, list("primaryMuscles"), list("secondaryMuscles"))
        }
    }

    /**
     * The legend (Human3dMuscles.MuscleLegend) lists the main tags as "Main" and the helper tags as "Also"; the body
     * must agree: every Main tag's groups lit full, every Also tag with at least one group lit at the helper level
     * (not all of them taken over by a main tag, or the legend says "Also" for something drawn as Main), and no tag
     * in both rows.
     */
    @Test fun theLegendAgreesWithWhatTheBodyLightsForEveryExercise() {
        val bad = ArrayList<String>()
        for (e in exercises) {
            val l = MuscleMap.levels(e.primary, e.secondary)
            val main = e.primary.filter { MuscleMap.lights(it) }
            val also = e.secondary.filter { MuscleMap.lights(it) }
            val both = main.toSet() intersect also.toSet()
            if (both.isNotEmpty()) bad += "${e.id}: $both in Main and Also"
            if (main.distinct().size != main.size || also.distinct().size != also.size) bad += "${e.id}: a tag twice in one row"
            for (m in main) for (k in MuscleMap.levels(listOf(m), emptyList()).filterValues { it == MuscleMap.PRIMARY }.keys) {
                if (l[k] != MuscleMap.PRIMARY) bad += "${e.id}: Main $m but $k at ${l[k]}"
            }
            for (m in also) {
                val keys = MuscleMap.levels(emptyList(), listOf(m)).keys
                if (keys.none { l[it] == MuscleMap.SECONDARY }) bad += "${e.id}: Also $m but all its groups drawn as Main"
            }
            // nothing lit that the legend doesn't explain (a main tag's own helpers are the only extra)
            val explained = (main + also).flatMap { MuscleMap.levels(listOf(it), emptyList()).keys }.toSet()
            for (k in l.keys) if (k !in explained) bad += "${e.id}: $k lit, not from a legend tag"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    // ---- names a tap shows, EN and HI

    private val res: File by lazy { repoFile("feature/human3d/src/main/res")!! }

    private fun strings(d: String): Map<String, String> =
        Regex("<string name=\"([a-z0-9_]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(File(res, "$d/strings.xml").readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

    /** groups.csv: group key -> kind. */
    private val groupKinds: Map<String, Char> by lazy {
        repoFile("tools/human3d/anatomy/groups.csv")!!.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.drop(1)
            .map { it.split(",") }.associate { it[it.size - 2] to it.last().single() }
    }

    /** MuscleNames.RES as written in its source: group key -> string resource name. */
    private val nameRes: Map<String, String> by lazy {
        val src = repoFile("feature/human3d/src/main/kotlin/app/klabs/kinetry/human3d/MuscleNames.kt")!!.readText()
        Regex("\"([a-z_]+)\"\\s+to\\s+R\\.string\\.([a-z0-9_]+)").findAll(src).associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test fun everyMuscleAndBoneATapCanHitHasANameInEnglishAndHindi() {
        val en = strings("values"); val hi = strings("values-hi")
        val named = groupKinds.filterValues { it == 'm' || it == 'b' }.keys
        assertTrue("groups read: ${groupKinds.size}", groupKinds.size >= 70)
        assertEquals("groups without a name / names without a group", named, nameRes.keys)
        assertTrue("fill groups have no name", groupKinds.filterValues { it == 'f' }.keys.none { it in nameRes })
        for ((g, r) in nameRes) {
            val e = en[r]; val h = hi[r]
            assertTrue("$g: $r missing in English", !e.isNullOrBlank())
            assertTrue("$g: $r missing in Hindi", !h.isNullOrBlank())
            assertTrue("$g: Hindi has no Devanagari: $h", h!!.any { it in '\u0900'..'\u097F' })
            assertFalse("$g: a placeholder in a name", e!!.contains('%') || h.contains('%'))
        }
        assertEquals("two groups share a name", nameRes.size, nameRes.values.map { en[it] }.toSet().size)
        // every key MuscleMap lights has a name (a tap on a lit muscle must say what it is)
        for (k in MuscleMap.allKeys) assertTrue("$k lit but unnamed", k in nameRes)
        if (File(dir, "MUSCLES-READY").exists()) {
            val mu = KMuscles.read(File(dir, "muscles-f/muscles-f-lod0.kmus").readBytes())
            for ((g, k) in mu.groups.withIndex()) if (mu.kinds[g] != 'f') assertTrue("pack group $k unnamed", k in nameRes)
        }
    }

    @Test fun theMuscleCreditsAndTheIllustrativeLineSayTheSameInBothLanguages() {
        for (d in listOf("values", "values-hi")) {
            val s = strings(d)
            val full = s.getValue("h3d_credit_muscles"); val short = s.getValue("h3d_credit_muscles_short")
            for (must in listOf("Écorché", "CC BY-SA 4.0", "BodyParts3D", "CC BY 4.0", "Z-Anatomy", "github.com/rollychop/kinetry")) {
                assertTrue("$d full credit lacks $must", full.contains(must))
            }
            for (must in listOf("Écorché", "CC BY-SA 4.0", "BodyParts3D", "Z-Anatomy")) assertTrue("$d short credit lacks $must", short.contains(must))
            assertTrue("$d: illustrative line", !s["h3d_illustrative"].isNullOrBlank())
            for (k in listOf("h3d_side_left", "h3d_side_right", "h3d_tapped", "h3d_view_muscles_main", "h3d_view_muscles_also")) {
                assertEquals("$d $k: one %1\$s", 1, Regex("%1\\\$s").findAll(s.getValue(k)).count())
            }
        }
    }

    /**
     * Credits on every path that draws the muscles: the inline panel (offer and view), the full-screen viewer, the
     * Settings → 3D view screen and the Licences screen all use the muscles' credit strings, and the full screen and
     * the inline view both show the "illustrative" line.
     */
    @Test fun everyScreenThatShowsTheMusclesCarriesTheirCredit() {
        fun src(p: String) = repoFile(p)!!.readText()
        val panel = src("feature/human3d/src/main/kotlin/app/klabs/kinetry/human3d/Human3dMuscles.kt")
        val ui = src("feature/human3d/src/main/kotlin/app/klabs/kinetry/human3d/Human3dUi.kt")
        val settings = src("feature/human3d/src/main/kotlin/app/klabs/kinetry/human3d/Human3dSettingsScreen.kt")
        val licences = src("app/src/main/java/app/klabs/kinetry/ui/Licences.kt")
        assertTrue("offer + view credit", Regex("h3d_credit_muscles_short").findAll(panel).count() >= 2)
        assertTrue("inline illustrative", panel.contains("R.string.h3d_illustrative"))
        // full screen (UI critique M4 #3, #4): MusclesFullControls, one short line "Illustrative, not measured" with
        // the credit behind its Credits tap
        val full = panel.substring(panel.indexOf("fun MusclesFullControls"))
        assertTrue("full screen uses its muscles controls", ui.contains("MusclesFullControls("))
        assertTrue("full screen credit", full.contains("h3d_credit_muscles_short"))
        assertTrue("full screen illustrative", full.contains("R.string.h3d_illustrative_short"))
        assertTrue("Settings full credit", settings.contains("h3d_credit_muscles"))
        assertTrue("Licences: muscles row", licences.contains("muscles", ignoreCase = true) && licences.contains("CC BY-SA", ignoreCase = true))
        assertTrue("the licence text ships", repoFile("app/src/main/assets/licenses/3d-muscles-CC-BY-SA-4.0.txt")!!.length() > 10_000)
    }
}
