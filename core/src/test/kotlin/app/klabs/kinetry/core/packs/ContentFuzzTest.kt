package app.klabs.kinetry.core.packs

import org.junit.Test
import kotlin.random.Random
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Bent envelopes and payloads (bytes flipped, cut, repeated, spliced): the readers may only accept or throw
 * [ContentIndexException], never another exception, and stay fast.
 */
class ContentFuzzTest {
    private val good = ContentTestKit.envelope(ContentTestKit.payload(3))
    private val keys = ContentTestKit.keys()

    private fun mutate(r: Random, b: ByteArray): ByteArray = when (r.nextInt(6)) {
        0 -> b.copyOf().also { repeat(1 + r.nextInt(4)) { _ -> val i = r.nextInt(it.size); it[i] = r.nextInt(256).toByte() } }
        1 -> b.copyOf(r.nextInt(b.size))
        2 -> { val i = r.nextInt(b.size); b.copyOfRange(0, i) + b.copyOfRange(i, minOf(b.size, i + r.nextInt(64))) + b.copyOfRange(i, b.size) }
        3 -> { val i = r.nextInt(b.size); val j = minOf(b.size, i + r.nextInt(200)); b.copyOfRange(0, i) + b.copyOfRange(j, b.size) }
        4 -> b.copyOf().also { val i = r.nextInt(it.size); it[i] = "{}[]\",:\\0e-".random(r).code.toByte() }
        else -> ByteArray(r.nextInt(300)) { r.nextInt(256).toByte() }
    }

    @Test fun envelopesOnlyEverOpenOrThrowTheirOwnException() {
        val r = Random(20261230)
        var accepted = 0
        val t0 = System.nanoTime()
        repeat(3000) {
            val b = mutate(r, good)
            try {
                ContentIndex.parse(ContentEnvelope.open(b, keys), ContentTestKit.APP)
                accepted++
            } catch (e: ContentIndexException) {
                // expected
            } catch (e: Throwable) {
                fail("${e.javaClass.name}: ${e.message} on a bent envelope")
            }
        }
        // a bent envelope that still verifies can only be one whose change didn't touch the signed bytes or signature
        assertTrue(accepted < 300, "accepted $accepted")
        assertTrue((System.nanoTime() - t0) / 1e9 < 30)
    }

    @Test fun payloadsOnlyEverParseOrThrowTheirOwnException() {
        val r = Random(7)
        val p = ContentTestKit.payload(3)
        repeat(3000) {
            val b = mutate(r, p)
            try {
                ContentIndex.parse(b, ContentTestKit.APP)
                ContentIndex.parse(b, ContentTestKit.APP, ContentFormats(ContentFormats.APP.human3d, setOf(1), setOf(1), setOf(1)))
            } catch (e: ContentIndexException) {
                // expected
            } catch (e: Throwable) {
                fail("${e.javaClass.name}: ${e.message} on a bent payload")
            }
        }
    }

    @Test fun deepNestingIsRefusedNotACrash() {
        val deep = ("[".repeat(100_000) + "]".repeat(100_000)).toByteArray()
        try { ContentIndex.parse(deep, 1) } catch (e: ContentIndexException) { return }
        fail("deep nesting parsed")
    }
}
