package app.klabs.kinetry.core.cue

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Short one-off sounds on the session track at planned times (the rep breath, real-breath critique item 13): each
 * starts at the sample whose *heard* time is its planned time on the player's clock, so the output latency (read
 * from the AudioTrack's timestamp, as the bed does) is compensated, and nothing goes through SoundPool, whose
 * latency is unknown. A shot first seen up to [LATE_MS] late starts at once; later than that it is skipped.
 *
 * Fix round 1: speech ducks the shots by [DUCK_DB] over [BedMixer.DUCK_MS], as it ducks Real breath (UI S3), so a
 * rep exhale never masks the spoken count; [mix] with `stopping` (the track is closing) starts nothing new and fades
 * what still sounds over [BedMixer.FADE_MS], so the track can close and nothing is cut mid-sample (code M1); a shot
 * once started is never started again, whatever re-plans come between (tester T4).
 * Pure (no Android), so a JVM test checks the timing.
 */
class ShotMixer(val rate: Int) {
    private var planned: List<Long> = emptyList()

    /** Shots already started (or skipped), by planned time; kept across re-plans, pruned once long past. */
    private val started = HashSet<Long>()

    private class Voice(val pcm: ShortArray, var pos: Int)

    private val voices = ArrayList<Voice>()
    private var duck = 1.0
    private var fade = 1.0
    private val duckGain = 10.0.pow(-DUCK_DB / 20.0)
    private val duckStep = (1.0 - duckGain) / (rate * BedMixer.DUCK_MS / 1000.0)
    private val fadeStep = 1.0 / (rate * BedMixer.FADE_MS / 1000.0)

    /** The shots' heard times (player clock, ms). Shots already started keep playing and never start again. */
    fun plan(times: List<Long>) {
        planned = times.distinct().sorted()
    }

    /** True while a shot is still sounding. */
    val audible: Boolean get() = voices.isNotEmpty()

    /**
     * Adds the shots to [out], a chunk whose first sample is heard at [heardAtMs]. [pcmFor] gives the sound for the
     * shot planned at a time (null: none). [volume] 0..1. [ducked]: a line is being said. [stopping]: the track is
     * closing: no shot starts, and those sounding fade to silence and end.
     */
    fun mix(
        out: ShortArray, heardAtMs: Long, volume: Double, ducked: Boolean = false, stopping: Boolean = false,
        pcmFor: (Long) -> ShortArray?,
    ) {
        val chunkMs = out.size * 1000.0 / rate
        val wasQuiet = voices.isEmpty()
        if (!stopping) {
            fade = 1.0
            for (t in planned) {
                if (t in started) continue
                if (t >= heardAtMs + chunkMs) break
                started += t
                if (t < heardAtMs - LATE_MS) continue
                val pcm = pcmFor(t) ?: continue
                val offset = ((t - heardAtMs) * rate / 1000.0).roundToInt().coerceAtLeast(0)
                voices += Voice(pcm, -offset)
            }
            if (started.size > PRUNE_AT) started.removeAll { it < heardAtMs - PRUNE_MS }
        }
        val target = if (ducked) duckGain else 1.0
        // A shot that starts under a line starts ducked (the ramp is for a line that starts or ends over it).
        if (wasQuiet) duck = target
        if (voices.isEmpty()) return
        for (i in out.indices) {
            duck = if (duck < target) minOf(target, duck + duckStep) else maxOf(target, duck - duckStep)
            if (stopping) fade = maxOf(0.0, fade - fadeStep)
            var sum = 0.0
            for (v in voices) {
                val k = v.pos + i
                if (k >= 0 && k < v.pcm.size) sum += v.pcm[k]
            }
            if (sum != 0.0) out[i] = (out[i] + sum * volume * duck * fade).toInt().coerceIn(-32768, 32767).toShort()
        }
        val it = voices.iterator()
        while (it.hasNext()) {
            val v = it.next()
            v.pos += out.size
            if (v.pos >= v.pcm.size || (stopping && fade <= 0.0)) it.remove()
        }
    }

    /** Stops every shot now and forgets the plan (the set ends). */
    fun clear() {
        voices.clear()
        planned = emptyList()
        started.clear()
        fade = 1.0
    }

    companion object {
        /** A shot seen this late still plays (at once); a later one is skipped, never played off the beat. */
        const val LATE_MS = 40L

        /** Speech ducks a rep exhale as deep as Real breath (it sits in the speech band too). */
        const val DUCK_DB = RealBreath.DUCK_DB

        private const val PRUNE_AT = 256
        private const val PRUNE_MS = 60_000L
    }
}
