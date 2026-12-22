package app.klabs.kinetry.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tester pass: a workout's camera set keeps its motion replay id through the player's draft JSON (which the
 * app's sweep scans with a regex to keep the file) and into the camera results saved at Finish.
 */
class ReplayDraftLinkTest {
    private val t0 = 1_766_000_000_000L
    private val id = "6f0c1d2e-3a4b-4c5d-8e9f-0a1b2c3d4e5f"

    /** The app's ReplayStore.idsIn pattern. */
    private val pattern = Regex("\"recordingId\"\\s*:\\s*\"([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\"")

    private fun entry() = PlayerEntry(
        1, "goblet_squat", WorkKind.STRENGTH, 2, repsMin = 8, repsMax = 10, restSec = 60, weighted = true, startWeightKg = 16.0, startReps = 8,
    )

    @Test fun theDraftCarriesTheReplayIdPlainlyAndTheFinishedWorkoutLinksIt() {
        var s = Player.start(PlayerSource("Mixed"), listOf(entry()), t0)
        s = Player.logCameraSet(s, t0 + 30_000, CameraSet(reps = 9, flaggedReps = 1, recordingId = id))
        val draft = s.toJson()
        assertEquals(listOf(id), pattern.findAll(draft).map { it.groupValues[1] }.toList())
        val back = Player.fromJson(draft)!!
        assertEquals(id, back.sets.single().camera?.recordingId)
        val results = Player.cameraResults(back, "w1")
        assertEquals(listOf(id), results.map { it.recordingId })
        // A camera set with no replay writes no id at all.
        val plain = Player.logCameraSet(Player.start(PlayerSource("Mixed"), listOf(entry()), t0), t0 + 1, CameraSet(reps = 5, flaggedReps = 0))
        assertTrue(pattern.findAll(plain.toJson()).none())
        assertEquals(listOf<String?>(null), Player.cameraResults(plain, "w2").map { it.recordingId })
    }
}
