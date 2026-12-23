package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.WorkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The spoken yoga timer (M-V) end to end: the state machine, the plan with a voice and the scheduler on one
 * fake clock, as the app runs them. Three sessions are golden timelines in `cue-golden/yoga-*.txt`
 * (KINETRY_UPDATE_GOLDEN=1 rewrites them).
 */
class HoldVoiceTest {
    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Yoga")
    private val names = mapOf("tree_pose" to "Tree pose", "cobra_pose" to "Cobra pose", "side_plank_pose" to "Side plank")
    private val hiNames = mapOf("tree_pose" to "वृक्षासन", "cobra_pose" to "भुजंगासन")

    /** The Hindi lines as in values-hi (the resource test checks the files hold the same words). */
    private val hindi = HoldLines(
        pose = "%1\$s।",
        holdFor = "%1\$s इसी स्थिति में रहें।",
        halfway = "आधा समय पूरा।",
        tenLeft = "बस 10 सेकंड और।",
        switchSides = "अब दूसरी तरफ़ से करें।",
        switchShort = "दूसरी तरफ़।",
        release = "धीरे-धीरे वापस आएँ।",
        nextUp = "अगला: %1\$s।",
        breatheIn = "साँस लें।",
        breatheOut = "साँस छोड़ें।",
        done = "बहुत बढ़िया। आज का अभ्यास पूरा हुआ।",
        nextUpPose = "अगला आसन: %1\$s।",
        seconds = "%1\$d सेकंड",
        oneSecond = "1 सेकंड",
        minutes = "%1\$d मिनट",
        oneMinute = "1 मिनट",
    )

    private fun en(rate: Float = 0.95f) = HoldVoice(HoldLines.English, { names[it] }, { SpeechEstimate.ms(it, rate) })
    private fun hi(rate: Float = 0.9f) = HoldVoice(hindi, { hiNames[it] }, { SpeechEstimate.ms(it, rate) })

    private class Sim(var state: PlayerState, val t0: Long, val detail: VoiceDetail, val voice: HoldVoice?, ready: Boolean = true) {
        val sink = FakeSink(ready)
        val port = FakePort()
        val lines = ArrayList<String>()
        val spoken = ArrayList<Pair<Long, String>>()
        val scheduler = CueScheduler(sink, FocusPolicy(port), estimate = voice?.lengthMs ?: { SpeechEstimate.ms(it) }).also {
            it.onTrace = { t -> lines += "${t.atMs - t0} ${t.what} ${t.detail}".trimEnd() }
            it.onSpoken = { text, _ -> spoken += (lastNow - t0) to text }
        }
        var now = t0
        private var lastNow = t0

        init { port.onEvent = { e -> lines += "${now - t0} $e" } }
        private val cues = PlayerCues(scheduler)

        init { cues.update(state, now, detail, voice) }

        fun act(f: (PlayerState, Long) -> PlayerState) {
            state = f(state, now)
            lastNow = now
            cues.update(state, now, detail, voice)
        }

        fun runTo(sec: Double) {
            val end = t0 + (sec * 1000).toLong()
            while (now < end) {
                now += 10
                lastNow = now
                scheduler.tick(now)
                if ((now - t0) % 100 == 0L) {
                    val old = state
                    state = Player.tick(state, now)
                    if (state != old) cues.update(state, now, detail, voice)
                }
            }
        }

        /** "ms text" for every line said. */
        val said get() = lines.filter { it.contains(" speak ") }
    }

    private fun golden(name: String, sim: Sim) {
        val actual = sim.lines.joinToString("\n", postfix = "\n")
        val dir = File(System.getProperty("kinetry.cueGolden") ?: "src/test/resources/cue-golden")
        val file = File(dir, "$name.txt")
        if (System.getenv("KINETRY_UPDATE_GOLDEN") == "1") {
            dir.mkdirs()
            file.writeText(actual)
        }
        assertTrue("missing golden ${file.path}", file.exists())
        assertEquals("golden timeline $name", file.readText(), actual)
    }

    private fun ms(line: String) = line.substringBefore(' ').toLong()

    /** Each spoken line's span (start, end) in ms by the voice's lengths. */
    private fun spans(sim: Sim) = sim.said.map { l ->
        val text = l.substringAfter(" speak ")
        ms(l) to ms(l) + sim.voice!!.lengthMs(text)
    }

    /** Acceptance: a 30 s tree pose per side says pose, length, halfway, 10 s left, switch sides, release; nothing over a tick. */
    @Test fun thirtySecondTreePosePerSide() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, perSide = true, restSec = 10)
        val cobra = PlayerEntry(2, "cobra_pose", WorkKind.HOLD, 1, holdSec = 20, restSec = 0)
        val sim = Sim(Player.start(src, listOf(tree, cobra), t0), t0, VoiceDetail.STANDARD, en())
        sim.runTo(1.0); sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(80.0)
        golden("yoga-tree-30s-sides", sim)
        val said = sim.said.map { it.substringAfter(" speak ") }
        assertEquals(
            listOf(
                "Tree pose. Hold for 30 seconds.", "Halfway.", "10 seconds left.", "Switch sides.",
                "Halfway.", "10 seconds left.", "And release. Next up: Cobra pose.",
            ),
            said,
        )
        // Nothing is said over a tick or any other sound: every line ends before the next sound starts.
        val sounds = sim.lines.filter { it.contains(" sound ") }.map { ms(it) to it.substringAfter(" sound ") }
        for ((a, b) in spans(sim)) {
            val clash = sounds.firstOrNull { (at, _) -> at in a until b }
            assertNull("a sound during speech $a..$b: $clash", clash)
        }
        // Side 2 has no opening line (the switch line said it) and the hold is still timed by the ticks.
        assertTrue(sim.lines.containsAll(listOf("31000 sound side_switch", "36000 sound go", "66000 sound set_done")))
    }

    @Test fun sixtySecondGuidedHoldInHindiWithBreathWords() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val sim = Sim(Player.start(src, listOf(tree), t0), t0, VoiceDetail.GUIDED, hi())
        sim.runTo(1.0); sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(66.0)
        golden("yoga-60s-guided-hi", sim)
        val said = sim.said.map { it.substringAfter(" speak ") }
        assertTrue(said.first().startsWith("वृक्षासन।"))
        // Breath words for the first three cycles at most, then tones only.
        val words = said.count { it == hindi.breatheIn || it == hindi.breatheOut }
        assertTrue("breath words $words", words in 1..2 * PlayerCuePlan.BREATH_WORD_CYCLES)
        val firstWord = sim.said.first { it.endsWith(hindi.breatheIn) || it.endsWith(hindi.breatheOut) }
        assertTrue("first breath is an inhale: $firstWord", firstWord.endsWith(hindi.breatheIn))
        val lastWord = sim.said.last { it.endsWith(hindi.breatheIn) || it.endsWith(hindi.breatheOut) }
        val laterTones = sim.lines.filter { it.endsWith("sound inhale") || it.endsWith("sound exhale") }.filter { ms(it) > ms(lastWord) }
        assertTrue("tones after the words", laterTones.isNotEmpty())
        assertTrue(said.last().startsWith(hindi.release))
        assertTrue(said.contains(hindi.done.let { hindi.release + " " + it }))
    }

    @Test fun twentySecondHoldGetsOnlyTenLeftAndMinimalOnlyTheName() {
        val cobra = PlayerEntry(1, "cobra_pose", WorkKind.HOLD, 1, holdSec = 20, restSec = 0)
        val std = Sim(Player.start(src, listOf(cobra), t0), t0, VoiceDetail.STANDARD, en())
        std.runTo(1.0); std.act { s, n -> Player.startTimer(s, n) }
        std.runTo(25.0)
        assertEquals(
            listOf("Cobra pose. Hold for 20 seconds.", "10 seconds left."),
            std.said.map { it.substringAfter(" speak ") }.take(2),
        )
        val min = Sim(Player.start(src, listOf(cobra), t0), t0, VoiceDetail.MINIMAL, en())
        min.runTo(1.0); min.act { s, n -> Player.startTimer(s, n) }
        min.runTo(25.0)
        golden("yoga-20s-minimal", min)
        assertEquals(listOf("Cobra pose.", "And release. Well done. Today's practice is complete."), min.said.map { it.substringAfter(" speak ") })
    }

    @Test fun withoutAVoiceTheLinesBecomeTheirTones() {
        // R20's last step: the engine never came up, so halfway and breath words are heard as their tones.
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val sim = Sim(Player.start(src, listOf(tree), t0), t0, VoiceDetail.GUIDED, en(), ready = false)
        sim.runTo(1.0); sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(64.0)
        assertTrue(sim.sink.spoken.isEmpty())
        assertTrue(sim.sink.sounds.contains("halfway"))
        assertTrue(sim.sink.sounds.count { it == "inhale" } >= 3)
        assertTrue(sim.sink.sounds.containsAll(listOf("go", "tick", "finish")))
    }

    @Test fun nothingIsSpokenDuringACall() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, perSide = true, restSec = 0)
        val sim = Sim(Player.start(src, listOf(tree), t0), t0, VoiceDetail.STANDARD, en())
        sim.port.inCall = true
        sim.runTo(1.0); sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(70.0)
        assertTrue(sim.sink.spoken.isEmpty())
        assertTrue(sim.sink.sounds.isEmpty())
        // Haptics still carry the hold.
        assertTrue(sim.sink.haptics.contains("TICK"))
    }

    @Test fun captionsGetEveryLineAsItIsSaid() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        val sim = Sim(Player.start(src, listOf(tree), t0), t0, VoiceDetail.STANDARD, en())
        sim.runTo(1.0); sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(36.0)
        assertEquals(sim.sink.spoken, sim.spoken.map { it.second })
    }

    @Test fun pausingCutsTheLineAndResumingNeverRepeatsIt() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        val sim = Sim(Player.start(src, listOf(tree), t0), t0, VoiceDetail.STANDARD, en())
        sim.runTo(1.0); sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(2.0); sim.act { s, n -> Player.pauseTimer(s, n) }
        val stops = sim.sink.stops
        sim.runTo(10.0); sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(45.0)
        assertTrue(stops >= 1)
        assertEquals(1, sim.sink.spoken.count { it.startsWith("Tree pose.") })
    }

    @Test fun aLongLineFallsBackToTheShortOne() {
        // A slow voice: the opening with its length won't fit before the first breath, so only the name is said.
        val slow = HoldVoice(HoldLines.English, { names[it] }, { if (it.length > 12) 6_000L else 900L })
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        val s = Player.startTimer(Player.start(src, listOf(tree), t0), t0)
        val open = PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED, voice = slow).first { it.id.startsWith("v:open") }
        assertEquals("Tree pose.", open.text)
        val fast = PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED, voice = en()).first { it.id.startsWith("v:open") }
        assertEquals("Tree pose. Hold for 30 seconds.", fast.text)
    }

    @Test fun theBreathDotAndTonesShareTheVoicedStart() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val s = Player.startTimer(Player.start(src, listOf(tree), t0), t0)
        val plan = PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED, voice = en())
        val firstBreath = plan.filter { it.id.startsWith("breath:") }.minBy { it.atMs }
        assertEquals(t0 + PlayerCuePlan.VOICE_BREATH_START_MS, firstBreath.atMs)
        assertEquals(CueSound.INHALE, firstBreath.fallback)
        assertEquals(0L, PlayerCuePlan.breathPhaseMs(PlayerCuePlan.VOICE_BREATH_START_MS, spoken = true))
        assertEquals(PlayerCuePlan.INHALE_MS, PlayerCuePlan.breathPhaseMs(PlayerCuePlan.VOICE_BREATH_START_MS + PlayerCuePlan.INHALE_MS, spoken = true))
        // Without the voice nothing moves (the M-S timelines).
        val tones = PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED)
        assertEquals(t0 + PlayerCuePlan.BREATH_START_MS, tones.filter { it.id.startsWith("breath:") }.minOf { it.atMs })
        assertTrue(tones.none { it.text != null })
    }

    @Test fun strengthSetsStaySilent() {
        val squat = PlayerEntry(1, "back_squat", WorkKind.STRENGTH, 2, repsMin = 5, repsMax = 8, restSec = 20, weighted = true, startWeightKg = 60.0)
        val sim = Sim(Player.start(src, listOf(squat), t0), t0, VoiceDetail.GUIDED, en())
        sim.runTo(1.0); sim.act { s, n -> Player.logSet(s, n) }
        sim.runTo(25.0); sim.act { s, n -> Player.logSet(s, n) }
        sim.runTo(28.0)
        assertTrue(sim.sink.spoken.isEmpty())
    }

    // ---------------------------------------------------------------- lengths, fallback chain, rules

    @Test fun measuredLengthsReplaceTheEstimateForThatVoiceAndRateOnly() {
        val lengths = SpeechLengths()
        lengths.voice = "com.google.android.tts|hi-in-x-hia-local"
        lengths.rate = 0.9f
        val line = "आधा समय पूरा।"
        val estimate = lengths.lengthMs(line)
        assertEquals(SpeechEstimate.ms(line, 0.9f), estimate)
        lengths.put(line, 640)
        assertEquals(640 + SpeechEstimate.LATENCY_MS, lengths.lengthMs(line))
        // Another rate or voice: not measured.
        lengths.rate = 1.1f
        assertEquals(SpeechEstimate.ms(line, 1.1f), lengths.lengthMs(line))
        lengths.rate = 0.9f
        lengths.voice = "com.samsung.SMT|hi"
        assertFalse(lengths.isMeasured(line))
        assertEquals(listOf(line), lengths.missing(listOf(line, line, " ")))
        // Nonsense is ignored; save and load round-trip.
        lengths.put("x", 0)
        lengths.put("y", 600_000)
        lengths.voice = "com.google.android.tts|hi-in-x-hia-local"
        val copy = SpeechLengths().apply { voice = lengths.voice; rate = 0.9f; load(lengths.save() + "\nbroken\n\tno key\nk\tnan") }
        assertEquals(640 + SpeechEstimate.LATENCY_MS, copy.lengthMs(line))
        assertEquals(1, copy.size)
    }

    @Test fun wavLengthFromTheHeader() {
        fun wav(dataBytes: Int, declared: Int = dataBytes, extra: ByteArray = ByteArray(0)): ByteArray {
            val rate = 22_050
            val byteRate = rate * 2
            val b = java.io.ByteArrayOutputStream()
            fun le(v: Int, n: Int) { for (i in 0 until n) b.write((v shr (8 * i)) and 0xFF) }
            b.write("RIFF".toByteArray()); le(36 + extra.size + dataBytes, 4); b.write("WAVE".toByteArray())
            b.write("fmt ".toByteArray()); le(16, 4); le(1, 2); le(1, 2); le(rate, 4); le(byteRate, 4); le(2, 2); le(16, 2)
            if (extra.isNotEmpty()) { b.write("LIST".toByteArray()); le(extra.size, 4); b.write(extra); if (extra.size % 2 == 1) b.write(0) }
            b.write("data".toByteArray()); le(declared, 4)
            b.write(ByteArray(dataBytes))
            return b.toByteArray()
        }
        val one = wav(44_100)
        assertEquals(1000L, WavLength.ms(one.copyOf(256), one.size.toLong()))
        // A chunk before data (odd size, padded) is skipped.
        val listed = wav(22_050, extra = ByteArray(5))
        assertEquals(500L, WavLength.ms(listed.copyOf(256), listed.size.toLong()))
        // An engine that wrote 0 (or too much) as the data size: the file's size counts.
        val streamed = wav(44_100, declared = 0)
        assertEquals(1000L, WavLength.ms(streamed.copyOf(256), streamed.size.toLong()))
        assertNull(WavLength.ms("not a wav file at all".toByteArray(), 21))
    }

    @Test fun voiceFallbackChain() {
        // Hindi app: Hindi voice → English voice (English words) → tones.
        assertEquals(VoiceMode.OWN, VoiceMode.choose(engineOk = true, own = true, english = true, appEnglish = false))
        assertEquals(VoiceMode.ENGLISH, VoiceMode.choose(engineOk = true, own = false, english = true, appEnglish = false))
        assertEquals(VoiceMode.TONES, VoiceMode.choose(engineOk = true, own = false, english = false, appEnglish = false))
        assertEquals(VoiceMode.TONES, VoiceMode.choose(engineOk = false, own = true, english = true, appEnglish = false))
        // English app: no second step.
        assertEquals(VoiceMode.OWN, VoiceMode.choose(engineOk = true, own = true, english = true, appEnglish = true))
        assertEquals(VoiceMode.TONES, VoiceMode.choose(engineOk = true, own = false, english = false, appEnglish = true))
    }

    @Test fun talkBackRulesAndRates() {
        assertEquals(VoiceDetail.MINIMAL, VoiceRules.detail(VoiceDetail.STANDARD, userPicked = false, talkBack = true))
        assertEquals(VoiceDetail.GUIDED, VoiceRules.detail(VoiceDetail.GUIDED, userPicked = true, talkBack = true))
        assertEquals(VoiceDetail.STANDARD, VoiceRules.detail(VoiceDetail.STANDARD, userPicked = false, talkBack = false))
        assertFalse(VoiceRules.liveTimer(talkBack = true, voiceSpeaks = true))
        assertTrue(VoiceRules.liveTimer(talkBack = true, voiceSpeaks = false))
        assertTrue(VoiceRules.liveTimer(talkBack = false, voiceSpeaks = true))
        assertEquals(0.95f, VoiceRules.yogaRate("en", 100), 1e-4f)
        assertEquals(0.9f, VoiceRules.yogaRate("hi", 100), 1e-4f)
        assertEquals(0.9f * 1.3f, VoiceRules.yogaRate("hi", 500), 1e-4f)
        assertEquals(0.95f * 0.7f, VoiceRules.yogaRate("en", 10), 1e-4f)
    }

    @Test fun linesFromResourcesKeepTheirOrder() {
        val l = HoldLines.of(HoldLines.English.all())
        assertEquals(HoldLines.English, l)
        assertEquals("Next up: Cobra pose.", l.nextUp("Cobra pose"))
        assertEquals("Hold for 45 seconds.", l.holdFor(45))
    }
}
