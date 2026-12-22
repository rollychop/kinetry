package app.klabs.kinetry.core.replay

import kotlinx.serialization.Serializable
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The tuning harness: every `.krec` file in the test resources folder `recordings` with an `.expected.json` beside it
 * (`{"reps":8,"noReps":2}`, labelled by a person watching the replay) is re-run through today's coach and
 * thresholds, and must give the labelled counts. Real-phone replays exported from Settings dropped in here
 * become the regression corpus for threshold changes. Old files must keep reading, so this also guards the
 * format.
 */
class RecordedSetsTest {
    @Serializable
    data class Expected(val reps: Int, val noReps: Int = 0, val holdSecondsMin: Double? = null)

    private val dir: File? = javaClass.classLoader.getResource("recordings")?.let { File(it.toURI()) }

    @Test fun everyLabelledRecordingGivesItsCounts() {
        val files = dir?.listFiles { f -> f.name.endsWith(".krec") }.orEmpty().sortedBy { it.name }
        assertTrue(files.isNotEmpty(), "no recordings in test resources")
        val bad = mutableListOf<String>()
        for (f in files) {
            val expected = File(f.parentFile, f.name.removeSuffix(".krec") + ".expected.json").takeIf { it.exists() } ?: continue
            val want = ReplayFormat.json.decodeFromString(Expected.serializer(), expected.readText())
            val replay = (ReplayReader.read(f.readBytes()) as? ReplayReadResult.Ok)?.replay
            if (replay == null) { bad += "${f.name}: unreadable"; continue }
            val got = ReplayKit.rerun(replay)
            if (got.reps != want.reps || got.noReps != want.noReps) bad += "${f.name}: ${got.reps} reps ${got.noReps} no-reps, want ${want.reps}/${want.noReps}"
            want.holdSecondsMin?.let { if (got.holdSeconds < it) bad += "${f.name}: held ${got.holdSeconds} s, want ≥ $it" }
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /** Writes the synthetic fixture again (run by hand with KINETRY_WRITE_FIXTURE=<dir> after a deliberate format change). */
    @Test fun writeFixtureWhenAsked() {
        val out = System.getenv("KINETRY_WRITE_FIXTURE") ?: return
        val rec = ReplayKit.record("squat", ReplayKit.squats(n = 5) + ReplayKit.squats(n = 1, depth = 0.5).map { it.copy(timestampMs = it.timestampMs + 10_000) })
        File(out, "synthetic-squat.krec").writeBytes(rec.bytes)
        File(out, "synthetic-squat.expected.json").writeText("{\"reps\":${rec.summary.reps},\"noReps\":${rec.summary.noReps}}\n")
        assertEquals(5, rec.summary.reps)
    }
}
