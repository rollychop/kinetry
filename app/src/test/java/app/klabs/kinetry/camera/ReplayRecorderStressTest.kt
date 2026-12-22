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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Tester pass on [ReplayRecorder]: a slow (not stuck) disk, a tight queue, write errors, abort / finish /
 * commit / discard in every order and from two threads, a shut-down I/O thread, and the abort-during-start
 * window.
 */
class ReplayRecorderStressTest {
    @get:Rule val tmp = TemporaryFolder()

    private val spec = TestData.repo.exercise("squat")!!.camera!!
    private val frames: List<PoseFrame> by lazy {
        val (a, b) = archetypePoses("squat")
        SyntheticPose(GlyphView.SIDE, jitterPx = 1.0).run(0, 12_000, { t -> GlyphPose.lerp(a, b, 0.95 * cycle(t, 1500)) })
    }

    private fun header(i: String) = RecordingHeader(id = i, exerciseId = "squat", coachId = "squat", kind = "REPS", view = "SIDE", keyLabel = "KNEE")

    private var n = 0
    private fun newId() = "6f0c1d2e-3a4b-4c5d-8e9f-%012d".format(++n)

    private fun drain(io: ExecutorService) {
        val done = CountDownLatch(1)
        io.execute { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
    }

    private fun read(f: File) = (ReplayReader.read(f.readBytes()) as ReplayReadResult.Ok).replay

    @Test fun aSlowDiskWithinTheBoundLosesNothing() {
        val store = ReplayStore(tmp.newFolder("r"))
        val io = Executors.newSingleThreadExecutor()
        // Each write waits 40 ms: slow, but it keeps up with the queue bound.
        val slow = object : java.util.concurrent.AbstractExecutorService() {
            override fun execute(command: Runnable) = io.execute { Thread.sleep(40); command.run() }
            override fun shutdown() = io.shutdown()
            override fun shutdownNow(): MutableList<Runnable> = io.shutdownNow()
            override fun isShutdown() = io.isShutdown
            override fun isTerminated() = io.isTerminated
            override fun awaitTermination(timeout: Long, unit: TimeUnit) = io.awaitTermination(timeout, unit)
        }
        val id = newId()
        val rec = ReplayRecorder(store, ::header, slow, newId = { id }, freeSpace = { Long.MAX_VALUE })
        val session = Coaches.session(spec)
        rec.start()
        var most = 0
        for (f in frames) {
            rec.frame(f, session.update(f))
            most = maxOf(most, rec.pendingChunks)
            Thread.sleep(0, 200_000)
        }
        rec.finish(session.summary())
        val info = runBlocking { rec.finished.await() }
        assertNotNull(info)
        assertEquals(0, info!!.truncated)
        assertTrue("queue stayed under the bound ($most)", most <= ReplayRecorder.MAX_PENDING)
        val replay = read(store.partFile(id))
        assertTrue(replay.complete)
        assertEquals(frames.size, replay.frameCount)
        assertEquals(store.partFile(id).length(), info.bytes)
        io.shutdown()
    }

    @Test fun aTightQueueCutsTheReplayShortButStillWritesTheTruncatedRecordAndEnd() {
        val store = ReplayStore(tmp.newFolder("r"))
        val io = Executors.newSingleThreadExecutor()
        val hold = CountDownLatch(1)
        io.execute { hold.await() }
        val id = newId()
        val rec = ReplayRecorder(store, ::header, io, newId = { id }, maxPending = 2, freeSpace = { Long.MAX_VALUE })
        val session = Coaches.session(spec)
        val alone = Coaches.session(spec)
        rec.start()
        for (f in frames) { rec.frame(f, session.update(f)); alone.update(f) }
        // The bound, plus the TRUNCATED chunk that goes past it.
        assertEquals(3, rec.pendingChunks)
        rec.finish(session.summary())
        hold.countDown()
        val info = runBlocking { rec.finished.await() }!!
        assertEquals(ReplayFormat.TRUNC_DISK_BEHIND, info.truncated)
        val replay = read(store.partFile(id))
        assertTrue("END after TRUNCATED", replay.complete)
        assertEquals(ReplayFormat.TRUNC_DISK_BEHIND, replay.truncatedReason)
        assertTrue(replay.frameCount in 1 until frames.size)
        // Frames up to the cut are the first ones, in order.
        assertEquals(frames.take(replay.frameCount).map { it.timestampMs }, (0 until replay.frameCount).map { replay.time(it) })
        assertEquals(alone.summary().reps, session.summary().reps)
        io.shutdown()
    }

    @Test fun aFolderThatCannotBeWrittenIsAWriteErrorNotACrash() {
        val notADir = tmp.newFile("recordings") // a file where the folder should be
        val store = ReplayStore(notADir)
        val io = Executors.newSingleThreadExecutor()
        val rec = ReplayRecorder(store, ::header, io, newId = ::newId, freeSpace = { Long.MAX_VALUE })
        val session = Coaches.session(spec)
        val calls = AtomicInteger()
        rec.onFinished = { calls.incrementAndGet() }
        rec.start()
        drain(io)
        for (f in frames) rec.frame(f, session.update(f))
        rec.finish(session.summary())
        assertNull(runBlocking { rec.finished.await() })
        drain(io)
        assertEquals(1, calls.get())
        assertEquals(0, rec.pendingChunks)
        io.shutdown()
    }

    @Test fun aReplayThatHitAWriteErrorMidSetIsNeverSavedAndItsFileGoes() = runBlocking {
        val store = ReplayStore(tmp.newFolder("r"))
        val io = Executors.newSingleThreadExecutor()
        val id = newId()
        val rec = ReplayRecorder(store, ::header, io, newId = { id }, freeSpace = { Long.MAX_VALUE })
        val s = Coaches.session(spec)
        rec.start()
        val half = frames.size / 2
        frames.take(half).forEach { rec.frame(it, s.update(it)) }
        drain(io)
        assertTrue(store.partFile(id).length() > 0)
        // The disk fails under the open file: the next write throws.
        io.submit {
            (ReplayRecorder::class.java.getDeclaredField("stream").apply { isAccessible = true }.get(rec) as java.io.FileOutputStream).close()
        }.get()
        frames.drop(half).forEach { rec.frame(it, s.update(it)) }
        rec.finish(s.summary())
        assertNull(rec.finished.await())
        assertFalse("a part with no END is never saved", rec.commit().await())
        assertFalse(store.exists(id))
        io.shutdown()
    }

    @Test fun finishAndAbortRacingFromTwoThreadsLeaveNoFileAndCallBackOnce() {
        val store = ReplayStore(tmp.newFolder("r"))
        val rnd = Random(4)
        repeat(60) { round ->
            val io = Executors.newSingleThreadExecutor()
            val coach = Executors.newSingleThreadExecutor()
            val rec = ReplayRecorder(store, ::header, io, newId = ::newId, freeSpace = { Long.MAX_VALUE })
            val calls = AtomicInteger()
            rec.onFinished = { calls.incrementAndGet() }
            val session = Coaches.session(spec)
            coach.submit { rec.start() }.get()
            val cut = rnd.nextInt(frames.size)
            val fed = coach.submit {
                for ((i, f) in frames.withIndex()) {
                    rec.frame(f, session.update(f))
                    if (i == cut) rec.finish(session.summary())
                }
                rec.finish(session.summary())
            }
            // The screen is left (abort) at a random moment from another thread.
            Thread.sleep(rnd.nextLong(3))
            rec.abort()
            rec.discard()
            fed.get(10, TimeUnit.SECONDS)
            coach.shutdown()
            drain(io)
            runBlocking { rec.finished.await() }
            drain(io)
            assertEquals("round $round: one callback", 1, calls.get())
            assertTrue("round $round: ${store.dir.list()?.toList()}", store.dir.listFiles().orEmpty().isEmpty())
            io.shutdown()
        }
    }

    @Test fun everyOrderOfCommitAndDiscardEndsAsTheLastOneSays() = runBlocking {
        val store = ReplayStore(tmp.newFolder("r"))
        // commit, then discard: gone.
        run {
            val io = Executors.newSingleThreadExecutor()
            val id = newId()
            val rec = ReplayRecorder(store, ::header, io, newId = { id }, freeSpace = { Long.MAX_VALUE })
            val s = Coaches.session(spec)
            rec.start(); frames.take(90).forEach { rec.frame(it, s.update(it)) }; rec.finish(s.summary())
            assertTrue(rec.commit().await())
            rec.discard().await()
            assertFalse(store.exists(id))
            io.shutdown()
        }
        // discard, then commit: nothing to commit.
        run {
            val io = Executors.newSingleThreadExecutor()
            val id = newId()
            val rec = ReplayRecorder(store, ::header, io, newId = { id }, freeSpace = { Long.MAX_VALUE })
            val s = Coaches.session(spec)
            rec.start(); frames.take(90).forEach { rec.frame(it, s.update(it)) }; rec.finish(s.summary())
            rec.discard()
            assertFalse(rec.commit().await())
            assertFalse(store.exists(id))
            io.shutdown()
        }
        // commit twice, finish twice: one saved, complete file and one callback.
        run {
            val io = Executors.newSingleThreadExecutor()
            val id = newId()
            val rec = ReplayRecorder(store, ::header, io, newId = { id }, freeSpace = { Long.MAX_VALUE })
            val calls = AtomicInteger()
            rec.onFinished = { calls.incrementAndGet() }
            val s = Coaches.session(spec)
            rec.start(); frames.take(90).forEach { rec.frame(it, s.update(it)) }
            rec.finish(s.summary()); rec.finish(s.summary())
            assertTrue(rec.commit().await()); assertTrue(rec.commit().await())
            assertTrue(read(store.file(id)).complete)
            assertEquals(1, calls.get())
            io.shutdown()
        }
        // abort after a commit (back out after Save failed): the saved file goes too.
        run {
            val io = Executors.newSingleThreadExecutor()
            val id = newId()
            val rec = ReplayRecorder(store, ::header, io, newId = { id }, freeSpace = { Long.MAX_VALUE })
            val s = Coaches.session(spec)
            rec.start(); frames.take(90).forEach { rec.frame(it, s.update(it)) }; rec.finish(s.summary())
            rec.commit().await()
            rec.abort()
            rec.discard().await()
            assertFalse(store.exists(id))
            io.shutdown()
        }
    }

    @Test fun aShutDownIoThreadNeverThrowsOnTheCoachThread() = runBlocking {
        val store = ReplayStore(tmp.newFolder("r"))
        val io = Executors.newSingleThreadExecutor()
        val rec = ReplayRecorder(store, ::header, io, newId = ::newId, freeSpace = { Long.MAX_VALUE })
        val s = Coaches.session(spec)
        rec.start()
        frames.take(100).forEach { rec.frame(it, s.update(it)) }
        rec.shutdown()
        io.awaitTermination(5, TimeUnit.SECONDS)
        frames.drop(100).forEach { rec.frame(it, s.update(it)) }
        rec.finish(s.summary())
        assertNull(rec.finished.await())
        assertFalse(rec.commit().await())
        rec.discard().await()
        rec.abort()
        assertEquals(0, rec.pendingChunks)
    }

    @Test fun nothingIsRecordedBeforeStartOrAfterAbort() {
        val store = ReplayStore(tmp.newFolder("r"))
        val io = Executors.newSingleThreadExecutor()
        val rec = ReplayRecorder(store, ::header, io, newId = ::newId, freeSpace = { Long.MAX_VALUE })
        val s = Coaches.session(spec)
        frames.take(50).forEach { rec.frame(it, s.update(it)) }
        rec.switchSides(100)
        assertNull(rec.id)
        rec.abort()
        rec.start()
        frames.forEach { rec.frame(it, s.update(it)) }
        drain(io)
        assertNull("no start after an abort", rec.id)
        assertTrue(store.dir.listFiles().orEmpty().isEmpty())
        io.shutdown()
    }

    /**
     * abort() (main thread, screen left) can land while start() (coach thread) is between its aborted check
     * and setting [ReplayRecorder.id]: abort then sees no id and deletes nothing, so start must not go on to
     * open `<id>.krec.part`. Shown deterministically by aborting from inside the header callback, which
     * start() calls in that window.
     */
    @Test fun anAbortDuringStartLeavesNoFile() = runBlocking {
        val store = ReplayStore(tmp.newFolder("r"))
        val io = Executors.newSingleThreadExecutor()
        lateinit var rec: ReplayRecorder
        rec = ReplayRecorder(store, { i -> rec.abort(); header(i) }, io, newId = ::newId, freeSpace = { Long.MAX_VALUE })
        rec.start()
        drain(io)
        assertNull(rec.finished.await())
        assertTrue("left behind: ${store.dir.list()?.toList()}", store.dir.listFiles().orEmpty().isEmpty())
        io.shutdown()
    }
}
