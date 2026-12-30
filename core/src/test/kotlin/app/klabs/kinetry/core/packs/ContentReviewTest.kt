package app.klabs.kinetry.core.packs

import app.klabs.kinetry.core.packs.ContentTestKit.APP
import app.klabs.kinetry.core.packs.ContentTestKit.envelope
import app.klabs.kinetry.core.packs.ContentTestKit.payload
import app.klabs.kinetry.core.packs.ContentTestKit.store
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * P0 code review (reviews/3d-packs-p0-review.md): extra checks on the signed index. Tests marked @Ignore show a bug
 * the review found (must-fix / should-fix there); the fixer un-ignores them.
 */
class ContentReviewTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dir(): File = tmp.newFolder()

    private fun sec(m: Map<String, JsonElement>, k: String = "human3d"): JsonObject = (m[k] as JsonArray)[0] as JsonObject

    private fun parse(p: ByteArray) = ContentIndex.parse(p, APP)

    // ---- bugs ----

    /** R-B1: "a refusal writes nothing": a failed seq write after the envelope rename leaves the new envelope in use. */
    @Ignore("R-B1: offer() writes index.env before seq; a failed seq write returns Refused but the new envelope is on disk and wins after restart")
    @Test fun aRefusedOfferLeavesNoNewEnvelopeOnDisk() {
        val d = dir()
        // a seq "file" that can't be replaced (a non-empty folder): the second atomic write fails
        File(d, ContentIndexStore.SEQ).mkdirs()
        File(d, "${ContentIndexStore.SEQ}/x").writeText("x")
        val s = store(d)
        val r = s.offer(envelope(payload(2)))
        if (r is ContentIndexStore.Offer.Refused) {
            assertFalse(File(d, ContentIndexStore.ENV).exists(), "a refused offer left index.env on disk")
            assertEquals(1, store(d).current()!!.seq, "after a restart the refused index must not be in use")
        }
    }

    /** R-B2: never worse: when the body pins fall back to the bundled ones, the muscles must still fit that body. */
    @Ignore("R-B2: muscles() takes a newer index's muscles even when human3d() fell back to the bundled body, so they don't fit and the muscle view is lost")
    @Test fun musclesFallBackTogetherWithTheirBody() {
        val s = store(dir())
        val p = payload(2) { m ->
            // a body format this build can't read (ignored) and muscles bound to that newer body
            m["human3d"] = JsonArray(listOf(JsonObject(mapOf("format" to JsonPrimitive(99), "minApp" to JsonPrimitive(1)))))
            val mus = sec(m, "muscles").toMutableMap()
            val bodies = (mus["bodies"] as JsonObject).mapValues { (_, b) ->
                val bo = (b as JsonObject).toMutableMap()
                bo["lods"] = JsonArray((bo["lods"] as JsonArray).map { l ->
                    JsonObject((l as JsonObject) + ("skin_sha256" to JsonPrimitive("ab".repeat(32))))
                })
                JsonObject(bo)
            }
            mus["bodies"] = JsonObject(bodies)
            m["muscles"] = JsonArray(listOf(JsonObject(mus)))
        }
        assertEquals(ContentIndexStore.Offer.Accepted(2), s.offer(envelope(p)))
        val body = assertNotNull(s.human3d()).bodies.getValue("f")
        assertTrue(assertNotNull(s.muscles()).fits("f", body), "the muscles in use must fit the body in use")
    }

    /** R-B3: a format listed twice rejects the index wherever the duplicate stands (only "next to the best" is caught). */
    @Ignore("R-B3: pick() only compares with the current best, so formats [4, 5, 4] are accepted")
    @Test fun aSectionFormatListedTwiceIsRefusedInAnyOrder() {
        assertFailsWith<ContentIndexException>("[5, 5]") {
            parse(payload(2) { m -> val v5 = sec(m); m["human3d"] = JsonArray(listOf(v5, v5)) })
        }
        assertFailsWith<ContentIndexException>("[4, 5, 4]") {
            parse(payload(2) { m ->
                val v5 = sec(m)
                val v4 = JsonObject(v5 + ("format" to JsonPrimitive(4)) + ("release" to JsonPrimitive("human3d-v4")))
                m["human3d"] = JsonArray(listOf(v4, v5, v4))
            })
        }
    }

    /** R-B4: the body section's credit lines pass the same plain-text checks as every other text (plan §4). */
    @Ignore("R-B4: human3d section credits go to Human3dManifest unchecked (bidi/control characters, any length)")
    @Test fun bodyCreditsPassThePlainTextChecks() {
        for (bad in listOf("GNM Body \u202Eevil", "line\nbreak", "x".repeat(2000), "")) {
            assertFailsWith<ContentIndexException>(bad.take(20)) {
                parse(payload(2) { m -> m["human3d"] = JsonArray(listOf(JsonObject(sec(m) + ("credits" to JsonArray(listOf(JsonPrimitive(bad))))))) })
            }
        }
    }

    // ---- gaps (pass today) ----

    @Test fun seqMustBeAWholeNumberInRange() {
        for (v in listOf<JsonElement>(JsonPrimitive(0), JsonPrimitive(-1), JsonPrimitive((1L shl 53) + 1), JsonPrimitive(2.0),
            JsonPrimitive("2"), JsonPrimitive(true))) {
            assertFailsWith<ContentIndexException>(v.toString()) { parse(payload(2) { m -> m["seq"] = v }) }
        }
        assertEquals(1L shl 53, parse(payload(1L shl 53)).seq)
    }

    @Test fun envelopeVersionMustBeTheNumberOne() {
        val s = store(dir())
        for (v in listOf("\"1\"", "1.0", "true", "2", "null", "[1]")) {
            assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(2), v = v)), v)
        }
    }

    @Test fun aKidThatOnlyLooksLikeThePinnedOneIsRefused() {
        val s = store(dir())
        for (kid in listOf("k01", "K1", "k1 ", " k1", "k1\\u0000", "", "k1000")) {
            assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(2), kid = kid)), kid)
        }
    }

    @Test fun blankKeysAreNeverTrusted() {
        assertTrue(ContentKeys.keys(mapOf("k1" to "", "k2" to "   ")).isEmpty())
        assertTrue(ContentKeys.trusted.isEmpty() || ContentKeys.K1_SPKI.isNotBlank())
        val s = store(dir(), keys = emptyMap())
        for (kid in listOf("k1", "")) assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(2), kid = kid)), kid)
    }

    @Test fun theFloorHoldsWhenOnlyTheSeqFileIsLost() {
        val d = dir()
        assertEquals(ContentIndexStore.Offer.Accepted(3), store(d).offer(envelope(payload(3))))
        File(d, ContentIndexStore.SEQ).delete()
        val s = store(d)
        assertEquals(3, s.floor())
        assertIs<ContentIndexStore.Offer.Refused>(s.offer(envelope(payload(2))))
        assertEquals(3, s.current()!!.seq)
    }

    @Test fun aStoredIndexOfAChannelThisBuildNoLongerReadsIsNotUsed() {
        val d = dir()
        val beta = payload(2) { m -> m["channel"] = JsonPrimitive("beta") }
        assertEquals(ContentIndexStore.Offer.Accepted(2), store(d, channels = setOf("stable", "beta")).offer(envelope(beta)))
        val stable = store(d)
        assertEquals(1, stable.current()!!.seq)
        assertEquals(2, stable.floor(), "the floor stays")
    }

    @Test fun aSectionReleaseOfTheWrongKindIsRefused() {
        for (r in listOf("muscles3d-v3", "content-index", "human3d-v5/../x", "human3d-v0", "")) {
            assertFailsWith<ContentIndexException>(r) {
                parse(payload(2) { m -> m["human3d"] = JsonArray(listOf(JsonObject(sec(m) + ("release" to JsonPrimitive(r))))) })
            }
        }
        for (r in listOf("human3d-v5", "content-files", "muscles3d-v3/..")) {
            assertFailsWith<ContentIndexException>(r) {
                parse(payload(2) { m -> m["muscles"] = JsonArray(listOf(JsonObject(sec(m, "muscles") + ("release" to JsonPrimitive(r))))) })
            }
        }
    }

    @Test fun aBodyZipNameWithAPathIsRefused() {
        for (n in listOf("../body-f.zip", "a/body-f.zip", "body-f..zip", ".body-f.zip")) {
            assertFailsWith<ContentIndexException>(n) {
                parse(payload(2) { m ->
                    val h = sec(m).toMutableMap()
                    val bodies = (h["bodies"] as JsonObject).toMutableMap()
                    val f = (bodies["f"] as JsonObject).toMutableMap()
                    f["zip"] = JsonObject((f["zip"] as JsonObject) + ("file" to JsonPrimitive(n)))
                    bodies["f"] = JsonObject(f); h["bodies"] = JsonObject(bodies)
                    m["human3d"] = JsonArray(listOf(JsonObject(h)))
                })
            }
        }
    }
}
