package app.klabs.kinetry.core.human3d

/**
 * A support profile sampled every [step] radians from 0 (the knee's and the heel's, [BodyFrame]): Catmull-Rom value
 * and its exact integral from 0, clamped to the samples' range. Allocation-free.
 */
internal object Profile {
    fun value(prof: List<Double>, step: Double, angle: Double): Double {
        val x = (angle / step).coerceIn(0.0, prof.size - 1 - 1e-9)
        val i = x.toInt(); val u = x - i
        val p0 = prof[maxOf(i - 1, 0)]; val p1 = prof[i]; val p2 = prof[i + 1]; val p3 = prof[minOf(i + 2, prof.size - 1)]
        return 0.5 * (2 * p1 + (-p0 + p2) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u * u + (-p0 + 3 * p1 - 3 * p2 + p3) * u * u * u)
    }

    /** Integral of the profile over [0, angle] (radians in, metres x radians out). */
    fun integral(prof: List<Double>, step: Double, angle: Double): Double {
        val x = (angle / step).coerceIn(0.0, prof.size - 1 - 1e-9)
        val i = x.toInt(); val u = x - i
        var sum = 0.0
        for (k in 0 until i) sum += segment(prof, k, 1.0)
        return (sum + segment(prof, i, u)) * step
    }

    private fun segment(prof: List<Double>, i: Int, u: Double): Double {
        val p0 = prof[maxOf(i - 1, 0)]; val p1 = prof[i]; val p2 = prof[i + 1]; val p3 = prof[minOf(i + 2, prof.size - 1)]
        return 0.5 * (2 * p1 * u + (-p0 + p2) * u * u / 2 + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u * u * u / 3 + (-p0 + 3 * p1 - 3 * p2 + p3) * u * u * u * u / 4)
    }
}
