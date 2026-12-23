package app.klabs.kinetry.core.diet

/** A day's logged energy and whether the user marked the log complete ("partial" and unmarked days don't count). */
data class DayIntake(val day: Long, val kcal: Double, val complete: Boolean)

/** What adaptive TDEE learned over a window (docs/diet-plan.md §5, BN §1.5). */
data class AdaptiveResult(
    /** Enough data: at least [AdaptiveTdee.MIN_DAYS] complete days and [AdaptiveTdee.MIN_WEIGH_INS] weigh-ins. */
    val ready: Boolean,
    val completeDays: Int,
    val weighIns: Int,
    /** Energy use seen from intake and the trend; null when not ready. */
    val tdeeObs: Double?,
    val confidence: Double,
    /** The blended and clamped energy use, before the ±150 step; the prior when not ready. */
    val tdee: Double,
    val fromDay: Long,
    val toDay: Long,
)

/**
 * Adaptive energy use: the formula's prior, corrected by what the logs and the weight trend show.
 *
 * - Window: the 21 days up to yesterday (today isn't complete yet); with a deficit goal, the first 7 days after the
 *   goal started are left out (early loss is mostly water and glycogen).
 * - Needs ≥ 14 complete days and ≥ 6 weigh-ins in the window, and a recent trend start ([Trend.startAt], after any
 *   gap) with two weeks and 6 weigh-ins from it; otherwise the prior stays ("Not enough data yet").
 * - Intake: the mean of complete days only (unlogged days are never zero).
 * - TDEE_obs = intake − Δtrend × 7700 / D; confidence = clamp(days / 28) × clamp(weigh-ins / 10); blend with the
 *   prior and clamp to 0.75–1.35 × prior.
 * - Each recompute moves the energy use by at most ±150 kcal from the last one ([step]), at most once a week
 *   ([due]); floors are applied after, by [TargetMath.compute].
 */
object AdaptiveTdee {
    const val WINDOW = 21
    const val MIN_DAYS = 14
    const val MIN_WEIGH_INS = 6
    /** The recent stretch the trend change is measured over must cover at least two weeks (13 days apart). */
    const val MIN_SPAN_DAYS = 13
    const val SKIP_AFTER_DEFICIT = 7
    const val RECOMPUTE_DAYS = 7
    const val MAX_STEP = 150.0
    const val KCAL_PER_KG = 7700.0
    const val CLAMP_LOW = 0.75
    const val CLAMP_HIGH = 1.35

    /**
     * The window that counts: up to yesterday, 21 days, starting no earlier than 7 days after a deficit began, and
     * not before [learnFrom] (the day the activity level changed: older logs reflect the old activity).
     */
    fun window(today: Long, goalStartedDay: Long, deficit: Boolean, learnFrom: Long = Long.MIN_VALUE): LongRange {
        val end = today - 1
        var start = end - (WINDOW - 1)
        if (deficit) start = maxOf(start, goalStartedDay + SKIP_AFTER_DEFICIT)
        start = maxOf(start, learnFrom)
        return start..end
    }

    fun compute(
        today: Long,
        days: List<DayIntake>,
        weighIns: List<WeightPoint>,
        prior: Double,
        goalStartedDay: Long,
        deficit: Boolean,
        learnFrom: Long = Long.MIN_VALUE,
    ): AdaptiveResult {
        val w = window(today, goalStartedDay, deficit, learnFrom)
        val complete = days.filter { it.complete && it.day in w && it.kcal.isFinite() }.distinctBy { it.day }
        val inWindow = weighIns.filter { it.day in w && it.kg.isFinite() && it.kg > 0 }.distinctBy { it.day }
        val notReady = AdaptiveResult(false, complete.size, inWindow.size, null, 0.0, prior, w.first, w.last)
        if (w.isEmpty() || complete.size < MIN_DAYS || inWindow.size < MIN_WEIGH_INS) return notReady
        // The trend uses every weigh-in up to the window's end (older ones smooth its start).
        val trend = Trend.ema(weighIns.filter { it.day <= w.last })
        // The start must be recent: carried only from a weigh-in at most GAP_DAYS old, and after the last gap
        // inside the window (the trend starts again there). A setup weigh-in months ago is never the start.
        var start = Trend.startAt(trend, w.first) ?: return notReady
        trend.lastOrNull { it.gapBefore && it.day > start.day && it.day <= w.last }?.let { start = TrendStart(it.day, it.trend, false) }
        val startDay = start.day
        val startTrend = start.trend
        val endTrend = Trend.at(trend, w.last) ?: return notReady
        // Enough recent data from that start: a span of MIN_SPAN_DAYS and MIN_WEIGH_INS weigh-ins in it.
        if (w.last - startDay < MIN_SPAN_DAYS || trend.count { it.day in startDay..w.last } < MIN_WEIGH_INS) return notReady
        val span = (w.last - startDay).coerceAtLeast(1).toDouble()
        val intake = complete.sumOf { it.kcal } / complete.size
        val obs = intake - (endTrend - startTrend) * KCAL_PER_KG / span
        val confidence = (complete.size / 28.0).coerceIn(0.0, 1.0) * (inWindow.size / 10.0).coerceIn(0.0, 1.0)
        val blended = ((1 - confidence) * prior + confidence * obs).coerceIn(CLAMP_LOW * prior, CLAMP_HIGH * prior)
        return AdaptiveResult(true, complete.size, inWindow.size, obs, confidence, blended, w.first, w.last)
    }

    /** The new energy use: [candidate] moved at most [MAX_STEP] from [previous] (the prior before the first). */
    fun step(previous: Double, candidate: Double): Double = candidate.coerceIn(previous - MAX_STEP, previous + MAX_STEP)

    /** A recompute is due a week after the last one (and at the first chance when there is none). */
    fun due(lastDay: Long?, today: Long): Boolean = lastDay == null || today - lastDay >= RECOMPUTE_DAYS
}
