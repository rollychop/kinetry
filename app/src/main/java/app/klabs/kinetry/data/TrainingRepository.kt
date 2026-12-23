package app.klabs.kinetry.data

import androidx.room.withTransaction
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.log.ActivePlanData
import app.klabs.kinetry.core.log.CameraResultData
import app.klabs.kinetry.core.log.CustomPlanData
import app.klabs.kinetry.core.log.CustomPlans
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.Importer
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.data.db.CameraResultEntity
import app.klabs.kinetry.data.db.CustomPlanEntity
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.data.db.LoggedSetEntity
import app.klabs.kinetry.data.db.SessionWithSets
import app.klabs.kinetry.data.db.WorkoutSessionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** How an import is applied. */
enum class ImportMode { MERGE, REPLACE }

/**
 * What an import added. [activePlan] is the file's active plan with its id as it is here now (a custom
 * plan may get a new id), or null when the file has none or its custom plan didn't come with it.
 */
data class ImportOutcome(
    val sessions: Int,
    val skipped: Int,
    val plans: Int,
    val activePlan: ActivePlanData? = null,
    /** The file's diet section: what it added, or that it failed (diet data unchanged); null when the file had none. */
    val diet: DietImported? = null,
)

/** What a file's diet section did. [ok] false: it couldn't be read or the import failed, and nothing was changed. */
data class DietImported(val ok: Boolean, val entries: Int = 0, val weighIns: Int = 0, val measurements: Int = 0, val skipped: Int = 0)

/**
 * The training log: sessions and their sets, custom plans and the draft of a workout in progress.
 * Everything is read as Flows of core's plain types ([LogSession], [CustomPlanData]).
 *
 * @param drafts where the workout in progress is kept (a file outside backup in the app).
 * @param dayName a custom plan's day label by position, in the app's language (0 = "Day A").
 */
class TrainingRepository(
    private val db: KinetryDatabase,
    private val drafts: DraftStore = RoomDraftStore(db),
    private val dayName: (Int) -> String = CustomPlans::englishDayName,
    /** The motion replay files, deleted with their sets (after the transaction). */
    private val replays: ReplayFiles = ReplayFiles.None,
) {
    private val sessions = db.sessions()
    private val plans = db.plans()
    private val cameras = db.cameraResults()
    private val json = Json { ignoreUnknownKeys = true }
    private val daysSerializer = ListSerializer(ProgramDay.serializer())

    /**
     * Every saved session with at least one set, newest first. Mapped off the main thread. A session
     * whose sets were all deleted stays out of the history (its detail page still opens it).
     */
    val history: Flow<List<LogSession>> = sessions.all()
        .map { list -> list.mapNotNull { s -> s.takeIf { it.sets.isNotEmpty() }?.let(::toLog) } }
        .flowOn(Dispatchers.Default)

    /** Every camera coach set with its session's start, for Progress → Camera form. Mapped off the main thread. */
    val cameraForm: Flow<List<app.klabs.kinetry.core.log.CameraFormRow>> = cameras.formRows().map { list ->
        list.map { app.klabs.kinetry.core.log.CameraFormRow(it.sessionUid, it.startedAt, it.exerciseId, it.reps, it.flaggedReps) }
    }.flowOn(Dispatchers.Default)

    fun session(id: Long): Flow<LogSession?> = sessions.byId(id).map { it?.let(::toLog) }

    suspend fun historyNow(): List<LogSession> = sessions.allNow().map(::toLog)

    /**
     * Saves a finished session with its sets; returns its id. Saving a session whose uid is already here
     * (a second tap on Save, a retry after an error) returns that session's id and adds nothing.
     */
    suspend fun save(session: LogSession): Long = save(session, emptyList())

    /**
     * Saves [session] with the camera coach's results for some of its sets ([CameraResultData.order] and
     * [CameraResultData.setIndex] name the set; [CameraResultData.sessionUid] is ignored). Like [save],
     * a session already here is not saved again, results included; but sets it has that the saved copy
     * lacks (a saved workout whose draft lingered, resumed and saved again) are added, so none is dropped.
     */
    suspend fun save(session: LogSession, cameraResults: List<CameraResultData>): Long = db.withTransaction {
        val existing = sessions.idOf(session.uid) ?: return@withTransaction insert(session).also { id -> insertCameraResults(id, cameraResults) }
        val have = sessions.setsOf(existing).map { setKey(it.exerciseId, it.completedAt) }.toHashSet()
        val missing = session.sets.filter { setKey(it.exerciseId, it.completedAt) !in have }
        if (missing.isNotEmpty()) {
            val taken = sessions.setsOf(existing).map { it.position to it.setIndex }.toHashSet()
            // A new set keeps its place when it is free; otherwise it goes after its exercise's last set.
            val placed = missing.map { m ->
                var idx = m.setIndex
                while ((m.order to idx) in taken) idx++
                taken += m.order to idx
                m to idx
            }
            sessions.insertSets(placed.map { (m, idx) -> toEntity(m.copy(id = 0, setIndex = idx), existing) })
            val moved = placed.associate { (m, idx) -> (m.order to m.setIndex) to idx }
            insertCameraResults(existing, cameraResults.mapNotNull { c -> moved[c.order to c.setIndex]?.let { c.copy(setIndex = it) } })
            session.endedAt?.let { sessions.extendEnd(existing, it) }
        }
        existing
    }

    private fun setKey(exerciseId: String, completedAt: Long) = "$exerciseId@$completedAt"

    private suspend fun insertCameraResults(sessionId: Long, results: List<CameraResultData>) {
        if (results.isEmpty()) return
        val setIds = sessions.setsOf(sessionId).associate { (it.position to it.setIndex) to it.id }
        cameras.insertAll(
            results.mapNotNull { c ->
                setIds[c.order to c.setIndex]?.let { setId ->
                    CameraResultEntity(
                        setId = setId, exerciseId = c.exerciseId, reps = c.reps, flaggedReps = c.flaggedReps,
                        topCue = c.topCue, angleTraceJson = c.angleTraceJson, recordingId = c.recordingId,
                    )
                }
            },
        )
    }

    /** The camera results of a set (empty for a set logged by hand). */
    suspend fun cameraResults(setId: Long): List<CameraResultData> = cameras.forSet(setId).map {
        CameraResultData("", 0, 0, it.exerciseId, it.reps, it.flaggedReps, it.topCue, it.angleTraceJson, it.recordingId)
    }

    // ---- motion replays ----

    /** Every replay id a set refers to. */
    suspend fun recordingIds(): Set<String> = cameras.recordingIds().toSet()

    /** The replays of session [sessionId]'s sets, by set id. */
    suspend fun recordingsForSession(sessionId: Long): Map<Long, String> =
        cameras.recordingsForSession(sessionId).associate { it.setId to it.recordingId }

    /** Sets forget these replays (their files were deleted). */
    suspend fun clearRecordingIds(ids: Collection<String>) {
        if (ids.isNotEmpty()) ids.chunked(500).forEach { cameras.clearRecordingIds(it) }
    }

    /** Deletes every motion replay; the sets and their counts stay. */
    suspend fun deleteAllReplays() {
        cameras.clearAllRecordingIds()
        files { replays.deleteAll() }
    }

    /** Replay file work, off the caller's thread (callers may be on Main). */
    private suspend fun files(block: () -> Unit) = withContext(Dispatchers.IO) { block() }

    private suspend fun insert(session: LogSession): Long {
        val id = sessions.insert(
            WorkoutSessionEntity(
                uid = session.uid, startedAt = session.startedAt, endedAt = session.endedAt, planId = session.planId,
                planDay = session.planDay, title = session.title, feel = session.feel, notes = session.notes,
            ),
        )
        sessions.insertSets(session.sets.map { toEntity(it.copy(id = 0), id) })
        return id
    }

    suspend fun updateSession(session: LogSession) {
        sessions.update(
            WorkoutSessionEntity(
                session.id, session.uid, session.startedAt, session.endedAt, session.planId, session.planDay,
                session.title, session.feel, session.notes,
            ),
        )
    }

    /** Deletes a session with its sets, camera results and motion replays. */
    suspend fun deleteSession(id: Long) {
        val ids = db.withTransaction {
            val r = cameras.recordingsForSession(id).map { it.recordingId }
            sessions.delete(id)
            r
        }
        files { replays.delete(ids) }
    }

    /** Changes a set in place (an UPDATE, so its camera results stay). */
    suspend fun updateSet(sessionId: Long, set: LogSet) = sessions.updateSet(toEntity(set, sessionId))

    /** Deletes a set; the later sets of the same exercise in its session move up to close the gap. */
    suspend fun deleteSet(id: Long) {
        // Its replay goes at once: Undo (restoreSet) brings the set back, not its camera result.
        val ids = db.withTransaction {
            val set = sessions.set(id) ?: return@withTransaction emptyList()
            val r = cameras.recordingIdsForSet(id)
            sessions.deleteSet(id)
            sessions.closeGap(set.sessionId, set.position, set.setIndex)
            r
        }
        files { replays.delete(ids) }
    }

    /** Puts a deleted set back with its old id and place (undo); the sets after it move down again. */
    suspend fun restoreSet(sessionId: Long, set: LogSet) = db.withTransaction {
        if (sessions.set(set.id) == null) sessions.openGap(sessionId, set.order, set.setIndex)
        sessions.upsertSet(toEntity(set, sessionId))
    }

    // ---- custom plans ----

    /** Custom plans, their days labelled in the app's language. */
    val customPlans: Flow<List<CustomPlanData>> = plans.all().map { list -> list.map { toPlan(it, labelled = true) } }

    /** Saves a plan (new when its id is 0). Day names are labels, not data, so they are stored blank. */
    suspend fun saveCustomPlan(plan: CustomPlanData, now: Long): Long {
        val created = if (plan.createdAt > 0) plan.createdAt else now
        val days = plan.days.map { it.copy(name = "") }
        return plans.upsert(CustomPlanEntity(plan.id, plan.name.trim(), plan.weeks, json.encodeToString(daysSerializer, days), created, now))
    }

    suspend fun deleteCustomPlan(id: Long) = plans.delete(id)

    // ---- the workout in progress ----

    val draft: Flow<String?> get() = drafts.draft

    suspend fun draftNow(): String? = drafts.get()

    suspend fun saveDraft(stateJson: String, now: Long) = drafts.put(stateJson, now)

    suspend fun clearDraft() = drafts.clear()

    // ---- export, import, delete ----

    /** The whole log as an export: sessions, custom plans (with their ids, for links), camera results. */
    suspend fun exportFile(activePlan: ActivePlanData?, now: Long): ExportFile = db.withTransaction {
        ExportFile(
            exportedAt = now,
            sessions = historyNow().map { it.copy(id = 0, sets = it.sets.map { s -> s.copy(id = 0) }) },
            customPlans = plans.allNow().map { toPlan(it, labelled = false) },
            activePlan = activePlan,
            cameraResults = cameras.allForExport().map {
                CameraResultData(it.sessionUid, it.position, it.setIndex, it.exerciseId, it.reps, it.flaggedReps, it.topCue, it.angleTraceJson)
            },
        )
    }

    /**
     * Adds [file] to the log. Merge keeps everything here and adds sessions and plans that are new;
     * Replace deletes the log first (the workout in progress stays). Runs in one transaction: a failure
     * changes nothing.
     *
     * A custom plan keeps its id from the file when that id is free here, else gets a new one; sessions'
     * plan links and the active plan follow it. A link to a custom plan that isn't in the file (or one
     * from an older export, which had no plan ids) is dropped rather than left pointing at another plan.
     */
    suspend fun import(file: ExportFile, mode: ImportMode, now: Long): ImportOutcome {
        val removed = ArrayList<String>()
        val out = importInTransaction(file, mode, now, removed)
        // Replace dropped every set: their replays go too, once the import has committed.
        files { replays.delete(removed) }
        return out
    }

    private suspend fun importInTransaction(file: ExportFile, mode: ImportMode, now: Long, removed: MutableList<String>): ImportOutcome = db.withTransaction {
        removed.clear()
        if (mode == ImportMode.REPLACE) {
            removed += cameras.recordingIds()
            sessions.deleteAll()
            plans.deleteAll()
        }
        val uids = sessions.uids().toSet()
        val here = plans.allNow().associate { it.name to it.id }
        val merge = Importer.merge(file, uids, here)
        val taken = plans.ids().toHashSet()
        val newId = HashMap<Long, Long>()
        for (p in merge.customPlans) {
            val keep = p.id > 0 && p.id !in taken
            val id = saveCustomPlan(p.copy(id = if (keep) p.id else 0), now)
            taken += id
            if (p.id > 0) newId[p.id] = id
        }
        merge.samePlan.forEach { (fileId, hereId) -> newId[fileId] = hereId }
        merge.duplicateOf.forEach { (fileId, earlier) -> newId[earlier]?.let { newId[fileId] = it } }
        fun link(planId: String?): String? {
            val old = planId?.let(CustomPlans::idOf) ?: return planId
            return newId[old]?.let(CustomPlans::programId)
        }
        val byUid = file.cameraResults.groupBy { it.sessionUid }
        for (s in merge.sessions) {
            val id = insert(s.copy(planId = link(s.planId), planDay = if (link(s.planId) == null && s.planId != null) null else s.planDay))
            val results = byUid[s.uid] ?: continue
            val setIds = sessions.setsOf(id).associate { (it.position to it.setIndex) to it.id }
            cameras.insertAll(
                results.mapNotNull { c ->
                    setIds[c.order to c.setIndex]?.let { setId ->
                        CameraResultEntity(setId = setId, exerciseId = c.exerciseId, reps = c.reps, flaggedReps = c.flaggedReps, topCue = c.topCue, angleTraceJson = c.angleTraceJson)
                    }
                },
            )
        }
        val active = file.activePlan?.let { ap -> if (CustomPlans.idOf(ap.programId) == null) ap else link(ap.programId)?.let { ap.copy(programId = it) } }
        ImportOutcome(merge.sessions.size, merge.skipped, merge.customPlans.size, active)
    }

    /** Ids of the custom plans here, as programIds ("custom-3"). */
    suspend fun customProgramIds(): Set<String> = plans.ids().map(CustomPlans::programId).toSet()

    /** Deletes every session, set, camera result, motion replay, custom plan and the draft. */
    suspend fun deleteAll() {
        db.withTransaction {
            sessions.deleteAll()
            plans.deleteAll()
        }
        drafts.clear()
        files { replays.deleteAll() }
    }

    // ---- mapping ----

    private fun toLog(s: SessionWithSets): LogSession = LogSession(
        id = s.session.id, uid = s.session.uid, startedAt = s.session.startedAt, endedAt = s.session.endedAt,
        planId = s.session.planId, planDay = s.session.planDay, title = s.session.title, feel = s.session.feel,
        notes = s.session.notes,
        sets = s.sets.sortedWith(compareBy({ it.position }, { it.setIndex })).map { e ->
            LogSet(
                id = e.id, exerciseId = e.exerciseId, order = e.position, setIndex = e.setIndex, weightKg = e.weightKg,
                reps = e.reps, holdSec = e.holdSec, durationSec = e.durationSec, rpe = e.rpe, completedAt = e.completedAt,
                source = e.source,
            )
        },
    )

    private fun toEntity(s: LogSet, sessionId: Long) = LoggedSetEntity(
        id = s.id, sessionId = sessionId, exerciseId = s.exerciseId, position = s.order, setIndex = s.setIndex,
        weightKg = s.weightKg, reps = s.reps, holdSec = s.holdSec, durationSec = s.durationSec, rpe = s.rpe,
        completedAt = s.completedAt, source = s.source,
    )

    /** A plan row; [labelled] names its days by position in the app's language, else leaves them blank. */
    private fun toPlan(e: CustomPlanEntity, labelled: Boolean): CustomPlanData = CustomPlanData(
        id = e.id, name = e.name, weeks = e.weeks,
        days = runCatching { json.decodeFromString(daysSerializer, e.daysJson) }.getOrDefault(emptyList())
            .mapIndexed { i, d -> d.copy(name = if (labelled) dayName(i) else "") },
        createdAt = e.createdAt,
    )
}
