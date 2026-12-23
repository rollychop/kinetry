package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Level
import app.klabs.kinetry.core.content.Program
import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.Locale

/**
 * A plan the user built: days of exercises, run for [weeks] weeks. Day names aren't the user's: the
 * app labels days by position ("Day A", "दिन A") when it shows them ([CustomPlans.dayLetter]), so they are
 * stored blank and never saved in one language.
 *
 * [id] is exported too, so sessions' `planId` and the active plan ("custom-<id>") can be linked to the
 * plan again on import, where it may get a new id.
 */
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

    /** As a [Program], with the days' stored names (blank ones get the English label). */
    fun toProgram(disciplineOf: (String) -> Discipline?): Program = toProgram(disciplineOf, null)

    /** As a [Program]; [dayName] labels each day by its position (0 = "Day A"), else blank names get the English label. */
    fun toProgram(disciplineOf: (String) -> Discipline?, dayName: ((Int) -> String)?): Program {
        val counts = days.flatMap { d -> d.items.mapNotNull { disciplineOf(it.exerciseId) } }.groupingBy { it }.eachCount()
        val disciplines = counts.entries.sortedWith(compareByDescending<Map.Entry<Discipline, Int>> { it.value }.thenBy { it.key.ordinal }).map { it.key }
        return Program(
            id = programId, name = name, disciplines = disciplines.ifEmpty { listOf(Discipline.STRENGTH) }, level = Level.BEGINNER,
            goal = "custom", daysPerWeek = days.size.coerceIn(1, 7), weeks = weeks.coerceIn(1, CustomPlans.MAX_WEEKS),
            summary = "", progression = "",
            days = days.mapIndexed { i, d -> d.copy(name = dayName?.invoke(i) ?: d.name.ifBlank { CustomPlans.englishDayName(i) }) },
        )
    }
}

object CustomPlans {
    const val PREFIX = "custom-"
    const val MAX_DAYS = 7
    const val MAX_WEEKS = 26

    fun programId(id: Long) = "$PREFIX$id"

    fun idOf(programId: String): Long? = programId.removePrefix(PREFIX).takeIf { programId.startsWith(PREFIX) }?.toLongOrNull()

    /** A day's letter by position: 0 → "A". Shown through a localised "Day %s" string. */
    fun dayLetter(index: Int): String = ('A' + index.coerceIn(0, 25)).toString()

    /** The English label, for tests and as a fallback where no resources are at hand. */
    fun englishDayName(index: Int): String = "Day " + dayLetter(index)

    /** True when the plan can be saved: a name and at least one day, each day with a move. */
    fun isValid(p: CustomPlanData): Boolean =
        p.name.isNotBlank() && p.days.isNotEmpty() && p.days.size <= MAX_DAYS && p.days.all { it.items.isNotEmpty() }

    /** [isValid], plus every item in range: what import accepts. */
    fun isWellFormed(p: CustomPlanData): Boolean =
        isValid(p) && p.name.length <= 80 && p.weeks in 1..MAX_WEEKS && p.days.all { d ->
            d.items.size <= 100 && d.items.all { it.isWellFormed() }
        }

    private fun ProgramItem.isWellFormed(): Boolean =
        exerciseId.isNotBlank() && exerciseId.length <= 64 && sets in 1..20 && restSec in 0..900 &&
            (reps != null || holdSec != null) &&
            (reps == null || repRange != null) &&
            (holdSec == null || holdSec in 1..86_400) &&
            (holdSecMax == null || holdSecMax in 1..86_400)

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

/**
 * What the camera coach saw during one set (M3), tied to the set by its session's uid and the set's
 * place in it ([order], [setIndex]).
 */
@Serializable
data class CameraResultData(
    val sessionUid: String,
    val order: Int,
    val setIndex: Int,
    val exerciseId: String,
    val reps: Int,
    val flaggedReps: Int,
    val topCue: String? = null,
    val angleTraceJson: String = "[]",
    /**
     * The set's motion replay, on this phone only: never written to or read from an export file (motion
     * replays stay out of the exported log), so the export schema doesn't change.
     */
    @Transient val recordingId: String? = null,
)

/** Everything Kinetry keeps about the user's training, as one JSON file. */
@Serializable
data class ExportFile(
    val app: String = APP,
    val schema: Int = SCHEMA,
    val exportedAt: Long,
    val sessions: List<LogSession>,
    val customPlans: List<CustomPlanData> = emptyList(),
    val activePlan: ActivePlanData? = null,
    val cameraResults: List<CameraResultData> = emptyList(),
    /**
     * The diet module's data (docs/diet-plan.md §6.1: profile, food log, weigh-ins, measurements, custom foods,
     * favourites, plates; never the safety answer). Its shape belongs to `:feature:diet`, which reads and checks it;
     * absent in files from before D3 and when there is no diet data.
     */
    val diet: kotlinx.serialization.json.JsonObject? = null,
) {
    companion object {
        const val APP = "kinetry"
        const val SCHEMA = 1
    }
}

/** Why an import file was refused. */
/** Why an import was refused. [TOO_LARGE]: over the app's size cap, not read at all. */
enum class ImportError { NOT_JSON, NOT_KINETRY, NEWER_SCHEMA, BAD_VALUES, TOO_LARGE }

sealed interface ImportResult {
    data class Ok(val file: ExportFile, val sets: Int, val firstAt: Long?, val lastAt: Long?) : ImportResult
    data class Failed(val error: ImportError, val detail: String = "") : ImportResult
}

/**
 * What a merge adds: sessions whose uid isn't here yet, and plans whose name isn't (the first of
 * several with one name). For plans that are skipped, so links to them can follow: [samePlan] maps the
 * file's id of a plan whose name is here to the id here, and [duplicateOf] maps the file's id of a
 * repeated name to the file's id of the first plan with that name.
 */
data class MergePlan(
    val sessions: List<LogSession>,
    val customPlans: List<CustomPlanData>,
    val skipped: Int,
    val samePlan: Map<Long, Long> = emptyMap(),
    val duplicateOf: Map<Long, Long> = emptyMap(),
)

object Exporter {
    val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }

    fun toJson(file: ExportFile): String = json.encodeToString(ExportFile.serializer(), file)

    /** One row per set, with its session's columns repeated; times in ISO-8601 UTC. */
    fun toCsv(sessions: List<LogSession>, nameOf: (String) -> String): String = buildString { writeCsv(sessions, nameOf, this) }

    /** [toCsv] written row by row to [out] (a buffered file writer), so a big log is never one String. */
    fun writeCsv(sessions: List<LogSession>, nameOf: (String) -> String, out: Appendable) {
        out.append("session_uid,session_title,started_at,ended_at,plan_id,plan_day,feel,exercise_id,exercise_name,order,set,weight_kg,reps,hold_sec,duration_sec,rpe,source,completed_at\n")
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
                cells.forEachIndexed { i, c -> if (i > 0) out.append(','); out.append(csvCell(c)) }
                out.append('\n')
            }
        }
    }

    /**
     * Quotes a CSV cell when needed, and defuses spreadsheet formulas (OWASP CSV injection): a cell
     * starting with = + - @ (after any spaces), a tab or a carriage return gets a leading '. Plain
     * numbers stay numbers.
     */
    fun csvCell(v: String): String {
        val lead = v.trimStart(' ')
        val risky = v.isNotEmpty() && (v[0] == '\t' || v[0] == '\r' || (lead.isNotEmpty() && lead[0] in "=+-@"))
        val safe = if (risky && v.trim().toDoubleOrNull() == null) "'$v" else v
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' || it == '\t' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}

object Importer {
    /** Start times further ahead than this (a phone clock that was wrong) refuse the file. */
    const val MAX_FUTURE_MS = 24 * 3_600_000L

    /**
     * Reads and checks an export file. Values out of any sensible range refuse the whole file.
     * A UTF-8 byte-order mark (left by some editors) is skipped. [now] is for refusing start times
     * from the future.
     */
    fun parse(text: String, now: Long = System.currentTimeMillis()): ImportResult {
        val body = text.removePrefix("\uFEFF")
        val root = runCatching { Exporter.json.parseToJsonElement(body) }.getOrNull()
            ?: return ImportResult.Failed(ImportError.NOT_JSON)
        val obj = root as? kotlinx.serialization.json.JsonObject ?: return ImportResult.Failed(ImportError.NOT_KINETRY)
        val app = (obj["app"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        if (app != ExportFile.APP) return ImportResult.Failed(ImportError.NOT_KINETRY)
        val schema = (obj["schema"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
            ?: return ImportResult.Failed(ImportError.NOT_KINETRY)
        if (schema > ExportFile.SCHEMA) return ImportResult.Failed(ImportError.NEWER_SCHEMA)
        // Drafts read an unknown set source as manual; a backup file with one is broken, so it is refused.
        unknownSource(obj)?.let { return ImportResult.Failed(ImportError.BAD_VALUES, "set source $it") }
        val file = runCatching { Exporter.json.decodeFromJsonElement(ExportFile.serializer(), root) }.getOrElse {
            return ImportResult.Failed(ImportError.BAD_VALUES, it.message.orEmpty().take(200))
        }
        problem(file, now)?.let { return ImportResult.Failed(ImportError.BAD_VALUES, it) }
        val starts = file.sessions.map { it.startedAt }
        return ImportResult.Ok(file, file.sessions.sumOf { it.sets.size }, starts.minOrNull(), starts.maxOrNull())
    }

    /** The first set `source` in [root] that is not a known [SetSource] wire value, or null. */
    private fun unknownSource(root: kotlinx.serialization.json.JsonObject): String? {
        val known = SetSource.entries.map { it.wire }.toSet()
        val sessions = root["sessions"] as? kotlinx.serialization.json.JsonArray ?: return null
        for (s in sessions) {
            val sets = (s as? kotlinx.serialization.json.JsonObject)?.get("sets") as? kotlinx.serialization.json.JsonArray ?: continue
            for (set in sets) {
                val src = (set as? kotlinx.serialization.json.JsonObject)?.get("source") as? kotlinx.serialization.json.JsonPrimitive ?: continue
                if (!src.isString || src.content !in known) return src.content.take(20)
            }
        }
        return null
    }

    private fun problem(f: ExportFile, now: Long): String? {
        val uids = HashSet<String>()
        for (s in f.sessions) {
            if (s.uid.isBlank() || s.uid.length > 64) return "session uid"
            if (!uids.add(s.uid)) return "duplicate session ${s.uid}"
            if (s.startedAt <= 0) return "session ${s.uid} start"
            if (s.startedAt > now + MAX_FUTURE_MS) return "session ${s.uid} starts in the future"
            if ((s.notes?.length ?: 0) > LogSession.MAX_NOTES) return "session ${s.uid} notes"
            if (s.planId != null && s.planId.length > 80) return "session ${s.uid} plan"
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
                if (set.completedAt < 0) return "set time"
            }
        }
        val planIds = HashSet<Long>()
        for (p in f.customPlans) {
            // The same checks as the plan builder's, plus every item in range.
            if (!CustomPlans.isWellFormed(p)) return "plan ${p.name.take(80)}"
            if (p.id < 0 || (p.id > 0 && !planIds.add(p.id))) return "plan id ${p.id}"
        }
        f.activePlan?.let { if (it.daysMask !in 1..0x7F || it.programId.isBlank() || it.programId.length > 80) return "active plan" }
        val sets = f.sessions.flatMap { s -> s.sets.map { Triple(s.uid, it.order, it.setIndex) } }.toHashSet()
        for (c in f.cameraResults) {
            if (Triple(c.sessionUid, c.order, c.setIndex) !in sets) return "camera result for a missing set"
            if (c.reps !in 0..1000 || c.flaggedReps !in 0..c.reps) return "camera reps"
            if ((c.topCue?.length ?: 0) > 64 || c.angleTraceJson.length > 64 * 1024 || c.exerciseId.length > 64) return "camera result"
        }
        return null
    }

    /**
     * What merging [file] into the log adds, given the uids and plans already here ([existingPlans]:
     * name to id). A plan whose name is here, or repeats one earlier in the file, is skipped.
     */
    fun merge(file: ExportFile, existingUids: Set<String>, existingPlans: Map<String, Long>): MergePlan {
        val new = file.sessions.filter { it.uid !in existingUids }
        val seen = HashMap<String, Long>()
        val plans = ArrayList<CustomPlanData>()
        val same = HashMap<Long, Long>()
        val dup = HashMap<Long, Long>()
        for (p in file.customPlans) {
            val name = p.name.trim()
            val here = existingPlans[name]
            val earlier = seen[name]
            when {
                here != null -> if (p.id > 0 && here > 0) same[p.id] = here
                earlier != null -> if (p.id > 0 && earlier > 0) dup[p.id] = earlier
                else -> { seen[name] = p.id; plans += p }
            }
        }
        return MergePlan(new, plans, file.sessions.size - new.size, same, dup)
    }

    /** [merge] by plan names alone (no links to follow). */
    fun merge(file: ExportFile, existingUids: Set<String>, existingPlanNames: Set<String>): MergePlan =
        merge(file, existingUids, existingPlanNames.associateWith { 0L })
}
