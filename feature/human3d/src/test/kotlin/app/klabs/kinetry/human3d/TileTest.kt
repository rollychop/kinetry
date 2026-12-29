package app.klabs.kinetry.human3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the 3D tile shows for each mix of settings, files and download state (pure). */
class TileTest {
    private val idle = H3dProgress(H3dProgress.State.IDLE)
    private fun tile(
        s: Human3dSettings = Human3dSettings(),
        picked: Body? = null,
        gl: Boolean = true,
        failed: Boolean = false,
        available: Boolean = true,
        installed: Set<Body> = emptySet(),
        progress: H3dProgress = idle,
    ) = tileFor(s, picked, gl, failed, available, { it in installed }, { 700_000L }, progress)

    @Test fun firstOpenAsksWithFemalePreselectedAndTheSize() {
        val t = tile()
        assertEquals(H3dTile.Setup(Body.FEMALE, 700_000L, wifiOnly = true, error = null), t)
        assertEquals(Body.MALE, (tile(picked = Body.MALE) as H3dTile.Setup).body)
    }

    @Test fun noGlesOrNoPacksIsTheDrawingOnly() {
        assertEquals(H3dTile.Unavailable(false), tile(gl = false))
        assertEquals(H3dTile.Unavailable(false), tile(available = false))
        assertEquals(H3dTile.Unavailable(true), tile(failed = true, installed = setOf(Body.FEMALE), s = Human3dSettings(body = Body.FEMALE)))
    }

    @Test fun downloadingWaitingFailedAndReady() {
        val chosen = Human3dSettings(body = Body.MALE)
        assertEquals(H3dTile.Waiting(Body.MALE, true), tile(chosen, progress = H3dProgress(H3dProgress.State.WAITING)))
        assertEquals(H3dTile.Downloading(Body.MALE, 10, 20), tile(chosen, progress = H3dProgress(H3dProgress.State.RUNNING, 10, 20)))
        val failed = tile(chosen, progress = H3dProgress(H3dProgress.State.FAILED, error = H3dError.CHECK))
        assertEquals(H3dError.CHECK, (failed as H3dTile.Setup).error)
        assertEquals(H3dTile.Ready(Body.MALE), tile(chosen, installed = setOf(Body.MALE)))
        // switching body in Settings to one not downloaded asks again (only the chosen body is fetched)
        assertTrue(tile(Human3dSettings(body = Body.FEMALE), installed = setOf(Body.MALE)) is H3dTile.Setup)
    }

    @Test fun onlyTheSquatFamilyHasA3dClip() {
        for (a in listOf("squat", "squat_goblet", "squat_sumo", "chair")) assertTrue(a, Human3d.clipFor(a) != null)
        for (a in listOf("squat_front", "pushup", "split_squat", null)) assertEquals(null, Human3d.clipFor(a))
    }

    @Test fun downloadErrorsMapToWhatTheCardSays() {
        assertEquals(H3dError.CHECK, Human3dPacks.errorOf("bad: Hash mismatch"))
        assertEquals(H3dError.SPACE, Human3dPacks.errorOf("space: Not enough free space"))
        assertEquals(H3dError.NETWORK, Human3dPacks.errorOf("paused: timeout"))
        assertEquals(H3dError.NETWORK, Human3dPacks.errorOf("host: Host not allowed"))
        assertEquals(H3dError.OTHER, Human3dPacks.errorOf(null))
    }
}
