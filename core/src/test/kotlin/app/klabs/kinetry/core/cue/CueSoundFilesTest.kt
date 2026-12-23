package app.klabs.kinetry.core.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * M-S tester: the shipped OGGs are whole and decodable (every page's CRC, all three Vorbis headers), and
 * the generator, its hash list and [CueSound] agree on names and lengths.
 */
class CueSoundFilesTest {
    private val raw = File(System.getProperty("kinetry.raw") ?: "../app/src/main/res/raw").canonicalFile
    private val tools = File(raw, "../../../../../tools/sounds").canonicalFile

    /** Ogg's CRC-32 (polynomial 0x04c11db7, no reflection, initial 0). */
    private val table = IntArray(256) { i ->
        var r = i shl 24
        repeat(8) { r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04c11db7 else r shl 1 }
        r
    }

    private fun crc(b: ByteArray, from: Int, to: Int, zeroFrom: Int): Int {
        var c = 0
        for (i in from until to) {
            val v = if (i in zeroFrom until zeroFrom + 4) 0 else b[i].toInt() and 0xFF
            c = (c shl 8) xor table[((c ushr 24) xor v) and 0xFF]
        }
        return c
    }

    @Test fun everyOggPageHasAValidCrcAndTheStreamIsComplete() {
        for (s in CueSound.entries) {
            val f = File(raw, "cue_${s.file}.ogg")
            val b = f.readBytes()
            var pos = 0
            var pages = 0
            var serial: Int? = null
            var seq = 0
            var sawEos = false
            val packetTypes = ArrayList<Int>()
            while (pos < b.size) {
                assertEquals("${f.name} page $pages capture", "OggS", String(b, pos, 4, Charsets.US_ASCII))
                val flags = b[pos + 5].toInt()
                val segs = b[pos + 26].toInt() and 0xFF
                var body = 0
                for (k in 0 until segs) body += b[pos + 27 + k].toInt() and 0xFF
                val end = pos + 27 + segs + body
                assertTrue("${f.name} page $pages truncated", end <= b.size)
                fun u32(i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
                    ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)
                assertEquals("${f.name} page $pages CRC", u32(pos + 22), crc(b, pos, end, pos + 22))
                val ser = u32(pos + 14)
                if (serial == null) serial = ser
                assertEquals("${f.name} one logical stream", serial, ser)
                assertEquals("${f.name} page sequence", seq++, u32(pos + 18))
                if (pages == 0) assertTrue("${f.name} first page is BOS", flags and 2 != 0)
                if (flags and 4 != 0) sawEos = true
                // The first byte of the first packets: Vorbis headers 1, 3, 5 come first.
                if (packetTypes.size < 3 && body > 0) {
                    var p = pos + 27 + segs
                    var k = 0
                    val cont = flags and 1 != 0
                    var first = !cont
                    while (k < segs && packetTypes.size < 3) {
                        var len = 0
                        var lacing: Int
                        do { lacing = b[pos + 27 + k].toInt() and 0xFF; len += lacing; k++ } while (lacing == 255 && k < segs)
                        if (first && len >= 7 && String(b, p + 1, 6, Charsets.US_ASCII) == "vorbis") packetTypes += b[p].toInt()
                        first = true
                        p += len
                    }
                }
                pos = end
                pages++
            }
            assertTrue("${f.name} ends with an EOS page", sawEos)
            assertEquals("${f.name} identification, comment, setup headers", listOf(1, 3, 5), packetTypes)
        }
    }

    @Test fun theGeneratorsLengthsMatchCueSound() {
        val py = File(tools, "gen_sounds.py").readText()
        val table = Regex("""^\s*"(\w+)": \(\w+, (\d+), -?[\d.]+\),""", RegexOption.MULTILINE)
            .findAll(py).associate { it.groupValues[1] to it.groupValues[2].toLong() }
        assertEquals(CueSound.entries.associate { it.file to it.durationMs }, table)
    }

    @Test fun theHashListNamesEveryCueOnceWithAFullHash() {
        val lines = File(tools, "wav-sha256.txt").readLines().filter { it.isNotBlank() }
        val names = lines.map { l ->
            val (hash, name) = l.split(Regex("\\s+"), limit = 2)
            assertTrue("sha-256 hex for $name", hash.matches(Regex("[0-9a-f]{64}")))
            name.removeSuffix(".wav")
        }
        assertEquals(CueSound.entries.map { it.file }.sorted(), names.sorted())
        assertEquals("no hash twice (two sounds the same)", lines.size, lines.map { it.substringBefore(' ') }.toSet().size)
    }

    @Test fun eachOggIsSmallButNotEmptyAndLongerSoundsAreBigger() {
        val sizes = CueSound.entries.associateWith { File(raw, "cue_${it.file}.ogg").length() }
        for ((s, n) in sizes) assertTrue("${s.file} is $n bytes", n in 3_000..20_000)
        // Vorbis headers are ~3-4 KB; past that, size follows length.
        assertTrue(sizes.getValue(CueSound.FINISH) > sizes.getValue(CueSound.TICK))
        assertTrue(sizes.getValue(CueSound.INHALE) > sizes.getValue(CueSound.GO))
    }
}
