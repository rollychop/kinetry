package app.klabs.kinetry.ui

import app.klabs.kinetry.core.content.ProgramDay
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.log.CustomPlanData
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntries
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.ProgressModel
import app.klabs.kinetry.core.log.SessionSummary
import app.klabs.kinetry.core.log.Summaries
import app.klabs.kinetry.core.training.SetResult
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.ui.player.PlayerEnv
import java.time.ZoneOffset

/** Player states and plans for the M2 screenshots, built with core's own functions and a fixed clock. */
object M2Fixtures {
    val zone: ZoneOffset = ZoneOffset.UTC
    val t0: Long = TestData.wednesday.atTime(18, 0).toInstant(zone).toEpochMilli()
    private val repo get() = TestData.repo
    private val history get() = TestData.history

    fun env(
        settings: app.klabs.kinetry.data.AppSettings = TestData.planned,
        content: app.klabs.kinetry.core.content.ContentRepository = repo,
    ) = PlayerEnv(content, settings) { ProgressModel.lastSets(history, it) }

    private fun start(programId: String, day: Int): PlayerState {
        val p = repo.program(programId)!!
        val items = p.days[day].items.map { it to repo.exercise(it.exerciseId)!! }
        val entries = PlayerEntries.build(items, { id -> ProgressModel.lastSets(history, id).map { SetResult(it.weightKg, it.reps, it.holdSec) } }, WeightUnit.KG, 2.5)
        return Player.start(PlayerSource("${p.name} · ${p.days[day].name}", p.id, day), entries, t0)
    }

    /** A yoga flow just opened: nothing timed or logged yet (the "Resume or discard?" prompt waits over it). */
    val opened: Pair<PlayerState, Long> by lazy { start("beginner_yoga_4wk", 0) to t0 }

    /** Squat, two sets logged, ready for the third (9 minutes in). */
    val strength: Pair<PlayerState, Long> by lazy {
        var s = start("beginner_barbell_linear", 0)
        s = Player.setReps(s, 5)
        s = Player.logSet(s, t0 + 120_000); s = Player.skipRest(s, t0 + 300_000)
        s = Player.logSet(s, t0 + 360_000); s = Player.skipRest(s, t0 + 520_000)
        s to (t0 + 540_000)
    }

    /** Resting after the second squat set, a minute in. */
    val resting: Pair<PlayerState, Long> by lazy {
        var s = start("beginner_barbell_linear", 0)
        s = Player.setReps(s, 5)
        s = Player.logSet(s, t0 + 120_000); s = Player.skipRest(s, t0 + 300_000)
        s = Player.logSet(s, t0 + 360_000)
        s to (t0 + 360_000 + 62_000)
    }

    /** Warrior II, left side, 12 s into a 30 s hold, mid-flow. */
    val hold: Pair<PlayerState, Long> by lazy {
        var s = start("beginner_yoga_4wk", 0)
        // Mountain and Chair, then Warrior I on both sides.
        s = Player.startTimer(s, t0); s = Player.tick(s, t0 + 30_000)
        s = Player.startTimer(s, t0 + 40_000); s = Player.tick(s, t0 + 60_000)
        s = Player.startTimer(s, t0 + 70_000); s = Player.tick(s, t0 + 135_000)
        // Now on Warrior II (one-sided), 12 s into the first side.
        s = Player.startTimer(s, t0 + 150_000)
        s to (t0 + 162_000)
    }

    /** Easy jog intervals: two rounds done, 20 s into round 3. */
    val interval: Pair<PlayerState, Long> by lazy {
        var s = start("couch_to_active", 0)
        s = Player.startTimer(s, t0)
        s = Player.logSet(s, t0 + 300_000)
        s = Player.startTimer(s, t0 + 300_000)
        val now = t0 + 300_000 + 60_000 + 90_000 + 60_000 + 90_000 + 20_000
        s = Player.tick(s, now)
        s to now
    }

    /** Three heavier squat sets, then Finish: a new best estimate. */
    val finished: Triple<PlayerState, Long, SessionSummary> by lazy {
        var s = start("beginner_barbell_linear", 0)
        s = Player.setWeight(s, 77.5)
        s = Player.setReps(s, 5)
        s = Player.logSet(s, t0 + 120_000); s = Player.skipRest(s, t0 + 300_000)
        s = Player.logSet(s, t0 + 360_000); s = Player.skipRest(s, t0 + 540_000)
        s = Player.logSet(s, t0 + 600_000); s = Player.skipRest(s, t0 + 780_000)
        s = Player.setWeight(s, 50.0)
        s = Player.logSet(s, t0 + 900_000); s = Player.skipRest(s, t0 + 1_080_000)
        s = Player.logSet(s, t0 + 1_140_000)
        val end = t0 + 42 * 60_000L
        s = Player.finish(s, end)
        Triple(s, end, Summaries.of(Player.toSession(s, "new", 4, end), history, zone))
    }

    val customPlan = CustomPlanData(
        id = 1, name = "Morning strength", weeks = 6,
        days = listOf(
            ProgramDay(
                "Day A",
                items = listOf(
                    ProgramItem("goblet_squat", 3, reps = "10", restSec = 90),
                    ProgramItem("incline_push_up", 3, reps = "8", restSec = 60),
                    ProgramItem("plank", 3, holdSec = 30, restSec = 45),
                ),
            ),
            ProgramDay("Day B", items = listOf(ProgramItem("glute_bridge", 3, reps = "12", restSec = 60), ProgramItem("tree_pose", 1, holdSec = 30, perSide = true, restSec = 0))),
        ),
        createdAt = 1,
    )

    fun phaseName(s: PlayerState) = s.phase::class.simpleName ?: Phase.Ready::class.simpleName
}
