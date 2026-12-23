package app.klabs.kinetry.audio

import android.content.Context
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.klabs.kinetry.camera.CueSpeaker
import app.klabs.kinetry.camera.SpeechEngine
import app.klabs.kinetry.core.cue.CueFocus
import app.klabs.kinetry.core.cue.CueHaptic
import app.klabs.kinetry.core.cue.CueLevel
import app.klabs.kinetry.core.cue.CueSound
import app.klabs.kinetry.core.cue.PlannedCue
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * M-S tester: the cue engine on Android under focus loss, calls, volume 0 and settings from older
 * versions. Tests marked @Ignore("BUG: …") show a bug; remove the @Ignore once it is fixed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CueEngineStressTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val audio get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @After fun stop() {
        audio.mode = AudioManager.MODE_NORMAL
        scope.cancel()
    }

    private class FakeVoice : SpeechEngine {
        val said = ArrayList<String>()
        var stops = 0
        override val ready = true
        override var volume = 1f
        override fun speakNow(text: String) { said += text }
        override fun stop() { stops++ }
        override fun shutdown() = Unit
    }

    private class CountingView(context: Context) : View(context) {
        val fired = ArrayList<Int>()
        override fun performHapticFeedback(feedbackConstant: Int): Boolean {
            fired += feedbackConstant
            return true
        }
    }

    private fun engine(settings: AppSettings = AppSettings()): Pair<CueEngine, FakeVoice> {
        val v = FakeVoice()
        val e = CueEngine(context)
        e.apply(settings)
        e.speaker = CueSpeaker(v, true)
        return e to v
    }

    private fun burst(at: Long) = listOf(
        PlannedCue("t$at", at, sound = CueSound.TICK, haptic = CueHaptic.TICK, focus = CueFocus.BURST, burstStartMs = at, burstEndMs = at + 1_260),
        PlannedCue("g$at", at + 1_000, sound = CueSound.GO, haptic = CueHaptic.CONFIRM, focus = CueFocus.BURST, burstStartMs = at, burstEndMs = at + 1_260),
    )

    // ------------------------------------------------------------ focus loss

    @Test fun losingFocusMidLineStopsTheLine() {
        val (e, v) = engine()
        assertTrue(e.say("Chest up", CueLevel.P2))
        shadowOf(audio).lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(1, v.stops)
    }

    @Test fun aTransientLossStillEndsWithTheRequestAbandoned() {
        val (e, _) = engine()
        val coach = e.newOwner().also { e.attach(it) }
        assertTrue(e.say("Chest up", CueLevel.P2))
        val req = shadowOf(audio).lastAudioFocusRequest
        req.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        // The call ends; the coach closes.
        e.detach(coach)
        assertEquals(req.audioFocusRequest, shadowOf(audio).lastAbandonedAudioFocusRequest)
    }

    @Test fun focusIsGivenBackWhenTheScreenGoesAway() {
        val (e, _) = engine()
        val coach = e.newOwner().also { e.attach(it) }
        assertTrue(e.say("Chest up", CueLevel.P2))
        val req = shadowOf(audio).lastAudioFocusRequest
        e.detach(coach)
        assertEquals(req.audioFocusRequest, shadowOf(audio).lastAbandonedAudioFocusRequest)
    }

    // ------------------------------------------------------------ calls, volume

    @Test fun duringACallPlannedCuesAreFeltButTakeNoFocus() {
        val (e, _) = engine()
        val view = CountingView(context)
        e.haptics = Haptics(view, HapticsLevel.FULL)
        e.acquireSounds()
        audio.mode = AudioManager.MODE_IN_CALL
        e.scheduler.replan(burst(1_000), 1_000)
        e.scheduler.tick(1_000)
        e.scheduler.tick(2_000)
        assertEquals(listOf(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.CONFIRM), view.fired)
        assertNull("no focus asked during a call", shadowOf(audio).lastAudioFocusRequest)
    }

    @Test fun cueVolumeZeroDoesNotDuckMusic() {
        val (e, _) = engine(AppSettings(cueVolume = 0, voiceCues = false))
        e.acquireSounds()
        e.scheduler.replan(burst(1_000), 1_000)
        e.scheduler.tick(1_000)
        e.scheduler.tick(2_000)
        assertNull(shadowOf(audio).lastAudioFocusRequest)
    }

    @Test fun soundsOffAndVoiceOffTakeNoFocusAtAll() {
        val (e, _) = engine(AppSettings(cueSounds = false, voiceCues = false))
        e.acquireSounds()
        e.scheduler.replan(burst(1_000), 1_000)
        e.scheduler.tick(1_000)
        e.scheduler.tick(2_000)
        assertFalse(e.say("Chest up", CueLevel.P2))
        assertNull(shadowOf(audio).lastAudioFocusRequest)
    }

    @Test fun settingsChangesReachTheSchedulerAtOnce() {
        val (e, v) = engine()
        assertTrue(e.say("One", CueLevel.P1))
        e.apply(AppSettings(voiceCues = false))
        assertFalse(e.say("Two", CueLevel.P1))
        e.apply(AppSettings(voiceCues = true, cueSounds = false))
        assertFalse(e.scheduler.outputs.sounds)
        assertTrue(e.say("Three", CueLevel.P1))
        assertEquals(listOf("One", "Three"), v.said)
    }

    @Test fun hindiLinesReachTheVoiceUnchanged() {
        val (e, v) = engine()
        assertTrue(e.say("अब दूसरी तरफ़ से करें।", CueLevel.P1))
        assertEquals(listOf("अब दूसरी तरफ़ से करें।"), v.said)
    }

    // ------------------------------------------------------------ settings from older versions

    private fun raw(name: String) = PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("$name.preferences_pb").also { it.delete() } }

    @Test fun settingsSavedBeforeSoundsExistedKeepTheVoiceChoiceAndGetTheNewDefaults() = runBlocking {
        val ds = raw("old")
        ds.edit {
            it[booleanPreferencesKey("voice_cues")] = false
            it[stringPreferencesKey("haptics")] = "LIGHT"
            it[intPreferencesKey("default_rest_sec")] = 120
        }
        val s = SettingsStore(ds).settings.first()
        assertFalse("the old voice switch is kept", s.voiceCues)
        assertEquals(HapticsLevel.LIGHT, s.haptics)
        assertEquals(120, s.defaultRestSec)
        // New in M-S: someone who had turned the voice off chose a quiet coach, so Sounds starts off too.
        assertFalse(s.cueSounds)
        assertEquals(VoiceDetail.STANDARD, s.voiceDetail)
        assertEquals(80, s.cueVolume)
        assertFalse(s.quietOnSilent)
    }

    @Test fun settingsSavedBeforeSoundsExistedWithVoiceOnGetSoundsOn() = runBlocking {
        val ds = raw("oldOn")
        ds.edit { it[booleanPreferencesKey("voice_cues")] = true }
        assertTrue(SettingsStore(ds).settings.first().cueSounds)
        val fresh = raw("fresh")
        assertTrue("a new install has Sounds on", SettingsStore(fresh).settings.first().cueSounds)
    }

    @Test fun badStoredSoundValuesFallBackSafely() = runBlocking {
        val ds = raw("bad")
        ds.edit {
            it[stringPreferencesKey("voice_detail")] = "SHOUTY"
            it[intPreferencesKey("cue_volume")] = -40
        }
        val st = SettingsStore(ds)
        val s = st.settings.first()
        assertEquals(VoiceDetail.STANDARD, s.voiceDetail)
        assertEquals(0, s.cueVolume)
        ds.edit { it[intPreferencesKey("cue_volume")] = 900 }
        assertEquals(100, st.settings.first().cueVolume)
    }

    @Test fun everyVoiceDetailRoundTripsAndSavingKeepsOtherSettings() = runBlocking {
        val ds = raw("rt")
        val st = SettingsStore(ds)
        for (d in VoiceDetail.entries) {
            st.update { it.copy(voiceDetail = d, cueVolume = 0) }
            val s = st.settings.first()
            assertEquals(d, s.voiceDetail)
            assertEquals(0, s.cueVolume)
            assertTrue(s.voiceCues)
        }
        st.update { it.copy(voiceCues = false) }
        assertEquals(VoiceDetail.entries.last(), st.settings.first().voiceDetail)
    }
}
