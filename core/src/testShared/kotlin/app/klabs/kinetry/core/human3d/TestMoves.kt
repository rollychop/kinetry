package app.klabs.kinetry.core.human3d

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * The baked moves (motion pack v1, packs P2) as committed in tools/content/moves and listed in
 * tools/content/moves-src.json: what the app downloads and plays. Tests read them here, no network.
 */
object TestMoves {
    val root = File(System.getProperty("kinetry.root") ?: ".").absoluteFile
    val dir = File(root, "tools/content/moves")
    private val src: JsonObject by lazy { Json.parseToJsonElement(File(root, "tools/content/moves-src.json").readText()).jsonObject }

    /** Move ids in the pack's order. */
    val ids: List<String> by lazy { src["moves"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content } }

    /** Exercise id -> move id, and squat archetype -> move id. */
    val exercises: Map<String, String> by lazy { src["exercises"]!!.jsonObject.mapValues { it.value.jsonObject["move"]!!.jsonPrimitive.content } }
    val archetypes: Map<String, String> by lazy { src["archetypes"]!!.jsonObject.mapValues { it.value.jsonObject["move"]!!.jsonPrimitive.content } }

    /** The index key of a body's LOD ("f", "m" for LOD0, "f_lod1" ...). */
    fun key(sex: String, lod: Int) = if (lod == 0) sex else "${sex}_lod$lod"

    fun file(id: String, sex: String, lod: Int = 0): File {
        val m = src["moves"]!!.jsonArray.map { it.jsonObject }.first { it["id"]!!.jsonPrimitive.content == id }
        return File(dir, m["files"]!!.jsonObject[key(sex, lod)]!!.jsonObject["file"]!!.jsonPrimitive.content)
    }

    private val cache = HashMap<String, BakedMove>()

    /** The baked [id] for body [sex] ("f" or "m") at [lod]. */
    fun load(id: String, sex: String = "f", lod: Int = 0): BakedMove =
        synchronized(cache) { cache.getOrPut("$id-$sex$lod") { KMove.read(file(id, sex, lod).readBytes(), id) } }

    /** Every baked move for [sex] at [lod]. */
    fun all(sex: String = "f", lod: Int = 0): List<BakedMove> = ids.map { load(it, sex, lod) }

    /** The bodyweight squat (the M2 clip most viewer tests play). */
    val SQUAT: BakedMove get() = load("squat", "f")

    /** Our dumbbell's mesh. */
    fun propFile(): File = File(dir, src["props"]!!.jsonArray[0].jsonObject["file"]!!.jsonPrimitive.content)
}
