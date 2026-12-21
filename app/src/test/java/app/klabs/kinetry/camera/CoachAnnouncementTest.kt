package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.at
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor
import kotlin.random.Random

/**
 * M3 tester: what TalkBack and the voice hear. The cue card is a polite live region and the rep count
 * another, so every change of the shown cue is an announcement and every Speak event is spoken. A
 * messy minute of squats (noise, a leaning torso that comes and goes, brief occlusions, stepping half
 * out of frame) must not turn into a stream of announcements.
 */
class CoachAnnouncementTest {
    private var now = 0L

    private class Echo(private val p: CoachPipeline<PoseFrame>) : Landmarker<PoseFrame> {
        override fun detectAsync(input: PoseFrame, timestampMs: Long) =
            p.onResult(PoseResult(timestampMs, input.landmarks, input.width, input.height, 30))
        override fun close() = Unit
    }

    private class Heard(val at: Long, val event: CoachEvent)

    private fun messyMinute(seed: Int): Pair<List<Heard>, Int> = runBlocking {
        val spec = TestData.repo.exercise("squat")!!.camera!!
        val p = CoachPipeline<PoseFrame>(Coaches.session(spec), Executor { it.run() }, { now })
        p.attach(Echo(p))
        p.startNow()
        val sq = archetypePoses("squat")
        val lean = sq[1].copy(torso = 60.0, lShoulder = 150.0, rShoulder = 150.0)
        val r = Random(seed)
        // Which 2-s blocks lean, are occluded or step half out.
        val blocks = List(30) { r.nextInt(6) }
        val gen = SyntheticPose(GlyphView.SIDE, seed = seed)
        val raw = gen.at(30, 0, 60_000, jitterFrac = 0.01) { t ->
            val b = blocks[(t / 2000).toInt()]
            val bottom = if (b == 1) lean else sq[1]
            val depth = if (b == 2) 0.6 else 0.95
            GlyphPose.lerp(sq[0], bottom, depth * cycle(t, 2000))
        }
        val frames = raw.map { f ->
            val b = blocks[(f.timestampMs / 2000).toInt()]
            when {
                b == 3 && r.nextDouble() < 0.3 -> FrameOps.visibility(f, FrameOps.LEFT_BODY, 0.1f)
                b == 4 -> FrameOps.shift(f, 0.45, 0.0)
                else -> f
            }
        }
        val heard = mutableListOf<Heard>()
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { p.events.collect { heard += Heard(now, it) } }
        for (f in frames) {
            now = f.timestampMs
            p.offer(f.timestampMs) { f }
        }
        job.cancel()
        var reps = 0
        p.end { reps = it.reps }
        heard to reps
    }

    /** Announced cue-card texts: a change to another non-null cue (the card keeps the last one on null). */
    private fun cardChanges(heard: List<Heard>): List<Heard> {
        var shown: String? = null
        return heard.filter { h ->
            val c = (h.event as? CoachEvent.CueChanged)?.cue ?: return@filter false
            (c.key != shown).also { shown = c.key }
        }
    }

    @Test fun cueCardAnnouncementsAreSpacedOut() {
        for (seed in 1..5) {
            val (heard, _) = messyMinute(seed)
            val changes = cardChanges(heard)
            val gaps = changes.zipWithNext { a, b -> b.at - a.at }
            val min = gaps.minOrNull() ?: Long.MAX_VALUE
            assertTrue("seed $seed: ${changes.size} cue-card changes in a minute", changes.size <= 30)
            if (min < 400) {
                val (a, b) = changes.zipWithNext().first { it.second.at - it.first.at == min }
                throw AssertionError("seed $seed: cue card changed ${(a.event as CoachEvent.CueChanged).cue?.key} -> ${(b.event as CoachEvent.CueChanged).cue?.key} only $min ms apart")
            }
        }
    }

    @Test fun voiceIsNeverAStream() {
        for (seed in 1..5) {
            val (heard, _) = messyMinute(seed)
            val spoken = heard.filter { it.event is CoachEvent.Speak }
            val gaps = spoken.zipWithNext { a, b -> b.at - a.at }
            assertTrue("seed $seed: ${spoken.size} spoken cues in a minute", spoken.size <= 30)
            assertTrue("seed $seed: spoken ${gaps.minOrNull()} ms apart", (gaps.minOrNull() ?: Long.MAX_VALUE) >= 300)
            // The same words are not repeated within the 4 s voice repeat window (framing lines aside).
            val byKey = spoken.groupBy { (it.event as CoachEvent.Speak).cue.key }
            for ((key, list) in byKey) {
                if (!key.startsWith("cue.") || key == CueKey.LOOKS_GOOD.key || key == CueKey.KEEP_IN_VIEW.key) continue
                val g = list.zipWithNext { a, b -> b.at - a.at }.minOrNull() ?: continue
                assertTrue("seed $seed: '$key' spoken twice $g ms apart", g >= 4000)
            }
        }
    }

    @Test fun eachRepIsAnnouncedOnce() {
        for (seed in 1..3) {
            val (heard, reps) = messyMinute(seed)
            val announced = heard.mapNotNull { (it.event as? CoachEvent.Rep)?.reps }
            assertEquals((1..reps).toList(), announced)
        }
    }
}
