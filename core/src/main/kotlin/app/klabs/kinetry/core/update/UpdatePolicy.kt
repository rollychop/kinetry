package app.klabs.kinetry.core.update

import kotlin.math.max
import kotlin.math.min

/**
 * When a Play install is asked to update, and how firmly (docs/release-checklist.md "In-app updates").
 * Pure Kotlin, no Android types: the Play part (:core:update) turns what Play reports into an [UpdateInput],
 * this decides which one surface the app shows.
 *
 * The rule the owner asked for: no Play install stays on an outdated build for more than N days after it first
 * saw any update, N = 14 by default. Higher Play priority only makes N shorter. This table is in every installed
 * copy, so it must never change meaning: never add a priority that loosens it.
 */
object UpdatePolicy {
    /** N when the release asked for nothing stricter (`BuildConfig.UPDATE_FORCE_AFTER_DAYS`). */
    const val DEFAULT_FORCE_AFTER_DAYS = 14

    /** How long "Later" hides the soft card, at most (and never past the countdown start). */
    const val SNOOZE_DAYS = 3

    /** Closed or failed Play update screens (immediate flows) before the forced screen offers "Continue for now". */
    const val MAX_FAILED_ATTEMPTS = 2

    /** Days of countdown before N (the countdown starts at N − 3, clamped to 0). */
    const val COUNTDOWN_DAYS = 3

    /**
     * N for Play's in-app update priority: 0–2 → [defaultDays], 3 → 7, 4 → 3, 5 → 0 (the next safe moment).
     * Only ever stricter: a priority never gives more days than [defaultDays].
     */
    fun forceAfterDays(priority: Int, defaultDays: Int = DEFAULT_FORCE_AFTER_DAYS): Int {
        val d = defaultDays.coerceAtLeast(0)
        return when {
            priority >= 5 -> 0
            priority == 4 -> min(d, 3)
            priority == 3 -> min(d, 7)
            else -> d
        }
    }

    /** The first day of the countdown for [n]: N − 3, at least 0. */
    fun countdownStart(n: Int): Int = max(0, n - COUNTDOWN_DAYS)

    /** The first day of the soft card for [n]: day 0 when N ≤ 3, day 2 when N ≤ 7, else day 3. */
    fun softStart(n: Int): Int = when {
        n <= 3 -> 0
        n <= 7 -> 2
        else -> 3
    }

    /**
     * Days this install has been behind: the larger of Play's staleness (days since Play on this phone learned of
     * the update; null = 0) and the days since the app itself first saw any update. Never negative (a clock moved
     * back only delays the user's own update).
     */
    fun effectiveDays(stalenessDays: Int?, firstSeenEpochDay: Long?, today: Long): Int {
        val local = firstSeenEpochDay?.let { (today - it).coerceIn(0, Int.MAX_VALUE.toLong()).toInt() } ?: 0
        return max(stalenessDays ?: 0, local).coerceAtLeast(0)
    }

    /**
     * The epoch day "Later" hides the soft card until: [SNOOZE_DAYS] days on, but never past the day the countdown
     * starts. Returns [today] (no snooze) when the countdown has already started: it can only be dismissed for the day.
     */
    fun snoozeUntil(today: Long, effectiveDays: Int, n: Int): Long {
        val toCountdown = countdownStart(n) - effectiveDays
        if (toCountdown <= 0) return today
        return today + min(SNOOZE_DAYS, toCountdown)
    }

    /** The one update surface to show now for [input]. */
    fun decide(input: UpdateInput): UpdateDecision {
        val downloaded = input.install == InstallState.DOWNLOADED
        val downloading = input.install == InstallState.DOWNLOADING || input.install == InstallState.PENDING ||
            input.install == InstallState.INSTALLING
        val available = input.availability == Availability.AVAILABLE ||
            input.availability == Availability.IMMEDIATE_IN_PROGRESS || downloaded || downloading
        if (!available) return UpdateDecision.None
        // Never during a workout, camera coach, timer or diet edit: not even the dot.
        if (input.sessionActive) return UpdateDecision.None
        // Never on top of onboarding, the What's-new sheet or another dialog.
        if (input.otherOverlay) return UpdateDecision.SettingsDot

        val n = forceAfterDays(input.priority, input.defaultForceAfterDays)
        val days = effectiveDays(input.stalenessDays, input.firstSeenEpochDay, input.today)
        val quietToday = input.dismissedOn == input.today
        // An immediate flow this app started and Play still holds: it comes back whatever the day.
        val immediate = input.availability == Availability.IMMEDIATE_IN_PROGRESS

        if (days >= n || immediate) {
            // Forced phase. A finished download only needs the restart (no network needed).
            if (downloaded) return UpdateDecision.Forced(ForcedMode.RESTART)
            if (input.continuedForNow) return UpdateDecision.SettingsDot
            if (input.firstLaunchAfterOnboarding && !immediate) return UpdateDecision.SettingsDot
            // Never trap anyone: a check that didn't reach Play lets the user go, even with a download under way
            // (it can't move offline) or an immediate flow left open. Play itself missing beats "offline".
            if (input.checkFailed) {
                return UpdateDecision.ForcedUnavailable(if (Blocker.PLAY_UNREACHABLE in input.blockers) Blocker.PLAY_UNREACHABLE else Blocker.OFFLINE)
            }
            // Play's update screen was closed or failed MAX_FAILED_ATTEMPTS times (Play may answer from its cache
            // while offline): the update can't happen now.
            if (input.failedAttempts >= MAX_FAILED_ATTEMPTS) return UpdateDecision.ForcedUnavailable(Blocker.NOT_NOW)
            if (immediate) return UpdateDecision.Forced(ForcedMode.READY)
            if (downloading) return UpdateDecision.Forced(ForcedMode.DOWNLOADING)
            // A real blocker (storage, battery) comes first: opening Play wouldn't get past it either.
            Blocker.entries.firstOrNull { it != Blocker.NEEDS_STORE && it in input.blockers }?.let { return UpdateDecision.ForcedUnavailable(it) }
            if (Blocker.NEEDS_STORE in input.blockers) return UpdateDecision.Forced(ForcedMode.OPEN_PLAY)
            return UpdateDecision.Forced(ForcedMode.READY)
        }
        // Soft phases. What the user started (a download, a restart) always shows.
        if (downloaded) return UpdateDecision.Restart
        if (downloading) return UpdateDecision.Downloading
        if (input.firstLaunchAfterOnboarding) return UpdateDecision.SettingsDot
        if (days >= countdownStart(n)) {
            return if (quietToday) UpdateDecision.SettingsDot else UpdateDecision.Countdown(n - days)
        }
        if (input.install == InstallState.FAILED || input.install == InstallState.CANCELED) {
            return if (quietToday) UpdateDecision.SettingsDot else UpdateDecision.Failed
        }
        if (days >= softStart(n)) {
            val snoozed = input.snoozedUntil != null && input.today < input.snoozedUntil
            return if (snoozed || quietToday) UpdateDecision.SettingsDot else UpdateDecision.SoftCard(n - days)
        }
        return UpdateDecision.SettingsDot
    }
}

/**
 * What Play says about an update, as last read. [IMMEDIATE_IN_PROGRESS] is Play's DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
 * for an immediate flow this app started (the controller remembers that); the same answer for a flexible download
 * is read as [AVAILABLE] with its install state, so a soft-card download never turns into the forced screen.
 */
enum class Availability { UNKNOWN, NOT_AVAILABLE, AVAILABLE, IMMEDIATE_IN_PROGRESS }

/** The flexible download's state (Play's InstallStatus). */
enum class InstallState { NONE, PENDING, DOWNLOADING, DOWNLOADED, INSTALLING, INSTALLED, FAILED, CANCELED }

/**
 * Why Play can't run the update right now. In order of what the forced screen says first.
 * [NEEDS_STORE] is not a reason to let the user go: the Play Store app can still update, so the forced screen
 * offers "Open Play Store" instead of "Continue for now".
 */
enum class Blocker { OFFLINE, PLAY_UNREACHABLE, LOW_STORAGE, LOW_BATTERY, NOT_NOW, NEEDS_STORE }

/** The forced screen's main action. */
enum class ForcedMode { READY, DOWNLOADING, RESTART, OPEN_PLAY }

/** Everything [UpdatePolicy.decide] looks at. Days are epoch days in the user's time zone. */
data class UpdateInput(
    val today: Long,
    val availability: Availability,
    val install: InstallState = InstallState.NONE,
    /** Play's in-app update priority, 0–5. */
    val priority: Int = 0,
    val stalenessDays: Int? = null,
    val firstSeenEpochDay: Long? = null,
    val defaultForceAfterDays: Int = UpdatePolicy.DEFAULT_FORCE_AFTER_DAYS,
    /** True while a workout, camera coach, timer, diet edit, import/export or Health Connect flow is on. */
    val sessionActive: Boolean = false,
    /** True while onboarding, the What's-new sheet or another dialog is showing. */
    val otherOverlay: Boolean = false,
    /** Why an immediate update can't run now (Play's failed preconditions and install errors). */
    val blockers: Set<Blocker> = emptySet(),
    /** The last check didn't reach Play (offline, timed out); [availability] is the last known answer. */
    val checkFailed: Boolean = false,
    /** "Later" on the soft card hides it until this epoch day. */
    val snoozedUntil: Long? = null,
    /** The day an update card was last put away (Later, or the countdown dismissed for the day). */
    val dismissedOn: Long? = null,
    /**
     * Immediate flows (the forced screen's Update now) that Play closed or failed in this run of the app. At
     * [UpdatePolicy.MAX_FAILED_ATTEMPTS] the forced screen says why and offers "Continue for now".
     */
    val failedAttempts: Int = 0,
    /** "Continue for now" was chosen on the forced screen since the last check. */
    val continuedForNow: Boolean = false,
    /** The first launch after onboarding: nothing but the dot (the forced screen waits for the next launch). */
    val firstLaunchAfterOnboarding: Boolean = false,
)

/** The one update surface to show. */
sealed interface UpdateDecision {
    /** No update (or not a Play install, or a session is on). */
    data object None : UpdateDecision

    /** Only the dot on Settings and the row in Settings → About. */
    data object SettingsDot : UpdateDecision

    /** The soft card on Home: Update / Later. */
    data class SoftCard(val daysLeft: Int) : UpdateDecision

    /** The card in its last days: "Please update within N days"; dismissible for the day only. */
    data class Countdown(val daysLeft: Int) : UpdateDecision

    /** The card with the download's progress. */
    data object Downloading : UpdateDecision

    /** The card after a failed or cancelled download: "Try again". */
    data object Failed : UpdateDecision

    /** The persistent "Restart to finish" row on Home. */
    data object Restart : UpdateDecision

    /** The full-screen update that can't be skipped. */
    data class Forced(val mode: ForcedMode) : UpdateDecision

    /** The full-screen update when it truly can't happen now: says why, with "Continue for now". */
    data class ForcedUnavailable(val reason: Blocker) : UpdateDecision
}
