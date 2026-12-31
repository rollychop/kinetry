package app.klabs.kinetry.motion

import app.klabs.kinetry.core.human3d.BodyFrame
import app.klabs.kinetry.core.human3d.Human3dManifest
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.KMove
import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.human3d.Moves3d
import app.klabs.kinetry.core.human3d.Prop
import app.klabs.kinetry.core.human3d.SquatClips
import app.klabs.kinetry.core.render3d.KProp
import app.klabs.kinetry.core.render3d.PropMesh
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.system.exitProcess

/**
 * Bakes motion pack v1 (packs P2): every move the app plays (17), for both bodies at each LOD, plus our dumbbell, into
 * tools/content/moves (content-named files: `<move>-<body><lod>-<sha8>.kmove`, `dumbbell-<sha8>.kprop`) and the index
 * pieces that list them (tools/content/moves-src.json: moves, props, exercise and archetype maps, captions, credits),
 * which tools/content/build_index.py puts into the bundled index.
 *
 *     gradle -p tools/motion run --args="build/h3d-test tools/content"          # bake and write
 *     gradle -p tools/motion run --args="build/h3d-test tools/content --check"  # fail if the committed files differ
 *
 * The bodies are the published packs (tools/human3d/fetch_test_packs.sh), each checked against its pin; a move is
 * bound to its body's rig (that LOD's mesh SHA-256), so a new body mesh needs a new bake (a texture-only body
 * release such as the logo keeps them).
 */
fun main(args: Array<String>) {
    if (args.size < 2) { System.err.println("usage: bake <packs dir> <content dir> [--check]"); exitProcess(2) }
    val packs = File(args[0]); val content = File(args[1]); val check = "--check" in args
    val root = content.absoluteFile.parentFile.parentFile
    val manifest = Human3dManifest.parse(File(root, "tools/human3d/human3d-manifest.json").readText())
    val out = Bake.bake(packs, manifest)
    val dir = File(content, "moves")
    val src = File(content, "moves-src.json")
    val batchDir = File(content, "batches")
    if (check) {
        val bad = ArrayList<String>()
        for ((name, bytes) in out.files) if (!File(dir, name).isFile || !File(dir, name).readBytes().contentEquals(bytes)) bad += name
        val extra = dir.listFiles().orEmpty().map { it.name }.filter { it !in out.files }
        if (!src.isFile || src.readText() != out.src) bad += src.name
        for ((b, text) in out.batches) { val f = File(batchDir, "$b.json"); if (!f.isFile || f.readText() != text) bad += "batches/$b.json" }
        val extraBatches = batchDir.listFiles().orEmpty().map { it.name.removeSuffix(".json") }.filter { it !in out.batches }
        if (extraBatches.isNotEmpty()) bad += extraBatches.map { "batches/$it.json (not baked)" }
        if (bad.isNotEmpty() || extra.isNotEmpty()) {
            System.err.println("FAIL: the baked moves differ from the committed ones: ${bad.joinToString()}${if (extra.isNotEmpty()) " (not baked: ${extra.joinToString()})" else ""}")
            System.err.println("Bake again: gradle -p tools/motion run --args=\"build/h3d-test tools/content\"")
            exitProcess(1)
        }
        println("Baked moves are up to date (${out.files.size} files).")
    } else {
        dir.mkdirs()
        dir.listFiles().orEmpty().filter { it.name !in out.files }.forEach { it.delete() }
        for ((name, bytes) in out.files) File(dir, name).writeBytes(bytes)
        src.writeText(out.src)
        batchDir.mkdirs()
        batchDir.listFiles().orEmpty().filter { it.name.removeSuffix(".json") !in out.batches }.forEach { it.delete() }
        for ((b, text) in out.batches) File(batchDir, "$b.json").writeText(text)
        println("wrote ${out.files.size} files to $dir, ${src.name} and ${out.batches.size} batch lists")
    }
    for (l in out.report) println(l)
}

object Bake {
    /** The moves' texts (EN/HI), shown as plain text where the move plays. Kept word for word from the app's strings. */
    const val CREDIT_GAIT = "bath_gait"
    private val CREDITS = listOf(
        Triple(CREDIT_GAIT, "Walk/jog: averaged from Carter et al. 2024, Univ. of Bath data 1341, CC BY 4.0." to
            "चलना/जॉग: Carter et al. 2024, Univ. of Bath डेटा 1341 का औसत, CC BY 4.0।", "CC-BY-4.0"),
    )
    private val IN_PLACE = "Shown in place, as on a treadmill." to "एक ही जगह पर दिखाया गया है, जैसे ट्रेडमिल पर।"
    const val DUMBBELL = "dumbbell"

    class Output(val files: Map<String, ByteArray>, val src: String, val report: List<String>, val batches: Map<String, String> = emptyMap())

    /**
     * A content batch (packs P3): moves baked like motion pack v1's, listed in tools/content/batches/<name>.json instead
     * of moves-src.json, so the bundled index stays as it is; the candidate signed index (tools/content/build_index.py
     * --candidate) adds them. [captions] by move id (EN, HI), shown under the 3D view.
     */
    class Batch(val name: String, val moves: List<Move3d>, val exercises: Map<String, String>, val captions: Map<String, Pair<String, String>>)

    private val HOLD = "A held pose, shown with slow breaths." to "रुकी हुई मुद्रा, धीमी साँसों के साथ दिखाई गई है।"
    private val HOLD_SIDE = "Shown on the right side with slow breaths; repeat on the left." to
        "दाईं ओर, धीमी साँसों के साथ दिखाया गया है; फिर बाईं ओर दोहराएँ।"
    private val CAT_COW = "Inhale into cow, exhale into cat; shown slowly." to "साँस लेते हुए काउ, छोड़ते हुए कैट; धीरे-धीरे दिखाया गया है।"

    /** Every move baked: motion pack v1's, then the batches'. */
    fun allMoves(): List<Move3d> = moves().first + batches().flatMap { it.moves }

    /** The batches after motion pack v1, in order. */
    fun batches(): List<Batch> {
        val b1 = app.klabs.kinetry.core.human3d.YogaClips.ALL
        val sided = setOf("supine_twist", "tree_pose", "triangle_pose", "warrior_2")
        return listOf(
            Batch("b1", b1, b1.associate { it.id to it.id }, b1.associate { m ->
                m.id to when { m.id == "cat_cow" -> CAT_COW; m.id in sided -> HOLD_SIDE; else -> HOLD }
            }),
        )
    }

    /** Every move the app plays, in order, with the exercises and squat archetypes that play it. */
    fun moves(): Triple<List<Move3d>, Map<String, String>, Map<String, String>> {
        val ordered = ArrayList<Move3d>()
        fun add(m: Move3d) { if (ordered.none { it.id == m.id }) ordered += m }
        val ex = LinkedHashMap<String, String>()
        for (id in Moves3d.EXERCISE_IDS) { val m = Moves3d.forExercise(id, null)!!.load(); add(m); ex[id] = m.id }
        val ar = LinkedHashMap<String, String>()
        for ((a, m) in SquatClips.BY_ARCHETYPE) { add(m); ar[a] = m.id }
        return Triple(ordered, ex, ar)
    }

    fun bake(packs: File, manifest: Human3dManifest): Output {
        val files = LinkedHashMap<String, ByteArray>()
        val report = ArrayList<String>()
        val (moves, exercises, archetypes) = moves()
        val prop = dumbbell()
        val propName = "$DUMBBELL-${sha(prop).take(8)}.kprop"
        files[propName] = prop
        // every LOD of both bodies: the motion layer fits each mesh's own soles and hands, so each LOD plays its own bake
        val bodies = LinkedHashMap<String, Pair<BodyFrame, String>>()
        for (sx in listOf("f", "m")) for ((lod, pin) in manifest.bodies.getValue(sx).lods.withIndex()) {
            val bytes = File(packs, "body-$sx/${pin.file}").readBytes()
            check(sha(bytes) == pin.sha256) { "body $sx LOD$lod does not match its pin" }
            bodies[variant(sx, lod)] = BodyFrame.of(KMesh.read(bytes), sx) to pin.sha256
        }
        val entries = ArrayList<JsonElement>()
        for ((order, mv) in moves.withIndex()) {
            val perBody = LinkedHashMap<String, JsonElement>()
            for ((key, fr) in bodies) {
                val r = MoveBaker.bake(mv, fr.first, fr.second, key)
                val name = "${mv.id}-${key.replace("_lod", "")}-${sha(r.bytes).take(8)}.kmove"
                files[name] = r.bytes
                perBody[key] = obj("file" to str(name), "bytes" to num(r.bytes.size), "sha256" to str(sha(r.bytes)), "rig" to str(fr.second))
                report += "%-20s %-6s %6d B  %4d cp  max %.4f deg  %.4f mm".format(mv.id, key, r.bytes.size, r.controlPoints, r.maxRotDeg, r.maxPosM * 1000) +
                    MoveBaker.glitchReport(mv, fr.first).let { if (it.isEmpty()) "" else "  solver glitch bridged: ${it.joinToString()}" }
            }
            val gait = mv.credit != null
            entries += obj(
                "id" to str(mv.id), "format" to num(KMove.FORMAT), "minApp" to num(1), "order" to num(order),
                "files" to JsonObject(perBody),
                "props" to JsonArray(if (mv.prop != Prop.NONE) listOf(str(DUMBBELL)) else emptyList()),
                "caption" to (if (gait) text(IN_PLACE) else JsonNull),
                "credit" to (if (gait) str(CREDIT_GAIT) else JsonNull),
            )
        }
        val src = obj(
            "props" to JsonArray(listOf(obj("id" to str(DUMBBELL), "format" to num(KProp.FORMAT), "kind" to str("rigid"),
                "file" to str(propName), "bytes" to num(prop.size), "sha256" to str(sha(prop))))),
            "moves" to JsonArray(entries),
            "exercises" to JsonObject(exercises.mapValues { obj("move" to str(it.value)) }),
            "archetypes" to JsonObject(archetypes.mapValues { obj("move" to str(it.value)) }),
            "credits" to JsonArray(CREDITS.map { (id, t, lic) -> JsonObject(text(t) + mapOf("id" to str(id), "licence" to str(lic))) }),
        )
        // the batches: same files, own lists; their order continues after every move before them
        val batchText = LinkedHashMap<String, String>()
        var next = moves.size
        val seen = moves.map { it.id }.toMutableSet()
        for (b in batches()) {
            val list = ArrayList<JsonElement>()
            for (mv in b.moves) {
                check(seen.add(mv.id)) { "move ${mv.id} baked twice" }
                val perBody = LinkedHashMap<String, JsonElement>()
                for ((key, fr) in bodies) {
                    val r = MoveBaker.bake(mv, fr.first, fr.second, key)
                    val name = "${mv.id}-${key.replace("_lod", "")}-${sha(r.bytes).take(8)}.kmove"
                    files[name] = r.bytes
                    perBody[key] = obj("file" to str(name), "bytes" to num(r.bytes.size), "sha256" to str(sha(r.bytes)), "rig" to str(fr.second))
                    report += "%-20s %-6s %6d B  %4d cp  max %.4f deg  %.4f mm".format(mv.id, key, r.bytes.size, r.controlPoints, r.maxRotDeg, r.maxPosM * 1000) +
                        MoveBaker.glitchReport(mv, fr.first).let { if (it.isEmpty()) "" else "  solver glitch bridged: ${it.joinToString()}" }
                }
                list += obj(
                    "id" to str(mv.id), "format" to num(KMove.FORMAT), "minApp" to num(1), "order" to num(next++),
                    "files" to JsonObject(perBody), "props" to JsonArray(emptyList()),
                    "caption" to (b.captions[mv.id]?.let { text(it) } ?: JsonNull), "credit" to JsonNull,
                )
            }
            val bsrc = obj(
                "props" to JsonArray(emptyList()), "moves" to JsonArray(list),
                "exercises" to JsonObject(b.exercises.mapValues { obj("move" to str(it.value)) }),
                "archetypes" to JsonObject(emptyMap()), "credits" to JsonArray(emptyList()),
            )
            batchText[b.name] = PRETTY.encodeToString(JsonElement.serializer(), sortKeys(bsrc)) + "\n"
        }
        report += "total ${files.values.sumOf { it.size }} B in ${files.size} files"
        return Output(files, PRETTY.encodeToString(JsonElement.serializer(), sortKeys(src)) + "\n", report, batchText)
    }

    /** Our dumbbell ([PropMesh]) as a .kprop: the steel handle first, then the rubber heads. */
    fun dumbbell(): ByteArray {
        val m = PropMesh.dumbbell()
        val nv = m.vertices.size / 6; val ni = m.indices.size
        val b = ByteBuffer.allocate(64 + 4 * m.vertices.size + 2 * ni).order(ByteOrder.LITTLE_ENDIAN)
        b.put("KPRP".toByteArray(Charsets.ISO_8859_1)); b.putShort(KProp.FORMAT.toShort()); b.putFloat(PropMesh.REACH.toFloat())
        b.putInt(nv); b.putInt(ni)
        b.put(2); b.put(KProp.Material.STEEL.ordinal.toByte()); b.putInt(m.handleIndexCount)
        b.put(KProp.Material.RUBBER.ordinal.toByte()); b.putInt(ni - m.handleIndexCount)
        for (f in m.vertices) b.putFloat(f)
        for (i in m.indices) b.putShort(i)
        b.put("KEND".toByteArray(Charsets.ISO_8859_1))
        return ByteArray(b.position()).also { b.flip(); b.get(it) }
    }

    /** The index key of a body's LOD: "f", "m" for LOD0 (as plan §4), "f_lod1" ... for the others. */
    fun variant(sex: String, lod: Int) = if (lod == 0) sex else "${sex}_lod$lod"

    fun sha(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private val PRETTY = Json { prettyPrint = true }
    private fun str(s: String) = JsonPrimitive(s)
    private fun num(n: Number) = JsonPrimitive(n)
    private fun obj(vararg p: Pair<String, JsonElement>) = JsonObject(linkedMapOf(*p))
    private fun text(t: Pair<String, String>) = obj("en" to str(t.first), "hi" to str(t.second))
    private fun sortKeys(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.toSortedMap().mapValues { sortKeys(it.value) }.let { LinkedHashMap(it) })
        is JsonArray -> JsonArray(e.map { sortKeys(it) })
        else -> e
    }
}
