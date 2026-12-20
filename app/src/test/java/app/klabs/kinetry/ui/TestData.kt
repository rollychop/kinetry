package app.klabs.kinetry.ui

import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.ContentSource
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.data.ActivePlan
import app.klabs.kinetry.data.AppSettings
import java.io.File
import java.time.LocalDate

/** Shared fixtures: the real content files and a few settings states. */
object TestData {
    /** Unit tests run in the app module, so the shipped assets are on disk here. */
    val repo: ContentRepository by lazy {
        val dir = File("src/main/assets/content")
        ContentRepository.load(ContentSource(File(dir, "exercises.json").readText(), File(dir, "programs.json").readText()))
    }

    /** A Wednesday: a session day for a Mon/Wed/Fri plan started on Monday 30 Nov. */
    val wednesday: LocalDate = LocalDate.of(2026, 12, 16)

    /** The Thursday after: a rest day in that plan. */
    val thursday: LocalDate = LocalDate.of(2026, 12, 17)

    val plan = ActivePlan("beginner_bodyweight_3day", LocalDate.of(2026, 11, 30), 0b0010101)

    val fresh = AppSettings(onboarded = true, disciplines = setOf(Discipline.STRENGTH, Discipline.YOGA))
    val planned = fresh.copy(activePlan = plan)

    fun licences(): String =
        runCatching { File("../THIRD_PARTY_LICENSES.md").readText() }.getOrDefault("# Third-party licences")

    fun ofl(name: String): String =
        runCatching { File("src/main/assets/licenses/$name").readText() }.getOrDefault("SIL Open Font License")
}
