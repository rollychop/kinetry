package app.klabs.kinetry.core.diet

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** One weigh-in: its day (epoch day) and weight in kg. */
data class WeightPoint(val day: Long, val kg: Double)

/**
 * A weigh-in with the trend after it. [gapBefore] is true when the previous weigh-in was more than
 * [Trend.GAP_DAYS] days earlier: the chart doesn't draw a solid trend line across a stretch with no data.
 */
data class TrendPoint(val day: Long, val raw: Double, val trend: Double, val gapBefore: Boolean = false)

/** Which way the trend went, in words only (Hide weight shows this and nothing else). */
enum class TrendDirection { DOWN, STEADY, UP }

/** The trend over a stretch: [deltaKg] from [fromDay] to [toDay] (the last weigh-in). */
data class TrendSummary(val fromDay: Long, val toDay: Long, val deltaKg: Double, val direction: TrendDirection) {
    /** Whole weeks the summary covers, at least 1. */
    val weeks: Int get() = ((toDay - fromDay) / 7.0).roundToInt().coerceAtLeast(1)
}

/**
 * The weight trend (docs/diet-plan.md §5 `ema`, BN §1.5): an exponential moving average with N = 20 days that
 * knows about time. Each weigh-in moves the trend by α_eff = 1 − (1 − α)^Δdays, Δdays being the days since the
 * previous weigh-in, so twice-weekly weigh-ins (the app's own advice) don't lag weeks behind daily ones, and a long
 * gap lets the next weigh-in count for nearly all of it. Days without a weigh-in carry the trend.
 */
object Trend {
    const val N = 20
    val ALPHA: Double = 2.0 / (N + 1)

    /** More days than this between weigh-ins is a gap: no solid line across it. */
    const val GAP_DAYS = 14

    /** A trend summary needs a weigh-in at least this recent; older, and the trend is paused (not guessed). */
    const val STALE_DAYS = 14

    /** A change smaller than this over the stretch reads as steady. */
    const val STEADY_KG = 0.3

    /** α for a weigh-in [days] after the previous one (at least 1 day). */
    fun alphaFor(days: Long): Double = 1 - (1 - ALPHA).pow(days.coerceAtLeast(1).toDouble())

    /** The trend at each weigh-in, oldest first. One weigh-in per day (the last given wins); unsorted input is fine. */
    fun ema(points: List<WeightPoint>): List<TrendPoint> {
        val byDay = LinkedHashMap<Long, Double>()
        for (p in points) if (p.kg.isFinite() && p.kg > 0) byDay[p.day] = p.kg
        val sorted = byDay.entries.sortedBy { it.key }
        val out = ArrayList<TrendPoint>(sorted.size)
        var trend = 0.0
        var last = 0L
        for ((i, e) in sorted.withIndex()) {
            if (i == 0) {
                trend = e.value
                out += TrendPoint(e.key, e.value, trend)
            } else {
                val gap = e.key - last
                trend += alphaFor(gap) * (e.value - trend)
                out += TrendPoint(e.key, e.value, trend, gapBefore = gap > GAP_DAYS)
            }
            last = e.key
        }
        return out
    }

    /** The trend on [day]: the last weigh-in's trend at or before it (carried), or null before the first. */
    fun at(trend: List<TrendPoint>, day: Long): Double? = trend.lastOrNull { it.day <= day }?.trend

    /**
     * The trend over the last [windowDays] up to [today]: from the trend at the window's start (carried, or the
     * first weigh-in inside it) to the last weigh-in. Null with fewer than two weigh-ins, when the last weigh-in is
     * more than [STALE_DAYS] old (paused, not guessed), or when the stretch is under a week.
     */
    fun summary(trend: List<TrendPoint>, today: Long, windowDays: Int = 28): TrendSummary? {
        if (trend.size < 2) return null
        val last = trend.last()
        if (today - last.day > STALE_DAYS) return null
        val start = today - windowDays
        val (fromDay, fromTrend) = trend.lastOrNull { it.day <= start }?.let { start to it.trend }
            ?: trend.first().let { it.day to it.trend }
        if (last.day - fromDay < 7) return null
        val delta = last.trend - fromTrend
        val dir = when {
            abs(delta) < STEADY_KG -> TrendDirection.STEADY
            delta < 0 -> TrendDirection.DOWN
            else -> TrendDirection.UP
        }
        return TrendSummary(fromDay, last.day, delta, dir)
    }

    /** True when the last weigh-in is too old for a trend sentence (the chart still shows the history). */
    fun stale(trend: List<TrendPoint>, today: Long): Boolean = trend.isNotEmpty() && today - trend.last().day > STALE_DAYS
}
