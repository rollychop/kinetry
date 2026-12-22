package app.klabs.kinetry.ui

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.glyph.GlyphKinematics
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.replay.ChunkCodec
import app.klabs.kinetry.core.replay.RecordingHeader
import app.klabs.kinetry.core.replay.ReplayEncoder
import app.klabs.kinetry.core.replay.ReplayReadResult
import app.klabs.kinetry.core.replay.ReplayReader
import app.klabs.kinetry.core.replay.ReplayTimeline
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import app.klabs.kinetry.ui.replay.ReplayFeeds
import java.io.ByteArrayOutputStream

/**
 * Motion replays for the screenshot tests: synthetic sets (portrait 720×960) run through the real coach and
 * recorded with the real encoder, then read back as the replay screen reads them.
 */
object ReplayFixtures {
    private const val W = 720
    private const val H = 960
    private const val RAISE = 0.2f

    /** The size of the file [record] made last. */
    var lastSize = 0L
        private set

    /** Records [frames] for [exerciseId]; [cutBytes] chops the file's end off, as a killed app leaves it. */
    fun record(repo: ContentRepository, exerciseId: String, frames: List<PoseFrame>, holdTargetSec: Int = 0, cutBytes: Int = 0): ReplayFeeds {
        val spec = repo.exercise(exerciseId)!!.camera!!
        val session = Coaches.session(spec)
        val header = RecordingHeader(
            id = "6f0c1d2e-3a4b-4c5d-8e9f-0a1b2c3d4e5f", exerciseId = exerciseId, coachId = spec.id, kind = spec.kind.name,
            view = spec.view.name, variant = spec.variant, keyLabel = session.coach.keyLabel, holdTargetSec = holdTargetSec,
            startedAt = 1_766_400_000_000, front = true,
        )
        val enc = ReplayEncoder(header)
        val codec = ChunkCodec()
        val out = ByteArrayOutputStream()
        out.write(enc.preamble())
        for (f0 in frames) {
            // The synthetic figure stands on the bottom edge: raise it to where a framed person stands.
            val f = if (f0.isEmpty) f0 else f0.copy(landmarks = f0.landmarks.map { it.copy(y = it.y - RAISE) })
            enc.frame(f, session.update(f))
            while (true) out.write(codec.deflate(enc.takeChunk() ?: break))
        }
        enc.finish().forEach { out.write(codec.deflate(it)) }
        val bytes = out.toByteArray().let { if (cutBytes > 0) it.copyOf(it.size - cutBytes) else it }
        lastSize = bytes.size.toLong()
        val replay = (ReplayReader.read(bytes) as ReplayReadResult.Ok).replay
        return ReplayFeeds(ReplayTimeline(replay), spec)
    }

    private fun side() = SyntheticPose(GlyphView.SIDE, jitterPx = 1.0, width = W, height = H, scalePx = 430.0)

    /**
     * Squats: the same set as the camera summary's fixture (`CameraFixtures.squatSummary`), eight attempts with
     * the third and sixth shallow ("Go a bit lower"), so the summary and its replay agree.
     */
    val SQUAT_DEPTHS = listOf(0.95, 0.97, 0.6, 0.95, 0.93, 0.55, 0.96, 0.95)

    fun squats(repo: ContentRepository, cutBytes: Int = 0): ReplayFeeds {
        val (a, b) = archetypePoses("squat")
        val depths = SQUAT_DEPTHS
        val period = 1500L
        val frames = side().run(0, 1000 + depths.size * period, { t ->
            val l = t - 1000
            if (l < 0 || l >= depths.size * period) a else GlyphPose.lerp(a, b, depths[(l / period).toInt()] * cycle(l % period, period))
        })
        return record(repo, "squat", frames, cutBytes = cutBytes)
    }

    /** 4 s of plank, 2.5 s sagging, 4 s of plank. */
    fun plank(repo: ContentRepository): ReplayFeeds {
        val plank = GlyphPose.sym(torso = 77.0, shoulder = 77.0, elbow = 90.0)
        var sag = plank.copy(lHip = -25.0, rHip = -25.0)
        repeat(4) {
            sag = GlyphKinematics.level(sag, GlyphView.SIDE, GlyphPoint.L_ELBOW, GlyphPoint.L_ANKLE)
            sag = sag.copy(lShoulder = sag.torso, rShoulder = sag.torso)
        }
        val level = GlyphPoint.L_ELBOW to GlyphPoint.L_ANKLE
        val g = side()
        val frames = g.run(0, 4000, { plank }, level) + g.run(4000, 2500, { sag }) + g.run(6500, 4000, { plank }, level)
        return record(repo, "plank", frames, holdTargetSec = 30)
    }
}
