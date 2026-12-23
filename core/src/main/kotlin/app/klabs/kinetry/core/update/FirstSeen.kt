package app.klabs.kinetry.core.update

/**
 * The day this install first saw any update (docs/release-checklist.md "In-app updates"), kept so that a run of
 * weekly releases can't keep resetting Play's staleness count. The app stores it (FirstSeenStore) and changes it
 * only through these functions, before any guard or snooze logic runs.
 *
 * - Set on the first UPDATE_AVAILABLE and kept across newer releases.
 * - Cleared once the installed version code reaches [versionCode] (the update happened).
 * - Cleared after [CLEAR_AFTER] "no update" answers in a row on different days (a halted rollout or a pulled
 *   release), so an old date can't turn the next release into an instant forced update. One answer alone doesn't
 *   clear it, and neither do two on the same day (a cold-start and a Home check seconds apart).
 * - A day in the future (the clock was ahead when it was set) is pulled back to today at the next answer, so a
 *   wrong clock can't delay the forced update.
 */
data class FirstSeen(
    val epochDay: Long? = null,
    val versionCode: Long? = null,
    val notAvailableStreak: Int = 0,
    /** The day of the last "no update" answer that counted toward [notAvailableStreak]. */
    val lastNotAvailableDay: Long? = null,
) {
    /** Play reported an update to [availableVersionCode] on [today]. */
    fun onAvailable(availableVersionCode: Long, today: Long): FirstSeen = when {
        epochDay == null -> FirstSeen(today, availableVersionCode)
        epochDay > today -> copy(epochDay = today, notAvailableStreak = 0, lastNotAvailableDay = null)
        else -> copy(notAvailableStreak = 0, lastNotAvailableDay = null)
    }

    /** Play reported no update on [today]. Only one answer a day counts. */
    fun onNotAvailable(today: Long): FirstSeen {
        if (epochDay == null) return this
        if (lastNotAvailableDay == today) return this
        val streak = notAvailableStreak + 1
        return if (streak >= CLEAR_AFTER) FirstSeen() else copy(notAvailableStreak = streak, lastNotAvailableDay = today)
    }

    /** The app runs as [installedVersionCode]: clears once that reaches the update first seen. */
    fun onInstalled(installedVersionCode: Long): FirstSeen =
        if (versionCode != null && installedVersionCode >= versionCode) FirstSeen() else this

    companion object {
        const val CLEAR_AFTER = 2
    }
}
