package app.klabs.kinetry.core.human3d

/**
 * A looping channel: a periodic monotone cubic Hermite spline through (time, value) keys (Fritsch–Butland
 * tangents). C1 everywhere including the loop wrap; never overshoots a key, so a hold (two equal keys) stays still
 * and a turn (a key that is a local extreme) stops with zero velocity, as a real rep reverses.
 */
class Curve(times: DoubleArray, values: DoubleArray, val period: Double) {
    private val t = times.copyOf()
    private val v = values.copyOf()
    private val m = DoubleArray(times.size)

    init {
        val n = t.size
        require(n >= 2 && n == v.size) { "a curve needs 2+ keys" }
        require(period > 0 && t[0] >= 0 && t[n - 1] < period) { "keys must lie in [0, period)" }
        for (i in 1 until n) require(t[i] > t[i - 1]) { "key times must increase" }
        for (i in 0 until n) {
            val h0 = gap(i - 1, i); val h1 = gap(i, i + 1)
            val d0 = (value(i) - value(i - 1)) / h0
            val d1 = (value(i + 1) - value(i)) / h1
            m[i] = if (d0 * d1 <= 0) 0.0 else 3 * (h0 + h1) / ((2 * h1 + h0) / d0 + (h1 + 2 * h0) / d1)
        }
    }

    private fun value(i: Int) = v[Math.floorMod(i, v.size)]
    private fun time(i: Int): Double = t[Math.floorMod(i, t.size)] + Math.floorDiv(i, t.size) * period
    private fun gap(a: Int, b: Int) = time(b) - time(a)

    /** Value at time [time] seconds (any value: it loops). Allocation-free. */
    fun at(time: Double): Double {
        var x = time % period
        if (x < 0) x += period
        val n = t.size
        // segment from key i to the next key (wrapping): [t0, t1]
        val i: Int; val j: Int; val t0: Double; val t1: Double
        if (x < t[0]) { i = n - 1; j = 0; t0 = t[n - 1] - period; t1 = t[0] }
        else if (x >= t[n - 1]) { i = n - 1; j = 0; t0 = t[n - 1]; t1 = t[0] + period }
        else {
            var k = 1
            while (t[k] <= x) k++
            i = k - 1; j = k; t0 = t[i]; t1 = t[j]
        }
        val h = t1 - t0
        val s = (x - t0) / h
        val s2 = s * s; val s3 = s2 * s
        return (2 * s3 - 3 * s2 + 1) * v[i] + (s3 - 2 * s2 + s) * h * m[i] + (-2 * s3 + 3 * s2) * v[j] + (s3 - s2) * h * m[j]
    }

    companion object {
        /** Keys as alternating time, value pairs. */
        fun of(period: Double, vararg tv: Double): Curve {
            require(tv.size % 2 == 0)
            return Curve(DoubleArray(tv.size / 2) { tv[2 * it] }, DoubleArray(tv.size / 2) { tv[2 * it + 1] }, period)
        }

        fun constant(period: Double, value: Double) = of(period, 0.0, value, period / 2, value)
    }
}
