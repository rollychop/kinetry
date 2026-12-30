package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.content.Muscle

/**
 * Which muscle groups of the muscles pack an exercise lights (research/3d-human-v2.md §2.5): from our own muscle tags
 * only, never measured. Group keys are the pack's (tools/human3d/anatomy/groups.csv); this table is ours.
 * A tag lights its main groups at [PRIMARY] when it is one of the exercise's main muscles and at [SECONDARY] when it
 * is a helper; a main tag's own helper groups (e.g. the soleus' neighbours for calves) light at [SECONDARY] too.
 * FULL_BODY and CARDIO light nothing (the legend says "Works many muscles").
 */
object MuscleMap {
    const val PRIMARY = 1.0f
    const val SECONDARY = 0.5f

    private class Entry(val main: List<String>, val help: List<String> = emptyList())

    private val TABLE: Map<Muscle, Entry> = mapOf(
        Muscle.QUADS to Entry(listOf("rectus_femoris", "vastus_lateralis", "vastus_medialis", "vastus_intermedius")),
        Muscle.HAMSTRINGS to Entry(listOf("semitendinosus", "semimembranosus", "biceps_femoris")),
        Muscle.CALVES to Entry(listOf("gastrocnemius", "soleus"), listOf("fibularis", "deep_calf")),
        Muscle.GLUTES to Entry(listOf("gluteus_maximus", "gluteus_medius", "gluteus_minimus"), listOf("deep_rotators")),
        Muscle.ADDUCTORS to Entry(listOf("adductor_longus", "adductor_magnus", "gracilis")),
        Muscle.HIP_FLEXORS to Entry(listOf("iliopsoas", "sartorius", "tensor_fasciae_latae"), listOf("rectus_femoris")),
        Muscle.CORE to Entry(listOf("rectus_abdominis", "transversus_abdominis")),
        Muscle.OBLIQUES to Entry(listOf("external_oblique", "internal_oblique")),
        Muscle.LOWER_BACK to Entry(listOf("erector_spinae", "multifidus", "quadratus_lumborum")),
        Muscle.UPPER_BACK to Entry(listOf("trapezius_upper", "trapezius_middle", "trapezius_lower", "rhomboids", "teres_major")),
        Muscle.LATS to Entry(listOf("latissimus_dorsi"), listOf("teres_major")),
        Muscle.CHEST to Entry(listOf("pec_upper", "pec_middle", "pec_lower", "serratus_anterior"), listOf("pec_minor")),
        Muscle.SHOULDERS to Entry(
            listOf("deltoid_front", "deltoid_side", "deltoid_back", "supraspinatus", "infraspinatus", "teres_minor", "subscapularis"),
        ),
        Muscle.TRICEPS to Entry(listOf("triceps")),
        Muscle.BICEPS to Entry(listOf("biceps", "brachialis", "coracobrachialis"), listOf("brachioradialis")),
        Muscle.FOREARMS to Entry(listOf("forearm_flexors", "forearm_extensors", "brachioradialis", "pronator_teres", "supinator")),
    )

    /** Every group key this table names (the tests check each is in the pack). */
    val allKeys: Set<String> = TABLE.values.flatMap { it.main + it.help }.toSet()

    /** True if the tag lights groups (FULL_BODY and CARDIO don't). */
    fun lights(m: Muscle) = m in TABLE

    /**
     * Light level per group key for an exercise's [primary] and [secondary] tags: the strongest wins.
     */
    fun levels(primary: List<Muscle>, secondary: List<Muscle>): Map<String, Float> {
        val out = LinkedHashMap<String, Float>()
        fun put(k: String, l: Float) { if ((out[k] ?: 0f) < l) out[k] = l }
        for (m in primary) TABLE[m]?.let { e -> e.main.forEach { put(it, PRIMARY) }; e.help.forEach { put(it, SECONDARY) } }
        for (m in secondary) TABLE[m]?.let { e -> e.main.forEach { put(it, SECONDARY) }; e.help.forEach { put(it, SECONDARY) } }
        return out
    }

    /** [levels] as one value per group index of [groups] (the pack's order), 0 for unlit. */
    fun levelsFor(groups: List<String>, primary: List<Muscle>, secondary: List<Muscle>, out: FloatArray) {
        out.fill(0f)
        val l = levels(primary, secondary)
        for ((i, k) in groups.withIndex()) if (i < out.size) out[i] = l[k] ?: 0f
    }
}
