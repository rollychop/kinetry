package app.klabs.kinetry.core.diet

/** The gentle flags (docs/diet-plan.md §3.4, BN §4.4). */
enum class FlagKind {
    /** Trend loss over 1% of body weight a week, averaged over 3 weeks: slower-pace message. */
    FAST_LOSS,
    /** Logged intake under the floor on at least 5 of the last 7 complete days: eating-enough message. */
    LOW_INTAKE,
    /** The target was typed below the floor twice: support info. */
    BELOW_FLOOR_EDITS,
    /** BMI went under 18.5 on a Lose goal, so the goal switched to Maintain: a kind note. */
    GOAL_SWITCHED,
}

/** When a flag kind was last shown and whether that showing was dismissed (the `flag_shown` row). */
data class FlagRecord(val lastShownAt: Long, val dismissedAt: Long?)

/**
 * Which gentle flags hold, and the 14-day throttle. Flags are non-blocking cards, never accent or error colours,
 * dismissible, and each kind shows at most once per 14 days. Weight gain on a Lose goal is never flagged.
 */
object GentleFlags {
    const val FAST_LOSS_PCT_PER_WEEK = 1.0
    const val FAST_LOSS_WEEKS = 3
    /** Weigh-ins (the start's included) the 3 weeks must hold before fast loss can show. */
    const val FAST_LOSS_MIN_WEIGH_INS = 3
    const val LOW_INTAKE_DAYS = 5
    const val LOW_INTAKE_OF = 7
    /** Complete days are looked for this far back for LOW_INTAKE. */
    const val LOW_INTAKE_LOOKBACK = 14
    const val BELOW_FLOOR_EDITS = 2
    const val GAP_MS = Safety.FLAG_GAP_DAYS * 86_400_000L

    /**
     * Trend loss over 1% of body weight a week, averaged over the last 3 weeks: the trend 21 days before the last
     * weigh-in against the last trend, with the last weigh-in in the past week (old data doesn't flag). The start
     * must be recent ([Trend.startAt]): a full 3 weeks of data, at least [FAST_LOSS_MIN_WEIGH_INS] weigh-ins in it
     * and no gap inside, so a setup weigh-in months ago never makes a "losing fast" card.
     */
    fun fastLoss(trend: List<TrendPoint>, today: Long): Boolean {
        val last = trend.lastOrNull() ?: return false
        if (today - last.day > 7) return false
        val start = Trend.startAt(trend, last.day - FAST_LOSS_WEEKS * 7) ?: return false
        val span = last.day - start.day
        if (span < FAST_LOSS_WEEKS * 7 || start.trend <= 0) return false
        val inside = trend.filter { it.day > start.day && it.day <= last.day }
        if (inside.any { it.gapBefore } || inside.size + 1 < FAST_LOSS_MIN_WEIGH_INS) return false
        val lossPctPerWeek = (start.trend - last.trend) / start.trend * 100 / (span / 7.0)
        return lossPctPerWeek > FAST_LOSS_PCT_PER_WEEK
    }

    /**
     * Intake below [floorKcal] on at least 5 of the last 7 complete days (today left out: it isn't over). Days
     * further back than 14 days don't count, and fewer than 7 complete days never flag.
     */
    fun lowIntake(days: List<DayIntake>, floorKcal: Int, today: Long): Boolean {
        val recent = days.filter { it.complete && it.day < today && it.day >= today - LOW_INTAKE_LOOKBACK }
            .distinctBy { it.day }.sortedByDescending { it.day }.take(LOW_INTAKE_OF)
        if (recent.size < LOW_INTAKE_OF) return false
        return recent.count { it.kcal < floorKcal } >= LOW_INTAKE_DAYS
    }

    /** The target was typed below the floor at least twice since this flag was last shown. */
    fun belowFloorEdits(count: Int): Boolean = count >= BELOW_FLOOR_EDITS

    /**
     * Whether a flag that holds is on screen: never shown, shown and not dismissed yet, or 14 days since it was
     * last shown. A dismissed flag stays away until then.
     */
    fun visible(record: FlagRecord?, now: Long): Boolean =
        record == null || record.dismissedAt == null || now - record.lastShownAt >= GAP_MS

    /** A new showing starts (the record gets [now] and no dismissal): never shown, or 14 days since. */
    fun startsShowing(record: FlagRecord?, now: Long): Boolean = record == null || now - record.lastShownAt >= GAP_MS
}
