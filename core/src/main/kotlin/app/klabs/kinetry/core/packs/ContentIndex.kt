package app.klabs.kinetry.core.packs

import app.klabs.kinetry.core.human3d.Human3dManifest
import app.klabs.kinetry.core.human3d.Human3dPackException
import app.klabs.kinetry.core.human3d.MusclesManifest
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
 * bundled content stays. P0 reads body packs v1-v5 and muscles v1; move and prop readers come with P2, so every
 * move and prop in an index is ignored by this build.
 */
class ContentFormats(val human3d: Set<Int>, val muscles: Set<Int>, val moves: Set<Int>, val props: Set<Int>) {
    companion object {
        val APP = ContentFormats(Human3dManifest.VERSIONS, setOf(1), moves = emptySet(), props = emptySet())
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
    class MoveFile(val file: String, val bytes: Long, val sha256: String, val rig: String, val url: String)
    class Move(
        val id: String, val format: Int, val order: Int, val files: Map<String, MoveFile>, val props: List<String>,
        val caption: Text?, val credit: String?, val musclesMain: List<String>, val musclesAlso: List<String>,
    )

    companion object {
        const val SCHEMA = 1
        val CHANNELS = setOf("stable", "beta")
        const val MAX_MOVE_FILE = 64L * 1024
        const val MAX_PROP_FILE = 512L * 1024
        const val MAX_TEXT = 160
        const val MAX_CREDIT = 400
        const val MAX_BODY_CREDITS = 16
        private const val MAX_SEQ = 1L shl 53
        private val ID = Regex("[a-z][a-z0-9_]{0,47}")
        private val GROUP = Regex("[a-z][a-z0-9_]{0,31}")
        private val HEX = Regex("[0-9a-f]{64}")
        private val LICENCE = Regex("[A-Za-z0-9.+-]{1,40}")
        private val STAMP = Regex("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ")
        private val SEXES = setOf("f", "m")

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

        /** The body packs, and each body's rig hash when the section names one (moves bind to it). */
        fun human3d(o: JsonObject, format: Int): Pair<Human3dManifest, Map<String, String>> {
            val release = o.str("release")
            if (!release.startsWith("human3d-v") || !ContentUrls.isTag(release)) fail("human3d release")
            val bodies = o.obj("bodies")
            val rigs = LinkedHashMap<String, String>()
            val withUrls = JsonObject(bodies.mapValues { (sex, b) ->
                val bo = b.asObj("body")
                if (bo["rig"] != null) rigs[sex] = hex(bo, "rig", "body $sex")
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
            return try {
                Human3dManifest.parse(composed.toString()) to rigs
            } catch (e: Human3dPackException) {
                fail(e.message ?: "human3d")
            }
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

        fun prop(o: JsonObject, format: Int): Prop {
            val id = idOf(o)
            val kind = o.str("kind")
            if (kind != "rigid") fail("prop $id kind")
            val file = o.str("file")
            if (!file.endsWith(".kprop")) fail("prop $id file")
            val bytes = o.long("bytes")
            if (bytes !in 1..MAX_PROP_FILE) fail("prop $id bytes")
            val sha = hex(o, "sha256", "prop $id")
            return Prop(id, format, kind, file, bytes, sha, ContentUrls.asset(ContentUrls.FILES_TAG, file))
        }

        fun move(o: JsonObject, format: Int, propIds: Set<String>, creditIds: Set<String>, rigs: Map<String, String>): Move {
            val id = idOf(o)
            val order = o.int("order")
            if (order !in 0..100_000) fail("move $id order")
            val files = LinkedHashMap<String, MoveFile>()
            for ((sex, v) in o.obj("files")) {
                if (sex !in SEXES) fail("move $id body $sex")
                val f = v.asObj("move file")
                val name = f.str("file")
                if (!name.endsWith(".kmove")) fail("move $id file")
                val bytes = f.long("bytes")
                if (bytes !in 1..MAX_MOVE_FILE) fail("move $id bytes")
                files[sex] = MoveFile(name, bytes, hex(f, "sha256", "move $id"), hex(f, "rig", "move $id"),
                    ContentUrls.asset(ContentUrls.FILES_TAG, name))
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
            // a file baked for another rig than the body pack's would bend wrong: only files whose rig is the body's play
            val playable = files.filter { (sex, f) -> rigs[sex] == f.rig }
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
