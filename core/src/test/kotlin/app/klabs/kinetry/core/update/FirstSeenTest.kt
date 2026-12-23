package app.klabs.kinetry.core.update

import kotlin.test.Test
import kotlin.test.assertEquals

/** FirstSeenStoreTest's rules, on the pure state the store keeps. */
class FirstSeenTest {
    @Test fun setOnTheFirstAvailableAndKeptAcrossNewerReleases() {
        val a = FirstSeen().onAvailable(1010, 100)
        assertEquals(FirstSeen(100, 1010, 0), a)
        // A newer release a week later keeps the first date (weekly releases can't reset the clock).
        assertEquals(FirstSeen(100, 1010, 0), a.onAvailable(1017, 107))
    }

    @Test fun clearedAfterTheUpdate() {
        val a = FirstSeen().onAvailable(1010, 100)
        assertEquals(a, a.onInstalled(1009))
        assertEquals(FirstSeen(), a.onInstalled(1010))
        assertEquals(FirstSeen(), a.onInstalled(1020))
    }

    @Test fun clearedAfterTwoNotAvailableInARowButNotOne() {
        val a = FirstSeen().onAvailable(1010, 100)
        val once = a.onNotAvailable(101)
        assertEquals(100L, once.epochDay)
        assertEquals(FirstSeen(), once.onNotAvailable(102))
        // An available answer in between starts the count again.
        assertEquals(100L, once.onAvailable(1010, 102).onNotAvailable(103).epochDay)
    }

    @Test fun twoNotAvailableTheSameDayCountOnce() {
        // A cold-start check and a Home check seconds apart: one blip, not two.
        val a = FirstSeen().onAvailable(1010, 100).onNotAvailable(101).onNotAvailable(101)
        assertEquals(100L, a.epochDay)
        assertEquals(1, a.notAvailableStreak)
        assertEquals(FirstSeen(), a.onNotAvailable(102))
    }

    @Test fun aFutureFirstSeenIsPulledBackToToday() {
        assertEquals(100L, FirstSeen().onAvailable(1010, 400).onAvailable(1010, 100).epochDay)
    }

    @Test fun nothingStoredStaysEmpty() {
        assertEquals(FirstSeen(), FirstSeen().onNotAvailable(100))
        assertEquals(FirstSeen(), FirstSeen().onInstalled(5))
    }

    @Test fun aPulledReleaseDoesNotForceTheNextOne() {
        // Seen on day 100, the rollout halted (two "no update" checks), the next release appears on day 130.
        val s = FirstSeen().onAvailable(1010, 100).onNotAvailable(110).onNotAvailable(111).onAvailable(1011, 130)
        assertEquals(0, UpdatePolicy.effectiveDays(null, s.epochDay, 130))
    }
}
