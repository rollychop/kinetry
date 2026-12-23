package app.klabs.kinetry.core.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The shipped cue sounds (critique R7): one OGG Vorbis per [CueSound], mono, 48 kHz, each within ±10 ms of
 * its length, and all of them together within the size budget. Reads the files themselves.
 */
class CueSoundAssetTest {
    private val raw = File(System.getProperty("kinetry.raw") ?: "../app/src/main/res/raw")

    private class Ogg(val channels: Int, val rate: Int, val samples: Long)

    /** Reads the Vorbis identification header and the last page's granule position (the sample count). */
    private fun read(f: File): Ogg {
        val b = f.readBytes()
        fun u32(i: Int) = (b[i].toLong() and 0xFF) or ((b[i + 1].toLong() and 0xFF) shl 8) or
            ((b[i + 2].toLong() and 0xFF) shl 16) or ((b[i + 3].toLong() and 0xFF) shl 24)
        fun u64(i: Int) = u32(i) or (u32(i + 4) shl 32)
        var pos = 0
        var channels = -1
        var rate = -1
        var granule = -1L
        while (pos + 27 <= b.size) {
            assertEquals("OggS page at $pos in ${f.name}", "OggS", String(b, pos, 4, Charsets.US_ASCII))
            val segs = b[pos + 26].toInt() and 0xFF
            var body = 0
            for (k in 0 until segs) body += b[pos + 27 + k].toInt() and 0xFF
            val payload = pos + 27 + segs
            if (channels < 0) {
                assertEquals(1, b[payload].toInt())
                assertEquals("vorbis", String(b, payload + 1, 6, Charsets.US_ASCII))
                channels = b[payload + 11].toInt() and 0xFF
                rate = u32(payload + 12).toInt()
            }
            val g = u64(pos + 6)
            if (g >= 0) granule = g
            pos = payload + body
        }
        assertEquals("whole pages in ${f.name}", b.size, pos)
        return Ogg(channels, rate, granule)
    }

    @Test fun everyCueSoundShipsMonoAt48kHzAtItsLength() {
        for (s in CueSound.entries) {
            val f = File(raw, "cue_${s.file}.ogg")
            assertTrue("missing ${f.path}", f.exists())
            val ogg = read(f)
            assertEquals("${s.file} mono", 1, ogg.channels)
            assertEquals("${s.file} 48 kHz", 48_000, ogg.rate)
            val ms = ogg.samples * 1000 / ogg.rate
            assertTrue("${s.file} is $ms ms, spec ${s.durationMs}", kotlin.math.abs(ms - s.durationMs) <= 10)
        }
    }

    @Test fun theSoundsFitTheBudgetAndNothingElseIsThere() {
        val files = raw.listFiles { f -> f.name.startsWith("cue_") }.orEmpty()
        assertEquals(CueSound.entries.map { "cue_${it.file}.ogg" }.sorted(), files.map { it.name }.sorted())
        val total = files.sumOf { it.length() }
        assertTrue("cue sounds are $total bytes", total <= 120 * 1024)
    }
}
