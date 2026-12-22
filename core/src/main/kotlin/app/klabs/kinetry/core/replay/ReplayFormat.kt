package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CoachThresholds
import app.klabs.kinetry.core.pose.PoseLandmark
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * The `.krec` motion replay format, version 1: what the camera coach *calculated* during one set (body
 * points, the key angle, rep and cue events), never a picture. All integers are little-endian.
 *
 * ```
 * magic "KREC" · version u8 (1) · flags u8 (0) · headerLen u16 · header (UTF-8 JSON, [RecordingHeader])
 * chunk*: len u32 · crc u32 (CRC-32 of the payload) · payload (raw deflate of the chunk body)
 * ```
 *
 * A chunk covers about 2 s of frames and its first FRAME is a keyframe (absolute values), so every chunk
 * decodes alone: a killed app leaves a readable prefix, and a bad chunk loses only itself. The version
 * byte is the only format truth. A chunk body is a list of records: `tag u8 · bodyLen varint · body`;
 * unknown tags are skipped by length.
 *
 * Every frame the coach judged is recorded (stale frames skipped exactly as [app.klabs.kinetry.core.coach.CoachSession]
 * skips them), so re-running a replay through the coach reproduces the live decisions.
 */
object ReplayFormat {
    const val VERSION = 1
    val MAGIC = byteArrayOf('K'.code.toByte(), 'R'.code.toByte(), 'E'.code.toByte(), 'C'.code.toByte())

    /** The 23 landmarks kept: the nose and 11–32 (shoulders to feet). Face points 1–10 and z are dropped. */
    val LANDMARKS: IntArray = intArrayOf(0) + (11..32).toList().toIntArray()
    val N = LANDMARKS.size

    /** Coordinates are stored as round(v × [COORD_SCALE]) after clamping to [COORD_MIN, COORD_MAX]. */
    const val COORD_SCALE = 10_000
    const val COORD_MIN = -1f
    const val COORD_MAX = 2f

    /** Visibility and presence are stored as the largest k with k / [PROB_SCALE] ≤ v (so every 0.01 gate keeps its answer). */
    const val PROB_SCALE = 100

    /** A chunk is cut after this much frame time. */
    const val CHUNK_MS = 2_000L

    /** A chunk body is cut at this size whatever its time (a safety net; ~16 s of frames). */
    const val CHUNK_MAX_BODY = 48 * 1024

    /** Readers refuse a chunk longer than this, and a body that inflates past [MAX_BODY]. */
    const val MAX_CHUNK = 256 * 1024
    const val MAX_BODY = 1024 * 1024

    /** Readers refuse a file bigger than this. */
    const val MAX_FILE = 16 * 1024 * 1024

    /** A set is recorded for at most this long; the replay then ends with TRUNCATED(2). */
    const val MAX_SET_MS = 30 * 60 * 1000L

    /**
     * The most frames a replay holds: [MAX_SET_MS] at 60 fps. The writer stops there (TRUNCATED(2)) and
     * the reader stops there too, so a small damaged or hostile file (empty frames deflate ~1000:1) can't
     * decode to millions of frames.
     */
    const val MAX_FRAMES = (MAX_SET_MS / 1000 * 60).toInt()

    // Record tags.
    const val FRAME = 0x01
    const val REP = 0x02
    const val CUE = 0x03
    const val SWITCH_SIDES = 0x04
    const val CAMERA = 0x05
    const val TRUNCATED = 0x06
    const val END = 0x7F

    // FRAME bits (first byte).
    const val B_POSE = 1
    const val B_TRACKING = 2
    const val B_READY = 4
    const val B_FRAMED = 8
    // bits 4–5: side (0 none, 1 left, 2 right); bits 6–7: working side.

    // FRAME flags (second byte).
    const val F_KEY = 1
    const val F_HOLD = 2
    // bits 2–4: hold phase (0 none, 1 + HoldPhase ordinal).
    const val F_KEYFRAME = 32

    /** Why a replay stops early. */
    const val TRUNC_DISK_BEHIND = 1
    const val TRUNC_CAP = 2
    const val TRUNC_WRITE_ERROR = 3

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** The start of a file: magic, version, flags and the header. */
    fun preamble(header: RecordingHeader): ByteArray {
        val h = json.encodeToString(RecordingHeader.serializer(), header).toByteArray(Charsets.UTF_8)
        require(h.size <= 0xFFFF) { "header too long" }
        val s = ByteSink(h.size + 8)
        s.write(MAGIC); s.u8(VERSION); s.u8(0); s.u16(h.size); s.write(h)
        return s.toByteArray()
    }

    /** Index of landmark [lm] among the kept ones, or -1. */
    fun slot(lm: Int): Int = LANDMARKS.indexOf(lm)

    /** The kept landmark at [slot] is this BlazePose index. */
    fun landmarkAt(slot: Int): Int = LANDMARKS[slot]

    init {
        check(LANDMARKS.size == 23 && LANDMARKS.last() == PoseLandmark.RIGHT_FOOT_INDEX)
    }
}

/** Image size the landmarks were normalised to. */
@Serializable
data class ImageSize(val w: Int, val h: Int)

/**
 * A replay's header (JSON, readable as is): what was filmed and everything needed to build the same coach
 * again ([coachId], [variant], [holdSide], [oneSided], [holdTargetSec], [thresholds]). It holds nothing
 * personal beyond what the set's own log row has.
 */
@Serializable
data class RecordingHeader(
    val app: String = "kinetry",
    val appVersionCode: Int = 0,
    val id: String,
    val exerciseId: String,
    val coachId: String,
    /** `REPS` or `HOLD`. */
    val kind: String,
    /** `SIDE` or `FRONT`. */
    val view: String,
    val variant: String? = null,
    val keyLabel: String = "",
    val holdSide: String = "AUTO",
    /** A one-sided hold whose "Switch sides" shows after [holdTargetSec] on the first side. */
    val oneSided: Boolean = false,
    /** Seconds aimed for in a hold (per side when [oneSided]); 0 for reps. */
    val holdTargetSec: Int = 0,
    val startedAt: Long = 0,
    val image: ImageSize = ImageSize(480, 640),
    /** The front camera was in use when the set started (CAMERA records follow any change). */
    val front: Boolean = true,
    val landmarks: List<Int> = ReplayFormat.LANDMARKS.toList(),
    val coordScale: Int = ReplayFormat.COORD_SCALE,
    val probScale: Int = ReplayFormat.PROB_SCALE,
    val thresholds: CoachThresholds = CoachThresholds(),
) {
    val isHold: Boolean get() = kind == "HOLD"
}

/** Raw deflate (no zlib wrapper) and CRC-32 of chunk bodies. Not thread-safe: one per thread. */
class ChunkCodec {
    private val deflater = Deflater(6, true)
    private val crc = CRC32()
    private var out = ByteArray(16 * 1024)

    /** The framed chunk (`len · crc · payload`) for [body]. */
    fun deflate(body: ByteArray, len: Int = body.size): ByteArray {
        deflater.reset()
        deflater.setInput(body, 0, len)
        deflater.finish()
        var n = 0
        while (!deflater.finished()) {
            if (n == out.size) out = out.copyOf(out.size * 2)
            n += deflater.deflate(out, n, out.size - n)
        }
        crc.reset()
        crc.update(out, 0, n)
        val s = ByteSink(n + 8)
        s.u32(n); s.u32(crc.value.toInt()); s.write(out, 0, n)
        return s.toByteArray()
    }

    fun end() = deflater.end()

    companion object {
        fun crc32(b: ByteArray): Int = CRC32().apply { update(b) }.value.toInt()

        /** Inflates [payload]; throws [ReplayFormatException] when it is corrupt or inflates past [max]. */
        fun inflate(payload: ByteArray, max: Int = ReplayFormat.MAX_BODY): ByteArray {
            val inf = Inflater(true)
            try {
                inf.setInput(payload)
                val sink = ByteSink(payload.size * 4 + 64)
                val buf = ByteArray(8 * 1024)
                while (!inf.finished()) {
                    val n = try { inf.inflate(buf) } catch (e: java.util.zip.DataFormatException) { throw ReplayFormatException("bad deflate data") }
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) {
                        // Raw deflate may need one extra byte to finish; anything else is a cut payload.
                        if (inf.finished()) break
                        throw ReplayFormatException("truncated deflate data")
                    }
                    sink.write(buf, 0, n)
                    if (sink.size > max) throw ReplayFormatException("chunk too large")
                }
                return sink.toByteArray()
            } finally {
                inf.end()
            }
        }
    }
}
