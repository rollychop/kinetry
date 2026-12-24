package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.content.RepRange
import app.klabs.kinetry.core.log.Exporter
import app.klabs.kinetry.core.log.ImportResult
import app.klabs.kinetry.core.log.Importer
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.log.SetSource
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.core.training.Progression
import app.klabs.kinetry.core.training.ProgressionKind
import app.klabs.kinetry.core.training.SetResult
import app.klabs.kinetry.core.training.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Guided mode G-A (critique R1, R2, R4, R5, R13–R15): the guide's state machine and its lines. */
class GuidedModeTest {
    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Morning flow")

    private fun pose(key: Int, sec: Int = 30, rest: Int = 0, perSide: Boolean = false) =
        PlayerEntry(key, "tree_pose_$key", WorkKind.HOLD, sets = 1, holdSec = sec, perSide = perSide, restSec = rest, breathe = true)

    private fun pushUps(key: Int = 1, sets: Int = 3, weighted: Boolean = false, rest: Int = 60) = PlayerEntry(
        key, if (weighted) "bench_press" else "push_up", WorkKind.STRENGTH, sets = sets, repsMin = 10, repsMax = 10,
        restSec = rest, weighted = weighted, startWeightKg = if (weighted) 40.0 else null, startReps = 10,
    )

    private val voice = HoldVoice(HoldLines.English, name = { id -> id.substringBefore('_').replaceFirstChar { it.uppercase() } + " pose" }, guide = GuideLines.English)
    private val strengthVoice = HoldVoice(HoldLines.English, name = { if (it == "push_up") "Push-ups" else "Bench press" }, guide = GuideLines.English)

    /** Runs the player by the clock (100 ms ticks) until [until] or Done. */
    private fun run(s0: PlayerState, until: Long): PlayerState {
        var s = s0
        var now = s.startedAt
        while (now < until && s.phase != Phase.Done) {
            now += 100
            s = Player.tick(s, now)
        }
        return s
    }

    // ---- R1: auto-start ----

    @Test fun yogaFlowWithNoRestRunsStartToFinishInAutoWithNoTouch() {
        val flow = (1..6).map { pose(it, perSide = it % 2 == 0) }
        val s = run(Player.start(src, flow, t0, advance = SetAdvance.AUTO), t0 + 20 * 60_000L)
        assertEquals(Phase.Done, s.phase)
        // Every pose logged by the clock (one set each), no Done pressed.
        assertEquals(6, s.sets.size)
        assertTrue(s.sets.all { it.source == SetSource.MANUAL && it.holdSec == 30 })
    }

    @Test fun firstLeadInIsLongerThanTheNext() {
        val s = Player.start(src, listOf(pose(1), pose(2)), t0, advance = SetAdvance.AUTO)
        assertEquals(t0 + Player.FIRST_LEAD_IN_MS, s.readyAt)
        val second = run(s, t0 + Player.FIRST_LEAD_IN_MS + 30_000 + 200)
        assertEquals(1, second.cursor)
        assertEquals(Phase.Ready, second.phase)
        assertEquals(second.guide!!.since!! + Player.LEAD_IN_MS, second.readyAt)
    }

    @Test fun askWaitsForDoneBeforeTheLeadInAndManualIsToday() {
        val ask = Player.start(src, listOf(pose(1)), t0, advance = SetAdvance.ASK)
        assertNull(ask.readyAt)
        assertEquals(Phase.Ready, run(ask, t0 + 120_000).phase)
        val started = Player.done(ask, t0 + 5_000)
        assertEquals(t0 + 5_000 + Player.LEAD_IN_MS, started.readyAt)
        assertTrue(run(started, t0 + 5_000 + Player.LEAD_IN_MS + 100).phase is Phase.Timing)

        val manual = Player.start(src, listOf(pose(1)), t0)
        assertNull(manual.guide)
        assertEquals(Phase.Ready, run(manual, t0 + 120_000).phase)
    }

    @Test fun holdAfterARestStartsWhenTheRestEndsInAutoOnly() {
        val two = listOf(pose(1, rest = 20), pose(2))
        val auto = run(Player.start(src, two, t0, advance = SetAdvance.AUTO), t0 + Player.FIRST_LEAD_IN_MS + 30_000 + 20_000 + 300)
        assertTrue("the hold starts on its own at the rest's end", auto.phase is Phase.Timing && auto.cursor == 1)
        val ask = Player.done(Player.start(src, two, t0, advance = SetAdvance.ASK), t0 + 1_000)
        val after = run(ask, t0 + 1_000 + Player.LEAD_IN_MS + 30_000 + 20_000 + 300)
        assertEquals(Phase.Ready, after.phase)
        assertEquals(1, after.cursor)
        assertNull(after.readyAt)
    }

    // ---- R2: readyAt saved, a restored draft replays nothing ----

    @Test fun readyAtSurvivesTheDraftAndARestoredDraftNeverStartsByItself() {
        val s = Player.start(src, listOf(pose(1), pose(2)), t0, advance = SetAdvance.AUTO)
        val back = Player.fromJson(s.toJson())!!
        assertEquals(s, back)
        assertEquals(s.readyAt, back.readyAt)
        val restored = Player.restored(back)
        assertNull(restored.readyAt)
        // Hours later, nothing has started, and the plan has nothing to say.
        assertEquals(Phase.Ready, run(restored, t0 + 3_600_000).phase)
        val plan = PlayerCuePlan.plan(restored, t0 + 60_000, VoiceDetail.GUIDED, voice = voice, guide = GuideOptions())
        assertTrue(plan.isEmpty())
        // Resume: a fresh lead-in from now.
        val resumed = Player.togglePause(restored, t0 + 60_000)
        assertEquals(t0 + 60_000 + Player.LEAD_IN_MS, resumed.readyAt)
    }

    @Test fun manualDraftsAreTheSameAsBefore() {
        val s = Player.start(src, listOf(pose(1)), t0)
        assertFalse(s.toJson().contains("guide"))
    }

    // ---- R4, R5: hands-free Done ----

    @Test fun weightedSetsNeverLogByThemselvesAndDoneLogsThemAsGuided() {
        for (mode in listOf(SetAdvance.AUTO, SetAdvance.ASK)) {
            val s = Player.start(src, listOf(pushUps(weighted = true)), t0, advance = mode)
            val later = run(s, t0 + 30 * 60_000L)
            assertTrue("$mode: never logs by timeout", later.sets.isEmpty())
            val anchor = s.readyAt!!
            assertEquals("a tap within 2 s of the start is ignored", 0, Player.done(s, anchor + 1_000).sets.size)
            val logged = Player.done(s, anchor + 30_000)
            val set = logged.sets.single()
            assertEquals(SetSource.GUIDED, set.source)
            assertEquals(10, set.reps)
            assertEquals(40.0, set.weightKg!!, 0.0)
        }
    }

    @Test fun doneInARestSkipsItOnlyInAsk() {
        fun resting(mode: SetAdvance): PlayerState {
            val s = Player.start(src, listOf(pushUps()), t0, advance = mode)
            return Player.done(s, s.readyAt!! + 30_000)
        }
        val ask = resting(SetAdvance.ASK)
        assertTrue(ask.phase is Phase.Resting)
        assertEquals(Phase.Ready, Player.done(ask, t0 + 60_000).phase)
        val auto = resting(SetAdvance.AUTO)
        assertTrue(Player.done(auto, t0 + 60_000).phase is Phase.Resting)
    }

    @Test fun guidedSetsSurviveTheDraftAndUnknownSourcesReadAsManual() {
        val s = Player.start(src, listOf(pushUps()), t0, advance = SetAdvance.ASK)
        val logged = Player.done(s, s.readyAt!! + 30_000)
        val json = logged.toJson()
        assertTrue(json.contains("\"guided\""))
        assertEquals(SetSource.GUIDED, Player.fromJson(json)!!.sets.single().source)
        val future = Player.fromJson(json.replace("\"guided\"", "\"voice\""))!!
        assertEquals(SetSource.MANUAL, future.sets.single().source)
        assertEquals(SetSource.MANUAL, SetSource.of(null))
    }

    @Test fun guidedSetsExportAndImportButAnUnknownSourceIsRefused() {
        val s = Player.start(src, listOf(pushUps()), t0, advance = SetAdvance.ASK)
        val session = Player.toSession(Player.done(s, s.readyAt!! + 30_000), "u1", now = t0 + 60_000)
        val text = Exporter.toJson(app.klabs.kinetry.core.log.ExportFile(exportedAt = 1, sessions = listOf(session)))
        val ok = Importer.parse(text, now = t0 + 60_000) as ImportResult.Ok
        assertEquals(SetSource.GUIDED, ok.file.sessions.single().sets.single().source)
        assertTrue(Importer.parse(text.replace("\"guided\"", "\"voice\""), now = t0 + 60_000) is ImportResult.Failed)
    }

    @Test fun guidedSetsEditedDownGiveNoLoadIncrease() {
        val s0 = Player.start(src, listOf(pushUps(weighted = true)), t0, advance = SetAdvance.ASK)
        var s = s0
        var now = t0
        repeat(3) {
            now = s.readyAt!! + 30_000
            s = Player.done(s, now)
            if (s.phase is Phase.Resting) { now += 1_000; s = Player.skipRest(s, now) }
        }
        assertEquals(3, s.sets.count { it.source == SetSource.GUIDED })
        fun suggest(st: PlayerState) = Progression.doubleProgression(
            RepRange(8, 10), st.sets.map { SetResult(it.weightKg, it.reps) }, 3, WeightUnit.KG,
        )
        assertEquals(ProgressionKind.ADD_WEIGHT, suggest(s).kind)
        // The user said on the finish sheet they only did 8 on the last set: no load increase.
        val edited = Player.editSet(s, s.sets.last().id, 40.0, 8, null, null)
        assertTrue(suggest(edited).kind != ProgressionKind.ADD_WEIGHT)
    }

    @Test fun changingTheModeMidWorkoutHoldsUntilResumed() {
        val s = Player.start(src, listOf(pose(1)), t0)
        val auto = Player.withAdvance(s, SetAdvance.AUTO)
        assertNull(auto.readyAt)
        assertEquals(SetAdvance.MANUAL, Player.withAdvance(auto, SetAdvance.MANUAL).advance)
    }

    // ---- R13–R15: the guide's lines ----

    private fun texts(cues: List<PlannedCue>) = cues.mapNotNull { it.text }

    /** Every spoken line from the moment set 1 is logged to the end of set 2's count, counts and Ask reminders apart. */
    @Test fun aRepSetSaysAtMostSixLinesInFull() {
        val opts = GuideOptions(setOf(DoneSignal.SCREEN))
        var s = Player.start(src, listOf(pushUps(sets = 3)), t0, advance = SetAdvance.ASK)
        s = Player.done(s, s.readyAt!! + 40_000)
        val rest = s.phase as Phase.Resting
        val restLines = texts(PlayerCuePlan.plan(s, rest.startedAt, VoiceDetail.GUIDED, voice = strengthVoice, guide = opts))
        s = Player.tick(s, rest.endsAt + 50)
        assertEquals(Phase.Ready, s.phase)
        val readyCues = PlayerCuePlan.plan(s, rest.endsAt + 50, VoiceDetail.GUIDED, voice = strengthVoice, guide = opts)
        val readyLines = readyCues.filter { it.text != null && !it.id.startsWith("g:n:") && !it.id.startsWith("g:ask2:") }.map { it.text!! }
        val all = restLines + readyLines
        assertTrue("lines: $all", all.size <= 6)
        assertTrue(all.contains("Set done, 10 reps. Rest 1 minute."))
        assertTrue(all.contains("Set 2 of 3."))
        assertTrue(all.contains("Done? Double-tap the screen."))
        assertFalse("set 1 isn't announced in set 2", all.any { it.startsWith("Set 1") })
        // The tempo count: numbers, "3 more" at 7 and "Last one" at the start of rep 10.
        val counts = readyCues.filter { it.id.startsWith("g:n:") }.map { it.text }
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "3 more.", "8", "9", "10"), counts)
        assertTrue(texts(readyCues).contains("Last one."))
    }

    @Test fun weightedSetsGetNoCountAndOneReminderAt45s() {
        val opts = GuideOptions(setOf(DoneSignal.SCREEN, DoneSignal.BUTTON))
        val s = Player.start(src, listOf(pushUps(weighted = true)), t0, advance = SetAdvance.AUTO)
        val cues = PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED, voice = strengthVoice, guide = opts)
        assertTrue(cues.none { it.id.startsWith("g:n:") })
        val ask = cues.filter { it.id.startsWith("g:ask") }
        assertEquals(1, ask.size)
        assertEquals(s.readyAt!! + GuidePlan.ASK_REMIND_MS, ask.single().atMs)
        assertEquals("Done? Double-tap the screen or press your earphone button twice.", ask.single().text)
    }

    @Test fun aHoldSideSaysAtMostFourLinesBesidesBreathWords() {
        val s0 = Player.start(src, listOf(pose(1, sec = 60, perSide = true), pose(2)), t0, advance = SetAdvance.AUTO)
        val lead = PlayerCuePlan.plan(s0, t0, VoiceDetail.GUIDED, voice = voice, guide = GuideOptions(), bell = false)
        val s = run(s0, s0.readyAt!! + 100)
        assertTrue(s.phase is Phase.Timing)
        val hold = PlayerCuePlan.plan(s, s0.readyAt!! + 100, VoiceDetail.GUIDED, voice = voice, guide = GuideOptions(), bell = false)
        val notBreath = texts(lead + hold).filter { it != HoldLines.English.breatheIn && it != HoldLines.English.breatheOut }
        // Intro + next + get into position + get ready (lead-in), then the pose, halfway, 10 s left (hold): one side's own lines ≤ 4.
        assertTrue("hold lines: ${texts(hold)}", texts(hold).count { it != HoldLines.English.breatheIn && it != HoldLines.English.breatheOut } <= 4)
        assertTrue(notBreath.contains("Morning flow. 2 exercises."))
        assertTrue(notBreath.contains("Next: Tree pose, 1 minute."))
        // Air: breath words without the bowl tones.
        assertTrue(hold.filter { it.text == HoldLines.English.breatheIn }.all { it.fallback == null })
        assertTrue(hold.none { it.sound == CueSound.INHALE })
    }

    @Test fun theLeadInRingsThreeTwoOneAndGoOnce() {
        val s = Player.start(src, listOf(pose(1)), t0, advance = SetAdvance.AUTO)
        val cues = PlayerCuePlan.plan(s, t0, VoiceDetail.STANDARD, guide = GuideOptions())
        assertEquals(3, cues.count { it.sound == CueSound.TICK })
        assertEquals(1, cues.count { it.sound == CueSound.GO && it.atMs == s.readyAt })
        // The go the plan rang is the same change the state machine makes.
        val after = Player.tick(s, s.readyAt!!)
        assertEquals(PlayerCuePlan.transition(s, after)!!.id, cues.single { it.sound == CueSound.GO }.id)
    }

    @Test fun pauseAndResumeAreSaid() {
        val s = run(Player.start(src, listOf(pose(1, sec = 60)), t0, advance = SetAdvance.AUTO), t0 + Player.FIRST_LEAD_IN_MS + 5_000)
        val paused = Player.togglePause(s, t0 + Player.FIRST_LEAD_IN_MS + 5_000)
        assertEquals("Paused.", GuidePlan.pauseLine(s, paused, voice))
        assertEquals("Resuming.", GuidePlan.pauseLine(paused, Player.togglePause(paused, t0 + Player.FIRST_LEAD_IN_MS + 9_000), voice))
    }

    @Test fun theSummaryIsSaidOnceWithOneWellDone() {
        val s = run(Player.start(src, listOf(pose(1), pose(2)), t0, advance = SetAdvance.AUTO), t0 + 10 * 60_000L)
        assertEquals(Phase.Done, s.phase)
        val said = texts(PlayerCuePlan.plan(s, s.endedAt!!, VoiceDetail.GUIDED, voice = voice, guide = GuideOptions()))
        assertEquals(1, said.count { it.contains("Well done") })
    }

    @Test fun nothingNewInStandardWithoutTheGuide() {
        // Off/Minimal/Standard without Auto or Ask: the same plan as before G-A (the golden timelines lock the rest).
        val s = Player.start(src, listOf(pushUps()), t0)
        for (d in VoiceDetail.entries) {
            assertEquals(PlayerCuePlan.plan(s, t0, d, voice = strengthVoice), PlayerCuePlan.plan(s, t0, d, voice = strengthVoice, guide = GuideOptions()))
        }
    }

    // ---- EN/HI lines ----

    private fun strings(dir: String): Map<String, String> {
        val f = File(System.getProperty("kinetry.res"), "$dir/strings.xml")
        val re = Regex("""<string name="(voice_guide_[a-z_]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        return re.findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'").replace("\\\"", "\"") }
    }

    @Test fun englishLinesMatchTheResourcesAndHindiHasEveryLineWithTheSameArguments() {
        val en = strings("values")
        val hi = strings("values-hi")
        assertEquals(GuideLines.KEYS.toSet(), en.keys)
        assertEquals(GuideLines.KEYS.toSet(), hi.keys)
        val code = GuideLines.English.all()
        for ((i, k) in GuideLines.KEYS.withIndex()) {
            assertEquals(k, code[i], en[k])
            val args = Regex("""%\d\$[sd]""")
            assertEquals(k, args.findAll(en[k]!!).map { it.value }.toSet(), args.findAll(hi[k]!!).map { it.value }.toSet())
        }
        val hindi = GuideLines.of(GuideLines.KEYS.map { hi[it]!! })
        assertNotNull(hindi.askDone(setOf(DoneSignal.SCREEN, DoneSignal.BUTTON)))
    }

    @Test fun hindiLinesUseNoFirstPersonOrGenderedVerbs() {
        val bad = listOf("मैं", "हूँ", "हूं", "ूँगा", "ूँगी", "ूंगा", "ूंगी", "रहा हूँ", "रही हूँ", "सकता", "सकती")
        for ((k, v) in strings("values-hi")) for (w in bad) assertFalse("$k has $w: $v", v.contains(w))
    }
}
