package app.klabs.kinetry.human3d

import android.content.Context
import android.graphics.Bitmap
import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.packs.ContentIndex
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.net.PackEntry
import app.klabs.kinetry.ui.theme.KinetryTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Packs P2 review (reviews/3d-packs-p2-review.md): bugs found in the moves-as-data step, each @Ignore until fixed.
 * No network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class Human3dMovesReviewTest {
    @get:Rule val rule = createComposeRule()
    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var packs: Human3dPacks

    @Before fun setUp() {
        Human3dPacks.fetcherFactory = { error("no network expected") }
        Human3dPacks.guardState = { NetGuard.State.INSTALLED }
        packs = Human3dPacks(context)
        runBlocking { packs.remove() }
    }

    @After fun tearDown() { runBlocking { packs.remove() } }

    /** Records [e] as installed with [bytes] on disk (only the record and the file's presence are read here). */
    private fun plant(p: Human3dPacks, e: PackEntry, bytes: ByteArray) {
        p.dir.mkdirs()
        File(p.dir, e.file).writeBytes(bytes)
        p.installedPacks.put(InstalledPacks.Entry(e.id, e.version, e.file, bytes.size.toLong(), e.sha256), 0)
        p.invalidate()
    }

    /** The female body, the studio light and every bundled move and prop, as release-22 + P2 leave them. */
    private fun plantFemaleSet(p: Human3dPacks) {
        plant(p, p.bodyEntry(Body.FEMALE)!!, ByteArray(16))
        plant(p, p.probeEntry()!!, ByteArray(16))
        for (e in p.moveEntries(Body.FEMALE)) plant(p, e, File(TestBaked.root, "tools/content/moves/" + e.file.substring(13)).readBytes())
    }

    /** The bundled payload plus one more move ("squat_review", for back_squat) whose files this phone doesn't have yet. */
    private fun indexWithOneMoreMove(): ContentIndex {
        val root = JSONObject(File(TestBaked.root, "tools/content/index-payload.json").readText())
        val moves = root.getJSONArray("moves")
        var squat: JSONObject? = null
        for (i in 0 until moves.length()) if (moves.getJSONObject(i).getString("id") == "squat") squat = moves.getJSONObject(i)
        val extra = JSONObject(squat!!.toString())
        extra.put("id", "squat_review")
        val files = extra.getJSONObject("files")
        for (k in files.keys()) {
            val f = files.getJSONObject(k)
            f.put("file", "squat_review-$k-00000000.kmove")
            f.put("sha256", "ab".repeat(32))
        }
        moves.put(extra)
        root.getJSONObject("exercises").put("back_squat", JSONObject().put("move", "squat_review"))
        return ContentIndex.parse(root.toString().toByteArray(), 1)
    }

    /**
     * R-B1 (must before P3): `installed(body)` needs every move file of the index, so a newer index that adds one move
     * (every P3 batch) takes the whole 3D view of every exercise back to the setup or waiting card until that file is
     * fetched (ContentSync fetches only moves the phone has some version of; the rest waits for ensureAuto, which
     * never runs with automatic downloads off, over budget or offline). The moves already here must keep playing.
     */
    @Test fun aMoveANewerIndexAddsDoesNotTakeTheInstalledBodyOutOf3d() {
        plantFemaleSet(packs)
        assertTrue("sanity: body, light and the bundled moves are in", packs.installed(Body.FEMALE))
        val idx = indexWithOneMoreMove()
        assertNotNull(idx.moveFor("back_squat", null))
        val newer = Human3dPacks(context, movesSource = { idx })
        assertTrue("the 17 moves already here keep the body in 3D", newer.installed(Body.FEMALE))
        assertNotNull(runBlocking { newer.loadMove(Body.FEMALE, 0, newer.moveFor("lunge", null)!!) })
    }

    /**
     * R-S1: a load error that says nothing about the files on the phone (the index in use no longer lists the move:
     * a newer index was committed while the view was open) counts as a pack file error, so the card deletes the
     * whole body (1.2-1.4 MB) and asks to download it again.
     */
    @Test fun aMoveTheIndexNoLongerListsIsNoReasonToDeleteTheBody() {
        plantFemaleSet(packs)
        val e = runCatching { runBlocking { packs.loadMove(Body.FEMALE, 0, ContentIndex.MoveRef("no_such_move", emptyList(), null, null)) } }.exceptionOrNull()
        assertNotNull(e)
        assertFalse("$e must not remove the body's files", isPackFileError(e!!))
    }

    /**
     * R-S2: after the upgrade from release-22 the phone has the body, the light and the muscles, but no moves; the
     * setup card's one tap still adds the muscles' size ("Get 3D (1.2 MB)") though only the moves (~0.2 MB) download.
     * Fix round 1 (with D2 there is no Get 3D tap): the card names only what downloads (200 kB), on the card that
     * queues it by itself and on the Download tap after a Cancel, and never the muscles that are here.
     */
    @Test fun theSetupCardsSizeLeavesOutMusclesThatAreAlreadyHere() {
        val base = FakePacks()
        val src = object : BodyPackSource by base {
            override fun downloadBytes(body: Body): Long? = 200_000L
            override fun musclesAvailable(body: Body) = true
            override fun musclesBytes(body: Body): Long? = 980_000L
            override fun musclesInstalled(body: Body) = true
            override fun heldForTap(): Boolean = base.held
        }
        val settings = FakeSettings(Human3dSettings(body = Body.FEMALE))
        val poster = BitmapPainter(Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).asImageBitmap())
        rule.setContent {
            KinetryTheme(darkTheme = false) {
                CompositionLocalProvider(LocalH3dPoster provides H3dPosters(poster, poster)) {
                    Human3dHeader("Bodyweight squat", "squat", withoutWeight = false, source = src,
                        store = settings, gles3 = true) { m ->
                        Box(m.fillMaxWidth().height(200.dp)) { Text("DRAWING") }
                    }
                }
            }
        }
        rule.onNodeWithText(context.getString(R.string.h3d_tab_3d)).performClick()
        val size = Formatter.formatShortFileSize(context, 200_000L)
        rule.onNodeWithText(context.getString(R.string.h3d_starting, context.getString(R.string.h3d_body_female), size)).assertExists()
        // after a Cancel: Download (200 kB), and no "muscle view follows" line for muscles that are here
        base.held = true
        settings.state.value = settings.state.value.copy(skinTone = 2)
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.h3d_download_size, size)).assertExists()
        assertTrue(rule.onAllNodesWithText(context.getString(R.string.h3d_auto_then_muscles, Formatter.formatShortFileSize(context, 980_000L))).fetchSemanticsNodes().isEmpty())
    }
}
