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
        loadError: H3dError? = null,
        held: Boolean = false,
    ) = tileFor(s, picked, gl, failed, available, { it in installed }, { 700_000L }, progress, loadError, held = held)

    @Test fun firstOpenStartsTheFemaleBodyWithNoTapAndTheSize() {
        // D2 (Rohit: "Download by itself"): automatic downloads on (the default): no Get 3D step, the preselected body
        // is queued as the card shows; the body can still be changed
        assertEquals(H3dTile.Starting(Body.FEMALE, 700_000L), tile())
        assertEquals(Body.MALE, (tile(picked = Body.MALE) as H3dTile.Starting).body)
        // automatic downloads off: the setup card asks for a Download tap (Wi-Fi only off by default)
        assertEquals(H3dTile.Setup(Body.FEMALE, 700_000L, wifiOnly = false, error = null, auto = false), tile(Human3dSettings(autoDownload = false)))
        // a Cancel holds it until a tap: the card offers Download, with the body to change
        assertEquals(H3dTile.Setup(Body.FEMALE, 700_000L, wifiOnly = false, error = null, auto = true, held = true), tile(Human3dSettings(body = Body.FEMALE), held = true))
    }

    @Test fun noGlesOrNoPacksIsTheDrawingOnly() {
        assertEquals(H3dTile.Unavailable(false), tile(gl = false))
        assertEquals(H3dTile.Unavailable(false), tile(available = false))
        assertEquals(H3dTile.Unavailable(true), tile(failed = true, installed = setOf(Body.FEMALE), s = Human3dSettings(body = Body.FEMALE)))
    }

    @Test fun downloadingWaitingFailedAndReady() {
        val chosen = Human3dSettings(body = Body.MALE)
        assertEquals(H3dTile.Waiting(Body.MALE, false, null, 700_000L), tile(chosen, progress = H3dProgress(H3dProgress.State.WAITING)))
        assertEquals(H3dTile.Downloading(Body.MALE, 10, 20), tile(chosen, progress = H3dProgress(H3dProgress.State.RUNNING, 10, 20)))
        val failed = tile(chosen, progress = H3dProgress(H3dProgress.State.FAILED, error = H3dError.CHECK))
        assertEquals(H3dError.CHECK, (failed as H3dTile.Setup).error)
        assertEquals(H3dTile.Ready(Body.MALE), tile(chosen, installed = setOf(Body.MALE)))
        // switching body in Settings to one not downloaded fetches it by itself (only the chosen body is fetched)
        assertTrue(tile(Human3dSettings(body = Body.FEMALE), installed = setOf(Body.MALE)) is H3dTile.Starting)
        assertTrue(tile(Human3dSettings(body = Body.FEMALE, autoDownload = false), installed = setOf(Body.MALE)) is H3dTile.Setup)
    }

    @Test fun fixRound1WaitReasonsTheFetchedBodyAndRemovedFiles() {
        val chosen = Human3dSettings(body = Body.FEMALE)
        // why it waits, and the size, reach the card
        val w = tile(chosen, progress = H3dProgress(H3dProgress.State.WAITING, wait = H3dWait.CONNECTION)) as H3dTile.Waiting
        assertEquals(H3dWait.CONNECTION, w.wait); assertEquals(700_000L, w.bytes)
        // a download of the other body shows under its own name
        assertEquals(Body.MALE, (tile(chosen, progress = H3dProgress(H3dProgress.State.WAITING, body = Body.MALE)) as H3dTile.Waiting).body)
        assertEquals(Body.MALE, (tile(chosen, progress = H3dProgress(H3dProgress.State.RUNNING, 1, 2, body = Body.MALE)) as H3dTile.Downloading).body)
        // files that failed to load were removed: the card says so (Try again)
        assertEquals(H3dError.FILES, (tile(chosen, loadError = H3dError.FILES) as H3dTile.Setup).error)
        // a download's own failure wins over an older load error
        assertEquals(H3dError.NETWORK, (tile(chosen, progress = H3dProgress(H3dProgress.State.FAILED, error = H3dError.NETWORK), loadError = H3dError.FILES) as H3dTile.Setup).error)
    }

    @Test fun waitReasonsFromWorkInfo() {
        assertEquals(H3dError.SPACE, Human3dPacks.errorOf("space: x"))
        assertEquals(H3dError.SPACE, Human3dPacks.errorOf("paused: write failed: ENOSPC (No space left on device)"))
        assertEquals(H3dError.NETWORK, Human3dPacks.errorOf("paused: reset"))
        assertTrue(Human3dPacks.isNoSpace("No space left on device"))
        assertTrue(!Human3dPacks.isNoSpace("Connection reset"))
    }

    @Test fun exercisesWithAMoveHaveA3dClip() {
        // P2: from the bundled content index (the moves are data now)
        val idx = TestBaked.index
        for (a in listOf("squat", "squat_goblet", "squat_sumo", "chair")) assertTrue(a, Human3d.clipFor(idx, null, a) != null)
        for (a in listOf("squat_front", "pushup", "split_squat", null)) assertEquals(null, Human3d.clipFor(idx, null, a))
        // M3: by exercise id; the ones without a move keep the drawing
        for (id in listOf("lunge", "reverse_lunge", "split_squat", "push_up", "knee_push_up", "plank", "dumbbell_curl", "brisk_walk")) assertTrue(id, Human3d.clipFor(idx, id, null) != null)
        for (id in listOf("jump_lunge", "plank_jack", "sprint_intervals", "bulgarian_split_squat", "back_squat")) assertEquals(null, Human3d.clipFor(idx, id, null))
        assertEquals("close_grip_push_up", Human3d.clipFor(idx, "diamond_push_up", null)?.id)
        assertEquals(null, Human3d.clipFor(null, "lunge", null))
    }

    @Test fun downloadErrorsMapToWhatTheCardSays() {
        assertEquals(H3dError.CHECK, Human3dPacks.errorOf("bad: Hash mismatch"))
        assertEquals(H3dError.SPACE, Human3dPacks.errorOf("space: Not enough free space"))
        assertEquals(H3dError.NETWORK, Human3dPacks.errorOf("paused: timeout"))
        assertEquals(H3dError.NETWORK, Human3dPacks.errorOf("host: Host not allowed"))
        assertEquals(H3dError.OTHER, Human3dPacks.errorOf(null))
    }
}
