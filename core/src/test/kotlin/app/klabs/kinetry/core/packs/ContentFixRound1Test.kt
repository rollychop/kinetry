package app.klabs.kinetry.core.packs

import app.klabs.kinetry.core.packs.ContentTestKit.APP
import app.klabs.kinetry.core.packs.ContentTestKit.bundled
import app.klabs.kinetry.core.packs.ContentTestKit.envelope
import app.klabs.kinetry.core.packs.ContentTestKit.keys
import app.klabs.kinetry.core.packs.ContentTestKit.payload
import app.klabs.kinetry.core.packs.ContentTestKit.store
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Fix round 1 of the P0 review (reviews/3d-packs-p0-review.md): R-B1..R-B4 beyond the review's own tests. */
class ContentFixRound1Test {
    @get:Rule val tmp = TemporaryFolder()

    /** Real file steps, but a write or delete of a named file can be told to fail. */
    private class Flaky : ContentIndexStore.Files {
        val failWrite = HashSet<String>()
        var failDelete = false
        var writes = 0
        override fun write(f: File, data: ByteArray) {
            if (f.name in failWrite) throw IOException("planted ${f.name}")
            writes++
            ContentIndexStore.Files.REAL.write(f, data)
        }
        override fun delete(f: File): Boolean = if (failDelete) false else ContentIndexStore.Files.REAL.delete(f)
    }

    private fun store(d: File, files: ContentIndexStore.Files) =
        ContentIndexStore(d, bundled, keys(), setOf("stable"), APP, ContentFormats.APP, files)

    private fun envOf(d: File) = File(d, ContentIndexStore.ENV)
    private fun seqOf(d: File) = File(d, ContentIndexStore.SEQ)

    private fun sec(m: Map<String, JsonElement>, k: String = "human3d"): JsonObject = (m[k] as JsonArray)[0] as JsonObject

    // ---- R-B1: a refusal writes nothing, an acceptance is what a restart reads ----

    @Test fun aFailedEnvelopeWriteRefusesAndLeavesTheOldFiles() {
        val d = tmp.newFolder()
        val e2 = envelope(payload(2))
        assertEquals(ContentIndexStore.Offer.Accepted(2), ContentTestKit.store(d).offer(e2))
        val f = Flaky().apply { failWrite += ContentIndexStore.ENV }
        val s = store(d, f)
        assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(3))))
        assertContentEquals(e2, envOf(d).readBytes())
        assertEquals("2", seqOf(d).readText().trim())
        assertFalse(File(d, ContentIndexStore.ENV + ".tmp").exists(), "no temp file left")
        assertEquals(2, s.current()!!.seq)
        assertEquals(2, ContentTestKit.store(d).current()!!.seq)
    }

    @Test fun aFailedSeqWritePutsTheOldEnvelopeBack() {
        val d = tmp.newFolder()
        val e2 = envelope(payload(2))
        assertEquals(ContentIndexStore.Offer.Accepted(2), ContentTestKit.store(d).offer(e2))
        val f = Flaky().apply { failWrite += ContentIndexStore.SEQ }
        val s = store(d, f)
        assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(3))))
        assertContentEquals(e2, envOf(d).readBytes(), "the old envelope, byte for byte")
        assertEquals("2", seqOf(d).readText().trim())
        assertEquals(2, s.current()!!.seq, "memory matches disk")
        assertEquals(2, s.floor())
        assertEquals(2, ContentTestKit.store(d).current()!!.seq, "after a restart")
        // and the refused index can still be offered later (the floor never moved)
        assertEquals(ContentIndexStore.Offer.Accepted(3), ContentTestKit.store(d).offer(envelope(payload(3))))
    }

    @Test fun aFailedSeqWriteOnAFreshInstallRemovesTheNewEnvelope() {
        val d = tmp.newFolder()
        val s = store(d, Flaky().apply { failWrite += ContentIndexStore.SEQ })
        assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(2))))
        assertFalse(envOf(d).exists())
        assertFalse(seqOf(d).exists())
        assertEquals(1, s.current()!!.seq)
        assertEquals(1, ContentTestKit.store(d).current()!!.seq)
    }

    @Test fun whenTheUndoFailsTooTheOfferIsAcceptedAndMemoryMatchesDisk() {
        val d = tmp.newFolder()
        val s = store(d, Flaky().apply { failWrite += ContentIndexStore.SEQ; failDelete = true })
        assertEquals(ContentIndexStore.Offer.Accepted(2), s.offer(envelope(payload(2))))
        assertEquals(2, s.current()!!.seq)
        assertEquals(2, s.floor(), "the envelope's own seq is the floor")
        val after = ContentTestKit.store(d)
        assertEquals(2, after.current()!!.seq, "a restart reads the same index")
        assertEquals("2", seqOf(d).readText().trim(), "the next start heals the seq file")
        assertIs<ContentIndexStore.Offer.Refused>(after.offer(envelope(payload(2) { m -> m["published"] = JsonPrimitive("2027-01-01T00:00:00Z") })))
    }

    @Test fun aCrashBetweenTheTwoWritesKeepsTheEnvelopeAndHealsTheSeq() {
        val d = tmp.newFolder()
        assertEquals(ContentIndexStore.Offer.Accepted(2), ContentTestKit.store(d).offer(envelope(payload(2))))
        // as if the process died after the envelope's rename: new envelope, old seq
        ContentIndexStore.Files.REAL.write(envOf(d), envelope(payload(4)))
        val s = ContentTestKit.store(d)
        assertEquals(4, s.current()!!.seq)
        assertEquals("4", seqOf(d).readText().trim())
        assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(3))))
    }

    @Test fun aSameOrRefusedOfferWritesNothing() {
        val d = tmp.newFolder()
        val f = Flaky()
        val s = store(d, f)
        assertEquals(ContentIndexStore.Offer.Accepted(3), s.offer(envelope(payload(3))))
        val n = f.writes
        assertEquals(ContentIndexStore.Offer.Same, s.offer(envelope(payload(3))))
        assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(2))))
        assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(5)) + byteArrayOf(0)))
        assertEquals(n, f.writes)
    }

    // ---- R-B2: muscles come from the same index as the body ----

    @Test fun anIndexWithItsOwnBodyAndMusclesUsesBoth() {
        val s = store(tmp.newFolder())
        assertEquals(ContentIndexStore.Offer.Accepted(2), s.offer(envelope(payload(2))))
        assertSame(s.current()!!.muscles, s.muscles())
        assertSame(s.current()!!.human3d, s.human3d())
    }

    @Test fun anIndexWithoutMusclesKeepsTheBundledOnesOnlyWhenTheyFit() {
        // same body as the bundled index, no muscles: the bundled muscles fit it, so they stay
        val s = store(tmp.newFolder())
        assertEquals(ContentIndexStore.Offer.Accepted(2), s.offer(envelope(payload(2) { m -> m["muscles"] = JsonArray(emptyList()) })))
        val body = assertNotNull(s.human3d()).bodies.getValue("f")
        assertTrue(assertNotNull(s.muscles()).fits("f", body))
        // a new body (other skins) and no muscles: the bundled muscles don't fit it, so none are offered
        val s2 = store(tmp.newFolder())
        val p = payload(2) { m ->
            m["muscles"] = JsonArray(emptyList())
            val h = sec(m).toMutableMap()
            val bodies = (h["bodies"] as JsonObject).mapValues { (_, b) ->
                val bo = (b as JsonObject).toMutableMap()
                bo["lods"] = JsonArray((bo["lods"] as JsonArray).map { l -> JsonObject((l as JsonObject) + ("sha256" to JsonPrimitive("cd".repeat(32)))) })
                JsonObject(bo)
            }
            h["bodies"] = JsonObject(bodies)
            m["human3d"] = JsonArray(listOf(JsonObject(h)))
        }
        assertEquals(ContentIndexStore.Offer.Accepted(2), s2.offer(envelope(p)))
        assertNotNull(s2.human3d())
        assertNull(s2.muscles(), "muscles bound to the bundled body must not be drawn on another body")
    }

    // ---- R-B3: duplicate formats ----

    @Test fun aDuplicateFormatThisBuildCannotReadIsAlsoRefused() {
        assertFailsWith<ContentIndexException> {
            ContentIndex.parse(payload(2) { m ->
                val v99 = JsonObject(mapOf("format" to JsonPrimitive(99), "minApp" to JsonPrimitive(1)))
                m["human3d"] = JsonArray(listOf(sec(m), v99, v99))
            }, APP)
        }
        assertFailsWith<ContentIndexException> {
            ContentIndex.parse(payload(2) { m -> val v = sec(m, "muscles"); m["muscles"] = JsonArray(listOf(v, v)) }, APP)
        }
    }

    @Test fun aSectionWithoutMinAppDefaultsToOneLikeMovesDo() {
        val idx = ContentIndex.parse(payload(2) { m -> m["human3d"] = JsonArray(listOf(JsonObject(sec(m) - "minApp"))) }, APP)
        assertNotNull(idx.human3d)
    }

    // ---- R-B4: body credits ----

    @Test fun bodyCreditsAreCappedAndMustBeText() {
        fun with(credits: List<JsonElement>) = payload(2) { m -> m["human3d"] = JsonArray(listOf(JsonObject(sec(m) + ("credits" to JsonArray(credits))))) }
        val ok = JsonPrimitive("GNM Body by Google, Apache License 2.0")
        assertEquals(listOf(ok.content), ContentIndex.parse(with(listOf(ok)), APP).human3d!!.credits)
        assertEquals(ContentIndex.MAX_BODY_CREDITS, ContentIndex.parse(with(List(ContentIndex.MAX_BODY_CREDITS) { ok }), APP).human3d!!.credits.size)
        for (bad in listOf(List(ContentIndex.MAX_BODY_CREDITS + 1) { ok }, listOf(JsonPrimitive(3)), listOf(JsonObject(emptyMap())),
            listOf(JsonPrimitive("x".repeat(ContentIndex.MAX_CREDIT + 1))), listOf(JsonPrimitive("a\u200Fb")), listOf(JsonPrimitive("   ")))) {
            assertFailsWith<ContentIndexException>(bad.toString().take(40)) { ContentIndex.parse(with(bad), APP) }
        }
        assertFailsWith<ContentIndexException> {
            ContentIndex.parse(payload(2) { m -> m["human3d"] = JsonArray(listOf(JsonObject(sec(m) + ("credits" to JsonPrimitive("x"))))) }, APP)
        }
        // the bundled credits pass as they are
        assertEquals(4, ContentIndex.parse(bundled, APP).human3d!!.credits.size)
    }
}
