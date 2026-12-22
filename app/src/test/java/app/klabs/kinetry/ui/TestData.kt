package app.klabs.kinetry.ui

import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.ContentSource
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.data.ActivePlan
import app.klabs.kinetry.data.AppSettings
import java.io.File
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import java.time.DayOfWeek
import java.time.ZoneOffset
import java.time.LocalDate

/** Shared fixtures: the real content files and a few settings states. */
object TestData {
    /** Unit tests run in the app module, so the shipped assets are on disk here. */
    val repo: ContentRepository by lazy {
        val dir = File("src/main/assets/content")
        ContentRepository.load(ContentSource(File(dir, "exercises.json").readText(), File(dir, "programs.json").readText()))
    }

    /** The same content with the shipped Hindi text over it, as the app loads it for a Hindi UI. */
    val repoHi: ContentRepository by lazy {
        val dir = File("src/main/assets/content")
        ContentRepository.load(
            ContentSource(File(dir, "exercises.json").readText(), File(dir, "programs.json").readText()),
            app.klabs.kinetry.core.content.ContentOverride(File(dir, "hi/exercises.json").readText(), File(dir, "hi/programs.json").readText()),
        )
    }

    /** A Wednesday: a session day for a Mon/Wed/Fri plan started on Monday 30 Nov. */
    val wednesday: LocalDate = LocalDate.of(2026, 12, 16)

    /** The Thursday after: a rest day in that plan. */
    val thursday: LocalDate = LocalDate.of(2026, 12, 17)

    val plan = ActivePlan("beginner_bodyweight_3day", LocalDate.of(2026, 11, 30), 0b0010101)

    val fresh = AppSettings(onboarded = true, disciplines = setOf(Discipline.STRENGTH, Discipline.YOGA))
    val planned = fresh.copy(activePlan = plan)

    /**
     * Six weeks of realistic training up to [wednesday]: barbell days on Monday and Friday (squat,
     * bench, row, plank) adding 2.5 kg most weeks, a yoga flow on Saturdays and intervals on Tuesdays.
     */
    val history: List<LogSession> by lazy { seededHistory(wednesday) }

    /**
     * Camera coach sets for [history]: a squat check on every barbell day, its share of counted reps
     * climbing from about 60% to 90%, and push-ups on Fridays for the last three weeks.
     */
    val cameraForm: List<app.klabs.kinetry.core.log.CameraFormRow> by lazy {
        history.filter { it.uid.startsWith("lift-") }.sortedBy { it.startedAt }.flatMapIndexed { i, s ->
            val squat = app.klabs.kinetry.core.log.CameraFormRow(s.uid, s.startedAt, "squat", reps = 6 + i / 3, flaggedReps = maxOf(4 - i / 3, 1))
            val friday = s.date(ZoneOffset.UTC).dayOfWeek == DayOfWeek.FRIDAY
            val push = if (friday && i >= 6) listOf(app.klabs.kinetry.core.log.CameraFormRow(s.uid, s.startedAt, "push_up", reps = 8, flaggedReps = 2)) else emptyList()
            listOf(squat) + push
        }
    }

    fun seededHistory(today: LocalDate, weeks: Int = 6): List<LogSession> {
        val zone = ZoneOffset.UTC
        fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).toInstant(zone).toEpochMilli()
        val out = ArrayList<LogSession>()
        val monday = today.with(DayOfWeek.MONDAY)
        for (w in 0 until weeks) {
            val wk = monday.minusWeeks((weeks - 1 - w).toLong())
            val bump = minOf(w, 4) * 2.5
            for ((di, day) in listOf(wk, wk.plusDays(4)).withIndex()) {
                if (day.isAfter(today)) continue
                val start = at(day, 7, 10)
                var t = start
                val sets = ArrayList<LogSet>()
                fun lift(order: Int, id: String, kg: Double, reps: List<Int>) = reps.forEachIndexed { i, r ->
                    t += 150_000
                    sets += LogSet(exerciseId = id, order = order, setIndex = i, weightKg = kg, reps = r, completedAt = t)
                }
                lift(0, "back_squat", 60.0 + bump + di * 2.5, listOf(5, 5, 5))
                lift(1, "bench_press", 40.0 + bump, listOf(5, 5, if (w % 2 == 0) 4 else 5))
                lift(2, "barbell_row", 40.0 + bump / 2, listOf(8, 8, 8))
                listOf(30, 35).forEachIndexed { i, sec -> t += 60_000; sets += LogSet(exerciseId = "plank", order = 3, setIndex = i, holdSec = sec + w * 2, completedAt = t) }
                out += LogSession(uid = "lift-$day", startedAt = start, endedAt = t + 60_000, planId = "beginner_barbell_linear", planDay = di % 2, title = "Barbell basics", feel = 3, sets = sets)
            }
            val sat = wk.plusDays(5)
            if (!sat.isAfter(today)) {
                val start = at(sat, 18)
                val poses = listOf("mountain_pose", "warrior_2", "triangle_pose", "tree_pose", "child_pose")
                out += LogSession(
                    uid = "flow-$sat", startedAt = start, endedAt = start + 22 * 60_000L, planId = "beginner_yoga_4wk", planDay = 0, title = "Flow",
                    sets = poses.mapIndexed { i, id -> LogSet(exerciseId = id, order = i, setIndex = 0, holdSec = 30 + w * 5, completedAt = start + (i + 1) * 120_000L) },
                )
            }
            val tue = wk.plusDays(1)
            if (w % 2 == 1 && !tue.isAfter(today)) {
                val start = at(tue, 19)
                out += LogSession(
                    uid = "run-$tue", startedAt = start, endedAt = start + 26 * 60_000L, planId = "couch_to_active", planDay = 0, title = "Walk to jog",
                    sets = listOf(LogSet(exerciseId = "brisk_walk", order = 0, setIndex = 0, durationSec = 300, completedAt = start + 300_000)) +
                        List(8) { LogSet(exerciseId = "jog", order = 1, setIndex = it, durationSec = 60, completedAt = start + 300_000 + (it + 1) * 150_000L) },
                )
            }
        }
        return out.sortedByDescending { it.startedAt }.mapIndexed { i, s -> s.copy(id = (i + 1).toLong(), sets = s.sets.mapIndexed { j, x -> x.copy(id = (i + 1) * 100L + j) }) }
    }

    fun licences(): String =
        runCatching { File("../THIRD_PARTY_LICENSES.md").readText() }.getOrDefault("# Third-party licences")

    fun ofl(name: String): String =
        runCatching { File("src/main/assets/licenses/$name").readText() }.getOrDefault("SIL Open Font License")
}
