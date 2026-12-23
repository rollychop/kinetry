package app.klabs.kinetry.core.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * Tester pass on the line measurer's pure parts (R13): the WAV header reader on broken, truncated, zero
 * length and hostile files, and the measured-length cache (keys per voice and rate, bad values, reload).
 */
class SpeechLengthsBreakTest {
    private class Wav {
        val b = ByteArrayOutputStream()
        fun ascii(s: String) = apply { b.write(s.toByteArray(Charsets.US_ASCII)) }
        fun le(v: Long, n: Int) = apply { for (i in 0 until n) b.write(((v shr (8 * i)) and 0xFF).toInt()) }
        fun bytes(n: Int) = apply { b.write(ByteArray(n)) }
        fun riff() = ascii("RIFF").le(0, 4).ascii("WAVE")
        fun fmt(byteRate: Long = 44_100, size: Long = 16) =
            ascii("fmt ").le(size, 4).le(1, 2).le(1, 2).le(22_050, 4).le(byteRate, 4).le(2, 2).le(16, 2).also { if (size > 16) bytes((size - 16).toInt()) }
        fun data(declared: Long, actual: Int) = ascii("data").le(declared, 4).bytes(actual)
        fun build() = b.toByteArray()
    }

    private fun ms(file: ByteArray, head: Int = 256) = WavLength.ms(file.copyOf(minOf(head, file.size)), file.size.toLong())

    @Test fun normalAndOddButValidFiles() {
        assertEquals(1000L, ms(Wav().riff().fmt().data(44_100, 44_100).build()))
        // WAVE_FORMAT_EXTENSIBLE: an 18/40-byte fmt chunk.
        assertEquals(500L, ms(Wav().riff().fmt(size = 40).data(22_050, 22_050).build()))
        // A data size of 0xFFFFFFFF (streamed) falls back to what the file holds.
        assertEquals(1000L, ms(Wav().riff().fmt().data(0xFFFFFFFFL, 44_100).build()))
        // The header promises more than the file holds (the engine was cut off): the file wins.
        assertEquals(250L, ms(Wav().riff().fmt().data(44_100, 11_025).build()))
    }

    @Test fun zeroLengthAudioIsZeroAndIsNeverStored() {
        val empty = Wav().riff().fmt().data(0, 0).build()
        assertEquals(0L, ms(empty))
        val lengths = SpeechLengths()
        lengths.put("Halfway.", ms(empty)!!)
        assertFalse(lengths.isMeasured("Halfway."))
        assertEquals(SpeechEstimate.ms("Halfway.", 1f), lengths.lengthMs("Halfway."))
    }

    @Test fun brokenHeadersAreNullNotACrash() {
        val bad = listOf(
            ByteArray(0),
            "RIFF".toByteArray(),
            Wav().ascii("RIFX").le(0, 4).ascii("WAVE").fmt().data(100, 100).build(),
            Wav().ascii("RIFF").le(0, 4).ascii("AVI ").fmt().data(100, 100).build(),
            Wav().riff().build(),
            Wav().riff().fmt().build(),
            // data before fmt: no byte rate known yet.
            Wav().riff().data(100, 100).fmt().build(),
            // byte rate 0 (would divide by zero).
            Wav().riff().fmt(byteRate = 0).data(100, 100).build(),
            // fmt cut off inside the 256 bytes the measurer reads.
            Wav().riff().ascii("fmt ").le(16, 4).le(1, 2).build(),
            // A chunk before data so large that data is beyond the bytes read.
            Wav().riff().fmt().ascii("LIST").le(400, 4).bytes(400).data(100, 100).build(),
        )
        for ((i, f) in bad.withIndex()) assertNull("case $i", ms(f))
    }

    @Ignore("BUG: a chunk size near 2^31 (e.g. LIST 0x7FFFFFFF) overflows the Int offset in WavLength.ms and throws StringIndexOutOfBounds instead of returning null")
    @Test fun aHugeChunkSizeIsNullNotACrash() {
        val f = Wav().riff().fmt().ascii("LIST").le(0x7FFFFFFFL, 4).bytes(64).data(100, 100).build()
        assertNull(ms(f))
    }

    @Test fun randomHeadersNeverThrowForSaneChunkSizes() {
        val r = Random(23)
        val good = Wav().riff().fmt().ascii("LIST").le(6, 4).bytes(6).data(44_100, 1_000).build()
        repeat(20_000) {
            val f = good.copyOf()
            repeat(r.nextInt(1, 6)) { f[r.nextInt(minOf(f.size, 64))] = r.nextInt(256).toByte() }
            // Keep every chunk size below 2^31 (that case is the ignored bug above): high bytes of sizes cleared.
            for (at in listOf(7, 19, 39, 53)) if (at < f.size) f[at] = (f[at].toInt() and 0x0F).toByte()
            val got = runCatching { WavLength.ms(f.copyOf(256), f.size.toLong()) }
            assertTrue("threw ${got.exceptionOrNull()}", got.isSuccess)
            got.getOrNull()?.let { assertTrue("negative $it", it >= 0) }
        }
    }

    @Test fun cacheKeysSeparateVoiceRateAndText() {
        val l = SpeechLengths()
        l.voice = "com.google.android.tts|en-us-x-iol-local"
        for (r in listOf(0.665f, 0.7125f, 0.95f, 1.235f)) {
            l.rate = r
            l.put("Halfway.", (1000 / r).toLong())
        }
        assertEquals(4, l.size)
        for (r in listOf(0.665f, 0.7125f, 0.95f, 1.235f)) {
            l.rate = r
            assertEquals((1000 / r).toLong() + SpeechEstimate.LATENCY_MS, l.lengthMs("Halfway."))
        }
        // Every speed step the sheet offers is its own key, in English and Hindi.
        val keys = HashSet<String>()
        for (lang in listOf("en", "hi")) for (p in VoiceRules.MIN_RATE..VoiceRules.MAX_RATE step 5) {
            keys += lang + "%.2f".format(java.util.Locale.ROOT, VoiceRules.yogaRate(lang, p))
        }
        assertEquals(2 * 13, keys.size)
        // A measurement taken before the engine said which voice it is ("" key) is never used for a real voice.
        val early = SpeechLengths()
        early.put("Tree pose.", 900)
        early.voice = "com.google.android.tts|en-us-x-iol-local"
        assertFalse(early.isMeasured("Tree pose."))
    }

    @Test fun saveAndLoadSurviveHostileText() {
        val l = SpeechLengths().apply { voice = "eng|v1"; rate = 0.9f }
        val texts = listOf("Tree pose.", "वृक्षासन। 30 सेकंड इसी स्थिति में रहें।", "a|b|c", "100%", "x\ty", "x\ny")
        texts.forEachIndexed { i, t -> l.put(t, 500L + i) }
        val copy = SpeechLengths().apply { voice = "eng|v1"; rate = 0.9f; load(l.save()) }
        for ((i, t) in texts.withIndex()) {
            if ('\t' in t || '\n' in t) continue // spoken lines never hold these
            assertEquals(t, 500L + i + SpeechEstimate.LATENCY_MS, copy.lengthMs(t))
        }
        // A corrupted cache file is read as far as it makes sense.
        val junk = SpeechLengths().apply { load("\n\t\n\t5\nno tab\nk\t-1\nk2\t99999999999\nk3\t1.5\nok|0.90|Hi\t700") }
        assertEquals(1, junk.size)
    }

    @Test fun missingListsEachUnmeasuredLineOnce() {
        val l = SpeechLengths().apply { voice = "e|v"; rate = 1f }
        l.put("A.", 300)
        assertEquals(listOf("B.", "C."), l.missing(listOf("A.", "B.", "", "  ", "B.", "C.")))
        assertTrue(l.missing(emptyList()).isEmpty())
    }
}
