package app.klabs.kinetry.core.human3d

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Every baked move the pre-publish gates check (packs P3): motion pack v1's (tools/content/moves-src.json, the bundled
 * index's: [TestMoves]) and every content batch's (tools/content/batches/<b>.json, the candidate signed index's).
 */
object GateMoves {
    private val batchDir = File(TestMoves.root, "tools/content/batches")
    private val batches: List<JsonObject> by lazy {
        batchDir.listFiles().orEmpty().filter { it.name.endsWith(".json") }.sortedBy { it.name }
            .map { Json.parseToJsonElement(it.readText()).jsonObject }
    }
    private val batchMoves: Map<String, JsonObject> by lazy {
        batches.flatMap { b -> b["moves"]!!.jsonArray.map { it.jsonObject } }.associateBy { it["id"]!!.jsonPrimitive.content }
    }

    /** The batch moves' ids, in their order. */
    val batchIds: List<String> by lazy { batchMoves.keys.toList() }

    /** Every move id: motion pack v1's, then the batches'. */
    val ids: List<String> by lazy { TestMoves.ids + batchIds }

    /** Exercise id -> move id of the batches. */
    val batchExercises: Map<String, String> by lazy {
        batches.flatMap { b -> b["exercises"]!!.jsonObject.entries.map { it.key to it.value.jsonObject["move"]!!.jsonPrimitive.content } }.toMap()
    }

    fun file(id: String, sex: String, lod: Int = 0): File {
        val m = batchMoves[id] ?: return TestMoves.file(id, sex, lod)
        return File(TestMoves.dir, m["files"]!!.jsonObject[TestMoves.key(sex, lod)]!!.jsonObject["file"]!!.jsonPrimitive.content)
    }

    private val cache = HashMap<String, BakedMove>()

    fun load(id: String, sex: String = "f", lod: Int = 0): BakedMove =
        if (id !in batchMoves) TestMoves.load(id, sex, lod)
        else synchronized(cache) { cache.getOrPut("$id-$sex$lod") { KMove.read(file(id, sex, lod).readBytes(), id) } }
}
