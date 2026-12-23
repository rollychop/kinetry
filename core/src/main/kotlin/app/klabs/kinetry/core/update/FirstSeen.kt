package app.klabs.kinetry.core.update

/**
 * The day this install first saw any update (docs/release-checklist.md "In-app updates"), kept so that a run of
 * weekly releases can't keep resetting Play's staleness count. The app stores it (FirstSeenStore) and changes it
 * only through these functions, before any guard or snooze logic runs.
 *
 * - Set on the first UPDATE_AVAILABLE and kept across newer releases.
 * - Cleared once the installed version code reaches [versionCode] (the update happened).
 * - Cleared after [CLEAR_AFTER] "no update" answers in a row (a halted rollout or a pulled release), so an old
 *   date can't turn the next release into an instant forced update. One answer alone doesn't clear it.
 */
data class FirstSeen(
    val epochDay: Long? = null,
    val versionCode: Long? = null,
    val notAvailableStreak: Int = 0,
) {
    /** Play reported an update to [availableVersionCode] on [today]. */
    fun onAvailable(availableVersionCode: Long, today: Long): FirstSeen =
        if (epochDay == null) FirstSeen(today, availableVersionCode, 0) else copy(notAvailableStreak = 0)

    /** Play reported no update. */
    fun onNotAvailable(): FirstSeen {
        if (epochDay == null) return this
        val streak = notAvailableStreak + 1
        return if (streak >= CLEAR_AFTER) FirstSeen() else copy(notAvailableStreak = streak)
    }

    /** The app runs as [installedVersionCode]: clears once that reaches the update first seen. */
    fun onInstalled(installedVersionCode: Long): FirstSeen =
        if (versionCode != null && installedVersionCode >= versionCode) FirstSeen() else this

    companion object {
        const val CLEAR_AFTER = 2
    }
}
