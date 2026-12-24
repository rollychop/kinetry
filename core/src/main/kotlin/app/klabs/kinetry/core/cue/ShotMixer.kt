package app.klabs.kinetry.core.cue

import kotlin.math.roundToInt

/**
 * Short one-off sounds on the session track at planned times (the rep breath, real-breath critique item 13): each
 * starts at the sample whose *heard* time is its planned time on the player's clock, so the output latency (read
 * from the AudioTrack's timestamp, as the bed does) is compensated, and nothing goes through SoundPool, whose
 * latency is unknown. A shot first seen up to [LATE_MS] late starts at once; later than that it is skipped.
 * Pure (no Android), so a JVM test checks the timing.
 */
class ShotMixer(val rate: Int) {
    private var planned: List<Long> = emptyList()
    private val started = HashSet<Long>()

    private class Voice(val pcm: ShortArray, var pos: Int)

    private val voices = ArrayList<Voice>()

    /** The shots' heard times (player clock, ms). Shots already started keep playing. */
    fun plan(times: List<Long>) {
        planned = times.distinct().sorted()
        started.retainAll(planned.toSet())
    }

    /** True while a shot is still sounding. */
    val audible: Boolean get() = voices.isNotEmpty()

    /**
     * Adds the shots to [out], a chunk whose first sample is heard at [heardAtMs]. [pcmFor] gives the sound for the
     * shot planned at a time (null: none). [volume] 0..1.
     */
    fun mix(out: ShortArray, heardAtMs: Long, volume: Double, pcmFor: (Long) -> ShortArray?) {
        val chunkMs = out.size * 1000.0 / rate
        for (t in planned) {
            if (t in started) continue
            if (t >= heardAtMs + chunkMs) break
            started += t
            if (t < heardAtMs - LATE_MS) continue
            val pcm = pcmFor(t) ?: continue
            val offset = ((t - heardAtMs) * rate / 1000.0).roundToInt().coerceAtLeast(0)
            voices += Voice(pcm, -offset)
        }
        if (voices.isEmpty()) return
        val it = voices.iterator()
        while (it.hasNext()) {
            val v = it.next()
            for (i in out.indices) {
                val k = v.pos + i
                if (k < 0) continue
                if (k >= v.pcm.size) break
                out[i] = (out[i] + v.pcm[k] * volume).toInt().coerceIn(-32768, 32767).toShort()
            }
            v.pos += out.size
            if (v.pos >= v.pcm.size) it.remove()
        }
    }

    /** Stops every shot now and forgets the plan (the track closes or the set ends). */
    fun clear() {
        voices.clear()
        planned = emptyList()
        started.clear()
    }

    companion object {
        /** A shot seen this late still plays (at once); a later one is skipped, never played off the beat. */
        const val LATE_MS = 40L
    }
}
