package app.klabs.kinetry.audio

import android.content.Context
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.klabs.kinetry.camera.AndroidSpeech
import app.klabs.kinetry.camera.CueSpeaker
import app.klabs.kinetry.camera.SpeechEngine
import app.klabs.kinetry.camera.SpeechListener
import app.klabs.kinetry.core.cue.PlannedCue
import app.klabs.kinetry.core.cue.CueHaptic
import app.klabs.kinetry.core.cue.CueLevel
import app.klabs.kinetry.core.cue.CueSound
import app.klabs.kinetry.core.cue.VoiceDetail
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.HapticsLevel
import app.klabs.kinetry.data.SettingsStore
import app.klabs.kinetry.ui.Haptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import java.time.Duration
import java.util.Locale

/** M-S on Android: the cue engine's call and focus handling, its settings, and the side-switch haptic. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CueEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val audio get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @After fun stop() = scope.cancel()

    private class FakeVoice : SpeechEngine {
        val said = ArrayList<String>()
        var stops = 0
        override val ready = true
        override var volume = 1f
        override var listener: SpeechListener? = null
        override var latestUtterance = ""
        override fun speakNow(text: String) {
            said += text
            latestUtterance = "u${said.size}"
        }
        override fun stop() { stops++ }
        override fun shutdown() = Unit
    }

    private fun engine(): Pair<CueEngine, FakeVoice> {
        val v = FakeVoice()
        val e = CueEngine(context)
        e.apply(AppSettings())
        e.speaker = CueSpeaker(v, true)
        return e to v
    }

    @Test fun aLineIsSpokenWithDuckingFocus() {
        val (e, v) = engine()
        assertTrue(e.say("Chest up", CueLevel.P2))
        assertEquals(listOf("Chest up"), v.said)
        val focus = shadowOf(audio).lastAudioFocusRequest
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, focus.audioFocusRequest.focusGain)
    }

    @Test fun nothingIsSpokenDuringACall() {
        val (e, v) = engine()
        audio.mode = AudioManager.MODE_IN_CALL
        assertFalse(e.say("Chest up", CueLevel.P2))
        assertFalse(e.say("3", CueLevel.P1, fallback = CueSound.TICK))
        assertTrue(v.said.isEmpty())
        audio.mode = AudioManager.MODE_NORMAL
    }

    @Test fun refusedFocusIsSilence() {
        val (e, v) = engine()
        shadowOf(audio).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        assertFalse(e.say("Chest up", CueLevel.P2))
        assertTrue(v.said.isEmpty())
    }

    @Test fun quietOnSilentOnlyWhenAskedFor() {
        val (e, v) = engine()
        audio.ringerMode = AudioManager.RINGER_MODE_SILENT
        assertTrue("silent mode alone doesn't mute cues (R8)", e.say("One", CueLevel.P1))
        e.apply(AppSettings(quietOnSilent = true))
        assertFalse(e.say("Two", CueLevel.P1))
        assertEquals(listOf("One"), v.said)
        audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
    }

    @Test fun voiceOffInSettingsSilencesSpeech() {
        val (e, v) = engine()
        e.apply(AppSettings(voiceCues = false))
        assertFalse(e.say("Chest up", CueLevel.P2))
        assertTrue(v.said.isEmpty())
    }

    @Test fun soundsLoadAndPlayWithoutAScreen() {
        val (e, _) = engine()
        e.acquireSounds()
        e.acquireSounds()
        e.play(CueSound.GO)
        e.haptic(CueHaptic.CONFIRM)
        e.sample(0.5f)
        e.releaseSounds()
        e.releaseSounds()
    }

    @Test fun mutedMediaVolumeIsNoticed() {
        val (e, _) = engine()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        assertTrue(e.mediaMuted())
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        assertFalse(e.mediaMuted())
    }

    // --- the speech engine on its own (the old path, still used without the scheduler) ------------

    @Test fun androidSpeechNeverTalksIntoACall() {
        ShadowTextToSpeech.reset()
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val s = AndroidSpeech(context, Locale.ENGLISH)
        val shadow = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadow.onInitListener.onInit(TextToSpeech.SUCCESS)
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        s.speakNow("Chest up")
        assertTrue(shadow.spokenTextList.isEmpty())
        audio.mode = AudioManager.MODE_NORMAL
        s.speakNow("Chest up")
        assertEquals(listOf("Chest up"), shadow.spokenTextList.toList())
    }

    @Test fun schedulerOwnedSpeechTakesNoFocusItself() {
        ShadowTextToSpeech.reset()
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val s = AndroidSpeech(context, Locale.ENGLISH, manageFocus = false)
        val shadow = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadow.onInitListener.onInit(TextToSpeech.SUCCESS)
        val before = shadowOf(audio).lastAudioFocusRequest
        s.speakNow("Chest up")
        assertEquals(listOf("Chest up"), shadow.spokenTextList.toList())
        assertEquals(before, shadowOf(audio).lastAudioFocusRequest)
    }

    // --- haptics -------------------------------------------------------------------------------

    private class CountingView(context: Context) : View(context) {
        val fired = ArrayList<Int>()
        override fun performHapticFeedback(feedbackConstant: Int): Boolean {
            fired += feedbackConstant
            return true
        }
    }

    @Test fun sideSwitchIsTwoTicks120msApart() {
        val v = CountingView(context)
        Haptics(v, HapticsLevel.LIGHT).play(CueHaptic.SIDE_SWITCH)
        assertEquals(listOf(HapticFeedbackConstants.CLOCK_TICK), v.fired)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(Haptics.SIDE_SWITCH_GAP_MS))
        assertEquals(2, v.fired.size)
        val off = CountingView(context)
        Haptics(off, HapticsLevel.OFF).play(CueHaptic.SIDE_SWITCH)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertTrue(off.fired.isEmpty())
    }

    @Test fun cueHapticsFollowTheLevel() {
        val v = CountingView(context)
        val h = Haptics(v, HapticsLevel.LIGHT)
        h.play(CueHaptic.TICK)
        h.play(CueHaptic.NONE)
        assertTrue("ticks are Full only", v.fired.isEmpty())
        h.play(CueHaptic.CONFIRM)
        assertEquals(1, v.fired.size)
    }

    // --- settings ------------------------------------------------------------------------------

    private fun store(name: String) = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("$name.preferences_pb").also { it.delete() } })

    @Test fun soundSettingsDefaultsAndRoundTrip() = runBlocking {
        val st = store("s")
        val d = st.settings.first()
        assertTrue(d.cueSounds)
        assertTrue(d.voiceCues)
        assertEquals(VoiceDetail.STANDARD, d.voiceDetail)
        assertEquals(80, d.cueVolume)
        assertFalse("silent mode doesn't mute cues by default (R8)", d.quietOnSilent)
        st.update { it.copy(cueSounds = false, voiceDetail = VoiceDetail.GUIDED, cueVolume = 140, quietOnSilent = true) }
        val s = st.settings.first()
        assertFalse(s.cueSounds)
        assertEquals(VoiceDetail.GUIDED, s.voiceDetail)
        assertEquals("kept within 0 to 100", 100, s.cueVolume)
        assertTrue(s.quietOnSilent)
    }

    // --- one owner at a time (review M-S #1) ------------------------------------------------------

    private fun later(id: String, at: Long) = PlannedCue(id, at, sound = CueSound.TICK)

    @Test fun aScreensLateTeardownDoesNotWipeTheNewOwnersPlan() {
        val (e, _) = engine()
        var t = 0L
        val camera = e.newOwner { t }
        val player = e.newOwner { t }
        e.attach(camera)
        // Back to the player: it attaches and plans while the coach is still composed (fade transition)…
        e.attach(player)
        e.scheduler.replan(listOf(later("rest-end", 20_000)), t)
        // …and only then is the coach disposed and sent to the background.
        e.pause(camera)
        e.detach(camera)
        assertEquals("the player's plan survives", listOf("rest-end"), e.scheduler.pending.map { it.id })
        assertTrue(e.isOwner(player))
        // The player's own teardown does clear it.
        e.detach(player)
        assertTrue(e.scheduler.pending.isEmpty())
        // A second detach is harmless.
        e.detach(player)
    }

    @Test fun aNewOwnerStartsClean() {
        val (e, v) = engine()
        val player = e.newOwner()
        e.attach(player)
        e.scheduler.replan(listOf(later("tick", 60_000)), e.now())
        val camera = e.newOwner()
        e.attach(camera)
        assertTrue("the player's countdown doesn't play over the coach", e.scheduler.pending.isEmpty())
        assertTrue(v.stops >= 1)
    }

    // --- voice volume, transient ducking, speech timing ------------------------------------------

    @Test fun cueVolumeReachesTheVoice() {
        val (e, v) = engine()
        e.apply(AppSettings(cueVolume = 30))
        assertEquals(0.3f, v.volume, 0.001f)
        val other = FakeVoice()
        e.speaker = CueSpeaker(other, true)
        assertEquals("a new voice gets it too", 0.3f, other.volume, 0.001f)
    }

    @Test fun aNotificationDingDoesNotCutACount() {
        val (e, v) = engine()
        assertTrue(e.say("Seven", CueLevel.P1))
        shadowOf(audio).lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(0, v.stops)
    }

    @Test fun losingFocusForGoodAbandonsAtOnce() {
        val (e, _) = engine()
        assertTrue(e.say("Seven", CueLevel.P1))
        val req = shadowOf(audio).lastAudioFocusRequest
        req.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(req.audioFocusRequest, shadowOf(audio).lastAbandonedAudioFocusRequest)
    }

    @Test fun theEnginesStartAndEndReachTheScheduler() {
        val (e, v) = engine()
        assertTrue(e.say("Twelve, nice", CueLevel.P1))
        val l = v.listener
        assertNotNull(l)
        l!!.started(v.latestUtterance)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse("a fault never cuts the count", e.say("Chest up", CueLevel.P2))
        l.ended(v.latestUtterance)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("said once the count has really ended", e.say("Chest up", CueLevel.P2))
        assertSame(l, v.listener)
    }

    @Test fun anOlderLinesLateEndDoesNotClearTheNewLine() {
        val (e, v) = engine()
        assertTrue(e.say("Twelve", CueLevel.P1))
        val first = v.latestUtterance
        assertTrue(e.say("Thirteen", CueLevel.P1))
        assertNotEquals(first, v.latestUtterance)
        // The first line's end was read on the engine's thread before "Thirteen" was said, and lands now.
        v.listener!!.ended(first)
        v.listener!!.started(first)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse("the new count stays protected", e.say("Chest up", CueLevel.P2))
        v.listener!!.ended(v.latestUtterance)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(e.say("Chest up", CueLevel.P2))
    }
}
