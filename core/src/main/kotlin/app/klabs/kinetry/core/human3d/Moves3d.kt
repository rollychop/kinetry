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
     * The move an exercise plays, or null (the drawing stays). A gait move loads its data on first use, so call this
     * off the main thread or accept a ~20 KB parse once.
     */
    fun forExercise(id: String?, archetype: String?): Move3d? = when (id) {
        "split_squat" -> LungeClips.SPLIT_SQUAT
        "lunge" -> LungeClips.FORWARD
        "reverse_lunge" -> LungeClips.REVERSE
        "push_up" -> PushClips.PUSH_UP
        "knee_push_up" -> PushClips.KNEE_PUSH_UP
        "diamond_push_up" -> PushClips.DIAMOND
        "plank_pose" -> PushClips.HIGH_PLANK
        "plank" -> PushClips.FOREARM_PLANK
        "dumbbell_curl" -> ArmClips.CURL
        "front_raise" -> ArmClips.FRONT_RAISE
        "lateral_raise" -> ArmClips.LATERAL_RAISE
        "goblet_squat" -> SquatClips.GOBLET
        "sumo_squat" -> SquatClips.SUMO
        "brisk_walk" -> GaitMove.WALK
        "jog" -> GaitMove.JOG
        else -> archetype?.let { SquatClips.BY_ARCHETYPE[it] }
    }
}
