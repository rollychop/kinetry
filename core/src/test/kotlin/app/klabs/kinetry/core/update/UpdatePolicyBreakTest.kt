package app.klabs.kinetry.core.update

import app.klabs.kinetry.core.update.UpdateDecision.Countdown
import app.klabs.kinetry.core.update.UpdateDecision.Forced
import app.klabs.kinetry.core.update.UpdateDecision.ForcedUnavailable
import app.klabs.kinetry.core.update.UpdateDecision.SettingsDot
import app.klabs.kinetry.core.update.UpdateDecision.SoftCard
import org.junit.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Tester pass on the in-app update policy (wip/updates): tries to break the table across every priority and day,
 * the snooze cap, the clock moving, and which forced states may be left with "Continue for now".
 */
class UpdatePolicyBreakTest {
    private val today = 20_000L

    private fun input(
        days: Int,
        priority: Int = 0,
        staleness: Int? = null,
        install: InstallState = InstallState.NONE,
        availability: Availability = Availability.AVAILABLE,
        blockers: Set<Blocker> = emptySet(),
        checkFailed: Boolean = false,
        continued: Boolean = false,
        snoozedUntil: Long? = null,
        dismissedOn: Long? = null,
        defaultDays: Int = UpdatePolicy.DEFAULT_FORCE_AFTER_DAYS,
    ) = UpdateInput(
        today = today, availability = availability, install = install, priority = priority, stalenessDays = staleness,
        firstSeenEpochDay = today - days, defaultForceAfterDays = defaultDays, blockers = blockers,
        checkFailed = checkFailed, continuedForNow = continued, snoozedUntil = snoozedUntil, dismissedOn = dismissedOn,
    )

    private fun decide(i: UpdateInput) = UpdatePolicy.decide(i)

    /** How firm a decision is, for the "never gets softer as days pass" check. */
    private fun firmness(d: UpdateDecision) = when (d) {
        UpdateDecision.None -> 0
        SettingsDot -> 1
        is SoftCard -> 2
        is Countdown -> 3
        else -> 4
    }

    // ---- Priority table ------------------------------------------------------------------------------------

    @Test fun priorityTableForEveryDefault() {
        val expected = mapOf(
            14 to listOf(14, 14, 14, 7, 3, 0),
            7 to listOf(7, 7, 7, 7, 3, 0),
            3 to listOf(3, 3, 3, 3, 3, 0),
            1 to listOf(1, 1, 1, 1, 1, 0),
            0 to listOf(0, 0, 0, 0, 0, 0),
            -5 to listOf(0, 0, 0, 0, 0, 0),
        )
        for ((d, want) in expected) assertEquals(want, (0..5).map { UpdatePolicy.forceAfterDays(it, d) }, "default $d")
    }

    @Test fun noPriorityEverGivesMoreDaysThanTheDefault() {
        for (d in listOf(0, 1, 3, 7, 14, 30)) for (p in -100..100) {
            assertTrue(UpdatePolicy.forceAfterDays(p, d) <= d, "priority $p default $d")
            assertTrue(UpdatePolicy.forceAfterDays(p + 1, d) <= UpdatePolicy.forceAfterDays(p, d), "monotone at $p default $d")
        }
    }

    // ---- Every priority × every day -------------------------------------------------------------------------

    /** The full grid: what each priority shows on each day, from a clock behind first-seen to a month past N. */
    @Test fun everyPriorityOnEveryDay() {
        for (p in 0..5) {
            val n = UpdatePolicy.forceAfterDays(p)
            for (day in -5..n + 30) {
                val d = decide(input(day, p))
                val eff = maxOf(day, 0)
                val want: UpdateDecision = when {
                    eff >= n -> Forced(ForcedMode.READY)
                    eff >= UpdatePolicy.countdownStart(n) -> Countdown(n - eff)
                    eff >= UpdatePolicy.softStart(n) -> SoftCard(n - eff)
                    else -> SettingsDot
                }
                assertEquals(want, d, "priority $p (N=$n) day $day")
            }
        }
    }

    @Test fun theSameGridThroughPlayStalenessAlone() {
        for (p in 0..5) {
            val n = UpdatePolicy.forceAfterDays(p)
            for (s in 0..n + 5) {
                val viaStaleness = decide(input(0, p, staleness = s).copy(firstSeenEpochDay = null))
                val viaLocal = decide(input(s, p))
                assertEquals(viaLocal, viaStaleness, "priority $p staleness $s")
            }
        }
    }

    @Test fun aSurfaceNeverGetsSofterAsDaysPass() {
        for (p in 0..5) for (d in listOf(14, 7, 3, 1, 0)) {
            var last = 0
            for (day in 0..40) {
                val f = firmness(decide(input(day, p, defaultDays = d)))
                assertTrue(f >= last, "priority $p default $d day $day went from $last to $f")
                last = f
            }
        }
    }

    @Test fun countdownSaysOneToThreeDaysAndNeverZero() {
        for (d in 0..30) for (p in 0..5) for (day in 0..d + 5) {
            val r = decide(input(day, p, defaultDays = d))
            if (r is Countdown) assertTrue(r.daysLeft in 1..UpdatePolicy.COUNTDOWN_DAYS, "default $d priority $p day $day: $r")
            if (r is SoftCard) assertTrue(r.daysLeft > UpdatePolicy.COUNTDOWN_DAYS || r.daysLeft >= 1, "default $d day $day: $r")
        }
    }

    @Test fun theForcedDayIsExactlyN() {
        for (p in 0..5) {
            val n = UpdatePolicy.forceAfterDays(p)
            assertIs<Forced>(decide(input(n, p)), "priority $p day N")
            if (n > 0) assertTrue(decide(input(n - 1, p)) !is Forced, "priority $p day N-1")
        }
    }

    // ---- Priority carried from skipped versions -------------------------------------------------------------

    /** Play reports one priority for the newest update; a priority-5 release first seen today forces at once. */
    @Test fun aHighPriorityReleaseFirstSeenTodayForcesNow() {
        assertEquals(Forced(ForcedMode.READY), decide(input(0, 5)))
        // ...but never on the first launch after onboarding, never mid-session, never over a dialog.
        assertEquals(SettingsDot, decide(input(0, 5).copy(firstLaunchAfterOnboarding = true)))
        assertEquals(UpdateDecision.None, decide(input(0, 5).copy(sessionActive = true)))
        assertEquals(SettingsDot, decide(input(0, 5).copy(otherOverlay = true)))
    }

    /** A strict release followed by a default one: whatever Play reports, the days already behind still count. */
    @Test fun daysBehindCarryOverWhenTheReportedPriorityDrops() {
        // Day 5 behind at priority 3 (N=7): countdown. Play then reports priority 0 (N=14): still behind 5 days.
        assertEquals(Countdown(2), decide(input(5, 3)))
        assertEquals(SoftCard(9), decide(input(5, 0)))
        // Day 8: forced at priority 3; a lower reported priority (the pipeline carries it forward to avoid this)
        // would give the soft card again. Pinned so a change to the combine rule is noticed.
        assertEquals(Forced(ForcedMode.READY), decide(input(8, 3)))
        assertEquals(SoftCard(6), decide(input(8, 0)))
    }

    // ---- Snooze ---------------------------------------------------------------------------------------------

    @Test fun laterNeverHidesPastTheCountdownForAnyN() {
        for (n in 0..30) for (days in 0..n) {
            val until = UpdatePolicy.snoozeUntil(today, days, n)
            assertTrue(until - today in 0..UpdatePolicy.SNOOZE_DAYS, "n $n days $days: ${until - today}")
            // Walk forward day by day with the snooze in place: the countdown (or force) shows on its first day.
            for (step in 0..n + 2) {
                val day = days + step
                val r = UpdatePolicy.decide(
                    UpdateInput(today + step, Availability.AVAILABLE, firstSeenEpochDay = today - days, defaultForceAfterDays = n, snoozedUntil = until, dismissedOn = today),
                )
                if (day >= UpdatePolicy.countdownStart(n) && step > 0) assertTrue(r is Countdown || r is Forced, "n $n first $days step $step: $r")
            }
        }
    }

    @Test fun aSnoozeSetWhileTheClockWasAheadStillLetsTheCountdownThrough() {
        // "Later" pressed while the phone's clock was 100 days ahead: snoozedUntil is far in the future.
        val far = today + 103
        assertEquals(SettingsDot, decide(input(5, snoozedUntil = far)))
        assertEquals(Countdown(3), decide(input(11, snoozedUntil = far)))
        assertEquals(Forced(ForcedMode.READY), decide(input(14, snoozedUntil = far)))
    }

    @Test fun aDismissalOnAFutureDayDoesntSilenceToday() {
        assertEquals(Countdown(2), decide(input(12, dismissedOn = today + 40)))
        assertEquals(SettingsDot, decide(input(12, dismissedOn = today)))
    }

    // ---- Clock changes --------------------------------------------------------------------------------------

    @Test fun clockMovedBackBeforeFirstSeenCountsZeroNotNegative() {
        assertEquals(0, UpdatePolicy.effectiveDays(null, today + 10, today))
        assertEquals(4, UpdatePolicy.effectiveDays(4, today + 10, today))
        assertEquals(SettingsDot, decide(input(-10)))
        // Play's staleness (its own count) still forces however the phone's clock moves.
        assertEquals(Forced(ForcedMode.READY), decide(input(-10, staleness = 14)))
    }

    @Test fun clockMovedForwardForcesAndMovingItBackUndoesIt() {
        // Pinned: a user who moves the clock forward gets the forced screen; moving it back without Play's
        // staleness puts them back on the soft card. Play's staleness is the guard against clock games.
        assertEquals(Forced(ForcedMode.READY), decide(input(40)))
        assertEquals(SettingsDot, decide(input(1)))
        assertEquals(Forced(ForcedMode.READY), decide(input(1, staleness = 20)))
    }

    @Test fun absurdDaysDontOverflow() {
        assertEquals(Int.MAX_VALUE, UpdatePolicy.effectiveDays(null, Long.MIN_VALUE / 2, today))
        assertEquals(0, UpdatePolicy.effectiveDays(null, Long.MAX_VALUE / 2, today))
        assertEquals(0, UpdatePolicy.effectiveDays(-7, null, today))
        assertIs<Forced>(decide(input(0, staleness = Int.MAX_VALUE)))
    }

    // ---- Forced screen: which states may be left ------------------------------------------------------------

    @Test fun onlyRealBlockersOfferContinueForNow() {
        val d = 20
        assertEquals(Forced(ForcedMode.READY), decide(input(d)))
        assertEquals(ForcedUnavailable(Blocker.OFFLINE), decide(input(d, checkFailed = true)))
        for (b in listOf(Blocker.OFFLINE, Blocker.PLAY_UNREACHABLE, Blocker.LOW_STORAGE, Blocker.LOW_BATTERY, Blocker.NOT_NOW)) {
            assertEquals(ForcedUnavailable(b), decide(input(d, blockers = setOf(b))), "$b")
        }
        // Needing the Play Store app is no escape: it offers "Open Play Store", not "Continue for now".
        assertEquals(Forced(ForcedMode.OPEN_PLAY), decide(input(d, blockers = setOf(Blocker.NEEDS_STORE))))
        // A real blocker wins over needing the store (opening Play wouldn't get past low storage either).
        assertEquals(ForcedUnavailable(Blocker.LOW_STORAGE), decide(input(d, blockers = setOf(Blocker.NEEDS_STORE, Blocker.LOW_STORAGE))))
        // A finished download only needs the restart, which needs no network.
        assertEquals(Forced(ForcedMode.RESTART), decide(input(d, install = InstallState.DOWNLOADED, checkFailed = true)))
        assertEquals(Forced(ForcedMode.RESTART), decide(input(d, install = InstallState.DOWNLOADED, continued = true)))
    }

    @Test fun continueForNowLastsOnlyUntilTheNextCheck() {
        assertEquals(SettingsDot, decide(input(20, checkFailed = true, continued = true)))
        // The controller clears "continued" on every check; with it cleared the screen is back.
        assertEquals(ForcedUnavailable(Blocker.OFFLINE), decide(input(20, checkFailed = true)))
        assertEquals(Forced(ForcedMode.READY), decide(input(20)))
    }

    @Test fun beforeDayNNothingIsForcedWhateverTheBlockers() {
        for (b in Blocker.entries) for (day in 0..13) {
            val r = decide(input(day, blockers = setOf(b), checkFailed = b == Blocker.OFFLINE))
            assertTrue(r !is Forced && r !is ForcedUnavailable, "$b day $day: $r")
        }
    }

    /**
     * Forced phase, a download under way, and Play stops answering (offline): the screen shows a progress bar that
     * can't move, with no "Continue for now" (91b has only "Back up my data"). The critique's offline fallback
     * says the user must be let go when the update truly can't happen now.
     */
    @Ignore("BUG: forced + download under way + offline shows a frozen progress screen with no Continue for now")
    @Test fun offlineDuringAForcedDownloadLetsTheUserContinue() {
        for (st in listOf(InstallState.DOWNLOADING, InstallState.PENDING)) {
            assertEquals(ForcedUnavailable(Blocker.OFFLINE), decide(input(20, install = st, checkFailed = true)), "$st")
        }
    }

    /**
     * An immediate update left in progress (Play's DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS) when Play then can't be
     * reached: the forced screen shows "Update now", which can't start offline, and no "Continue for now".
     */
    @Ignore("BUG: immediate update in progress + check failed gives Forced(READY) with no way to continue offline")
    @Test fun anImmediateFlowInProgressOfflineLetsTheUserContinue() {
        assertEquals(
            ForcedUnavailable(Blocker.OFFLINE),
            decide(input(20, availability = Availability.IMMEDIATE_IN_PROGRESS, checkFailed = true)),
        )
    }

    /**
     * Play's check itself fails with "Play Store not found / API not available" (the updater marks the check failed
     * and adds PLAY_UNREACHABLE): the forced screen says "You're offline" (91d) instead of "Couldn't reach Google
     * Play" with "Open Play Store" (91e), because a failed check is read as offline before the blockers are.
     */
    @Ignore("BUG: a check that fails with Play missing/unreachable shows the offline screen, not the Play-unreachable one")
    @Test fun aPlayErrorOnTheCheckSaysPlayNotOffline() {
        assertEquals(ForcedUnavailable(Blocker.PLAY_UNREACHABLE), decide(input(20, checkFailed = true, blockers = setOf(Blocker.PLAY_UNREACHABLE))))
    }

    @Test fun anImmediateFlowInProgressComesBackEvenBeforeDayN() {
        assertEquals(Forced(ForcedMode.READY), decide(input(1, availability = Availability.IMMEDIATE_IN_PROGRESS)))
        assertEquals(UpdateDecision.None, decide(input(1, availability = Availability.IMMEDIATE_IN_PROGRESS).copy(sessionActive = true)))
    }

    @Test fun aSessionHidesEverySurfaceIncludingTheDot() {
        val states = listOf(
            input(0), input(5), input(12), input(20), input(20, install = InstallState.DOWNLOADED),
            input(20, checkFailed = true), input(3, install = InstallState.DOWNLOADING), input(3, install = InstallState.FAILED),
        )
        for (s in states) assertEquals(UpdateDecision.None, decide(s.copy(sessionActive = true)), "$s")
    }

    @Test fun noUpdateMeansNothingWhateverElseIsSet() {
        for (a in listOf(Availability.UNKNOWN, Availability.NOT_AVAILABLE)) {
            assertEquals(UpdateDecision.None, decide(input(40, availability = a, checkFailed = true, blockers = setOf(Blocker.LOW_BATTERY))))
        }
        // ...unless a download is already under way or done (Play still reports those).
        assertEquals(UpdateDecision.Restart, decide(input(1, availability = Availability.NOT_AVAILABLE, install = InstallState.DOWNLOADED)))
    }
}
