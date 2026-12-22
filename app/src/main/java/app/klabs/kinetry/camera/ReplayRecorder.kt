package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.CoachState
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.replay.ChunkCodec
import app.klabs.kinetry.core.replay.RecordingHeader
import app.klabs.kinetry.core.replay.ReplayEncoder
import app.klabs.kinetry.core.replay.ReplayFormat
import app.klabs.kinetry.data.ReplayStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

/**
 * What [CoachPipeline] tells a recorder, on its own thread (the coach thread): the set started, each
 * frame the coach judged with its state, the side switch, the end, or that it was abandoned. It never gets
 * a camera picture: the pipeline only has landmarks by then.
 */
interface SetRecorder {
    fun start()
    fun frame(frame: PoseFrame, state: CoachState)
    fun switchSides(t: Long)
    fun finish(summary: SessionSummary)
    fun abort()
}

/** A finished motion replay: its id, file size and the frame time it covers. */
data class RecordingInfo(val id: String, val bytes: Long, val durationMs: Long, val truncated: Int = 0)

/**
 * Records one camera set's motion replay ([ReplayEncoder]) into `<id>.krec.part` in [store].
 *
 * Encoding runs on the coach thread (a few µs a frame, no I/O). Each cut chunk is deflated and appended on
 * [io], a single low-priority thread, so the coach never waits on the disk: if more than [maxPending]
 * chunks queue up (about 16 s of set), the replay is marked truncated and recording stops, and coaching
 * goes on. A write error does the same. Every file operation ([commit], [discard], [abort]) is posted to
 * [io] behind the pending chunks, so a fast Save can never rename the file before its END is written.
 *
 * @param header the header for a new replay with this id, made when the set starts.
 */
class ReplayRecorder(
    private val store: ReplayStore,
    private val header: (id: String) -> RecordingHeader,
    private val io: ExecutorService = newIoExecutor(),
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val maxPending: Int = MAX_PENDING,
    /** Checked when the set starts: below [ReplayStore.MIN_FREE_BYTES] free, the set isn't recorded. */
    private val freeSpace: () -> Long = store::usableSpace,
) : SetRecorder {
    /** The replay's id, once the set has started recording. */
    @Volatile var id: String? = null
        private set

    /** The front camera is in use; the encoder writes a CAMERA record when it changes. */
    @Volatile var front: Boolean = true

    /** Called on the I/O thread when the replay has been written (null: it couldn't be). */
    @Volatile var onFinished: ((RecordingInfo?) -> Unit)? = null

    private val done = CompletableDeferred<RecordingInfo?>()

    /** What [finished] completed with (set just before it completes). */
    @Volatile var result: RecordingInfo? = null
        private set

    /** The finished replay (null if it couldn't be written, or nothing was recorded). */
    val finished: Deferred<RecordingInfo?> get() = done

    // Coach thread.
    private var encoder: ReplayEncoder? = null
    private var started = false
    private val pending = AtomicInteger(0)
    @Volatile private var ioFailed = false
    @Volatile private var aborted = false

    // I/O thread.
    private var stream: FileOutputStream? = null
    private var out: BufferedOutputStream? = null
    private var codec: ChunkCodec? = null

    /** Chunks waiting to be written (tests). */
    val pendingChunks: Int get() = pending.get()

    override fun start() {
        if (started || aborted) return
        started = true
        if (freeSpace() < ReplayStore.MIN_FREE_BYTES) return
        val i = newId()
        val enc = ReplayEncoder(header(i)).also { it.front = front }
        // An abort that landed while the header was made saw no id: nothing may be opened now.
        if (aborted) return
        id = i
        encoder = enc
        val pre = enc.preamble()
        post {
            // abort() may have run after the check above, before [id] was set; its delete is already queued.
            if (aborted) return@post
            try {
                store.dir.mkdirs()
                val s = FileOutputStream(store.partFile(i))
                stream = s
                out = BufferedOutputStream(s, 32 * 1024).also { it.write(pre) }
                codec = ChunkCodec()
            } catch (e: Exception) {
                ioFailed = true
            }
        }
    }

    override fun frame(frame: PoseFrame, state: CoachState) {
        val enc = encoder ?: return
        if (!enc.recording || aborted) return
        when {
            ioFailed -> enc.truncate(frame.timestampMs, ReplayFormat.TRUNC_WRITE_ERROR)
            pending.get() >= maxPending -> enc.truncate(frame.timestampMs, ReplayFormat.TRUNC_DISK_BEHIND)
            else -> {
                enc.front = front
                enc.frame(frame, state)
            }
        }
        drain(enc)
    }

    override fun switchSides(t: Long) {
        encoder?.switchSides(t)
    }

    /** Writes every chunk the encoder has cut; a TRUNCATED chunk goes even past [maxPending]. */
    private fun drain(enc: ReplayEncoder) {
        while (true) {
            val body = enc.takeChunk() ?: break
            write(body)
        }
    }

    private fun write(body: ByteArray) {
        pending.incrementAndGet()
        val posted = post {
            try {
                val o = out ?: return@post
                if (ioFailed) return@post
                o.write((codec ?: return@post).deflate(body))
                o.flush()
            } catch (e: Exception) {
                ioFailed = true
            } finally {
                pending.decrementAndGet()
            }
        }
        if (!posted) pending.decrementAndGet()
    }

    override fun finish(summary: SessionSummary) {
        val enc = encoder
        val i = id
        if (enc == null || i == null || aborted) {
            complete(null)
            return
        }
        enc.finish().forEach(::write)
        val duration = enc.durationMs
        val truncated = enc.truncated
        val posted = post {
            val info = try {
                val o = out
                if (o == null || ioFailed) null else {
                    o.flush()
                    stream?.fd?.sync()
                    RecordingInfo(i, store.partFile(i).length(), duration, truncated)
                }
            } catch (e: Exception) {
                null
            } finally {
                close()
            }
            complete(info)
        }
        if (!posted) complete(null)
    }

    private fun complete(info: RecordingInfo?) {
        // finish (I/O thread) and abort (main) can race: [result] always matches what [finished] holds.
        val won = synchronized(done) {
            if (done.isCompleted) false else { result = info; done.complete(info) }
        }
        if (won) onFinished?.invoke(info)
    }

    /** Stops recording and deletes the file (the set was abandoned before it ended). */
    override fun abort() {
        if (aborted) return
        aborted = true
        val i = id
        post {
            close()
            if (i != null) store.delete(i)
        }
        complete(null)
    }

    /**
     * Renames the finished replay to `.krec`, after everything queued; true when the saved file is there.
     * A replay that couldn't be written (a write error, or not finished) is never saved: its file is
     * deleted and this is false, so no set links a file with no END.
     */
    fun commit(): Deferred<Boolean> = onIo(false) {
        val i = id ?: return@onIo false
        if (!done.isCompleted || result?.id != i) {
            close()
            store.delete(i)
            false
        } else {
            store.commit(i)
        }
    }

    /** Deletes the replay (Discard, or leaving without saving), after everything queued. */
    fun discard(): Deferred<Unit> = onIo(Unit) {
        close()
        id?.let(store::delete)
    }

    /** Lets the I/O thread finish what is queued, then end. */
    fun shutdown() {
        io.shutdown()
    }

    private fun <T> onIo(fallback: T, block: () -> T): Deferred<T> {
        val d = CompletableDeferred<T>()
        if (!post { d.complete(runCatching(block).getOrDefault(fallback)) }) d.complete(fallback)
        return d
    }

    private fun close() {
        runCatching { out?.close() }
        runCatching { stream?.close() }
        out = null; stream = null
        codec?.end(); codec = null
    }

    private fun post(block: () -> Unit): Boolean = try {
        io.execute(block)
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    companion object {
        /** About 16 s of chunks may wait for the disk before the replay is cut short. */
        const val MAX_PENDING = 8

        fun newIoExecutor(): ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "kinetry-rec-io").apply { priority = Thread.MIN_PRIORITY; isDaemon = true }
        }
    }
}
