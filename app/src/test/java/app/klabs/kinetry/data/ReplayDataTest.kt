package app.klabs.kinetry.data

import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.Exporter
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.log.SetSource
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.camera.CameraSetCodec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Motion replay files and the log: links saved with sets (standalone and from a workout), files deleted with
 * their sets, Replace and Delete all, the sweep and the cap, and replays kept out of backup and the export.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReplayDataTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: KinetryDatabase
    private lateinit var store: ReplayStore
    private lateinit var log: TrainingRepository
    private var now = 1_766_400_000_000L

    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012d".format(n)

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        store = ReplayStore(tmp.newFolder("recordings")) { now }
        log = TrainingRepository(db, replays = store)
    }

    @After fun close() = db.close()

    private fun file(id: String, bytes: Int = 100, saved: Boolean = true): File =
        (if (saved) store.file(id) else store.partFile(id)).apply { writeBytes(ByteArray(bytes)); setLastModified(now) }

    /** A one-set camera session with replay [id]. */
    private suspend fun saveWith(id: String?, uid: String = "u-$id"): Long {
        val set = CameraSet(reps = 5, flaggedReps = 1, recordingId = id)
        val (s, r) = CameraLog.standaloneSession(uid, "Squat", "squat", set, now, now + 60_000)
        return log.save(s, listOf(r))
    }

    @Test fun aSavedSetLinksItsReplay() = runBlocking {
        val id = uuid(1)
        val sid = saveWith(id)
        assertEquals(setOf(id), log.recordingIds())
        val setId = log.session(sid).first()!!.sets.single().id
        assertEquals(mapOf(setId to id), log.recordingsForSession(sid))
        assertEquals(id, log.cameraResults(setId).single().recordingId)
    }

    @Test fun aWorkoutsCameraSetKeepsItsReplayThroughTheHandBackAndTheDraft() = runBlocking {
        // M2: the player builds camera results with CameraLog.result; the hand-back JSON carries the id.
        val id = uuid(2)
        val set = CameraSet(reps = 8, flaggedReps = 0, recordingId = id)
        val json = CameraSetCodec.encode(set, "squat")
        val back = CameraSetCodec.decodeFor(json, "squat")!!
        assertEquals(id, back.recordingId)
        assertEquals(setOf(id), ReplayStore.idsIn(json))
        val sets = listOf(LogSet(exerciseId = "squat", order = 0, setIndex = 0, reps = 8, completedAt = now, source = SetSource.CAMERA))
        val session = LogSession(uid = "w1", startedAt = now, endedAt = now + 1, title = "Workout", sets = sets)
        log.save(session, listOf(CameraLog.result("w1", 0, 0, "squat", back)))
        assertEquals(setOf(id), log.recordingIds())
    }

    @Test fun deletingASessionOrASetDeletesItsReplay() = runBlocking {
        val a = uuid(3); val b = uuid(4)
        file(a); file(b)
        val sa = saveWith(a)
        val sb = saveWith(b)
        log.deleteSession(sa)
        assertFalse(store.exists(a))
        val setB = log.historyNow().first { it.id == sb }.sets.single()
        log.deleteSet(setB.id)
        assertFalse(store.exists(b))
        assertTrue(log.recordingIds().isEmpty())
    }

    @Test fun replaceImportAndDeleteAllDeleteEveryReplay() = runBlocking {
        val a = uuid(5); val b = uuid(6)
        file(a); file(b)
        saveWith(a); saveWith(b)
        log.import(ExportFile(exportedAt = now, sessions = emptyList()), ImportMode.REPLACE, now)
        assertFalse(store.exists(a)); assertFalse(store.exists(b))
        val c = uuid(7)
        file(c); saveWith(c)
        log.deleteAll()
        assertFalse(store.exists(c))
        assertTrue(store.dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun deletingAllReplaysKeepsTheSets() = runBlocking {
        val a = uuid(8)
        file(a)
        saveWith(a)
        log.deleteAllReplays()
        assertFalse(store.exists(a))
        assertTrue(log.recordingIds().isEmpty())
        assertEquals(1, log.historyNow().size)
    }

    @Test fun theExportCarriesNoReplay() = runBlocking {
        saveWith(uuid(9))
        val file = log.exportFile(null, now)
        assertNull(file.cameraResults.single().recordingId)
        val text = Exporter.toJson(file)
        assertFalse(text.contains("recordingId"))
        assertEquals(ExportFile.SCHEMA, 1)
    }

    @Test fun sweepRemovesStalePartsAndOrphansButKeepsWhatIsReferenced() {
        val kept = uuid(10); val orphan = uuid(11); val young = uuid(12); val part = uuid(13); val freshPart = uuid(14)
        file(kept); file(orphan); file(young); file(part, saved = false); file(freshPart, saved = false)
        val hour = 60 * 60 * 1000L
        store.file(kept).setLastModified(now - 5 * hour)
        store.file(orphan).setLastModified(now - 5 * hour)
        store.file(young).setLastModified(now - 10 * 60 * 1000L)
        store.partFile(part).setLastModified(now - 25 * hour)
        store.partFile(freshPart).setLastModified(now - 23 * hour)
        val removed = store.sweep(setOf(kept))
        assertEquals(setOf(orphan, part), removed)
        assertTrue(store.exists(kept)); assertTrue(store.exists(young)); assertTrue(store.exists(freshPart))
    }

    @Test fun pruneKeepsTheNewestUnderTheCapAndTheSetsForgetTheRest() = runBlocking {
        val ids = (20 until 26).map(::uuid)
        ids.forEachIndexed { i, id -> file(id, bytes = 1000); store.file(id).setLastModified(now - (10 - i) * 1000L); saveWith(id) }
        val removed = store.prune(capBytes = 3500, keep = setOf(ids.first()))
        // The oldest go first, never the one kept.
        assertEquals(ids.subList(1, 4), removed)
        log.clearRecordingIds(removed)
        assertEquals((ids - removed.toSet()).toSet(), log.recordingIds())
        assertEquals(ReplayUsage(3, 3000), store.usage())
    }

    @Test fun commitAndOpenFindTheFileBeforeAndAfterSave() {
        val id = uuid(30)
        file(id, saved = false)
        assertEquals(store.partFile(id), store.open(id))
        assertTrue(store.commit(id))
        assertEquals(store.file(id), store.open(id))
        assertTrue("commit again is fine", store.commit(id))
        assertNull(store.open("../../etc/passwd"))
        assertFalse(ReplayStore.valid("../x"))
    }

    @Test fun replaysLiveOutsideBackup() {
        val app = RuntimeEnvironment.getApplication()
        val dir = AppContainer(app).replays.dir
        assertEquals(File(app.noBackupFilesDir, ReplayStore.DIR), dir)
        // The backup rules name what is backed up; none of them reaches no_backup/.
        for (name in listOf("backup_rules", "data_extraction_rules")) {
            val xml = File("src/main/res/xml/$name.xml").takeIf { it.exists() }?.readText() ?: continue
            val includes = xml.lines().filter { it.contains("<include") }
            assertTrue(includes.isNotEmpty())
            assertTrue("$name: $includes", includes.none { it.contains("recordings") || it.contains("no_backup") || it.contains("path=\".\" domain=\"file\"") })
            assertTrue(includes.none { it.contains("domain=\"file\" path=\".\"") || it.contains("domain=\"root\"") })
        }
    }
}
