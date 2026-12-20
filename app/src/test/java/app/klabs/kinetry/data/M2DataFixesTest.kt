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
import app.klabs.kinetry.data.db.CameraResultEntity
import app.klabs.kinetry.data.db.KinetryDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** The M2 review's data fixes: idempotent save, set renumbering, camera results, plan links, drafts, clocks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class M2DataFixesTest {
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

    private fun fresh(): Pair<KinetryDatabase, TrainingRepository> {
        val d = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication()).also { others += it }
        return d to TrainingRepository(d)
    }

    private fun at(day: Int) = LocalDate.of(2026, 12, day).atTime(7, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun squat(uid: String, day: Int, planId: String? = null) = LogSession(
        uid = uid, startedAt = at(day), endedAt = at(day) + 2_400_000L, title = "Lower", planId = planId, planDay = planId?.let { 0 },
        sets = List(3) { LogSet(exerciseId = "back_squat", order = 0, setIndex = it, weightKg = 60.0, reps = 5, completedAt = at(day) + (it + 1) * 60_000L) },
    )

    private val day = ProgramDay("Day A", items = listOf(ProgramItem("back_squat", 3, reps = "5", restSec = 120)))

    @Test fun savingTheSameUidTwiceKeepsOneSession() = runBlocking {
        val a = repo.save(squat("same", 1))
        val b = repo.save(squat("same", 1))
        assertEquals(a, b)
        assertEquals(1, repo.historyNow().size)
        assertEquals(3, db.sessions().setCount())
    }

    @Test fun deletingASetRenumbersTheRestAndUndoPutsItBack() = runBlocking {
        val id = repo.save(squat("a", 1))
        val sets = repo.session(id).first()!!.sets
        db.cameraResults().insert(CameraResultEntity(setId = sets[2].id, exerciseId = "back_squat", reps = 5, flaggedReps = 0, topCue = null, angleTraceJson = "[]"))
        repo.deleteSet(sets[1].id)
        assertEquals(listOf(0, 1), repo.session(id).first()!!.sets.map { it.setIndex })
        repo.restoreSet(id, sets[1])
        assertEquals(listOf(0, 1, 2), repo.session(id).first()!!.sets.map { it.setIndex })
        assertEquals(listOf(sets[0].id, sets[1].id, sets[2].id), repo.session(id).first()!!.sets.map { it.id })
        // Editing a set is an update: its camera result stays.
        repo.updateSet(id, repo.session(id).first()!!.sets[2].copy(weightKg = 62.5))
        assertEquals(1, db.cameraResults().forSet(sets[2].id).size)
        // Restoring a set that is still there changes it in place, never deletes it first.
        repo.restoreSet(id, repo.session(id).first()!!.sets[2])
        assertEquals(1, db.cameraResults().forSet(sets[2].id).size)
    }

    @Test fun aSessionWithNoSetsLeftLeavesTheHistory() = runBlocking {
        val id = repo.save(squat("a", 1))
        repo.save(squat("b", 2))
        repo.session(id).first()!!.sets.forEach { repo.deleteSet(it.id) }
        assertEquals(listOf("b"), repo.history.first().map { it.uid })
        assertTrue(repo.session(id).first()!!.sets.isEmpty())
    }

    @Test fun cameraResultsGoOutAndComeBackWithTheirSets() = runBlocking {
        val id = repo.save(squat("cam", 1))
        val set = repo.session(id).first()!!.sets[1]
        db.cameraResults().insert(CameraResultEntity(setId = set.id, exerciseId = "back_squat", reps = 5, flaggedReps = 2, topCue = "Knees out", angleTraceJson = "[[90,170]]"))
        val text = Exporter.toJson(repo.exportFile(null, now = 9))
        val file = (Importer.parse(text) as ImportResult.Ok).file
        assertEquals(1, file.cameraResults.size)
        val (d2, other) = fresh()
        other.import(file, ImportMode.REPLACE, now = 10)
        val back = other.historyNow().single().sets.first { it.setIndex == 1 }
        val res = d2.cameraResults().forSet(back.id).single()
        assertEquals(2, res.flaggedReps)
        assertEquals("Knees out", res.topCue)
        assertEquals(text, Exporter.toJson(other.exportFile(null, now = 9)))
    }

    @Test fun mergeIntoAPhoneWithOtherPlansRemapsSessionsAndTheActivePlan() = runBlocking {
        val mine = repo.saveCustomPlan(CustomPlanData(name = "Mine", days = listOf(day)), 1)
        repo.save(squat("p1", 1, planId = CustomPlans.programId(mine)))
        val file = (Importer.parse(Exporter.toJson(repo.exportFile(ActivePlanData(CustomPlans.programId(mine), 20_000, 0b0101), now = 9))) as ImportResult.Ok).file
        // The other phone already has a different plan with the same id.
        val (_, other) = fresh()
        val theirs = other.saveCustomPlan(CustomPlanData(name = "Theirs", days = listOf(day)), 1)
        assertEquals(mine, theirs)
        val out = other.import(file, ImportMode.MERGE, now = 10)
        val plans = other.customPlans.first().associateBy { it.id }
        val linked = CustomPlans.idOf(other.historyNow().single().planId!!)!!
        assertEquals("Mine", plans.getValue(linked).name)
        assertEquals("Mine", plans.getValue(CustomPlans.idOf(out.activePlan!!.programId)!!).name)
        // Merging again finds the plan by name: no copy, and the link still resolves.
        val again = other.import(file, ImportMode.MERGE, now = 11)
        assertEquals(0, again.plans)
        assertEquals("Mine", plans.getValue(CustomPlans.idOf(again.activePlan!!.programId)!!).name)
    }

    @Test fun aLinkToACustomPlanThatDidNotComeAlongIsDropped() = runBlocking {
        val file = ExportFile(exportedAt = 1, sessions = listOf(squat("x", 1, planId = "custom-77")), activePlan = ActivePlanData("custom-77", 20_000, 1))
        val out = repo.import(file, ImportMode.MERGE, now = 2)
        assertNull(repo.historyNow().single().planId)
        assertNull(out.activePlan)
    }

    @Test fun dayNamesAreStoredBlankAndShownInTheAppLanguage() = runBlocking {
        val hindi = TrainingRepository(db, dayName = { "दिन " + CustomPlans.dayLetter(it) })
        hindi.saveCustomPlan(CustomPlanData(name = "P", days = listOf(day, day)), 1)
        assertEquals(listOf("दिन A", "दिन B"), hindi.customPlans.first().single().days.map { it.name })
        assertEquals(listOf("Day A", "Day B"), repo.customPlans.first().single().days.map { it.name })
        assertEquals(listOf("", ""), repo.exportFile(null, 1).customPlans.single().days.map { it.name })
    }

    @Test fun activePlanAfterImportFollowsTheFileAndDropsWhatIsGone() {
        val builtIn = setOf("beginner_yoga_4wk")
        val exists = { id: String -> id in builtIn || id == "custom-3" }
        val gone = ActivePlan("custom-9", LocalDate.of(2026, 1, 5), 1)
        val yoga = ActivePlanData("beginner_yoga_4wk", 20_000, 0b101)
        // Replace: the file's plan; a custom one that went away is cleared.
        assertEquals("beginner_yoga_4wk", LogTransfer.activePlanAfterImport(gone, yoga, ImportMode.REPLACE, exists)?.programId)
        assertNull(LogTransfer.activePlanAfterImport(gone, null, ImportMode.REPLACE, exists))
        // Merge keeps a plan that is still here.
        val kept = ActivePlan("custom-3", LocalDate.of(2026, 1, 5), 1)
        assertEquals(kept, LogTransfer.activePlanAfterImport(kept, yoga, ImportMode.MERGE, exists))
        // A file's plan that isn't here is never set.
        assertNull(LogTransfer.activePlanAfterImport(null, ActivePlanData("custom-8", 1, 1), ImportMode.REPLACE, exists))
    }

    @Test fun exportStreamsTheSameJsonAndCsv() = runBlocking {
        repo.save(squat("a", 1))
        val t = LogTransfer(repo, { }, isBuiltIn = { true })
        val json = ByteArrayOutputStream().also { t.writeJson(it, null, 5) }.toString("UTF-8")
        assertEquals(Exporter.toJson(repo.exportFile(null, 5)), json)
        val csv = ByteArrayOutputStream().also { t.writeCsv(it) { n -> n } }.toString("UTF-8")
        assertEquals(Exporter.toCsv(repo.historyNow()) { it }, csv)
        // Reading caps the size and skips a byte-order mark.
        assertTrue(LogTransfer.read(("\uFEFF" + json).byteInputStream()) is ImportResult.Ok)
        assertTrue(LogTransfer.read(json.byteInputStream(), maxBytes = 10) is ImportResult.Failed)
    }

    @Test fun importAndDeleteAllRunToTheEndAndFixTheActivePlan() = runBlocking {
        var settings = AppSettings(activePlan = ActivePlan("custom-5", LocalDate.of(2026, 1, 5), 1))
        val t = LogTransfer(repo, { f -> settings = f(settings) }, isBuiltIn = { it == "beginner_yoga_4wk" })
        t.import(ExportFile(exportedAt = 1, sessions = listOf(squat("z", 2))), ImportMode.REPLACE)
        assertNull(settings.activePlan)
        settings = settings.copy(activePlan = ActivePlan("beginner_yoga_4wk", LocalDate.of(2026, 1, 5), 1))
        t.deleteAll()
        assertEquals("beginner_yoga_4wk", settings.activePlan?.programId)
        assertTrue(repo.historyNow().isEmpty())
    }

    // ---- the draft outside backup ----

    @Test fun fileDraftWritesReadsClearsAndTakesOverAnOldTableDraft() = runBlocking {
        val dir = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "test-draft").apply { deleteRecursively(); mkdirs() }
        val legacy = RoomDraftStore(db)
        legacy.put("{\"old\":1}", 1)
        val store = FileDraftStore(File(dir, "d.json"), legacy)
        assertEquals("{\"old\":1}", store.get())
        assertNull(legacy.get())
        store.put("{\"a\":2}", 2)
        assertEquals("{\"a\":2}", store.draft.first())
        assertEquals("{\"a\":2}", FileDraftStore(File(dir, "d.json")).get())
        store.clear()
        assertNull(store.get())
        assertFalse(File(dir, "d.json").exists())
        // Delete all clears it too.
        val withFile = TrainingRepository(db, drafts = store)
        withFile.saveDraft("{\"b\":3}", 3)
        withFile.deleteAll()
        assertNull(withFile.draftNow())
    }

    // ---- clocks ----

    @Test fun monotonicClockIgnoresWallClockChanges() {
        var wall = 1_000_000L
        var elapsed = 50L
        val c = MonotonicClock({ wall }, { elapsed })
        assertEquals(1_000_000L, c())
        wall -= 3_600_000L
        elapsed += 10_000
        assertEquals(1_010_000L, c())
        // The chronometer gets the wall time of a point on this clock.
        assertEquals(wall + 90_000, c.toWall(c() + 90_000))
    }

    @Test fun nextDayIsJustAfterMidnightInTheZone() {
        val kolkata = ZoneId.of("Asia/Kolkata")
        val late = ZonedDateTime.of(2026, 12, 20, 23, 59, 0, 0, kolkata)
        assertEquals(61_000L, DateTicker.msUntilNextDay(late))
        val dst = ZonedDateTime.of(2026, 3, 7, 23, 0, 0, 0, ZoneId.of("America/Los_Angeles"))
        assertEquals(3_601_000L, DateTicker.msUntilNextDay(dst))
    }
}
