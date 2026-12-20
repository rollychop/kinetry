package app.klabs.kinetry.data

import androidx.room.withTransaction
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.log.CustomPlanData
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.Importer
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.log.SetSource
import app.klabs.kinetry.data.db.CustomPlanEntity
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.data.db.LoggedSetEntity
import app.klabs.kinetry.data.db.SessionDraftEntity
import app.klabs.kinetry.data.db.SessionWithSets
import app.klabs.kinetry.data.db.WorkoutSessionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** How an import is applied. */
enum class ImportMode { MERGE, REPLACE }

/** What an import added. */
data class ImportOutcome(val sessions: Int, val skipped: Int, val plans: Int)

/**
 * The training log: sessions and their sets, custom plans and the draft of a workout in progress.
 * Everything is read as Flows of core's plain types ([LogSession], [CustomPlanData]).
 */
class TrainingRepository(private val db: KinetryDatabase) {
    private val sessions = db.sessions()
    private val plans = db.plans()
    private val drafts = db.drafts()
    private val json = Json { ignoreUnknownKeys = true }
    private val daysSerializer = ListSerializer(ProgramDay.serializer())

    /** Every saved session, newest first. */
    val history: Flow<List<LogSession>> = sessions.all().map { list -> list.map(::toLog) }

    fun session(id: Long): Flow<LogSession?> = sessions.byId(id).map { it?.let(::toLog) }

    suspend fun historyNow(): List<LogSession> = sessions.allNow().map(::toLog)

    /** Saves a finished session with its sets; returns its id. */
    suspend fun save(session: LogSession): Long = db.withTransaction { insert(session) }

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

    suspend fun deleteSession(id: Long) = sessions.delete(id)

    suspend fun updateSet(sessionId: Long, set: LogSet) = sessions.updateSet(toEntity(set, sessionId))

    suspend fun deleteSet(id: Long) = sessions.deleteSet(id)

    /** Puts a deleted set back with its old id (undo). */
    suspend fun restoreSet(sessionId: Long, set: LogSet) = sessions.insertSets(listOf(toEntity(set, sessionId)))

    // ---- custom plans ----

    val customPlans: Flow<List<CustomPlanData>> = plans.all().map { list -> list.map(::toPlan) }

    suspend fun saveCustomPlan(plan: CustomPlanData, now: Long): Long {
        val created = if (plan.createdAt > 0) plan.createdAt else now
        return plans.upsert(CustomPlanEntity(plan.id, plan.name.trim(), plan.weeks, json.encodeToString(daysSerializer, plan.days), created, now))
    }

    suspend fun deleteCustomPlan(id: Long) = plans.delete(id)

    // ---- the workout in progress ----

    val draft: Flow<String?> = drafts.watch().map { it?.json }

    suspend fun draftNow(): String? = drafts.get()?.json

    suspend fun saveDraft(stateJson: String, now: Long) = drafts.put(SessionDraftEntity(json = stateJson, updatedAt = now))

    suspend fun clearDraft() = drafts.clear()

    // ---- export, import, delete ----

    suspend fun exportFile(activePlan: app.klabs.kinetry.core.log.ActivePlanData?, now: Long): ExportFile =
        ExportFile(exportedAt = now, sessions = historyNow().map { it.copy(id = 0, sets = it.sets.map { s -> s.copy(id = 0) }) },
            customPlans = plans.allNow().map(::toPlan).map { it.copy(id = 0) }, activePlan = activePlan)

    /**
     * Adds [file] to the log. Merge keeps everything here and adds sessions and plans that are new;
     * Replace deletes the log first. Runs in one transaction: a failure changes nothing.
     */
    suspend fun import(file: ExportFile, mode: ImportMode, now: Long): ImportOutcome = db.withTransaction {
        if (mode == ImportMode.REPLACE) {
            sessions.deleteAll()
            plans.deleteAll()
        }
        val uids = sessions.uids().toSet()
        val names = plans.allNow().map { it.name }.toSet()
        val plan = Importer.merge(file, uids, names)
        plan.sessions.forEach { insert(it) }
        plan.customPlans.forEach { saveCustomPlan(it.copy(id = 0), now) }
        ImportOutcome(plan.sessions.size, plan.skipped, plan.customPlans.size)
    }

    /** Deletes every session, set, camera result, custom plan and the draft. */
    suspend fun deleteAll() = db.withTransaction {
        sessions.deleteAll()
        plans.deleteAll()
        drafts.clear()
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
                source = if (e.source == "camera") SetSource.CAMERA else SetSource.MANUAL,
            )
        },
    )

    private fun toEntity(s: LogSet, sessionId: Long) = LoggedSetEntity(
        id = s.id, sessionId = sessionId, exerciseId = s.exerciseId, position = s.order, setIndex = s.setIndex,
        weightKg = s.weightKg, reps = s.reps, holdSec = s.holdSec, durationSec = s.durationSec, rpe = s.rpe,
        completedAt = s.completedAt, source = if (s.source == SetSource.CAMERA) "camera" else "manual",
    )

    private fun toPlan(e: CustomPlanEntity): CustomPlanData = CustomPlanData(
        id = e.id, name = e.name, weeks = e.weeks,
        days = runCatching { json.decodeFromString(daysSerializer, e.daysJson) }.getOrDefault(emptyList()),
        createdAt = e.createdAt,
    )
}
