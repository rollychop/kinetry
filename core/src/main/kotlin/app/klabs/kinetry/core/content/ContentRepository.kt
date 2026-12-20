package app.klabs.kinetry.core.content

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.GlyphPose
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The shipped content files' text (`assets/content/exercises.json` and `programs.json`). */
data class ContentSource(val exercisesJson: String, val programsJson: String)

/**
 * Optional per-language text (`assets/content/<lang>/exercises.json`, `programs.json`).
 * Either file may be missing. See docs/content.md for the format.
 */
data class ContentOverride(val exercisesJson: String? = null, val programsJson: String? = null)

/** Thrown when the content files are malformed or inconsistent. */
class ContentException(message: String) : RuntimeException(message)

/**
 * Read-only access to the exercise library and built-in plans.
 *
 * Create with [load]; the app reads the asset files and passes their text in, so this class
 * has no Android dependency. All lookups are in memory.
 */
class ContentRepository private constructor(
    /** All exercises, in file order (strength, cardio, yoga, mobility). */
    val exercises: List<Exercise>,
    /** All built-in plans, in file order. */
    val programs: List<Program>,
    /**
     * Problems with the per-language override that were skipped (English kept), for logging.
     * Empty when there was no override or it was fine.
     */
    val warnings: List<String> = emptyList(),
) {
    private val exerciseById = exercises.associateBy { it.id }
    private val programById = programs.associateBy { it.id }
    private val index = exercises.map { SearchIndex.Entry(it) }

    /** The exercise with this id, or null. */
    fun exercise(id: String): Exercise? = exerciseById[id]

    /** The plan with this id, or null. */
    fun program(id: String): Program? = programById[id]

    /** Exercises with a camera coach, in file order. */
    fun cameraExercises(): List<Exercise> = exercises.filter { it.hasCamera }

    /** Plans that include [discipline]. */
    fun programsFor(discipline: Discipline): List<Program> = programs.filter { discipline in it.disciplines }

    /** The exercises a plan uses, each once, in first-use order. Unknown ids are skipped. */
    fun exercisesIn(program: Program): List<Exercise> =
        program.days.flatMap { d -> d.items.map { it.exerciseId } }.distinct().mapNotNull(::exercise)

    /** Exercises that pass [filter], in file order. */
    fun filter(filter: ContentFilter): List<Exercise> = exercises.filter(filter::matches)

    /**
     * Searches name, Sanskrit name, muscles, body regions and equipment, ignoring case,
     * accents and punctuation. Every word of [query] must match the start of a word
     * (so `war 2` finds Warrior II only if "2" appears; `warr` finds all warriors).
     * Results are ranked: name matches first, then Sanskrit, then muscles/equipment; ties keep file order.
     * A blank query returns [filter]'s results in file order.
     */
    fun search(query: String, filter: ContentFilter = ContentFilter()): List<Exercise> {
        val tokens = SearchIndex.normalize(query).split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return filter(filter)
        return index.asSequence()
            .filter { filter.matches(it.exercise) }
            .mapNotNull { e -> e.score(tokens)?.let { e.exercise to it } }
            .sortedByDescending { it.second }
            .map { it.first }
            .toList()
    }

    companion object {
        internal val json = Json { ignoreUnknownKeys = true }

        /** Text fields an override may replace on an exercise. */
        val EXERCISE_TEXT_FIELDS = setOf("name", "sanskrit", "steps", "cues", "mistakes", "modifications", "safety", "breath")

        /** Text fields an override may replace on a plan; `dayNames` replaces day names by position. */
        val PROGRAM_TEXT_FIELDS = setOf("name", "summary", "progression", "dayNames")

        /**
         * Parses and validates the content.
         *
         * @param base the shipped English files.
         * @param override per-language text; for each object with a known `id`, only the text fields
         *   ([EXERCISE_TEXT_FIELDS], [PROGRAM_TEXT_FIELDS]) replace the base. Unknown ids and other
         *   fields are ignored, so a partial translation falls back to English. A malformed override
         *   (bad JSON, a field of the wrong type, or text that fails validation) never stops the
         *   app: the bad field, object or file is skipped, English is kept, and the problem is listed
         *   in [warnings] (and passed to [onWarning]).
         * @throws ContentException if the base files can't be parsed or fail [validate].
         */
        fun load(base: ContentSource, override: ContentOverride? = null, onWarning: (String) -> Unit = {}): ContentRepository {
            val warnings = mutableListOf<String>()
            fun warn(w: String) { warnings += w; onWarning(w) }
            val exTree = parse(base.exercisesJson, "exercises")
            val prTree = parse(base.programsJson, "programs")
            if (override == null) return build(exTree, prTree, warnings)
            val exMerged = exTree.toMutableMap()
            val prMerged = prTree.toMutableMap()
            override.exercisesJson?.let { text ->
                runCatching { parse(text, "exercises") }
                    .onSuccess { mergeExerciseText(exMerged, it, ::warn) }
                    .onFailure { warn("exercise translation skipped: ${it.message}") }
            }
            override.programsJson?.let { text ->
                runCatching { parse(text, "programs") }
                    .onSuccess { mergeProgramText(prMerged, it, ::warn) }
                    .onFailure { warn("plan translation skipped: ${it.message}") }
            }
            return try {
                build(exMerged, prMerged, warnings)
            } catch (e: ContentException) {
                warn("translation skipped: ${e.message}")
                build(exTree, prTree, warnings)
            }
        }

        private fun build(exTree: Map<String, JsonElement>, prTree: Map<String, JsonElement>, warnings: List<String>): ContentRepository {
            val exFile = decode<ExerciseFile>(JsonObject(exTree), "exercises.json")
            val prFile = decode<ProgramFile>(JsonObject(prTree), "programs.json")
            if (exFile.schema != CONTENT_SCHEMA || prFile.schema != CONTENT_SCHEMA) {
                throw ContentException("content schema ${exFile.schema}/${prFile.schema}, expected $CONTENT_SCHEMA")
            }
            val problems = validate(exFile.exercises, prFile.programs)
            if (problems.isNotEmpty()) throw ContentException(problems.joinToString("\n"))
            return ContentRepository(exFile.exercises, prFile.programs, warnings.toList())
        }

        private val ID = Regex("[a-z0-9_]+")

        /** Returns a list of problems (empty when the content is consistent). */
        fun validate(exercises: List<Exercise>, programs: List<Program>): List<String> {
            val problems = mutableListOf<String>()
            val ids = exercises.groupingBy { it.id }.eachCount()
            ids.filterValues { it > 1 }.keys.forEach { problems += "duplicate exercise id $it" }
            exercises.groupBy { it.name.trim().lowercase() }.filterValues { it.size > 1 }
                .forEach { (n, l) -> problems += "exercises ${l.joinToString { it.id }} share the name '$n'" }
            programs.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
                .forEach { problems += "duplicate program id $it" }
            val byId = exercises.associateBy { it.id }
            for (e in exercises) {
                if (!ID.matches(e.id)) problems += "${e.id}: bad id"
                if (e.name.isBlank()) problems += "${e.id}: no name"
                if (e.steps.isEmpty() || e.steps.any { it.isBlank() }) problems += "${e.id}: no steps"
                if (e.cues.isEmpty() || e.cues.any { it.isBlank() }) problems += "${e.id}: no cues"
                if (e.safety.isBlank()) problems += "${e.id}: no safety note"
                if (e.primaryMuscles.isEmpty()) problems += "${e.id}: no primary muscles"
                if (e.equipment.isEmpty()) problems += "${e.id}: no equipment"
                if (e.measure == Measure.TIME && (e.defaultHoldSec ?: 0) <= 0) problems += "${e.id}: no default hold"
                if (e.defaultHoldSec != null && e.defaultHoldSec <= 0) problems += "${e.id}: default hold must be positive"
                if (e.alternativeId != null && e.alternativeId !in ids) problems += "${e.id}: unknown alternative ${e.alternativeId}"
                val archetype = Archetypes.byId(e.glyph.archetype)
                if (archetype == null) {
                    problems += "${e.id}: unknown glyph archetype ${e.glyph.archetype}"
                } else {
                    for (o in e.glyph.overrides) {
                        o.angles.keys.filter { it !in GlyphPose.KEYS }
                            .forEach { problems += "${e.id}: unknown glyph angle $it" }
                        o.frames?.filter { it !in archetype.keyframes.indices }
                            ?.forEach { problems += "${e.id}: glyph frame $it out of range" }
                    }
                }
                e.camera?.let { c -> Coaches.problems(c).forEach { problems += "${e.id}: $it" } }
            }
            for (p in programs) {
                if (p.days.isEmpty()) problems += "${p.id}: no days"
                if (p.daysPerWeek !in 1..7 || p.weeks < 1) problems += "${p.id}: bad schedule"
                for (d in p.days) {
                    if ((d.fromWeek == null) != (d.toWeek == null)) problems += "${p.id}: ${d.name} has half a week range"
                    if (d.fromWeek != null && d.toWeek != null && !(1 <= d.fromWeek && d.fromWeek <= d.toWeek && d.toWeek <= p.weeks)) {
                        problems += "${p.id}: ${d.name} week range ${d.fromWeek}-${d.toWeek} outside 1-${p.weeks}"
                    }
                    if (d.items.isEmpty()) problems += "${p.id}: ${d.name} has no items"
                    for (item in d.items) {
                        val ex = byId[item.exerciseId]
                        if (ex == null) problems += "${p.id}: unknown exercise ${item.exerciseId}"
                        if ((item.reps == null) == (item.holdSec == null)) problems += "${p.id}: ${item.exerciseId} needs reps or holdSec"
                        if (item.reps != null && item.repRange == null) problems += "${p.id}: bad reps ${item.reps}"
                        if (item.holdSec != null && item.holdSec <= 0) problems += "${p.id}: ${item.exerciseId} hold must be positive"
                        if (item.holdSecMax != null && (item.holdSec == null || item.holdSecMax < item.holdSec)) {
                            problems += "${p.id}: ${item.exerciseId} hold range ${item.holdSec}-${item.holdSecMax}"
                        }
                        if (item.sets < 1) problems += "${p.id}: ${item.exerciseId} has no sets"
                        if (item.restSec < 0) problems += "${p.id}: ${item.exerciseId} has negative rest"
                        if (ex != null && item.perSide != ex.sides) {
                            problems += "${p.id}: ${item.exerciseId} perSide=${item.perSide} but the exercise sides=${ex.sides}"
                        }
                    }
                }
                for (w in 1..p.weeks) {
                    if (p.days.none { it.activeInWeek(w) }) problems += "${p.id}: no day in week $w"
                }
            }
            return problems
        }

        private fun parse(text: String, listKey: String): MutableMap<String, JsonElement> = try {
            val root = json.parseToJsonElement(text).jsonObject.toMutableMap()
            if (root[listKey] !is JsonArray) throw ContentException("missing '$listKey' array")
            root
        } catch (e: ContentException) {
            throw e
        } catch (e: Exception) {
            throw ContentException("cannot parse $listKey: ${e.message}")
        }

        private inline fun <reified T> decode(tree: JsonObject, name: String): T = try {
            json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), tree)
        } catch (e: Exception) {
            throw ContentException("cannot read $name: ${e.message}")
        }

        private fun overridesById(tree: Map<String, JsonElement>, key: String, warn: (String) -> Unit): Map<String, JsonObject> {
            val out = LinkedHashMap<String, JsonObject>()
            for (el in (tree[key] as? JsonArray).orEmpty()) {
                val o = el as? JsonObject
                val id = ((o?.get("id")) as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (o == null || id == null) { warn("translation entry without an id skipped"); continue }
                out[id] = o
            }
            return out
        }

        private fun isText(el: JsonElement?) = el is JsonPrimitive && el.isString && el.content.isNotBlank()
        private fun isTextList(el: JsonElement?) = el is JsonArray && el.isNotEmpty() && el.all(::isText)

        /** The override's text fields with the right shape; others are reported and skipped. */
        private fun textFields(id: String, o: JsonObject, allowed: Set<String>, lists: Set<String>, nullable: Set<String>, warn: (String) -> Unit): Map<String, JsonElement> {
            val out = LinkedHashMap<String, JsonElement>()
            for ((k, v) in o) {
                if (k !in allowed) continue
                val ok = when {
                    k in lists -> isTextList(v) || (v is JsonArray && v.isEmpty() && k !in REQUIRED_LISTS)
                    k in nullable && v is JsonNull -> true
                    else -> isText(v)
                }
                if (ok) out[k] = v else warn("translation of $id: field '$k' has the wrong form, kept English")
            }
            return out
        }

        private val EXERCISE_LISTS = setOf("steps", "cues", "mistakes", "modifications")
        private val REQUIRED_LISTS = setOf("steps", "cues")
        private val EXERCISE_NULLABLE = setOf("sanskrit", "breath")

        private fun mergeExerciseText(base: MutableMap<String, JsonElement>, over: Map<String, JsonElement>, warn: (String) -> Unit) {
            val byId = overridesById(over, "exercises", warn)
            base["exercises"] = JsonArray(base.getValue("exercises").jsonArray.map { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content ?: return@map el
                val o = byId[id] ?: return@map el
                JsonObject(obj + textFields(id, o, EXERCISE_TEXT_FIELDS, EXERCISE_LISTS, EXERCISE_NULLABLE, warn))
            })
        }

        private fun mergeProgramText(base: MutableMap<String, JsonElement>, over: Map<String, JsonElement>, warn: (String) -> Unit) {
            val byId = overridesById(over, "programs", warn)
            base["programs"] = JsonArray(base.getValue("programs").jsonArray.map { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content ?: return@map el
                val o = byId[id] ?: return@map el
                val merged = (obj + textFields(id, o, PROGRAM_TEXT_FIELDS - "dayNames", emptySet(), emptySet(), warn)).toMutableMap()
                val namesEl = o["dayNames"]
                if (namesEl != null) {
                    val names = (namesEl as? JsonArray)?.map { n -> (n as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content }
                    if (names == null) {
                        warn("translation of $id: field 'dayNames' has the wrong form, kept English")
                    } else {
                        merged["days"] = JsonArray(obj.getValue("days").jsonArray.mapIndexed { i, d ->
                            val n = names.getOrNull(i) ?: return@mapIndexed d
                            JsonObject(d.jsonObject + ("name" to JsonPrimitive(n)))
                        })
                    }
                }
                JsonObject(merged)
            })
        }
    }
}
