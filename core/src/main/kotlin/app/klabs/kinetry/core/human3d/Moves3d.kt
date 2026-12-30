package app.klabs.kinetry.core.human3d

/** Every 3D move by the exercise that plays it (M3: exercise ids first, then the glyph archetype). */
object Moves3d {
    /** The moves M3 adds (the squat family is M2's [SquatClips]). */
    val M3: List<Move3d> get() = LungeClips.ALL + PushClips.ALL + ArmClips.ALL + listOf(SquatClips.GOBLET, SquatClips.SUMO)
}
