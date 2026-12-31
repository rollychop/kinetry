package app.klabs.kinetry.core.packs

import app.klabs.kinetry.core.packs.ContentTestKit.envelope
import app.klabs.kinetry.core.packs.ContentTestKit.keyPair
import app.klabs.kinetry.core.packs.ContentTestKit.payload
import app.klabs.kinetry.core.packs.ContentTestKit.store
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** P1: [ContentIndexStore.peek] checks like offer, gives the pins it would use, and writes nothing. */
class ContentPeekTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aNewerIndexPeeksWithItsPinsAndNothingIsWritten() {
        val d = tmp.newFolder()
        val s = store(d)
        val p = s.peek(envelope(payload(5)))
        assertIs<ContentIndexStore.Peek.Newer>(p)
        assertEquals(5, p.pins.index.seq)
        assertNotNull(p.pins.human3d)
        assertNotNull(p.pins.muscles)
        assertFalse(File(d, ContentIndexStore.ENV).exists())
        assertFalse(File(d, ContentIndexStore.SEQ).exists())
        assertEquals(s.bundledIndex!!.seq, s.current()!!.seq, "the bundled index stays in use")
        // then the offer commits it
        assertEquals(ContentIndexStore.Offer.Accepted(5), s.offer(envelope(payload(5))))
        assertIs<ContentIndexStore.Peek.Same>(s.peek(envelope(payload(5))))
    }

    @Test fun peekRefusesWhatOfferRefuses() {
        val d = tmp.newFolder()
        val s = store(d)
        assertEquals(ContentIndexStore.Offer.Accepted(4), s.offer(envelope(payload(4))))
        assertIs<ContentIndexStore.Peek.Refused>(s.peek(envelope(payload(3))), "lower seq")
        assertIs<ContentIndexStore.Peek.Refused>(s.peek(envelope(payload(9), key = keyPair().private)), "wrong key")
        assertIs<ContentIndexStore.Peek.Refused>(s.peek(envelope(payload(9), kid = "k9")), "unknown kid")
        assertIs<ContentIndexStore.Peek.Refused>(s.peek("{}".toByteArray()), "garbage")
        val beta = payload(9) { it["channel"] = kotlinx.serialization.json.JsonPrimitive("beta") }
        assertIs<ContentIndexStore.Peek.Refused>(s.peek(envelope(beta)), "beta on a stable-only build")
        assertEquals(4, s.current()!!.seq)
    }

    @Test fun pinsAreThoseInUse() {
        val s = store(tmp.newFolder())
        val p = assertNotNull(s.pins())
        assertEquals(s.human3d()!!.bodies.keys, p.human3d!!.bodies.keys)
        assertTrue(s.canUpdate)
        assertFalse(store(tmp.newFolder(), keys = emptyMap()).canUpdate, "no key: never updates")
    }
}
