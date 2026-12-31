package app.klabs.kinetry.core.human3d

import org.junit.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The gait data's CC BY 4.0 credit (moved with the generator, packs P2): every clip carries it, broken clips are refused. */
class GaitCreditTest {
    @Test fun everyGaitClipCarriesItsCcByCredit() {
        for (id in listOf("walk", "jog")) {
            val g = GaitClip.load(id)
            assertTrue(g.credit.startsWith(GaitClip.CREDIT_PREFIX) && "CC BY 4.0" in g.credit, g.credit)
        }
        val walk = GaitClip::class.java.getResourceAsStream("/human3d/gait-walk.json")!!.use { it.readBytes().decodeToString() }
        assertFailsWith<IllegalArgumentException> { GaitClip.parse(walk.replace(GaitClip.CREDIT_PREFIX, "Someone")) }
        assertFailsWith<IllegalArgumentException> { GaitClip.parse(walk.replace("CC BY 4.0", "CC0")) }
    }

    /** A gait clip read without one of its events, or with an event outside the stride, is refused like the rest. */
    @Test fun aGaitClipWithBrokenEventsIsRefusedAsAFormatError() {
        val walk = GaitClip::class.java.getResourceAsStream("/human3d/gait-walk.json")!!.use { it.readBytes().decodeToString() }
        val noEvent = Regex("\"to_r\"\\s*:\\s*[0-9.eE+-]+\\s*,?").replace(walk, "")
        assertTrue(noEvent != walk)
        val e = runCatching { GaitClip.parse(noEvent) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException, "a missing event: ${e?.javaClass?.simpleName}")
        val outside = Regex("\"to_r\"\\s*:\\s*[0-9.eE+-]+").replace(walk, "\"to_r\": 1.7")
        assertTrue(outside != walk)
        assertFailsWith<IllegalArgumentException>("toe-off at 1.7 strides") { GaitClip.parse(outside) }
    }

}
