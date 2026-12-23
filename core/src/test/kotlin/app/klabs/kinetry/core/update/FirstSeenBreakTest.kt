package app.klabs.kinetry.core.update

import org.junit.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Tester pass on the first-seen day: when it is set, kept and cleared, and what a moved clock does to it. */
class FirstSeenBreakTest {
    private val today = 20_000L

    @Test fun aNoUpdateBetweenTwoUpdatesResetsTheStreak() {
        val fs = FirstSeen().onAvailable(1012, today).onNotAvailable().onAvailable(1013, today + 1).onNotAvailable()
        assertEquals(today, fs.epochDay, "not two in a row")
        assertEquals(1, fs.notAvailableStreak)
        assertNull(fs.onNotAvailable().epochDay, "now two in a row")
    }

    @Test fun noUpdateAnswersWithNothingStoredChangeNothing() {
        var fs = FirstSeen()
        repeat(5) { fs = fs.onNotAvailable() }
        assertEquals(FirstSeen(), fs)
    }

    @Test fun afterClearingTheNextUpdateStartsAFreshCount() {
        val cleared = FirstSeen().onAvailable(1012, today).onNotAvailable().onNotAvailable()
        val next = cleared.onAvailable(1014, today + 30)
        assertEquals(today + 30, next.epochDay)
        assertEquals(1014L, next.versionCode)
        assertEquals(0, next.notAvailableStreak)
    }

    @Test fun keptAcrossNewerAndOlderReportedVersions() {
        val fs = FirstSeen().onAvailable(1012, today)
        assertEquals(FirstSeen(today, 1012, 0), fs.onAvailable(1020, today + 9))
        // A rolled-back release (a lower code reported later) doesn't move the day either.
        assertEquals(FirstSeen(today, 1012, 0), fs.onAvailable(1011, today + 9))
    }

    @Test fun installedRules() {
        val fs = FirstSeen(today, 1012, 1)
        assertEquals(fs, fs.onInstalled(1011), "still behind")
        assertEquals(FirstSeen(), fs.onInstalled(1012), "the update first seen")
        assertEquals(FirstSeen(), fs.onInstalled(2000), "a newer one")
        assertEquals(FirstSeen(), FirstSeen().onInstalled(5))
        // A first-seen day without a code (older stored data) is never cleared by an install alone.
        assertEquals(FirstSeen(today, null, 0), FirstSeen(today, null, 0).onInstalled(9999))
    }

    /**
     * Installing an intermediate update (not the newest) clears the day; the newest then starts a fresh N.
     * Pinned: this is how "N days after it first saw any update" reads for a user who keeps updating.
     */
    @Test fun anIntermediateInstallRestartsTheCount() {
        val fs = FirstSeen().onAvailable(1012, today).onAvailable(1015, today + 10).onInstalled(1012)
        assertEquals(FirstSeen(), fs)
        assertEquals(today + 11, fs.onAvailable(1015, today + 11).epochDay)
    }

    @Test fun clockMovedForwardAtFirstSightForcesOnlyUntilItIsBack() {
        // The phone's clock was 30 days ahead when the update was first seen.
        val fs = FirstSeen().onAvailable(1012, today + 30)
        assertEquals(0, UpdatePolicy.effectiveDays(null, fs.epochDay, today))
    }

    /**
     * The phone's clock was far ahead when the update was first seen, then corrected: the stored day is in the
     * future, so the local count stays at 0 until the real date reaches it, and every later onAvailable keeps it.
     * Without Play's staleness the forced day slips by however far the clock was ahead.
     */
    @Ignore("BUG: a first-seen day in the future (clock was ahead) is kept, delaying the forced update by that much")
    @Test fun aFirstSeenDayInTheFutureIsPulledBackToToday() {
        val fs = FirstSeen().onAvailable(1012, today + 365).onAvailable(1012, today)
        assertEquals(today, fs.epochDay)
    }
}
