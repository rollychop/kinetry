package app.klabs.kinetry.core.content

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.pose.JointId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
         *   fields are ignored, so a partial translation falls back to English.
         * @throws ContentException if the files can't be parsed or fail [validate].
         */
        fun load(base: ContentSource, override: ContentOverride? = null): ContentRepository {
            val exTree = parse(base.exercisesJson, "exercises")
            val prTree = parse(base.programsJson, "programs")
            override?.exercisesJson?.let { mergeExerciseText(exTree, parse(it, "exercises")) }
            override?.programsJson?.let { mergeProgramText(prTree, parse(it, "programs")) }
            val exFile = decode<ExerciseFile>(JsonObject(exTree), "exercises.json")
            val prFile = decode<ProgramFile>(JsonObject(prTree), "programs.json")
            if (exFile.schema != CONTENT_SCHEMA || prFile.schema != CONTENT_SCHEMA) {
                throw ContentException("content schema ${exFile.schema}/${prFile.schema}, expected $CONTENT_SCHEMA")
            }
            val problems = validate(exFile.exercises, prFile.programs)
            if (problems.isNotEmpty()) throw ContentException(problems.joinToString("\n"))
            return ContentRepository(exFile.exercises, prFile.programs)
        }

        /** Returns a list of problems (empty when the content is consistent). */
        fun validate(exercises: List<Exercise>, programs: List<Program>): List<String> {
            val problems = mutableListOf<String>()
            val ids = exercises.groupingBy { it.id }.eachCount()
            ids.filterValues { it > 1 }.keys.forEach { problems += "duplicate exercise id $it" }
            programs.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
                .forEach { problems += "duplicate program id $it" }
            for (e in exercises) {
                if (e.primaryMuscles.isEmpty()) problems += "${e.id}: no primary muscles"
                if (e.equipment.isEmpty()) problems += "${e.id}: no equipment"
                if (e.measure == Measure.TIME && (e.defaultHoldSec ?: 0) <= 0) problems += "${e.id}: no default hold"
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
                e.camera?.let { c ->
                    if (!Coaches.supports(c)) {
                        problems += "${e.id}: no camera coach for ${c.id}"
                    }
                    c.targets.filter { JointId.fromKey(it.joint) == null }
                        .forEach { problems += "${e.id}: unknown camera joint ${it.joint}" }
                }
            }
            for (p in programs) {
                if (p.days.isEmpty()) problems += "${p.id}: no days"
                if (p.daysPerWeek !in 1..7 || p.weeks < 1) problems += "${p.id}: bad schedule"
                for (d in p.days) for (item in d.items) {
                    if (item.exerciseId !in ids) problems += "${p.id}: unknown exercise ${item.exerciseId}"
                    if ((item.reps == null) == (item.holdSec == null)) problems += "${p.id}: ${item.exerciseId} needs reps or holdSec"
                    if (item.reps != null && item.repRange == null) problems += "${p.id}: bad reps ${item.reps}"
                    if (item.sets < 1) problems += "${p.id}: ${item.exerciseId} has no sets"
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

        private fun overridesById(tree: Map<String, JsonElement>, key: String): Map<String, JsonObject> =
            (tree[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .mapNotNull { o -> (o["id"] as? JsonPrimitive)?.content?.let { it to o } }.toMap()

        private fun mergeExerciseText(base: MutableMap<String, JsonElement>, over: Map<String, JsonElement>) {
            val byId = overridesById(over, "exercises")
            base["exercises"] = JsonArray(base.getValue("exercises").jsonArray.map { el ->
                val obj = el.jsonObject
                val o = byId[obj["id"]?.jsonPrimitive?.content] ?: return@map el
                JsonObject(obj + o.filterKeys { it in EXERCISE_TEXT_FIELDS })
            })
        }

        private fun mergeProgramText(base: MutableMap<String, JsonElement>, over: Map<String, JsonElement>) {
            val byId = overridesById(over, "programs")
            base["programs"] = JsonArray(base.getValue("programs").jsonArray.map { el ->
                val obj = el.jsonObject
                val o = byId[obj["id"]?.jsonPrimitive?.content] ?: return@map el
                val merged = (obj + o.filterKeys { it in PROGRAM_TEXT_FIELDS && it != "dayNames" }).toMutableMap()
                val names = (o["dayNames"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content }
                if (names != null) {
                    merged["days"] = JsonArray(obj.getValue("days").jsonArray.mapIndexed { i, d ->
                        val n = names.getOrNull(i) ?: return@mapIndexed d
                        JsonObject(d.jsonObject + ("name" to JsonPrimitive(n)))
                    })
                }
                JsonObject(merged)
            })
        }
    }
}
