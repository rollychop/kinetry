package app.klabs.kinetry.core.update

import app.klabs.kinetry.core.update.UpdateDecision.Countdown
import app.klabs.kinetry.core.update.UpdateDecision.Forced
import app.klabs.kinetry.core.update.UpdateDecision.ForcedUnavailable
import app.klabs.kinetry.core.update.UpdateDecision.SettingsDot
import app.klabs.kinetry.core.update.UpdateDecision.SoftCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The in-app update policy, table-driven (critique "Tests": every priority, N at each day boundary). */
class UpdatePolicyTest {
    private val today = 20_000L

    /** An update first seen [days] days ago, nothing else going on. */
    private fun input(days: Int, priority: Int = 0, staleness: Int? = null) = UpdateInput(
        today = today, availability = Availability.AVAILABLE, priority = priority,
        stalenessDays = staleness, firstSeenEpochDay = today - days,
    )

    private fun decide(i: UpdateInput) = UpdatePolicy.decide(i)

    @Test fun priorityTableOnlyGetsStricter() {
        assertEquals(listOf(14, 14, 14, 7, 3, 0), (0..5).map { UpdatePolicy.forceAfterDays(it) })
        // A default looser than 14 is still capped by the stricter priorities; a stricter default wins everywhere.
        assertEquals(listOf(30, 30, 30, 7, 3, 0), (0..5).map { UpdatePolicy.forceAfterDays(it, 30) })
        assertEquals(listOf(2, 2, 2, 2, 2, 0), (0..5).map { UpdatePolicy.forceAfterDays(it, 2) })
        // Out-of-range answers never loosen it.
        assertEquals(14, UpdatePolicy.forceAfterDays(-1))
        assertEquals(0, UpdatePolicy.forceAfterDays(9))
        for (p in 0..4) assertTrue(UpdatePolicy.forceAfterDays(p + 1) <= UpdatePolicy.forceAfterDays(p), "priority ${p + 1}")
    }

    @Test fun priorities0To2BehaveTheSame() {
        for (day in listOf(-1, 0, 1, 2, 3, 10, 11, 13, 14, 44)) {
            val r = (0..2).map { decide(input(day, it)) }.toSet()
            assertEquals(1, r.size, "day $day: $r")
        }
    }

    @Test fun phasesFromOneFormula() {
        // n → (soft start, countdown start)
        val table = mapOf(14 to (3 to 11), 7 to (2 to 4), 3 to (0 to 0), 0 to (0 to 0), 1 to (0 to 0), 5 to (2 to 2), 8 to (3 to 5))
        for ((n, p) in table) {
            assertEquals(p.first, UpdatePolicy.softStart(n), "soft $n")
            assertEquals(p.second, UpdatePolicy.countdownStart(n), "countdown $n")
        }
    }

    /** Each N at days −1, 0, 1, 2, 3, N−4, N−3, N−1, N, N+30. */
    @Test fun everyNAtEachDay() {
        val byPriority = mapOf(0 to 14, 3 to 7, 4 to 3, 5 to 0)
        for ((priority, n) in byPriority) {
            for (day in listOf(-1, 0, 1, 2, 3, n - 4, n - 3, n - 1, n, n + 30).distinct()) {
                val got = decide(input(day, priority))
                val d = day.coerceAtLeast(0)
                val want: UpdateDecision = when {
                    d >= n -> Forced(ForcedMode.READY)
                    d >= UpdatePolicy.countdownStart(n) -> Countdown(n - d)
                    d >= UpdatePolicy.softStart(n) -> SoftCard(n - d)
                    else -> SettingsDot
                }
                assertEquals(want, got, "priority $priority (N=$n) day $day")
            }
        }
    }

    @Test fun fourteenDayDefaultSpelledOut() {
        assertEquals(SettingsDot, decide(input(0)))
        assertEquals(SettingsDot, decide(input(2)))
        assertEquals(SoftCard(11), decide(input(3)))
        assertEquals(SoftCard(4), decide(input(10)))
        assertEquals(Countdown(3), decide(input(11)))
        assertEquals(Countdown(1), decide(input(13)))
        assertEquals(Forced(ForcedMode.READY), decide(input(14)))
        assertEquals(Forced(ForcedMode.READY), decide(input(44)))
    }

    @Test fun stalenessAndLocalDateTakeTheLarger() {
        // Staleness null, local only.
        assertEquals(Countdown(3), decide(input(11, staleness = null)))
        // Staleness behind the local date (a newer release reset Play's count): the local date wins.
        assertEquals(Forced(ForcedMode.READY), decide(input(15, staleness = 1)))
        // Local date behind staleness (the app wasn't opened when Play learned of it): staleness wins.
        assertEquals(Forced(ForcedMode.READY), decide(input(0, staleness = 20)))
        assertEquals(14, UpdatePolicy.effectiveDays(14, null, today))
        assertEquals(0, UpdatePolicy.effectiveDays(null, null, today))
    }

    @Test fun clockMovedBackIsClampedAndForwardCounts() {
        // First seen "tomorrow" (the clock went back): 0 days, never negative.
        assertEquals(0, UpdatePolicy.effectiveDays(null, today + 5, today))
        assertEquals(SettingsDot, decide(input(-5)))
        // Clock moved forward a month: forced (only the user's own update moves earlier).
        assertEquals(Forced(ForcedMode.READY), decide(input(30)))
        assertEquals(0, UpdatePolicy.effectiveDays(-3, null, today))
    }

    @Test fun snoozeIsCappedAtTheCountdownStart() {
        // Day 3: Later hides it for 3 days.
        assertEquals(today + 3, UpdatePolicy.snoozeUntil(today, 3, 14))
        // Day 10: Later can hide it only until the countdown starts tomorrow (day 11).
        assertEquals(today + 1, UpdatePolicy.snoozeUntil(today, 10, 14))
        // Countdown already on: no snooze at all.
        assertEquals(today, UpdatePolicy.snoozeUntil(today, 11, 14))
        assertEquals(today, UpdatePolicy.snoozeUntil(today, 2, 3))
        // A snooze from day 10 ends at day 11, and the countdown shows then.
        val later = input(10).copy(snoozedUntil = UpdatePolicy.snoozeUntil(today, 10, 14))
        assertEquals(SettingsDot, decide(later))
        assertEquals(Countdown(3), decide(later.copy(today = today + 1, firstSeenEpochDay = later.firstSeenEpochDay)))
        // Even a stale, too-long snooze can't hide the countdown.
        assertEquals(Countdown(2), decide(input(12).copy(snoozedUntil = today + 30)))
    }

    @Test fun countdownIsDismissibleForTheDayOnly() {
        val dismissed = input(12).copy(dismissedOn = today)
        assertEquals(SettingsDot, decide(dismissed))
        assertEquals(Countdown(1), decide(dismissed.copy(today = today + 1)))
    }

    @Test fun oneSurfacePerDay() {
        // Put away today: the soft card, countdown and failed card all stay away until tomorrow.
        assertEquals(SettingsDot, decide(input(5).copy(dismissedOn = today)))
        assertEquals(SettingsDot, decide(input(5).copy(install = InstallState.FAILED, dismissedOn = today)))
        assertEquals(UpdateDecision.Failed, decide(input(5).copy(install = InstallState.FAILED, dismissedOn = today - 1)))
        // The forced screen still wins on the day it is due.
        assertEquals(Forced(ForcedMode.READY), decide(input(14).copy(dismissedOn = today)))
    }

    @Test fun guardSuppressesEverySurface() {
        val states = listOf(
            input(0), input(5), input(12), input(14), input(5).copy(install = InstallState.DOWNLOADED),
            input(14).copy(install = InstallState.DOWNLOADED), input(5).copy(install = InstallState.DOWNLOADING),
            input(20).copy(checkFailed = true), input(2).copy(availability = Availability.IMMEDIATE_IN_PROGRESS),
        )
        for (s in states) assertEquals(UpdateDecision.None, decide(s.copy(sessionActive = true)), "$s")
    }

    @Test fun noUpdateShowsNothing() {
        assertEquals(UpdateDecision.None, decide(input(30).copy(availability = Availability.NOT_AVAILABLE)))
        assertEquals(UpdateDecision.None, decide(input(30).copy(availability = Availability.UNKNOWN)))
    }

    @Test fun eachFailedPreconditionGivesForcedUnavailable() {
        for (b in Blocker.entries - Blocker.NEEDS_STORE) {
            assertEquals(ForcedUnavailable(b), decide(input(14).copy(blockers = setOf(b))), "$b")
        }
        assertEquals(ForcedUnavailable(Blocker.OFFLINE), decide(input(14).copy(checkFailed = true)))
        // Needing the store isn't a way out: the screen opens Play instead.
        assertEquals(Forced(ForcedMode.OPEN_PLAY), decide(input(14).copy(blockers = setOf(Blocker.NEEDS_STORE))))
        // A real blocker wins over "open Play" (storage must be freed first).
        assertEquals(ForcedUnavailable(Blocker.LOW_STORAGE), decide(input(14).copy(blockers = setOf(Blocker.NEEDS_STORE, Blocker.LOW_STORAGE))))
        // Before day N a blocker changes nothing.
        assertEquals(SoftCard(9), decide(input(5).copy(blockers = setOf(Blocker.LOW_BATTERY))))
    }

    @Test fun continueForNowHidesTheScreenUntilTheNextCheck() {
        assertEquals(SettingsDot, decide(input(14).copy(blockers = setOf(Blocker.LOW_BATTERY), continuedForNow = true)))
        assertEquals(SettingsDot, decide(input(14).copy(checkFailed = true, continuedForNow = true)))
    }

    @Test fun downloadStates() {
        assertEquals(Forced(ForcedMode.RESTART), decide(input(14).copy(install = InstallState.DOWNLOADED)))
        assertEquals(Forced(ForcedMode.RESTART), decide(input(40).copy(install = InstallState.DOWNLOADED, continuedForNow = true)))
        assertEquals(Forced(ForcedMode.DOWNLOADING), decide(input(14).copy(install = InstallState.DOWNLOADING)))
        assertEquals(Forced(ForcedMode.DOWNLOADING), decide(input(14).copy(install = InstallState.PENDING)))
        assertEquals(UpdateDecision.Restart, decide(input(5).copy(install = InstallState.DOWNLOADED)))
        // The restart row is the user's own action: it shows even when cards were put away today.
        assertEquals(UpdateDecision.Restart, decide(input(1).copy(install = InstallState.DOWNLOADED, dismissedOn = today)))
        assertEquals(UpdateDecision.Downloading, decide(input(1).copy(install = InstallState.DOWNLOADING)))
        // Downloaded is enough to show the row even if Play's availability answer is stale.
        assertEquals(UpdateDecision.Restart, decide(input(1).copy(availability = Availability.NOT_AVAILABLE, install = InstallState.DOWNLOADED)))
    }

    @Test fun immediateInProgressResumes() {
        assertEquals(Forced(ForcedMode.READY), decide(input(1).copy(availability = Availability.IMMEDIATE_IN_PROGRESS)))
    }

    @Test fun neverOnTheFirstLaunchAfterOnboardingButForcedWinsNextLaunch() {
        val first = input(20).copy(firstLaunchAfterOnboarding = true)
        assertEquals(SettingsDot, decide(first))
        assertEquals(SettingsDot, decide(input(5).copy(firstLaunchAfterOnboarding = true)))
        assertEquals(Forced(ForcedMode.READY), decide(first.copy(firstLaunchAfterOnboarding = false)))
    }

    @Test fun neverOverAnotherDialog() {
        assertEquals(SettingsDot, decide(input(20).copy(otherOverlay = true)))
        assertEquals(SettingsDot, decide(input(5).copy(otherOverlay = true)))
    }

    @Test fun criticalReleaseForcesAtTheNextSafeMoment() {
        assertEquals(Forced(ForcedMode.READY), decide(input(0, priority = 5)))
        assertEquals(UpdateDecision.None, decide(input(0, priority = 5).copy(sessionActive = true)))
    }

    // ---- Fix round 1 ------------------------------------------------------------------------------------------

    @Test fun closedOrFailedPlayScreensLetTheUserGoAfterTwoTries() {
        assertEquals(Forced(ForcedMode.READY), decide(input(20).copy(failedAttempts = 1)))
        assertEquals(ForcedUnavailable(Blocker.NOT_NOW), decide(input(20).copy(failedAttempts = UpdatePolicy.MAX_FAILED_ATTEMPTS)))
        // ...an immediate flow left open too, and a download that stalled offline.
        assertEquals(ForcedUnavailable(Blocker.NOT_NOW), decide(input(2).copy(availability = Availability.IMMEDIATE_IN_PROGRESS, failedAttempts = 2)))
        // A finished download still only needs the restart.
        assertEquals(Forced(ForcedMode.RESTART), decide(input(20).copy(install = InstallState.DOWNLOADED, failedAttempts = 5)))
        // Never before day N.
        assertTrue(decide(input(5).copy(failedAttempts = 5)) !is ForcedUnavailable)
    }

    @Test fun openPlayStoreIsBoundedByTheSameTries() {
        val store = input(20).copy(blockers = setOf(Blocker.NEEDS_STORE))
        assertEquals(Forced(ForcedMode.OPEN_PLAY), decide(store.copy(failedAttempts = 1)))
        assertEquals(ForcedUnavailable(Blocker.NOT_NOW), decide(store.copy(failedAttempts = UpdatePolicy.MAX_FAILED_ATTEMPTS)))
    }

    @Test fun aFinishedDownloadBeatsAnImmediateFlowLeftOpen() {
        assertEquals(Forced(ForcedMode.RESTART), decide(input(1).copy(availability = Availability.IMMEDIATE_IN_PROGRESS, install = InstallState.DOWNLOADED)))
    }

    @Test fun playUnreachableIsNotCalledOffline() {
        assertEquals(ForcedUnavailable(Blocker.PLAY_UNREACHABLE), decide(input(20).copy(checkFailed = true, blockers = setOf(Blocker.PLAY_UNREACHABLE, Blocker.OFFLINE))))
        assertEquals(ForcedUnavailable(Blocker.OFFLINE), decide(input(20).copy(checkFailed = true)))
    }
}
