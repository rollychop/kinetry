package app.klabs.kinetry.core.human3d

import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Tester (M1+M2): the .kmesh reader against files built field by field, so every count, float and offset can be
 * broken on purpose (truncated, wrong version, oversized counts, NaN/Inf in each float field). Needs no packs.
 */
class KMeshFuzzTest {
    /** Field-level description of a small valid file; each test bends one thing. */
    private class Spec(
        var version: Int = 3,
        var flags: Int = 0,
        var v: Int = 4,
        var indices: IntArray = intArrayOf(0, 1, 2, 0, 2, 3),
        var nb: Int = 2,
        var lo: FloatArray = floatArrayOf(-0.5f, 0f, -0.2f),
        var hi: FloatArray = floatArrayOf(0.5f, 1.8f, 0.2f),
        var weightSum: Int = 255,
        var joint: Int = 0,
        var segment: Int = 1,
        var bindX: Float = 0f,
        var twistFraction: Float = 0f,
        var parent1: Int = 0,
        var contact: FloatArray? = null,
        var hingeLo: Float = 90f, var hingeKey: Float = 145f, var hingeHi: Float = 160f, var hold: Int = 0,
        var scale: Float = 1e-4f,
        var sigma: Float = 0.5f,
        var sample: Float = 0.3f,
        var coef: Float = 0.7f,
        /** -1: the version's own swing kind (2 in v3, 1 in v2). */
        var swingKind: Int = -1,
        var corrVerts: IntArray = intArrayOf(1, 2),
        var corrCountOverride: Int? = null,
        var vertexCountOverride: Long? = null,
        var indexCountOverride: Long? = null,
        var correctiveCountOverride: Int? = null,
        var nfOverride: Int? = null,
        var trailing: Int = 0,
        var dropLogical: String? = null,
    )

    private class W {
        val out = ByteArrayOutputStream()
        private fun bb(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun u8(x: Int) = out.write(x and 0xff)
        fun i16(x: Int) = out.write(bb(2).putShort(x.toShort()).array())
        fun u16(x: Int) = i16(x)
        fun u32(x: Long) = out.write(bb(4).putInt(x.toInt()).array())
        fun f32(x: Float) = out.write(bb(4).putFloat(x).array())
        fun str(s: String) { val b = s.toByteArray(); u8(b.size); out.write(b) }
    }

    private fun build(s: Spec): ByteArray {
        val w = W()
        w.tag("KMSH"); w.u16(s.version); w.u16(s.flags)
        w.u32(s.vertexCountOverride ?: s.v.toLong()); w.u32(s.indexCountOverride ?: s.indices.size.toLong())
        w.u16(s.nb)
        val nCor = 2
        w.u16(s.correctiveCountOverride ?: nCor)
        for (x in s.lo) w.f32(x)
        for (x in s.hi) w.f32(x)
        for (i in 0 until s.v) {
            w.i16(-32768 + 1000 * i); w.i16(0); w.i16(32767 - 1000 * i)
            w.u8(0); w.u8(127)
            w.u16(1000 * i); w.u16(2000 * i)
            w.u8(s.joint); w.u8(if (s.nb > 1) 1 else 0); w.u8(0); w.u8(0)
            w.u8(200); w.u8(s.weightSum - 200); w.u8(0); w.u8(0)
        }
        for (x in s.indices) w.u16(x)
        for (i in 0 until s.v) w.u8(s.segment)
        for (i in 0 until s.v) w.u8(128)
        for (b in 0 until s.nb) {
            w.str("b$b"); w.i16(if (b == 0) -1 else s.parent1); w.i16(b); w.i16(-1); w.f32(if (b == 0) s.twistFraction else 0f)
            w.f32(if (b == 0) s.bindX else 0f); w.f32(0.1f * b); w.f32(0f)
        }
        val logical = KMesh.LOGICAL.filter { it != s.dropLogical }
        w.u8(logical.size)
        for ((i, n) in logical.withIndex()) { w.str(n); w.i16(if (s.nb > 0) i % s.nb else 0) }
        val nf = if (s.version == 2) KMesh.CONTACT_FIELDS_V2 else KMesh.CONTACT_FIELDS.size
        w.u8(s.nfOverride ?: nf)
        val contact = s.contact ?: FloatArray(nf) { k -> if (KMesh.CONTACT_FIELDS[k] == "smooth_rounds") 3f else if (KMesh.CONTACT_FIELDS[k] == "smooth_lambda") 0.5f else 0.01f }
        for (x in contact) w.f32(x)
        // one hinge and one swing corrective
        fun verts() {
            w.u32((s.corrCountOverride ?: s.corrVerts.size).toLong())
            for (x in s.corrVerts) w.u16(x)
            for (x in s.corrVerts) { w.i16(100); w.i16(-100); w.i16(50) }
            for (x in s.corrVerts) { w.u8(0); w.u8(127) }
        }
        w.str("knee_l_145"); w.str("knee_l"); w.u8(0); w.i16(0); w.i16(s.nb - 1); w.f32(s.scale)
        w.f32(s.hingeLo); w.f32(s.hingeKey); w.f32(s.hingeHi); w.u8(s.hold)
        verts()
        w.str("arm_l_flex"); w.str("arm_l"); w.u8(if (s.swingKind >= 0) s.swingKind else if (s.version == 2) 1 else 2); w.i16(0); w.i16(s.nb - 1); w.f32(s.scale)
        w.f32(s.sigma); w.u8(2)
        for (k in 0 until 6) w.f32(if (k == 0) s.sample else 0.5f)
        w.f32(s.coef); w.f32(0.2f)
        verts()
        w.tag("KEND")
        repeat(s.trailing) { w.u8(0) }
        return w.out.toByteArray()
    }

    private fun bad(why: String, s: Spec) {
        try {
            KMesh.read(build(s))
            fail("$why: read a broken file")
        } catch (_: KMeshFormatException) {
        } catch (e: Throwable) {
            fail("$why: ${e.javaClass.simpleName} (${e.message}) instead of a format error")
        }
    }

    @Test fun theBuiltFileReadsInBothVersions() {
        val m = KMesh.read(build(Spec()))
        assertEquals(4, m.vertexCount); assertEquals(2, m.triangleCount); assertEquals(3, m.version)
        assertEquals(2, m.correctives.size); assertEquals(2, m.correctives[1].kind)
        assertEquals(3.0, m.contact.getValue("smooth_rounds"))
        assertTrue(m.positions.all { it.isFinite() } && m.normals.all { it.isFinite() })
        val v2 = KMesh.read(build(Spec(version = 2)))
        assertEquals(2, v2.version); assertEquals(1, v2.correctives[1].kind)
        assertEquals(0.0, v2.contact.getValue("smooth_rounds"))
    }

    @Test fun wrongVersionsAndFlagsAreRefused() {
        for (v in listOf(0, 1, 4, 99, 0xffff)) bad("version $v", Spec(version = v))
        bad("flags", Spec(flags = 1))
        // a v3 file with a v2 swing kind, and the other way round
        bad("kind 1 in v3", Spec(swingKind = 1))
        bad("kind 2 in v2", Spec(version = 2, swingKind = 2))
        bad("kind 3", Spec(swingKind = 3))
    }

    @Test fun oversizedCountsAreCaughtBeforeAnyAllocation() {
        val cases = listOf(
            "vertices 0" to Spec(vertexCountOverride = 0),
            "vertices 65536" to Spec(vertexCountOverride = 65536),
            "vertices 2^31" to Spec(vertexCountOverride = 0x8000_0000L),
            "vertices 2^32-1" to Spec(vertexCountOverride = 0xffff_ffffL),
            "indices 0" to Spec(indexCountOverride = 0),
            "indices not x3" to Spec(indexCountOverride = 7),
            "indices 600003" to Spec(indexCountOverride = 600_003),
            "indices 2^32-1" to Spec(indexCountOverride = 0xffff_ffffL),
            "bones 0" to Spec(nb = 0),
            "bones 256" to Spec(nb = 256),
            "correctives 513" to Spec(correctiveCountOverride = 513),
            "correctives 65535" to Spec(correctiveCountOverride = 65535),
            "corrective verts > V" to Spec(corrCountOverride = 5),
            "corrective verts 2^31" to Spec(corrCountOverride = Int.MIN_VALUE),
            "contact fields" to Spec(nfOverride = 26),
        )
        val rt = Runtime.getRuntime()
        for ((why, s) in cases) {
            val before = rt.totalMemory() - rt.freeMemory()
            bad(why, s)
            assertTrue(rt.totalMemory() - rt.freeMemory() - before < 256L shl 20, "$why allocated a lot")
        }
    }

    @Test fun nanOrInfinityInAnyFloatFieldIsRefused() {
        for (x in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            bad("bounds lo $x", Spec(lo = floatArrayOf(x, 0f, 0f)))
            bad("bounds hi $x", Spec(hi = floatArrayOf(0.5f, x, 0.2f)))
            bad("bone bind $x", Spec(bindX = x))
            bad("twist fraction $x", Spec(twistFraction = x))
            val c = FloatArray(KMesh.CONTACT_FIELDS.size) { 0.01f }.also { it[25] = 2f; it[26] = 0.5f; it[3] = x }
            bad("contact $x", Spec(contact = c))
            bad("smooth lambda $x", Spec(contact = c.copyOf().also { it[3] = 0.01f; it[26] = x }))
            bad("smooth rounds $x", Spec(contact = c.copyOf().also { it[3] = 0.01f; it[25] = x }))
            bad("corrective scale $x", Spec(scale = x))
            bad("hinge lo $x", Spec(hingeLo = x))
            bad("hinge key $x", Spec(hingeKey = x))
            bad("hinge hi $x", Spec(hingeHi = x))
            bad("swing sigma $x", Spec(sigma = x))
            bad("swing sample $x", Spec(sample = x))
            bad("swing coef $x", Spec(coef = x))
        }
    }

    @Test fun outOfRangeValuesAreRefused() {
        bad("hi below lo", Spec(lo = floatArrayOf(0.6f, 0f, -0.2f)))
        bad("weights 254", Spec(weightSum = 254))
        bad("joint out of range", Spec(joint = 2))
        bad("segment out of range", Spec(segment = KMesh.SEGMENTS.size))
        bad("index out of range", Spec(indices = intArrayOf(0, 1, 4, 0, 2, 3)))
        bad("twist fraction 1.5", Spec(twistFraction = 1.5f))
        bad("twist fraction -0.1", Spec(twistFraction = -0.1f))
        bad("parent after child", Spec(parent1 = 1))
        bad("scale 0", Spec(scale = 0f))
        bad("scale 2", Spec(scale = 2f))
        bad("sigma 0", Spec(sigma = 0f))
        bad("hinge hi == key", Spec(hingeHi = 145f))
        bad("hold 2", Spec(hold = 2))
        bad("corrective verts not ascending", Spec(corrVerts = intArrayOf(2, 1)))
        bad("corrective verts duplicate", Spec(corrVerts = intArrayOf(2, 2)))
        bad("missing logical joint", Spec(dropLogical = "toe_r"))
        bad("smooth rounds 17", Spec(contact = FloatArray(KMesh.CONTACT_FIELDS.size) { 0.01f }.also { it[25] = 17f; it[26] = 0.5f }))
        bad("smooth rounds 2.5", Spec(contact = FloatArray(KMesh.CONTACT_FIELDS.size) { 0.01f }.also { it[25] = 2.5f; it[26] = 0.5f }))
        bad("smooth lambda 1.5", Spec(contact = FloatArray(KMesh.CONTACT_FIELDS.size) { 0.01f }.also { it[25] = 2f; it[26] = 1.5f }))
        bad("trailing bytes", Spec(trailing = 1))
        // a hold hinge may end at its key
        KMesh.read(build(Spec(hold = 1, hingeHi = 145f)))
    }

    @Test fun everyTruncationIsAFormatError() {
        val good = build(Spec())
        for (n in 0 until good.size) {
            val cut = good.copyOf(n)
            try {
                KMesh.read(cut)
                fail("cut at $n read")
            } catch (_: KMeshFormatException) {
            } catch (e: Throwable) {
                fail("cut at $n: ${e.javaClass.simpleName}")
            }
        }
        // a cut file that still ends in KEND (the trailer check alone isn't enough)
        for (n in 8 until good.size - 4) {
            val b = good.copyOf(n) + "KEND".toByteArray()
            assertFailsWith<KMeshFormatException>("cut at $n + KEND") { KMesh.read(b) }
        }
    }

    @Test fun everySingleByteFlipIsReadOrAFormatError() {
        val good = build(Spec())
        for (i in good.indices) for (x in intArrayOf(0x00, 0xff, 0x7f, 0x80)) {
            val b = good.copyOf().also { it[i] = x.toByte() }
            try {
                val m = KMesh.read(b)
                assertTrue(m.positions.all { it.isFinite() }, "byte $i = $x: non-finite position")
                assertTrue(m.normals.all { it.isFinite() }, "byte $i = $x: non-finite normal")
                assertTrue(m.correctives.all { c -> c.deltas.all { it.isFinite() } && c.sigma.isFinite() }, "byte $i = $x")
            } catch (_: KMeshFormatException) {
            } catch (e: Throwable) {
                fail("byte $i = $x: ${e.javaClass.simpleName} (${e.message})")
            }
        }
    }
}
