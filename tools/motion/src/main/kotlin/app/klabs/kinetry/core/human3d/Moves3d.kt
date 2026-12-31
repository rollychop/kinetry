package app.klabs.kinetry.core.human3d

/** Every 3D move by the exercise that plays it (M3: exercise ids first, then the glyph archetype). */
object Moves3d {
    /** The moves M3 adds (the squat family is M2's [SquatClips]). */
    val M3: List<Move3d> get() = LungeClips.ALL + PushClips.ALL + ArmClips.ALL + listOf(SquatClips.GOBLET, SquatClips.SUMO, GaitMove.WALK, GaitMove.JOG)

    /** Exercise ids with a move of their own (the squat family also plays by archetype). */
    val EXERCISE_IDS = listOf(
        "split_squat", "lunge", "reverse_lunge", "push_up", "knee_push_up", "diamond_push_up", "plank_pose", "plank",
        "dumbbell_curl", "front_raise", "lateral_raise", "goblet_squat", "sumo_squat", "brisk_walk", "jog",
    )

    /**
     * What an exercise plays in 3D, or null (the drawing stays): its id first, then the squat family by glyph
     * archetype. Cheap on any thread: a gait move's data is read only by [Move3dRef.load].
     */
    fun forExercise(id: String?, archetype: String?): Move3dRef? = BY_ID[id] ?: archetype?.let { BY_ARCHETYPE[it] }

    private fun ready(m: Move3d) = Move3dRef(m.id, m.prop, m.credit, m, null)
    private fun gait(id: String, load: () -> Move3d) = Move3dRef(id, Prop.NONE, GaitClip.CREDIT, null, load)

    private val BY_ID: Map<String, Move3dRef> by lazy {
        mapOf(
            "split_squat" to ready(LungeClips.SPLIT_SQUAT), "lunge" to ready(LungeClips.FORWARD), "reverse_lunge" to ready(LungeClips.REVERSE),
            "push_up" to ready(PushClips.PUSH_UP), "knee_push_up" to ready(PushClips.KNEE_PUSH_UP), "diamond_push_up" to ready(PushClips.CLOSE_GRIP),
            "plank_pose" to ready(PushClips.HIGH_PLANK), "plank" to ready(PushClips.FOREARM_PLANK),
            "dumbbell_curl" to ready(ArmClips.CURL), "front_raise" to ready(ArmClips.FRONT_RAISE), "lateral_raise" to ready(ArmClips.LATERAL_RAISE),
            "goblet_squat" to ready(SquatClips.GOBLET), "sumo_squat" to ready(SquatClips.SUMO),
            "brisk_walk" to gait("walk") { GaitMove.WALK }, "jog" to gait("jog") { GaitMove.JOG },
        )
    }
    private val BY_ARCHETYPE: Map<String, Move3dRef> by lazy {
        val byClip = BY_ID.values.filter { it.now != null }.associateBy { it.now }
        SquatClips.BY_ARCHETYPE.mapValues { (_, c) -> byClip[c] ?: ready(c) }
    }
}

/**
 * The 3D move an exercise plays ([Moves3d.forExercise]), cheap to hand out on the main thread: its id, prop and credit,
 * and the move itself, at once ([now]) or by [load] (a gait move reads and parses its data there: call it off the main
 * thread). [load] throws when the move's data is missing; the view keeps the drawing then.
 */
class Move3dRef internal constructor(
    val id: String,
    val prop: Prop,
    /** The credit that must show wherever this move plays (CC BY data), or null; the same as the loaded move's. */
    val credit: String?,
    /** The move, when it needs no loading (every move but walk and jog). */
    val now: Move3d?,
    private val loader: (() -> Move3d)?,
) {
    /** The move (loads a gait move's data the first time). */
    fun load(): Move3d = now ?: loader!!()
}
