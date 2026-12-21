package app.klabs.kinetry.camera

import androidx.lifecycle.SavedStateHandle
import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.core.log.SetSource
import app.klabs.kinetry.data.RestAlerts
import app.klabs.kinetry.data.RestInfo
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.camera.CameraSetCodec
import app.klabs.kinetry.ui.player.PlayerDeps
import app.klabs.kinetry.ui.player.PlayerLaunch
import app.klabs.kinetry.ui.player.PlayerViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** Save to log: a camera set becomes a LoggedSet (source camera) with its CameraResult, alone or in a workout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraSaveTest {
    private lateinit var db: KinetryDatabase
    private lateinit var log: TrainingRepository
    private val t0 = TestData.wednesday.atTime(18, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private var now = t0
    private var settings = TestData.fresh

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        log = TrainingRepository(db)
    }

    @After fun close() = db.close()

    private val set = CameraSet(reps = 8, flaggedReps = 2, activeSec = 52, topCue = "cue.go_lower", angleTraceJson = """[{"i":1,"ok":true,"min":92.0,"max":171.0}]""")

    @Test fun standaloneSetSavesOneCameraSetWithItsResult() = runBlocking {
        val (session, result) = CameraLog.standaloneSession("u-1", "Bodyweight squat", "squat", set, t0, t0 + 60_000)
        val id = log.save(session, listOf(result))
        val saved = log.session(id).first()!!
        val s = saved.sets.single()
        assertEquals("squat", s.exerciseId)
        assertEquals(8, s.reps)
        assertEquals(SetSource.CAMERA, s.source)
        val results = log.cameraResults(s.id)
        assertEquals(1, results.size)
        assertEquals(8, results[0].reps)
        assertEquals(2, results[0].flaggedReps)
        assertEquals("cue.go_lower", results[0].topCue)
        assertEquals(set.angleTraceJson, results[0].angleTraceJson)
        // A second Save (same uid) adds nothing.
        assertEquals(id, log.save(session, listOf(result)))
        assertEquals(1, log.cameraResults(s.id).size)
        assertEquals(1, log.history.first().size)
    }

    @Test fun cameraResultsGoWithExportAndDeleteWithTheirSet() = runBlocking {
        val (session, result) = CameraLog.standaloneSession("u-2", "Plank", "plank", CameraSet(0, 0, holdSec = 41), t0, t0 + 50_000)
        val id = log.save(session, listOf(result))
        val export = log.exportFile(null, t0)
        assertEquals(1, export.cameraResults.size)
        assertEquals("u-2", export.cameraResults[0].sessionUid)
        val setId = log.session(id).first()!!.sets.single().id
        log.deleteSet(setId)
        assertTrue(log.cameraResults(setId).isEmpty())
    }

    private fun vm(launch: PlayerLaunch): PlayerViewModel {
        val deps = PlayerDeps(
            TestData.repo, log, settings = { settings }, updateSettings = { f -> settings = f(settings) },
            alerts = object : RestAlerts {
                override fun restStarted(info: RestInfo) = Unit
                override fun restEnded() = Unit
            },
            clock = { now }, zone = ZoneOffset.UTC, autoTick = false,
        )
        return PlayerViewModel(SavedStateHandle(), launch, deps, autoLoad = false).also { runBlocking { it.load() } }
    }

    @Test fun aSetFromThePlayerIsSavedWithTheWorkout() = runBlocking {
        val vm = vm(PlayerLaunch.Single("squat"))
        // The coach hands the set back as JSON through the back stack.
        val back = CameraSetCodec.decode(CameraSetCodec.encode(set))!!
        assertEquals(set, back)
        now += 60_000
        vm.logCameraSet(back)
        val d = vm.state.value!!.sets.single()
        assertEquals(8, d.reps)
        assertEquals(SetSource.CAMERA, d.source)
        now += 10_000
        val id = vm.save(feel = null)!!
        val saved = log.session(id).first()!!
        val s = saved.sets.single()
        assertEquals(SetSource.CAMERA, s.source)
        val r = log.cameraResults(s.id).single()
        assertEquals(8, r.reps)
        assertEquals(2, r.flaggedReps)
        assertEquals("squat", r.exerciseId)
    }

    @Test fun aBrokenHandBackIsIgnored() {
        assertNull(CameraSetCodec.decode("{not json"))
        assertNull(CameraSetCodec.decode(null))
    }
}
