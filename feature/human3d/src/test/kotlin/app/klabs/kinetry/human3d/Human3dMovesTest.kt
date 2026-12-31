package app.klabs.kinetry.human3d

import android.content.Context
import app.klabs.kinetry.core.human3d.BakedMove
import app.klabs.kinetry.core.human3d.Human3dPackException
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.NetGuard
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Packs P2: the 3D moves are data from the content index, downloaded with the body. The bundled index maps every
 * exercise the app played in 3D before to its move; each body LOD plays its own baked file, read only after its
 * pin and its mesh check; a file bent on the phone is refused (the card removes that move and fetches it again, R-S1).
 * The body is in with its pack and the light (R-B1); each move plays once its own file is in. No network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Human3dMovesTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var packs: Human3dPacks

    @Before fun setUp() {
        Human3dPacks.fetcherFactory = { error("no network expected") }
        Human3dPacks.guardState = { NetGuard.State.INSTALLED }
        packs = Human3dPacks(context)
        runBlocking { packs.remove() }
    }

    @After fun tearDown() { runBlocking { packs.remove() } }

    /** Records [body]'s move and prop files as installed, with the committed bytes ([bend] changes one). */
    private fun plantMoves(body: Body, bend: (String) -> Boolean = { false }) {
        packs.dir.mkdirs()
        for (e in packs.moveEntries(body)) {
            // keyed names are "<sha12>-<asset name>"
            val bytes = File(TestBaked.root, "tools/content/moves/" + e.file.substring(13)).readBytes()
            if (bend(e.id)) bytes[bytes.size / 2] = (bytes[bytes.size / 2] + 1).toByte()
            File(packs.dir, e.file).writeBytes(bytes)
            packs.installedPacks.put(InstalledPacks.Entry(e.id, e.version, e.file, bytes.size.toLong(), e.sha256), 0)
        }
        packs.invalidate()
    }

    /** Records the body and the light as installed (placeholder bytes: only the records and the files' presence are read). */
    private fun plantBodyAndLight() {
        for (e in listOf(packs.bodyEntry(Body.FEMALE)!!, packs.probeEntry()!!)) {
            File(packs.dir, e.file).writeBytes(ByteArray(16))
            packs.installedPacks.put(InstalledPacks.Entry(e.id, e.version, e.file, 16, e.sha256), 0)
        }
        packs.invalidate()
    }

    @Test fun everyExerciseThatPlayedIn3dStillHasItsMove() {
        val ex = mapOf(
            "split_squat" to "split_squat", "lunge" to "lunge", "reverse_lunge" to "lunge_reverse", "push_up" to "push_up",
            "knee_push_up" to "push_up_knees", "diamond_push_up" to "close_grip_push_up", "plank_pose" to "plank_high", "plank" to "plank",
            "dumbbell_curl" to "curl", "front_raise" to "front_raise", "lateral_raise" to "lateral_raise", "goblet_squat" to "squat_goblet",
            "sumo_squat" to "squat_sumo", "brisk_walk" to "walk", "jog" to "jog",
        )
        for ((id, move) in ex) assertEquals(id, move, packs.moveFor(id, null)?.id)
        for ((a, move) in mapOf("squat" to "squat", "squat_goblet" to "squat_goblet", "squat_sumo" to "squat_sumo", "chair" to "chair_pose")) {
            assertEquals(a, move, packs.moveFor(null, a)?.id)
        }
        assertNull(packs.moveFor("back_squat", null))
        // walk and jog carry the gait data's credit and the in-place caption (EN and HI); nothing else does
        for (id in listOf("brisk_walk", "jog")) {
            val r = packs.moveFor(id, null)!!
            assertTrue("Carter" in r.credit!!.text.en && "CC BY 4.0" in r.credit!!.text.hi)
            assertTrue("treadmill" in r.caption!!.en)
        }
        assertNull(packs.moveFor("lunge", null)!!.credit)
        assertEquals(listOf("dumbbell"), packs.moveFor("dumbbell_curl", null)!!.props)
        assertEquals(1, packs.moveCredits().size)
    }

    @Test fun eachBodyLodPlaysItsOwnBakeAndEachMoveOnceItsOwnFileIsIn() {
        val f = packs.moveEntries(Body.FEMALE)
        assertEquals("17 moves at two LODs and the dumbbell", 35, f.size)
        assertEquals(35, f.map { Human3dPacks.baseId(it.id) }.toSet().size)
        assertFalse(packs.installed(Body.FEMALE))
        assertEquals(f.sumOf { it.size }, packs.movesMissingBytes(Body.FEMALE))
        assertFalse(packs.moveInstalled(Body.FEMALE, 0, packs.moveFor("lunge", null)!!))
        plantMoves(Body.FEMALE)
        assertEquals(0L, packs.movesMissingBytes(Body.FEMALE))
        assertTrue(packs.moveInstalled(Body.FEMALE, 1, packs.moveFor("lunge", null)!!))
        val ref = packs.moveFor("lunge", null)!!
        for (lod in 0..1) {
            val m = runBlocking { packs.loadMove(Body.FEMALE, lod, ref) } as BakedMove
            assertEquals(packs.manifest!!.bodies.getValue("f").lods[lod].sha256, m.rig)
            assertTrue(m.period > 1.0)
        }
        // the male moves aren't here: no 3D yet for that body (its download fetches them); nothing on the phone is bad
        val e = runCatching { runBlocking { packs.loadMove(Body.MALE, 0, ref) } }.exceptionOrNull()
        assertTrue("$e", e is MoveUnavailable && e.missing)
        assertFalse(isPackFileError(e!!))
        // a LOD the body doesn't have plays LOD0's file, as the body itself does (no body wipe)
        assertEquals((runBlocking { packs.loadMove(Body.FEMALE, 0, ref) } as BakedMove).rig, (runBlocking { packs.loadMove(Body.FEMALE, 5, ref) } as BakedMove).rig)
        assertTrue(packs.downloadBytes(Body.MALE)!! >= packs.moveEntries(Body.MALE).filter { !it.id.startsWith("h3d-prop") }.sumOf { it.size })
    }

    @Test fun aMoveFileBentOnThePhoneIsRefused() {
        plantMoves(Body.FEMALE) { it.startsWith("h3d-move-squat-f-") }
        val e = runCatching { runBlocking { packs.loadMove(Body.FEMALE, 0, packs.moveFor(null, "squat")!!) } }.exceptionOrNull()
        assertTrue("$e", e is Human3dPackException)
        assertTrue("a pack file error of that move: the card removes the move and fetches it again", isPackFileError(e!!))
        // the other moves still play
        assertNotNull(runBlocking { packs.loadMove(Body.FEMALE, 0, packs.moveFor("lunge", null)!!) })
        // R-S1: dropping the bent move leaves the body, the light and the other moves; only that move is missing
        plantBodyAndLight()
        runBlocking { packs.discardMove(Body.FEMALE, packs.moveFor(null, "squat")!!) }
        assertTrue(packs.installed(Body.FEMALE))
        assertFalse(packs.moveInstalled(Body.FEMALE, 0, packs.moveFor(null, "squat")!!))
        assertTrue(packs.moveInstalled(Body.FEMALE, 0, packs.moveFor("lunge", null)!!))
        val gone = packs.moveEntries(Body.FEMALE).filter { it.id.startsWith("h3d-move-squat-f") }.sumOf { it.size }
        assertEquals(gone, packs.movesMissingBytes(Body.FEMALE))
    }

    @Test fun aMoveFileThatFailsItsChecksIsNeverInstalled() {
        val e = packs.moveEntries(Body.FEMALE).first { it.id.startsWith("h3d-move-") }
        val f = File(packs.tmpDir.apply { mkdirs() }, "x.kmove")
        val good = File(TestBaked.root, "tools/content/moves/" + e.file.substring(13)).readBytes()
        f.writeBytes(good)
        assertTrue(packs.validate(e, f))
        f.writeBytes(good.copyOf(good.size - 4))
        assertFalse(packs.validate(e, f))
        val prop = packs.moveEntries(Body.FEMALE).first { it.id.startsWith("h3d-prop-") }
        f.writeBytes(File(TestBaked.root, "tools/content/moves/" + prop.file.substring(13)).readBytes())
        assertTrue(packs.validate(prop, f))
        f.writeBytes(good)
        assertFalse("a move is no prop", packs.validate(prop, f))
    }
}
