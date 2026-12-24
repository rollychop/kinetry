package app.klabs.kinetry.core.diet

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Food photo suggestions (docs/diet-plan.md §9.3), pure functions: the photo's embedding against the index's dish
 * vectors (cosine), zero-shot probabilities `softmax(s / T)`, the top few, and the non-food check. The user always
 * chooses; these are estimates, and the probability is never shown as a number, only as a plain word ([Match]).
 */
object VisionScoring {
    /**
     * 1 / TinyCLIP's logit scale (50.0, recorded by the pipeline in report.md and model.lock.json; CLIP's own is 100).
     * check.py fails a model run whose scale doesn't match this.
     */
    const val TEMPERATURE = 0.02
    /** "Doesn't look like food" when the best non-food prompt beats the best dish by more than this cosine. */
    const val NON_FOOD_MARGIN = 0.02
    const val TOP = 3

    /** How the best guesses read to the user, from the zero-shot probability. */
    enum class Match { CLOSE, POSSIBLE, UNSURE }

    data class Suggestion(val id: String, val probability: Double, val match: Match)

    data class Result(val suggestions: List<Suggestion>, val notFood: Boolean)

    /** Strictly over a half, so two equally likely dishes are never both "Close match". */
    fun match(p: Double): Match = when {
        p > 0.5 -> Match.CLOSE
        p >= 0.15 -> Match.POSSIBLE
        else -> Match.UNSURE
    }

    /**
     * Scores [embedding] (length [VisionIndex.dim]; normalised here, so any length works) against [index].
     * [allowed] drops dishes the app can't show (for example a food missing from the installed pack) before the
     * softmax, so the probabilities are over what the user can pick. An embedding that carries nothing (zero length,
     * NaN or infinite values) suggests nothing. When the photo looks more like a non-food prompt than any dish, every
     * suggestion is capped at [Match.UNSURE]: "doesn't look like food" never sits over a "Close match".
     */
    fun score(embedding: FloatArray, index: VisionIndex, top: Int = TOP, allowed: (String) -> Boolean = { true }): Result {
        require(embedding.size == index.dim) { "embedding ${embedding.size} != index ${index.dim}" }
        if (!usable(embedding)) return Result(emptyList(), notFood = false)
        val e = normalised(embedding)
        val keep = index.ids.indices.filter { allowed(index.ids[it]) }
        if (keep.isEmpty()) return Result(emptyList(), notFood = false)
        val s = DoubleArray(keep.size) { k -> dot(e, index.dishes, keep[k] * index.dim, index.dim) }
        if (s.any { !it.isFinite() }) return Result(emptyList(), notFood = false)
        val probs = softmax(s, TEMPERATURE)
        val order = probs.indices.sortedByDescending { probs[it] }.take(top)
        val bestDish = s.max()
        val bestOther = (0 until index.nonFoodCount).maxOfOrNull { dot(e, index.nonFood, it * index.dim, index.dim) }
        val notFood = bestOther != null && bestOther - bestDish > NON_FOOD_MARGIN
        return Result(
            order.map { Suggestion(index.ids[keep[it]], probs[it], if (notFood) Match.UNSURE else match(probs[it])) },
            notFood,
        )
    }

    /** Finite and not all zero. */
    private fun usable(v: FloatArray): Boolean {
        var n = 0.0
        for (x in v) {
            if (!x.isFinite()) return false
            n += x.toDouble() * x
        }
        return n > 0.0 && n.isFinite()
    }

    /** Numerically stable softmax of [s] / [t]. */
    fun softmax(s: DoubleArray, t: Double): DoubleArray {
        if (s.isEmpty()) return s
        val m = s.max()
        val ex = DoubleArray(s.size) { exp((s[it] - m) / t) }
        val sum = ex.sum()
        return DoubleArray(s.size) { ex[it] / sum }
    }

    fun normalised(v: FloatArray): FloatArray {
        var n = 0.0
        for (x in v) n += x.toDouble() * x
        val len = sqrt(n)
        if (len == 0.0 || len.isNaN()) return v.copyOf()
        return FloatArray(v.size) { (v[it] / len).toFloat() }
    }

    private fun dot(a: FloatArray, m: FloatArray, off: Int, dim: Int): Double {
        var d = 0.0
        for (i in 0 until dim) d += a[i].toDouble() * m[off + i]
        return d
    }
}
