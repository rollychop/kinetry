package app.klabs.kinetry.core.packs

import app.klabs.kinetry.core.human3d.Human3dManifest
import app.klabs.kinetry.core.human3d.Human3dPackException
import app.klabs.kinetry.core.human3d.KMove
import app.klabs.kinetry.core.human3d.MusclesManifest
import app.klabs.kinetry.core.render3d.KProp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer

/**
 * The readers this build has, per kind of content (plan §2 "Format versions"). An index entry whose `format` isn't
 * here, or whose `minApp` is above this build's versionCode, is ignored: the exercise keeps its drawing and the
 * bundled content stays. This build reads body packs v1-v7, muscles v1, and (packs P2) baked moves ([KMove] format 1)
 * and prop meshes ([KProp] format 1). Apps from before P2 (release-21, 22) read no moves or props and ignore them.
 */
class ContentFormats(val human3d: Set<Int>, val muscles: Set<Int>, val moves: Set<Int>, val props: Set<Int>) {
    companion object {
        val APP = ContentFormats(Human3dManifest.VERSIONS, setOf(1), moves = setOf(KMove.FORMAT), props = setOf(KProp.FORMAT))
    }
}

/**
 * One verified content index payload, schema 1 (plan §4): the body packs, muscles packs, prop meshes and move files
 * the 3D view can use, each pinned by size and SHA-256, plus the exercise -> move and archetype -> move maps, captions
 * and credits. Everything here is data: numbers, plain names, hashes and plain text. No URL is read from it
 * ([ContentUrls] builds them), no text is markup.
 *
 * Only what this build can use is kept: the highest [ContentFormats]-supported entry per id, `minApp` at or under
 * ours; [ignored] counts the rest. Any entry this build can read that fails a check rejects the whole index.
 */
class ContentIndex private constructor(
    val seq: Long,
    val channel: String,
    val published: String?,
    val payloadSha256: String,
    val human3d: Human3dManifest?,
    val muscles: MusclesManifest?,
    val props: Map<String, Prop>,
    val moves: Map<String, Move>,
    /** Exercise id -> move id, only for moves in [moves]. */
    val exercises: Map<String, String>,
    /** Squat archetype -> move id, only for moves in [moves]. */
    val archetypes: Map<String, String>,
    val credits: Map<String, Credit>,
    val ignored: Int,
) {
    class Text(val en: String, val hi: String)
    class Credit(val id: String, val text: Text, val licence: String)
    class Prop(val id: String, val format: Int, val kind: String, val file: String, val bytes: Long, val sha256: String, val url: String)
    /**
     * One baked file of a move: for body [sex] at [lod] (index key "f", "m" for LOD0, "f_lod1" ... for the others),
     * bound to that LOD's mesh ([rig] = its .kmesh SHA-256, as the body section pins it).
     */
    class MoveFile(val sex: String, val lod: Int, val file: String, val bytes: Long, val sha256: String, val rig: String, val url: String)
    class Move(
        val id: String, val format: Int, val order: Int, val files: Map<String, MoveFile>, val props: List<String>,
        val caption: Text?, val credit: String?, val musclesMain: List<String>, val musclesAlso: List<String>,
    )

    /**
     * What [exerciseId] plays in 3D (its id first, then the squat family by [archetype]), or null (the drawing stays).
     * Cheap: index lookups only; the baked file is read when the view opens.
     */
    fun moveFor(exerciseId: String?, archetype: String?): MoveRef? {
        val id = exerciseId?.let { exercises[it] } ?: archetype?.let { archetypes[it] } ?: return null
        val m = moves[id] ?: return null
        return MoveRef(m.id, m.props, m.caption, m.credit?.let { credits[it] })
    }

    /** A move as the 3D view shows it before its file is read: id, held props, caption and credit (plain text). */
    class MoveRef(val id: String, val props: List<String>, val caption: Text?, val credit: Credit?)

    companion object {
        const val SCHEMA = 1
        val CHANNELS = setOf("stable", "beta")
        const val MAX_MOVE_FILE = KMove.MAX_FILE.toLong()
        const val MAX_PROP_FILE = KProp.MAX_FILE.toLong()
        const val MAX_TEXT = 160
        const val MAX_CREDIT = 400
        const val MAX_BODY_CREDITS = 16
        private const val MAX_SEQ = 1L shl 53
        private val ID = Regex("[a-z][a-z0-9_]{0,47}")
        private val GROUP = Regex("[a-z][a-z0-9_]{0,31}")
        private val HEX = Regex("[0-9a-f]{64}")
        private val LICENCE = Regex("[A-Za-z0-9.+-]{1,40}")
        private val STAMP = Regex("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ")
        /** A move file's body key: the body, then its LOD when not 0. */
        private val VARIANT = Regex("([fm])(?:_lod([1-9]))?")

        /** The index key of body [sex] at [lod]. */
        fun variant(sex: String, lod: Int): String = if (lod == 0) sex else "${sex}_lod$lod"

        /**
         * Parses verified payload bytes (from [ContentEnvelope.open], or the APK's own bundled payload, which the
         * APK signature already covers). [appVersion] is this build's versionCode.
         */
        fun parse(payload: ByteArray, appVersion: Long, formats: ContentFormats = ContentFormats.APP): ContentIndex {
            if (payload.isEmpty() || payload.size > ContentEnvelope.MAX_PAYLOAD) fail("payload size ${payload.size}")
            val text = ContentEnvelope.utf8(payload) ?: fail("payload is not UTF-8")
            val root = try {
                Json.parseToJsonElement(text) as? JsonObject
            } catch (e: Exception) {
                null
            } catch (e: StackOverflowError) {
                null
            } ?: fail("payload is not a JSON object")
            return Parser(root, appVersion, formats).run(Human3dManifest.sha256Hex(payload))
        }

        /**
         * The address-free text checks for anything the app shows (plan §4): NFC, 1..[max] characters, Latin,
         * Devanagari, digits and common punctuation only; no control, format or bidi-override characters.
         */
        fun isPlainText(s: String, max: Int = MAX_TEXT): Boolean {
            if (s.isEmpty() || s.length > max || s.isBlank()) return false
            if (!Normalizer.isNormalized(s, Normalizer.Form.NFC)) return false
            return s.all { c ->
                val x = c.code
                x in 0x20..0x7E || x in 0xA0..0x17F && x != 0xAD || x in 0x900..0x97F || x == 0x200C || x == 0x200D ||
                    x in 0x2010..0x2027 || x == 0x2032 || x == 0x2033 || x == 0x20B9 || x == 0x2122
            }
        }

        private fun fail(msg: String): Nothing = throw ContentIndexException(msg)
    }

    private class Parser(val root: JsonObject, val appVersion: Long, val formats: ContentFormats) {
        var ignored = 0

        fun run(sha: String): ContentIndex {
            if (root.int("schema") != SCHEMA) fail("schema ${root["schema"].toString().take(8)}")
            val seq = root.long("seq")
            if (seq !in 1..MAX_SEQ) fail("seq $seq")
            val channel = root.str("channel")
            if (channel !in CHANNELS) fail("channel ${channel.take(16)}")
            if (root.str("repo") != ContentUrls.REPO) fail("repo")
            val published = root["published"]?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: fail("published") }
            if (published != null && !STAMP.matches(published)) fail("published")
            val h3d = pick(root.arr("human3d", 16), formats.human3d, ::human3d)
            val human3d = h3d?.first
            val muscles = pick(root.arr("muscles", 16), formats.muscles, ::muscles)
            val credits = credits(root.optArr("credits", 64))
            val rawProps = root.optArr("props", 64)
            val propIds = rawProps.map { idOf(it.asObj("prop")) }.toSet()
            val props = byId(rawProps, formats.props, "prop") { o, f -> prop(o, f) }
            val rawMoves = root.optArr("moves", 2000)
            val moveIds = rawMoves.map { idOf(it.asObj("move")) }.toSet()
            val moves = byId(rawMoves, formats.moves, "move") { o, f -> move(o, f, propIds, credits.keys, h3d?.second.orEmpty()) }
                .filterValues { m -> (m.files.isNotEmpty() && m.props.all { it in props }).also { if (!it) ignored++ } }
            val exercises = idMap(root.optObj("exercises"), moveIds, moves.keys, 4000)
            val archetypes = idMap(root.optObj("archetypes"), moveIds, moves.keys, 64)
            return ContentIndex(seq, channel, published, sha, human3d, muscles, props, moves, exercises, archetypes, credits, ignored)
        }

        /** The section of the highest supported format with minApp <= ours (null when none). */
        fun <T> pick(list: List<JsonElement>, supported: Set<Int>, read: (JsonObject, Int) -> T): T? {
            var best: Pair<Int, T>? = null
            val seen = HashSet<Int>()
            for (e in list) {
                val o = e.asObj("section")
                val f = o.int("format")
                // wherever it stands, and whether this build reads it or not (as [byId] does)
                if (!seen.add(f)) fail("format $f listed twice")
                if (f !in supported || o.long("minApp", 1) > appVersion) { ignored++; continue }
                val v = read(o, f)
                if (best == null || f > best.first) best = f to v
            }
            return best?.second
        }

        /**
         * The body packs, and the rig of each body LOD ([variant] -> its .kmesh SHA-256): a baked move binds to the
         * exact mesh it was baked on.
         */
        fun human3d(o: JsonObject, format: Int): Pair<Human3dManifest, Map<String, String>> {
            val release = o.str("release")
            if (!release.startsWith("human3d-v") || !ContentUrls.isTag(release)) fail("human3d release")
            val bodies = o.obj("bodies")
            val withUrls = JsonObject(bodies.mapValues { (_, b) ->
                val bo = b.asObj("body")
                JsonObject(bo + ("zip" to fileWithUrl(bo.obj("zip"), release)))
            })
            // shown on the Licences screen: the same plain-text checks as every other text (plan §4)
            val credits = o.optArr("credits", MAX_BODY_CREDITS).map { c ->
                val t = (c as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("human3d credit is not a string")
                if (!isPlainText(t, MAX_CREDIT)) fail("human3d credit: text check")
                c
            }
            val licence = JsonObject(mapOf("credits" to JsonArray(credits)))
            val composed = JsonObject(mapOf(
                "human3dVersion" to JsonPrimitive(format), "pinned" to JsonPrimitive(true), "release" to JsonPrimitive(release),
                "bodies" to withUrls, "probe" to fileWithUrl(o.obj("probe"), release), "licence" to licence,
            ))
            val m = try {
                Human3dManifest.parse(composed.toString())
            } catch (e: Human3dPackException) {
                fail(e.message ?: "human3d")
            }
            val rigs = LinkedHashMap<String, String>()
            for ((sex, b) in m.bodies) for ((lod, l) in b.lods.withIndex()) rigs[variant(sex, lod)] = l.sha256
            return m to rigs
        }

        fun muscles(o: JsonObject, @Suppress("UNUSED_PARAMETER") format: Int): MusclesManifest {
            val release = o.str("release")
            if (!release.startsWith("muscles3d-v") || !ContentUrls.isTag(release)) fail("muscles release")
            val bodies = JsonObject(o.obj("bodies").mapValues { (_, b) ->
                val bo = b.asObj("muscles body")
                JsonObject(bo + ("zip" to fileWithUrl(bo.obj("zip"), release)))
            })
            val composed = JsonObject(mapOf("release" to JsonPrimitive(release), "gate_ok" to JsonPrimitive(true), "bodies" to bodies))
            return try {
                MusclesManifest.parse(composed.toString())
            } catch (e: Human3dPackException) {
                fail(e.message ?: "muscles")
            }
        }

        /** A file object with the one URL the app builds for it (any "urls" in the index is replaced, never read). */
        fun fileWithUrl(f: JsonObject, release: String): JsonObject {
            val name = f.str("file")
            return JsonObject(f + ("urls" to JsonArray(listOf(JsonPrimitive(ContentUrls.asset(release, name))))))
        }

        fun credits(list: List<JsonElement>): Map<String, Credit> {
            val out = LinkedHashMap<String, Credit>()
            for (e in list) {
                val o = e.asObj("credit")
                val id = idOf(o)
                if (id in out) fail("credit $id twice")
                val t = text(o, "credit $id", MAX_CREDIT)
                val lic = o.str("licence")
                if (!LICENCE.matches(lic)) fail("credit $id licence")
                out[id] = Credit(id, t, lic)
            }
            return out
        }

        fun text(o: JsonObject, what: String, max: Int = MAX_TEXT): Text {
            val en = o.str("en"); val hi = o.str("hi")
            if (!isPlainText(en, max) || !isPlainText(hi, max)) fail("$what: text check")
            return Text(en, hi)
        }

        /** Entries by id: the highest supported format per id (minApp <= ours), the rest counted as ignored. */
        fun <T> byId(list: List<JsonElement>, supported: Set<Int>, what: String, read: (JsonObject, Int) -> T): Map<String, T> {
            val best = LinkedHashMap<String, Pair<Int, T>>()
            val seen = HashSet<Pair<String, Int>>()
            for (e in list) {
                val o = e.asObj(what)
                val id = idOf(o)
                val f = o.int("format")
                if (!seen.add(id to f)) fail("$what $id format $f listed twice")
                if (f !in supported || o.long("minApp", 1) > appVersion) { ignored++; continue }
                val v = read(o, f)
                val have = best[id]
                if (have == null || f > have.first) { if (have != null) ignored++; best[id] = f to v } else ignored++
            }
            return best.mapValues { it.value.second }
        }

        /** The release an entry's move or prop files are on: its `release` (a content-files tag), else the first one. */
        fun filesRelease(o: JsonObject, what: String): String {
            val r = o["release"]?.takeIf { it !is JsonNull } ?: return ContentUrls.FILES_TAG
            val s = (r as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("$what release")
            if (!ContentUrls.isFilesTag(s)) fail("$what release")
            return s
        }

        fun prop(o: JsonObject, format: Int): Prop {
            val id = idOf(o)
            val kind = o.str("kind")
            if (kind != "rigid") fail("prop $id kind")
            val file = o.str("file")
            if (!file.endsWith(".kprop")) fail("prop $id file")
            val bytes = o.long("bytes")
            if (bytes !in 1..MAX_PROP_FILE) fail("prop $id bytes")
            val sha = hex(o, "sha256", "prop $id")
            return Prop(id, format, kind, file, bytes, sha, ContentUrls.asset(filesRelease(o, "prop $id"), file))
        }

        fun move(o: JsonObject, format: Int, propIds: Set<String>, creditIds: Set<String>, rigs: Map<String, String>): Move {
            val id = idOf(o)
            val order = o.int("order")
            if (order !in 0..100_000) fail("move $id order")
            val release = filesRelease(o, "move $id")
            val files = LinkedHashMap<String, MoveFile>()
            val all = o.obj("files")
            if (all.size > 8) fail("move $id: files")
            for ((key, v) in all) {
                val vm = VARIANT.matchEntire(key) ?: fail("move $id body ${key.take(12)}")
                val f = v.asObj("move file")
                val name = f.str("file")
                if (!name.endsWith(".kmove")) fail("move $id file")
                val bytes = f.long("bytes")
                if (bytes !in 1..MAX_MOVE_FILE) fail("move $id bytes")
                files[key] = MoveFile(vm.groupValues[1], vm.groupValues[2].ifEmpty { "0" }.toInt(), name, bytes, hex(f, "sha256", "move $id"),
                    hex(f, "rig", "move $id"), ContentUrls.asset(release, name))
            }
            if (files.isEmpty()) fail("move $id: no files")
            val props = o.optArr("props", 4).map { p ->
                val s = (p as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("move $id prop")
                if (s !in propIds) fail("move $id: prop $s not listed")
                s
            }
            if (props.toSet().size != props.size) fail("move $id: prop twice")
            val caption = o["caption"]?.takeIf { it !is JsonNull }?.let { text(it.asObj("caption"), "move $id caption") }
            val credit = o["credit"]?.takeIf { it !is JsonNull }?.let { c ->
                val s = (c as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("move $id credit")
                if (s !in creditIds) fail("move $id: credit $s not listed")
                s
            }
            val mus = o["muscles"]?.takeIf { it !is JsonNull }?.asObj("muscles")
            fun groups(k: String): List<String> = mus?.optArr(k, 12)?.map { g ->
                val s = (g as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("move $id muscles")
                if (!GROUP.matches(s)) fail("move $id muscle group")
                s
            } ?: emptyList()
            // a file baked for another mesh than the body pack's would bend wrong: only files whose rig is that LOD's play
            val playable = files.filter { (key, f) -> rigs[key] == f.rig }
            return Move(id, format, order, playable, props, caption, credit, groups("main"), groups("also"))
        }

        fun idMap(o: JsonObject, listed: Set<String>, playable: Set<String>, max: Int): Map<String, String> {
            if (o.size > max) fail("map over $max entries")
            val out = LinkedHashMap<String, String>()
            for ((k, v) in o) {
                if (!ID.matches(k)) fail("map key ${k.take(40)}")
                val m = v.asObj("map entry").str("move")
                if (m !in listed) fail("map $k: move $m not listed")
                if (m in playable) out[k] = m
            }
            return out
        }

        fun idOf(o: JsonObject): String = o.str("id").also { if (!ID.matches(it)) fail("id ${it.take(40)}") }

        fun hex(o: JsonObject, k: String, what: String): String = o.str(k).also { if (!HEX.matches(it)) fail("$what: $k") }
    }
}

private fun fail(msg: String): Nothing = throw ContentIndexException(msg)

private fun JsonElement.asObj(what: String): JsonObject = this as? JsonObject ?: fail("$what is not an object")

private fun JsonObject.obj(k: String): JsonObject = this[k] as? JsonObject ?: fail("$k is not an object")

private fun JsonObject.optObj(k: String): JsonObject = when (val v = this[k]) {
    null, is JsonNull -> JsonObject(emptyMap())
    is JsonObject -> v
    else -> fail("$k is not an object")
}

private fun JsonObject.arr(k: String, max: Int): List<JsonElement> {
    val a = this[k] as? JsonArray ?: fail("$k is not a list")
    if (a.size > max) fail("$k over $max entries")
    return a
}

private fun JsonObject.optArr(k: String, max: Int): List<JsonElement> = if (this[k] == null || this[k] is JsonNull) emptyList() else arr(k, max)

private fun JsonObject.str(k: String): String {
    val p = this[k] as? JsonPrimitive ?: fail("no $k")
    if (!p.isString) fail("$k is not a string")
    return p.content
}

private fun JsonObject.long(k: String, default: Long? = null): Long {
    val v = this[k] ?: return default ?: fail("no $k")
    val p = v as? JsonPrimitive ?: fail("$k is not a number")
    if (p.isString) fail("$k is not a number")
    return p.content.toLongOrNull() ?: fail("$k is not a whole number")
}

private fun JsonObject.int(k: String): Int {
    val l = long(k)
    if (l !in Int.MIN_VALUE..Int.MAX_VALUE) fail("$k out of range")
    return l.toInt()
}
