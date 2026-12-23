package app.klabs.kinetry.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The update cards' "0.1.12 → 0.1.13" line names the new release as CI does (`<versionBase>.N`). */
class VersionLineTest {
    @Test fun theNextNameKeepsThisBuildsBase() {
        assertEquals(13L, AppUpdates.releaseOf(1013)!!)
        assertEquals("0.1.13", AppUpdates.nextVersionName("0.1.12", 13))
        assertEquals("0.1.13", AppUpdates.nextVersionName("0.1.12-debug", 13))
        assertEquals("2.10.40", AppUpdates.nextVersionName("2.10.39", 40))
    }

    @Test fun aNameWithNoBaseGivesNone() {
        assertNull(AppUpdates.nextVersionName("dev", 13))
        assertNull(AppUpdates.nextVersionName("", 13))
    }
}
