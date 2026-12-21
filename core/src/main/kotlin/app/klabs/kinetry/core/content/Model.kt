package app.klabs.kinetry.core.content

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Version of the content schema in `assets/content`. Bump when a field changes meaning. */
const val CONTENT_SCHEMA = 1

/** Training discipline. Each has its own colour, marker shape and chart pattern in the UI. */
@Serializable
enum class Discipline {
    @SerialName("strength") STRENGTH,
    @SerialName("cardio") CARDIO,
    @SerialName("yoga") YOGA,
    @SerialName("mobility") MOBILITY,
}

/** Difficulty level of an exercise or plan. */
@Serializable
enum class Level {
    @SerialName("beginner") BEGINNER,
    @SerialName("intermediate") INTERMEDIATE,
    @SerialName("advanced") ADVANCED,
}

/** How an exercise is logged: counted reps, or a timed hold/interval. */
@Serializable
enum class Measure {
    @SerialName("reps") REPS,
    @SerialName("time") TIME,
}

/** Equipment an exercise uses. `NONE` means bodyweight only. */
@Serializable
enum class Equipment {
    @SerialName("none") NONE,
    @SerialName("mat") MAT,
    @SerialName("dumbbell") DUMBBELL,
    @SerialName("barbell") BARBELL,
    @SerialName("bench") BENCH,
    @SerialName("pullup_bar") PULLUP_BAR,
    @SerialName("kettlebell") KETTLEBELL,
    @SerialName("cable") CABLE,
    @SerialName("machine") MACHINE,
    @SerialName("band") BAND,
    @SerialName("jump_rope") JUMP_ROPE,
    @SerialName("block") BLOCK,
    @SerialName("wall") WALL,
    @SerialName("strap") STRAP,
    @SerialName("chair") CHAIR,
}

/** Body region used by the Library filter and the tile meta line (`DB · HIPS · CAM`). */
enum class BodyRegion { CHEST, BACK, SHOULDERS, ARMS, CORE, HIPS, LEGS, FULL_BODY }

/** Muscle groups. Each belongs to exactly one [BodyRegion]. */
@Serializable
enum class Muscle(val region: BodyRegion) {
    @SerialName("quads") QUADS(BodyRegion.LEGS),
    @SerialName("hamstrings") HAMSTRINGS(BodyRegion.LEGS),
    @SerialName("calves") CALVES(BodyRegion.LEGS),
    @SerialName("glutes") GLUTES(BodyRegion.HIPS),
    @SerialName("adductors") ADDUCTORS(BodyRegion.HIPS),
    @SerialName("hip_flexors") HIP_FLEXORS(BodyRegion.HIPS),
    @SerialName("core") CORE(BodyRegion.CORE),
    @SerialName("obliques") OBLIQUES(BodyRegion.CORE),
    @SerialName("lower_back") LOWER_BACK(BodyRegion.BACK),
    @SerialName("upper_back") UPPER_BACK(BodyRegion.BACK),
    @SerialName("lats") LATS(BodyRegion.BACK),
    @SerialName("chest") CHEST(BodyRegion.CHEST),
    @SerialName("shoulders") SHOULDERS(BodyRegion.SHOULDERS),
    @SerialName("triceps") TRICEPS(BodyRegion.ARMS),
    @SerialName("biceps") BICEPS(BodyRegion.ARMS),
    @SerialName("forearms") FOREARMS(BodyRegion.ARMS),
    @SerialName("full_body") FULL_BODY(BodyRegion.FULL_BODY),
    @SerialName("cardio") CARDIO(BodyRegion.FULL_BODY),
}

/**
 * Which stick-figure archetype draws an exercise, with optional per-exercise angle tweaks.
 *
 * @property archetype id of an archetype in [app.klabs.kinetry.core.glyph.Archetypes].
 * @property overrides applied in order on top of the archetype's keyframes.
 */
@Serializable
data class GlyphRef(
    val archetype: String,
    val overrides: List<GlyphOverride> = emptyList(),
)

/**
 * Replaces some joint angles (degrees) in some keyframes.
 *
 * Keys: `torso`, `neck`, `l_shoulder`, `l_elbow`, `l_hip`, `l_knee`, `r_shoulder`, `r_elbow`, `r_hip`, `r_knee`.
 * @property frames keyframe indexes to change; null means every keyframe.
 */
@Serializable
data class GlyphOverride(
    val angles: Map<String, Double>,
    val frames: List<Int>? = null,
)

/** Kind of camera check. */
@Serializable
enum class CameraKind {
    @SerialName("reps") REPS,
    @SerialName("hold") HOLD,
}

/** Where the phone should see the user from. */
@Serializable
enum class CameraView {
    @SerialName("side") SIDE,
    @SerialName("front") FRONT,
}

/**
 * Joint angle a yoga hold checks. Angles are interior degrees (see [app.klabs.kinetry.core.pose.JointId]).
 * Targets assume the right leg is the front/lifted leg; the coach mirrors them for the other side.
 * In side view, `left_*` means the side nearer the camera.
 */
@Serializable
data class JointTarget(
    val joint: String,
    val target: Double,
    val tolerance: Double,
    val cueIfLow: String,
    val cueIfHigh: String,
    /** The 2–4-word live forms of [cueIfLow] / [cueIfHigh] (camera screen and voice). */
    val cueShortIfLow: String? = null,
    val cueShortIfHigh: String? = null,
)

/**
 * Camera coach support for an exercise.
 *
 * @property id coach id: `squat`, `push_up`, `lunge`, `plank`, `glute_bridge`, `jumping_jack`,
 *   or the exercise id for a data-driven yoga hold (then [targets] is not empty).
 * @property variant e.g. `knee` (knee push-up), `forearm`/`high` (plank), `arms_only` (step jack).
 */
@Serializable
data class CameraSpec(
    val id: String,
    val kind: CameraKind,
    val view: CameraView,
    val variant: String? = null,
    val targets: List<JointTarget> = emptyList(),
)

/**
 * One exercise in the library. All text is plain English in v1; see [ContentRepository.load] for
 * per-language overrides.
 *
 * @property defaultHoldSec hold or interval length for [Measure.TIME] (per side when [sides]).
 * @property sides true when the move is done on one side, then the other.
 * @property alternativeId an easier or bodyweight swap, if any.
 */
@Serializable
data class Exercise(
    val id: String,
    val name: String,
    val sanskrit: String? = null,
    val discipline: Discipline,
    val equipment: List<Equipment>,
    val primaryMuscles: List<Muscle>,
    val secondaryMuscles: List<Muscle> = emptyList(),
    val level: Level,
    val measure: Measure,
    val defaultHoldSec: Int? = null,
    val sides: Boolean = false,
    val steps: List<String>,
    val cues: List<String>,
    val mistakes: List<String> = emptyList(),
    val modifications: List<String> = emptyList(),
    val safety: String,
    val breath: String? = null,
    val alternativeId: String? = null,
    val glyph: GlyphRef,
    val camera: CameraSpec? = null,
) {
    /** Body regions of the primary muscles, in muscle order, without duplicates. */
    val regions: List<BodyRegion> get() = primaryMuscles.map { it.region }.distinct()

    /** True when the camera coach supports this exercise. */
    val hasCamera: Boolean get() = camera != null
}

/**
 * One line of a plan day.
 *
 * Exactly one of [reps] and [holdSec] is set. [reps] is `"8"` or a range `"8-12"`.
 * [holdSecMax] is set when the hold is a range (`15-30s`). [perSide] means the reps/hold are per side.
 */
@Serializable
data class ProgramItem(
    val exerciseId: String,
    val sets: Int,
    val reps: String? = null,
    val holdSec: Int? = null,
    val holdSecMax: Int? = null,
    val perSide: Boolean = false,
    val restSec: Int,
) {
    /** Parsed [reps], or null for a hold. */
    val repRange: RepRange? get() = reps?.let(RepRange::parse)
}

/** A rep target: a single number (`min == max`) or a range. */
data class RepRange(val min: Int, val max: Int) {
    init {
        require(min in 1..max) { "bad rep range $min-$max" }
    }

    override fun toString(): String = if (min == max) "$min" else "$min-$max"

    companion object {
        /** Parses `"8"` or `"8-12"`; returns null for anything else. */
        fun parse(text: String): RepRange? {
            val parts = text.trim().split('-').map { it.trim().toIntOrNull() ?: return null }
            return when (parts.size) {
                1 -> if (parts[0] >= 1) RepRange(parts[0], parts[0]) else null
                2 -> if (parts[0] in 1..parts[1]) RepRange(parts[0], parts[1]) else null
                else -> null
            }
        }
    }
}

/**
 * A day in a plan. [fromWeek]/[toWeek] (1-based, inclusive) limit the day to part of the plan,
 * e.g. phase 1 of a walk-to-jog plan; null means every week.
 */
@Serializable
data class ProgramDay(
    val name: String,
    val fromWeek: Int? = null,
    val toWeek: Int? = null,
    val items: List<ProgramItem>,
) {
    /** True if this day can be scheduled in plan week [week] (1-based). */
    fun activeInWeek(week: Int): Boolean =
        (fromWeek == null || week >= fromWeek) && (toWeek == null || week <= toWeek)
}

/** A built-in plan. [disciplines] is ordered by how many items use each. */
@Serializable
data class Program(
    val id: String,
    val name: String,
    val disciplines: List<Discipline>,
    val level: Level,
    val goal: String,
    val daysPerWeek: Int,
    val weeks: Int,
    val summary: String,
    val progression: String,
    val days: List<ProgramDay>,
)

@Serializable
internal data class ExerciseFile(val schema: Int, val exercises: List<Exercise>)

@Serializable
internal data class ProgramFile(val schema: Int, val programs: List<Program>)
