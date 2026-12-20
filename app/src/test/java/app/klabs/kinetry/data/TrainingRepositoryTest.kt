package app.klabs.kinetry.data

import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.log.CustomPlanData
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.Exporter
import app.klabs.kinetry.core.log.ImportResult
import app.klabs.kinetry.core.log.Importer
import app.klabs.kinetry.data.db.CameraResultEntity
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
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

/** The Room log through the repository: in memory, under Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrainingRepositoryTest {
    private lateinit var db: KinetryDatabase
    private lateinit var repo: TrainingRepository

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        repo = TrainingRepository(db)
    }

    @After fun close() = db.close()

    private val sessions = TestData.history.map { s -> s.copy(id = 0, sets = s.sets.map { it.copy(id = 0) }) }

    @Test fun savesAndReadsSessionsNewestFirst() = runBlocking {
        sessions.forEach { repo.save(it) }
        val h = repo.history.first()
        assertEquals(sessions.size, h.size)
        assertTrue(h.zipWithNext().all { (a, b) -> a.startedAt >= b.startedAt })
        val newest = sessions.maxBy { it.startedAt }
        val read = h.first()
        assertEquals(newest.uid, read.uid)
        assertEquals(newest.sets.map { it.copy(id = 0) }, read.sets.map { it.copy(id = 0) })
        assertEquals(newest.planId, read.planId)
        assertEquals(newest.feel, read.feel)
    }

    @Test fun editsDeletesAndRestoresSets() = runBlocking {
        val id = repo.save(sessions.first())
        val s = repo.session(id).first()!!
        val set = s.sets.first()
        repo.updateSet(id, set.copy(weightKg = 99.0, reps = 3))
        assertEquals(99.0, repo.session(id).first()!!.sets.first { it.id == set.id }.weightKg!!, 0.0)
        repo.deleteSet(set.id)
        assertEquals(s.sets.size - 1, repo.session(id).first()!!.sets.size)
        repo.restoreSet(id, set)
        assertEquals(s.sets.map { it.id }.toSet(), repo.session(id).first()!!.sets.map { it.id }.toSet())
    }

    @Test fun deletingASessionTakesItsSetsAndCameraResults() = runBlocking {
        val id = repo.save(sessions.first())
        val setId = repo.session(id).first()!!.sets.first().id
        db.cameraResults().insert(CameraResultEntity(setId = setId, exerciseId = "back_squat", reps = 5, flaggedReps = 1, topCue = "Go lower", angleTraceJson = "[]"))
        assertEquals(1, db.cameraResults().forSet(setId).size)
        repo.deleteSession(id)
        assertNull(repo.session(id).first())
        assertEquals(0, db.sessions().setCount())
        assertEquals(0, db.cameraResults().forSet(setId).size)
    }

    @Test fun customPlansAndDraft() = runBlocking {
        val plan = CustomPlanData(
            name = "Mornings", weeks = 4,
            days = listOf(ProgramDay("Day A", items = listOf(ProgramItem("squat", 3, reps = "10", restSec = 60), ProgramItem("tree_pose", 1, holdSec = 30, perSide = true, restSec = 0)))),
        )
        val id = repo.saveCustomPlan(plan, now = 1000)
        val read = repo.customPlans.first().single()
        assertEquals(id, read.id)
        assertEquals(plan.days, read.days)
        assertEquals(1000L, read.createdAt)
        repo.saveCustomPlan(read.copy(name = "Early mornings"), now = 2000)
        assertEquals("Early mornings", repo.customPlans.first().single().name)
        repo.deleteCustomPlan(id)
        assertTrue(repo.customPlans.first().isEmpty())

        assertNull(repo.draftNow())
        repo.saveDraft("{\"a\":1}", 5)
        assertEquals("{\"a\":1}", repo.draft.first())
        repo.saveDraft("{\"a\":2}", 6)
        assertEquals("{\"a\":2}", repo.draftNow())
        repo.clearDraft()
        assertNull(repo.draftNow())
    }

    @Test fun exportImportRoundTrip() = runBlocking {
        sessions.forEach { repo.save(it) }
        repo.saveCustomPlan(CustomPlanData(name = "Mine", days = listOf(ProgramDay("Day A", items = listOf(ProgramItem("squat", 3, reps = "8", restSec = 60))))), 10)
        val text = Exporter.toJson(repo.exportFile(null, now = 42))
        val parsed = Importer.parse(text) as ImportResult.Ok

        // Into an empty log: everything comes back.
        val other = TrainingRepository(KinetryDatabase.inMemory(RuntimeEnvironment.getApplication()))
        val out = other.import(parsed.file, ImportMode.MERGE, now = 50)
        assertEquals(sessions.size, out.sessions)
        assertEquals(1, out.plans)
        fun norm(list: List<app.klabs.kinetry.core.log.LogSession>) = list.map { s -> s.copy(id = 0, sets = s.sets.map { it.copy(id = 0) }) }.sortedBy { it.uid }
        assertEquals(norm(repo.historyNow()), norm(other.historyNow()))

        // Merging the same file again adds nothing.
        val again = other.import(parsed.file, ImportMode.MERGE, now = 60)
        assertEquals(0, again.sessions)
        assertEquals(sessions.size, again.skipped)
        assertEquals(sessions.size, other.historyNow().size)

        // Replace with a file holding one session leaves just that one.
        val one = ExportFile(exportedAt = 1, sessions = listOf(parsed.file.sessions.first()))
        val replaced = other.import(one, ImportMode.REPLACE, now = 70)
        assertEquals(1, replaced.sessions)
        assertEquals(1, other.historyNow().size)
        assertTrue(other.customPlans.first().isEmpty())
    }

    @Test fun deleteAllEmptiesTheLog() = runBlocking {
        sessions.forEach { repo.save(it) }
        repo.saveDraft("{}", 1)
        repo.deleteAll()
        assertTrue(repo.historyNow().isEmpty())
        assertNull(repo.draftNow())
        assertEquals(0, db.sessions().setCount())
    }
}
