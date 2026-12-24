package app.klabs.kinetry.core.diet

import org.junit.Ignore
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D4b tester: edge cases of the photo index and its scoring (ties, non-food, bad vectors, bad files). */
class VisionScoringEdgeTest {
    private fun index(dishes: List<Pair<String, FloatArray>>, nonFood: List<FloatArray> = emptyList()): VisionIndex {
        val dim = (dishes.firstOrNull()?.second ?: nonFood.first()).size
        return VisionIndex(
            "0".repeat(64), dim, dishes.map { it.first },
            dishes.flatMap { VisionScoring.normalised(it.second).toList() }.toFloatArray(),
            nonFood.flatMap { VisionScoring.normalised(it).toList() }.toFloatArray(),
        )
    }

    private val three = index(
        listOf("a" to floatArrayOf(1f, 0f, 0f, 0f), "b" to floatArrayOf(0f, 1f, 0f, 0f), "c" to floatArrayOf(0f, 0f, 1f, 0f)),
        nonFood = listOf(floatArrayOf(0f, 0f, 0f, 1f)),
    )

    /** Bytes in the layout of tools/diet-data/vision/index_file.py, with [halves] as the raw vector values. */
    private fun bytes(ids: List<String>, nonFood: Int, dim: Int, halves: ShortArray, version: Int = 1, magic: String = "KVIX"): ByteArray {
        val idBytes = ids.map { it.encodeToByteArray() }
        val b = ByteBuffer.allocate(16 + 32 + idBytes.sumOf { 2 + it.size } + halves.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put(magic.encodeToByteArray()).putShort(version.toShort()).putShort(dim.toShort()).putInt(ids.size).putInt(nonFood)
        b.put(ByteArray(32) { 0x11 })
        for (i in idBytes) { b.putShort(i.size.toShort()); b.put(i) }
        for (h in halves) b.putShort(h)
        return b.array()
    }

    private val one: Short = 0x3C00
    private val zero: Short = 0

    // ---- ties -------------------------------------------------------------------------------------------------

    @Test fun tiesKeepTheIndexOrderEveryTime() {
        val e = floatArrayOf(1f, 1f, 0f, 0f)
        val first = VisionScoring.score(e, three).suggestions.map { it.id }
        repeat(5) { assertEquals(first, VisionScoring.score(e, three).suggestions.map { it.id }) }
        assertEquals(listOf("a", "b"), first.take(2), "equal scores keep the index's order")
    }

    @Ignore("BUG: a 50/50 tie labels both dishes Close match (match() uses p >= 0.5)")
    @Test fun aTwoWayTieIsNotTwoCloseMatches() {
        // Two dishes exactly as likely: neither is a "Close match" while the other is just as close.
        val r = VisionScoring.score(floatArrayOf(1f, 1f, 0f, 0f), three)
        assertTrue(r.suggestions.count { it.match == VisionScoring.Match.CLOSE } <= 1, "${r.suggestions}")
    }

    @Test fun probabilitiesSumToOneAndAreFinite() {
        val r = VisionScoring.score(floatArrayOf(0.3f, 0.2f, 0.1f, 0f), three, top = 10)
        assertEquals(3, r.suggestions.size)
        assertEquals(1.0, r.suggestions.sumOf { it.probability }, 1e-9)
        assertTrue(r.suggestions.all { it.probability.isFinite() })
    }

    @Test fun topZeroAndTopLargerThanTheIndex() {
        assertTrue(VisionScoring.score(floatArrayOf(1f, 0f, 0f, 0f), three, top = 0).suggestions.isEmpty())
        assertEquals(3, VisionScoring.score(floatArrayOf(1f, 0f, 0f, 0f), three, top = 99).suggestions.size)
    }

    // ---- non-food ---------------------------------------------------------------------------------------------

    @Test fun clearlyNotFoodIsFlagged() {
        assertTrue(VisionScoring.score(floatArrayOf(0f, 0f, 0f, 1f), three).notFood)
    }

    @Ignore("BUG: notFood result still labels the top dish Close match (UI M1 contradiction)")
    @Test fun notFoodNeverComesWithACloseMatch() {
        // The photo screen shows "This doesn't look like food" above the list: no row may then say "Close match".
        val r = VisionScoring.score(floatArrayOf(0.2f, 0f, 0f, 1f), three)
        assertTrue(r.notFood)
        assertTrue(r.suggestions.none { it.match == VisionScoring.Match.CLOSE }, "${r.suggestions}")
    }

    @Test fun noNonFoodPromptsMeansNeverNotFood() {
        val i = index(listOf("a" to floatArrayOf(1f, 0f), "b" to floatArrayOf(0f, 1f)))
        assertEquals(0, i.nonFoodCount)
        assertFalse(VisionScoring.score(floatArrayOf(-1f, -1f), i).notFood)
    }

    @Test fun onlyNonFoodPromptsGivesNoSuggestionsAndNoCrash() {
        val i = index(emptyList(), nonFood = listOf(floatArrayOf(0f, 1f)))
        val r = VisionScoring.score(floatArrayOf(0f, 1f), i)
        assertTrue(r.suggestions.isEmpty())
    }

    @Test fun nothingAllowedGivesNoSuggestions() {
        val r = VisionScoring.score(floatArrayOf(1f, 0f, 0f, 0f), three) { false }
        assertTrue(r.suggestions.isEmpty())
    }

    // ---- bad embeddings ---------------------------------------------------------------------------------------

    @Ignore("BUG: NaN embedding gives 3 Long shot rows with NaN probability")
    @Test fun aNaNEmbeddingSuggestsNothing() {
        // A broken model output must not become three "Long shot" rows with NaN behind them.
        val r = VisionScoring.score(floatArrayOf(Float.NaN, 0f, 0f, 0f), three)
        assertTrue(r.suggestions.isEmpty(), "${r.suggestions}")
    }

    @Ignore("BUG: infinite embedding gives 3 Long shot rows with NaN probability")
    @Test fun anInfiniteEmbeddingSuggestsNothing() {
        val r = VisionScoring.score(floatArrayOf(Float.POSITIVE_INFINITY, 0f, 0f, 0f), three)
        assertTrue(r.suggestions.all { it.probability.isFinite() } && r.suggestions.isEmpty(), "${r.suggestions}")
    }

    @Ignore("BUG: all-zero embedding gives 3 Possible rows (uniform softmax)")
    @Test fun aZeroEmbeddingSuggestsNothing() {
        // An all-zero vector carries no information; a uniform softmax would call every dish "Possible".
        val r = VisionScoring.score(FloatArray(4), three)
        assertTrue(r.suggestions.isEmpty(), "${r.suggestions}")
    }

    @Test fun wrongDimsAreRefused() {
        assertFailsWith<IllegalArgumentException> { VisionScoring.score(FloatArray(3) { 1f }, three) }
        assertFailsWith<IllegalArgumentException> { VisionScoring.score(FloatArray(5) { 1f }, three) }
        assertFailsWith<IllegalArgumentException> { VisionScoring.score(FloatArray(0), three) }
    }

    @Test fun normalisedLeavesZeroAndNaNAlone() {
        assertTrue(VisionScoring.normalised(FloatArray(3)).all { it == 0f })
        val v = floatArrayOf(3f, 4f)
        val n = VisionScoring.normalised(v)
        assertEquals(0.6f, n[0], 1e-6f)
        assertEquals(3f, v[0], "the input is not changed")
    }

    @Test fun softmaxOfAnEmptyOrSingleArray() {
        assertEquals(0, VisionScoring.softmax(DoubleArray(0), 0.01).size)
        assertEquals(1.0, VisionScoring.softmax(doubleArrayOf(-5.0), 0.01)[0], 1e-12)
        // Large spreads at T = 0.01 don't overflow.
        val p = VisionScoring.softmax(doubleArrayOf(1.0, -1.0, 0.999), 0.01)
        assertTrue(p.all { it.isFinite() })
        assertEquals(1.0, p.sum(), 1e-9)
    }

    // ---- index files ------------------------------------------------------------------------------------------

    @Test fun aGoodHandBuiltIndexParses() {
        val i = VisionIndex.parse(bytes(listOf("kin:a", "kin:b"), 1, 2, shortArrayOf(one, zero, zero, one, one, zero)))
        assertEquals(listOf("kin:a", "kin:b"), i.ids)
        assertEquals(1, i.nonFoodCount)
        assertEquals("11".repeat(32), i.modelSha256)
    }

    @Test fun versionAndMagicMismatchesAreRefused() {
        val h = shortArrayOf(one, zero, zero, one)
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a"), 1, 2, h, version = 2)) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a"), 1, 2, h, version = 0)) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a"), 1, 2, h, magic = "KVIY")) }
    }

    @Test fun wrongDimsInTheFileAreRefused() {
        // Header says 3 dims but the vectors were written with 2.
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a"), 1, 3, shortArrayOf(one, zero, zero, one))) }
        // Zero and too many dims.
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a"), 1, 0, ShortArray(0))) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a"), 0, 4097, ShortArray(4097))) }
    }

    @Test fun hugeOrNegativeCountsAreRefusedWithoutAllocating() {
        val b = bytes(listOf("a"), 1, 2, shortArrayOf(one, zero, zero, one))
        // n = 0xFFFFFFFF (u32) reads as -1.
        val neg = b.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(8, -1) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(neg) }
        val big = b.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(12, 49_999) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(big) }
    }

    @Test fun anIdLongerThanTheFileIsRefused() {
        val b = bytes(listOf("abc"), 1, 2, shortArrayOf(one, zero, zero, one))
        // The id's length field (after 16 + 32 bytes of header) claims 60 000 bytes.
        val cut = b.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putShort(48, 60_000.toShort()) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(cut) }
    }

    @Test fun everyTruncationIsRefusedNeverACrash() {
        val b = bytes(listOf("kin:a", "kin:b"), 1, 2, shortArrayOf(one, zero, zero, one, one, zero))
        for (n in 0 until b.size) {
            val e = runCatching { VisionIndex.parse(b.copyOf(n)) }.exceptionOrNull()
            assertTrue(e is VisionIndex.BadIndex, "cut at $n: $e")
        }
    }

    @Ignore("BUG: VisionIndex.parse accepts NaN/Inf half-floats in vectors")
    @Test fun nanOrInfiniteVectorsInTheFileAreRefused() {
        // A corrupted (but well-sized) index must not load: every score against a NaN row is NaN.
        val nan: Short = 0x7E00
        val inf: Short = 0x7C00
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a"), 1, 2, shortArrayOf(nan, zero, zero, one))) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a"), 1, 2, shortArrayOf(one, zero, inf, zero))) }
    }

    @Ignore("BUG: VisionIndex.parse accepts all-zero (non-normalised) dish rows")
    @Test fun allZeroDishVectorsAreRefused() {
        // A zeroed-out (corrupted) dish row scores 0 against everything; the writer always L2-normalises.
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a", "b"), 1, 2, shortArrayOf(zero, zero, one, zero, zero, one))) }
    }

    @Ignore("BUG: VisionIndex.parse accepts duplicate dish ids")
    @Test fun duplicateIdsAreRefused() {
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(bytes(listOf("a", "a"), 1, 2, shortArrayOf(one, zero, zero, one, one, zero))) }
    }

    @Test fun halfFloatRoundTripOfEveryNormalValue() {
        // Every finite half decodes to a finite float with the same sign.
        for (bits in 0 until 0x10000) {
            val exp = (bits ushr 10) and 0x1F
            val f = VisionIndex.halfToFloat(bits.toShort())
            if (exp == 31) continue
            assertTrue(f.isFinite(), "bits $bits")
            if (f != 0f) assertEquals(bits ushr 15 == 1, f < 0f, "sign of $bits")
        }
        assertEquals(65504f, VisionIndex.halfToFloat(0x7BFF.toShort()))
        assertEquals(6.1035156E-5f, VisionIndex.halfToFloat(0x0400.toShort()))
        assertEquals(Float.NEGATIVE_INFINITY, VisionIndex.halfToFloat(0xFC00.toShort()))
    }
}
