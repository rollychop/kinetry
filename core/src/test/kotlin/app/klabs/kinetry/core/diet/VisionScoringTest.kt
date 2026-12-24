package app.klabs.kinetry.core.diet

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VisionScoringTest {
    /** Written by tools/diet-data/vision/index_file.py (the CI writer), so both sides agree on the layout. */
    private fun fixture(): VisionIndex {
        val f = File(javaClass.classLoader!!.getResource("vision/index-fixture.bin")!!.toURI())
        return VisionIndex.parse(f.readBytes())
    }

    private fun index(vararg dishes: Pair<String, FloatArray>, nonFood: List<FloatArray> = emptyList()): VisionIndex {
        val dim = dishes.first().second.size
        return VisionIndex(
            "0".repeat(64), dim, dishes.map { it.first },
            dishes.flatMap { VisionScoring.normalised(it.second).toList() }.toFloatArray(),
            nonFood.flatMap { VisionScoring.normalised(it).toList() }.toFloatArray(),
        )
    }

    @Test fun parsesThePythonWritersFile() {
        val i = fixture()
        assertEquals("9db6b695b02c25b4f4ce8d202b89803ff3bcfd4dfaaa178e295ae37a08b5696c", i.modelSha256)
        assertEquals(3, i.dim)
        assertEquals(listOf("kin:rajma", "kin:roti", "kin:दाल"), i.ids)
        assertEquals(2, i.nonFoodCount)
        assertEquals(0.6f, i.dishes[6], 0.001f)
        assertEquals(0.8f, i.dishes[7], 0.001f)
        assertEquals(-1f, i.nonFood[4], 0f)
    }

    @Test fun rejectsCutAndWrongFiles() {
        val good = File(javaClass.classLoader!!.getResource("vision/index-fixture.bin")!!.toURI()).readBytes()
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(good.copyOf(good.size - 1)) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(good + byteArrayOf(0)) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(good.copyOf(10)) }
        assertFailsWith<VisionIndex.BadIndex> { VisionIndex.parse(good.copyOf().also { it[0] = 'X'.code.toByte() }) }
        assertFailsWith<VisionIndex.BadIndex> {
            VisionIndex.parse(good.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putShort(4, 2) })
        }
    }

    @Test fun halfFloats() {
        assertEquals(1f, VisionIndex.halfToFloat(0x3C00.toShort()))
        assertEquals(-2f, VisionIndex.halfToFloat(0xC000.toShort()))
        assertEquals(0.5f, VisionIndex.halfToFloat(0x3800.toShort()))
        assertEquals(0f, VisionIndex.halfToFloat(0))
        assertEquals(5.9604645E-8f, VisionIndex.halfToFloat(1), 1e-12f)
        assertTrue(VisionIndex.halfToFloat(0x7E00.toShort()).isNaN())
    }

    @Test fun topKRanksByCosine() {
        val i = fixture()
        val r = VisionScoring.score(floatArrayOf(0.7f, 0.72f, 0f), i)
        assertEquals(listOf("kin:दाल", "kin:roti", "kin:rajma"), r.suggestions.map { it.id })
        assertFalse(r.notFood)
        val p = r.suggestions.map { it.probability }
        assertTrue(p[0] > p[1] && p[1] > p[2])
        assertEquals(1.0, VisionScoring.softmax(doubleArrayOf(0.1, 0.2, 0.3), 0.01).sum(), 1e-9)
    }

    @Test fun anyLengthEmbeddingIsNormalised() {
        val i = fixture()
        val a = VisionScoring.score(floatArrayOf(0.1f, 0f, 0f), i)
        val b = VisionScoring.score(floatArrayOf(50f, 0f, 0f), i)
        assertEquals(a, b)
        assertEquals("kin:rajma", a.suggestions.first().id)
    }

    @Test fun temperatureMakesAClearWinnerClose() {
        val i = index("a" to floatArrayOf(1f, 0f), "b" to floatArrayOf(0.9f, 0.436f), "c" to floatArrayOf(0f, 1f))
        val r = VisionScoring.score(floatArrayOf(1f, 0f), i)
        assertEquals(VisionScoring.Match.CLOSE, r.suggestions[0].match)
        assertEquals(VisionScoring.Match.UNSURE, r.suggestions[2].match)
        // Three near-equal dishes: none is close.
        val tie = index("a" to floatArrayOf(1f, 0.05f, 0f), "b" to floatArrayOf(1f, -0.05f, 0f), "c" to floatArrayOf(1f, 0f, 0.05f))
        val t = VisionScoring.score(floatArrayOf(1f, 0f, 0f), tie)
        assertTrue(t.suggestions.all { it.match == VisionScoring.Match.POSSIBLE })
    }

    @Test fun matchWords() {
        assertEquals(VisionScoring.Match.CLOSE, VisionScoring.match(0.501))
        assertEquals(VisionScoring.Match.POSSIBLE, VisionScoring.match(0.5), "a 50/50 tie is not a Close match")
        assertEquals(VisionScoring.Match.POSSIBLE, VisionScoring.match(0.15))
        assertEquals(VisionScoring.Match.UNSURE, VisionScoring.match(0.149))
    }

    @Test fun nonFoodNeedsTheMargin() {
        val i = fixture()
        // Close to the first non-food prompt (z axis) and far from every dish.
        assertTrue(VisionScoring.score(floatArrayOf(0.1f, 0.1f, 1f), i).notFood)
        // A dish wins: no non-food line.
        assertFalse(VisionScoring.score(floatArrayOf(1f, 0f, 0.5f), i).notFood)
        // Non-food beats the dish by less than the margin: still food.
        val e = floatArrayOf(1f, 0f, 1.02f)
        assertFalse(VisionScoring.score(e, i).notFood)
    }

    @Test fun onlyAllowedDishesAndAtMostTop() {
        val i = fixture()
        val r = VisionScoring.score(floatArrayOf(0.7f, 0.72f, 0f), i, top = 2) { it != "kin:दाल" }
        assertEquals(listOf("kin:roti", "kin:rajma"), r.suggestions.map { it.id })
        assertEquals(1.0, r.suggestions.sumOf { it.probability }, 1e-9)
        assertTrue(VisionScoring.score(floatArrayOf(1f, 0f, 0f), i) { false }.suggestions.isEmpty())
    }

    @Test fun wrongLengthIsRefused() {
        assertFailsWith<IllegalArgumentException> { VisionScoring.score(floatArrayOf(1f, 0f), fixture()) }
    }
}
