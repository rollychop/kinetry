package app.klabs.kinetry.core.replay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TuningExportTest {
    @Test fun csvHasOneRowPerFrameTheHeaderAndTheEvents() {
        val rec = ReplayKit.record("squat", ReplayKit.squats(n = 3))
        val replay = ReplayKit.read(rec.bytes)
        val lines = TuningExport.csv(replay).trimEnd('\n').split('\n')
        val comments = lines.takeWhile { it.startsWith("#") }
        // The first comment line is the header JSON, as is.
        val header = ReplayFormat.json.decodeFromString(RecordingHeader.serializer(), comments.first().removePrefix("# "))
        assertEquals(replay.header, header)
        val rows = lines.drop(comments.size)
        assertEquals(TuningExport.COLUMNS.joinToString(","), rows.first())
        val data = rows.drop(1)
        assertEquals(replay.frameCount, data.size)
        assertTrue(data.all { it.split(',').size == TuningExport.COLUMNS.size })
        // Counted reps appear as rep:N on their frame.
        assertEquals(rec.summary.reps, data.count { it.contains("rep:") && !it.contains("norep:") })
        // The far (right) side is dim in a side view: its knee cell is empty, the near one isn't.
        val cols = TuningExport.COLUMNS
        val mid = data[data.size / 2].split(',')
        assertTrue(mid[cols.indexOf("left_knee")].isNotEmpty())
        assertTrue(mid[cols.indexOf("right_knee")].isEmpty())
    }
}
