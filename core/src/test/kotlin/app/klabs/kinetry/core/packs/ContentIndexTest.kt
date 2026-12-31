package app.klabs.kinetry.core.packs

import app.klabs.kinetry.core.human3d.Human3dManifest
import app.klabs.kinetry.core.packs.ContentTestKit.APP
import app.klabs.kinetry.core.packs.ContentTestKit.bundled
import app.klabs.kinetry.core.packs.ContentTestKit.envelope
import app.klabs.kinetry.core.packs.ContentTestKit.keyPair
import app.klabs.kinetry.core.packs.ContentTestKit.keys
import app.klabs.kinetry.core.packs.ContentTestKit.payload
import app.klabs.kinetry.core.packs.ContentTestKit.store
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P0 (reviews/3d-packs-plan.md §3, §7): the signed index. A throwaway P-256 key pair is made inside the run; nothing
 * is written outside a temp folder. Every refusal must leave the old index in use and the files on disk untouched.
 */
class ContentIndexTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dir(): File = tmp.newFolder()

    private fun refused(s: ContentIndexStore, env: ByteArray): String {
        val r = s.offer(env)
        assertIs<ContentIndexStore.Offer.Refused>(r, "expected a refusal")
        return r.reason
    }

    /** Offers [env] to a store that already accepted a good seq-2 index; checks nothing changed. */
    private fun refusedKeepsOld(env: ByteArray, formats: ContentFormats = ContentFormats.APP): String {
        val d = dir()
        val s = store(d, formats = formats)
        val good = envelope(payload(2))
        assertEquals(ContentIndexStore.Offer.Accepted(2), s.offer(good))
        val before = File(d, ContentIndexStore.ENV).readBytes()
        val reason = refused(s, env)
        assertEquals(2, s.current()!!.seq, "the old index stays in use")
        assertContentEquals(before, File(d, ContentIndexStore.ENV).readBytes(), "nothing on disk changed")
        assertEquals("2", File(d, ContentIndexStore.SEQ).readText())
        return reason
    }

    private fun section(m: MutableMap<String, JsonElement>, k: String = "human3d", edit: (MutableMap<String, JsonElement>) -> Unit) {
        val arr = m[k] as JsonArray
        val o = (arr[0] as JsonObject).toMutableMap()
        edit(o)
        m[k] = JsonArray(listOf(JsonObject(o)) + arr.drop(1))
    }

    private fun body(o: MutableMap<String, JsonElement>, sex: String = "f", edit: (MutableMap<String, JsonElement>) -> Unit) {
        val bodies = (o["bodies"] as JsonObject).toMutableMap()
        val b = (bodies[sex] as JsonObject).toMutableMap()
        edit(b)
        bodies[sex] = JsonObject(b)
        o["bodies"] = JsonObject(bodies)
    }

    private fun zipField(b: MutableMap<String, JsonElement>, k: String, v: JsonElement) {
        val z = (b["zip"] as JsonObject).toMutableMap(); z[k] = v; b["zip"] = JsonObject(z)
    }

    // ---- the good path ----

    @Test fun theBundledPayloadIsTheIndexOfANewInstall() {
        val s = store(dir())
        val b = assertNotNull(s.current())
        assertEquals(1, b.seq)
        val pins = Human3dManifest.parse(File(ContentTestKit.root, "tools/human3d/human3d-manifest.json").readText())
        val h = assertNotNull(s.human3d())
        assertEquals(pins.release, h.release)
        for ((sex, pb) in pins.bodies) {
            val hb = h.bodies.getValue(sex)
            assertEquals(pb.zip.sha256, hb.zip.sha256)
            assertEquals(pb.zip.urls, hb.zip.urls, "the app builds the same URL the publish job wrote")
            assertEquals(pb.lods.map { it.sha256 }, hb.lods.map { it.sha256 })
            assertEquals(pb.textures.map { it.sha256 }, hb.textures.map { it.sha256 })
            assertEquals(pb.parts.mapValues { it.value.sha256 }, hb.parts.mapValues { it.value.sha256 })
        }
        assertEquals(pins.probe.sha256, h.probe.sha256)
        assertEquals(pins.credits, h.credits)
        assertNotNull(s.muscles(), "M4's muscles pins are in the bundled index")
        assertTrue(s.muscles()!!.fits("f", h.bodies.getValue("f")))
    }

    @Test fun aSignedNewerIndexIsAcceptedAndUsed() {
        val s = store(dir())
        assertEquals(ContentIndexStore.Offer.Accepted(2), s.offer(envelope(payload(2))))
        assertEquals(2, s.current()!!.seq)
        assertEquals(ContentIndexStore.Offer.Same, s.offer(envelope(payload(2))), "the same payload again is a no-op")
        assertEquals(ContentIndexStore.Offer.Accepted(9), s.offer(envelope(payload(9))))
        assertEquals(9, s.floor())
    }

    @Test fun signaturesFromOpenSslStyleDerAndJavaAgree() {
        // ECDSA signatures are random: two signatures of one payload differ, both verify
        val p = payload(3)
        val a = envelope(p); val b = envelope(p)
        assertFalse(a.contentEquals(b))
        assertContentEquals(p, ContentEnvelope.open(a, keys()))
        assertContentEquals(p, ContentEnvelope.open(b, keys()))
    }

    // ---- refusals ----

    @Test fun aTamperedPayloadIsRefused() {
        val p = payload(3)
        val sig = ContentTestKit.sigOf(p)
        val bent = p.copyOf().also { val i = it.indexOf('3'.code.toByte()); it[i] = '4'.code.toByte() }
        assertTrue(refusedKeepsOld(envelope(bent, sig = sig)).contains("verify"))
        // one bit of the signature
        val s2 = sig.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        refusedKeepsOld(envelope(p, sig = s2))
    }

    @Test fun anotherKeyOrAnotherKidIsRefused() {
        val other = keyPair()
        assertTrue(refusedKeepsOld(envelope(payload(3), key = other.private)).contains("verify"))
        assertTrue(refusedKeepsOld(envelope(payload(3), kid = "k2")).contains("unknown key"))
        refusedKeepsOld(envelope(payload(3), kid = "../k1"))
        refusedKeepsOld(envelope(payload(3), kid = "K1"))
    }

    @Test fun noPinnedKeyMeansNoDownloadedIndexEver() {
        // the shipped placeholder: an empty key map
        val s = store(dir(), keys = emptyMap())
        refused(s, envelope(payload(5)))
        assertEquals(1, s.current()!!.seq)
        if (ContentKeys.K1_SPKI.isEmpty()) assertTrue(ContentKeys.trusted.isEmpty())
    }

    @Test fun anUnknownAlgorithmOrEnvelopeVersionIsRefused() {
        for (alg in listOf("none", "ES384", "EdDSA", "es256", "HS256", "")) refusedKeepsOld(envelope(payload(3), alg = alg))
        for (v in listOf("2", "0", "\"1\"", "1.0", "null")) refusedKeepsOld(envelope(payload(3), v = v))
    }

    @Test fun truncatedHugeOrMalformedEnvelopesAreRefused() {
        val e = envelope(payload(3))
        for (n in listOf(0, 1, 10, e.size / 2, e.size - 2)) refusedKeepsOld(e.copyOf(n))
        refusedKeepsOld(ByteArray(ContentEnvelope.MAX_ENVELOPE + 1) { ' '.code.toByte() })
        refusedKeepsOld("[1,2]".toByteArray())
        refusedKeepsOld(byteArrayOf(0xC3.toByte(), 0x28)) // not UTF-8
        // a payload over the cap, even when signed
        val big = ByteArray(ContentEnvelope.MAX_PAYLOAD + 10) { 'a'.code.toByte() }
        refusedKeepsOld(envelope(big))
        // base64 junk in the payload or the signature
        val good = String(e)
        refusedKeepsOld(good.replaceFirst("\"payload\":\"", "\"payload\":\"*").toByteArray())
        refusedKeepsOld(good.replaceFirst("\"sig\":\"", "\"sig\":\"%").toByteArray())
    }

    @Test fun aSignatureNotInMinimalDerIsRefused() {
        val p = payload(3)
        val sig = ContentTestKit.sigOf(p)
        // the same r and s with a padded r: a lenient verifier might accept it, we don't
        val r = sig.copyOfRange(4, 4 + sig[3]); val rest = sig.copyOfRange(4 + sig[3], sig.size)
        val padded = byteArrayOf(0x30, (sig.size - 2 + 1).toByte(), 0x02, (r.size + 1).toByte(), 0) + r + rest
        assertFalse(ContentEnvelope.strictDer(padded))
        refusedKeepsOld(envelope(p, sig = padded))
        refusedKeepsOld(envelope(p, sig = sig + byteArrayOf(0)))
        // r = s = 0 (CVE-2022-21449 style) and r = n
        assertFalse(ContentEnvelope.strictDer(byteArrayOf(0x30, 6, 2, 1, 0, 2, 1, 0)))
        val n = ContentKeys.P256_N.toByteArray()
        assertFalse(ContentEnvelope.strictDer(byteArrayOf(0x30, (4 + n.size + 1).toByte(), 2, n.size.toByte()) + n + byteArrayOf(2, 1, 1)))
        assertTrue(ContentEnvelope.strictDer(sig))
    }

    @Test fun aLowerOrEqualSeqIsRefused() {
        val d = dir()
        val s = store(d)
        assertEquals(ContentIndexStore.Offer.Accepted(5), s.offer(envelope(payload(5))))
        assertTrue(refused(s, envelope(payload(4))).startsWith("seq"))
        // a different payload with the same seq
        assertTrue(refused(s, envelope(payload(5) { it["published"] = JsonPrimitive("2027-01-01T00:00:00Z") })).startsWith("seq"))
        // the bundled seq is the floor of a new install
        val fresh = store(dir())
        assertTrue(refused(fresh, envelope(payload(1))).startsWith("seq"))
        assertEquals(1, fresh.current()!!.seq)
    }

    @Test fun theSeqSurvivesARestartAndTheBundledSeqIsTheFloorAfterAClear() {
        val d = dir()
        assertEquals(ContentIndexStore.Offer.Accepted(7), store(d).offer(envelope(payload(7))))
        val again = store(d)
        assertEquals(7, again.current()!!.seq, "the stored index verifies again on start")
        assertEquals(7, again.floor())
        refused(again, envelope(payload(6)))
        // the envelope lost but the seq kept: still no going back
        File(d, ContentIndexStore.ENV).delete()
        val noEnv = store(d)
        assertEquals(1, noEnv.current()!!.seq)
        refused(noEnv, envelope(payload(6)))
        assertEquals(ContentIndexStore.Offer.Accepted(8), noEnv.offer(envelope(payload(8))))
        // a data clear: only the bundled index's seq is left as the floor
        d.deleteRecursively()
        val cleared = store(d)
        assertEquals(1, cleared.floor())
        assertEquals(ContentIndexStore.Offer.Accepted(2), cleared.offer(envelope(payload(2))))
    }

    @Test fun aStoredEnvelopeThatNoLongerVerifiesIsNotUsedButNotDeleted() {
        val d = dir()
        store(d).offer(envelope(payload(4)))
        val f = File(d, ContentIndexStore.ENV)
        val bent = f.readBytes().also { it[40] = (it[40].toInt() xor 2).toByte() }
        f.writeBytes(bent)
        val s = store(d)
        assertEquals(1, s.current()!!.seq)
        assertTrue(f.isFile)
        assertEquals(4, s.floor(), "the seq file still guards against rollback")
        // a key no longer trusted (rotated out): same
        val s2 = store(d, keys = keys(keyPair().public))
        assertEquals(1, s2.current()!!.seq)
    }

    @Test fun anIndexAtOrBelowTheBundledSeqNeverWins() {
        // an app update ships a newer bundled index than the one downloaded before: the bundled one is used
        val d = dir()
        store(d).offer(envelope(payload(3)))
        val newer = payload(5).also { File(d.parentFile, "b.json").writeBytes(it) }
        val s = ContentIndexStore(d, newer, keys(), setOf("stable"), APP)
        assertEquals(5, s.current()!!.seq)
        assertEquals(5, s.floor())
    }

    @Test fun theOtherChannelIsRefused() {
        val beta = payload(3) { it["channel"] = JsonPrimitive("beta") }
        refusedKeepsOld(envelope(beta))
        val debug = store(dir(), channels = setOf("stable", "beta"))
        assertEquals(ContentIndexStore.Offer.Accepted(3), debug.offer(envelope(beta)))
        refusedKeepsOld(envelope(payload(3) { it["channel"] = JsonPrimitive("nightly") }))
    }

    @Test fun anotherRepoOrANonGitHubOrUnknownTagIsRefused() {
        refusedKeepsOld(envelope(payload(3) { it["repo"] = JsonPrimitive("someone/kinetry") }))
        for (tag in listOf("evil.example", "human3d-v5/../../x", "v5", "human3d-v0", "human3d-v5 ", "content-index/x", "muscles3d-v3"))
            refusedKeepsOld(envelope(payload(3) { m -> section(m) { it["release"] = JsonPrimitive(tag) } }))
        refusedKeepsOld(envelope(payload(3) { m -> section(m, "muscles") { it["release"] = JsonPrimitive("human3d-v5") } }))
        refusedKeepsOld(envelope(payload(3) { it["schema"] = JsonPrimitive(2) }))
    }

    @Test fun pathNamesAndOversizeEntriesAreRefused() {
        for (name in listOf("../body-f.zip", "a/body-f.zip", ".body-f.zip", "body-f..zip", "body f.zip", "bödy-f.zip", "https:x.zip"))
            refusedKeepsOld(envelope(payload(3) { m -> section(m) { o -> body(o) { b -> zipField(b, "file", JsonPrimitive(name)) } } }))
        refusedKeepsOld(envelope(payload(3) { m -> section(m) { o -> body(o) { b -> zipField(b, "bytes", JsonPrimitive(Human3dManifest.MAX_BODY_ZIP + 1)) } } }))
        refusedKeepsOld(envelope(payload(3) { m -> section(m) { o -> body(o) { b -> zipField(b, "bytes", JsonPrimitive(-1)) } } }))
        refusedKeepsOld(envelope(payload(3) { m -> section(m) { o -> body(o) { b -> zipField(b, "sha256", JsonPrimitive("00")) } } }))
        refusedKeepsOld(envelope(payload(3) { m -> section(m, "muscles") { o -> body(o) { b -> zipField(b, "bytes", JsonPrimitive(9_000_000)) } } }))
        refusedKeepsOld(envelope(payload(3) { it["human3d"] = JsonArray(List(17) { _ -> (ContentTestKit.obj()["human3d"] as JsonArray)[0] }) }))
    }

    @Test fun aUrlInTheIndexIsNeverUsed() {
        val s = store(dir())
        s.offer(envelope(payload(3) { m -> section(m) { o -> body(o) { b -> zipField(b, "urls", JsonArray(listOf(JsonPrimitive("https://evil.example/x.zip")))) } } }))
        val f = s.human3d()!!.bodies.getValue("f").zip
        assertEquals(listOf("https://github.com/rollychop/kinetry/releases/download/human3d-v${Human3dManifest.VERSION}/body-f.zip"), f.urls)
    }

    @Test fun unsupportedFormatsAndNewerMinAppAreIgnoredNotFatal() {
        val d = dir()
        val s = store(d)
        // a v99 body pack only this build can't read, and a v5 one that needs a newer app: both ignored
        val p = payload(3) { m ->
            val v5 = (m["human3d"] as JsonArray)[0] as JsonObject
            val v99 = JsonObject(mapOf("format" to JsonPrimitive(99), "minApp" to JsonPrimitive(1), "shape" to JsonPrimitive("anything")))
            val later = JsonObject(v5 + ("minApp" to JsonPrimitive(APP + 1)))
            m["human3d"] = JsonArray(listOf(v99, later))
            m["muscles"] = JsonArray(emptyList())
            // no body this build reads, so no baked move binds to one: leave the moves out to count the bodies alone
            m["moves"] = JsonArray(emptyList()); m["exercises"] = JsonObject(emptyMap()); m["archetypes"] = JsonObject(emptyMap())
        }
        assertEquals(ContentIndexStore.Offer.Accepted(3), s.offer(envelope(p)))
        val cur = s.current()!!
        assertNull(cur.human3d)
        assertEquals(2, cur.ignored)
        // the moves come from the index the bodies come from: the bundled one here
        assertEquals(s.bundledIndex!!.moves.keys, s.moves()!!.moves.keys)
        // never worse: the bundled body pins stay in use
        assertEquals(s.bundledIndex!!.human3d!!.release, s.human3d()!!.release)
        assertNotNull(s.muscles())
        // the highest format it can read wins over a lower one
        val two = payload(4) { m ->
            val v5 = (m["human3d"] as JsonArray)[0] as JsonObject
            val v4 = JsonObject(v5 + ("format" to JsonPrimitive(4)) + ("release" to JsonPrimitive("human3d-v4")))
            m["human3d"] = JsonArray(listOf(v4, v5))
        }
        s.offer(envelope(two))
        assertEquals("human3d-v${Human3dManifest.VERSION}", s.current()!!.human3d!!.release)
        // a move baked for another mesh than the body's is not played: its exercise keeps the drawing
        val withMove = payload(5) { m ->
            m["moves"] = JsonArray(listOf(move(rig = "a".repeat(64)))); m["archetypes"] = JsonObject(emptyMap())
            m["exercises"] = JsonObject(mapOf("squat" to JsonObject(mapOf("move" to JsonPrimitive("squat")))))
        }
        assertEquals(ContentIndexStore.Offer.Accepted(5), s.offer(envelope(withMove)))
        assertTrue(s.current()!!.moves.isEmpty())
        assertTrue(s.current()!!.exercises.isEmpty())
    }

    // ---- moves, props, maps, captions, credits (P2: this build reads moves and props) ----

    private val withMoves = ContentFormats.APP
    /** The female body's LOD0 mesh pin in the bundled payload: what a move for "f" binds to. */
    private val rig: String by lazy { lodSha("f", 0) }
    private fun lodSha(sex: String, lod: Int): String {
        val h = (ContentTestKit.obj()["human3d"] as JsonArray)[0] as JsonObject
        val b = (h["bodies"] as JsonObject)[sex] as JsonObject
        return (((b["lods"] as JsonArray)[lod] as JsonObject)["sha256"] as JsonPrimitive).content
    }

    private fun move(id: String = "squat", rig: String = this.rig, extra: Map<String, JsonElement> = emptyMap()): JsonObject = JsonObject(mapOf(
        "id" to JsonPrimitive(id), "format" to JsonPrimitive(1), "minApp" to JsonPrimitive(1), "order" to JsonPrimitive(1),
        "files" to JsonObject(mapOf("f" to JsonObject(mapOf("file" to JsonPrimitive("$id-f-1a2b3c4d.kmove"), "bytes" to JsonPrimitive(2800),
            "sha256" to JsonPrimitive("b".repeat(64)), "rig" to JsonPrimitive(rig))))),
        "caption" to JsonObject(mapOf("en" to JsonPrimitive("Shown in place."), "hi" to JsonPrimitive("एक ही जगह पर दिखाया गया।"))),
        "muscles" to JsonObject(mapOf("main" to JsonArray(listOf(JsonPrimitive("quads"))), "also" to JsonArray(emptyList()))),
    ) + extra)

    private fun parseMoves(edit: (MutableMap<String, JsonElement>) -> Unit): ContentIndex =
        ContentIndex.parse(payload(3) { it["moves"] = JsonArray(emptyList()); it["exercises"] = JsonObject(emptyMap()); it["archetypes"] = JsonObject(emptyMap()); it["props"] = JsonArray(emptyList()); it["credits"] = JsonArray(emptyList()); edit(it) }, APP, withMoves)

    @Test fun aMoveWithItsPropsCaptionCreditAndMapsIsRead() {
        val prop = JsonObject(mapOf("id" to JsonPrimitive("dumbbell"), "format" to JsonPrimitive(1), "kind" to JsonPrimitive("rigid"),
            "file" to JsonPrimitive("dumbbell-1a2b3c4d.kprop"), "bytes" to JsonPrimitive(9000), "sha256" to JsonPrimitive("c".repeat(64))))
        val credit = JsonObject(mapOf("id" to JsonPrimitive("bath_gait"), "en" to JsonPrimitive("Gait data: Carter et al. 2024, CC BY 4.0."),
            "hi" to JsonPrimitive("चाल डेटा: Carter et al. 2024, CC BY 4.0."), "licence" to JsonPrimitive("CC-BY-4.0")))
        val idx = parseMoves { m ->
            m["props"] = JsonArray(listOf(prop)); m["credits"] = JsonArray(listOf(credit))
            m["moves"] = JsonArray(listOf(move(extra = mapOf("props" to JsonArray(listOf(JsonPrimitive("dumbbell"))), "credit" to JsonPrimitive("bath_gait")))))
            m["exercises"] = JsonObject(mapOf("goblet_squat" to JsonObject(mapOf("move" to JsonPrimitive("squat")))))
            m["archetypes"] = JsonObject(mapOf("squat" to JsonObject(mapOf("move" to JsonPrimitive("squat")))))
        }
        val mv = idx.moves.getValue("squat")
        assertEquals("https://github.com/rollychop/kinetry/releases/download/content-files/squat-f-1a2b3c4d.kmove", mv.files.getValue("f").url)
        assertEquals(listOf("dumbbell"), mv.props)
        assertEquals("bath_gait", mv.credit)
        assertEquals(listOf("quads"), mv.musclesMain)
        assertEquals("squat", idx.exercises["goblet_squat"])
        assertEquals("squat", idx.archetypes["squat"])
        assertEquals("CC-BY-4.0", idx.credits.getValue("bath_gait").licence)
        assertEquals("https://github.com/rollychop/kinetry/releases/download/content-files/dumbbell-1a2b3c4d.kprop", idx.props.getValue("dumbbell").url)
    }

    /** A later full set of move and prop files is on a new release (content-files-<n>): the entry names it. */
    @Test fun aMoveAndPropOnALaterFilesReleaseAreFetchedFromThere() {
        val prop = JsonObject(mapOf("id" to JsonPrimitive("dumbbell"), "format" to JsonPrimitive(1), "kind" to JsonPrimitive("rigid"),
            "file" to JsonPrimitive("dumbbell-1a2b3c4d.kprop"), "bytes" to JsonPrimitive(9000), "sha256" to JsonPrimitive("c".repeat(64)),
            "release" to JsonPrimitive("content-files-2")))
        val idx = parseMoves { m ->
            m["props"] = JsonArray(listOf(prop))
            m["moves"] = JsonArray(listOf(move(extra = mapOf("release" to JsonPrimitive("content-files-2"))), move("lunge", extra = mapOf("release" to JsonNull))))
        }
        assertEquals("https://github.com/rollychop/kinetry/releases/download/content-files-2/squat-f-1a2b3c4d.kmove", idx.moves.getValue("squat").files.getValue("f").url)
        assertEquals("https://github.com/rollychop/kinetry/releases/download/content-files/lunge-f-1a2b3c4d.kmove", idx.moves.getValue("lunge").files.getValue("f").url)
        assertEquals("https://github.com/rollychop/kinetry/releases/download/content-files-2/dumbbell-1a2b3c4d.kprop", idx.props.getValue("dumbbell").url)
    }

    /** Only a content-files release holds moves and props: a body release, the index's own, or an odd tag is refused. */
    @Test fun aMoveOrPropOnAnyOtherReleaseIsRefused() {
        for (bad in listOf("human3d-v7", "muscles3d-v3", "content-index", "content-files-0", "content-files-01", "content-files-10000",
                "content-files-2/..", "../content-files", "Content-files-2", "content-files-2 ", "evil.example")) {
            assertFailsWith<ContentIndexException>(bad) { parseMoves { m -> m["moves"] = JsonArray(listOf(move(extra = mapOf("release" to JsonPrimitive(bad))))) } }
            val prop = JsonObject(mapOf("id" to JsonPrimitive("dumbbell"), "format" to JsonPrimitive(1), "kind" to JsonPrimitive("rigid"),
                "file" to JsonPrimitive("dumbbell-1a2b3c4d.kprop"), "bytes" to JsonPrimitive(9000), "sha256" to JsonPrimitive("c".repeat(64)),
                "release" to JsonPrimitive(bad)))
            assertFailsWith<ContentIndexException>(bad) { parseMoves { m -> m["props"] = JsonArray(listOf(prop)) } }
        }
        for (bad in listOf(JsonPrimitive(2), JsonPrimitive(true), JsonArray(listOf(JsonPrimitive("content-files-2"))))) {
            assertFailsWith<ContentIndexException>("$bad") { parseMoves { m -> m["moves"] = JsonArray(listOf(move(extra = mapOf("release" to bad)))) } }
        }
    }

    @Test fun aMoveBakedForAnotherRigIsNotPlayed() {
        val idx = parseMoves { m -> m["moves"] = JsonArray(listOf(move(rig = "d".repeat(64)))) }
        assertTrue(idx.moves.isEmpty())
        assertEquals(1, idx.ignored)
    }

    /** Each LOD plays its own bake: a file keyed f_lod1 binds to the female LOD1 mesh; unknown keys refuse the index. */
    @Test fun moveFilesBindPerBodyLod() {
        val lod1 = JsonObject(mapOf("file" to JsonPrimitive("squat-f1-1a2b3c4d.kmove"), "bytes" to JsonPrimitive(2800),
            "sha256" to JsonPrimitive("e".repeat(64)), "rig" to JsonPrimitive(lodSha("f", 1))))
        val both = parseMoves { m ->
            val mv = move().toMutableMap()
            mv["files"] = JsonObject((mv["files"] as JsonObject) + ("f_lod1" to lod1))
            m["moves"] = JsonArray(listOf(JsonObject(mv)))
        }
        val files = both.moves.getValue("squat").files
        assertEquals(setOf("f", "f_lod1"), files.keys)
        assertEquals(1, files.getValue("f_lod1").lod); assertEquals("f", files.getValue("f_lod1").sex)
        // the LOD1 file bound to the LOD0 mesh: not played, the LOD0 one still is
        val wrong = parseMoves { m ->
            val mv = move().toMutableMap()
            mv["files"] = JsonObject((mv["files"] as JsonObject) + ("f_lod1" to JsonObject(lod1 + ("rig" to JsonPrimitive(rig)))))
            m["moves"] = JsonArray(listOf(JsonObject(mv)))
        }
        assertEquals(setOf("f"), wrong.moves.getValue("squat").files.keys)
        for (k in listOf("x", "f_lod0", "f_lod10", "F", "f1")) assertFailsWith<ContentIndexException>(k) {
            parseMoves { m ->
                val mv = move().toMutableMap()
                mv["files"] = JsonObject(mapOf(k to lod1))
                m["moves"] = JsonArray(listOf(JsonObject(mv)))
            }
        }
    }

    @Test fun theHighestMoveFormatThisBuildReadsWins() {
        val idx = parseMoves { m -> m["moves"] = JsonArray(listOf(move(), JsonObject(mapOf("id" to JsonPrimitive("squat"), "format" to JsonPrimitive(2), "minApp" to JsonPrimitive(1), "x" to JsonPrimitive(0))))) }
        assertEquals(1, idx.moves.getValue("squat").format)
        assertEquals(1, idx.ignored)
    }

    @Test fun badMovesRejectTheIndex() {
        fun bad(edit: (MutableMap<String, JsonElement>) -> Unit) { assertFailsWith<ContentIndexException> { parseMoves(edit) } }
        bad { it["moves"] = JsonArray(listOf(move(extra = mapOf("props" to JsonArray(listOf(JsonPrimitive("bench"))))))) }
        bad { it["moves"] = JsonArray(listOf(move(extra = mapOf("credit" to JsonPrimitive("nobody"))))) }
        bad { it["moves"] = JsonArray(listOf(move(), move())) }
        bad { it["moves"] = JsonArray(listOf(move(id = "../x"))) }
        bad { it["moves"] = JsonArray(listOf(move(extra = mapOf("order" to JsonPrimitive(-1))))) }
        bad { it["moves"] = JsonArray(listOf(move(extra = mapOf("caption" to JsonObject(mapOf("en" to JsonPrimitive("x"))))))) }
        val bigFile = JsonObject(mapOf("f" to JsonObject(mapOf("file" to JsonPrimitive("s.kmove"), "bytes" to JsonPrimitive(ContentIndex.MAX_MOVE_FILE + 1),
            "sha256" to JsonPrimitive("b".repeat(64)), "rig" to JsonPrimitive(rig)))))
        bad { it["moves"] = JsonArray(listOf(move(extra = mapOf("files" to bigFile)))) }
        bad { it["moves"] = JsonArray(List(2001) { i -> move(id = "m$i") }) }
        bad { it["exercises"] = JsonObject(mapOf("squat" to JsonObject(mapOf("move" to JsonPrimitive("nothing"))))) }
        bad { it["exercises"] = JsonObject(mapOf("Squat!" to JsonObject(mapOf("move" to JsonPrimitive("squat"))))); it["moves"] = JsonArray(listOf(move())) }
        bad { it["props"] = JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("bar"), "format" to JsonPrimitive(1), "kind" to JsonPrimitive("script"),
            "file" to JsonPrimitive("bar.kprop"), "bytes" to JsonPrimitive(10), "sha256" to JsonPrimitive("c".repeat(64)))))) }
    }

    @Test fun captionTextIsPlainLatinOrDevanagariOnly() {
        assertTrue(ContentIndex.isPlainText("Shown in place, as on a treadmill."))
        assertTrue(ContentIndex.isPlainText("ट्रेडमिल की तरह एक ही जगह पर दिखाया गया।"))
        assertTrue(ContentIndex.isPlainText("Knees 90°, hips × 2 – “slow”"))
        for (bad in listOf("", " ", "a\u202Eb", "a\u2066b", "a\u200Fb", "a\nb", "a\u0000b", "a\u00ADb", "日本", "\uD83D\uDE00",
                "e\u0301", "x".repeat(161), "a\u2028b")) assertFalse(ContentIndex.isPlainText(bad), bad)
        assertTrue(ContentIndex.isPlainText("é")) // NFC é is fine, e + combining accent is not
    }

    @Test fun theBundledPayloadIsWhatTheGeneratorWrites() {
        // the committed payload is canonical JSON (sorted keys, no spaces), so its bytes are what gets signed
        val text = bundled.decodeToString()
        assertTrue(text.endsWith("}\n"))
        assertFalse(text.contains("\": ") || text.contains("\", \""), "no spaces between tokens")
        assertFalse(text.contains("\"urls\""), "no URL in the index")
        assertEquals(ContentIndex.SCHEMA, ContentTestKit.obj()["schema"].toString().toInt())
        assertNotNull(ContentIndex.parse(bundled, 1))
        val b64 = Base64.getEncoder().encodeToString(bundled)
        assertTrue(b64.length < ContentEnvelope.MAX_ENVELOPE / 4)
    }
}
