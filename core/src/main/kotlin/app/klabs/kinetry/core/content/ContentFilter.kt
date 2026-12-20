package app.klabs.kinetry.core.content

/** How [ContentFilter.equipment] is applied. */
enum class EquipmentMatch {
    /** The exercise uses at least one of the chosen items (Library filter). */
    ANY,

    /** Everything the exercise needs is among the chosen items ("what can I do with what I have"). */
    AVAILABLE,
}

/**
 * Library filter. An empty set means "no restriction" for that facet.
 *
 * @property regions matches when any primary muscle is in one of these regions.
 * @property cameraOnly only exercises the camera coach supports.
 */
data class ContentFilter(
    val disciplines: Set<Discipline> = emptySet(),
    val equipment: Set<Equipment> = emptySet(),
    val regions: Set<BodyRegion> = emptySet(),
    val levels: Set<Level> = emptySet(),
    val cameraOnly: Boolean = false,
    val equipmentMatch: EquipmentMatch = EquipmentMatch.ANY,
) {
    /** True when no facet is set. */
    val isEmpty: Boolean
        get() = disciplines.isEmpty() && equipment.isEmpty() && regions.isEmpty() && levels.isEmpty() && !cameraOnly

    /** Number of active facets, for a "Filters (3)" label. */
    val activeCount: Int
        get() = listOf(disciplines, equipment, regions, levels).count { it.isNotEmpty() } + if (cameraOnly) 1 else 0

    /** True if [e] passes every facet. */
    fun matches(e: Exercise): Boolean {
        if (disciplines.isNotEmpty() && e.discipline !in disciplines) return false
        if (levels.isNotEmpty() && e.level !in levels) return false
        if (cameraOnly && e.camera == null) return false
        if (regions.isNotEmpty() && e.primaryMuscles.none { it.region in regions }) return false
        if (equipment.isNotEmpty()) {
            val ok = when (equipmentMatch) {
                EquipmentMatch.ANY -> e.equipment.any { it in equipment }
                EquipmentMatch.AVAILABLE -> e.equipment.all { it == Equipment.NONE || it in equipment }
            }
            if (!ok) return false
        }
        return true
    }
}
