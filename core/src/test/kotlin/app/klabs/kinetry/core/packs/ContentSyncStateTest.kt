package app.klabs.kinetry.core.packs

import app.klabs.kinetry.core.packs.ContentSyncState.Companion.BUDGET_BYTES
import app.klabs.kinetry.core.packs.ContentSyncState.Companion.DAY_MS
import app.klabs.kinetry.core.packs.ContentSyncState.Companion.HOUR_MS
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** P1: the once-a-day check, its backoff after failures, "Check now"'s gap and the automatic byte budget. */
class ContentSyncStateTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun state(f: File = File(tmp.root, "content/sync")) = ContentSyncState(f)
    private val t0 = 1_800_000_000_000L

    @Test fun neverCheckedIsDue() = assertTrue(state().due(t0))

    @Test fun aGoodCheckWaitsADay() {
        val s = state()
        s.started(t0); s.succeeded(t0)
        assertFalse(s.due(t0 + 1))
        assertFalse(s.due(t0 + DAY_MS - 1))
        assertTrue(s.due(t0 + DAY_MS))
    }

    @Test fun aCheckThatStartedButDidNotFinishIsNotDueAgainAtOnce() {
        // two app opens racing: the first writes lastTry before it fetches
        val s = state()
        s.started(t0)
        assertFalse(s.due(t0 + 1000), "a started check blocks a second one")
    }

    @Test fun failuresBackOffAnHourDoublingUpToADay() {
        val s = state()
        s.started(t0); s.succeeded(t0)
        var now = t0 + DAY_MS
        val waits = ArrayList<Long>()
        repeat(8) {
            s.failed(now)
            val w = generateSequence(1L) { it + 1 }.map { it * 60_000L }.first { s.due(now + it) }
            waits += w
            now += w
        }
        assertEquals(listOf(1, 2, 4, 8, 16, 24, 24, 24).map { it * HOUR_MS }, waits)
        s.succeeded(now)
        assertFalse(s.due(now + HOUR_MS), "a good check clears the backoff")
        assertTrue(s.due(now + DAY_MS))
    }

    @Test fun aClockThatWentBackIsDue() {
        val s = state()
        s.succeeded(t0)
        assertTrue(s.due(t0 - 1))
    }

    @Test fun checkNowNotTwiceIn30Seconds() {
        val s = state()
        assertTrue(s.manualAllowed(t0))
        s.started(t0)
        assertFalse(s.manualAllowed(t0 + 29_999))
        assertTrue(s.manualAllowed(t0 + 30_000))
    }

    @Test fun theStateSurvivesARestartAndABrokenFileReadsAsNever() {
        val f = File(tmp.root, "content/sync")
        state(f).succeeded(t0)
        assertFalse(state(f).due(t0 + 1), "a new instance (process restart) reads the file")
        f.writeText("lastOk=banana\nfailures=-4\n")
        assertTrue(state(f).due(t0 + 1))
        assertEquals(0, state(f).read().failures)
    }

    @Test fun theBudgetIs30MbPer24h() {
        val s = state()
        assertEquals(BUDGET_BYTES, s.budgetLeft(t0))
        s.spend(10L shl 20, t0)
        s.spend(15L shl 20, t0 + HOUR_MS)
        assertEquals(5L shl 20, s.budgetLeft(t0 + 2 * HOUR_MS))
        s.spend(9L shl 20, t0 + 3 * HOUR_MS)
        assertEquals(0, s.budgetLeft(t0 + 3 * HOUR_MS))
        assertEquals(BUDGET_BYTES, s.budgetLeft(t0 + DAY_MS), "a new window after 24 h")
        s.spend(1, t0 + DAY_MS)
        assertEquals(BUDGET_BYTES - 1, s.budgetLeft(t0 + DAY_MS + 1))
    }
}
