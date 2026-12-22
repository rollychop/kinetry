package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.replay.RecordingHeader
import app.klabs.kinetry.core.replay.ReplayFormat
import app.klabs.kinetry.core.replay.ReplayReadResult
import app.klabs.kinetry.core.replay.ReplayReader
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.run
import app.klabs.kinetry.data.ReplayStore
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The recorder on the coach thread: it never waits on the disk, survives a kill, and orders its file work. */
class ReplayRecorderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val id = "6f0c1d2e-3a4b-4c5d-8e9f-0a1b2c3d4e5f"
    private val spec = TestData.repo.exercise("squat")!!.camera!!

    private fun header(i: String) = RecordingHeader(id = i, exerciseId = "squat", coachId = "squat", kind = "REPS", view = "SIDE", keyLabel = "KNEE")

    private fun squats(seconds: Int): List<PoseFrame> {
        val (a, b) = archetypePoses("squat")
        return SyntheticPose(GlyphView.SIDE, jitterPx = 1.0).run(0, seconds * 1000L, { t -> GlyphPose.lerp(a, b, 0.95 * cycle(t, 1500)) })
    }

    private fun recorder(store: ReplayStore, io: ExecutorService) =
        ReplayRecorder(store, ::header, io, newId = { id }, freeSpace = { Long.MAX_VALUE })

    private fun drain(io: ExecutorService) {
        val done = CountDownLatch(1)
        io.execute { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
    }

    @Test fun aStuckDiskNeverHoldsTheCoachAndCutsTheReplayShort() {
        val store = ReplayStore(tmp.newFolder("recordings"))
        val io = Executors.newSingleThreadExecutor()
        val hold = CountDownLatch(1)
        io.execute { hold.await() }
        val rec = recorder(store, io)
        val session = Coaches.session(spec)
        val alone = Coaches.session(spec)
        rec.start()
        val frames = squats(70)
        for (f in frames) {
            rec.frame(f, session.update(f))
            alone.update(f)
        }
        // Every frame returned while the I/O thread was held; at most the bound (and the TRUNCATED chunk) waits.
        assertTrue("${rec.pendingChunks} chunks waiting", rec.pendingChunks <= ReplayRecorder.MAX_PENDING + 1)
        rec.finish(session.summary())
        hold.countDown()
        drain(io)
        val replay = (ReplayReader.read(store.partFile(id).readBytes()) as ReplayReadResult.Ok).replay
        assertEquals(ReplayFormat.TRUNC_DISK_BEHIND, replay.truncatedReason)
        assertTrue(replay.complete)
        assertTrue(replay.frameCount in 1 until frames.size)
        // Coaching is exactly what it is without a recorder.
        assertEquals(alone.summary().reps, session.summary().reps)
        assertEquals(alone.summary().noReps, session.summary().noReps)
        io.shutdown()
    }

    @Test fun aKilledAppLeavesAReadablePrefix() {
        val store = ReplayStore(tmp.newFolder("recordings"))
        val io = Executors.newSingleThreadExecutor()
        val rec = recorder(store, io)
        val session = Coaches.session(spec)
        rec.start()
        for (f in squats(9)) rec.frame(f, session.update(f))
        // No finish: the app was killed.
        drain(io)
        val replay = (ReplayReader.read(store.partFile(id).readBytes()) as ReplayReadResult.Ok).replay
        assertFalse(replay.complete)
        // Four whole 2-second chunks made it to disk.
        assertTrue("${replay.frameCount}", replay.frameCount in 4 * 55..4 * 61)
        io.shutdown()
    }

    @Test fun saveRenamesOnlyAfterTheLastWrite() = runBlocking {
        val store = ReplayStore(tmp.newFolder("recordings"))
        val io = Executors.newSingleThreadExecutor()
        val hold = CountDownLatch(1)
        io.execute { hold.await() }
        val rec = recorder(store, io)
        val session = Coaches.session(spec)
        var info: RecordingInfo? = null
        rec.onFinished = { info = it }
        rec.start()
        for (f in squats(5)) rec.frame(f, session.update(f))
        rec.finish(session.summary())
        val committed = rec.commit()
        hold.countDown()
        assertTrue(committed.await())
        assertFalse(store.partFile(id).exists())
        val replay = (ReplayReader.read(store.file(id).readBytes()) as ReplayReadResult.Ok).replay
        assertTrue("END was written before the rename", replay.complete)
        assertEquals(id, info?.id)
        assertEquals(store.file(id).length(), info?.bytes)
        io.shutdown()
    }

    @Test fun abortAndDiscardDeleteTheFile() = runBlocking {
        val store = ReplayStore(tmp.newFolder("recordings"))
        val io = Executors.newSingleThreadExecutor()
        val rec = recorder(store, io)
        val session = Coaches.session(spec)
        rec.start()
        for (f in squats(3)) rec.frame(f, session.update(f))
        rec.abort()
        rec.finish(session.summary())
        drain(io)
        assertTrue(store.dir.listFiles().orEmpty().isEmpty())
        assertNull(rec.finished.await())

        val io2 = Executors.newSingleThreadExecutor()
        val rec2 = recorder(store, io2)
        rec2.start()
        for (f in squats(3)) rec2.frame(f, session.update(f))
        rec2.finish(session.summary())
        rec2.discard().await()
        assertTrue(store.dir.listFiles().orEmpty().isEmpty())
        io.shutdown(); io2.shutdown()
    }

    @Test fun lowStorageRecordsNothing() {
        val store = ReplayStore(tmp.newFolder("recordings"))
        val io = Executors.newSingleThreadExecutor()
        val rec = ReplayRecorder(store, ::header, io, newId = { id }, freeSpace = { 1024L })
        val session = Coaches.session(spec)
        rec.start()
        for (f in squats(3)) rec.frame(f, session.update(f))
        rec.finish(session.summary())
        drain(io)
        assertNull(rec.id)
        assertTrue(store.dir.listFiles().orEmpty().isEmpty())
        io.shutdown()
    }

    @Test fun thePipelineFeedsTheRecorderOnlyWhileLive() {
        val calls = mutableListOf<String>()
        val rec = object : SetRecorder {
            override fun start() { calls += "start" }
            override fun frame(frame: PoseFrame, state: app.klabs.kinetry.core.coach.CoachState) { if (calls.lastOrNull() != "frame") calls += "frame" }
            override fun switchSides(t: Long) { calls += "switch" }
            override fun finish(summary: app.klabs.kinetry.core.coach.SessionSummary) { calls += "finish" }
            override fun abort() { calls += "abort" }
        }
        var now = 0L
        val p = CoachPipeline<PoseFrame>(Coaches.session(spec), { it.run() }, { now }, spec = spec, recorder = rec)
        p.attach(object : Landmarker<PoseFrame> {
            override fun detectAsync(input: PoseFrame, timestampMs: Long) = p.onResult(PoseResult(timestampMs, input.landmarks, input.width, input.height, 10))
            override fun close() = Unit
        })
        val frames = squats(3)
        // Setup frames are not recorded.
        for (f in frames.take(10)) { now = f.timestampMs; p.offer(f.timestampMs) { f } }
        assertTrue(calls.isEmpty())
        p.startNow()
        for (f in frames.drop(10)) { now = f.timestampMs; p.offer(f.timestampMs) { f } }
        p.end { }
        p.close()
        assertEquals(listOf("start", "frame", "finish"), calls)

        // Closed mid-set: the replay is abandoned.
        calls.clear()
        val q = CoachPipeline<PoseFrame>(Coaches.session(spec), { it.run() }, { now }, spec = spec, recorder = rec)
        q.startNow()
        q.close()
        assertEquals(listOf("start", "abort"), calls.take(2))
    }
}
