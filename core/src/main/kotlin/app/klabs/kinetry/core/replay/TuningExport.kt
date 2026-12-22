package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.pose.JointAngleExtractor
import app.klabs.kinetry.core.pose.JointId
import java.io.Writer
import java.util.Locale

/**
 * A replay as CSV for tuning the coach's thresholds in a spreadsheet: one row per recorded frame, every
 * joint angle worked out again from the stored points with today's angle maths, and the rep and cue
 * events on the frame they happened. The first line is `# ` and the header JSON (exercise, view,
 * app version, thresholds). Holds body points and angles only, never a picture.
 */
object TuningExport {
    val COLUMNS = listOf(
        "t_ms", "has_pose", "tracking", "ready", "framing_ok", "side", "key_angle",
        "left_knee", "right_knee", "left_hip", "right_hip", "left_elbow", "right_elbow", "left_shoulder", "right_shoulder", "torso_lean",
        "hold_s", "rep_event", "cue",
    )

    private val JOINTS = listOf(
        JointId.LEFT_KNEE, JointId.RIGHT_KNEE, JointId.LEFT_HIP, JointId.RIGHT_HIP, JointId.LEFT_ELBOW, JointId.RIGHT_ELBOW,
        JointId.LEFT_SHOULDER, JointId.RIGHT_SHOULDER, JointId.TORSO_LEAN,
    )

    fun csv(replay: Replay): String = java.io.StringWriter().also { write(replay, it) }.toString()

    /** Writes the CSV to [out] row by row. */
    fun write(replay: Replay, out: Writer) {
        val timeline = ReplayTimeline(replay)
        out.write("# ")
        out.write(ReplayFormat.json.encodeToString(RecordingHeader.serializer(), replay.header))
        out.write("\n")
        out.write("# kinetry motion replay: body points and angles only, no pictures. complete=${replay.complete} truncated=${replay.truncatedReason}\n")
        out.write(COLUMNS.joinToString(","))
        out.write("\n")
        val repsAt = HashMap<Int, MutableList<String>>()
        val cueAt = HashMap<Int, String>()
        var lastCue: String? = null
        for (e in replay.events) {
            when (e) {
                is ReplayEvent.Rep -> repsAt.getOrPut(e.frameIndex) { mutableListOf() } += if (e.counted) "rep:${e.index}" else "norep:${e.reason?.name ?: "?"}"
                // Only changes: each chunk restates the shown cue.
                is ReplayEvent.CueEvent -> if (!e.spoken && e.key != lastCue) { lastCue = e.key; cueAt[e.frameIndex] = e.key.ifEmpty { "-" } }
                else -> Unit
            }
        }
        val extractor = JointAngleExtractor()
        val row = StringBuilder()
        for (i in 0 until replay.frameCount) {
            val f = replay.frame(i)
            val a = extractor.extract(f)
            row.setLength(0)
            row.append(timeline.play[i]).append(',')
            row.append(bit(replay.hasPose(i))).append(',').append(bit(replay.tracking(i))).append(',')
            row.append(bit(replay.ready(i))).append(',').append(bit(replay.framed(i))).append(',')
            row.append(replay.side(i)?.name.orEmpty()).append(',')
            row.append(num(replay.keyAngle(i))).append(',')
            for (j in JOINTS) row.append(num(a[j])).append(',')
            row.append(num(replay.holdSeconds(i))).append(',')
            row.append(cell(repsAt[i]?.joinToString(" ").orEmpty())).append(',')
            row.append(cell(cueAt[i].orEmpty())).append('\n')
            out.write(row.toString())
        }
        out.flush()
    }

    /** An RFC 4180 cell: quoted, with quotes doubled, when it holds a comma, quote or line break. */
    internal fun cell(v: String): String =
        if (v.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) v else "\"" + v.replace("\"", "\"\"") + "\""

    private fun bit(b: Boolean) = if (b) "1" else "0"

    private fun num(v: Double?): String = v?.takeIf { it.isFinite() }?.let { String.format(Locale.ROOT, "%.1f", it) }.orEmpty()
}
