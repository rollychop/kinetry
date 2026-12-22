package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CoachSession
import app.klabs.kinetry.core.coach.CoachState
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.HoldSide
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.glyph.GlyphKinematics
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.testing.at
import java.io.ByteArrayOutputStream

/** Records synthetic sets as the app does (coach, then encoder, then deflate) and re-runs replays. */
object ReplayKit {
    fun spec(exerciseId: String): CameraSpec = TestContent.repo.exercise(exerciseId)!!.camera!!

    fun header(exerciseId: String, oneSided: Boolean = false, holdTargetSec: Int = 0, front: Boolean = true): RecordingHeader {
        val s = spec(exerciseId)
        return RecordingHeader(
            id = "00000000-0000-4000-8000-000000000001", exerciseId = exerciseId, coachId = s.id, kind = s.kind.name, view = s.view.name,
            variant = s.variant, keyLabel = Coaches.create(s).keyLabel, oneSided = oneSided, holdTargetSec = holdTargetSec,
            startedAt = 1_766_400_000_000, front = front,
        )
    }

    class Recorded(val bytes: ByteArray, val summary: SessionSummary, val states: List<CoachState>, val chunks: Int)

    /** Runs [frames] through a fresh coach for [exerciseId] and records them. */
    fun record(exerciseId: String, frames: List<PoseFrame>, header: RecordingHeader = header(exerciseId)): Recorded {
        val session = Coaches.session(spec(exerciseId), HoldSide.valueOf(header.holdSide), header.thresholds)
        val enc = ReplayEncoder(header)
        val codec = ChunkCodec()
        val out = ByteArrayOutputStream()
        out.write(enc.preamble())
        var chunks = 0
        val states = frames.map { f ->
            val st = session.update(f)
            enc.frame(f, st)
            while (true) { val c = enc.takeChunk() ?: break; out.write(codec.deflate(c)); chunks++ }
            st
        }
        enc.finish().forEach { out.write(codec.deflate(it)); chunks++ }
        return Recorded(out.toByteArray(), session.summary(), states, chunks)
    }

    fun read(bytes: ByteArray): Replay = (ReplayReader.read(bytes) as ReplayReadResult.Ok).replay

    /** Re-runs [replay] through a coach rebuilt from its header (with [thresholds] when given). */
    fun rerun(replay: Replay, session: CoachSession = sessionFor(replay.header)): SessionSummary {
        ReplayRerun.restoreSides(session, replay)
        for (i in 0 until replay.frameCount) session.update(replay.frame(i))
        return session.summary()
    }

    fun sessionFor(h: RecordingHeader): CoachSession = Coaches.session(spec(h.exerciseId), HoldSide.valueOf(h.holdSide), h.thresholds)

    // ---- synthetic sets ----

    fun squats(n: Int = 5, fps: Int = 30, noise: Double = 0.003, seed: Int = 7, periodMs: Long = 1500, depth: Double = 0.95): List<PoseFrame> {
        val (a, b) = archetypePoses("squat")
        return SyntheticPose(GlyphView.SIDE, seed = seed).at(fps, 0, 1000 + n * periodMs + 1000, jitterFrac = noise) { t ->
            val l = t - 1000
            if (l < 0 || l >= n * periodMs) a else GlyphPose.lerp(a, b, depth * cycle(l, periodMs))
        }
    }

    /** About [seconds] of squats, one every 2.5 s (the design's size simulation). */
    fun squatMinute(seconds: Int = 60, fps: Int = 30, noise: Double = 0.003): List<PoseFrame> {
        val (a, b) = archetypePoses("squat")
        return SyntheticPose(GlyphView.SIDE, seed = 3).at(fps, 0, seconds * 1000L, jitterFrac = noise) { t ->
            GlyphPose.lerp(a, b, 0.95 * cycle(t, 2500))
        }
    }

    fun pushUps(n: Int = 5, fps: Int = 30, seed: Int = 5): List<PoseFrame> {
        val (a, b) = archetypePoses("push_up")
        return SyntheticPose(GlyphView.SIDE, seed = seed).at(fps, 0, 1000 + n * 1500L + 1000, jitterFrac = 0.003) { t ->
            val l = t - 1000
            if (l < 0 || l >= n * 1500) a else GlyphPose.lerp(a, b, 0.95 * cycle(l, 1500))
        }
    }

    fun jacks(n: Int = 8, fps: Int = 30, seed: Int = 5): List<PoseFrame> {
        val (a, b) = archetypePoses("jump_jack")
        return SyntheticPose(GlyphView.FRONT, seed = seed).at(fps, 0, 1000 + n * 900L + 1000, jitterFrac = 0.003) { t ->
            val l = t - 1000
            if (l < 0 || l >= n * 900) a else GlyphPose.lerp(a, b, cycle(l, 900))
        }
    }

    /** Split squats, left leg in front, with a shallow third rep. */
    fun splitSquats(fps: Int = 30, seed: Int = 9): List<PoseFrame> {
        val top = GlyphPose(torso = 3.0, lHip = 25.0, lKnee = 5.0, rHip = -25.0, rKnee = 5.0)
        fun bottom(k: Double) = GlyphPose(torso = 5.0, lShoulder = 10.0, lHip = 90.0, lKnee = 180 - k, rHip = -10.0, rKnee = 180 - (k + 15))
        val bottoms = listOf(80.0, 90.0, 135.0, 85.0)
        val period = 2200L
        return SyntheticPose(GlyphView.SIDE, seed = seed, farVisibility = 0.3f).at(fps, 0, 1500L + bottoms.size * period + 1500, 0.004) { t ->
            val l = t - 1500
            if (l < 0 || l >= bottoms.size * period) top else GlyphPose.lerp(top, bottom(bottoms[(l / period).toInt()]), cycle(l, period))
        }
    }

    /**
     * [n] cosine reps between two fixed test poses ([CoachPoses] id [poses]) reaching [depth], after 1 s at
     * the top and starting at [startMs]; [mirror] uses the mirror images (front view: the other side).
     */
    fun reps(
        view: GlyphView, poses: String, n: Int = 5, fps: Int = 30, periodMs: Long = 1800, depth: Double = 0.95,
        seed: Int = 7, startMs: Long = 0, mirror: Boolean = false,
    ): List<PoseFrame> {
        val (a0, b0) = archetypePoses(poses)
        val (a, b) = if (mirror) a0.mirrored() to b0.mirrored() else a0 to b0
        return SyntheticPose(view, seed = seed).at(fps, startMs, 1000 + n * periodMs + 1000, jitterFrac = 0.003) { t ->
            val l = t - startMs - 1000
            if (l < 0 || l >= n * periodMs) a else GlyphPose.lerp(a, b, depth * cycle(l, periodMs))
        }
    }

    /** 3 s of plank, 2 s sagging, 3 s of plank. */
    fun plank(fps: Int = 30): List<PoseFrame> {
        val plank = GlyphPose.sym(torso = 77.0, shoulder = 77.0, elbow = 90.0)
        var sag = plank.copy(lHip = -25.0, rHip = -25.0)
        repeat(4) {
            sag = GlyphKinematics.level(sag, GlyphView.SIDE, GlyphPoint.L_ELBOW, GlyphPoint.L_ANKLE)
            sag = sag.copy(lShoulder = sag.torso, rShoulder = sag.torso)
        }
        val level = GlyphPoint.L_ELBOW to GlyphPoint.L_ANKLE
        val gen = SyntheticPose(GlyphView.SIDE, seed = 4)
        return gen.at(fps, 0, 3000, 0.002, level = level) { plank } +
            gen.at(fps, 3000, 2000, 0.002) { sag } +
            gen.at(fps, 5000, 3000, 0.002, level = level) { plank }
    }
}
