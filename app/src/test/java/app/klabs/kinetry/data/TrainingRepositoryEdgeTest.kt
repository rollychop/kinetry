package app.klabs.kinetry.data

import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.log.ActivePlanData
import app.klabs.kinetry.core.log.CustomPlanData
import app.klabs.kinetry.core.log.CustomPlans
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.Exporter
import app.klabs.kinetry.core.log.ImportResult
import app.klabs.kinetry.core.log.Importer
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.log.Records
import app.klabs.kinetry.core.log.SetSource
import app.klabs.kinetry.core.training.PrType
import app.klabs.kinetry.data.db.CameraResultEntity
import app.klabs.kinetry.data.db.KinetryDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/** Tester's M2 cases for the Room log: cascades, edits after records, import modes and round trips. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrainingRepositoryEdgeTest {
    private lateinit var db: KinetryDatabase
    private lateinit var repo: TrainingRepository
    private val others = mutableListOf<KinetryDatabase>()

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        repo = TrainingRepository(db)
    }

    @After fun close() {
        db.close()
        others.forEach { it.close() }
    }

    private fun fresh(): TrainingRepository = TrainingRepository(KinetryDatabase.inMemory(RuntimeEnvironment.getApplication()).also { others += it })

    private fun at(day: Int, hour: Int = 7) = LocalDate.of(2026, 12, day).atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun squat(uid: String, day: Int, kg: Double, reps: Int = 5, title: String = "Lower", notes: String? = null, planId: String? = null) = LogSession(
        uid = uid, startedAt = at(day), endedAt = at(day) + 2_400_000L, title = title, notes = notes, planId = planId, planDay = planId?.let { 0 }, feel = 3,
        sets = List(3) { LogSet(exerciseId = "back_squat", order = 0, setIndex = it, weightKg = kg, reps = reps, rpe = 8.5, completedAt = at(day) + (it + 1) * 60_000L) },
    )

    private fun norm(list: List<LogSession>) = list.map { s -> s.copy(id = 0, sets = s.sets.map { it.copy(id = 0) }) }.sortedBy { it.uid }

    @Test fun deleteAllCascadesToSetsAndCameraResults() = runBlocking {
        val id = repo.save(squat("a", 1, 60.0))
        val setId = repo.session(id).first()!!.sets.first().id
        db.cameraResults().insert(CameraResultEntity(setId = setId, exerciseId = "back_squat", reps = 5, flaggedReps = 0, topCue = null, angleTraceJson = "[]"))
        repo.deleteAll()
        assertEquals(0, db.sessions().setCount())
        assertTrue(db.cameraResults().forSet(setId).isEmpty())
    }

    @Test fun deletingOneSetTakesItsCameraResultOnly() = runBlocking {
        val id = repo.save(squat("a", 1, 60.0))
        val sets = repo.session(id).first()!!.sets
        sets.forEach { db.cameraResults().insert(CameraResultEntity(setId = it.id, exerciseId = "back_squat", reps = 5, flaggedReps = 1, topCue = "Go lower", angleTraceJson = "[1,2]")) }
        repo.deleteSet(sets[1].id)
        assertTrue(db.cameraResults().forSet(sets[1].id).isEmpty())
        assertEquals(1, db.cameraResults().forSet(sets[0].id).size)
        assertEquals(2, repo.session(id).first()!!.sets.size)
    }

    @Test fun editingTheSessionKeepsItsSets() = runBlocking {
        val id = repo.save(squat("a", 1, 60.0))
        val s = repo.session(id).first()!!
        repo.updateSession(s.copy(notes = "Knees fine", feel = 5, title = "Legs"))
        val read = repo.session(id).first()!!
        assertEquals(3, read.sets.size)
        assertEquals("Knees fine", read.notes)
        assertEquals(5, read.feel)
    }

    @Test fun editingASetAfterItsRecordMovesTheRecord() = runBlocking {
        repo.save(squat("a", 1, 60.0))
        val id = repo.save(squat("b", 4, 70.0))
        assertTrue(Records.all(repo.historyNow(), ZoneOffset.UTC).any { it.type == PrType.BEST_E1RM })
        // The 70 kg was a typo: every set was 55.
        repo.session(id).first()!!.sets.forEach { repo.updateSet(id, it.copy(weightKg = 55.0)) }
        assertTrue(Records.all(repo.historyNow(), ZoneOffset.UTC).isEmpty())
        // Back up to 62.5: a record again, worth 62.5 kg.
        repo.session(id).first()!!.sets.forEach { repo.updateSet(id, it.copy(weightKg = 62.5)) }
        val heaviest = Records.all(repo.historyNow(), ZoneOffset.UTC).filter { it.exerciseId == "back_squat" }
        assertTrue(heaviest.isNotEmpty())
    }

    @Test fun mergeKeepsWhatIsHereForADuplicateUidAndAddsTheRest() = runBlocking {
        repo.save(squat("a", 1, 60.0, title = "Mine"))
        val file = ExportFile(exportedAt = 1, sessions = listOf(squat("a", 1, 99.0, title = "Theirs"), squat("b", 3, 65.0)))
        val parsed = Importer.parse(Exporter.toJson(file)) as ImportResult.Ok
        val out = repo.import(parsed.file, ImportMode.MERGE, now = 5)
        assertEquals(1, out.sessions)
        assertEquals(1, out.skipped)
        val h = repo.historyNow().associateBy { it.uid }
        assertEquals("Mine", h.getValue("a").title)
        assertEquals(60.0, h.getValue("a").sets.first().weightKg!!, 0.0)
        assertEquals(65.0, h.getValue("b").sets.first().weightKg!!, 0.0)
    }

    @Test fun replaceKeepsTheWorkoutInProgress() = runBlocking {
        repo.save(squat("a", 1, 60.0))
        repo.saveDraft("{\"draft\":true}", 1)
        repo.import(ExportFile(exportedAt = 1, sessions = listOf(squat("z", 2, 50.0))), ImportMode.REPLACE, now = 5)
        assertEquals(listOf("z"), repo.historyNow().map { it.uid })
        assertEquals("{\"draft\":true}", repo.draftNow())
    }

    @Test fun aFailedImportChangesNothing() = runBlocking {
        repo.save(squat("a", 1, 60.0))
        repo.saveCustomPlan(CustomPlanData(name = "Keep", days = listOf(ProgramDay("A", items = listOf(ProgramItem("squat", 3, reps = "10", restSec = 60))))), 1)
        val before = norm(repo.historyNow())
        // Two sessions with one uid (Importer.parse refuses this; here the repository is called directly):
        // the second insert breaks the unique index part-way through a Replace.
        val bad = ExportFile(exportedAt = 1, sessions = listOf(squat("x", 2, 50.0), squat("x", 3, 52.5)))
        try {
            repo.import(bad, ImportMode.REPLACE, now = 5)
            fail("expected the import to fail")
        } catch (_: Exception) {
        }
        assertEquals(before, norm(repo.historyNow()))
        assertEquals(listOf("Keep"), repo.customPlans.first().map { it.name })
    }

    @Test fun fullRoundTripKeepsNotesRpeCameraSourceAndHindi() = runBlocking {
        val hindi = squat("u-हिंदी", 2, 61.23496995, title = "सुबह, \"भारी\"", notes = "घुटने ठीक\nदूसरी पंक्ति")
        val camera = squat("cam", 3, 50.0).let { c -> c.copy(sets = c.sets.map { it.copy(source = SetSource.CAMERA) }) }
        val open = squat("open", 5, 40.0).copy(endedAt = null)
        listOf(hindi, camera, open).forEach { repo.save(it) }
        repo.saveCustomPlan(CustomPlanData(name = "योग · सुबह", weeks = 3, days = listOf(ProgramDay("दिन A", fromWeek = 1, toWeek = 2, items = listOf(ProgramItem("tree_pose", 1, holdSec = 30, holdSecMax = 60, perSide = true, restSec = 0))))), 7)
        val text = Exporter.toJson(repo.exportFile(ActivePlanData("beginner_yoga_4wk", 20_000, 0b0101), now = 42))
        val parsed = Importer.parse(text) as ImportResult.Ok
        val other = fresh()
        other.import(parsed.file, ImportMode.MERGE, now = 50)
        assertEquals(norm(repo.historyNow()), norm(other.historyNow()))
        assertEquals(repo.customPlans.first().map { it.copy(id = 0) }, other.customPlans.first().map { it.copy(id = 0) })
        // And again from the second phone: the same file.
        val again = Exporter.toJson(other.exportFile(ActivePlanData("beginner_yoga_4wk", 20_000, 0b0101), now = 42))
        assertEquals(text, again)
    }

    /**
     * Custom plans are exported with id 0 and get new ids on import, but sessions and the active plan
     * still say custom-<old id>: after a move to a new phone they point at nothing, or at another plan.
     */
    @Ignore("BUG: export/import loses the link from sessions and the active plan to custom plans (ids are reset, custom-N refs kept)")
    @Test fun customPlanLinksSurviveExportAndImport() = runBlocking {
        val scratch = repo.saveCustomPlan(CustomPlanData(name = "Scratch", days = listOf(ProgramDay("A", items = listOf(ProgramItem("squat", 1, reps = "5", restSec = 0))))), 1)
        repo.deleteCustomPlan(scratch)
        val id = repo.saveCustomPlan(CustomPlanData(name = "Mine", days = listOf(ProgramDay("A", items = listOf(ProgramItem("back_squat", 3, reps = "5", restSec = 120))))), 2)
        val programId = CustomPlans.programId(id)
        repo.save(squat("p1", 1, 60.0, planId = programId))
        val file = (Importer.parse(Exporter.toJson(repo.exportFile(ActivePlanData(programId, 20_000, 0b0101), now = 9))) as ImportResult.Ok).file
        val other = fresh()
        other.import(file, ImportMode.REPLACE, now = 10)
        val plans = other.customPlans.first().associateBy { it.id }
        val sessionPlan = CustomPlans.idOf(other.historyNow().single().planId!!)
        assertNotNull(sessionPlan)
        assertEquals("Mine", plans[sessionPlan]?.name)
        assertEquals("Mine", plans[CustomPlans.idOf(file.activePlan!!.programId)]?.name)
    }

    @Test fun mergingPlansByNameDoesNotDuplicate() = runBlocking {
        val day = ProgramDay("A", items = listOf(ProgramItem("squat", 3, reps = "10", restSec = 60)))
        repo.saveCustomPlan(CustomPlanData(name = "Mine", days = listOf(day)), 1)
        val file = ExportFile(exportedAt = 1, sessions = emptyList(), customPlans = listOf(CustomPlanData(name = "Mine", days = listOf(day)), CustomPlanData(name = "New", days = listOf(day))))
        val out = repo.import(file, ImportMode.MERGE, now = 2)
        assertEquals(1, out.plans)
        assertEquals(listOf("Mine", "New"), repo.customPlans.first().map { it.name })
    }

    @Test fun aBrokenPlanRowReadsAsNoDaysInsteadOfCrashing() = runBlocking {
        db.plans().upsert(app.klabs.kinetry.data.db.CustomPlanEntity(name = "Broken", weeks = 4, daysJson = "{not json", createdAt = 1, updatedAt = 1))
        val p = repo.customPlans.first().single()
        assertEquals("Broken", p.name)
        assertTrue(p.days.isEmpty())
    }

    @Test fun bigHistorySavesAndReadsInOrder() = runBlocking {
        val many = (1..300).map { i -> squat("s$i", 1, 40.0 + i % 50).copy(startedAt = at(1) + i * 3_600_000L, endedAt = at(1) + i * 3_600_000L + 1_000) }
        many.forEach { repo.save(it) }
        val h = repo.historyNow()
        assertEquals(300, h.size)
        assertEquals(900, db.sessions().setCount())
        assertEquals("s300", h.first().uid)
        assertTrue(h.zipWithNext().all { (a, b) -> a.startedAt > b.startedAt })
        assertTrue(h.all { s -> s.sets.map { it.setIndex } == listOf(0, 1, 2) })
    }
}
