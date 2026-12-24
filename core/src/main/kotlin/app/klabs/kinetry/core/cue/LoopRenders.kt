package app.klabs.kinetry.core.cue

import java.util.concurrent.Executor

/**
 * The breath loops rendered ahead (SessionAudio's cache and its background renders), pure so a JVM test covers it.
 *
 * - One render per key at a time; a finished loop is kept until [evict]ed, and at most [maxBytes] of loops are kept
 *   (least recently used go first: fix round 1, memory N2/N3).
 * - A render that throws anything (an OutOfMemoryError, a decoder Error) marks its key failed: it is never tried
 *   again ([failed]), so the bed falls back to Air at once instead of rendering ~30 MB every 130 ms (code review S1).
 * - [onDone] runs after every render, loop or not (the bed may be waiting for it).
 */
class LoopRenders(private val executor: Executor, private val maxBytes: Long, private val onDone: () -> Unit) {
    private val loops = LinkedHashMap<String, ShortArray>(8, 0.75f, true)
    private val pending = HashSet<String>()
    private val failedKeys = HashSet<String>()

    /** The loop for [key], or null while it renders, failed, or was never asked for. */
    fun get(key: String): ShortArray? = synchronized(this) { loops[key] }

    fun failed(key: String): Boolean = synchronized(this) { key in failedKeys }

    fun pending(key: String): Boolean = synchronized(this) { key in pending }

    /** Renders [key] with [make] in the background unless it is there, rendering, or failed. A null result is no loop. */
    fun render(key: String, make: () -> ShortArray?) {
        synchronized(this) {
            if (key in loops || key in pending || key in failedKeys) return
            pending += key
        }
        executor.execute {
            val pcm = try {
                make()
            } catch (t: Throwable) {
                synchronized(this) { failedKeys += key }
                null
            }
            synchronized(this) {
                pending -= key
                if (pcm != null) {
                    loops[key] = pcm
                    trim()
                }
            }
            onDone()
        }
    }

    /** Drops the loops whose keys match [which] (an older hold's Real breath, another pace). */
    fun evict(which: (String) -> Boolean) = synchronized(this) { loops.keys.removeAll(which); Unit }

    /** Bytes of loops kept now. */
    val bytes: Long get() = synchronized(this) { loops.values.sumOf { 2L * it.size } }

    private fun trim() {
        var total = loops.values.sumOf { 2L * it.size }
        val it = loops.entries.iterator()
        while (total > maxBytes && loops.size > 1 && it.hasNext()) {
            total -= 2L * it.next().value.size
            it.remove()
        }
    }
}
