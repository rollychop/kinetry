package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Level
import app.klabs.kinetry.core.content.Program
import app.klabs.kinetry.core.content.ProgramDay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.Locale

/** A plan the user built: named days of exercises, run for [weeks] weeks. */
@Serializable
data class CustomPlanData(
    val id: Long = 0,
    val name: String,
    val weeks: Int = 8,
    val days: List<ProgramDay>,
    val createdAt: Long = 0,
) {
    /** The plan's id where built-in plans have theirs ("custom-12"). */
    val programId: String get() = CustomPlans.programId(id)

    fun toProgram(disciplineOf: (String) -> Discipline?): Program {
        val counts = days.flatMap { d -> d.items.mapNotNull { disciplineOf(it.exerciseId) } }.groupingBy { it }.eachCount()
        val disciplines = counts.entries.sortedWith(compareByDescending<Map.Entry<Discipline, Int>> { it.value }.thenBy { it.key.ordinal }).map { it.key }
        return Program(
            id = programId, name = name, disciplines = disciplines.ifEmpty { listOf(Discipline.STRENGTH) }, level = Level.BEGINNER,
            goal = "custom", daysPerWeek = days.size.coerceIn(1, 7), weeks = weeks.coerceIn(1, CustomPlans.MAX_WEEKS),
            summary = "", progression = "", days = days,
        )
    }
}

object CustomPlans {
    const val PREFIX = "custom-"
    const val MAX_DAYS = 7
    const val MAX_WEEKS = 26

    fun programId(id: Long) = "$PREFIX$id"

    fun idOf(programId: String): Long? = programId.removePrefix(PREFIX).takeIf { programId.startsWith(PREFIX) }?.toLongOrNull()

    /** True when the plan can be saved: a name and at least one day, each day with a move. */
    fun isValid(p: CustomPlanData): Boolean =
        p.name.isNotBlank() && p.days.isNotEmpty() && p.days.size <= MAX_DAYS && p.days.all { it.items.isNotEmpty() }

    /** Moves item [from] to [to] in a day's list (for drag and for Move up / Move down). */
    fun <T> moved(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        val m = list.toMutableList()
        val x = m.removeAt(from)
        m.add(to, x)
        return m
    }
}

/** The active plan as kept in settings, for export. */
@Serializable
data class ActivePlanData(val programId: String, val startEpochDay: Long, val daysMask: Int)

/** Everything Kinetry keeps about the user's training, as one JSON file. */
@Serializable
data class ExportFile(
    val app: String = APP,
    val schema: Int = SCHEMA,
    val exportedAt: Long,
    val sessions: List<LogSession>,
    val customPlans: List<CustomPlanData> = emptyList(),
    val activePlan: ActivePlanData? = null,
) {
    companion object {
        const val APP = "kinetry"
        const val SCHEMA = 1
    }
}

/** Why an import file was refused. */
enum class ImportError { NOT_JSON, NOT_KINETRY, NEWER_SCHEMA, BAD_VALUES }

sealed interface ImportResult {
    data class Ok(val file: ExportFile, val sets: Int, val firstAt: Long?, val lastAt: Long?) : ImportResult
    data class Failed(val error: ImportError, val detail: String = "") : ImportResult
}

/** What a merge adds: sessions whose uid isn't here yet, and plans whose name isn't. */
data class MergePlan(val sessions: List<LogSession>, val customPlans: List<CustomPlanData>, val skipped: Int)

object Exporter {
    val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }

    fun toJson(file: ExportFile): String = json.encodeToString(ExportFile.serializer(), file)

    /** One row per set, with its session's columns repeated; times in ISO-8601 UTC. */
    fun toCsv(sessions: List<LogSession>, nameOf: (String) -> String): String {
        val sb = StringBuilder()
        sb.append("session_uid,session_title,started_at,ended_at,plan_id,plan_day,feel,exercise_id,exercise_name,order,set,weight_kg,reps,hold_sec,duration_sec,rpe,source,completed_at\n")
        fun iso(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).toString() }.orEmpty()
        fun num(d: Double?) = d?.let { if (it % 1.0 == 0.0) it.toLong().toString() else String.format(Locale.ROOT, "%.3f", it).trimEnd('0').trimEnd('.') }.orEmpty()
        for (s in sessions.sortedBy { it.startedAt }) {
            for (set in s.sets.sortedWith(compareBy({ it.order }, { it.setIndex }))) {
                val cells = listOf(
                    s.uid, s.title, iso(s.startedAt), iso(s.endedAt), s.planId.orEmpty(), s.planDay?.toString().orEmpty(),
                    s.feel?.toString().orEmpty(), set.exerciseId, nameOf(set.exerciseId), set.order.toString(), (set.setIndex + 1).toString(),
                    num(set.weightKg), set.reps?.toString().orEmpty(), set.holdSec?.toString().orEmpty(), set.durationSec?.toString().orEmpty(),
                    num(set.rpe), set.source.name.lowercase(Locale.ROOT), iso(set.completedAt),
                )
                sb.append(cells.joinToString(",") { csvCell(it) }).append('\n')
            }
        }
        return sb.toString()
    }

    /** Quotes a CSV cell when needed, and defuses spreadsheet formulas. */
    fun csvCell(v: String): String {
        val safe = if (v.isNotEmpty() && v[0] in "=+-@" && v.toDoubleOrNull() == null) "'$v" else v
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}

object Importer {
    /** Reads and checks an export file. Values out of any sensible range refuse the whole file. */
    fun parse(text: String): ImportResult {
        val root = runCatching { Exporter.json.parseToJsonElement(text) }.getOrNull()
            ?: return ImportResult.Failed(ImportError.NOT_JSON)
        val obj = root as? kotlinx.serialization.json.JsonObject ?: return ImportResult.Failed(ImportError.NOT_KINETRY)
        val app = (obj["app"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        if (app != ExportFile.APP) return ImportResult.Failed(ImportError.NOT_KINETRY)
        val schema = (obj["schema"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
            ?: return ImportResult.Failed(ImportError.NOT_KINETRY)
        if (schema > ExportFile.SCHEMA) return ImportResult.Failed(ImportError.NEWER_SCHEMA)
        val file = runCatching { Exporter.json.decodeFromJsonElement(ExportFile.serializer(), root) }.getOrElse {
            return ImportResult.Failed(ImportError.BAD_VALUES, it.message.orEmpty().take(200))
        }
        problem(file)?.let { return ImportResult.Failed(ImportError.BAD_VALUES, it) }
        val starts = file.sessions.map { it.startedAt }
        return ImportResult.Ok(file, file.sessions.sumOf { it.sets.size }, starts.minOrNull(), starts.maxOrNull())
    }

    private fun problem(f: ExportFile): String? {
        val uids = HashSet<String>()
        for (s in f.sessions) {
            if (s.uid.isBlank() || s.uid.length > 64) return "session uid"
            if (!uids.add(s.uid)) return "duplicate session ${s.uid}"
            if (s.startedAt <= 0) return "session ${s.uid} start"
            if (s.endedAt != null && s.endedAt < s.startedAt) return "session ${s.uid} end"
            if (s.title.length > 200) return "session ${s.uid} title"
            if (s.feel != null && s.feel !in 1..5) return "session ${s.uid} feel"
            for (set in s.sets) {
                if (set.exerciseId.isBlank() || set.exerciseId.length > 64) return "exercise id"
                if (set.order !in 0..999 || set.setIndex !in 0..999) return "set position"
                if (set.weightKg != null && (set.weightKg.isNaN() || set.weightKg !in 0.0..1000.0)) return "weight"
                if (set.reps != null && set.reps !in 0..1000) return "reps"
                if (set.holdSec != null && set.holdSec !in 0..86_400) return "hold"
                if (set.durationSec != null && set.durationSec !in 0..86_400) return "duration"
                if (set.rpe != null && (set.rpe.isNaN() || set.rpe !in 0.0..10.0)) return "rpe"
            }
        }
        for (p in f.customPlans) {
            if (p.name.isBlank() || p.name.length > 80 || p.days.size > CustomPlans.MAX_DAYS || p.weeks !in 1..CustomPlans.MAX_WEEKS) return "plan ${p.name}"
            if (p.days.any { d -> d.items.any { it.sets !in 1..20 || it.restSec !in 0..900 } }) return "plan ${p.name} items"
        }
        f.activePlan?.let { if (it.daysMask !in 1..0x7F) return "active plan days" }
        return null
    }

    /** What merging [file] into the log adds, given the uids and plan names already here. */
    fun merge(file: ExportFile, existingUids: Set<String>, existingPlanNames: Set<String>): MergePlan {
        val new = file.sessions.filter { it.uid !in existingUids }
        val plans = file.customPlans.filter { it.name !in existingPlanNames }
        return MergePlan(new, plans, file.sessions.size - new.size)
    }
}
